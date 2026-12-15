package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Cas.BoiteDepot
import fr.vetbrain.vetnutri_mp.Cas.BoiteVerifiee
import fr.vetbrain.vetnutri_mp.Cas.CasEnvoye
import fr.vetbrain.vetnutri_mp.Cas.CommentaireCas
import fr.vetbrain.vetnutri_mp.Cas.FiltreReception
import fr.vetbrain.vetnutri_mp.Cas.OptionsEnvoiCas
import fr.vetbrain.vetnutri_mp.Cas.ServiceCas
import fr.vetbrain.vetnutri_mp.Cas.estLienDeDepot
import fr.vetbrain.vetnutri_mp.Cas.lienDeDepot
import fr.vetbrain.vetnutri_mp.Cas.lienDuCas
import fr.vetbrain.vetnutri_mp.Cas.nouveautes
import fr.vetbrain.vetnutri_mp.Data.preparerCasAEnvoyer
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** État des cas envoyés et reçus : écran des cas, dialogue d'envoi et commentaires de la fiche animal. */
data class EcranCas(
        val chargement: Boolean = false,
        /** Faux sans compte connecté : l'écran l'explique. */
        val disponible: Boolean = true,
        val envoyes: List<CasEnvoye> = emptyList(),
        val recus: List<CasEnvoye> = emptyList(),
        /** Boîtes de dépôt du compte (liens permanents). */
        val boites: List<BoiteDepot> = emptyList(),
        /** Cas ouvert dans la fiche animal (null : aucun). */
        val ouvert: CasEnvoye? = null,
        /** Fiche animal qui montre le cas ouvert : celle de l'auteur, ou la fiche de lecture importée. */
        val animalOuvert: String? = null,
        val commentaires: List<CommentaireCas> = emptyList(),
        /** Lien du cas qui vient d'être envoyé, à transmettre (montré une seule fois). */
        val lienCree: String? = null,
        /** Boîte où le cas vient d'être déposé (son propriétaire l'a déjà reçu). */
        val depotFait: BoiteVerifiee? = null,
        /** Boîte du lien de dépôt saisi, vérifiée auprès du serveur. */
        val boiteVerifiee: BoiteVerifiee? = null,
        /** Dernier lien de dépôt utilisé ou collé : proposé au prochain envoi. */
        val dernierDepot: String = "",
        val message: String? = null,
        val erreur: String? = null,
        /** Onglet, filtre et recherche de l'écran des cas : gardés pendant l'aller-retour vers une fiche. */
        val onglet: Int = 0,
        val filtre: FiltreReception = FiltreReception.A_TRAITER,
        val recherche: String = ""
) {
    /** Cas reçus ou envoyés qui ont du nouveau à lire (pastille de l'icône des cas). */
    val nouveautes: Int get() = recus.nouveautes() + envoyes.nouveautes()

    /** Cas vivants du compte tirés de l'animal [animalId] : à renvoyer quand sa fiche change. */
    fun casVivants(animalId: String): List<CasEnvoye> = envoyes.filter { it.live && !it.revoked && it.animalId == animalId }
}

/**
 * Cas envoyés pour avis ou correction (hors examen aussi) : envoi de la fiche d'un animal (figée
 * ou vivante, par lien ou dans la boîte de dépôt d'un enseignant), ouverture dans la fiche animal,
 * commentaires accrochés aux éléments du cas. Un seul modèle pour l'application : l'écran des cas
 * et la fiche animal partagent le cas ouvert. [site] : adresse du serveur, pour écrire les liens.
 */
