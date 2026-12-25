package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Data.preparerCopieARendre
import fr.vetbrain.vetnutri_mp.Examens.ArchiveCopies
import fr.vetbrain.vetnutri_mp.Examens.CopieRemise
import fr.vetbrain.vetnutri_mp.Export.exporterZip
import fr.vetbrain.vetnutri_mp.Examens.EcoleEtudiant
import fr.vetbrain.vetnutri_mp.Examens.EtatExamen
import fr.vetbrain.vetnutri_mp.Examens.EtudiantInscrit
import fr.vetbrain.vetnutri_mp.Examens.GroupeEtudiants
import fr.vetbrain.vetnutri_mp.Examens.ExamenEnLigne
import fr.vetbrain.vetnutri_mp.Examens.ExamenEtudiant
import fr.vetbrain.vetnutri_mp.Examens.SaisieExamen
import fr.vetbrain.vetnutri_mp.Examens.ServiceExamens
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.orUserError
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

/** État de l'écran « Examens en ligne » (et du dialogue « Rendre ma copie »). */
data class EcranExamens(
        /** null : pas encore vérifié ; faux : aucun compte connecté (fonction indisponible). */
        val disponible: Boolean? = null,
        val chargement: Boolean = false,
        val message: String? = null,
        val erreur: String? = null,
        // Étudiant
        val ecoles: List<EcoleEtudiant> = emptyList(),
        val examensEtudiant: List<ExamenEtudiant> = emptyList(),
        /** Dernière remise faite depuis le dialogue (confirmation). */
        val remiseFaite: ExamenEtudiant? = null,
        // Enseignant
        val ecolesEnseignant: List<EspaceApi> = emptyList(),
        val ecoleId: String? = null,
        val examens: List<ExamenEnLigne> = emptyList(),
        /** Examen dont les copies sont affichées. */
        val examenOuvert: String? = null,
        val copies: List<CopieRemise> = emptyList(),
        val etudiants: List<EtudiantInscrit> = emptyList(),
        /** Groupes à qui un examen peut être réservé ; vide : aucun, ou serveur antérieur. */
        val groupes: List<GroupeEtudiants> = emptyList(),
        /** Clé d'inscription des étudiants, montrée une seule fois. */
        val cleEtudiants: String? = null
) {
    /** Écoles où le compte peut publier des examens (vétérinaire ou responsable). */
    val ecolesEnseignantes: List<EspaceApi>
        get() = ecolesEnseignant.filter { it.role in ExamGradingViewModel.ROLES_ENSEIGNANT }

    /** Examens où l'étudiant peut rendre sa copie maintenant. */
    val examensOuverts: List<ExamenEtudiant> get() = examensEtudiant.filter { it.open }
}

/**
 * Notation d'examen en ligne : écran « Examens en ligne » (étudiant : écoles, examens, remises,
 * notes publiées ; enseignant : examens d'une école, copies remises, publication des notes, clé
 * d'inscription) et dialogue « Rendre ma copie » de la fiche animal. [fournisseur] donne le
 * service du compte connecté (null sans compte : fonction indisponible).
 */
