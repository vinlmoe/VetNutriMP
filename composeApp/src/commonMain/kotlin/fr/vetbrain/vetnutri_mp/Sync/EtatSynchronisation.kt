package fr.vetbrain.vetnutri_mp.Sync

/** Étapes d'un passage, pour l'affichage de la progression. */
enum class EtapeSync { CATALOGUE, FICHES_DE_GROUPE, ENVOI, RECEPTION }

/** Bilan d'un passage de synchronisation. */
data class BilanSync(
        val envoyees: Int = 0,
        val recues: Int = 0,
        val conflits: Int = 0,
        val refusees: Int = 0,
        val conversions: Int = 0,
        val nouvellesVersions: Int = 0,
        val catalogueVersion: Int? = null
)

/** Compte connecté. */
data class CompteSync(val id: String, val email: String, val nom: String?)

/**
 * Texte (clé de traduction) à montrer à la place de « Aucun espace » quand le compte attend encore :
 * confirmation de son adresse ou validation par un administrateur. Null : compte actif ou statut inconnu.
 */
fun cleCompteEnAttente(statut: String?): String? = when (statut) {
    "pending_email" -> "compte.attente.adresse"
    "pending_admin" -> "compte.attente.validation"
    else -> null
}

/** État observable de la synchronisation, pour l'interface. */
data class EtatSynchronisation(
        /** Adresse du serveur (Paramètres) ; null : jamais configurée. */
        val adresseServeur: String? = null,
        /** Compte associé à cet appareil (gardé après la fin de la session). */
        val compte: CompteSync? = null,
        /** Une session est ouverte sur le serveur (peut expirer : voir [reconnexionRequise]). */
        val sessionOuverte: Boolean = false,
        /** La session a expiré : redemander le mot de passe (et le code) puis reprendre. */
        val reconnexionRequise: Boolean = false,
        /** Espace synchronisé avec cet appareil. */
        val espace: EspaceApi? = null,
        /** Espaces du compte (après la connexion). */
        val espacesDisponibles: List<EspaceApi> = emptyList(),
        /** Statut du compte lu à la connexion (`pending_email`, `pending_admin`, `active`) ; null : inconnu. */
        val statutCompte: String? = null,
        /** L'envoi initial des données de l'appareil a été fait : la synchronisation tourne. */
        val envoiInitialFait: Boolean = false,
        val enCours: Boolean = false,
        val etape: EtapeSync? = null,
        val modificationsEnAttente: Int = 0,
        /** Modifications refusées par le serveur (voir [SyncManager.refus]). */
        val modificationsRefusees: Int = 0,
        /** Versions écartées pas encore consultées (voir [SyncManager.conflits]). */
        val conflitsNonVus: Int = 0,
        val derniereSynchronisation: Long? = null,
        val derniereErreur: String? = null,
        val dernierBilan: BilanSync? = null,
        val versionCatalogue: Int? = null,
        /** Lignes reçues pas encore applicables (gardées, réessayées à chaque passage). */
        val lignesRecuesEnAttente: Int = 0,
        /** Lignes d'espaces quittés encore sur l'appareil (plus synchronisées). */
        val donneesAnciensEspaces: Int = 0
) {
    /** Espace choisi : la base partagée est en lecture seule, les modifications sont suivies. */
    val associe: Boolean get() = espace != null

    /** Synchronisation active (espace choisi et envoi initial fait). */
    val actif: Boolean get() = espace != null && envoiInitialFait

    /** Rôle « lecture » dans l'espace : les modifications de l'appareil sont écartées à l'envoi. */
    val roleLecture: Boolean get() = espace?.role == ROLE_LECTURE

    companion object {
        const val ROLE_LECTURE = "lecture"
    }
}

/** Résultat d'une connexion. */
sealed class ResultatConnexion {
    data class Connecte(val espaces: List<EspaceApi>) : ResultatConnexion()
    /** Le serveur demande le code de double authentification : rappeler [SyncManager.connecter] avec. */
    data class CodeRequis(val message: String) : ResultatConnexion()
    data class Erreur(val message: String) : ResultatConnexion()
}
