package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.EnLigne.ConflitEnLigneException
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.enTexte
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import fr.vetbrain.vetnutri_mp.Utils.lireDate
import fr.vetbrain.vetnutri_mp.Utils.parsePositiveDecimal
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.today
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Saisie d'une consultation simple (version web), en texte tel que tapé.
 *
 * [uuid] est donné à l'ouverture et gardé à chaque essai : renvoyée après une réponse perdue, la
 * même consultation n'est pas créée deux fois. [existante] : modification d'une consultation lue,
 * sur sa version [versionEnLigne] (le serveur refuse par un conflit si elle a changé depuis).
 */
data class BrouillonConsultation(
        val uuid: String = genUUID(),
        val existante: Boolean = false,
        val versionEnLigne: Long? = null,
        val date: String = "",
        val motif: String = "",
        val observation: String = "",
        val poids: String = "",
        val poidsIdeal: String = "",
        val nec: String = ""
)

/** Saisie d'une pesée ; [uuid] gardé à chaque essai (pas de doublon après une réponse perdue). */
data class BrouillonPesee(val uuid: String = genUUID(), val date: String = "", val poids: String = "")

/**
 * Fiche d'un animal dans la version web : identité, consultations (simples) et pesées, lues dans
 * l'espace ouvert et enregistrées aussitôt sur le serveur. La validation des saisies est ici ; la
 * vue n'affiche que l'état. [changements] (version des données en mémoire) fait relire la fiche
 * quand l'espace est relu (« Actualiser », autre enregistrement).
 */