class ExamensEnLigneViewModel(
        private val fournisseur: suspend () -> ServiceExamens?,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        /** Écrit l'archive (boîte « Enregistrer sous » ou téléchargement) ; faux : abandonné. */
        private val enregistrerZip: suspend (contenu: ByteArray, nomFichier: String) -> Boolean = ::exporterZip
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranExamens())
    val ecran: StateFlow<EcranExamens> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    fun effacerMessage() = _ecran.update { it.copy(message = null, erreur = null) }

    /** Lance une action avec le service ; erreurs montrées à l'écran. */
    private fun action(bloc: suspend (ServiceExamens) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("ExamensEnLigne", "Service indisponible : ${e.message}")
            null
        }
        if (service == null) {
            _ecran.update { it.copy(disponible = false, chargement = false) }
            return@launch
        }
        _ecran.update { it.copy(disponible = true, chargement = true, erreur = null) }
        try {
            bloc(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("ExamensEnLigne", "Action refusée : ${e.message}")
            _ecran.update { it.copy(erreur = translate("examens.erreur", e.messageLisible())) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    // --- Étudiant -----------------------------------------------------------------------------

    /** Relit les écoles et examens de l'étudiant, et les écoles où il enseigne. */
    fun charger(): Job = action { s ->
        val ecoles = s.ecolesEtudiant()
        val examens = s.examensEtudiant()
        val enseignant = s.ecolesEnseignant()
        _ecran.update { e ->
            val ecole = e.ecoleId?.takeIf { id -> enseignant.any { it.id == id } }
                    ?: enseignant.firstOrNull { it.role in ExamGradingViewModel.ROLES_ENSEIGNANT }?.id
            e.copy(ecoles = ecoles, examensEtudiant = examens, ecolesEnseignant = enseignant, ecoleId = ecole)
        }
        _ecran.value.ecoleId?.let { chargerEcole(s, it) }
    }

    /** Étudiant : seulement ses écoles et examens (dialogue « Rendre ma copie »). */
    fun chargerEtudiant(): Job = action { s ->
        val ecoles = s.ecolesEtudiant()
        val examens = s.examensEtudiant()
        _ecran.update { it.copy(ecoles = ecoles, examensEtudiant = examens) }
    }

    fun rejoindreEcole(cle: String): Job = action { s ->
        if (cle.isBlank()) return@action
        val nom = s.rejoindreEcole(cle)
        _ecran.update { it.copy(message = translate("examens.ecoleRejointe", nom)) }
        val ecoles = s.ecolesEtudiant()
        val examens = s.examensEtudiant()
        _ecran.update { it.copy(ecoles = ecoles, examensEtudiant = examens) }
    }

    fun definirNumero(ecoleId: String, numero: String): Job = action { s ->
        val ecole = s.definirNumeroEtudiant(ecoleId, numero)
        _ecran.update { e ->
            e.copy(ecoles = e.ecoles.map { if (it.workspaceId == ecoleId) ecole else it }, message = translate("examens.numeroEnregistre"))
        }
    }

    fun quitterEcole(ecoleId: String): Job = action { s ->
        s.quitterEcole(ecoleId)
        val ecoles = s.ecolesEtudiant()
        val examens = s.examensEtudiant()
        _ecran.update { it.copy(ecoles = ecoles, examensEtudiant = examens) }
    }

    /**
     * Rend la copie de l'examen [examenId] : export de l'animal ([exporterAnimal], JSON de l'export
     * d'un animal) réduit à la consultation [consultationId] ([preparerCopieARendre]).
     */
    fun rendreCopie(examenId: String, consultationId: String?, numero: String?, exporterAnimal: suspend () -> String): Job = action { s ->
        val examen = _ecran.value.examensEtudiant.firstOrNull { it.id == examenId }.orUserError(translate("erreur.raison.examenFerme")) ?: return@action
        val consultation = consultationId.orUserError(translate("erreur.raison.consultationAChoisir")) ?: return@action
        val copie = preparerCopieARendre(exporterAnimal(), consultation, examen.examCode, examen.exerciseCode, numero)
        val rendu = s.rendreCopie(examen.id, copie, numero)
        _ecran.update { e ->
            e.copy(
                    examensEtudiant = e.examensEtudiant.map { if (it.id == rendu.id) rendu else it },
                    remiseFaite = rendu,
                    message = translate("examens.copieRendue", rendu.title, (rendu.submission?.attempt ?: 1).toString())
            )
        }
    }

    // --- Enseignant ---------------------------------------------------------------------------

    private suspend fun chargerEcole(s: ServiceExamens, ecoleId: String) {
        val examens = s.examens(ecoleId)
        val etudiants = s.etudiants(ecoleId)
        val groupes = try {
            s.groupes(ecoleId)
        } catch (e: fr.vetbrain.vetnutri_mp.Sync.ApiException) {
            if (e.status != 404) throw e
            emptyList()
        }
        _ecran.update { it.copy(examens = examens, etudiants = etudiants, groupes = groupes) }
        _ecran.value.examenOuvert?.takeIf { id -> examens.any { it.id == id } }?.let { id ->
            val copies = s.copiesRemises(ecoleId, id, avecCopies = false)
            _ecran.update { it.copy(copies = copies) }
        }
    }

    fun choisirEcole(ecoleId: String): Job {
        _ecran.update { it.copy(ecoleId = ecoleId, examens = emptyList(), etudiants = emptyList(), groupes = emptyList(), examenOuvert = null, copies = emptyList(), cleEtudiants = null) }
        return action { s -> chargerEcole(s, ecoleId) }
    }

    fun creerEcole(nom: String): Job = action { s ->
        if (nom.isBlank()) return@action
        val ecole = try {
            s.creerEcole(nom)
        } catch (e: fr.vetbrain.vetnutri_mp.Sync.ApiException) {
            if (e.code != fr.vetbrain.vetnutri_mp.Compte.ERREUR_VALIDATION_ORGANISATION) throw e
            // Création réservée aux administrateurs : la demande part à leur validation.
            s.demanderEcole(nom)
            _ecran.update { it.copy(message = translate("organisation.demandeEnvoyee", nom.trim())) }
            return@action
        }
        val ecoles = s.ecolesEnseignant()
        _ecran.update { it.copy(ecolesEnseignant = ecoles, ecoleId = ecole.id, examens = emptyList(), etudiants = emptyList(), groupes = emptyList(),
                examenOuvert = null, copies = emptyList(), cleEtudiants = null, message = translate("examens.ecoleCreee", ecole.name)) }
    }

    /** Crée ([examenId] null) ou modifie un examen de l'école choisie. */
    fun enregistrerExamen(examenId: String?, saisie: SaisieExamen): Job = action { s ->
        val ecole = _ecran.value.ecoleId.orUserError(translate("erreur.raison.ecoleAChoisir")) ?: return@action
        if (examenId == null) s.creerExamen(ecole, saisie) else s.modifierExamen(ecole, examenId, saisie)
        _ecran.update { it.copy(message = translate("examens.examenEnregistre", saisie.title)) }
        chargerEcole(s, ecole)
    }

    /** Publie, clôt ou rouvre un examen (contrôle de la version lue). */
    fun changerEtat(examen: ExamenEnLigne, etat: String): Job = action { s ->
        val ecole = _ecran.value.ecoleId.orUserError(translate("erreur.raison.ecoleAChoisir")) ?: return@action
        require(etat in EtatExamen.TOUS)
        s.modifierExamen(ecole, examen.id, SaisieExamen(
                examen.examCode, examen.exerciseCode, examen.title, examen.instructions,
                examen.opensAt, examen.closesAt, etat, examen.rowVersion))
        chargerEcole(s, ecole)
    }

    fun supprimerExamen(examen: ExamenEnLigne): Job = action { s ->
        val ecole = _ecran.value.ecoleId.orUserError(translate("erreur.raison.ecoleAChoisir")) ?: return@action
        s.supprimerExamen(ecole, examen.id)
        if (_ecran.value.examenOuvert == examen.id) _ecran.update { it.copy(examenOuvert = null, copies = emptyList()) }
        chargerEcole(s, ecole)
    }

    /** Affiche (ou masque) les copies remises d'un examen. */
    fun basculerCopies(examenId: String): Job {
        if (_ecran.value.examenOuvert == examenId) {
            _ecran.update { it.copy(examenOuvert = null, copies = emptyList()) }
            return Job().also { it.complete() }
        }
        _ecran.update { it.copy(examenOuvert = examenId, copies = emptyList()) }
        return action { s ->
            val ecole = _ecran.value.ecoleId ?: return@action
            val copies = s.copiesRemises(ecole, examenId, avecCopies = false)
            _ecran.update { it.copy(copies = copies) }
        }
    }

    /** Télécharge toutes les copies remises d'un examen, avec leur liste ([ArchiveCopies]). */
    fun telechargerCopies(examen: ExamenEnLigne): Job = action { s ->
        val ecole = _ecran.value.ecoleId.orUserError(translate("erreur.raison.ecoleAChoisir")) ?: return@action
        val copies = s.copiesRemises(ecole, examen.id, avecCopies = true)
        if (copies.isEmpty()) {
            _ecran.update { it.copy(message = translate("examens.aucuneCopie")) }
            return@action
        }
        val entetes = listOf("fichier", "etudiant", "courriel", "numero", "animal", "remise", "date", "note", "bareme").map { translate("examens.archive.$it") }
        val nom = listOf(examen.examCode, examen.exerciseCode).map(ArchiveCopies::nomSur).filter { it.isNotEmpty() }
        val ecrit = enregistrerZip(ArchiveCopies.creer(copies, entetes), (listOf("copies") + nom).joinToString("_") + ".zip")
        _ecran.update { it.copy(message = translate(if (ecrit) "examens.archive.fait" else "examens.archive.abandon", copies.size.toString())) }
    }

    /** Dépublie (ou republie) les notes déjà envoyées depuis la notation. */
    fun publierNotes(examen: ExamenEnLigne, publier: Boolean): Job = action { s ->
        val ecole = _ecran.value.ecoleId.orUserError(translate("erreur.raison.ecoleAChoisir")) ?: return@action
        s.publierNotes(ecole, examen.id, publier)
        _ecran.update { it.copy(message = translate(if (publier) "examens.notesPubliees" else "examens.notesDepubliees")) }
        chargerEcole(s, ecole)
    }

    fun creerCleEtudiants(joursValidite: Int, utilisations: Int): Job = action { s ->
        val ecole = _ecran.value.ecoleId.orUserError(translate("erreur.raison.ecoleAChoisir")) ?: return@action
        val cle = s.creerCleEtudiants(ecole, joursValidite, utilisations)
        _ecran.update { it.copy(cleEtudiants = cle.key) }
    }
}
