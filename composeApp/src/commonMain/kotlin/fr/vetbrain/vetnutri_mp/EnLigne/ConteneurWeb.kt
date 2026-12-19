package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.AppContainer
import fr.vetbrain.vetnutri_mp.DepotsDonnees
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.ConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.ExamGradingRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Repository.MultiRationExplorationRepository
import fr.vetbrain.vetnutri_mp.Repository.PrevisionPoidsRepository
import fr.vetbrain.vetnutri_mp.Repository.RecipeRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Repository.DatabasePrevisionPoidsRepository
import fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
import fr.vetbrain.vetnutri_mp.Repository.PreferencesRepository
import fr.vetbrain.vetnutri_mp.Service.StartupService
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.ProfilApi
import fr.vetbrain.vetnutri_mp.Utils.createPreferencesStorage
import fr.vetbrain.vetnutri_mp.createFileService
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope

/**
 * Dépendances de la version web (pendant d'`AppContainer`, sans Room ni fichier) : client de
 * l'API, données de l'espace en mémoire ([MagasinEnLigne]), base partagée ([CatalogueEnLigne]),
 * tables vues comme celles de Room ([BaseEnLigne], [DaosEnLigne]) et dépôts communs de
 * l'application ([DepotsDonnees]) enveloppés par les dépôts en ligne.
 *
 * @param adresseServeur origine du site : l'API est sur la même origine (`/api/v1`).
 * @param chargerInstantane lecture de l'instantané de la base partagée ; par défaut téléchargé en
 *   texte par le client (le navigateur fournit sa propre lecture).
 */
class ConteneurWeb(
        http: HttpClient,
        adresseServeur: String,
        chargerInstantane: (suspend (ClientApiEnLigne) -> SourceInstantane)? = null
) {
    val api = ClientApiEnLigne(http, adresseServeur)

    /** Page ouverte par le lien d'un courriel d'invitation (`…/#inscription`) : formulaire d'inscription d'abord. */
    var inscriptionDemandee: Boolean = false

    /** Retour d'une connexion par Google ou Apple (`…/#externe=<ticket>`), lu au démarrage de la session. */
    var ticketConnexionExterne: String? = null

    /** Connexion par Google ou Apple interrompue (`…/#externe-erreur=<code>`). */
    var erreurConnexionExterne: String? = null
    val magasin = MagasinEnLigne(api)

    private val lecture = chargerInstantane ?: { client -> InstantaneTexte(client.instantaneTexte(allege = true)) }

    /** Base partagée, lue une fois par page (le navigateur revalide l'instantané par son ETag). */
    val catalogue = CatalogueEnLigne(valeursDistantes = api, versionPubliee = { api.versionCatalogue()?.version }) { lecture(api) }
    val base = BaseEnLigne(magasin, catalogue)
    val daos = DaosEnLigne(base)

    /**
     * Dépôts de l'espace ouvert, créés à la première demande après l'ouverture de l'espace (les
     * dépôts communs lisent leurs tables dès leur création) et recréés à chaque changement d'espace.
     */
    private var depots: DepotsWeb? = null
    private var depotsEspace: String? = null

    private fun depots(): DepotsWeb {
        val espace = magasin.espace
        depots?.takeIf { depotsEspace == espace }?.let { return it }
        return DepotsWeb(base, daos).also {
            depots = it
            depotsEspace = espace
        }
    }

    val animaux: AnimalRepository get() = depots().animaux
    val consultations: ConsultationRepository get() = depots().consultations
    val aliments: FoodRepository get() = depots().aliments
    val recettes: RecipeRepository get() = depots().recettes
    val bibliographie: BiblioRefRepository get() = depots().bibliographie
    val equations: EquationRepository get() = depots().equations
    val conseils: ConseilRepository get() = depots().conseils
    val referentiels: ReferenceEvRepositoryInterface get() = depots().referentiels
    val notation: ExamGradingRepository get() = depots().notation
    val explorations: MultiRationExplorationRepository get() = depots().explorations
    val previsionPoids: PrevisionPoidsRepository get() = depots().previsionPoids
    val exportImport: ExportImportRepository get() = depots().exportImport

    private val preferences = PreferencesRepository(createPreferencesStorage())

    /**
     * Fin de session (déconnexion, session perdue, autre compte) : les préférences de la page
     * (praticien, numéro d'ordre, coordonnées, préférences par espèce) sont oubliées, ainsi que
     * les dépôts de l'espace, le suivi des versions lues et ce que la page garde hors de
     * l'application ([nettoyagePage] : cadre d'impression du navigateur).
     */
    suspend fun oublierPreferences() {
        preferences.effacer()
        depots = null
        depotsEspace = null
        base.oublier()
        nettoyagePage()
    }

    /** Nettoyage propre à la page (posé par `main` en wasm), appelé en fin de session. */
    var nettoyagePage: () -> Unit = {}

    /** Conteneur de l'application pour l'espace ouvert ([scope] : celui de la page de l'espace). */
    fun application(profil: ProfilApi, espace: EspaceApi, scope: CoroutineScope): AppContainer {
        val fichiers = createFileService()
        val d = depots()
        return AppContainer(
                animalRepository = d.animaux,
                foodRepository = d.aliments,
                consultationRepository = d.consultations,
                examGradingRepository = d.notation,
                recipeRepository = d.recettes,
                biblioRefRepository = d.bibliographie,
                equationRepository = d.equations,
                conseilRepository = d.conseils,
                referenceRepository = d.referentiels,
                exportImportRepository = d.exportImport,
                fileService = fichiers,
                startupService = StartupService(d.exportImport, fichiers),
                preferencesRepository = preferences,
                multiRationExplorationRepository = d.explorations,
                previsionPoidsRepository = d.previsionPoids,
                synchronisation = SynchronisationEnLigne(base, profil, espace, scope)
        )
    }
}