class FicheAnimalWebViewModel(
        private val animalRepository: AnimalRepository,
        private val consultationRepository: ConsultationRepository,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        changements: Flow<Any?>? = null
) : ViewModel() {

    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _animal = MutableStateFlow<AnimalEv?>(null)
    val animal: StateFlow<AnimalEv?> = _animal.asStateFlow()

    /** Consultations, de la plus récente à la plus ancienne. */
    private val _consultations = MutableStateFlow<List<ConsultationEv>>(emptyList())
    val consultations: StateFlow<List<ConsultationEv>> = _consultations.asStateFlow()

    private val _enregistrement = MutableStateFlow(false)
    val enregistrement: StateFlow<Boolean> = _enregistrement.asStateFlow()

    /** Erreur de saisie du formulaire ouvert (null : aucune). */
    private val _erreurSaisie = MutableStateFlow<String?>(null)
    val erreurSaisie: StateFlow<String?> = _erreurSaisie.asStateFlow()

    private var animalId: String? = null

    init {
        changements?.let { flux -> scope.launch { flux.collect { relire() } } }
    }

    fun charger(id: String) {
        animalId = id
        scope.launch { relire() }
    }

    private suspend fun relire() {
        val id = animalId ?: return
        val a = animalRepository.getAnimalById(id)
        _animal.value = a
        _consultations.value = a?.consultations.orEmpty()
                .sortedWith(compareByDescending<ConsultationEv> { it.date }.thenBy { it.objectConsult })
    }

    fun effacerErreurSaisie() {
        _erreurSaisie.value = null
    }

    fun nouveauBrouillon(): BrouillonConsultation {
        val dernierPoids = _animal.value?.weightHistory?.maxByOrNull { it.date }?.value
        return BrouillonConsultation(
                date = today().date.enTexte(),
                poids = dernierPoids?.let { formaterNombre(it) } ?: ""
        )
    }

    fun brouillon(c: ConsultationEv) = BrouillonConsultation(
            uuid = c.uuid,
            existante = true,
            versionEnLigne = c.versionEnLigne,
            date = c.date?.enTexte() ?: "",
            motif = c.objectConsult,
            observation = c.observation,
            poids = c.weight?.let { formaterNombre(it) } ?: "",
            poidsIdeal = c.idealWeight?.let { formaterNombre(it) } ?: "",
            nec = c.BCS?.toString() ?: ""
    )

    /**
     * Enregistre la consultation : seuls date, motif, observation, poids, poids idéal et NEC
     * changent ; les autres colonnes (rations, prescription, référentiels…) restent celles du
     * serveur. [apres] est appelé quand l'enregistrement a réussi. Si la consultation a été modifiée
     * ailleurs (conflit), [surConflit] reçoit le formulaire relu sur la version du serveur (null si
     * elle a été supprimée).
     */
    fun enregistrerConsultation(
            b: BrouillonConsultation,
            surConflit: (BrouillonConsultation?) -> Unit = {},
            apres: () -> Unit
    ) {
        val a = _animal.value ?: return
        val date = lireDate(b.date) ?: return erreur(translate("web.saisie.dateInvalide"))
        val poids = nombreFacultatif(b.poids) ?: return erreur(translate("web.saisie.poidsInvalide"))
        val poidsIdeal = nombreFacultatif(b.poidsIdeal) ?: return erreur(translate("web.saisie.poidsInvalide"))
        val nec = b.nec.trim().takeIf { it.isNotEmpty() }?.let { texte ->
            texte.toIntOrNull()?.takeIf { it in 1..9 } ?: return erreur(translate("web.saisie.necInvalide"))
        }
        val base = _consultations.value.firstOrNull { it.uuid == b.uuid }
        val c = (base?.copy() ?: ConsultationEv(uuid = b.uuid, idAnim = a.uuid)).apply {
            this.date = date
            objectConsult = b.motif.trim()
            observation = b.observation.trim()
            weight = poids.valeur
            idealWeight = poidsIdeal.valeur
            BCS = nec
            // Modification : la version où le formulaire a été ouvert, jamais celle relue depuis.
            // Création renvoyée après une réponse perdue : la ligne connue est la sienne.
            versionEnLigne = if (b.existante) b.versionEnLigne else base?.versionEnLigne
        }
        executer(apres, surConflit = {
            surConflit(_consultations.value.firstOrNull { it.uuid == b.uuid }?.let { brouillon(it) })
        }) { consultationRepository.saveConsultation(c) }
    }

    fun supprimerConsultation(c: ConsultationEv) {
        executer({}) { consultationRepository.deleteConsultation(c) }
    }

    /** Supprime l'animal (le serveur supprime aussi ses consultations, pesées et rations). */
    fun supprimerAnimal(apres: () -> Unit) {
        val a = _animal.value ?: return
        executer(apres) { animalRepository.deleteAnimal(a) }
    }

    fun ajouterPesee(b: BrouillonPesee, apres: () -> Unit) {
        val a = _animal.value ?: return
        val date = lireDate(b.date) ?: return erreur(translate("web.saisie.dateInvalide"))
        val valeur = parsePositiveDecimal(b.poids)?.takeIf { it > 0.0 } ?: return erreur(translate("web.saisie.poidsInvalide"))
        val pesee = WeightDate(uuid = b.uuid, refAnimal = a.uuid, date = date, value = valeur)
        executer(apres) {
            // Animal tel que l'espace le connaît maintenant : seule la pesée nouvelle part au
            // serveur, la ligne de l'animal (relue) est inchangée.
            val actuel = animalRepository.getAnimalById(a.uuid) ?: a
            animalRepository.saveAnimal(actuel.copy(consultations = mutableListOf(), weightHistory = mutableListOf(pesee)))
        }
    }

    private class Nombre(val valeur: Double?)

    /** Nombre positif facultatif : vide → [Nombre] sans valeur ; illisible → null. */
    private fun nombreFacultatif(texte: String): Nombre? {
        if (texte.isBlank()) return Nombre(null)
        return parsePositiveDecimal(texte)?.let { Nombre(it.takeIf { v -> v > 0.0 }) }
    }

    private fun erreur(message: String) {
        _erreurSaisie.value = message
    }

    private fun executer(apres: () -> Unit, surConflit: () -> Unit = {}, action: suspend () -> Unit) {
        if (_enregistrement.value) return
        _enregistrement.value = true
        _erreurSaisie.value = null
        scope.launch {
            var conflit = false
            try {
                action()
                apres()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                conflit = e is ConflitEnLigneException
                // Session expirée : la session revient d'elle-même à la connexion.
                if ((e as? ApiException)?.authentificationRequise != true) {
                    UserErrors.report(e.message ?: translate("web.erreur.enregistrement"), e)
                }
            } finally {
                relire()
                _enregistrement.value = false
            }
            if (conflit) surConflit()
        }
    }

    override fun onCleared() {
        scope.cancel()
    }

    companion object {
        fun formaterNombre(v: Double): String =
                if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
    }
}
