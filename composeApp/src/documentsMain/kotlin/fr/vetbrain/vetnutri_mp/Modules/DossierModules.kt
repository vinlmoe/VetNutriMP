package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.ConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Utils.Recherche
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

/** Dépôts où lire ce qu'un document montre. */
internal class DepotsDocuments(
    val animaux: AnimalRepository, val consultations: ConsultationRepository, val aliments: FoodRepository,
    val referentiels: ReferenceEvRepositoryInterface, val equations: EquationRepository, val conseils: ConseilRepository
)

/** Lecture d'une base pour les documents ; ne la modifie jamais. À refaire quand la base change. */
internal abstract class SourceModules(val depots: DepotsDocuments) {
    private val animauxLus = mutableMapOf<String, Pair<AnimalEv, List<ConsultationEv>>>()
    private val references = mutableMapOf<String, ReferenceEv?>()
    private val dossiers = mutableMapOf<String, DossierConsultation>()
    private var listeAnimaux: List<AnimalResume>? = null
    private var conseilsActifs: List<HtmlSection>? = null
    private var listeRations: List<RationResume>? = null

    /** Ce qui change à chaque écriture ; null si la base ne le dit pas. */
    abstract suspend fun etat(): String?

    protected abstract suspend fun lireAnimaux(): List<AnimalResume>
    protected abstract suspend fun lireConsultations(animalId: String): List<ConsultationResume>

    /** Rations analysables : celles d'un troupeau n'en sont pas. */
    protected abstract suspend fun lireRations(): List<RationResume>

    suspend fun animaux(): List<AnimalResume> = listeAnimaux ?: lireAnimaux().sortedBy { Recherche.normaliser(it.nom) }.also { listeAnimaux = it }

    suspend fun consultations(animalId: String): List<ConsultationResume> = lireConsultations(animalId).parDate { it.date }

    suspend fun rations(): List<RationResume> =
        listeRations ?: lireRations().parDate { it.date }.sortedBy { Recherche.normaliser(it.animal) }.also { listeRations = it }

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
        val animal = depots.animaux.getAnimalById(id) ?: return null
        (animal to depots.consultations.getConsultationsForAnimal(id).parDate { it.date }).also { animauxLus[id] = it }
    }

    private suspend fun construire(animal: AnimalEv, c: ConsultationEv, toutes: List<ConsultationEv>): DossierConsultation {
        val generale = c.referenceGeneraleId?.takeIf { it.isNotBlank() }?.let { reference(it) }
        val maladies = c.referencesMaladies.mapNotNull { reference(it) }
        val rations = ranger(c.rations)
        val motsCles = if (c.keywordIds.isEmpty()) emptyList() else {
            val tous = depots.consultations.getAllKeywords().associate { it.uuid to it.label }
            c.keywordIds.mapNotNull { tous[it] }
        }
        val analyses = if (animal.typesTroupeau != null) emptyList()
        else rations.map { analyserRation(c, it, generale ?: maladies.firstOrNull(), maladies, depots.equations) }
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
        else (conseilsActifs ?: depots.conseils.getConseilsActifs().getOrThrow().also { conseilsActifs = it })
            .filter { it.id in c.prescriptionSelectedConseilIds }
        return choisis + c.prescriptionLocalHtmlSections
    }

    private suspend fun reference(id: String): ReferenceEv? = references.getOrPut(id) { depots.referentiels.getReferenceEvById(id) }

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

/** Date d'une ligne de la base ; null si elle est vide ou illisible. */
internal fun dateDe(texte: String): LocalDate? = texte.take(10).takeIf { it.isNotBlank() }?.let { LocalDate.Formats.ISO.parseOrNull(it) }
