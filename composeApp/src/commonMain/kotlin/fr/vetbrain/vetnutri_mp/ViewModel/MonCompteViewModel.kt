package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Compte.EtatConditions
import fr.vetbrain.vetnutri_mp.Compte.EtatSecurite
import fr.vetbrain.vetnutri_mp.Compte.ImpactSuppression
import fr.vetbrain.vetnutri_mp.Compte.PreparationTotp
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
        /** Rôle de site et double authentification ; null avant la lecture. */
        val securite: EtatSecurite? = null,
        /** Dialogue d'activation de la double authentification ouvert. */
        val activationTotp: Boolean = false,
        /** Secret à saisir dans l'application d'authentification (après le mot de passe). */
        val preparationTotp: PreparationTotp? = null,
        /** Codes de secours, montrés une seule fois après l'activation. */
        val codesSecours: List<String> = emptyList(),
        /** Version du texte des conditions livré avec l'application. */
        val versionTexte: String = VERSION_CONDITIONS,
        /** Mes demandes de création d'une organisation (clinique, enseignement). */
        val demandes: List<fr.vetbrain.vetnutri_mp.Compte.DemandeOrganisation> = emptyList(),
        /** Données personnelles (null : pas encore lues, ou serveur sans profil modifiable). */
        val profil: fr.vetbrain.vetnutri_mp.Compte.ProfilCompte? = null,
        val formulaireProfil: Boolean = false,
        /** Formulaire de changement d'adresse de connexion ouvert. */
        val formulaireAdresse: Boolean = false,
        /** Formulaire de demande ouvert. */
        val formulaireOrganisation: Boolean = false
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
            _ecran.update { it.copy(erreur = translate("compte.erreur", e.messageLisible())) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    fun charger(): Job = action { s ->
        val conditions = s.conditions()
        _ecran.update { it.copy(conditions = conditions, caseConditions = false) }
        val securite = s.securite()
        _ecran.update { it.copy(securite = securite) }
        lireDemandes(s)
        lireProfil(s)
    }

    // --- Données personnelles ----------------------------------------------------------------

    private suspend fun lireProfil(s: ServiceCompte) {
        val profil = try {
            s.profil()
        } catch (e: fr.vetbrain.vetnutri_mp.Sync.ApiException) {
            // Serveur d'une version antérieure, sans profil modifiable.
            if (e.status != 404) throw e
            null
        }
        _ecran.update { it.copy(profil = profil) }
    }

    fun ouvrirFormulaireProfil() = _ecran.update { it.copy(formulaireProfil = true, erreur = null) }

    fun fermerFormulaireProfil() = _ecran.update { it.copy(formulaireProfil = false) }

    /**
     * Enregistre nom, numéro d'ordre et école ; un autre type de compte que l'actuel part en
     * demande à un administrateur (le type actuel retire la demande en attente).
     */
    fun enregistrerProfil(nom: String, numeroOrdre: String, ecole: String, profession: String): Job = action { s ->
        val actuel = _ecran.value.profil ?: return@action
        if (nom.isBlank()) return@action
        if (profession == fr.vetbrain.vetnutri_mp.Compte.TypeCompte.ENSEIGNANT && ecole.isBlank()) {
            _ecran.update { it.copy(erreur = translate("profil.ecole.requise")) }
            return@action
        }
        val typeChange = profession != actuel.profession || actuel.professionRequest != null
        val profil = s.modifierProfil(nom.trim(), numeroOrdre.trim(), ecole.trim(), profession.takeIf { typeChange })
        _ecran.update {
            it.copy(
                    profil = profil.copy(emailChange = actuel.emailChange, emailModifiable = actuel.emailModifiable), formulaireProfil = false,
                    message = translate(if (profil.professionRequest != null) "profil.typeDemande" else "profil.enregistre")
            )
        }
    }

    // --- Adresse de connexion ----------------------------------------------------------------

    fun ouvrirFormulaireAdresse() = _ecran.update { it.copy(formulaireAdresse = true, totpDemande = false, erreur = null, message = null) }

    fun fermerFormulaireAdresse() = _ecran.update { it.copy(formulaireAdresse = false, totpDemande = false, erreur = null) }

    /** Demande le changement ; le mot de passe et le code ne sont jamais gardés dans l'écran. */
    fun changerAdresse(courriel: String, motDePasse: String, codeTotp: String): Job = action { s ->
        val adresse = courriel.trim()
        if (motDePasse.isEmpty()) return@action
        if (!adresse.contains('@')) {
            _ecran.update { it.copy(erreur = translate("compte.adresse.invalide")) }
            return@action
        }
        try {
            s.changerAdresse(adresse, motDePasse, codeTotp.takeIf { _ecran.value.totpDemande })
        } catch (e: ApiException) {
            if (e.code == "totp_required") _ecran.update { it.copy(totpDemande = true) }
            throw e
        }
        _ecran.update { it.copy(formulaireAdresse = false, totpDemande = false) }
        lireProfil(s)
        _ecran.update { it.copy(message = translate("compte.adresse.demandee", adresse)) }
    }

    fun annulerChangementAdresse(): Job = action { s ->
        s.annulerChangementAdresse()
        lireProfil(s)
        _ecran.update { it.copy(message = translate("compte.adresse.annulee")) }
    }

    // --- Organisations ----------------------------------------------------------------------

    private suspend fun lireDemandes(s: ServiceCompte) {
        val demandes = try {
            s.demandesOrganisation()
        } catch (e: fr.vetbrain.vetnutri_mp.Sync.ApiException) {
            // Serveur d'une version antérieure, sans les demandes d'organisation.
            if (e.status != 404) throw e
            emptyList()
        }
        _ecran.update { it.copy(demandes = demandes) }
    }

    fun ouvrirFormulaireOrganisation() = _ecran.update { it.copy(formulaireOrganisation = true, erreur = null) }

    fun fermerFormulaireOrganisation() = _ecran.update { it.copy(formulaireOrganisation = false) }

    /** Dépose une demande de clinique ou d'établissement d'enseignement, validée par un administrateur. */
    fun demanderOrganisation(type: String, nom: String, message: String): Job = action { s ->
        if (nom.isBlank()) return@action
        s.demanderOrganisation(type, nom, message)
        _ecran.update { it.copy(formulaireOrganisation = false) }
        lireDemandes(s)
        _ecran.update { it.copy(message = translate("organisation.demandeEnvoyee", nom.trim())) }
    }

    fun retirerDemandeOrganisation(demandeId: String): Job = action { s ->
        s.retirerDemandeOrganisation(demandeId)
        lireDemandes(s)
    }

    // --- Double authentification ------------------------------------------------------------

    fun ouvrirActivationTotp() = _ecran.update { it.copy(activationTotp = true, preparationTotp = null, codesSecours = emptyList(), erreur = null) }

    /** Ferme le dialogue ; les codes de secours ne seront plus montrés. */
    fun fermerActivationTotp() = _ecran.update { it.copy(activationTotp = false, preparationTotp = null, codesSecours = emptyList()) }

    /** Étape 1 : le mot de passe donne le secret à saisir dans l'application d'authentification. */
    fun preparerTotp(motDePasse: String): Job = action { s ->
        if (motDePasse.isEmpty()) return@action
        val preparation = s.preparerTotp(motDePasse)
        _ecran.update { it.copy(preparationTotp = preparation) }
    }

    /** Étape 2 : un code de l'application active la double authentification. */
    fun confirmerTotp(code: String): Job = action { s ->
        if (code.isBlank() || _ecran.value.preparationTotp == null) return@action
        val codes = s.confirmerTotp(code)
        val securite = s.securite()
        _ecran.update { it.copy(codesSecours = codes, preparationTotp = null, securite = securite) }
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
            if (e.code == "sole_responsible" || e.code == "organisation_to_close" || e.code == "sole_group_responsible" || e.code == "last_admin") {
                // Situation changée depuis l'ouverture : conséquences relues.
                val nouveau = s.impactSuppression()
                _ecran.update { it.copy(impact = nouveau) }
            }
            throw e
        }
    }
}
