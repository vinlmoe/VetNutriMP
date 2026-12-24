package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Compte.AnnonceSite
import fr.vetbrain.vetnutri_mp.Examens.DatesExamens
import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Administration.ChangementEnAttente
import fr.vetbrain.vetnutri_mp.Administration.ComparaisonProposition
import fr.vetbrain.vetnutri_mp.Administration.changements
import fr.vetbrain.vetnutri_mp.Data.CelluleRevue
import fr.vetbrain.vetnutri_mp.Data.ComparaisonFiche
import fr.vetbrain.vetnutri_mp.Data.DecisionCellule
import fr.vetbrain.vetnutri_mp.Data.LignesFiche
import fr.vetbrain.vetnutri_mp.Administration.FichePartageeResume
import fr.vetbrain.vetnutri_mp.Administration.FichesPartagees
import fr.vetbrain.vetnutri_mp.Data.RevueProposition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import fr.vetbrain.vetnutri_mp.Administration.ClientAdministration
import fr.vetbrain.vetnutri_mp.Administration.CompteAdmin
import fr.vetbrain.vetnutri_mp.Administration.DetailOrganisation
import fr.vetbrain.vetnutri_mp.Administration.EtatServeur
import fr.vetbrain.vetnutri_mp.Administration.FicheCompte
import fr.vetbrain.vetnutri_mp.Administration.MembreAdmin
import fr.vetbrain.vetnutri_mp.Administration.OrganisationAdmin
import fr.vetbrain.vetnutri_mp.Administration.EntreeJournal
import fr.vetbrain.vetnutri_mp.Administration.InvitationAdmin
import fr.vetbrain.vetnutri_mp.Administration.DomaineValide
import fr.vetbrain.vetnutri_mp.Administration.OrganisationDomaine
import fr.vetbrain.vetnutri_mp.Administration.DemandeExtraction
import fr.vetbrain.vetnutri_mp.Administration.ExtractionRecherche
import fr.vetbrain.vetnutri_mp.Administration.FormulaireExtraction
import fr.vetbrain.vetnutri_mp.Administration.JeuRecherche
import fr.vetbrain.vetnutri_mp.Administration.JournalRecherche
import fr.vetbrain.vetnutri_mp.Administration.ResultatExtraction
import fr.vetbrain.vetnutri_mp.Administration.dateIsoPlausible
import fr.vetbrain.vetnutri_mp.Administration.PERIODES_STATISTIQUES
import fr.vetbrain.vetnutri_mp.Administration.StatistiquesSite
import fr.vetbrain.vetnutri_mp.Administration.PropositionAdmin
import fr.vetbrain.vetnutri_mp.Administration.ServiceAdministration
import fr.vetbrain.vetnutri_mp.Administration.StatutCompte
import fr.vetbrain.vetnutri_mp.Administration.StatutProposition
import fr.vetbrain.vetnutri_mp.Compte.DemandeOrganisation
import fr.vetbrain.vetnutri_mp.Compte.StatutDemande
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.SyncException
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

/** Fiche partagée ouverte pour être corrigée ; [revue] : ses cases, toutes modifiables. */
data class FicheOuverte(
        val resume: FichePartageeResume,
        /** Un changement attend déjà la publication : la fiche se lit seulement. */
        val enAttente: Boolean,
        val revue: RevueProposition,
        val decisions: Map<Int, DecisionCellule> = emptyMap()
) {
    val modifiee: Boolean get() = revue.retouchee(decisions)
}