class CasViewModel(
        private val fournisseur: suspend () -> ServiceCas?,
        private val site: () -> String,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranCas())
    val ecran: StateFlow<EcranCas> = _ecran.asStateFlow()

    private var listesLues = false

    /** Dernier contenu envoyé de chaque cas vivant : un contenu inchangé ne repart pas. */
    private val contenusEnvoyes = mutableMapOf<String, String>()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceCas) -> Unit): Job = scope.launch {
        _ecran.update { it.copy(chargement = true, erreur = null, message = null) }
        try {
            val service = fournisseur()
            if (service == null) {
                listesLues = false
                _ecran.update { EcranCas(disponible = false, chargement = true) }
            } else {
                _ecran.update { it.copy(disponible = true) }
                bloc(service)
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            _ecran.update { it.copy(erreur = e.message ?: translate("cas.erreur")) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    private suspend fun lireListes(s: ServiceCas) {
        val cas = s.liste()
        val boites = s.boites()
        listesLues = true
        _ecran.update { it.copy(envoyes = cas.envoyes, recus = cas.recus, boites = boites) }
    }

    fun charger(): Job = action { lireListes(it) }

    /**
     * Relit les listes sans rien montrer (pastille de l'icône des cas, depuis la liste des
     * animaux) : ni barre de progression, ni message, et une panne ne s'affiche pas.
     */
    fun chargerEnSilence(): Job = scope.launch {
        try {
            val service = fournisseur() ?: return@launch
            lireListes(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            fr.vetbrain.vetnutri_mp.Utils.AppLog.d("CasViewModel", "Cas non relus : ${e.message}")
        }
    }

    /** Le destinataire dit où il en est d'un cas reçu ([fr.vetbrain.vetnutri_mp.Cas.EtatCas]). */
    fun changerEtat(cas: CasEnvoye, etat: String): Job = action { s ->
        val modifie = s.changerEtat(cas.id, etat)
        _ecran.update { e ->
            e.copy(recus = e.recus.map { if (it.id == modifie.id) modifie else it },
                    ouvert = e.ouvert?.let { if (it.id == modifie.id) modifie.copy(content = it.content) else it })
        }
    }

    fun choisirOnglet(onglet: Int) = _ecran.update { it.copy(onglet = onglet, recherche = "") }

    fun choisirFiltre(filtre: FiltreReception) = _ecran.update { it.copy(filtre = filtre) }

    fun chercher(texte: String) = _ecran.update { it.copy(recherche = texte.take(200)) }

    fun effacerMessage() = _ecran.update { it.copy(message = null, erreur = null) }

    fun oublierLien() = _ecran.update { it.copy(lienCree = null, depotFait = null) }

    fun signaler(erreur: String) = _ecran.update { it.copy(erreur = erreur, message = null) }

    fun lienDeLaBoite(boite: BoiteDepot): String = lienDeDepot(site(), boite.token)

    // --- Lecture ------------------------------------------------------------------------------

    private suspend fun lire(s: ServiceCas, casId: String): CasEnvoye {
        val cas = s.lire(casId)
        val commentaires = s.commentaires(casId)
        _ecran.update { it.copy(ouvert = cas, animalOuvert = null, commentaires = commentaires) }
        return cas
    }

    /**
     * Ouvre un cas reçu par son lien (ou son jeton) ; [onPret] reçoit le cas et son contenu, pour
     * l'afficher dans la fiche animal. Un lien de dépôt n'ouvre rien : il est gardé pour le
     * prochain envoi, et l'écran dit à qui il appartient.
     */
    fun ouvrirLien(lien: String, onPret: (CasEnvoye) -> Unit = {}): Job = action { s ->
        if (lien.isBlank()) return@action
        if (estLienDeDepot(lien)) {
            val boite = s.verifierBoite(lien)
            _ecran.update {
                it.copy(dernierDepot = lien.trim(), boiteVerifiee = boite,
                        message = translate("cas.depot.reconnu", boite.title, boite.owner?.displayName ?: translate("consultation.auteur.inconnu")))
            }
            return@action
        }
        val cas = s.ouvrir(lien)
        lireListes(s)
        onPret(lire(s, cas.id))
    }

    /** Lit le cas et ses commentaires ; [onPret] l'affiche dans la fiche animal. */
    fun ouvrir(cas: CasEnvoye, onPret: (CasEnvoye) -> Unit = {}): Job = action { onPret(lire(it, cas.id)) }

    /** Lit le contenu d'un cas sans l'ouvrir (« Dupliquer dans ma base »). */
    fun lireContenu(cas: CasEnvoye, onPret: (CasEnvoye) -> Unit): Job = action { onPret(it.lire(cas.id)) }

    /** La fiche animal [animalId] montre le cas ouvert : elle affiche ses commentaires. */
    fun rattacher(animalId: String) = _ecran.update { it.copy(animalOuvert = animalId) }

    fun fermer(): Job {
        _ecran.update { it.copy(ouvert = null, animalOuvert = null, commentaires = emptyList()) }
        return action { lireListes(it) }
    }

    // --- Commentaires -------------------------------------------------------------------------

    fun commenter(ancre: String, ancreId: String?, nature: String, texte: String, parentId: String? = null): Job = action { s ->
        val cas = _ecran.value.ouvert ?: return@action
        if (texte.isBlank()) return@action
        val commentaire = s.commenter(cas.id, ancre, ancreId, nature, texte, parentId)
        _ecran.update { it.copy(commentaires = it.commentaires + commentaire) }
    }

    fun traiter(commentaire: CommentaireCas, traite: Boolean): Job = action { s ->
        val cas = _ecran.value.ouvert ?: return@action
        val modifie = s.traiter(cas.id, commentaire.id, traite)
        _ecran.update { e -> e.copy(commentaires = e.commentaires.map { if (it.id == modifie.id) modifie else it }) }
    }

    fun supprimerCommentaire(commentaire: CommentaireCas): Job = action { s ->
        val cas = _ecran.value.ouvert ?: return@action
        s.supprimerCommentaire(cas.id, commentaire.id)
        // Les réponses partent avec le commentaire
        _ecran.update { e -> e.copy(commentaires = e.commentaires.filter { it.id != commentaire.id && it.parentId != commentaire.id }) }
    }

    // --- Cas envoyés --------------------------------------------------------------------------

    /**
     * Envoie la fiche entière de l'animal [animalId] exporté par [exporter]. Sans dépôt : le lien
     * à transmettre est gardé dans [EcranCas.lienCree] ; avec un lien de dépôt, le propriétaire
     * de la boîte reçoit le cas ([EcranCas.depotFait]).
     */
    fun envoyer(
            titre: String,
            message: String,
            animalId: String,
            anonymiser: Boolean,
            options: OptionsEnvoiCas,
            exporter: suspend () -> String
    ): Job = action { s ->
        if (titre.isBlank()) return@action
        val depot = options.depot?.trim()?.takeIf { it.isNotEmpty() }
        // Boîte vérifiée avant l'envoi : un lien faux n'envoie rien
        val boite = depot?.let { s.verifierBoite(it) }
        val contenu = try {
            preparerCasAEnvoyer(exporter(), anonymiser)
        } catch (e: IllegalArgumentException) {
            _ecran.update { it.copy(erreur = e.message ?: translate("cas.erreur")) }
            return@action
        }
        val cree = s.envoyer(titre, message, contenu, anonymiser, options.copy(animalId = animalId, depot = depot))
        contenusEnvoyes[cree.cas.id] = contenu
        _ecran.update {
            it.copy(lienCree = lienDuCas(site(), cree.jeton), depotFait = boite, boiteVerifiee = boite ?: it.boiteVerifiee,
                    dernierDepot = depot ?: it.dernierDepot, envoyes = listOf(cree.cas) + it.envoyes)
        }
    }

    /**
     * Renvoie la fiche de l'animal [animalId] à ses cas vivants (fiche quittée, ou à la demande) :
     * le lien montre alors la fiche du moment. Un contenu inchangé ne repart pas.
     */
    fun actualiserCasVivants(animalId: String, exporter: suspend () -> String): Job = action { s ->
        if (!listesLues) lireListes(s)
        val vivants = _ecran.value.casVivants(animalId)
        if (vivants.isEmpty()) return@action
        val export = exporter()
        vivants.forEach { cas ->
            val contenu = preparerCasAEnvoyer(export, cas.anonymized)
            if (contenusEnvoyes[cas.id] == contenu) return@forEach
            val modifie = s.mettreAJour(cas.id, contenu)
            contenusEnvoyes[cas.id] = contenu
            _ecran.update { e ->
                e.copy(envoyes = e.envoyes.map { if (it.id == modifie.id) modifie else it },
                        ouvert = e.ouvert?.let { if (it.id == modifie.id) modifie.copy(content = contenu) else it })
            }
        }
    }

    fun retirerLien(cas: CasEnvoye): Job = action { s ->
        s.retirerLien(cas.id)
        lireListes(s)
        _ecran.update { it.copy(message = translate("cas.lienRetire", cas.title)) }
    }

    fun supprimer(cas: CasEnvoye): Job = action { s ->
        s.supprimer(cas.id)
        contenusEnvoyes.remove(cas.id)
        _ecran.update { it.copy(ouvert = null, animalOuvert = null, commentaires = emptyList()) }
        lireListes(s)
    }

    /** Résultat de « Dupliquer dans ma base » (fait par l'appelant, qui a les dépôts). */
    fun duplique(erreur: String?) = _ecran.update {
        if (erreur == null) it.copy(message = translate("cas.duplique"), erreur = null) else it.copy(erreur = erreur, message = null)
    }

    // --- Boîtes de dépôt ----------------------------------------------------------------------

    fun creerBoite(titre: String): Job = action { s ->
        if (titre.isBlank()) return@action
        val boite = s.creerBoite(titre)
        _ecran.update { it.copy(boites = listOf(boite) + it.boites) }
    }

    fun supprimerBoite(boite: BoiteDepot): Job = action { s ->
        s.supprimerBoite(boite.id)
        _ecran.update { e -> e.copy(boites = e.boites.filter { it.id != boite.id }, message = translate("cas.depot.supprimee", boite.title)) }
    }

    /** Vérifie le lien de dépôt saisi dans le dialogue d'envoi : nom de la boîte et de son propriétaire. */
    fun verifierDepot(lien: String): Job = action { s ->
        _ecran.update { it.copy(boiteVerifiee = null) }
        if (lien.isBlank()) return@action
        val boite = s.verifierBoite(lien)
        _ecran.update { it.copy(boiteVerifiee = boite, dernierDepot = lien.trim()) }
    }

    /** Le lien de dépôt saisi a changé : la boîte vérifiée ne vaut plus. */
    fun oublierBoiteVerifiee() = _ecran.update { it.copy(boiteVerifiee = null) }
}
