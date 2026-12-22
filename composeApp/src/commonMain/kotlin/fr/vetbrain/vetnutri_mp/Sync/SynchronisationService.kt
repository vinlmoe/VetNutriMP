package fr.vetbrain.vetnutri_mp.Sync

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Ce que l'interface utilise de la synchronisation (implémentation : [SyncManager]). Les
 * ViewModels, vues et `AppContainer` en dépendent par cette interface.
 */
interface SynchronisationService {
    val etat: StateFlow<EtatSynchronisation>

    /** Démarrage de l'application : relit l'état et synchronise si l'appareil est associé. */
    suspend fun demarrer()

    /** Fermeture de l'application. */
    fun arreter()

    /**
     * L'appareil est associé à un espace : le catalogue vient du serveur, la mise à jour
     * automatique de la base intégrée au démarrage ne doit plus le remplacer.
     */
    suspend fun catalogueGereParLeServeur(): Boolean

    suspend fun definirServeur(adresse: String): String?
    suspend fun connecter(email: String, motDePasse: String, codeTotp: String? = null): ResultatConnexion
    suspend fun rechargerEspaces(): List<EspaceApi>

    /** Fournisseurs d'identité proposés par le serveur (« Continuer avec Google / Apple »). */
    suspend fun fournisseursExternes(): List<String> = emptyList()

    /**
     * Commence une connexion par Google ou Apple : adresse à ouvrir dans le navigateur du système
     * et code de contrôle à montrer ; null si c'est impossible (raison dans [etat]).
     */
    suspend fun commencerConnexionExterne(fournisseur: String): fr.vetbrain.vetnutri_mp.Compte.DemandeConnexionExterne? = null

    /**
     * Essaie de terminer la connexion [demande] : [ResultatConnexionExterne.EnAttente] tant que
     * le navigateur n'a pas fini ; [codeTotp] et [inscription] si le serveur les a demandés.
     */
    suspend fun terminerConnexionExterne(
            demande: fr.vetbrain.vetnutri_mp.Compte.DemandeConnexionExterne,
            codeTotp: String? = null,
            inscription: fr.vetbrain.vetnutri_mp.Compte.InscriptionExterne? = null
    ): fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne =
            fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.Erreur("Connexion externe indisponible.", definitive = true)

    /** Nombre de lignes de l'appareil par table, montré avant le premier envoi. */
    suspend fun apercuEnvoiInitial(): ApercuEnvoiInitial

    /** Associe l'appareil à l'espace (aucun envoi : voir [envoyerDonneesLocales]). */
    suspend fun choisirEspace(espaceId: String): String?

    /**
     * Quitte l'espace associé (file d'attente et suivi effacés, compte et session gardés) puis
     * associe l'appareil à [espaceId]. Le premier envoi reste à faire.
     */
    suspend fun changerEspace(espaceId: String): String?

    fun envoyerDonneesLocales(): Job
    fun synchroniserMaintenant(): Job
    fun annuler()
    suspend fun deconnecter()
    suspend fun dissocier()

    /**
     * Retire de l'appareil les lignes des espaces quittés (gardées après une dissociation ou un
     * changement d'espace, jamais envoyées ailleurs), sauf les fiches encore citées. Retourne le
     * nombre de lignes retirées.
     */
    suspend fun supprimerDonneesAnciensEspaces(): Int

    suspend fun conflitsAffiches(): List<ConflitAffiche>
    suspend fun marquerConflitsVus()
    suspend fun refusAffiches(): List<RefusAffiche>
    suspend fun reessayerRefus(): Job

    /** Portée d'une fiche du catalogue ; null si l'appareil n'est associé à aucun espace. */
    suspend fun statutFiche(table: String, id: String): StatutFicheSync?

    /**
     * Fiches remplacées par une nouvelle version présente sur l'appareil : identifiant cité →
     * identifiant de la version vivante la plus récente (chaîne `remplacePar` suivie).
     */
    suspend fun remplacements(table: String, ids: Collection<String>): Map<String, String>

    /** « Dupliquer dans ma base » : copie personnelle, reçue au passage suivant (lancé ici). */
    suspend fun dupliquer(table: String, id: String): ResultatActionSync

    /**
     * Lignes de la fiche [table]/[id] telle qu'elle est enregistrée (table → lignes, enfants
     * compris), au format des lignes Room ; null si la fiche est inconnue ou sans espace associé.
     */
    suspend fun lireFiche(table: String, id: String): Map<String, List<JsonObject>>? = null

    /**
     * Proposition pour la base partagée : [revision] = demande de révision d'une fiche partagée,
     * sinon fiche personnelle de l'espace à partager. [lignes] : contenu proposé d'une révision
     * (la fiche avec les corrections saisies) ; null : la fiche enregistrée, sans modification
     * (la demande ne porte alors que la justification).
     */
    suspend fun proposer(
            table: String,
            id: String,
            revision: Boolean,
            justification: String,
            source: String?,
            lignes: Map<String, List<JsonObject>>? = null
    ): ResultatActionSync

    suspend fun mesPropositions(): ResultatPropositions

    /**
     * Notation d'examen en ligne (écoles, copies rendues, notes publiées) avec la session du
     * compte ; null sans session ouverte (application sans compte : la fonction est masquée).
     */
    suspend fun examens(): fr.vetbrain.vetnutri_mp.Examens.ServiceExamens?

    /**
     * Recherche sur données anonymisées (accord de l'espace, opposition par animal) pour l'espace
     * ouvert ou associé ; null sans session ouverte ou sans espace associé (la fonction est
     * masquée ou expliquée).
     */
    suspend fun recherche(): fr.vetbrain.vetnutri_mp.Recherche.ServiceRecherche?

