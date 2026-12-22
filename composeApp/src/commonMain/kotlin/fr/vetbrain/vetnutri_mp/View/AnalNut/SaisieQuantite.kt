package fr.vetbrain.vetnutri_mp.View.AnalNut

/**
 * Quantité tapée dans la liste des aliments d'une ration, pas encore validée. Passer à autre
 * chose (aliment, ration, écran, bouton de la liste) l'enregistre au lieu de la perdre ;
 * seule la touche Échap ([oublier]) l'abandonne.
 */
internal class SaisieQuantite {
    private var rationId: String? = null
    private var alimentId: String? = null
    private var quantite: Double? = null
    private var enregistrer: (String, Double) -> Unit = { _, _ -> }

    /** Saisie en cours ; [valeur] null : champ vide ou quantité inchangée, rien à enregistrer. */
    fun noter(ration: String?, aliment: String, valeur: Double?, action: (String, Double) -> Unit) {
        rationId = ration
        alimentId = aliment
        quantite = valeur
        enregistrer = action
    }

    /** Même ration réaffichée (autre ligne modifiée ou retirée) : l'enregistrement part de son état actuel. */
    fun suivre(ration: String?, action: (String, Double) -> Unit) {
        if (ration == rationId) enregistrer = action
    }

    fun oublier() {
        alimentId = null
        quantite = null
    }

    /** Enregistre la saisie en attente, une seule fois ; rend l'aliment et sa quantité, null sinon. */
    fun valider(): Pair<String, Double>? {
        val aliment = alimentId
        val valeur = quantite
        oublier()
        if (aliment == null || valeur == null) return null
        enregistrer(aliment, valeur)
        return aliment to valeur
    }
}
