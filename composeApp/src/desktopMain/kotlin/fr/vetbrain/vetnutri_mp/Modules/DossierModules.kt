package fr.vetbrain.vetnutri_mp.Modules

import androidx.room.useReaderConnection
import androidx.sqlite.SQLiteStatement
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.EquationSource
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.RoomRepositories
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Un animal de la base, pour le choisir dans une liste ou le retrouver par son nom. */
internal data class AnimalResume(
    val id: String, val nom: String, val dossier: String, val race: String, val proprietaire: String, val troupeau: Boolean,
    val consultations: Int, val derniere: LocalDate?
)

internal data class ConsultationResume(val id: String, val date: LocalDate?, val objet: String, val rations: Int)

/** Une ration de la base, toutes consultations confondues, pour la ranger dans un groupe. */
internal data class RationResume(
    val id: String, val consultationId: String, val animalId: String, val animal: String, val date: LocalDate?, val nom: String,
    /** Noms des aliments : une ration se cherche aussi par ce qu'elle contient. */
    val aliments: String
)

internal data class Pesee(val date: LocalDate, val poids: Double)

/** Consultation d'un animal, avec tout ce qu'un document peut en montrer. */
internal class DossierConsultation(
    val animal: AnimalEv,
    val consultation: ConsultationEv,
    /** Toutes les consultations de l'animal, de la plus ancienne à la plus récente ; sans date à la fin. */
    val consultations: List<ConsultationEv>,
    val pesees: List<Pesee>,
    val rations: List<Ration>,
    /** Dans l'ordre des rations ; vide pour un troupeau, dont l'analyse se fait groupe par groupe dans l'application. */
    val analyses: List<AnalyseRation>,
    val referentiel: String?,
    val referentielsMaladie: List<String>,
    val motsCles: List<String>,
    /** Conseils choisis pour l'ordonnance, puis ceux écrits pour cette seule consultation. */
    val conseils: List<HtmlSection>
) {
    /** Rang (à partir de 0) de la ration désignée par « ration2. », la première sinon ; null si elle n'existe pas. */
    fun rang(numero: Int?): Int? = ((numero ?: 1) - 1).takeIf { it in rations.indices }
}

/** Lecture d'une base pour les documents ; ne la modifie jamais. À refaire quand la base change. */
internal class SourceModules(private val database: AppDatabase) {
    private val depots = RoomRepositories(database)
    private val equations: EquationSource = depots.equationRepository
    private val animauxLus = mutableMapOf<String, Pair<AnimalEv, List<ConsultationEv>>>()
    private val references = mutableMapOf<String, ReferenceEv?>()
    private val dossiers = mutableMapOf<String, DossierConsultation>()
    private var listeAnimaux: List<AnimalResume>? = null
    private var conseilsActifs: List<HtmlSection>? = null
    private var listeRations: List<RationResume>? = null

    private suspend fun <T> lire(sql: String, vararg parametres: String, ligne: (SQLiteStatement) -> T): List<T> =
        withContext(AppDispatchers.IO) {
            database.useReaderConnection { connexion ->
                connexion.usePrepared(sql) { s ->
                    parametres.forEachIndexed { i, p -> s.bindText(i + 1, p) }
                    buildList { while (s.step()) add(ligne(s)) }
                }
            }
        }

    private fun SQLiteStatement.texte(i: Int): String = if (isNull(i)) "" else getText(i)
    private fun SQLiteStatement.date(i: Int): LocalDate? = texte(i).take(10).let { if (it.isBlank()) null else LocalDate.parseOrNull(it) }
    private fun LocalDate.Companion.parseOrNull(t: String): LocalDate? = LocalDate.Formats.ISO.parseOrNull(t)

    /** Fichier de la base et ce qui y change à chaque écriture ; null pour une base en mémoire. */
    suspend fun etat(): String? {
        val base = lire("PRAGMA database_list") { s -> s.texte(1) to s.texte(2) }.firstOrNull { it.first == "main" }?.second.orEmpty()
        if (base.isEmpty()) return null
        return listOf(base, "$base-wal").map { File(it) }.filter { it.length() > 0 }.joinToString("\n", "$base\n") { "${it.length()} ${it.lastModified()}" }
    }