/** État de l'écran « Administration du site ». */
data class EcranAdministration(
        /** null : pas encore vérifié ; faux : aucun compte connecté. */
        val disponible: Boolean? = null,
        /** Le serveur refuse l'administration à ce compte ou à cette session (403). */
        val accesRefuse: Boolean = false,
        val chargement: Boolean = false,
        val message: String? = null,
        val erreur: String? = null,
        // Comptes
        val statutComptes: String = StatutCompte.EN_ATTENTE,
        val comptes: List<CompteAdmin> = emptyList(),
        /** Une page suivante de comptes est à lire. */
        val comptesASuivre: Boolean = false,
        /** Fiche du compte ouvert. */
        val ficheCompte: FicheCompte? = null,
        /** Comptes qui demandent un changement de type. */
        val demandesType: List<CompteAdmin> = emptyList(),
        // Organisations (cliniques, enseignement)
        val statutDemandes: String = StatutDemande.EN_ATTENTE,
        val demandes: List<DemandeOrganisation> = emptyList(),
        /** Cabinets et écoles existants ; null avant la première lecture ou si le serveur ne les donne pas (404). */
        val organisations: List<OrganisationAdmin>? = null,
        /** Organisation ouverte, avec ses membres. */
        val organisation: DetailOrganisation? = null,
        // Serveur
        /** null avant la première lecture ou si le serveur ne le donne pas (404). */
        val serveur: EtatServeur? = null,
        val serveurIndisponible: Boolean = false,
        /** Annonces du site ; null avant la première lecture ou si le serveur ne les connaît pas (404). */
        val annonces: List<AnnonceSite>? = null,
        // Base partagée
        val statutPropositions: String = StatutProposition.EN_ATTENTE,
        val propositions: List<PropositionAdmin> = emptyList(),
        val totalPropositions: Int = 0,
        /** Proposition ouverte, comparée à la fiche partagée. */
        val comparaison: ComparaisonProposition? = null,
        /** Fiche proposée case par case ; null si son contenu n'a pas pu être lu (comparaison seule). */
        val revue: RevueProposition? = null,
        /** Décisions de l'administrateur par case ([CelluleRevue.index]) ; absente : retenue telle quelle. */
        val decisions: Map<Int, DecisionCellule> = emptyMap(),
        val changements: List<ChangementEnAttente> = emptyList(),
        /** Recherche dans la base partagée : table, texte, résultat (null : pas encore lue, ou serveur antérieur). */
        val tableFiches: String = TABLES_FICHES.first(),
        val texteFiches: String = "",
        val fichesPartagees: FichesPartagees? = null,
        val ficheOuverte: FicheOuverte? = null,
        // Journal et clés
        val journal: List<EntreeJournal> = emptyList(),
        /** Faux quand la dernière page du journal a été lue. */
        val journalASuivre: Boolean = false,
        val invitations: List<InvitationAdmin> = emptyList(),
        /** Domaines validés automatiquement ; null avant la lecture ou si le serveur n'a pas la liste (404). */
        val domainesValides: List<DomaineValide>? = null,
        /** Cabinets et écoles auxquels un domaine peut rattacher. */
        val organisationsDomaines: List<OrganisationDomaine> = emptyList(),
        // Pilotage
        /** Relevé du serveur ; null avant la première lecture ou si le serveur ne le fournit pas. */
        val statistiques: StatistiquesSite? = null,
        /** Période de l'évolution, en mois. */
        val periodeStatistiques: Int = 12,
        /** Le serveur, d'une version antérieure, n'a pas le pilotage (404). */
        val statistiquesIndisponibles: Boolean = false,
        // Recherche
        /** Journal des extractions ; null avant la première lecture ou si le serveur ne le fournit pas. */
        val journalRecherche: JournalRecherche? = null,
        /** Le serveur, d'une version antérieure, n'a pas le journal des extractions (404). */
        val rechercheIndisponible: Boolean = false,
        /** Rapport de l'extraction que cet écran vient de lancer. */
        val derniereExtraction: ResultatExtraction? = null,
        /** Jeu téléchargé, à enregistrer par la vue puis à oublier ([AdministrationSiteViewModel.jeuEnregistre]). */
        val jeuAEnregistrer: JeuRecherche? = null
) {
    companion object {
        /** Natures de fiche de la base partagée, dans l'ordre du choix. */
        val TABLES_FICHES = listOf("FOOD", "REFERENCE_EV", "EQUATIONS", "BIBLIO_REFS", "CUSTOM_NUTRIENTS")
    }
}

/**
 * Administration du site : validation des inscriptions, rôles, désactivation, réinitialisation
 * de la double authentification, propositions pour la base partagée et publication, journal,
 * clés d'invitation, pilotage (files d'attente et statistiques), extraction pour la recherche. [fournisseur] donne le service de la session (null sans compte connecté).
 * Chaque action relit ce qu'elle a changé : la liste affichée est toujours celle du serveur.
 */
