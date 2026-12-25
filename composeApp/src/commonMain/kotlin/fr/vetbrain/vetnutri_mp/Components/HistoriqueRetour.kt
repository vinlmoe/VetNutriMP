package fr.vetbrain.vetnutri_mp.Components

/** Ce que l'application utilise de l'historique du navigateur. */
interface EntreesHistorique {
    /** Numéro porté par l'entrée affichée ; 0 pour celle où la page s'est ouverte. */
    val position: Int

    /** Ajoute une entrée numérotée [position] après celle affichée. */
    fun ajouter(position: Int)

    /** Déplace l'historique de [pas] entrées ; le navigateur le signale ensuite ([HistoriqueRetour.auDeplacement]). */
    fun deplacer(pas: Int)
}

/**
 * Tient l'historique du navigateur au même niveau que l'application : une entrée par Retour possible
 * avant l'accueil, pour que la flèche du navigateur recule dans l'application au lieu de la quitter.
 */
class HistoriqueRetour(private val entrees: EntreesHistorique, private val onRetour: () -> Unit) {
    private var niveau = 0

    /** Position attendue après un déplacement demandé par l'application ; null : aucun en cours. */
    private var attendue: Int? = null

    /** L'application est à [profondeur] Retour de l'accueil ; à rappeler après chaque Retour, même sans effet. */
    fun suivre(profondeur: Int) {
        niveau = profondeur
        aligner()
    }

    /** Le navigateur a changé d'entrée : flèche de l'utilisateur, ou déplacement demandé par l'application. */
    fun auDeplacement() {
        val demande = attendue == entrees.position
        attendue = null
        if (!demande && entrees.position < niveau) onRetour() else aligner()
    }

    private fun aligner() {
        // Le navigateur se déplace après coup : attendre, sinon deux déplacements s'ajouteraient
        if (attendue != null) return
        val position = entrees.position
        if (position < niveau) {
            for (suivante in position + 1..niveau) entrees.ajouter(suivante)
        } else if (position > niveau) {
            attendue = niveau
            entrees.deplacer(niveau - position)
        }
    }
}