    suspend fun animaux(): List<AnimalResume> = listeAnimaux ?: lire(
        """SELECT a.uuid, a.nom, a.id, a.race, a.ownerName, a.herdTypesJson IS NOT NULL, COUNT(c.uuid), MAX(NULLIF(c.date, ''))
           FROM ANIMALS a LEFT JOIN CONSULTATIONS c ON c.idAnim = a.uuid GROUP BY a.uuid ORDER BY a.rowid"""
    ) { s ->
        AnimalResume(s.texte(0), s.texte(1), s.texte(2), s.texte(3), s.texte(4), s.getLong(5) == 1L, s.getLong(6).toInt(), s.date(7))
    }.sortedBy { Recherche.normaliser(it.nom) }.also { listeAnimaux = it }

    suspend fun consultations(animalId: String): List<ConsultationResume> = lire(
        """SELECT c.uuid, c.date, c.objectConsult, (SELECT COUNT(*) FROM RATIONS r WHERE r.idConsult = c.uuid)
           FROM CONSULTATIONS c WHERE c.idAnim = ? ORDER BY c.rowid""", animalId
    ) { s -> ConsultationResume(s.texte(0), s.date(1), s.texte(2), s.getLong(3).toInt()) }.parDate { it.date }

    /** Rations analysables : celles d'un troupeau n'en sont pas. */
    suspend fun rations(): List<RationResume> = listeRations ?: lire(
        """SELECT r.uuid, c.uuid, a.uuid, a.nom, c.date, r.name, GROUP_CONCAT(f.nameDef, ' ')
           FROM RATIONS r JOIN CONSULTATIONS c ON c.uuid = r.idConsult JOIN ANIMALS a ON a.uuid = c.idAnim
                LEFT JOIN ALIMENTS l ON l.refRation = r.uuid LEFT JOIN FOOD f ON f.uuid = l.refAlimUnif
           WHERE a.herdTypesJson IS NULL GROUP BY r.uuid ORDER BY r.rowid"""
    ) { s -> RationResume(s.texte(0), s.texte(1), s.texte(2), s.texte(3), s.date(4), s.texte(5), s.texte(6)) }
        .parDate { it.date }.sortedBy { Recherche.normaliser(it.animal) }.also { listeRations = it }

    /** Animal désigné par son identifiant, son numéro de dossier ou son nom. */
    suspend fun trouver(animal: String): AnimalResume {
        val tous = animaux()
        val cherche = Recherche.normaliser(animal)
        val trouves = tous.filter { it.id == animal }
            .ifEmpty { tous.filter { it.dossier.isNotBlank() && Recherche.normaliser(it.dossier) == cherche } }
            .ifEmpty { tous.filter { Recherche.normaliser(it.nom) == cherche } }
        if (trouves.size == 1) return trouves.single()
        if (trouves.isEmpty()) throw ErreurModule(translate("documents.erreur.animalInconnu", animal))
        throw ErreurModule(
            translate("documents.erreur.animauxHomonymes", animal, trouves.joinToString(" ; ") { "${it.nom} (${it.dossier.ifBlank { it.id }})" })
        )
    }

    /** [consultation] : identifiant, date « 2025-06-16 » ou « 16/06/2025 » ; vide : la dernière. */
    suspend fun dossier(animalId: String, consultation: String = ""): DossierConsultation {
        val (animal, toutes) = lireAnimal(animalId) ?: throw ErreurModule(translate("documents.erreur.animalInconnu", animalId))
        if (toutes.isEmpty()) throw ErreurModule(translate("documents.erreur.sansConsultation", animal.nom))
        val choisie = if (consultation.isBlank()) {
            val derniere = toutes.mapNotNull { it.date }.maxOrNull()
            toutes.last { it.date == derniere }
        } else {
            val date = consultation.split('/').takeIf { it.size == 3 }?.reversed()?.joinToString("-") { it.padStart(2, '0') } ?: consultation
            toutes.firstOrNull { it.uuid == consultation } ?: toutes.filter { it.date.toString() == date }.let { memeJour ->
                memeJour.singleOrNull() ?: throw ErreurModule(
                    if (memeJour.isEmpty()) translate("documents.erreur.consultationInconnue", animal.nom, consultation)
                    else translate("documents.erreur.consultationsMemeJour", animal.nom, consultation, memeJour.joinToString(", ") { it.uuid })
                )
            }
        }
        return dossiers.getOrPut(choisie.uuid) { construire(animal, choisie, toutes) }
    }

