package fr.vetbrain.vetnutri_mp.Components

/** Ce que montre le formulaire de connexion de la page (textes déjà traduits). */
data class EtatFormulaireConnexion(
        val titre: String,
        val intro: String,
        val info: String?,
        val libelleEmail: String,
        val libelleMotDePasse: String,
        val introTotp: String,
        val libelleTotp: String,
        val totpDemande: Boolean,
        val erreur: String?,
        val enCours: Boolean,
        val libelleConnexion: String,
        val libelleInscription: String,
        val libelleConditions: String,
        val adresseConditions: String,
        val libelleConfidentialite: String,
        val adresseConfidentialite: String,
        val libelleGuide: String,
        val adresseGuide: String,
        val libelleTelecharger: String,
        val adresseTelecharger: String,
        /** Séparateur et liens « Continuer avec Google / Apple » (adresse vide : bouton masqué). */
        val libelleOu: String = "",
        val libelleGoogle: String = "",
        val adresseGoogle: String = "",
        val libelleApple: String = "",
        val adresseApple: String = ""
)

/**
 * Formulaire de connexion en vrais champs de la page (version web). L'application est dessinée
 * dans un canevas : ses champs sont invisibles pour le gestionnaire de mots de passe du
 * navigateur (trousseau de Chrome, Safari, Firefox, extensions), qui ne propose ni de retenir ni
 * de remplir l'identifiant. Ce formulaire HTML, posé au-dessus du canevas pendant la connexion,
 * le permet. Le mot de passe ne fait que passer : il n'est gardé ni ici ni par l'application.
 */
interface FormulaireConnexionNavigateur {
    /** Montre le formulaire (ou le met à jour) ; [onConnecter] reçoit adresse, mot de passe, code. */
    fun afficher(etat: EtatFormulaireConnexion, onConnecter: (String, String, String) -> Unit, onInscription: () -> Unit)

    /** Retire le formulaire et vide ses champs secrets. */
    fun masquer()

    /** Connexion acceptée par le serveur : le navigateur peut proposer de retenir l'identifiant. */
    fun connexionReussie()
}

/** Formulaire de la page courante ; null hors navigateur (tests, aperçus) : champs Compose. */
object ConnexionNavigateur {
    var formulaire: FormulaireConnexionNavigateur? = null
}