    /**
     * « Mon compte » (export des données, suppression du compte, conditions d'utilisation) avec la
     * session du compte ; null sans session ouverte (application sans compte : expliqué).
     */
    suspend fun compte(): fr.vetbrain.vetnutri_mp.Compte.ServiceCompte?

    /**
     * Administration du site avec la session du compte ; null sans session ouverte. Le serveur
     * refuse (403) un compte qui n'est pas administrateur ou une session sans double
     * authentification : l'écran l'explique.
     */
    suspend fun administration(): fr.vetbrain.vetnutri_mp.Administration.ServiceAdministration?

    /**
     * Traçabilité des consultations (qui a créé, qui a modifié) pour l'espace ouvert ou associé ;
     * null sans session ni espace (rien n'est alors affiché).
     */
    suspend fun auteurs(): fr.vetbrain.vetnutri_mp.Compte.ServiceAuteurs? = null

    /**
     * Cas envoyés pour avis ou correction (hors examen aussi) avec la session du compte ; null
     * sans session ouverte (la fonction est masquée ou expliquée).
     */
    suspend fun cas(): fr.vetbrain.vetnutri_mp.Cas.ServiceCas? = null

    /**
     * Membres, rôles et clés d'invitation des espaces partagés du compte (« Mon compte ») ; null
     * sans session ouverte.
     */
    suspend fun membres(): fr.vetbrain.vetnutri_mp.Compte.ServiceMembres? = null

    /**
     * Une base locale par espace (applications installées) : [changerEspace] ouvre la base de l'autre
     * espace, sans envoi ni mise de côté de l'espace actuel.
     */
    val basesParEspace: Boolean get() = false

    /** Coordonnées et logo des espaces (en-tête des comptes rendus et ordonnances) ; null sans session. */
    suspend fun identiteEspaces(): fr.vetbrain.vetnutri_mp.Compte.ServiceIdentiteEspace? = null

    /** Annonces du site (maintenance, nouveauté) ; null sans session : une application sans compte n'appelle jamais le serveur. */
    suspend fun annonces(): fr.vetbrain.vetnutri_mp.Compte.ServiceAnnonces? = null
}

/** Lignes de l'appareil par table synchronisée (seulement les tables non vides). */
data class ApercuEnvoiInitial(val lignesParTable: Map<String, Int>) {
    val total: Int get() = lignesParTable.values.sum()
}

/** Portée d'une fiche du catalogue vue de l'appareil. */
enum class PorteeFiche {
    /** Fiche de l'espace, connue du serveur : modifiable, peut être proposée. */
    PERSONNELLE,
    /** Fiche pas encore envoyée : modifiable. */
    LOCALE,
    /** Base partagée : lecture seule. */
    PARTAGEE,
    /** Fiche d'un autre espace partagée par un groupe : lecture seule. */
    GROUPE,
    /** Fiche d'un espace quitté : reste sur l'appareil, n'est plus synchronisée. */
    ANCIEN_ESPACE
}

data class StatutFicheSync(
        val portee: PorteeFiche,
        val version: Int? = null,
        /** Fiche dépréciée (remplacée ou retirée du marché). */
        val depreciee: Boolean = false,
        val remplacePar: String? = null
) {
    val lectureSeule: Boolean get() = portee == PorteeFiche.PARTAGEE || portee == PorteeFiche.GROUPE
}

data class ResultatActionSync(val ok: Boolean, val message: String, val identifiant: String? = null)

data class ResultatPropositions(val propositions: List<PropositionApi> = emptyList(), val erreur: String? = null)

data class ConflitAffiche(val conflit: ConflitSync, val libelle: String)

data class RefusAffiche(val modification: ModificationLocale, val libelle: String)

/** Libellé lisible d'une ligne (nom d'un aliment, d'un animal, date d'une consultation…). */
object LibellesSync {
    private val colonnes = mapOf(
            "FOOD" to listOf("nameDef", "name"),
            "ANIMALS" to listOf("nom"),
            "CONSULTATIONS" to listOf("date"),
            "WEIGHT" to listOf("date"),
            "RATIONS" to listOf("nomLibre", "name"),
            "RECETTES" to listOf("name"),
            "EQUATIONS" to listOf("name"),
            "REFERENCE_EV" to listOf("nom"),
            "BIBLIO_REFS" to listOf("firstAuthor"),
            "CUSTOM_NUTRIENTS" to listOf("displayName", "label"),
            "CONSULTATION_KEYWORDS" to listOf("label"),
            "HTML_SECTIONS" to listOf("title"),
            "HTML_SECTION_LIBRARIES" to listOf("name"),
            "MULTI_RATION_EXPLORATIONS" to listOf("nom"),
            "NUTRIENT_VALUES" to listOf("nutrientLabel"),
            "EXAM_GRADES" to listOf("animalName")
    )

    fun libelle(table: String, ligne: JsonObject?): String? {
        ligne ?: return null
        return colonnes[table].orEmpty().firstNotNullOfOrNull { nom ->
            (ligne[nom] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    fun libelleJson(table: String, texte: String?): String? = texte?.let {
        try {
            libelle(table, Json.parseToJsonElement(it) as? JsonObject)
        } catch (e: IllegalArgumentException) {
            fr.vetbrain.vetnutri_mp.Utils.AppLog.d("LibellesSync", "Ligne illisible ($table) : ${e.message}")
            null
        }
    }
}
