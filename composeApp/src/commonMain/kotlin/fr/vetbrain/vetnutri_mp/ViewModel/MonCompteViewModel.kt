package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Compte.EtatConditions
import fr.vetbrain.vetnutri_mp.Compte.ImpactSuppression
import fr.vetbrain.vetnutri_mp.Compte.ServiceCompte
import fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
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

/** État de la section « Mon compte » (Paramètres). */
data class EcranMonCompte(
        /** null : pas encore vérifié ; faux : aucun compte connecté (fonction expliquée). */
        val disponible: Boolean? = null,
        val chargement: Boolean = false,
        val conditions: EtatConditions? = null,
        /** Case « J'ai lu et j'accepte » (jamais cochée d'avance). */
        val caseConditions: Boolean = false,
        /** Dialogue de suppression ouvert, avec ce que la suppression ferait. */
        val impact: ImpactSuppression? = null,
        /** Le serveur demande le code de double authentification (`totp_required`). */
        val totpDemande: Boolean = false,
        val message: String? = null,
        val erreur: String? = null,
        /** Compte supprimé : la vue ferme la session (version web) ou dissocie l'appareil. */
        val supprime: Boolean = false,
        /** Version du texte des conditions livré avec l'application. */
        val versionTexte: String = VERSION_CONDITIONS
) {
    /** Faux quand le serveur publie une version des conditions plus récente que ce texte. */
    val texteAJour: Boolean get() = conditions == null || conditions.currentVersion.isEmpty() || conditions.currentVersion == versionTexte
}

/**
 * « Mon compte » : export de toutes les données du compte, suppression du compte (mot de passe,
 * code TOTP s'il est actif), acceptation d'une nouvelle version des conditions d'utilisation.
 * [fournisseur] donne le service de la session (page web ou appareil associé) ; null sans compte.
 * [enregistrer] écrit le fichier d'export (boîte « Enregistrer sous » ou téléchargement).
 */
class MonCompteViewModel(
        private val fournisseur: suspend () -> ServiceCompte?,
        private val enregistrer: suspend (contenu: String, nomFichier: String) -> Boolean,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        versionTexte: String = VERSION_CONDITIONS
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranMonCompte(versionTexte = versionTexte))
    val ecran: StateFlow<EcranMonCompte> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceCompte) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("MonCompte", "Service indisponible : ${e.message}")
            null
        }
        if (service == null) {
            _ecran.update { it.copy(disponible = false, chargement = false) }
            return@launch
        }
        _ecran.update { it.copy(disponible = true, chargement = true, erreur = null, message = null) }
        try {
            bloc(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("MonCompte", "Action refusée : ${e.message}")
            _ecran.update { it.copy(erreur = translate("compte.erreur", e.message ?: "")) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    fun charger(): Job = action { s ->
        val conditions = s.conditions()
        _ecran.update { it.copy(conditions = conditions, caseConditions = false) }
    }

    private companion object {
        /** Date de l'export (champ « exportedAt » du fichier), pour le nom proposé. */
        val DATE_EXPORT = Regex("\"exportedAt\"\\s*:\\s*\"(\\d{4}-\\d{2}-\\d{2})")
    }

    fun cocherConditions(valeur: Boolean) = _ecran.update { it.copy(caseConditions = valeur) }

    /** Accepte la version du texte livré (jamais celle annoncée par le serveur, qui n'a pas été lue). */
    fun accepterConditions(): Job = action { s ->
        val etat = _ecran.value
        if (!etat.caseConditions || !etat.texteAJour) return@action
        val conditions = s.accepterConditions(etat.versionTexte)
        _ecran.update { it.copy(conditions = conditions, caseConditions = false, message = translate("compte.conditions.acceptation")) }
    }

    fun exporter(): Job = action { s ->
        val contenu = s.exporter()
        val date = DATE_EXPORT.find(contenu)?.groupValues?.get(1) ?: "export"
        val ok = enregistrer(contenu, "vetnutri-mes-donnees-$date.json")
        _ecran.update { it.copy(message = translate(if (ok) "compte.export.fait" else "compte.export.annule")) }
    }

    /** Ouvre la confirmation de suppression avec ses conséquences (relues sur le serveur). */
    fun demanderSuppression(): Job = action { s ->
        val impact = s.impactSuppression()
        _ecran.update { it.copy(impact = impact, totpDemande = impact.totpRequired) }
    }

    fun annulerSuppression() = _ecran.update { it.copy(impact = null, totpDemande = false) }

    fun confirmerSuppression(motDePasse: String, codeTotp: String): Job = action { s ->
        val impact = _ecran.value.impact ?: return@action
        if (!impact.canDelete || motDePasse.isEmpty()) return@action
        try {
            s.supprimer(motDePasse, codeTotp.takeIf { _ecran.value.totpDemande })
            _ecran.update { it.copy(impact = null, supprime = true, message = translate("compte.suppression.faite")) }
        } catch (e: ApiException) {
            if (e.code == "totp_required") {
                _ecran.update { it.copy(totpDemande = true) }
            }
            if (e.code == "sole_responsible" || e.code == "sole_group_responsible" || e.code == "last_admin") {
                // Situation changée depuis l'ouverture : conséquences relues.
                val nouveau = s.impactSuppression()
                _ecran.update { it.copy(impact = nouveau) }
            }
            throw e
        }
    }
}
