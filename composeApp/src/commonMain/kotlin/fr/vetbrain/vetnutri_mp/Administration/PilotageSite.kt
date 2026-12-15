package fr.vetbrain.vetnutri_mp.Administration

import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.Csv
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * Pilotage et statistiques du site (`GET /admin/stats`, `server/src/Admin/SiteStatistics.php`) :
 * ce qui attend une décision d'un administrateur, et des nombres d'usage. Le serveur n'envoie que
 * des nombres et des dates : ni nom, ni adresse, ni identifiant, ni détail par espace.
 */

/** Une file d'attente : nombre d'éléments et date du plus ancien. */
@Serializable
data class FileAttente(val count: Int = 0, val oldestAt: String? = null)

@Serializable
data class FilesAttente(
        /** Inscriptions à valider. */
        val accounts: FileAttente = FileAttente(),
        /** Changements de type de compte demandés. */
        val professionRequests: FileAttente = FileAttente(),
        /** Demandes de création d'une clinique ou d'un établissement. */
        val workspaceRequests: FileAttente = FileAttente(),
        /** Propositions pour la base partagée à décider. */
        val proposals: FileAttente = FileAttente(),
        /** Propositions dont l'auteur doit fournir un complément (rien à faire pour l'administrateur). */
        val proposalsNeedingInfo: FileAttente = FileAttente(),
        /** Changements décidés, pas encore publiés. */
        val catalogChanges: FileAttente = FileAttente()
)

@Serializable
data class StatComptes(
        val total: Int = 0,
        val byStatus: Map<String, Int> = emptyMap(),
        /** Comptes actifs par type de compte. */
        val byProfession: Map<String, Int> = emptyMap(),
        val admins: Int = 0,
        val totp: Int = 0,
        val invitedOnly: Int = 0,
        val neverLoggedIn: Int = 0,
        /** Comptes actifs vus (connexion ou requête d'une session) depuis 7, 30 et 90 jours. */
        val active7: Int = 0,
        val active30: Int = 0,
        val active90: Int = 0,
        /** Délai moyen entre l'adresse confirmée et la validation, sur 90 jours ; null sans validation. */
        val validationDelayHours: Double? = null
) {
    val actifs: Int get() = byStatus[StatutCompte.ACTIF] ?: 0
}

@Serializable
data class StatEspaces(
        val byType: Map<String, Int> = emptyMap(),
        /** Membres des cliniques et des établissements (un compte compte une fois par organisation). */
        val organisationMembers: Int = 0,
        val students: Int = 0,
        /** Espaces où une fiche a été écrite depuis 30 jours. */
        val active30: Int = 0
)

@Serializable
data class StatDonnees(
        val animals: Int = 0,
        val herds: Int = 0,
        val consultations: Int = 0,
        val rations: Int = 0,
        val personalFoods: Int = 0,
        val personalReferences: Int = 0
)

@Serializable
data class StatCatalogue(
        val version: Int? = null,
        val publishedAt: String? = null,
        val foods: Int = 0,
        val references: Int = 0,
        val equations: Int = 0,
        val biblio: Int = 0,
        val proposalsByStatus: Map<String, Int> = emptyMap(),
        val groups: Int = 0
)

@Serializable
data class StatEnseignement(
        val examsByStatus: Map<String, Int> = emptyMap(),
        val submissions: Int = 0,
        val gradedSubmissions: Int = 0,
        val cases: Int = 0,
        val liveCases: Int = 0,
        val openCases: Int = 0,
        val caseComments: Int = 0,
        val dropboxes: Int = 0
) {
    val examens: Int get() = examsByStatus.values.sum()
}

@Serializable
data class StatRecherche(val consentingWorkspaces: Int = 0, val optOuts: Int = 0, val exports: Int = 0)

@Serializable
data class StatSessions(val open: Int = 0, val persistent: Int = 0)

/** Créations d'un mois (`AAAA-MM`). */
@Serializable
data class MoisStatistiques(
        val month: String = "",
        val signups: Int = 0,
        val animals: Int = 0,
        val consultations: Int = 0,
        val proposals: Int = 0,
        val cases: Int = 0,
        val submissions: Int = 0
) {
    fun valeur(serie: String): Int = when (serie) {
        SerieStatistique.INSCRIPTIONS -> signups
        SerieStatistique.ANIMAUX -> animals
        SerieStatistique.CONSULTATIONS -> consultations
        SerieStatistique.PROPOSITIONS -> proposals
        SerieStatistique.CAS -> cases
        SerieStatistique.COPIES -> submissions
        else -> 0
    }
}

