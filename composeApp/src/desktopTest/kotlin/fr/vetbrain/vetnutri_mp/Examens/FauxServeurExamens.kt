package fr.vetbrain.vetnutri_mp.Examens

import fr.vetbrain.vetnutri_mp.Sync.SyncApiClient
import fr.vetbrain.vetnutri_mp.Sync.configurerClientSync
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Faux serveur (Ktor MockEngine) de la notation d'examen en ligne : reproduit les règles de
 * `server/src/Routes/exams.php` utiles aux clients (session et CSRF, école, clé « etudiant »,
 * étudiants sans appartenance à l'école, examens par état et période, dernière remise seule,
 * notes visibles de l'étudiant après publication seulement).
 */
class FauxServeurExamens {
    /** Horloge du serveur. */
    var maintenant: Instant = Instant.parse("2026-12-13T12:00:00Z")

    private class Ecole(val id: String, val nom: String, val membres: MutableMap<String, String>)
    private class Examen(val id: String, val ecole: String, var saisie: SaisieExamen, var version: Int = 1, var notesPubliees: String? = null)
    class Remise(val id: String, val examen: String, val etudiant: String, var attempt: Int, var copie: String,
            val premiere: String, var date: String, var numero: String?)
    private class Note(val note: NoteAEnvoyer, val attempt: Int)

    private val comptes = mapOf(
            "prof@test.invalid" to "u-prof",
            "eleve@test.invalid" to "u-eleve",
            "autre@test.invalid" to "u-autre"
    )
    private val noms = mapOf("u-prof" to "Pr Enseignant", "u-eleve" to "Élève Un", "u-autre" to "Autre Élève")
    private val jetons = mutableMapOf<String, String>()
    private val ecoles = mutableListOf<Ecole>()
    private val cles = mutableMapOf<String, Pair<String, String>>()
    /** (école, compte) → numéro d'étudiant. */
    private val inscrits = mutableMapOf<Pair<String, String>, String?>()
    private val examens = mutableListOf<Examen>()
    val remises = mutableListOf<Remise>()
    private val notes = mutableMapOf<String, Note>()
    private var compteur = 0
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val csrf = "csrf-examens"

    /** null : serveur antérieur, sans groupes d'étudiants (404). */
    var groupes: List<GroupeEtudiants>? = null

    val requetes = mutableListOf<String>()

    private val engine = MockEngine { requete -> traiter(this, requete) }

    fun client(): HttpClient = HttpClient(engine) { configurerClientSync() }

    /** Copie conservée de la dernière remise d'un compte. */
    fun copieDe(compte: String): String? = remises.lastOrNull { it.etudiant == comptes[compte] }?.copie

    /** Identifiant de 36 caractères, comme un UUID du serveur. */
    private fun id(prefixe: String) = "$prefixe-" + (++compteur).toString().padStart(35 - prefixe.length, '0')

    // --- Routage -----------------------------------------------------------------------------

    private fun traiter(scope: MockRequestHandleScope, r: HttpRequestData): HttpResponseData {
        val chemin = r.url.encodedPath.removePrefix("/api/v1")
        requetes += "${r.method.value} $chemin"
        val corps = (r.body as? TextContent)?.text
        fun repondre(statut: Int, contenu: String, entetes: Map<String, List<String>> = emptyMap()) = scope.respond(
                contenu, HttpStatusCode.fromValue(statut),
                headersOf(*(entetes + ("Content-Type" to listOf("application/json"))).toList().toTypedArray())
        )
        fun erreur(statut: Int, code: String) = repondre(statut, buildJsonObject { put("error", code); put("message", code) }.toString())

        if (chemin == "/auth/login" && r.method == HttpMethod.Post) {
            val o = json.parseToJsonElement(corps!!).jsonObject
            val compte = comptes[o["email"]?.jsonPrimitive?.content] ?: return erreur(401, "invalid_credentials")
            val jeton = "jeton-${++compteur}"
            jetons[jeton] = compte
            return repondre(200, profil(compte), mapOf("Set-Cookie" to listOf("${SyncApiClient.COOKIE}=$jeton; Path=/; Secure; HttpOnly")))
        }
        val cookie = r.headers["Cookie"].orEmpty()
        val compte = jetons[cookie.substringAfter("${SyncApiClient.COOKIE}=").substringBefore(';')] ?: return erreur(401, "unauthenticated")
        if (r.method != HttpMethod.Get && r.headers["X-CSRF-Token"] != csrf) return erreur(403, "csrf_invalid")
        val o = corps?.takeIf { it.isNotBlank() }?.let { json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
        val m = r.method.value
        val p = chemin.trim('/').split('/')
        return try {
            val (statut, contenu) = router(compte, m, p, o, r.url.parameters["withCopies"] == "1")
            repondre(statut, contenu)
        } catch (e: Refus) {
            erreur(e.statut, e.code)
        }
    }

    private class Refus(val statut: Int, val code: String) : Exception(code)

    private fun router(compte: String, m: String, p: List<String>, o: JsonObject, avecCopies: Boolean): Pair<Int, String> = when {
        p == listOf("auth", "me") -> 200 to profil(compte)
        p == listOf("workspaces") && m == "GET" -> 200 to """{"workspaces": [${espaces(compte)}]}"""
        p == listOf("workspaces") && m == "POST" -> {
            val e = Ecole(id("ecole"), o.texte("name"), mutableMapOf(compte to "responsable"))
            ecoles += e
            201 to espace(e, "responsable")
        }
        p == listOf("invitations", "redeem") -> {
            val (ecole, role) = cles[o.texte("key")] ?: throw Refus(422, "invalid_invitation")
            val e = ecoles.first { it.id == ecole }
            if (role == "etudiant") {
                if ((ecole to compte) in inscrits) throw Refus(409, "already_enrolled")
                inscrits[ecole to compte] = null
            } else e.membres[compte] = role
            200 to """{"workspace": ${espace(e, role)}}"""
        }
        p.getOrNull(0) == "student" -> etudiant(compte, m, p.drop(1), o)
        p.getOrNull(0) == "workspaces" -> enseignant(compte, m, p[1], p.drop(2), o, avecCopies)
        else -> throw Refus(404, "not_found")
    }

    private fun etudiant(compte: String, m: String, p: List<String>, o: JsonObject): Pair<Int, String> = when {
        p == listOf("schools") -> 200 to """{"schools": [${inscrits.keys.filter { it.second == compte }.joinToString { ecoleEtudiant(it.first, compte) }}]}"""
        p.size == 2 && p[0] == "schools" && m == "PATCH" -> {
            if ((p[1] to compte) !in inscrits) throw Refus(404, "school_not_found")
            inscrits[p[1] to compte] = o.texte("studentNumber")
            200 to ecoleEtudiant(p[1], compte)
        }
        p.size == 2 && p[0] == "schools" && m == "DELETE" -> {
            inscrits.remove(p[1] to compte) ?: if ((p[1] to compte) !in inscrits) throw Refus(404, "school_not_found") else Unit
            204 to ""
        }
        p == listOf("exams") -> 200 to """{"exams": [${examensVisibles(compte).joinToString { examenEtudiant(it, compte) }}]}"""
        p.size == 2 && p[0] == "exams" -> 200 to examenEtudiant(examenVisible(compte, p[1]), compte)
        p.size == 3 && p[0] == "exams" && p[2] == "submission" && m == "POST" -> {
            val x = examenVisible(compte, p[1])
            if (!ouvert(x)) throw Refus(409, if (maintenant < Instant.parse(x.saisie.opensAt)) "exam_not_open" else "exam_closed")
            val copie = o.texte("copy")
            val animaux = json.parseToJsonElement(copie).jsonObject["animals"]?.jsonArray
            if (animaux?.size != 1 || animaux[0].jsonObject["consultations"]?.jsonArray.isNullOrEmpty()) throw Refus(422, "validation_error")
            o["studentNumber"]?.jsonPrimitive?.contentOrNull?.let { inscrits[x.ecole to compte] = it }
            val date = maintenant.toString()
            val r = remises.firstOrNull { it.examen == x.id && it.etudiant == compte }
            if (r == null) remises += Remise(id("remise"), x.id, compte, 1, copie, date, date, inscrits[x.ecole to compte])
            else { r.attempt++; r.copie = copie; r.date = date; r.numero = inscrits[x.ecole to compte] }
            201 to examenEtudiant(x, compte)
        }
        else -> throw Refus(404, "not_found")
    }

    private fun enseignant(compte: String, m: String, ecoleId: String, p: List<String>, o: JsonObject, avecCopies: Boolean): Pair<Int, String> {
        val ecole = ecoles.firstOrNull { it.id == ecoleId }
        val role = ecole?.membres?.get(compte) ?: throw Refus(404, "workspace_not_found")
        fun ecrire() { if (role !in setOf("responsable", "veterinaire")) throw Refus(403, "forbidden") }
        fun examen(id: String) = examens.firstOrNull { it.id == id && it.ecole == ecoleId } ?: throw Refus(404, "exam_not_found")
        return when {
            p == listOf("invitations") && m == "POST" -> {
                ecrire()
                val cle = "CLE-${++compteur}"
                cles[cle] = ecoleId to o.texte("role")
                201 to """{"id": "inv", "role": "${o.texte("role")}", "key": "$cle", "maxUses": ${o["maxUses"]?.jsonPrimitive?.intOrNull ?: 1}}"""
            }
            p == listOf("students") -> {
                ecrire()
                200 to """{"students": [${inscrits.filterKeys { it.first == ecoleId }.entries.joinToString {
                    json.encodeToString(EtudiantInscrit.serializer(), EtudiantInscrit(it.key.second, noms.getValue(it.key.second),
                            comptes.entries.first { c -> c.value == it.key.second }.key, it.value))
                }}]}"""
            }
            p == listOf("student-groups") && groupes != null -> 200 to """{"groups": [${groupes!!.joinToString { json.encodeToString(GroupeEtudiants.serializer(), it) }}]}"""
            p == listOf("exams") && m == "GET" -> 200 to """{"exams": [${examens.filter { it.ecole == ecoleId }.joinToString { examenEnseignant(it) }}]}"""
            p == listOf("exams") && m == "POST" -> {
                ecrire()
                val x = Examen(id("examen"), ecoleId, json.decodeFromJsonElement(SaisieExamen.serializer(), o))
                examens += x
                201 to examenEnseignant(x)
            }
            p.size == 2 && m == "PATCH" -> {
                ecrire()
                val x = examen(p[1])
                val saisie = json.decodeFromJsonElement(SaisieExamen.serializer(), o)
                if (saisie.rowVersion != x.version) throw Refus(409, "exam_version_mismatch")
                // Champ absent : réservation inchangée
                x.saisie = if (saisie.groupIds == null) saisie.copy(groupIds = x.saisie.groupIds) else saisie
                x.version++
                200 to examenEnseignant(x)
            }
            p.size == 3 && p[2] == "submissions" -> {
                val x = examen(p[1])
                200 to """{"submissions": [${remises.filter { it.examen == x.id }.joinToString { copie(it, avecCopies) }}]}"""
            }
            p.size == 3 && p[2] == "results" && m == "PUT" -> {
                ecrire()
                val x = examen(p[1])
                val envoyees = json.decodeFromJsonElement(ListSerializer(NoteAEnvoyer.serializer()), o["results"]!!)
                var perimees = 0
                for (n in envoyees) {
                    val r = remises.firstOrNull { it.id == n.submissionId && it.examen == x.id } ?: throw Refus(422, "validation_error")
                    // Remise notée : celle de la copie chargée par l'enseignant (jamais une remise future)
                    if (n.attempt < 1 || n.attempt > r.attempt) throw Refus(422, "validation_error")
                    if (n.attempt < r.attempt) perimees++
                    notes[r.id] = Note(n, n.attempt)
                }
                200 to """{"saved": ${envoyees.size}, "outdated": $perimees, "exam": ${examenEnseignant(x)}}"""
            }
            p.size == 4 && p[2] == "results" && p[3] == "publish" -> {
                ecrire()
                val x = examen(p[1])
                // Publication après la clôture seulement
                if (m == "POST" && ouvert(x)) throw Refus(409, "exam_still_open")
                x.notesPubliees = if (m == "POST") maintenant.toString() else null
                200 to examenEnseignant(x)
            }
            else -> throw Refus(404, "not_found")
        }
    }

    // --- Formes de l'API ---------------------------------------------------------------------

    private fun JsonObject.texte(cle: String) = this[cle]?.jsonPrimitive?.contentOrNull ?: throw Refus(422, "validation_error")

    private fun ouvert(x: Examen) = x.saisie.status == EtatExamen.PUBLIE &&
            maintenant >= Instant.parse(x.saisie.opensAt) && maintenant < Instant.parse(x.saisie.closesAt)

    private fun examensVisibles(compte: String) = examens.filter { (it.ecole to compte) in inscrits && it.saisie.status != EtatExamen.BROUILLON }

    private fun examenVisible(compte: String, id: String) = examensVisibles(compte).firstOrNull { it.id == id } ?: throw Refus(404, "exam_not_found")

    private fun note(r: Remise): NotePubliee? = notes[r.id]?.let {
        NotePubliee(it.note.score, it.note.maxScore, it.note.detail, it.note.comment, it.attempt, it.attempt < r.attempt)
    }

    private fun examenEnseignant(x: Examen) = json.encodeToString(ExamenEnLigne.serializer(), ExamenEnLigne(
            id = x.id, workspaceId = x.ecole, examCode = x.saisie.examCode, exerciseCode = x.saisie.exerciseCode,
            title = x.saisie.title, instructions = x.saisie.instructions, opensAt = x.saisie.opensAt, closesAt = x.saisie.closesAt,
            status = x.saisie.status, open = ouvert(x), gradesPublished = x.notesPubliees != null, gradesPublishedAt = x.notesPubliees,
            submissions = remises.count { it.examen == x.id }, results = remises.count { it.examen == x.id && it.id in notes },
            rowVersion = x.version, groupRestricted = x.saisie.groupIds.orEmpty().isNotEmpty(), groupIds = x.saisie.groupIds.orEmpty()
    ))

    private fun examenEtudiant(x: Examen, compte: String): String {
        val r = remises.firstOrNull { it.examen == x.id && it.etudiant == compte }
        return json.encodeToString(ExamenEtudiant.serializer(), ExamenEtudiant(
                id = x.id, schoolId = x.ecole, schoolName = ecoles.first { it.id == x.ecole }.nom,
                examCode = x.saisie.examCode, exerciseCode = x.saisie.exerciseCode, title = x.saisie.title,
                instructions = x.saisie.instructions, opensAt = x.saisie.opensAt, closesAt = x.saisie.closesAt,
                status = x.saisie.status, open = ouvert(x), gradesPublished = x.notesPubliees != null,
                submission = r?.let { RemiseEtudiant(it.attempt, it.premiere, it.date, it.copie.length, "copie") },
                // La note n'est visible de l'étudiant qu'après publication
                result = r?.takeIf { x.notesPubliees != null && !ouvert(x) }?.let { note(it) }
        ))
    }

    private fun copie(r: Remise, avecCopie: Boolean) = json.encodeToString(CopieRemise.serializer(), CopieRemise(
            id = r.id, studentUserId = r.etudiant, displayName = noms[r.etudiant],
            email = comptes.entries.first { it.value == r.etudiant }.key, studentNumber = r.numero,
            attempt = r.attempt, firstSubmittedAt = r.premiere, submittedAt = r.date, bytes = r.copie.length,
            result = note(r), copy = r.copie.takeIf { avecCopie }
    ))

    private fun ecoleEtudiant(ecole: String, compte: String) = json.encodeToString(EcoleEtudiant.serializer(),
            EcoleEtudiant(ecole, ecoles.first { it.id == ecole }.nom, inscrits[ecole to compte]))

    private fun espace(e: Ecole, role: String) = """{"id": "${e.id}", "type": "ecole", "name": "${e.nom}", "role": "$role"}"""

    private fun espaces(compte: String) = (listOf("""{"id": "perso-$compte", "type": "personal", "name": "Mon espace", "role": "responsable"}""") +
            ecoles.filter { compte in it.membres }.map { espace(it, it.membres.getValue(compte)) }).joinToString()

    private fun profil(compte: String) = """{"user": {"id": "$compte", "email": "${comptes.entries.first { it.value == compte }.key}",
        "displayName": "${noms[compte]}", "status": "active"}, "status": "active", "workspaces": [${espaces(compte)}], "csrfToken": "$csrf"}"""
}
