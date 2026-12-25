package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Data.penetrationEmballage
import fr.vetbrain.vetnutri_mp.Data.compositionThermique
import fr.vetbrain.vetnutri_mp.Data.MilieuEchange
import fr.vetbrain.vetnutri_mp.Data.FormeEmballage
import fr.vetbrain.vetnutri_mp.Data.CompositionProduit
import fr.vetbrain.vetnutri_mp.Data.TraceConstante
import fr.vetbrain.vetnutri_mp.Data.SourcesThermiques
import fr.vetbrain.vetnutri_mp.Data.PublicationThermique
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Enumer.NutrientResolver
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AnalyseBacteries
import fr.vetbrain.vetnutri_mp.Data.AvisFabrication
import fr.vetbrain.vetnutri_mp.Data.Calage
import fr.vetbrain.vetnutri_mp.Data.CinetiqueNutriment
import fr.vetbrain.vetnutri_mp.Data.ConfigurationFabrication
import fr.vetbrain.vetnutri_mp.Data.EtapeFabrication
import fr.vetbrain.vetnutri_mp.Data.ExplorationEnregistree
import fr.vetbrain.vetnutri_mp.Data.FabricantAliment
import fr.vetbrain.vetnutri_mp.Data.FabricationException
import fr.vetbrain.vetnutri_mp.Data.FabricationJson
import fr.vetbrain.vetnutri_mp.Data.FiabiliteCinetique
import fr.vetbrain.vetnutri_mp.Data.MatierePremiere
import fr.vetbrain.vetnutri_mp.Data.MatiereSaisie
import fr.vetbrain.vetnutri_mp.Data.MesureTemperature
import fr.vetbrain.vetnutri_mp.Data.ModeFormule
import fr.vetbrain.vetnutri_mp.Data.ModePerte
import fr.vetbrain.vetnutri_mp.Data.ParametreCinetique
import fr.vetbrain.vetnutri_mp.Data.ParametresExploration
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.Penetration
import fr.vetbrain.vetnutri_mp.Data.ProcedeFabrication
import fr.vetbrain.vetnutri_mp.Data.ProcedeType
import fr.vetbrain.vetnutri_mp.Data.ProfilThermique
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.calerSurMesures
import fr.vetbrain.vetnutri_mp.Data.erreursEtape
import fr.vetbrain.vetnutri_mp.Data.etapeProposee
import fr.vetbrain.vetnutri_mp.Data.grilleExploration
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Data.procedeType
import fr.vetbrain.vetnutri_mp.Data.rangEtape
import fr.vetbrain.vetnutri_mp.Data.simulerProcede
import fr.vetbrain.vetnutri_mp.Data.versJson
import fr.vetbrain.vetnutri_mp.Data.versParametres
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Repository.MultiRationExplorationRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.Csv
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import fr.vetbrain.vetnutri_mp.Utils.instantNow
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.SerializationException
import kotlin.math.round
import kotlin.time.Clock

/** Les quatre temps de l'atelier, dans l'ordre où ils se remplissent. */
enum class EtapeAtelier { ANIMAUX, MATIERES, PROCEDE, RESULTAT }

/** Une fabrication enregistrée, telle que l'accueil la montre sans l'ouvrir. */
data class FabricationResumee(
        val uuid: String,
        val nom: String,
        val espece: Espece?,
        val nombreMatieres: Int,
        /** Vide si le procédé enregistré ne se lit pas. */
        val temperatures: List<Double>,
        val updatedAt: Long
)

/**
 * Fabrication d'un aliment complet : matières premières, procédé, pertes à la chaleur, calcul de la
 * formule et enregistrement du produit fini parmi les aliments. L'écran s'ouvre sur un accueil
 * ([etape] null), puis suit les [EtapeAtelier]. Les calculs sont dans [FabricantAliment] et [simulerProcede].
 */
