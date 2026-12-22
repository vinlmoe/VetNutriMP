package fr.vetbrain.vetnutri_mp.Export

import fr.vetbrain.vetnutri_mp.Data.EquationSource
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin

enum class DocumentType {
    RATION_ANALYSIS,
    PRESCRIPTION,
    /** Fiche d'un aliment fabriqué ([ExportData.fiche]). */
    FICHE_ALIMENT
}

/** Partie d'une fiche : un texte, puis un tableau dont la première colonne est un libellé et les autres des valeurs. */
data class SectionFiche(
        val titre: String,
        val texte: String = "",
        val entetes: List<String> = emptyList(),
        val lignes: List<List<String>> = emptyList(),
        val remarque: String = ""
)

data class FicheAliment(val sousTitre: String, val sections: List<SectionFiche>)

data class PractitionerInfo(
        val nom: String,
        val numeroOrdre: String,
        val adressePostale: String,
        val codePostal: String,
        val ville: String,
        val telephone: String,
        val email: String
)

/**
 * Espace ouvert (clinique, école…) en tête des documents : son logo (adresse `data:` d'une image PNG
 * ou JPEG) et ses coordonnées, qui remplacent celles des préférences quand il en a.
 */
data class CliniqueInfo(
        val nom: String,
        val adressePostale: String,
        val codePostal: String,
        val ville: String,
        val telephone: String,
        val email: String,
        val logoDataUri: String? = null
)

/**
 * Logo et coordonnées de l'espace ouvert, lus au choix de l'espace (`AppPrincipale`) : tous les
 * documents ([HtmlDocumentBuilder.buildHtml]) les prennent sans que chaque écran d'export les passe.
 * null : pas d'espace, rien de renseigné, ou serveur injoignable (en-tête des préférences seul).
 */
object IdentiteDocuments {
    @kotlin.concurrent.Volatile
    var courante: CliniqueInfo? = null
}

data class ExportData(
        val animal: AnimalEv?,
        val ration: Ration?,
        val reference: ReferenceEv?,
        val conseils: List<String> = emptyList(),
        val title: String = "",
        val additionalText: String = "",
        val htmlSections: List<HtmlSection> = emptyList(),
        val rations: List<Ration> = emptyList(),
        val practitioner: PractitionerInfo? = null,
        val clinique: CliniqueInfo? = null,
        // Mode d'expression des besoins (PAR_KG/PAR_KCAL/...) pour le formatage d'affichage —
        // n'intervient dans aucun calcul, seule ReferenceEv pilote les équations complémentaires.
        val typeExpressionBesoin: TypeExpressionBesoin? = null,
        val poidsAnimal: Double? = null,
        val poidsMetabolique: Double? = null,
        val besoinEnergetiqueEntretien: Double? = null,
        val bulletGraphImages: Map<String, Map<String, String>> = emptyMap(),
        val isLandscape: Boolean = false,
        // Bilan énergétique complet de la ration (RATION_ANALYSIS), pour reproduire à l'identique
        // les valeurs affichées dans RationsView.kt.
        val besoinEnergetiqueTotal: Double? = null,
        val besoinEnergetiqueStandard: Double? = null,
        val energieApportee: Double? = null,
        val energieAdditionnelle: Double? = null,
        val kCalcule: Double? = null,
        val kObserve: Double? = null,
        val pourcentageCouverture: Double? = null,
        val equationRepository: EquationSource? = null,
        val referencesMaladies: List<ReferenceEv> = emptyList(),
        // Consultation (PRESCRIPTION) : si elle est évolutive, son plan est exporté en tableau
        // ingrédients × étapes à la place des étapes individuelles.
        val consultation: ConsultationEv? = null,
        // Produit fini (FICHE_ALIMENT)
        val fiche: FicheAliment? = null
)