    /** Dossier de chaque consultation de l'animal, pour suivre une valeur dans le temps. */
    suspend fun historique(d: DossierConsultation): List<DossierConsultation> =
        d.consultations.map { c -> dossiers.getOrPut(c.uuid) { construire(d.animal, c, d.consultations) } }

    /** Analyses des rations demandées ; une ration absente de la base, ou d'un troupeau, n'y est pas. */
    suspend fun analyses(ids: Collection<String>): Map<String, Pair<RationResume, AnalyseRation>> {
        val connues = rations().filter { it.id in ids }
        return connues.groupBy { it.animalId to it.consultationId }.flatMap { (cle, rations) ->
            val d = dossier(cle.first, cle.second)
            rations.mapNotNull { r -> d.analyses.firstOrNull { it.ration.uuid == r.id }?.let { r.id to (r to it) } }
        }.toMap()
    }

    private suspend fun lireAnimal(id: String): Pair<AnimalEv, List<ConsultationEv>>? = animauxLus[id] ?: run {
        val animal = depots.animalRepository.getAnimalById(id) ?: return null
        (animal to depots.consultationRepository.getConsultationsForAnimal(id).parDate { it.date }).also { animauxLus[id] = it }
    }

    private suspend fun construire(animal: AnimalEv, c: ConsultationEv, toutes: List<ConsultationEv>): DossierConsultation {
        val generale = c.referenceGeneraleId?.takeIf { it.isNotBlank() }?.let { reference(it) }
        val maladies = c.referencesMaladies.mapNotNull { reference(it) }
        val rations = ranger(c.rations)
        val motsCles = if (c.keywordIds.isEmpty()) emptyList() else {
            val tous = depots.consultationRepository.getAllKeywords().associate { it.uuid to it.label }
            c.keywordIds.mapNotNull { tous[it] }
        }
        val analyses = if (animal.typesTroupeau != null) emptyList()
        else rations.map { analyserRation(c, it, generale ?: maladies.firstOrNull(), maladies, equations) }
        // Le poids d'une consultation est aussi une pesée ; la pesée saisie ce jour-là l'emporte
        val pesees = (animal.weightHistory.map { Pesee(it.date, it.value) } +
            toutes.mapNotNull { x -> x.date?.let { date -> x.weight?.let { Pesee(date, it) } } })
            .filter { it.poids > 0 }.distinctBy { it.date }.sortedBy { it.date }
        return DossierConsultation(
            animal, c, toutes, pesees, rations, analyses, generale?.nom, maladies.map { it.nom }, motsCles, conseils(c)
        )
    }

    private suspend fun conseils(c: ConsultationEv): List<HtmlSection> {
        val choisis = if (c.prescriptionSelectedConseilIds.isEmpty()) emptyList()
        else (conseilsActifs ?: depots.conseilRepository.getConseilsActifs().getOrThrow().also { conseilsActifs = it })
            .filter { it.id in c.prescriptionSelectedConseilIds }
        return choisis + c.prescriptionLocalHtmlSections
    }

    private suspend fun reference(id: String): ReferenceEv? = references.getOrPut(id) { depots.referenceRepository.getReferenceEvById(id) }

    /** Ration actuelle d'abord, puis par nom, chaque étape d'un plan évolutif derrière sa ration. */
    private fun ranger(rations: List<Ration>): List<Ration> {
        fun nom(r: Ration) = (if (r.actual) "0 " else "1 ") + Recherche.normaliser(r.name)
        val parId = rations.associateBy { it.uuid }
        return rations.sortedWith(
            compareBy({ nom(parId[it.refRationParente] ?: it) }, { !it.refRationParente.isNullOrBlank() }, { it.number }, { nom(it) })
        )
    }

    private fun <T> List<T>.parDate(date: (T) -> LocalDate?): List<T> = sortedWith(compareBy(nullsLast()) { date(it) })
}