class FabricationAlimentViewModel(
        private val foodRepository: FoodRepository,
        private val referenceEvRepository: ReferenceEvRepositoryInterface,
        private val equationRepository: EquationRepository,
        private val explorationRepository: MultiRationExplorationRepository,
        private val biblioRefRepository: BiblioRefRepository
) : ViewModel() {

    /** Bibliographie de l'application : une valeur saisie peut en citer une référence. */
    val bibliographie: StateFlow<List<BiblioRef>> =
            biblioRefRepository.getAllBiblioRefs()
                    .catch { e -> AppLog.w("FabricationAliment", "bibliographie illisible : ${e.message}") }
                    .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _references = MutableStateFlow<List<ReferenceEv>>(emptyList())
    /** Référentiels généraux (hors maladies). */
    val references: StateFlow<List<ReferenceEv>> = _references.asStateFlow()

    private val _parametres = MutableStateFlow(ParametresFabrication())
    val parametres: StateFlow<ParametresFabrication> = _parametres.asStateFlow()

    /** Courbes de température du procédé saisi ; null tant qu'une étape est incomplète. */
    val profil: StateFlow<ProfilThermique?> =
            _parametres.map { it.procede }.distinctUntilChanged().map(::simuler)
                    .stateIn(viewModelScope, SharingStarted.Eagerly, simuler(_parametres.value.procede))

    private val _resultat = MutableStateFlow<ResultatFabrication?>(null)
    val resultat: StateFlow<ResultatFabrication?> = _resultat.asStateFlow()

    private val _parametresDuResultat = MutableStateFlow<ParametresFabrication?>(null)
    /** Saisie qui a donné le résultat affiché (pour signaler un résultat périmé). */
    val parametresDuResultat: StateFlow<ParametresFabrication?> = _parametresDuResultat.asStateFlow()

    private val _calculEnCours = MutableStateFlow(false)
    val calculEnCours: StateFlow<Boolean> = _calculEnCours.asStateFlow()

    private val _erreur = MutableStateFlow<String?>(null)
    val erreur: StateFlow<String?> = _erreur.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _fabrications = MutableStateFlow<List<FabricationResumee>?>(null)
    /** Fabrications enregistrées, la plus récente d'abord ; null tant qu'elles ne sont pas lues. */
    val fabrications: StateFlow<List<FabricationResumee>?> = _fabrications.asStateFlow()

    private val _etape = MutableStateFlow<EtapeAtelier?>(null)
    /** Étape affichée ; null : l'accueil. Gardée quand on quitte l'écran. */
    val etape: StateFlow<EtapeAtelier?> = _etape.asStateFlow()

    private val _ouverte = MutableStateFlow(false)
    /** Une fabrication est commencée ou ouverte : l'accueil propose de la reprendre. */
    val ouverte: StateFlow<Boolean> = _ouverte.asStateFlow()

    /** Saisie telle qu'elle a été commencée, ouverte ou enregistrée ; null : il n'en reste de copie nulle part. */
    private val reference = MutableStateFlow<FabricationJson?>(null)

    /** Des changements ne sont pas enregistrés. */
    val modifiee: StateFlow<Boolean> =
            combine(_parametres, reference) { p, r -> p.versJson() != r }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _fabricationCourante = MutableStateFlow<ExplorationEnregistree?>(null)
    val fabricationCourante: StateFlow<ExplorationEnregistree?> = _fabricationCourante.asStateFlow()

    private val _alimentEnregistre = MutableStateFlow<AlimentEv?>(null)
    /** Dernier produit fini enregistré parmi les aliments, issu du résultat affiché. */
    val alimentEnregistre: StateFlow<AlimentEv?> = _alimentEnregistre.asStateFlow()

    private val _enregistrementEnCours = MutableStateFlow(false)
    val enregistrementEnCours: StateFlow<Boolean> = _enregistrementEnCours.asStateFlow()

    /** Aliments du catalogue. */
    val aliments: Flow<List<AlimentEv>> = foodRepository.observeAllFoods()

    private val _revision = MutableStateFlow(0)
    /** Change quand des valeurs sont remplacées autrement que par leur champ : les champs les relisent. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private var calcul: Job? = null

    /** Identifiant du produit affiché, par nom, quand il s'exporte sans avoir été enregistré. */
    private val uuidExports = mutableMapOf<String, String>()

    /** Identifiants donnés aux publications absentes de la bibliographie : les mêmes d'un export à l'autre. */
    private val uuidPublications = mutableMapOf<String, String>()

    /** Lit les référentiels et les fabrications enregistrées. */
    fun ouvrir() {
        lire { rechargerListe() }
        // À part : les référentiels complets sont longs à lire, l'accueil n'en a pas besoin
        lire { chargerReferences() }
    }

    private fun lire(lecture: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                lecture()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.lecture", e.messageLisible())
            }
        }
    }

    private suspend fun chargerReferences() {
        _references.value = referenceEvRepository.getAllReferenceEv().filter { !it.maladie }
                .sortedWith(compareBy({ it.espece.name }, { it.nom }))
    }

    private suspend fun rechargerListe() {
        val explorations = explorationRepository.getAllExplorations()
        _fabrications.value = withContext(AppDispatchers.Default) { explorations.filter { FabricationJson.estFabrication(it) }.map(::resumer) }
    }

    private fun resumer(f: ExplorationEnregistree): FabricationResumee {
        val json = try {
            FabricationJson.depuisJson(f.configurationJson)
        } catch (e: SerializationException) {
            AppLog.w("FabricationAliment", "fabrication illisible : ${e.message}")
            null
        }
        val procede = json?.versParametres(emptyMap(), emptySet())?.first?.procede
        return FabricationResumee(f.uuid, f.nom, Espece.entries.firstOrNull { it.name == f.espece }, json?.matieres?.size ?: 0,
                procede?.let(::temperaturesEtapes).orEmpty(), f.updatedAt)
    }

    /** Température la plus haute du produit à chaque étape ; vide si le procédé est incomplet. */
    fun temperaturesEtapes(procede: ProcedeFabrication): List<Double> =
            simuler(procede)?.let { profil -> profil.etapes.indices.map { profil.temperatureMax(it) } }.orEmpty()

    // --- Accueil et étapes de l'atelier --------------------------------------------------------------

    /** Nouvelle fabrication de ce type ; les animaux de la précédente sont gardés. */
    fun commencer(type: ProcedeType) {
        annulerCalcul()
        effacerErreur()
        effacerMessage()
        val p = ParametresFabrication(animaux = _parametres.value.animaux, procede = procedeType(type))
        _parametres.value = p
        reference.value = p.versJson()
        oublierResultat()
        _fabricationCourante.value = null
        _ouverte.value = true
        _etape.value = EtapeAtelier.ANIMAUX
    }

    /** Affiche une étape ; la dernière calcule la formule si elle manque ou si la saisie a changé. */
    fun allerA(etape: EtapeAtelier) {
        _etape.value = etape
        if (etape == EtapeAtelier.RESULTAT && _parametresDuResultat.value != _parametres.value && problemes().isEmpty()) lancerCalcul()
    }

    /** Reprend la fabrication en cours là où il reste quelque chose à compléter, sinon à son résultat. */
    fun reprendre() = allerA(etapeIncomplete() ?: EtapeAtelier.RESULTAT)

    /** Retour à l'accueil : la saisie en cours reste en mémoire. */
    fun retourAccueil() {
        _etape.value = null
    }

    /** Première étape où il manque quelque chose ; null si tout est prêt. */
    fun etapeIncomplete(p: ParametresFabrication = _parametres.value): EtapeAtelier? =
            problemesParEtape(p).entries.firstOrNull { it.value.isNotEmpty() }?.key

    // --- Saisie ------------------------------------------------------------------------------------

    fun modifier(transformation: (ParametresFabrication) -> ParametresFabrication) = _parametres.update(transformation)

    fun modifierAnimaux(transformation: (ParametresExploration) -> ParametresExploration) =
            modifier { it.copy(animaux = transformation(it.animaux)) }

    /** Changer d'espèce retire les référentiels d'une autre espèce de la sélection. */
    fun choisirEspece(espece: Espece) = modifierAnimaux { a ->
        val autorises = _references.value.filter { it.espece == espece }.map { it.uuid }.toSet()
        a.copy(espece = espece, referenceIds = a.referenceIds.intersect(autorises))
    }

    private fun reprendreAnimaux(exploration: ParametresExploration) =
            modifier { it.copy(animaux = exploration.copy(listes = emptyMap(), cibles = emptyMap(), doseMinimale = emptyMap(), pasArrondiManuel = emptyMap())) }

    /** Reprend les animaux de l'exploration et ajoute ses aliments aux matières premières. */
    fun reprendreExploration(exploration: ParametresExploration) {
        reprendreAnimaux(exploration)
        ajouterMatieres(exploration.listes.values.flatten().distinctBy { it.uuid })
    }

    fun ajouterMatiere(aliment: AlimentEv) = ajouterMatieres(listOf(aliment))

    /** Ajoute des matières premières ; l'étape d'entrée proposée dépend de leur teneur en lipides. */
    private fun ajouterMatieres(aliments: List<AlimentEv>) {
        fun ajouter(liste: List<AlimentEv>) = modifier { p ->
            val presentes = p.matieres.map { it.aliment.uuid }.toSet()
            p.copy(matieres = p.matieres + liste.filter { it.uuid !in presentes }
                    .map { MatiereSaisie(it, etapeId = etapeProposee(it, p.procede.etapes)) })
        }
        if (aliments.isEmpty()) return
        ajouter(aliments)
        // La liste d'aliments peut venir sans toutes ses valeurs : relire la fiche complète
        viewModelScope.launch {
            try {
                val complets = foodRepository.getFoodsByUuids(aliments.map { it.uuid })
                modifier { p ->
                    p.copy(matieres = p.matieres.map { m ->
                        val complet = complets[m.aliment.uuid] ?: return@map m
                        val inchangee = m.etapeId == etapeProposee(m.aliment, p.procede.etapes)
                        m.copy(aliment = complet, etapeId = if (inchangee) etapeProposee(complet, p.procede.etapes) else m.etapeId)
                    })
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.lecture", e.messageLisible())
            }
        }
    }

    fun retirerMatiere(alimentId: String) = modifier { p -> p.copy(matieres = p.matieres.filterNot { it.aliment.uuid == alimentId }) }

    fun modifierMatiere(alimentId: String, transformation: (MatiereSaisie) -> MatiereSaisie) = modifier { p ->
        p.copy(matieres = p.matieres.map { if (it.aliment.uuid == alimentId) transformation(it) else it })
    }

    /** Reporte la formule calculée dans les parts souhaitées. */
    fun reprendreFormule() {
        val parts = _resultat.value?.recette?.associate { it.matiere.aliment.uuid to round(it.part * 1000.0) / 1000.0 } ?: return
        modifier { p -> p.copy(matieres = p.matieres.map { it.copy(cible = parts[it.aliment.uuid] ?: it.cible) }) }
        _revision.update { it + 1 }
        _message.value = translate("fabrication.message.formuleReprise")
    }

    // --- Procédé -----------------------------------------------------------------------------------

    /** Remplace les étapes par celles d'un procédé type et réaffecte les matières premières. */
    fun choisirProcede(type: ProcedeType) {
        val procede = procedeType(type)
        // Une perte saisie par étape n'a plus de sens quand les étapes changent toutes
        val perdues = _parametres.value.cinetiques.filter { it.mode == ModePerte.PAR_ETAPE && it.perteSaisie }
        modifier { p ->
            p.copy(
                    procede = procede,
                    matieres = p.matieres.map { it.copy(etapeId = etapeProposee(it.aliment, procede.etapes)) },
                    cinetiques = p.cinetiques.map {
                        if (it.mode == ModePerte.PAR_ETAPE) qualifier(it, it.calculee()) else it.copy(pertesEtapes = emptyMap())
                    }
            )
        }
        _revision.update { it + 1 }
        if (perdues.isNotEmpty()) _message.value = translate("fabrication.message.pertesEtapesRetirees", perdues.joinToString { nomNutrimentDe(it.nutriment) })
    }

    /** Procédé type encore intact, ou null si une étape a été changée. */
    fun procedeIntact(procede: ProcedeFabrication): ProcedeType? {
        fun sansId(p: ProcedeFabrication) = p.copy(etapes = p.etapes.map { it.copy(id = "") })
        return ProcedeType.entries.firstOrNull { sansId(procedeType(it)) == sansId(procede) }
    }

    fun modifierTemperatureInitiale(valeur: Double) = modifier { it.copy(procede = it.procede.copy(temperatureInitiale = valeur)) }

    fun modifierEtape(id: String, transformation: (EtapeFabrication) -> EtapeFabrication) = modifierEtapes { etapes ->
        etapes.map { if (it.id == id) transformation(it) else it }
    }

    fun ajouterEtape(type: TypeEtape) = modifierEtapes { etapes ->
        val modele = ProcedeType.entries.flatMap { procedeType(it).etapes }.firstOrNull { it.type == type }
        etapes + (modele ?: EtapeFabrication(type = type, consigne = if (type == TypeEtape.CONGELATION) -20.0 else 20.0, duree = 60.0, inertie = 20.0))
    }

    fun deplacerEtape(id: String, decalage: Int) = modifierEtapes { etapes ->
        val de = etapes.indexOfFirst { it.id == id }
        val vers = de + decalage
        if (de < 0 || vers !in etapes.indices) etapes
        else etapes.toMutableList().apply { add(vers, removeAt(de)) }
    }

    /** Les matières d'une étape retirée reviennent à la première ; ses pertes saisies partent avec elle. */
    fun retirerEtape(id: String) = modifier { p ->
        val etapes = p.procede.etapes.filterNot { it.id == id }
        p.copy(
                procede = p.procede.copy(etapes = etapes).let { if (it.etapeMesures == id) it.copy(mesures = emptyList(), etapeMesures = null) else it },
                matieres = p.matieres.map { if (it.etapeId == id) it.copy(etapeId = etapes.firstOrNull()?.id) else it },
                cinetiques = p.cinetiques.map { if (id in it.pertesEtapes) qualifier(it, it.copy(pertesEtapes = it.pertesEtapes - id)) else it }
        )
    }

    /** Produit présent à une étape ; [calculee] faux : composition d'un aliment courant, faute de formule. */
    data class ProduitEtape(val composition: CompositionProduit, val calculee: Boolean)

    /** Le produit de la dernière formule calculée, à l'humidité de l'étape [id] ; à défaut, un aliment courant à l'humidité saisie. */
    fun produitAEtape(id: String): ProduitEtape {
        val etapes = _parametres.value.procede.etapes
        val resultat = _resultat.value
        val rangCalcule = resultat?.configuration?.procede?.etapes?.indexOfFirst { it.id == id } ?: -1
        val calculee = if (rangCalcule >= 0) resultat?.produit?.let(::compositionThermique) else null
        val humidite = if (calculee != null) resultat?.bilan?.getOrNull(rangCalcule)?.humidite
        else etapes.take(etapes.indexOfFirst { it.id == id } + 1).lastOrNull { it.humiditeSortie != null }?.humiditeSortie
        val composition = calculee ?: if (humidite != null && humidite < HUMIDITE_SEC) CompositionProduit.CROQUETTE else CompositionProduit.HUMIDE
        return ProduitEtape(humidite?.takeIf { it.isFinite() && it in 0.0..99.0 }?.let(composition::avecHumidite) ?: composition, calculee != null)
    }

    /** Inertie et retard de l'étape [id] d'après l'emballage ; null si une saisie manque. */
    fun penetrationEtape(id: String, forme: FormeEmballage, dimensions: List<Double>, composition: CompositionProduit, milieu: MilieuEchange): Penetration? {
        val etapes = _parametres.value.procede.etapes
        val rang = etapes.indexOfFirst { it.id == id }
        val etape = etapes.getOrNull(rang) ?: return null
        // Le produit arrive à la température où l'étape d'avant tend à l'amener
        val depart = etapes.getOrNull(rang - 1)?.consigne ?: _parametres.value.procede.temperatureInitiale
        return penetrationEmballage(forme, dimensions, composition, depart, etape.consigne, milieu)
    }

    /** Reporte sur des étapes (par identifiant) l'inertie et le retard d'un emballage. */
    fun reglerPenetration(reglages: Map<String, Penetration>) {
        modifierEtapes { etapes ->
            etapes.map { e ->
                reglages[e.id]?.let {
                    e.copy(inertie = round(it.inertie * 10.0) / 10.0, retard = round(it.retard * 100.0) / 100.0,
                            tempsCongelation = it.congelation?.let { t -> round(t * 10.0) / 10.0 } ?: e.tempsCongelation)
                } ?: e
            }
        }
        _revision.update { it + 1 }
    }

    /** Réglage de l'étape d'après des températures relevées au cœur ; rien ne change avant [appliquerCalage]. */
    fun caler(id: String, mesures: List<MesureTemperature>): Calage? = calerSurMesures(_parametres.value.procede, id, mesures)

    fun appliquerCalage(calage: Calage) {
        modifier { it.copy(procede = calage.procede) }
        _revision.update { it + 1 }
        _message.value = translate("fabrication.message.calage")
    }

    /** Retire les relevés ; l'inertie et le retard qu'ils ont donnés restent. */
    fun retirerMesures() = modifier { it.copy(procede = it.procede.copy(mesures = emptyList(), etapeMesures = null)) }

    private fun modifierEtapes(transformation: (List<EtapeFabrication>) -> List<EtapeFabrication>) =
            modifier { it.copy(procede = it.procede.copy(etapes = transformation(it.procede.etapes))) }

    private fun simuler(procede: ProcedeFabrication): ProfilThermique? =
            if (procede.etapes.isEmpty() || !procede.temperatureInitiale.isFinite() || procede.etapes.any { erreursEtape(it).isNotEmpty() }) null
            else simulerProcede(procede)

    /** Avis du procédé seul (stérilisation, pasteurisation), sans attendre la formule. */
    fun avisProcede(p: ParametresFabrication, profil: ProfilThermique): List<AvisFabrication> = FabricantAliment.avisProcede(p.procede, profil)

    /** Bactéries : avec la formule calculée si elle est à jour, sinon d'après le seul procédé saisi. */
    fun bacteries(p: ParametresFabrication, profil: ProfilThermique, resultat: ResultatFabrication?): AnalyseBacteries =
            resultat?.takeIf { it.configuration.procede == p.procede && it.configuration.contaminationDepart == p.contaminationDepart }?.bacteries
                    ?: AnalyseBacteries.analyser(profil, AnalyseBacteries.humidites(p.procede.etapes, null),
                            p.matieres.map { (it.aliment.nom ?: it.aliment.uuid) to p.rangEtape(it) }, p.contaminationDepart.takeIf { it.isFinite() } ?: AnalyseBacteries.CONTAMINATION_PROPOSEE)

    // --- Cinétiques --------------------------------------------------------------------------------

    /**
     * Une valeur modifiée n'est plus celle de la publication : elle passe en « saisie » ; revenue
     * à la valeur proposée, elle retrouve sa source.
     */
    fun modifierCinetique(nutriment: String, transformation: (CinetiqueNutriment) -> CinetiqueNutriment) = modifier { p ->
        p.copy(cinetiques = p.cinetiques.map { c -> if (c.nutriment != nutriment) c else qualifier(c, transformation(c)) })
    }

    private fun qualifier(avant: CinetiqueNutriment, apres: CinetiqueNutriment): CinetiqueNutriment {
        fun valeurs(x: CinetiqueNutriment) = (if (x.perteSaisie) x else x.calculee())
                .copy(active = true, fiabilite = FiabiliteCinetique.SAISIE, biblioRefId = null, note = "")
        val defaut = CinetiqueNutriment.PAR_DEFAUT.firstOrNull { it.nutriment == apres.nutriment }
        return when {
            valeurs(apres) == valeurs(avant) -> apres
            defaut != null && valeurs(apres) == valeurs(defaut) -> apres.copy(fiabilite = defaut.fiabilite)
            else -> apres.copy(fiabilite = FiabiliteCinetique.SAISIE)
        }
    }

    /** Réglage de perte d'un nutriment ; à défaut, celui d'un nutriment que l'application considère comme stable. */
    fun cinetiqueDe(nutriment: String): CinetiqueNutriment =
            _parametres.value.cinetiques.firstOrNull { it.nutriment == nutriment } ?: CinetiqueNutriment(nutriment, dReference = null)

    /** Applique la perte choisie dans les résultats, puis recalcule la formule avec elle. */
    fun appliquerPerte(cinetique: CinetiqueNutriment) {
        if (!cinetique.valable) return
        val active = cinetique.copy(active = true)
        // Aucune perte pour un nutriment déjà considéré comme stable : rien à retenir
        val utile = (active.perteTotale ?: 0.0) > 0.0 || active.pertesEtapes.values.any { it > 0.0 } ||
                (active.mode != ModePerte.TOTALE && (active.dReference != null || active.perteExtrusion > 0.0 || active.pertePressage > 0.0))
        modifier { p ->
            when {
                p.cinetiques.any { it.nutriment == active.nutriment } ->
                    p.copy(cinetiques = p.cinetiques.map { if (it.nutriment == active.nutriment) qualifier(it, active) else it })
                utile -> p.copy(cinetiques = p.cinetiques + active.copy(fiabilite = FiabiliteCinetique.SAISIE))
                else -> p
            }
        }
        _revision.update { it + 1 }
        lancerCalcul()
    }

    /** Publication ou référence citée de chaque constante utilisée. */
    fun traces(p: ParametresFabrication, bibliographie: List<BiblioRef>): List<TraceConstante> =
            SourcesThermiques.traces(p.cinetiques, bibliographie.associateBy { it.uuid })

    /** Référence de la bibliographie qui correspond déjà à cette publication. */
    fun dansLaBibliographie(publication: PublicationThermique, bibliographie: List<BiblioRef>): BiblioRef? =
            bibliographie.firstOrNull { publication.titre.isNotBlank() && it.completeRef.contains(publication.titre, ignoreCase = true) }

    /** Ajoute à la bibliographie de l'application les publications utilisées qui n'y sont pas. */
    fun copierPublications() {
        val p = _parametres.value
        viewModelScope.launch {
            try {
                val (_, ajoutees) = publicationsCitees(p)
                _message.value = translate("fabrication.publications.copiees", ajoutees.toString())
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.enregistrement", e.messageLisible())
            }
        }
    }

    /**
     * Références de la bibliographie sur lesquelles s'appuient les constantes de [p] (celles que
     * l'utilisateur a citées comprises), créées au besoin ; et le nombre de références créées.
     * Sans [enregistrer], celles qui manquent sont rendues sans être écrites dans la base.
     */
    private suspend fun publicationsCitees(p: ParametresFabrication, enregistrer: Boolean = true): Pair<List<BiblioRef>, Int> {
        val bibliographie = biblioRefRepository.getAllBiblioRefs().first()
        val traces = traces(p, bibliographie)
        var ajoutees = 0
        val conservation = if (p.conservation.agit) SourcesThermiques.CONSERVATION else emptyList()
        val parPublication = (SourcesThermiques.parPublication(traces).mapValues { (_, l) -> l.map { it.second } }.toList() + conservation.map { it.publication to listOf(it) })
                .groupBy({ it.first }, { it.second }).mapValues { it.value.flatten() }
        val publiees = parPublication.map { (publication, appuis) ->
            dansLaBibliographie(publication, bibliographie) ?: publication.versBiblioRef(uuidPublications.getOrPut(publication.id) { genUUID() },
                    appuis.distinct().joinToString(" ") { translate("fabrication.source.${it.cle}") }
            ).also {
                if (enregistrer) biblioRefRepository.insertBiblioRef(it)
                ajoutees++
            }
        }
        return (publiees + traces.mapNotNull { it.citation }).distinctBy { it.uuid } to ajoutees
    }

    fun ajouterCinetique(nutriment: Nutrient) = modifier { p ->
        if (p.cinetiques.any { it.nutriment == nutriment.label }) p
        else p.copy(cinetiques = p.cinetiques + CinetiqueNutriment(nutriment.label, dReference = 500.0))
    }

    fun retirerCinetique(nutriment: String) = modifier { p -> p.copy(cinetiques = p.cinetiques.filterNot { it.nutriment == nutriment }) }

    fun retablirCinetiques() {
        modifier { it.copy(cinetiques = CinetiqueNutriment.PAR_DEFAUT) }
        _revision.update { it + 1 }
    }

    // --- Calcul ------------------------------------------------------------------------------------

    /** Ce qui empêche de lancer le calcul (vide = prêt). */
    fun problemes(p: ParametresFabrication = _parametres.value): List<String> = problemesParEtape(p).values.flatten()

    /** Ce qui manque, rangé par étape où le compléter. */
    fun problemesParEtape(p: ParametresFabrication = _parametres.value): Map<EtapeAtelier, List<String>> = linkedMapOf(
            EtapeAtelier.ANIMAUX to problemesAnimaux(p),
            EtapeAtelier.MATIERES to problemesMatieres(p),
            EtapeAtelier.PROCEDE to problemesProcede(p),
            EtapeAtelier.RESULTAT to if (p.contaminationDepart.isFinite()) emptyList() else listOf(translate("fabrication.erreur.contaminationInvalide"))
    )

    private fun problemesAnimaux(p: ParametresFabrication): List<String> = buildList {
        if (p.animaux.referenceIds.isEmpty()) add(translate("multiration.probleme.referentiel", p.animaux.espece.translateEnum().lowercase()))
        val (poids, k) = grilleExploration(p.animaux)
        if (poids == null) add(translate("multiration.probleme.poids"))
        if (k == null) add(translate("multiration.probleme.k"))
    }

    private fun problemesProcede(p: ParametresFabrication): List<String> = buildList {
        if (p.procede.etapes.isEmpty()) add(translate("fabrication.erreur.sansEtape"))
        else if (!p.procede.temperatureInitiale.isFinite() || p.procede.etapes.any { erreursEtape(it).isNotEmpty() }) add(translate("fabrication.erreur.etapeInvalide"))
        val cinetiques = p.cinetiques.filter { it.active && !it.valable }
        if (cinetiques.isNotEmpty()) add(translate("fabrication.erreur.cinetiqueInvalide", cinetiques.joinToString { nomNutrimentDe(it.nutriment) }))
        if (!p.conservation.valable) add(translate("fabrication.erreur.conservationInvalide"))
    }

    private fun problemesMatieres(p: ParametresFabrication): List<String> = buildList {
        if (p.matieres.isEmpty()) add(translate("fabrication.erreur.sansMatiere"))
        val invalides = p.matieres.filter { !it.valable }
        if (invalides.isNotEmpty()) add(translate("fabrication.erreur.bornesInvalides", invalides.joinToString { it.aliment.nom ?: it.aliment.uuid }))
        if (!p.tailleLot.isFinite() || p.tailleLot <= 0.0) add(translate("fabrication.erreur.lotInvalide"))
        if (!p.margeSecurite.isFinite() || p.margeSecurite < 0.0) add(translate("fabrication.erreur.margeInvalide"))
        if (p.matieres.isNotEmpty() && invalides.isEmpty()) when (p.mode) {
            ModeFormule.MOINDRE_COUT -> {
                val sansPrix = p.matieres.filter { it.prix == null }
                if (sansPrix.isNotEmpty()) add(translate("fabrication.erreur.prixManquant", sansPrix.joinToString { it.aliment.nom ?: it.aliment.uuid }))
            }
            ModeFormule.RECETTE_FIXE -> if (p.matieres.sumOf { it.cible ?: 0.0 } <= 0.0) add(translate("fabrication.erreur.recetteVide"))
            ModeFormule.PROCHE_RECETTE -> Unit
        }
    }

    fun lancerCalcul() {
        val p = _parametres.value
        val problemes = problemes(p)
        if (problemes.isNotEmpty()) {
            _erreur.value = problemes.joinToString(" ")
            return
        }
        calcul?.cancel()
        calcul = viewModelScope.launch {
            _erreur.value = null
            _message.value = null
            _calculEnCours.value = true
            try {
                val r = withContext(AppDispatchers.Default) {
                    val complets = foodRepository.getFoodsByUuids(p.matieres.map { it.aliment.uuid })
                    val (poids, k) = grilleExploration(p.animaux)
                    FabricantAliment(equationRepository).fabriquer(
                            ConfigurationFabrication(
                                    references = _references.value.filter { it.espece == p.animaux.espece && it.uuid in p.animaux.referenceIds },
                                    poids = poids.orEmpty(),
                                    coefficientsK = k.orEmpty(),
                                    matieres = p.matieres.map { m ->
                                        MatierePremiere(
                                                aliment = complets[m.aliment.uuid] ?: m.aliment,
                                                minPct = m.min ?: 0.0, maxPct = m.max ?: 100.0, ciblePct = m.cible, prixKg = m.prix,
                                                etape = p.rangEtape(m)
                                        )
                                    },
                                    procede = p.procede,
                                    cinetiques = p.cinetiques,
                                    mode = p.mode,
                                    energie = p.energie,
                                    margeSecurite = p.margeSecurite,
                                    tailleLot = p.tailleLot,
                                    besoinsIgnores = p.animaux.besoinsIgnores,
                                    ignorerOptimax = p.animaux.ignorerOptimax,
                                    conservation = p.conservation,
                                    contaminationDepart = p.contaminationDepart
                            )
                    )
                }
                // Le résultat en dernier : qui le voit peut aussitôt l'enregistrer ou l'exporter
                uuidExports.clear()
                _alimentEnregistre.value = null
                _parametresDuResultat.value = p
                _resultat.value = r
            } catch (e: FabricationException) {
                _erreur.value = translate("fabrication.erreur.${e.cle}", *e.arguments.toTypedArray())
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.calcul", e.messageLisible())
            } finally {
                _calculEnCours.value = false
            }
        }
    }

    // --- Produit fini parmi les aliments -------------------------------------------------------------

    /**
     * Enregistre le produit fini comme aliment complet. Une teneur partielle (matière première non
     * renseignée, comptée pour zéro) n'est gardée que si [avecPartielles] ; elle est alors nommée
     * dans la liste d'ingrédients de la fiche. [citerPublications] rattache à la fiche les
     * publications des pertes à la chaleur.
     */
    fun enregistrerAliment(nom: String, avecPartielles: Boolean, citerPublications: Boolean = false) {
        val r = _resultat.value ?: return
        val p = _parametresDuResultat.value ?: return
        val nomPropre = nom.trim()
        if (nomPropre.isEmpty()) {
            _erreur.value = translate("multiration.erreur.nomManquant")
            return
        }
        if (_enregistrementEnCours.value) return
        _enregistrementEnCours.value = true
        viewModelScope.launch {
            try {
                val aliment = alimentFini(r, genUUID(), nomPropre, avecPartielles, if (citerPublications) publicationsCitees(p).first else emptyList())
                foodRepository.insertFood(aliment)
                _alimentEnregistre.value = aliment
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.enregistrement", e.messageLisible())
            } finally {
                _enregistrementEnCours.value = false
            }
        }
    }

    /** Fiche du produit fini, pertes déduites. */
    private fun alimentFini(r: ResultatFabrication, uuid: String, nom: String, avecPartielles: Boolean, publications: List<BiblioRef>): AlimentEv {
        val partielles = r.teneurs.filter { it.partielle }
        val retirees = if (avecPartielles) emptySet() else partielles.map { it.nutriment }.toSet()
        val note = if (avecPartielles && partielles.isNotEmpty())
            " — " + translate("fabrication.fichePartielles", partielles.joinToString { nomTraduitNutriment(it.nutriment) }) else ""
        return r.produit.copy(
                uuid = uuid,
                nom = nom,
                ingredients = ingredientsFabrication(r) + note,
                especes = r.configuration.references.map { it.espece.id }.distinct().toMutableList(),
                valMap = r.produit.valMap.filterKeys { it !in retirees }.toMutableMap(),
                biblioRefs = publications,
                lastUpdateDate = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()
        )
    }

    /**
     * Prépare l'export du produit fini, sans rien écrire dans la base ; null si c'est impossible
     * ([erreur] dit pourquoi). Exporté deux fois sous le même nom, ou enregistré puis exporté,
     * l'aliment garde le même identifiant : le réimporter met à jour la fiche au lieu d'en ajouter une.
     */
    suspend fun preparerExport(nom: String, format: FormatAlimentFini, avecPartielles: Boolean, citerPublications: Boolean): ExportAlimentFini? {
        val r = _resultat.value ?: return null
        val p = _parametresDuResultat.value ?: return null
        val nomPropre = nom.trim()
        if (nomPropre.isEmpty()) {
            _erreur.value = translate("multiration.erreur.nomManquant")
            return null
        }
        return try {
            withContext(AppDispatchers.Default) {
                val publications = if (citerPublications) publicationsCitees(p, enregistrer = false).first else emptyList()
                exporterAlimentFini(r, alimentFini(r, _alimentEnregistre.value?.takeIf { it.nom == nomPropre }?.uuid ?: uuidExports.getOrPut(nomPropre) { genUUID() }, nomPropre, avecPartielles, publications), format)
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            signalerEchecExport(e)
            null
        }
    }

    fun signalerExport(nom: String) {
        _message.value = translate("fabrication.message.exporte", nom.trim())
    }

    fun signalerEchecExport(e: Exception) {
        AppLog.w("FabricationAliment", "export impossible : ${e.message}")
        _erreur.value = translate("fabrication.erreur.export", e.messageLisible())
    }

    // --- Fabrications enregistrées --------------------------------------------------------------------

    fun enregistrerFabrication(nom: String, commeNouvelle: Boolean = false) {
        val nomPropre = nom.trim()
        if (nomPropre.isEmpty()) {
            _erreur.value = translate("multiration.erreur.nomManquant")
            return
        }
        val p = _parametres.value
        val courante = _fabricationCourante.value
        val fabrication = ExplorationEnregistree(
                uuid = if (courante != null && !commeNouvelle) courante.uuid else genUUID(),
                nom = nomPropre,
                espece = p.animaux.espece.name,
                configurationJson = p.versJson().versJson(),
                updatedAt = instantNow().toEpochMilliseconds()
        )
        viewModelScope.launch {
            try {
                explorationRepository.saveExploration(fabrication)
                reference.value = p.versJson()
                _fabricationCourante.value = fabrication
                _message.value = translate("fabrication.message.enregistree", nomPropre)
                rechargerListe()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.enregistrement", e.messageLisible())
            }
        }
    }

    fun chargerFabrication(uuid: String) {
        viewModelScope.launch {
            try {
                val fabrication = explorationRepository.getExplorationById(uuid) ?: return@launch
                val json = FabricationJson.depuisJson(fabrication.configurationJson)
                if (_references.value.isEmpty()) chargerReferences()
                val aliments = foodRepository.getFoodsByUuids(json.matieres.map { it.alimentId }.distinct())
                val (parametres, referencesPerdues, alimentsPerdus) = json.versParametres(aliments, _references.value.map { it.uuid }.toSet())
                annulerCalcul()
                effacerErreur()
                effacerMessage()
                _parametres.value = parametres
                reference.value = parametres.versJson()
                oublierResultat()
                _fabricationCourante.value = fabrication
                _ouverte.value = true
                reprendre()
                if (referencesPerdues + alimentsPerdus > 0)
                    _erreur.value = translate("fabrication.message.introuvables", referencesPerdues.toString(), alimentsPerdus.toString())
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.chargement", e.messageLisible())
            }
        }
    }

    fun supprimerFabrication(uuid: String) {
        viewModelScope.launch {
            try {
                explorationRepository.deleteExploration(uuid)
                if (_fabricationCourante.value?.uuid == uuid) {
                    // Ouverte avec des changements : ils restent à l'écran, à enregistrer sous un nouveau nom
                    _ouverte.value = modifiee.value
                    reference.value = null
                    _fabricationCourante.value = null
                }
                rechargerListe()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _erreur.value = translate("multiration.erreur.suppression", e.messageLisible())
            }
        }
    }

    private fun oublierResultat() {
        _revision.update { it + 1 }
        _resultat.value = null
        _parametresDuResultat.value = null
        _alimentEnregistre.value = null
    }

    fun annulerCalcul() {
        calcul?.cancel()
        _calculEnCours.value = false
    }

    fun effacerErreur() {
        _erreur.value = null
    }

    fun effacerMessage() {
        _message.value = null
    }

    // --- Export ------------------------------------------------------------------------------------

    /** Fiche de fabrication : formule, étapes puis composition, séparées par une ligne vide. */
    fun csvFabrication(): String {
        val r = _resultat.value ?: return ""
        val etapes = r.configuration.procede.etapes
        val lignes = mutableListOf<List<String>>()
        lignes += listOf("matiere_premiere", "etape", "part_pct", "masse_kg", "cout")
        r.recette.forEach { l ->
            lignes += listOf(l.matiere.nom, nomEtape(etapes[l.matiere.etape]), nombre(l.part, 4), nombre(l.masse, 4), l.cout?.let { nombre(it, 2) } ?: "")
        }
        lignes += emptyList<String>()
        lignes += listOf("etape", "milieu_C", "montee_min", "palier_min", "produit_max_C", "produit_sortie_C", "eau_ajoutee_kg", "eau_evaporee_kg", "masse_sortie_kg", "humidite_pct", "chaleur_utile_kWh")
        r.bilan.forEach { b ->
            val e = etapes[b.etape]
            lignes += listOf(nomEtape(e), nombre(e.consigne, 1), nombre(e.montee, 2), nombre(e.duree, 2), nombre(r.profil.temperatureMax(b.etape), 1),
                    nombre(r.profil.temperatureSortie(b.etape), 1), nombre(b.eauAjoutee, 3), nombre(b.eauRetiree, 3), nombre(b.masse, 3), nombre(b.humidite, 2),
                    r.chaleur.getOrNull(b.etape)?.let { nombre(it.total, 2) } ?: "")
        }
        lignes += emptyList<String>()
        lignes += listOf("bacterie", "reductions_decimales", "objectif", "avertissement")
        r.bacteries.germes.forEach { g ->
            lignes += listOf(translate("fabrication.germe.${g.germe.name}"), nombreReductions(g.total), g.objectif?.let { nombre(it, 1) } ?: "", translate("fabrication.bacteries.pedagogique"))
        }
        lignes += emptyList<String>()
        lignes += listOf("nutriment", "unite", "teneur_100g", "sans_perte_100g", "conserve_pct", "teneur_1000kcal", "part_non_renseignee_pct", "fin_de_conservation_100g")
        r.teneurs.sortedBy { nomTraduitNutriment(it.nutriment) }.forEach { t ->
            lignes += listOf(nomTraduitNutriment(t.nutriment), t.nutriment.ue.displayName, nombre(t.valeur, 5), nombre(t.sansPerte, 5), nombre(t.retention * 100.0, 2),
                    if (r.energie > 0.0) nombre(t.valeur / r.energie * 1000.0, 5) else "", nombre(t.partInconnue, 2), nombre(t.enFinDeConservation, 5))
        }
        lignes += emptyList<String>()
        lignes += listOf("constante", "nutriment", "valeur", "valeur_proposee", "source", "lecture", "adresse", "note")
        val p = _parametresDuResultat.value
        if (p != null) traces(p, bibliographie.value).forEach { t ->
            fun ligne(source: String, lecture: String, adresse: String) = listOf(translate("fabrication.parametre.${t.parametre.name}"), nomNutrimentDe(t.nutriment),
                    t.valeur?.let { nombre(it, 3) } ?: if (t.parametre == ParametreCinetique.PERTE) translate("fabrication.parametre.PERTE.etapes") else "", t.proposee?.let { nombre(it, 3) } ?: "", source, lecture, adresse, t.note)
            t.appuis.forEach { a ->
                lignes += ligne(a.publication.citationCourte + " - " + a.publication.titre, translate("fabrication.lecture.${a.lecture.name}"), a.publication.adresse)
            }
            t.citation?.let { lignes += ligne(it.completeRef.ifBlank { it.toString() }, "", "") }
            if (t.sansSource) lignes += ligne(translate("fabrication.publications.sansSource"), "", "")
        }
        return lignes.joinToString("\n") { ligne -> ligne.joinToString(";") { Csv.champ(it) } }
    }

    companion object {
        /** Le rétinol porte aussi le nom de la vitamine A : il est précisé, les deux sont listés. */
        fun nomNutrimentDe(label: String): String =
                (NutrientResolver.AllNutrientResolver(label)?.let { nomTraduitNutriment(it) } ?: label) +
                        // Le résolveur confond les deux étiquettes
                        if (label == NutrientVitam.RETINOL.label) " (" + translate("fabrication.retinol") + ")" else ""

        /** Nom donné à l'étape, sinon celui de son type. */
        /** Au-dessous de cette humidité (%), l'aliment courant est une croquette. */
        private const val HUMIDITE_SEC = 40.0

        fun nomEtape(e: EtapeFabrication): String = e.nom.trim().ifEmpty { translate("fabrication.etape.${e.type.name}") }

        /** Réductions décimales ; au-delà de douze, un nombre n'a plus de sens mesurable. */
        fun nombreReductions(v: Double): String =
                if (v > AnalyseBacteries.REDUCTIONS_MONTREES) "> " + nombre(AnalyseBacteries.REDUCTIONS_MONTREES, 0) else nombre(v, 1)

        /** Trois chiffres significatifs, sans notation scientifique. */
        fun nombreSignificatif(v: Double): String {
            val a = kotlin.math.abs(v)
            return nombre(v, when {
                a >= 100.0 -> 0
                a >= 10.0 -> 1
                a >= 1.0 -> 2
                a >= 0.1 -> 3
                a >= 0.01 -> 4
                else -> 6
            })
        }

        /** Nombre arrondi, sans zéro inutile ; vide pour NaN. */
        fun nombre(v: Double, decimales: Int = 3): String {
            if (!v.isFinite()) return ""
            var facteur = 1.0
            repeat(decimales) { facteur *= 10.0 }
            val arrondi = round(v * facteur) / facteur
            if (arrondi == round(arrondi) && kotlin.math.abs(arrondi) < 1e15) return arrondi.toLong().toString()
            // Pas de notation scientifique (1.0E-4)
            val negatif = arrondi < 0
            val unites = round(kotlin.math.abs(arrondi) * facteur).toLong()
            val base = facteur.toLong()
            val decimalesTexte = (unites % base).toString().padStart(decimales, '0').trimEnd('0')
            return (if (negatif) "-" else "") + (unites / base) + "." + decimalesTexte
        }
    }
}