class AdministrationSiteViewModel(
        private val fournisseur: suspend () -> ServiceAdministration?,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        /** Après une publication : la page (ou l'application) relit la base partagée. */
        private val apresPublication: () -> Unit = {}
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranAdministration())
    val ecran: StateFlow<EcranAdministration> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    fun effacerMessage() = _ecran.update { it.copy(message = null, erreur = null) }

    private fun action(bloc: suspend (ServiceAdministration) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Administration", "Service indisponible : ${e.message}")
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
            AppLog.w("Administration", "Action refusée : ${e.message}")
            // Seuls ces deux refus ferment l'écran ; un autre 403 (double authentification
            // obligatoire pour un administrateur…) est une action refusée, montrée comme telle.
            if (e is ApiException && e.code in REFUS_D_ACCES) {
                _ecran.update { it.copy(accesRefuse = true) }
            } else {
                _ecran.update { it.copy(erreur = translate("admin.erreur", e.messageLisible())) }
            }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    /** Relit les comptes, les propositions et les changements en attente. */
    fun charger(): Job = action { s ->
        _ecran.update { it.copy(accesRefuse = false) }
        lireComptes(s)
        lireDemandes(s)
        lirePropositions(s)
        lireChangements(s)
        lireStatistiques(s)
        lireServeur(s)
    }

    /** Lecture d'une route absente d'un serveur d'une version antérieure : null sur un 404. */
    private suspend fun <T> siPresente(lecture: suspend () -> T): T? = try {
        lecture()
    } catch (e: ApiException) {
        if (e.status != 404) throw e
        null
    }

    // --- Serveur ------------------------------------------------------------------------------

    private suspend fun lireServeur(s: ServiceAdministration) {
        val etat = siPresente { s.etatServeur() }
        _ecran.update { it.copy(serveur = etat, serveurIndisponible = etat == null) }
    }

    fun chargerServeur(): Job = action {
        lireServeur(it)
        lireAnnonces(it)
    }

    private suspend fun lireAnnonces(s: ServiceAdministration) {
        val annonces = siPresente { s.annonces() }
        _ecran.update { it.copy(annonces = annonces) }
    }

    /** Publie une annonce ; [debut] et [fin] : « AAAA-MM-JJ HH:MM » en heure locale, [debut] vide : tout de suite. */
    fun publierAnnonce(nature: String, fr: String, en: String, zh: String, debut: String, fin: String): Job {
        val debutIso = DatesExamens.versIso(debut)
        val finIso = DatesExamens.versIso(fin)
        if (fr.isBlank()) return saisieRefusee("admin.annonce.erreur.texte")
        if (finIso == null || (debut.isNotBlank() && debutIso == null)) return saisieRefusee("admin.annonce.erreur.dates")
        return action { s ->
            s.publierAnnonce(nature, fr.trim(), en.trim(), zh.trim(), debutIso, finIso)
            lireAnnonces(s)
            _ecran.update { it.copy(message = translate("admin.annonce.publiee")) }
        }
    }

    fun retirerAnnonce(annonce: AnnonceSite): Job = action { s ->
        s.retirerAnnonce(annonce.id)
        lireAnnonces(s)
        _ecran.update { it.copy(message = translate("admin.annonce.retiree")) }
    }

    fun purger(): Job = action { s ->
        val effacees = s.purger().values.sum()
        lireServeur(s)
        _ecran.update { it.copy(message = translate("admin.serveur.purge.faite", effacees.toString())) }
    }

    fun essayerCourriel(): Job = action { s ->
        if (s.essayerCourriel()) _ecran.update { it.copy(message = translate("admin.serveur.courriel.envoye")) }
        else _ecran.update { it.copy(erreur = translate("admin.serveur.courriel.echec")) }
    }

    fun noterEssaiRestauration(): Job = action { s ->
        s.noterEssaiRestauration()
        // Relu en entier : l'alerte disparaît avec l'essai noté
        lireServeur(s)
        _ecran.update { it.copy(message = translate("admin.serveur.restauration.notee")) }
    }

    fun reglerResume(actif: Boolean): Job = action { s ->
        val resume = s.reglerResume(actif)
        _ecran.update { it.copy(serveur = it.serveur?.copy(digest = resume)) }
    }

    /** Applique les migrations en attente avec un [code] de double authentification frais. */
    fun appliquerMigrations(code: String): Job {
        if (code.isBlank()) return saisieRefusee("admin.extraction.erreur.code")
        return action { s ->
            val appliquees = try {
                s.appliquerMigrations(code)
            } catch (e: ApiException) {
                // Une partie a pu passer avant l'échec : l'état affiché est relu.
                if (e.code == "migration_failed") lireServeur(s)
                throw e
            }
            lireServeur(s)
            _ecran.update { it.copy(message = translate("admin.serveur.migrations.faites", appliquees.size.toString())) }
        }
    }

    // --- Pilotage -----------------------------------------------------------------------------

    private suspend fun lireStatistiques(s: ServiceAdministration) {
        val releve = try {
            s.statistiques(_ecran.value.periodeStatistiques)
        } catch (e: ApiException) {
            // Serveur d'une version antérieure, sans le pilotage.
            if (e.status != 404) throw e
            null
        }
        _ecran.update { it.copy(statistiques = releve, statistiquesIndisponibles = releve == null) }
    }

    /** Relit le relevé (les décisions prises dans les autres onglets changent les files d'attente). */
    fun chargerStatistiques(): Job = action { lireStatistiques(it) }

    /** Change la période de l'évolution par mois ([PERIODES_STATISTIQUES]) et relit le relevé. */
    fun choisirPeriodeStatistiques(mois: Int): Job {
        if (mois !in PERIODES_STATISTIQUES) return Job().apply { complete() }
        _ecran.update { it.copy(periodeStatistiques = mois) }
        return action { lireStatistiques(it) }
    }

    // --- Recherche ----------------------------------------------------------------------------

    private suspend fun lireRecherche(s: ServiceAdministration) {
        val journal = try {
            s.extractionsRecherche()
        } catch (e: ApiException) {
            // Serveur d'une version antérieure, sans la recherche.
            if (e.status != 404) throw e
            null
        }
        _ecran.update { it.copy(journalRecherche = journal, rechercheIndisponible = journal == null) }
    }

    fun chargerRecherche(): Job = action { lireRecherche(it) }

    private fun saisieRefusee(cle: String): Job {
        _ecran.update { it.copy(erreur = translate(cle), message = null) }
        return Job().apply { complete() }
    }

    /**
     * Lance l'extraction saisie avec un [code] de double authentification frais. Une saisie en
     * erreur ne part pas : le code n'est pas consommé pour rien.
     */
    fun lancerExtraction(formulaire: FormulaireExtraction, code: String): Job {
        formulaire.erreur()?.let { return saisieRefusee(it) }
        val demande: DemandeExtraction = formulaire.demande(code) ?: return saisieRefusee("admin.extraction.erreur.code")
        return action { s ->
            val resultat = s.lancerExtraction(demande)
            _ecran.update {
                it.copy(
                        derniereExtraction = resultat,
                        message = translate("admin.extraction.extraite", resultat.report.animals.toString(), resultat.report.consultations.toString())
                )
            }
            lireRecherche(s)
        }
    }

    /** Note la transmission d'un jeu à un chercheur qui a signé l'engagement ([signeLe] : AAAA-MM-JJ). */
    fun noterTransmission(extraction: ExtractionRecherche, destinataire: String, engagement: String, signeLe: String, code: String): Job {
        when {
            destinataire.trim().length !in 3..500 -> return saisieRefusee("admin.extraction.erreur.destinataire")
            engagement.trim().length !in 1..255 -> return saisieRefusee("admin.extraction.erreur.engagement")
            !dateIsoPlausible(signeLe) -> return saisieRefusee("admin.extraction.erreur.date")
            code.isBlank() -> return saisieRefusee("admin.extraction.erreur.code")
        }
        return action { s ->
            s.noterTransmission(extraction.id, code, destinataire, engagement, signeLe)
            _ecran.update { it.copy(message = translate("admin.extraction.transmise")) }
            lireRecherche(s)
        }
    }

    /** Télécharge le jeu de données : la vue l'enregistre puis appelle [jeuEnregistre]. */
    fun telechargerJeu(extraction: ExtractionRecherche, code: String): Job {
        if (code.isBlank()) return saisieRefusee("admin.extraction.erreur.code")
        return action { s ->
            val contenu = s.telechargerExtraction(extraction.id, code)
            _ecran.update { it.copy(jeuAEnregistrer = JeuRecherche(extraction.file ?: "research-${extraction.id}.json", contenu)) }
        }
    }

    /** Le jeu téléchargé a été proposé à l'enregistrement : il n'est plus gardé en mémoire. */
    fun jeuEnregistre(enregistre: Boolean, nom: String) = _ecran.update {
        it.copy(
                jeuAEnregistrer = null,
                message = if (enregistre) translate("admin.extraction.telecharge", nom) else null,
                erreur = if (enregistre) null else translate("admin.extraction.nonEnregistre")
        )
    }

    private suspend fun lireDemandes(s: ServiceAdministration) {
        val demandes = try {
            s.demandesOrganisation(_ecran.value.statutDemandes)
        } catch (e: ApiException) {
            // Serveur d'une version antérieure, sans les demandes d'organisation.
            if (e.status != 404) throw e
            emptyList()
        }
        _ecran.update { it.copy(demandes = demandes) }
    }

    private suspend fun lireComptes(s: ServiceAdministration) {
        val statut = _ecran.value.statutComptes
        val comptes = s.comptes(statut)
        val demandesType = try {
            s.demandesTypeCompte()
        } catch (e: ApiException) {
            // Serveur d'une version antérieure, sans les changements de type.
            if (e.status != 404) throw e
            emptyList()
        }
        _ecran.update {
            // Statut changé pendant la lecture : la liste de l'autre statut arrive, celle-ci est dépassée.
            if (it.statutComptes != statut) it.copy(demandesType = demandesType)
            else it.copy(comptes = comptes, demandesType = demandesType, comptesASuivre = comptes.size >= ClientAdministration.PAGE_COMPTES)
        }
    }

    /** Page suivante de la liste des comptes. */
    fun comptesSuivants(): Job = action { s ->
        val ecran = _ecran.value
        val page = s.comptes(ecran.statutComptes, ecran.comptes.size)
        _ecran.update {
            if (it.statutComptes != ecran.statutComptes) it
            else it.copy(comptes = (it.comptes + page).distinctBy { c -> c.id }, comptesASuivre = page.size >= ClientAdministration.PAGE_COMPTES)
        }
    }

    // --- Fiche d'un compte --------------------------------------------------------------------

    fun ouvrirCompte(compteId: String): Job = action { s ->
        val fiche = s.ficheCompte(compteId)
        _ecran.update { it.copy(ficheCompte = fiche) }
    }

    fun fermerFicheCompte() = _ecran.update { it.copy(ficheCompte = null) }

    /** Ferme les sessions ouvertes du compte : il devra se reconnecter partout. */
    fun fermerSessions(compte: CompteAdmin): Job = action { s ->
        val fermees = s.fermerSessions(compte.id)
        val fiche = s.ficheCompte(compte.id)
        _ecran.update {
            it.copy(
                    ficheCompte = if (it.ficheCompte?.account?.id == compte.id) fiche else it.ficheCompte,
                    message = translate("admin.fiche.sessionsFermees", fermees.toString(), nom(compte))
            )
        }
    }

    fun deciderTypeCompte(compte: CompteAdmin, accepter: Boolean): Job = action { s ->
        s.deciderTypeCompte(compte.id, accepter)
        lireComptes(s)
        _ecran.update { it.copy(message = translate(if (accepter) "admin.type.accepte" else "admin.type.refuse", compte.displayName ?: compte.email)) }
    }

    private suspend fun lirePropositions(s: ServiceAdministration) {
        val liste = s.propositions(_ecran.value.statutPropositions)
        _ecran.update { it.copy(propositions = liste.proposals, totalPropositions = liste.total) }
    }

    private suspend fun lireChangements(s: ServiceAdministration) {
        val changements = s.changementsEnAttente()
        _ecran.update { it.copy(changements = changements) }
    }

    // --- Comptes ------------------------------------------------------------------------------

    fun choisirStatutComptes(statut: String): Job {
        _ecran.update { it.copy(statutComptes = statut, comptes = emptyList(), comptesASuivre = false) }
        return action { lireComptes(it) }
    }

    /** [sansCourriel] : compte dont l'adresse n'est pas confirmée, validé à la demande expresse de l'administrateur. */
    fun valider(compte: CompteAdmin, sansCourriel: Boolean = false): Job = action { s ->
        s.valider(compte.id, sansCourriel)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.valide", nom(compte))) }
    }

    fun refuser(compte: CompteAdmin, motif: String): Job = action { s ->
        if (motif.isBlank()) return@action
        s.refuser(compte.id, motif)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.refuse", nom(compte))) }
    }

    fun changerRole(compte: CompteAdmin, administrateur: Boolean): Job = action { s ->
        s.changerRole(compte.id, if (administrateur) "admin" else "user")
        lireComptes(s)
        _ecran.update {
            it.copy(message = translate(if (administrateur) "admin.comptes.nomme" else "admin.comptes.retire", nom(compte)))
        }
    }

    fun desactiver(compte: CompteAdmin): Job = action { s ->
        s.desactiver(compte.id)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.desactive", nom(compte))) }
    }

    fun reinitialiserTotp(compte: CompteAdmin): Job = action { s ->
        s.reinitialiserTotp(compte.id)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.totpReinitialise", nom(compte))) }
    }

    private fun nom(compte: CompteAdmin): String = compte.displayName?.takeIf { it.isNotBlank() } ?: compte.email

    // --- Organisations ------------------------------------------------------------------------

    fun choisirStatutDemandes(statut: String): Job {
        _ecran.update { it.copy(statutDemandes = statut, demandes = emptyList()) }
        return action { lireDemandes(it) }
    }

    fun accepterOrganisation(demande: DemandeOrganisation): Job = action { s ->
        s.accepterOrganisation(demande.id)
        lireDemandes(s)
        if (_ecran.value.organisations != null) lireOrganisations(s)
        _ecran.update { it.copy(message = translate("admin.organisations.acceptee", demande.name)) }
    }

    fun refuserOrganisation(demande: DemandeOrganisation, motif: String): Job = action { s ->
        if (motif.isBlank()) return@action
        s.refuserOrganisation(demande.id, motif)
        lireDemandes(s)
        _ecran.update { it.copy(message = translate("admin.organisations.refusee", demande.name)) }
    }

    private suspend fun lireOrganisations(s: ServiceAdministration) {
        val organisations = siPresente { s.organisations() }
        _ecran.update { it.copy(organisations = organisations) }
    }

    fun chargerOrganisations(): Job = action { lireOrganisations(it) }

    fun ouvrirOrganisation(organisation: OrganisationAdmin): Job = action { s ->
        val detail = s.organisation(organisation.id)
        _ecran.update { it.copy(organisation = detail) }
    }

    fun fermerOrganisation() = _ecran.update { it.copy(organisation = null) }

    /** Intervention sur les membres de l'organisation ouverte : le serveur rend l'organisation relue. */
    private fun intervenir(message: String, bloc: suspend (ServiceAdministration, String) -> DetailOrganisation): Job = action { s ->
        val ouverte = _ecran.value.organisation?.workspace ?: return@action
        val detail = bloc(s, ouverte.id)
        _ecran.update { it.copy(organisation = if (it.organisation?.workspace?.id == ouverte.id) detail else it.organisation) }
        lireOrganisations(s)
        lireServeur(s)
        _ecran.update { it.copy(message = message) }
    }

    fun ajouterMembre(courriel: String, role: String): Job {
        if (!courriel.contains('@')) return saisieRefusee("admin.organisations.membre.courrielInvalide")
        return intervenir(translate("admin.organisations.membre.ajoute", courriel.trim())) { s, id -> s.ajouterMembre(id, courriel, role) }
    }

    fun changerRoleMembre(membre: MembreAdmin, role: String): Job {
        if (role == membre.role) return Job().apply { complete() }
        return intervenir(translate("admin.organisations.membre.roleChange", membre.displayName)) { s, id -> s.changerRoleMembre(id, membre.userId, role) }
    }

    fun retirerMembre(membre: MembreAdmin): Job =
            intervenir(translate("admin.organisations.membre.retire", membre.displayName)) { s, id -> s.retirerMembre(id, membre.userId) }

    // --- Base partagée ------------------------------------------------------------------------

    fun choisirStatutPropositions(statut: String): Job {
        _ecran.update { it.copy(statutPropositions = statut, propositions = emptyList(), totalPropositions = 0) }
        return action { lirePropositions(it) }
    }

    fun ouvrirProposition(proposition: PropositionAdmin): Job = action { s -> lireProposition(s, proposition.id) }

    /** Comparaison et fiche proposée entière : la revue repart sans décision. */
    private suspend fun lireProposition(s: ServiceAdministration, id: String) {
        val comparaison = s.comparaison(id)
        val revue = try {
            s.contenuProposition(id)?.let { revueDe(comparaison, it) }
        } catch (e: SyncException) {
            // Sans le contenu, la proposition reste décidable d'un bloc sur la comparaison.
            AppLog.w("Administration", "Contenu de la proposition illisible : ${e.message}")
            null
        }
        _ecran.update { it.copy(comparaison = comparaison, revue = revue, decisions = emptyMap()) }
    }

    private fun revueDe(comparaison: ComparaisonProposition, contenu: JsonObject): RevueProposition? {
        val table = (contenu["table"] as? JsonPrimitive)?.content ?: return null
        val rowId = (contenu["rowId"] as? JsonPrimitive)?.content ?: return null
        val lignes = lignesDe(contenu) ?: return null
        return RevueProposition.construire(table, rowId, lignes, comparaison.changements(table, lignes))
    }

    private fun lignesDe(contenu: JsonObject): LignesFiche? =
            (contenu["rows"] as? JsonObject)?.mapValues { (_, l) -> (l as? JsonArray).orEmpty().mapNotNull { it as? JsonObject } }

    fun fermerProposition() = _ecran.update { it.copy(comparaison = null, revue = null, decisions = emptyMap()) }

    /** Retient ou écarte un écart de la proposition ouverte. */
    fun retenir(cellule: CelluleRevue, retenue: Boolean) = _ecran.update {
        it.copy(decisions = it.decisions + (cellule.index to (it.decisions[cellule.index] ?: DecisionCellule()).copy(retenue = retenue)))
    }

    /** Retient ou écarte tous les écarts. */
    fun retenirTout(retenue: Boolean) = _ecran.update { e ->
        val revue = e.revue ?: return@update e
        e.copy(decisions = revue.changees.associate { c ->
            c.index to (e.decisions[c.index] ?: DecisionCellule()).copy(retenue = retenue)
        })
    }

    /** Remplace la valeur proposée d'une case ([valeur] null : retour à la proposition). */
    fun retoucher(cellule: CelluleRevue, valeur: JsonElement?) = _ecran.update {
        it.copy(decisions = it.decisions + (cellule.index to (it.decisions[cellule.index] ?: DecisionCellule()).copy(retouche = valeur)))
    }

    /** Décision sur la proposition ouverte, avec la version relue dans la comparaison. */
    private fun decider(message: String, bloc: suspend (ServiceAdministration, PropositionAdmin) -> Unit): Job = action { s ->
        val proposition = _ecran.value.comparaison?.proposal ?: return@action
        try {
            bloc(s, proposition)
        } catch (e: ApiException) {
            if (e.code == "row_version_mismatch") {
                // L'auteur a modifié sa proposition depuis la lecture : elle est relue, rien n'est décidé.
                lireProposition(s, proposition.id)
                throw ApiException(e.status, e.code, translate("admin.propositions.modifiee"))
            }
            throw e
        }
        _ecran.update { it.copy(comparaison = null, revue = null, decisions = emptyMap()) }
        lirePropositions(s)
        lireChangements(s)
        _ecran.update { it.copy(message = message) }
    }

    /**
     * Accepte la proposition ouverte. Des écarts écartés ou des valeurs retouchées dans la revue :
     * la fiche décidée part avec l'acceptation ; sinon la proposition est acceptée telle quelle.
     */
    fun accepter(reponse: String): Job = decider(translate("admin.propositions.acceptee")) { s, p ->
        val ecran = _ecran.value
        val revue = ecran.revue
        if (revue != null && revue.rienRetenu(ecran.decisions)) {
            throw SyncException(translate("admin.revue.rienRetenu"))
        }
        s.accepter(p.id, p.rowVersion, reponse, revue?.takeIf { it.retouchee(ecran.decisions) }?.contenu(ecran.decisions))
    }

    fun refuserProposition(reponse: String): Job {
        if (reponse.isBlank()) return Job().apply { complete() }
        return decider(translate("admin.propositions.refusee")) { s, p -> s.refuserProposition(p.id, p.rowVersion, reponse) }
    }

    fun demanderComplement(reponse: String): Job {
        if (reponse.isBlank()) return Job().apply { complete() }
        return decider(translate("admin.propositions.complementDemande")) { s, p -> s.demanderComplement(p.id, p.rowVersion, reponse) }
    }

    // Fiches de la base partagée, corrigées ou retirées directement

    private suspend fun lireFiches(s: ServiceAdministration) {
        val e = _ecran.value
        val fiches = siPresente { s.fichesPartagees(e.tableFiches, e.texteFiches) }
        _ecran.update { if (it.tableFiches == e.tableFiches && it.texteFiches == e.texteFiches) it.copy(fichesPartagees = fiches) else it }
    }

    fun chercherFiches(table: String, texte: String): Job {
        _ecran.update {
            // La liste d'une autre table ne reste pas affichée sous le nouveau choix
            it.copy(tableFiches = table, texteFiches = texte, fichesPartagees = if (table == it.tableFiches) it.fichesPartagees else FichesPartagees())
        }
        return action { lireFiches(it) }
    }

    fun ouvrirFiche(fiche: FichePartageeResume): Job = action { s ->
        val lue = s.fichePartagee(fiche.table, fiche.rowId)
        val lignes = lignesDe(lue.content) ?: throw SyncException(translate("admin.fiches.illisible"))
        _ecran.update { it.copy(ficheOuverte = FicheOuverte(fiche, lue.pending, RevueProposition.edition(fiche.table, fiche.rowId, lignes))) }
    }

    fun fermerFiche() = _ecran.update { it.copy(ficheOuverte = null) }

    /** Corrige une case de la fiche ouverte ; la valeur d'origine annule la correction. */
    fun corrigerFiche(cellule: CelluleRevue, valeur: JsonElement?) = _ecran.update { e ->
        val fiche = e.ficheOuverte?.takeIf { !it.enAttente } ?: return@update e
        val decisions = if (valeur == null || ComparaisonFiche.memeValeur(valeur, cellule.apres)) fiche.decisions - cellule.index
        else fiche.decisions + (cellule.index to DecisionCellule(retouche = valeur))
        e.copy(ficheOuverte = fiche.copy(decisions = decisions))
    }

    private fun changerFiche(message: String, bloc: suspend (ServiceAdministration, FicheOuverte) -> Unit): Job = action { s ->
        val fiche = _ecran.value.ficheOuverte?.takeIf { !it.enAttente } ?: return@action
        bloc(s, fiche)
        _ecran.update { it.copy(ficheOuverte = null) }
        lireChangements(s)
        lireFiches(s)
        _ecran.update { it.copy(message = message) }
    }

    /** Les corrections deviennent une nouvelle version, en attente de publication. */
    fun enregistrerFiche(): Job = changerFiche(translate("admin.fiches.enregistree")) { s, f ->
        if (!f.modifiee) throw SyncException(translate("admin.fiches.rienChange"))
        s.nouvelleVersionFiche(f.resume.table, f.resume.rowId, f.revue.contenu(f.decisions))
    }

    fun retirerFiche(motif: String): Job = changerFiche(translate("admin.fiches.retiree")) { s, f ->
        s.retirerFiche(f.resume.table, f.resume.rowId, motif)
    }

    fun annulerChangement(changement: ChangementEnAttente): Job = action { s ->
        s.annulerChangement(changement.id)
        lireChangements(s)
        lirePropositions(s)
        if (_ecran.value.fichesPartagees != null) lireFiches(s)
        _ecran.update { it.copy(message = translate("admin.publication.annule")) }
    }

    fun publier(notes: String): Job = action { s ->
        if (notes.isBlank()) return@action
        val publication = s.publier(notes)
        apresPublication()
        lireChangements(s)
        lirePropositions(s)
        if (_ecran.value.fichesPartagees != null) lireFiches(s)
        _ecran.update {
            it.copy(message = translate("admin.publication.faite", publication.version.toString(), publication.changes.toString()))
        }
    }

    // --- Journal et clés d'invitation ---------------------------------------------------------

    fun chargerJournal(): Job = action { s ->
        val entrees = s.journal()
        _ecran.update { it.copy(journal = entrees, journalASuivre = entrees.size >= PAGE_JOURNAL) }
    }

    fun journalSuivant(): Job = action { s ->
        val dernier = _ecran.value.journal.lastOrNull()?.id ?: return@action
        val entrees = s.journal(dernier)
        _ecran.update { it.copy(journal = it.journal + entrees, journalASuivre = entrees.size >= PAGE_JOURNAL) }
    }

    // --- Domaines validés automatiquement ------------------------------------------------------

    fun chargerDomainesValides(): Job = action { s ->
        val liste = try {
            s.domainesValides()
        } catch (e: ApiException) {
            // Serveur d'une version antérieure, sans la liste.
            if (e.status != 404) throw e
            null
        }
        _ecran.update { it.copy(domainesValides = liste?.domains, organisationsDomaines = liste?.organisations.orEmpty()) }
    }

    /** [espaceId] : organisation où entrent les comptes validés ; [role] : leur rôle (voir [ServiceAdministration.ajouterDomaineValide]). */
    fun ajouterDomaineValide(domaine: String, note: String?, espaceId: String? = null, role: String? = null): Job = action { s ->
        val liste = s.ajouterDomaineValide(domaine, note, espaceId, role)
        _ecran.update { it.copy(domainesValides = liste.domains, organisationsDomaines = liste.organisations) }
    }

    fun retirerDomaineValide(domaine: String): Job = action { s ->
        val liste = s.retirerDomaineValide(domaine)
        _ecran.update { it.copy(domainesValides = liste.domains, organisationsDomaines = liste.organisations) }
    }

    fun chargerInvitations(): Job = action { s ->
        val cles = s.invitations()
        _ecran.update { it.copy(invitations = cles) }
    }

    fun revoquerInvitation(cle: InvitationAdmin): Job = action { s ->
        s.revoquerInvitation(cle.id)
        val cles = s.invitations()
        _ecran.update { it.copy(invitations = cles, message = translate("admin.cles.revoquee.faite")) }
    }

    private companion object {
        /** Compte non administrateur, ou session ouverte sans double authentification (`Http/Kernel.php`). */
        val REFUS_D_ACCES = setOf("admin_required", "admin_totp_required")

        /** Taille d'une page du journal demandée au serveur. */
        const val PAGE_JOURNAL = 100
    }
}
