package fr.vetbrain.vetnutri_mp.Examens

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * Appel de l'API (`/api/v1`) avec la session ouverte : [fr.vetbrain.vetnutri_mp.Sync.SyncApiClient]
 * (applications installées) ou [fr.vetbrain.vetnutri_mp.EnLigne.ClientApiEnLigne] (version web).
 * Renvoie le corps de la réponse (vide pour 204) ; une erreur de l'API lève
 * [fr.vetbrain.vetnutri_mp.Sync.ApiException], un serveur injoignable
 * [fr.vetbrain.vetnutri_mp.Sync.ReseauException].
 */
interface AppelApi {
    suspend fun appelJson(methode: String, chemin: String, corps: String? = null): String
}

/**
 * Notation d'examen en ligne vue de l'application (compte connecté) : côté étudiant (écoles,
 * examens ouverts, remise de la copie, note publiée) et côté enseignant (examens de l'école,
 * copies remises, notes et publication, clé d'inscription des étudiants).
 */
interface ServiceExamens {
    // Étudiant
    suspend fun ecolesEtudiant(): List<EcoleEtudiant>
    /** Inscription par la clé de l'école ; renvoie le nom de l'école. */
    suspend fun rejoindreEcole(cle: String): String
    suspend fun quitterEcole(ecoleId: String)
    suspend fun definirNumeroEtudiant(ecoleId: String, numero: String): EcoleEtudiant
    suspend fun examensEtudiant(): List<ExamenEtudiant>
    /** Rend la copie (ou remplace la précédente, avant la clôture). */
    suspend fun rendreCopie(examenId: String, copieJson: String, numeroEtudiant: String?): ExamenEtudiant

    // Enseignant
    /** Écoles dont le compte est membre (avec son rôle). */
    suspend fun ecolesEnseignant(): List<EspaceApi>
    /** Crée une école (le compte en devient responsable). */
    suspend fun creerEcole(nom: String): EspaceApi

    /** Dépose une demande de création d'école, validée par un administrateur du site. */
    suspend fun demanderEcole(nom: String)
    suspend fun examens(ecoleId: String): List<ExamenEnLigne>
    suspend fun creerExamen(ecoleId: String, saisie: SaisieExamen): ExamenEnLigne
    suspend fun modifierExamen(ecoleId: String, examenId: String, saisie: SaisieExamen): ExamenEnLigne
    suspend fun supprimerExamen(ecoleId: String, examenId: String)
    suspend fun copiesRemises(ecoleId: String, examenId: String, avecCopies: Boolean): List<CopieRemise>
    suspend fun enregistrerNotes(ecoleId: String, examenId: String, notes: List<NoteAEnvoyer>): NotesEnregistrees
    /** Publie (après la clôture seulement : 409 exam_still_open avant) ou dépublie les notes. */
    suspend fun publierNotes(ecoleId: String, examenId: String, publier: Boolean): ExamenEnLigne
    suspend fun etudiants(ecoleId: String): List<EtudiantInscrit>
    /** Groupes d'étudiants de l'école. 404 : serveur antérieur. */
    suspend fun groupes(ecoleId: String): List<GroupeEtudiants> = emptyList()
    suspend fun creerCleEtudiants(ecoleId: String, joursValidite: Int, utilisations: Int): CleInvitationEtudiants
}

/** [ServiceExamens] par l'API, pour les deux clients (voir [AppelApi]). */
class ClientExamens(private val api: AppelApi) : ServiceExamens {

