package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Compte.ApercuEspace
import fr.vetbrain.vetnutri_mp.Compte.CleInvitation
import fr.vetbrain.vetnutri_mp.Compte.EntreeJournalEspace
import fr.vetbrain.vetnutri_mp.Compte.EtatInvitation
import fr.vetbrain.vetnutri_mp.Compte.Identite
import fr.vetbrain.vetnutri_mp.Compte.ListeCourriels
import fr.vetbrain.vetnutri_mp.Compte.MembreEspace
import fr.vetbrain.vetnutri_mp.Compte.ResultatInvitation
import fr.vetbrain.vetnutri_mp.Compte.RoleEspace
import fr.vetbrain.vetnutri_mp.Compte.ServiceMembres
import fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation
import fr.vetbrain.vetnutri_mp.Examens.EtudiantInscrit
import fr.vetbrain.vetnutri_mp.Examens.GroupeEtudiants
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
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

/** Parties de la gestion d'un espace ; libellé `membres.section.<cle>`. */
enum class SectionEspace(val cle: String) {
    APERCU("apercu"), MEMBRES("membres"), INVITATIONS("invitations"), ETUDIANTS("etudiants"), IDENTITE("identite"), SECURITE("securite"), JOURNAL("journal")
}

/** Invitation d'une promotion (école) : liste saisie, avancement, bilan du dernier envoi. */
data class EcranPromotion(
        /** Texte collé ou lu dans un fichier ; après un envoi, seulement les adresses à reprendre. */
        val texte: String = "",
        /** Adresses traitées et à traiter pendant un envoi ; null : aucun envoi en cours. */
        val avancement: Pair<Int, Int>? = null,
        /** Nombre d'adresses par état ([fr.vetbrain.vetnutri_mp.Compte.EtatInvitation]) du dernier envoi. */
        val bilan: Map<String, Int> = emptyMap()
) {
    val liste: ListeCourriels by lazy { ListeCourriels.lire(texte) }
}

/** Action grave d'un responsable, qui redemande son mot de passe ; libellé `membres.securite.<cle>`. */
enum class ActionProtegee(val cle: String) { EXPORTER("exporter"), FERMER("fermer"), LEVER_TOTP("totp.lever"), TRANSMETTRE("transmettre") }

/** Transmission en attente du mot de passe : [membre] devient responsable, le compte prend [monRole]. */
data class Transmission(val membre: MembreEspace, val monRole: String)

data class EcranMembresEspace(
        /** Espaces partagés du compte ; null avant la première lecture. */
        val espaces: List<EspaceApi>? = null,
        /** Espace dont les membres sont affichés. */
        val espace: EspaceApi? = null,
        val membres: List<MembreEspace> = emptyList(),
        /** Clés d'invitation (responsable seulement). */
        val cles: List<CleInvitation> = emptyList(),
        /** Clé qui vient d'être créée : sa valeur n'est montrée qu'une fois. */
        val cleCreee: CleInvitation? = null,
        /** Section affichée (responsable ; un autre membre ne voit que les membres). */
        val section: SectionEspace = SectionEspace.MEMBRES,
        /** Nombres de l'espace ; null avant la lecture ou si le serveur ne les donne pas (404). */
        val apercu: ApercuEspace? = null,
        /** Étudiants inscrits (école) ; null avant la première lecture. */
        val etudiants: List<EtudiantInscrit>? = null,
        /** Groupes d'étudiants (école dont le serveur les connaît). */
        val groupes: List<GroupeEtudiants> = emptyList(),
        /** Action en attente du mot de passe ; [totpDemande] : le serveur veut aussi le code. */
        val actionProtegee: ActionProtegee? = null,
        val totpDemande: Boolean = false,
        val transmission: Transmission? = null,
        /** Journal de l'espace ; null avant la première lecture. */
        val journal: List<EntreeJournalEspace>? = null,
        val journalASuivre: Boolean = false,
        val promotion: EcranPromotion = EcranPromotion(),
        val chargement: Boolean = false,
        val erreur: String? = null,
        val message: String? = null
) {
    /** Le compte gère-t-il l'espace ouvert (rôles, retraits, clés) ? */
    val gestion: Boolean get() = espace?.role == RoleEspace.RESPONSABLE

    /** Une école dont le serveur sait inviter une promotion. */
    val promotionPossible: Boolean
        get() = gestion && espace?.type == TypeOrganisation.ENSEIGNEMENT && (apercu?.classInviteSize ?: 0) > 0

    /** Une école dont le serveur connaît les groupes d'étudiants. */
    val groupesPossibles: Boolean
        get() = gestion && espace?.type == TypeOrganisation.ENSEIGNEMENT && apercu?.studentGroups != null

    /** Sections du responsable ; vue d'ensemble et journal seulement si le serveur les donne. */
    val sections: List<SectionEspace> get() = SectionEspace.entries.filter {
        when (it) {
            SectionEspace.MEMBRES -> true
            SectionEspace.APERCU, SectionEspace.JOURNAL -> gestion && apercu != null
            SectionEspace.SECURITE -> gestion && (apercu?.closureDelayDays ?: 0) > 0
            SectionEspace.ETUDIANTS -> gestion && espace?.type == TypeOrganisation.ENSEIGNEMENT
            else -> gestion
        }
    }

    /** Écran sans espace ouvert, la liste des espaces gardée. */
    internal fun sansEspace(): EcranMembresEspace = EcranMembresEspace(espaces = espaces, chargement = chargement)
}