/** Séries de l'évolution par mois (noms du serveur). */
object SerieStatistique {
    const val INSCRIPTIONS = "signups"
    const val ANIMAUX = "animals"
    const val CONSULTATIONS = "consultations"
    const val PROPOSITIONS = "proposals"
    const val CAS = "cases"
    const val COPIES = "submissions"
    val TOUTES = listOf(INSCRIPTIONS, ANIMAUX, CONSULTATIONS, PROPOSITIONS, CAS, COPIES)
}

/** Périodes proposées pour l'évolution, en mois. */
val PERIODES_STATISTIQUES = listOf(6, 12, 24)

@Serializable
data class StatistiquesSite(
        val generatedAt: String? = null,
        val months: Int = 12,
        val pending: FilesAttente = FilesAttente(),
        val accounts: StatComptes = StatComptes(),
        val workspaces: StatEspaces = StatEspaces(),
        val data: StatDonnees = StatDonnees(),
        val catalog: StatCatalogue = StatCatalogue(),
        val teaching: StatEnseignement = StatEnseignement(),
        val research: StatRecherche = StatRecherche(),
        val sessions: StatSessions = StatSessions(),
        /** Du mois le plus ancien au mois en cours. */
        val series: List<MoisStatistiques> = emptyList()
)

/** File d'attente du pilotage ; [decision] : un administrateur doit agir (sinon simple information). */
enum class FilePilotage(val cle: String, val decision: Boolean = true) {
    INSCRIPTIONS("comptes"),
    TYPES_DE_COMPTE("types"),
    ORGANISATIONS("organisations"),
    PROPOSITIONS("propositions"),
    PUBLICATION("publication"),
    COMPLEMENTS("complements", decision = false)
}

/** Une file non vide ; [jours] : ancienneté du plus ancien élément, null si la date est illisible. */
data class ElementATraiter(val file: FilePilotage, val nombre: Int, val jours: Int?)

/**
 * Files non vides, celles qui demandent une décision d'abord, puis la plus ancienne d'abord.
 * L'ancienneté se compte jusqu'à la date du relevé du serveur (pas l'horloge du poste).
 */
fun StatistiquesSite.aTraiter(): List<ElementATraiter> {
    val files = listOf(
            FilePilotage.INSCRIPTIONS to pending.accounts,
            FilePilotage.TYPES_DE_COMPTE to pending.professionRequests,
            FilePilotage.ORGANISATIONS to pending.workspaceRequests,
            FilePilotage.PROPOSITIONS to pending.proposals,
            FilePilotage.PUBLICATION to pending.catalogChanges,
            FilePilotage.COMPLEMENTS to pending.proposalsNeedingInfo
    )
    return files.filter { it.second.count > 0 }
            .map { (file, attente) -> ElementATraiter(file, attente.count, joursEntre(attente.oldestAt, generatedAt)) }
            .sortedWith(compareByDescending<ElementATraiter> { it.file.decision }.thenByDescending { it.jours ?: -1 })
}

/** Nombre d'éléments qui attendent une décision d'un administrateur. */
fun StatistiquesSite.decisionsEnAttente(): Int = aTraiter().filter { it.file.decision }.sumOf { it.nombre }

/** Jours entiers écoulés de [debut] à [fin] (dates ISO du serveur) ; null si l'une est absente ou illisible. */
internal fun joursEntre(debut: String?, fin: String?): Int? {
    if (debut == null || fin == null) return null
    return try {
        (Instant.parse(fin) - Instant.parse(debut)).inWholeDays.toInt().coerceAtLeast(0)
    } catch (e: IllegalArgumentException) {
        AppLog.d("Pilotage", "Date illisible : $debut / $fin")
        null
    }
}

/**
 * Relevé en CSV pour un tableur : une ligne par indicateur (`rubrique;indicateur;valeur`), puis
 * l'évolution par mois. [libelle] traduit une clé d'indicateur (voir `admin.pilotage.csv.…`).
 */