    private suspend fun <T> lire(methode: String, chemin: String, lecteur: KSerializer<T>, corps: String? = null): T {
        val texte = api.appelJson(methode, chemin, corps)
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException(translate("sync.erreur.reponse"), e)
        }
    }

    private fun <T> encoder(serialiseur: KSerializer<T>, valeur: T): String = json.encodeToString(serialiseur, valeur)

    private fun s(valeur: String) = valeur.encodeURLPathPart()

    override suspend fun ecolesEtudiant(): List<EcoleEtudiant> =
            lire("GET", "/student/schools", ReponseEcolesEtudiant.serializer()).schools

    override suspend fun rejoindreEcole(cle: String): String =
            lire("POST", "/invitations/redeem", ReponseRejoindre.serializer(), encoder(CorpsCle.serializer(), CorpsCle(cle.trim()))).workspace.name

    override suspend fun quitterEcole(ecoleId: String) {
        api.appelJson("DELETE", "/student/schools/${s(ecoleId)}")
    }

    override suspend fun definirNumeroEtudiant(ecoleId: String, numero: String): EcoleEtudiant =
            lire("PATCH", "/student/schools/${s(ecoleId)}", EcoleEtudiant.serializer(), encoder(CorpsNumero.serializer(), CorpsNumero(numero.trim())))

    override suspend fun examensEtudiant(): List<ExamenEtudiant> =
            lire("GET", "/student/exams", ReponseExamensEtudiant.serializer()).exams

    override suspend fun rendreCopie(examenId: String, copieJson: String, numeroEtudiant: String?): ExamenEtudiant =
            lire("POST", "/student/exams/${s(examenId)}/submission", ExamenEtudiant.serializer(),
                    encoder(CorpsRemise.serializer(), CorpsRemise(copieJson, numeroEtudiant?.trim()?.takeIf { it.isNotEmpty() })))

    override suspend fun ecolesEnseignant(): List<EspaceApi> =
            lire("GET", "/workspaces", ReponseEspacesExamens.serializer()).workspaces.filter { it.type == TYPE_ECOLE }

    override suspend fun creerEcole(nom: String): EspaceApi =
            lire("POST", "/workspaces", EspaceApi.serializer(),
                    encoder(CorpsEcole.serializer(), CorpsEcole(TYPE_ECOLE, nom.trim())))

    override suspend fun demanderEcole(nom: String) {
        api.appelJson("POST", "/workspace-requests", encoder(CorpsEcole.serializer(), CorpsEcole(TYPE_ECOLE, nom.trim())))
    }

    override suspend fun examens(ecoleId: String): List<ExamenEnLigne> =
            lire("GET", "/workspaces/${s(ecoleId)}/exams", ReponseExamens.serializer()).exams

    override suspend fun creerExamen(ecoleId: String, saisie: SaisieExamen): ExamenEnLigne =
            lire("POST", "/workspaces/${s(ecoleId)}/exams", ExamenEnLigne.serializer(), encoder(SaisieExamen.serializer(), saisie.copy(rowVersion = null)))

    override suspend fun modifierExamen(ecoleId: String, examenId: String, saisie: SaisieExamen): ExamenEnLigne =
            lire("PATCH", "/workspaces/${s(ecoleId)}/exams/${s(examenId)}", ExamenEnLigne.serializer(), encoder(SaisieExamen.serializer(), saisie))

    override suspend fun supprimerExamen(ecoleId: String, examenId: String) {
        api.appelJson("DELETE", "/workspaces/${s(ecoleId)}/exams/${s(examenId)}")
    }

    /**
     * Avec les copies, le serveur répond par pages bornées en volume (`nextOffset` : page suivante) :
     * elles sont lues l'une après l'autre.
     */
    override suspend fun copiesRemises(ecoleId: String, examenId: String, avecCopies: Boolean): List<CopieRemise> {
        val chemin = "/workspaces/${s(ecoleId)}/exams/${s(examenId)}/submissions"
        if (!avecCopies) return lire("GET", chemin, ReponseCopiesRemises.serializer()).submissions
        val copies = mutableListOf<CopieRemise>()
        var debut = 0
        while (true) {
            val page = lire("GET", "$chemin?withCopies=1&offset=$debut", ReponseCopiesRemises.serializer())
            copies += page.submissions
            // Une page suivante qui n'avance pas (réponse incohérente) arrête la lecture.
            val suite = page.nextOffset?.takeIf { it > debut } ?: break
            debut = suite
        }
        return copies
    }

    override suspend fun enregistrerNotes(ecoleId: String, examenId: String, notes: List<NoteAEnvoyer>): NotesEnregistrees =
            lire("PUT", "/workspaces/${s(ecoleId)}/exams/${s(examenId)}/results", NotesEnregistrees.serializer(),
                    encoder(CorpsNotes.serializer(), CorpsNotes(notes)))

    override suspend fun publierNotes(ecoleId: String, examenId: String, publier: Boolean): ExamenEnLigne =
            lire(if (publier) "POST" else "DELETE", "/workspaces/${s(ecoleId)}/exams/${s(examenId)}/results/publish",
                    ExamenEnLigne.serializer(), if (publier) "{}" else null)

    override suspend fun etudiants(ecoleId: String): List<EtudiantInscrit> =
            lire("GET", "/workspaces/${s(ecoleId)}/students", ReponseEtudiants.serializer()).students

    override suspend fun groupes(ecoleId: String): List<GroupeEtudiants> =
            lire("GET", "/workspaces/${s(ecoleId)}/student-groups", ReponseGroupes.serializer()).groups

    override suspend fun creerCleEtudiants(ecoleId: String, joursValidite: Int, utilisations: Int): CleInvitationEtudiants {
        val expiration = Clock.System.now() + joursValidite.coerceIn(1, 365).days
        // Secondes entières (format accepté par le serveur : ISO 8601 UTC)
        val iso = kotlin.time.Instant.fromEpochSeconds(expiration.epochSeconds).toString()
        return lire("POST", "/workspaces/${s(ecoleId)}/invitations", CleInvitationEtudiants.serializer(),
                encoder(CorpsInvitation.serializer(), CorpsInvitation(ROLE_ETUDIANT, iso, utilisations.coerceIn(1, 10000))))
    }

    @Serializable
    private data class CorpsEcole(val type: String, val name: String)

    @Serializable
    private data class ReponseEspacesExamens(val workspaces: List<EspaceApi> = emptyList())

    companion object {
        const val TYPE_ECOLE = "ecole"
        const val ROLE_ETUDIANT = "etudiant"
        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    }
}
