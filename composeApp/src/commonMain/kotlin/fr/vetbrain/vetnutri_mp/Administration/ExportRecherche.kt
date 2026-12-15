package fr.vetbrain.vetnutri_mp.Administration

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/*
 * Extraction de données anonymisées pour la recherche, depuis l'administration du site
 * (`server/src/Routes/research.php`, `Research/ResearchExporter`). Lancer une extraction, noter
 * une transmission et télécharger un jeu exigent chacun, en plus de la session validée, un code de
 * double authentification frais : il n'est jamais gardé (ni dans l'état de l'écran, ni ailleurs).
 */

/** Espèces admises comme critère (libellés de `Research/Anonymizer`), dans l'ordre proposé. */
val ESPECES_RECHERCHE = listOf(
        "DOG", "CAT", "CHEVAL", "LAPIN", "FURET", "RAT", "SOURIS", "PRIMATE", "FELIN", "CANIN", "HERBIVORE", "FOLIVORE"
)

/** Seuil minimal du k-anonymat : le serveur refuse moins. */
const val K_MIN_RECHERCHE = 5

@Serializable
data class CriteresRecherche(
        val species: List<String> = emptyList(),
        val yearFrom: Int? = null,
        val yearTo: Int? = null,
        val minConsultations: Int = 1
)

/** Transmission notée d'un jeu ; le destinataire, chiffré, n'est lisible qu'en ligne de commande. */
@Serializable
data class TransmissionRecherche(
        val id: String = "",
        val commitmentRef: String = "",
        val commitmentSignedOn: String? = null,
        val transmittedBy: String? = null,
        val transmittedAt: String? = null
)

@Serializable
data class ExtractionRecherche(
        val id: String,
        val createdBy: String? = null,
        val createdAt: String? = null,
        val purpose: String = "",
        val criteria: CriteresRecherche = CriteresRecherche(),
        val policyVersion: String? = null,
        val k: Int = 0,
        val animals: Int = 0,
        val excluded: Int = 0,
        /** Objet motif → nombre (liste vide pour une ancienne extraction sans rapport). */
        val excludedByReason: JsonElement? = null,
        val sha256: String? = null,
        /** Nom du fichier sur le serveur ; null : plus de fichier à télécharger. */
        val file: String? = null,
        val transmissions: List<TransmissionRecherche> = emptyList()
) {
    /** Exclusions par motif, dans l'ordre du serveur. */
    fun exclusions(): List<Pair<String, Int>> = exclusionsDe(excludedByReason)
}

@Serializable
data class JournalRecherche(
        val exports: List<ExtractionRecherche> = emptyList(),
        /** Faux : ce serveur n'accepte les extractions qu'en ligne de commande. */
        val webExport: Boolean = false
)

/** Rapport d'une extraction : des nombres, jamais de donnée d'animal. */
@Serializable
data class RapportExtraction(
        val k: Int = 0,
        val workspacesWithConsent: Int = 0,
        val animals: Int = 0,
        val consultations: Int = 0,
        val generalizedBreeds: Int = 0,
        val generalizedYears: Int = 0,
        val generalizedNeutered: Int = 0,
        val excluded: JsonElement? = null,
        val excludedTotal: Int = 0
) {
    fun exclusions(): List<Pair<String, Int>> = exclusionsDe(excluded)
}

@Serializable
data class ResultatExtraction(
        val id: String,
        val file: String = "",
        val sha256: String = "",
        val report: RapportExtraction = RapportExtraction()
)

@Serializable
data class DemandeExtraction(
        val code: String,
        val purpose: String,
        val species: List<String>,
        val yearFrom: Int? = null,
        val yearTo: Int? = null,
        val minConsultations: Int = 1,
        val k: Int = K_MIN_RECHERCHE
)

/** Jeu de données téléchargé, à enregistrer sur le poste puis à oublier. */
class JeuRecherche(val nom: String, val contenu: String)

private fun exclusionsDe(valeur: JsonElement?): List<Pair<String, Int>> =
        (valeur as? JsonObject)?.entries?.mapNotNull { (motif, n) -> (n as? JsonPrimitive)?.intOrNull?.let { motif to it } }.orEmpty()

/**
 * Saisie d'une extraction, contrôlée avant de demander un code : une demande que le serveur
 * refuserait pour ses paramètres ne doit pas faire saisir de code pour rien.
 */
data class FormulaireExtraction(
        val finalite: String = "",
        val especes: Set<String> = emptySet(),
        val anneeDebut: String = "",
        val anneeFin: String = "",
        val consultationsMin: String = "1",
        val k: String = K_MIN_RECHERCHE.toString()
) {
    private fun annee(texte: String): Int? = texte.trim().toIntOrNull()?.takeIf { it in 1980..2200 }

    /** Clé de traduction de la première erreur de saisie ; null si la demande peut partir. */
    fun erreur(): String? {
        val debut = annee(anneeDebut)
        val fin = annee(anneeFin)
        return when {
            finalite.trim().length !in 20..2000 -> "admin.extraction.erreur.finalite"
            especes.none { it in ESPECES_RECHERCHE } -> "admin.extraction.erreur.especes"
            anneeDebut.isNotBlank() && debut == null || anneeFin.isNotBlank() && fin == null ||
                    debut != null && fin != null && debut > fin -> "admin.extraction.erreur.annees"
            consultationsMin.trim().toIntOrNull()?.takeIf { it in 1..1000 } == null -> "admin.extraction.erreur.consultations"
            k.trim().toIntOrNull()?.takeIf { it in K_MIN_RECHERCHE..1000 } == null -> "admin.extraction.erreur.k"
            else -> null
        }
    }

    /** Demande à envoyer avec le [code] saisi ; null si la saisie est en erreur ou le code vide. */
    fun demande(code: String): DemandeExtraction? {
        if (erreur() != null || code.isBlank()) return null
        return DemandeExtraction(
                code = code.trim(),
                purpose = finalite.trim(),
                species = ESPECES_RECHERCHE.filter { it in especes },
                yearFrom = annee(anneeDebut),
                yearTo = annee(anneeFin),
                minConsultations = consultationsMin.trim().toInt(),
                k = k.trim().toInt()
        )
    }
}

/** Date AAAA-MM-JJ plausible (le serveur vérifie le calendrier et refuse une date future). */
fun dateIsoPlausible(texte: String): Boolean = Regex("""\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])""").matches(texte.trim())