/** Dépôts communs de l'application sur les tables en ligne, enveloppés par les dépôts en ligne. */
private class DepotsWeb(base: BaseEnLigne, daos: DaosEnLigne) {
    private val communs = DepotsDonnees(daos)

    val animaux = AnimalRepositoryEnLigne(communs.animalRepository, base, daos)
    val consultations = ConsultationRepositoryEnLigne(communs.consultationRepository, base)
    val aliments = FoodRepositoryEnLigne(communs.foodRepository, base)
    val recettes = RecipeRepositoryEnLigne(communs.recipeRepository, base)
    val bibliographie = BiblioRefRepositoryEnLigne(communs.biblioRefRepository, base)
    val equations = EquationRepositoryEnLigne(communs.equationRepository, base)
    val conseils = ConseilRepositoryEnLigne(communs.conseilRepository, base)
    val referentiels = ReferenceRepositoryEnLigne(communs.referenceRepository, base)
    val notation = ExamGradingRepositoryEnLigne(communs.examGradingRepository, base)
    val explorations = ExplorationRepositoryEnLigne(communs.multiRationExplorationRepository, base)
    val previsionPoids = PrevisionPoidsRepositoryEnLigne(
            DatabasePrevisionPoidsRepository(daos.weightForecastLogDao(), createPreferencesStorage()), base
    )

    /** Import / export (JSON) sur les dépôts en ligne : un import part en un seul envoi par opération. */
    val exportImport = ExportImportRepository(
            animalRepository = animaux,
            foodRepository = aliments,
            equationRepository = equations,
            referenceRepository = referentiels,
            biblioRepository = bibliographie,
            consultationRepository = consultations,
            recipeRepository = recettes,
            conseilRepository = conseils,
            groupe = object : fr.vetbrain.vetnutri_mp.Repository.GroupeEcritures {
                override suspend fun <T> grouper(bloc: suspend () -> T): T = base.ecrire { bloc() }
            }
    )
}