/**
 * Espace partagé (« Mon compte », section Organisation) : liste des membres pour tous ; pour le
 * responsable, vue d'ensemble, rôles, retraits, clés d'invitation (aussi envoyées par courriel),
 * étudiants inscrits d'une école et journal ([SectionEspace]). Un compte peut aussi [rejoindre] un
 * espace avec une clé. Le serveur garde le dernier mot (un espace
 * ne reste jamais sans responsable) : son refus est affiché tel quel.
 */
class MembresEspaceViewModel(
        private val fournisseur: suspend () -> ServiceMembres?,
        /** Appelé après un renommage ou un départ : les autres écrans relisent la liste des espaces. */
        private val apresChangement: suspend () -> Unit = {},
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        private val maintenant: () -> kotlin.time.Instant = { Clock.System.now() },
        /** Écrit le fichier d'export (boîte « Enregistrer sous » ou téléchargement). */
        private val enregistrer: suspend (contenu: String, nomFichier: String) -> Boolean = { _, _ -> false }
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranMembresEspace())
    val ecran: StateFlow<EcranMembresEspace> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceMembres) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("MembresEspace", "Service indisponible : ${e.message}")
            null
        } ?: return@launch
        _ecran.update { it.copy(chargement = true, erreur = null, message = null) }
        try {
            bloc(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            _ecran.update { it.copy(erreur = e.message ?: translate("membres.erreur")) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    /** Espaces partagés du compte (rien n'est affiché sans session ni espace partagé). */
    fun charger(): Job = action { s -> _ecran.update { it.copy(espaces = s.espacesPartages()) } }

    fun ouvrir(espace: EspaceApi): Job {
        _ecran.update { it.sansEspace().copy(espace = espace) }
        return action { lire(it) }
    }

    fun fermer() {
        _ecran.update { it.sansEspace() }
    }

    private suspend fun lire(s: ServiceMembres) {
        val espace = _ecran.value.espace ?: return
        val membres = s.membres(espace.id)
        val gestion = _ecran.value.gestion
        val cles = if (gestion) s.cles(espace.id) else emptyList()
        val apercu = if (gestion) lireApercu(s, espace.id) else null
        val groupes = if (gestion && espace.type == TypeOrganisation.ENSEIGNEMENT && apercu?.studentGroups != null) s.groupes(espace.id) else emptyList()
        _ecran.update {
            if (it.espace?.id != espace.id) it
            else it.copy(
                    membres = membres, cles = cles, apercu = apercu, groupes = groupes,
                    // À l'ouverture, la vue d'ensemble d'abord ; ensuite la section choisie reste.
                    section = if (it.apercu == null && apercu != null && it.section == SectionEspace.MEMBRES) SectionEspace.APERCU else it.section,
                    // Ce que cette lecture ne reprend pas sera relu à l'affichage de sa section
                    journal = null, journalASuivre = false
            )
        }
        if (_ecran.value.section == SectionEspace.JOURNAL) lireJournal(s)
    }

    private suspend fun lireApercu(s: ServiceMembres, espaceId: String): ApercuEspace? = try {
        s.apercu(espaceId)
    } catch (e: ApiException) {
        // Serveur d'une version antérieure, sans la vue d'ensemble ni le journal.
        if (e.status != 404) throw e
        null
    }

    /** Affiche une section ; les étudiants et le journal se lisent à la première ouverture. */
    fun choisirSection(section: SectionEspace): Job {
        _ecran.update { it.copy(section = section, erreur = null, message = null) }
        val ecran = _ecran.value
        return when {
            section == SectionEspace.ETUDIANTS && ecran.etudiants == null -> action { lireEtudiants(it) }
            section == SectionEspace.JOURNAL && ecran.journal == null -> action { lireJournal(it) }
            else -> Job().apply { complete() }
        }
    }

    private suspend fun lireEtudiants(s: ServiceMembres) {
        val espace = _ecran.value.espace ?: return
        val etudiants = s.etudiants(espace.id)
        _ecran.update { if (it.espace?.id == espace.id) it.copy(etudiants = etudiants) else it }
    }

    private suspend fun lireJournal(s: ServiceMembres) {
        val espace = _ecran.value.espace ?: return
        val entrees = s.journal(espace.id)
        _ecran.update { if (it.espace?.id == espace.id) it.copy(journal = entrees, journalASuivre = entrees.size >= PAGE_JOURNAL) else it }
    }

    fun journalSuivant(): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        val dernier = _ecran.value.journal?.lastOrNull()?.id ?: return@action
        val entrees = s.journal(espace.id, dernier)
        _ecran.update {
            if (it.espace?.id == espace.id) it.copy(journal = it.journal.orEmpty() + entrees, journalASuivre = entrees.size >= PAGE_JOURNAL) else it
        }
    }

    /** Désinscrit un étudiant de l'école ouverte (ses copies rendues restent au serveur). */
    fun retirerEtudiant(etudiant: EtudiantInscrit): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        s.retirerEtudiant(espace.id, etudiant.userId)
        lire(s)
        lireEtudiants(s)
        _ecran.update { it.copy(message = translate("membres.etudiant.retire", etudiant.displayName)) }
    }

    // --- Groupes d'étudiants ----------------------------------------------------------------

    /** Relit étudiants, groupes et nombres après un changement. */
    private suspend fun relireEcole(s: ServiceMembres, message: String) {
        lire(s)
        lireEtudiants(s)
        _ecran.update { it.copy(message = message) }
    }

    fun creerGroupe(nom: String): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        if (nom.isBlank()) return@action
        val groupe = s.creerGroupe(espace.id, nom.trim())
        relireEcole(s, translate("membres.groupe.cree", groupe.name))
    }

    fun renommerGroupe(groupe: GroupeEtudiants, nom: String): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        if (nom.isBlank() || nom.trim() == groupe.name) return@action
        val renomme = s.renommerGroupe(espace.id, groupe.id, nom.trim())
        relireEcole(s, translate("membres.groupe.renomme", renomme.name))
    }

    /** Supprime le groupe, pas ses étudiants (refusé par le serveur si un examen en cours lui est réservé). */
    fun supprimerGroupe(groupe: GroupeEtudiants): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        s.supprimerGroupe(espace.id, groupe.id)
        relireEcole(s, translate("membres.groupe.supprime", groupe.name))
    }

    fun ajouterAuGroupe(groupe: GroupeEtudiants, comptes: Collection<String>): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        comptes.chunked(LOT_ETUDIANTS).forEach { s.changerGroupe(espace.id, groupe.id, ajouts = it) }
        relireEcole(s, translate("membres.groupe.ajoutes", comptes.size.toString(), groupe.name))
    }

    fun retirerDuGroupe(groupe: GroupeEtudiants, comptes: Collection<String>): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        comptes.chunked(LOT_ETUDIANTS).forEach { s.changerGroupe(espace.id, groupe.id, retraits = it) }
        relireEcole(s, translate("membres.groupe.retires", comptes.size.toString(), groupe.name))
    }

    /** Désinscrit une sélection (promotion en fin d'année) ; les copies rendues restent à l'école. */
    fun retirerEtudiants(comptes: Collection<String>): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        val retires = comptes.chunked(LOT_ETUDIANTS).sumOf { s.retirerEtudiants(espace.id, it) }
        relireEcole(s, translate("membres.etudiants.retires", retires.toString()))
    }

    // --- Sécurité, export et fermeture ------------------------------------------------------

    private suspend fun poserEspace(espace: EspaceApi) {
        _ecran.update { e ->
            e.copy(
                    espace = if (e.espace?.id == espace.id) espace else e.espace,
                    espaces = e.espaces?.map { if (it.id == espace.id) espace else it }
            )
        }
        apresChangement()
    }

    fun exigerDoubleAuthentification(): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        poserEspace(s.exigerDoubleAuthentification(espace.id, true))
        lire(s)
        _ecran.update { it.copy(message = translate("membres.securite.totp.demandee")) }
    }

    fun annulerFermeture(): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        poserEspace(s.annulerFermeture(espace.id))
        _ecran.update { it.copy(message = translate("membres.securite.fermer.annulee", espace.name)) }
    }

    fun demanderIdentite(action: ActionProtegee) = _ecran.update { it.copy(actionProtegee = action, totpDemande = false, erreur = null, message = null) }

    fun abandonnerAction() = _ecran.update { it.copy(actionProtegee = null, transmission = null, totpDemande = false, erreur = null) }

    /**
     * Demande le mot de passe pour transmettre l'espace. Partir de l'espace [espaceUtiliseId]
     * (ouvert ou associé à l'appareil) est refusé sur le poste, comme dans [quitter].
     */
    fun demanderTransmission(membre: MembreEspace, monRole: String, espaceUtiliseId: String?) {
        if (monRole == RoleEspace.DEPART && _ecran.value.espace?.id == espaceUtiliseId) {
            _ecran.update { it.copy(erreur = translate("membres.quitter.espaceOuvert"), message = null) }
            return
        }
        _ecran.update { it.copy(transmission = Transmission(membre, monRole)) }
        demanderIdentite(ActionProtegee.TRANSMETTRE)
    }

    /** L'espace est transmis : le compte n'en est plus responsable, ou n'en est plus membre. */
    private suspend fun transmettre(s: ServiceMembres, espace: EspaceApi, transmission: Transmission, identite: Identite) {
        val reste = s.transmettre(espace.id, transmission.membre.userId, transmission.monRole, identite)
        if (reste == null) {
            _ecran.update { e -> e.sansEspace().copy(espaces = e.espaces?.filterNot { it.id == espace.id }) }
            apresChangement()
        } else {
            poserEspace(reste)
            _ecran.update { it.copy(section = SectionEspace.MEMBRES, etudiants = null) }
            lire(s)
        }
    }

    /** Exécute l'action en attente ; le mot de passe et le code ne sont jamais gardés dans l'écran. */
    fun confirmerIdentite(motDePasse: String, code: String): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        val protegee = _ecran.value.actionProtegee ?: return@action
        if (motDePasse.isEmpty()) return@action
        val identite = Identite(motDePasse, code.takeIf { _ecran.value.totpDemande })
        val message = try {
            when (protegee) {
                ActionProtegee.EXPORTER -> {
                    val contenu = s.exporter(espace.id, identite)
                    val ecrit = enregistrer(contenu, "vetnutri-organisation-${maintenant().toString().take(10)}.json")
                    translate(if (ecrit) "membres.securite.exporter.fait" else "compte.export.annule")
                }
                ActionProtegee.FERMER -> {
                    val ferme = s.fermer(espace.id, identite)
                    poserEspace(ferme)
                    translate("membres.securite.fermer.fait", espace.name, dateHeureIsoLisible(ferme.closingAt))
                }
                ActionProtegee.TRANSMETTRE -> {
                    val transmission = _ecran.value.transmission ?: return@action
                    transmettre(s, espace, transmission, identite)
                    translate("membres.securite.transmettre.fait", espace.name, transmission.membre.displayName)
                }
                ActionProtegee.LEVER_TOTP -> {
                    poserEspace(s.exigerDoubleAuthentification(espace.id, false, identite))
                    translate("membres.securite.totp.levee")
                }
            }
        } catch (e: ApiException) {
            if (e.code == "totp_required") _ecran.update { it.copy(totpDemande = true) }
            throw e
        }
        _ecran.update { it.copy(actionProtegee = null, transmission = null, totpDemande = false, journal = null, message = message) }
    }

    /**
     * Le compte entre dans une clinique ou une école avec une clé reçue. Une clé d'étudiant
     * inscrit aux examens, sans faire entrer dans l'espace : le message le dit.
     */
    fun rejoindre(cle: String): Job = action { s ->
        if (cle.isBlank()) return@action
        val espace = s.rejoindre(cle)
        _ecran.update { it.copy(espaces = s.espacesPartages()) }
        apresChangement()
        _ecran.update {
            it.copy(message = translate(if (espace.role == RoleEspace.ETUDIANT) "membres.rejoindre.etudiant" else "membres.rejoindre.fait", espace.name))
        }
    }

    fun changerRole(membre: MembreEspace, role: String): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        if (membre.role == role) return@action
        s.changerRole(espace.id, membre.userId, role)
        lire(s)
        _ecran.update {
            it.copy(message = translate("membres.roleChange", membre.displayName, translate(RoleEspace.cleLibelle(role, espace.type))))
        }
    }

    fun retirer(membre: MembreEspace): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        s.retirer(espace.id, membre.userId)
        lire(s)
        _ecran.update { it.copy(message = translate("membres.retire", membre.displayName)) }
    }

    /** Nouveau nom de l'espace ouvert (responsable) : 1 à 200 caractères. */
    fun renommer(nom: String): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        val saisi = nom.trim()
        if (saisi.isEmpty() || saisi.length > 200) {
            _ecran.update { it.copy(erreur = translate("membres.renommer.saisie")) }
            return@action
        }
        if (saisi == espace.name) return@action
        val renomme = espace.copy(name = s.renommer(espace.id, saisi))
        _ecran.update { e ->
            e.copy(
                    espace = if (e.espace?.id == renomme.id) renomme else e.espace,
                    espaces = e.espaces?.map { if (it.id == renomme.id) renomme else it },
                    message = translate("membres.renomme", renomme.name)
            )
        }
        apresChangement()
    }

    /**
     * Le compte [monId] quitte l'espace ouvert. Refusé sur le poste pour l'espace [espaceUtiliseId]
     * (ouvert dans la page, ou associé à l'appareil) : ses données sont à l'écran ou en cours de
     * synchronisation. Le serveur refuse le départ du dernier responsable.
     */
    fun quitter(monId: String?, espaceUtiliseId: String?): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        if (monId == null) return@action
        if (espace.id == espaceUtiliseId) {
            _ecran.update { it.copy(erreur = translate("membres.quitter.espaceOuvert")) }
            return@action
        }
        s.retirer(espace.id, monId)
        _ecran.update { e ->
            e.sansEspace().copy(espaces = e.espaces?.filterNot { it.id == espace.id })
        }
        apresChangement()
    }

    /**
     * Nouvelle clé : [jours] de validité (1 à 365), [utilisations] possibles (au moins 1). Avec un
     * [courriel], le serveur l'envoie à cette adresse et elle ne sert qu'une fois.
     */
    fun creerCle(role: String, jours: Int, utilisations: Int, courriel: String = "", groupeId: String? = null): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        val adresse = courriel.trim().takeIf { it.isNotEmpty() }
        if (adresse != null && !adresse.contains('@')) {
            _ecran.update { it.copy(erreur = translate("membres.cle.courrielInvalide")) }
            return@action
        }
        if (jours !in 1..365 || utilisations !in 1..10000) {
            _ecran.update { it.copy(erreur = translate("membres.cle.saisie")) }
            return@action
        }
        val cle = s.creerCle(espace.id, role, (maintenant() + jours.days).toString(), if (adresse != null) 1 else utilisations, adresse,
                groupeId.takeIf { role == RoleEspace.ETUDIANT })
        // Montrée avant toute relecture : une clé qui ne s'affiche pas est perdue.
        _ecran.update {
            it.copy(
                    cleCreee = cle,
                    message = if (cle.emailed == true && adresse != null) translate("membres.cle.envoyee", adresse) else null,
                    erreur = if (adresse != null && cle.emailed != true) translate("membres.cle.nonEnvoyee") else null
            )
        }
        lire(s)
    }

    fun oublierCleCreee() {
        _ecran.update { it.copy(cleCreee = null) }
    }

    fun revoquerCle(cle: CleInvitation): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        s.revoquerCle(espace.id, cle.id)
        lire(s)
        _ecran.update { it.copy(message = translate("membres.cle.revoquee")) }
    }

    fun saisirPromotion(texte: String) {
        _ecran.update { it.copy(promotion = EcranPromotion(texte.take(MAX_TEXTE))) }
    }

    /** Ajoute à la liste le contenu d'un fichier choisi ([ouvrir] : null si rien n'est choisi). */
    fun lirePromotion(ouvrir: suspend () -> String?): Job = action {
        val contenu = ouvrir() ?: return@action
        if (ListeCourriels.lire(contenu).valides.isEmpty()) {
            _ecran.update { it.copy(erreur = translate("membres.promotion.fichierVide")) }
        } else {
            saisirPromotion(listOf(_ecran.value.promotion.texte.trim(), contenu.trim()).filter { it.isNotEmpty() }.joinToString("\n"))
        }
    }

    /**
     * Invite la promotion saisie, clés valables [jours] jours, par parties : une panne en cours de
     * route garde le bilan de ce qui est parti et laisse dans la liste ce qui reste à envoyer.
     */
    fun inviterPromotion(jours: Int, groupeId: String? = null): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        val taille = _ecran.value.apercu?.classInviteSize?.takeIf { it > 0 } ?: return@action
        val adresses = _ecran.value.promotion.liste.valides
        val refus = when {
            adresses.isEmpty() -> translate("membres.promotion.vide")
            adresses.size > ListeCourriels.MAX -> translate("membres.promotion.tropLongue", ListeCourriels.MAX.toString())
            jours !in 1..365 -> translate("membres.promotion.jours")
            else -> null
        }
        if (refus != null) {
            _ecran.update { it.copy(erreur = refus) }
            return@action
        }
        fun noter(promotion: (EcranPromotion) -> EcranPromotion) =
                _ecran.update { if (it.espace?.id == espace.id) it.copy(promotion = promotion(it.promotion)) else it }

        val expiration = (maintenant() + jours.days).toString()
        val aCorriger = _ecran.value.promotion.liste.invalides
        val resultats = mutableListOf<ResultatInvitation>()
        var lot: String? = null
        var traitees = 0
        noter { it.copy(avancement = 0 to adresses.size, bilan = emptyMap()) }
        try {
            for (partie in adresses.chunked(taille)) {
                val envoi = s.inviterPromotion(espace.id, partie, expiration, lot, groupeId)
                lot = envoi.batchId ?: lot
                resultats += envoi.results
                traitees += partie.size
                noter { it.copy(avancement = traitees to adresses.size) }
            }
        } finally {
            val aReprendre = resultats.filter { it.status in EtatInvitation.A_REPRENDRE }.map { it.email } + adresses.drop(traitees) + aCorriger
            // Inscriptions et groupes ont pu changer : la liste des étudiants sera relue
            _ecran.update { if (it.espace?.id == espace.id) it.copy(etudiants = null) else it }
            noter { EcranPromotion(aReprendre.joinToString("\n"), null, resultats.groupingBy { r -> r.status }.eachCount()) }
        }
        lire(s)
    }

    private companion object {
        /** Un fichier plus long n'est pas la liste d'une promotion. */
        const val MAX_TEXTE = 200_000

        /** Taille d'une page du journal (serveur : `/workspaces/{id}/log`). */
        const val PAGE_JOURNAL = 50

        /** Comptes par envoi (serveur : `StudentGroups::LOT_MAX`, 2 000). */
        const val LOT_ETUDIANTS = 1000
    }
}