fun StatistiquesSite.csv(libelle: (String) -> String): String {
    val lignes = ArrayList<String>()
    fun ligne(vararg cellules: String) {
        lignes += cellules.joinToString(";") { Csv.champ(it) }
    }
    fun indicateur(rubrique: String, nom: String, valeur: Any?) = ligne(libelle(rubrique), libelle(nom), valeur?.toString().orEmpty())
    fun repartition(rubrique: String, prefixe: String, valeurs: Map<String, Int>) =
            valeurs.forEach { (cle, n) -> indicateur(rubrique, "$prefixe.$cle", n) }

    ligne(libelle("rubrique"), libelle("indicateur"), libelle("valeur"))
    indicateur("releve", "date", generatedAt)
    indicateur("attente", "attente.comptes", pending.accounts.count)
    indicateur("attente", "attente.types", pending.professionRequests.count)
    indicateur("attente", "attente.organisations", pending.workspaceRequests.count)
    indicateur("attente", "attente.propositions", pending.proposals.count)
    indicateur("attente", "attente.complements", pending.proposalsNeedingInfo.count)
    indicateur("attente", "attente.publication", pending.catalogChanges.count)
    indicateur("comptes", "comptes.total", accounts.total)
    repartition("comptes", "statut", accounts.byStatus)
    repartition("comptes", "profession", accounts.byProfession)
    indicateur("comptes", "comptes.admins", accounts.admins)
    indicateur("comptes", "comptes.totp", accounts.totp)
    indicateur("comptes", "comptes.invites", accounts.invitedOnly)
    indicateur("comptes", "comptes.jamais", accounts.neverLoggedIn)
    indicateur("comptes", "comptes.actifs7", accounts.active7)
    indicateur("comptes", "comptes.actifs30", accounts.active30)
    indicateur("comptes", "comptes.actifs90", accounts.active90)
    indicateur("comptes", "comptes.delai", accounts.validationDelayHours)
    repartition("espaces", "espace", workspaces.byType)
    indicateur("espaces", "espaces.membres", workspaces.organisationMembers)
    indicateur("espaces", "espaces.etudiants", workspaces.students)
    indicateur("espaces", "espaces.actifs30", workspaces.active30)
    indicateur("espaces", "sessions.ouvertes", sessions.open)
    indicateur("espaces", "sessions.durables", sessions.persistent)
    indicateur("donnees", "donnees.animaux", data.animals)
    indicateur("donnees", "donnees.troupeaux", data.herds)
    indicateur("donnees", "donnees.consultations", data.consultations)
    indicateur("donnees", "donnees.rations", data.rations)
    indicateur("donnees", "donnees.aliments", data.personalFoods)
    indicateur("donnees", "donnees.referentiels", data.personalReferences)
    indicateur("catalogue", "catalogue.version", catalog.version)
    indicateur("catalogue", "catalogue.publication", catalog.publishedAt)
    indicateur("catalogue", "catalogue.aliments", catalog.foods)
    indicateur("catalogue", "catalogue.referentiels", catalog.references)
    indicateur("catalogue", "catalogue.equations", catalog.equations)
    indicateur("catalogue", "catalogue.biblio", catalog.biblio)
    repartition("catalogue", "proposition", catalog.proposalsByStatus)
    indicateur("catalogue", "catalogue.groupes", catalog.groups)
    repartition("enseignement", "examen", teaching.examsByStatus)
    indicateur("enseignement", "enseignement.copies", teaching.submissions)
    indicateur("enseignement", "enseignement.notees", teaching.gradedSubmissions)
    indicateur("enseignement", "enseignement.cas", teaching.cases)
    indicateur("enseignement", "enseignement.casOuverts", teaching.openCases)
    indicateur("enseignement", "enseignement.casVivants", teaching.liveCases)
    indicateur("enseignement", "enseignement.commentaires", teaching.caseComments)
    indicateur("enseignement", "enseignement.depots", teaching.dropboxes)
    indicateur("recherche", "recherche.accords", research.consentingWorkspaces)
    indicateur("recherche", "recherche.oppositions", research.optOuts)
    indicateur("recherche", "recherche.extractions", research.exports)

    lignes += ""
    ligne(libelle("mois"), *SerieStatistique.TOUTES.map { libelle("serie.$it") }.toTypedArray())
    series.forEach { m -> ligne(m.month, *SerieStatistique.TOUTES.map { m.valeur(it).toString() }.toTypedArray()) }
    return lignes.joinToString("\n")
}
