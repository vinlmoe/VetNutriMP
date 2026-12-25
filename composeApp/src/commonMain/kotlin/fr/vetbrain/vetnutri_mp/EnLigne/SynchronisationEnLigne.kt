package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApercuEnvoiInitial
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.CompteSync
import fr.vetbrain.vetnutri_mp.Sync.ConflitAffiche
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.EtatSynchronisation
import fr.vetbrain.vetnutri_mp.Sync.PorteeFiche
import fr.vetbrain.vetnutri_mp.Sync.ProfilApi
import fr.vetbrain.vetnutri_mp.Sync.RefusAffiche
import fr.vetbrain.vetnutri_mp.Sync.ResultatActionSync
import fr.vetbrain.vetnutri_mp.Sync.ResultatConnexion
import fr.vetbrain.vetnutri_mp.Sync.ResultatPropositions
import fr.vetbrain.vetnutri_mp.Sync.StatutFicheSync
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Ce que l'application attend de la synchronisation, pour la version web : il n'y a rien à
 * synchroniser (chaque enregistrement part aussitôt), mais les écrans des fiches du catalogue
 * ont besoin de la portée d'une fiche (bandeau « base partagée » / « groupe », lecture seule),
 * des nouvelles versions, de « Dupliquer dans ma base » et des propositions. La session et
 * l'espace sont ceux de la page (connexion, choix de l'espace : `SessionWebViewModel`) ;
 * « Synchroniser maintenant » relit l'espace (comme « Actualiser »).
 */
class SynchronisationEnLigne(
        private val base: BaseEnLigne,
        private val profil: ProfilApi,
        private val espace: EspaceApi,
        private val scope: CoroutineScope
) : SynchronisationService {

    private val api get() = base.magasin.api

    private val _etat = MutableStateFlow(
            EtatSynchronisation(
                    compte = CompteSync(profil.user.id, profil.user.email, profil.user.displayName),
                    sessionOuverte = true,
                    espace = espace,
                    espacesDisponibles = profil.workspaces,
                    envoiInitialFait = true
            )
    )
    override val etat: StateFlow<EtatSynchronisation> = _etat.asStateFlow()

    override suspend fun demarrer() {}
    override fun arreter() {}

    /** La base partagée vient toujours du serveur : ni import ni effacement du catalogue. */
    override suspend fun catalogueGereParLeServeur(): Boolean = true

    private fun indisponible(): String = translate("enLigne.sessionDansLaPage")

    override suspend fun definirServeur(adresse: String): String? = indisponible()
    override suspend fun connecter(email: String, motDePasse: String, codeTotp: String?): ResultatConnexion =
            ResultatConnexion.Erreur(indisponible())

    override suspend fun rechargerEspaces(): List<EspaceApi> = try {
        api.espaces().also { liste -> _etat.update { it.copy(espacesDisponibles = liste) } }
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        AppLog.w("SynchronisationEnLigne", "Espaces non relus : ${e.message}")
        _etat.value.espacesDisponibles
    }

    override suspend fun apercuEnvoiInitial(): ApercuEnvoiInitial = ApercuEnvoiInitial(emptyMap())
    override suspend fun choisirEspace(espaceId: String): String? = indisponible()
    override suspend fun changerEspace(espaceId: String): String? = indisponible()

    private fun termine(): Job = CompletableDeferred(Unit)

    override fun envoyerDonneesLocales(): Job = termine()

    override fun synchroniserMaintenant(): Job = scope.launch {
        _etat.update { it.copy(enCours = true, derniereErreur = null) }
        try {
            base.magasin.rafraichir()
            _etat.update { it.copy(enCours = false) }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            _etat.update { it.copy(enCours = false, derniereErreur = e.message) }
        }
    }

    override fun annuler() {}
    override suspend fun deconnecter() {}
    override suspend fun dissocier() {}
    override suspend fun supprimerDonneesAnciensEspaces(): Int = 0
    override suspend fun conflitsAffiches(): List<ConflitAffiche> = emptyList()
    override suspend fun marquerConflitsVus() {}
    override suspend fun refusAffiches(): List<RefusAffiche> = emptyList()
    override suspend fun reessayerRefus(): Job = termine()

    override suspend fun statutFiche(table: String, id: String): StatutFicheSync? {
        if (id.isBlank()) return null
        val (portee, infos) = base.infosServeur(table, id) ?: return StatutFicheSync(PorteeFiche.LOCALE)
        val p = when (portee) {
            BaseEnLigne.PORTEE_PARTAGEE -> PorteeFiche.PARTAGEE
            BaseEnLigne.PORTEE_GROUPE -> PorteeFiche.GROUPE
            else -> PorteeFiche.PERSONNELLE
        }
        return StatutFicheSync(p, infos?.version, infos?.deprecated == true, infos?.remplacePar?.takeIf { it.isNotBlank() })
    }

    override suspend fun remplacements(table: String, ids: Collection<String>): Map<String, String> {
        val resultat = LinkedHashMap<String, String>()
        for (id in ids.toSet()) {
            var courant = id
            var vivant: String? = null
            val vus = mutableSetOf(id)
            while (true) {
                val (_, infos) = base.infosServeur(table, courant) ?: break
                val suivant = infos?.takeIf { it.deprecated == true }?.remplacePar?.takeIf { it.isNotBlank() } ?: break
                if (!vus.add(suivant)) break
                courant = suivant
                if (base.infosServeur(table, suivant) != null) vivant = suivant
            }
            vivant?.let { resultat[id] = it }
        }
        return resultat
    }

    override suspend fun dupliquer(table: String, id: String): ResultatActionSync = action {
        val copie = api.dupliquer(espace.id, table, id)
        base.magasin.rafraichir()
        ResultatActionSync(true, translate("sync.copieCreee"), copie.id)
    }

    override suspend fun lireFiche(table: String, id: String): Map<String, List<JsonObject>>? {
        if (TablesSynchronisees.table(table)?.versionnee != true) return null
        val famille = famille(table, id).mapValues { (_, lignes) -> (lignes as JsonArray).map { it as JsonObject } }
        return famille.takeIf { it[table]?.size == 1 }
    }

    override suspend fun proposer(
            table: String,
            id: String,
            revision: Boolean,
            justification: String,
            source: String?,
            lignes: Map<String, List<JsonObject>>?
    ): ResultatActionSync {
        if (justification.isBlank()) return ResultatActionSync(false, translate("sync.justificationObligatoire"))
        return action {
            val corps = if (revision) {
                buildJsonObject {
                    put("kind", "revision"); put("targetTable", table); put("targetId", id)
                    put("content", buildJsonObject {
                        put("table", table); put("rowId", id)
                        put("rows", lignes?.let { l -> JsonObject(l.mapValues { (_, v) -> JsonArray(v) }) } ?: famille(table, id))
                    })
                    put("justification", justification.trim())
                    source?.trim()?.takeIf { it.isNotEmpty() }?.let { put("source", it) }
                }
            } else {
                buildJsonObject {
                    put("kind", "creation"); put("workspaceId", espace.id); put("targetTable", table); put("targetId", id)
                    put("justification", justification.trim())
                    source?.trim()?.takeIf { it.isNotEmpty() }?.let { put("source", it) }
                }
            }
            val proposition = api.proposer(corps)
            ResultatActionSync(true, translate("sync.propositionEnvoyee"), proposition.id)
        }
    }

    /** Fiche [table]/[id] et ses lignes enfants, au format des lignes Room (proposition de révision). */
    private suspend fun famille(table: String, id: String): JsonObject = buildJsonObject {
        @Suppress("UNCHECKED_CAST")
        val codec = CodecsEnLigne.de(table) as CodecLigne<Any>
        put(table, JsonArray(listOfNotNull(base.parId(codec, id)?.let { codec.ligne(it) })))
        for (enfant in TablesSynchronisees.enfants(table)) {
            @Suppress("UNCHECKED_CAST")
            val c = CodecsEnLigne.de(enfant.nom) as CodecLigne<Any>
            put(enfant.nom, JsonArray(base.enfants(c, id).map { c.ligne(it) }))
        }
    }

    override suspend fun mesPropositions(): ResultatPropositions = try {
        ResultatPropositions(api.mesPropositions())
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        ResultatPropositions(erreur = e.message ?: translate("sync.erreur.injoignable"))
    }

    private suspend fun action(bloc: suspend () -> ResultatActionSync): ResultatActionSync = try {
        bloc()
    } catch (e: SyncException) {
        AppLog.w("SynchronisationEnLigne", "Action refusée : ${e.message}")
        ResultatActionSync(false, if (e is ApiException && e.authentificationRequise) translate("sync.erreur.sessionExpiree") else e.message
                ?: translate("sync.erreur.actionRefusee"))
    }

    /** Examens en ligne : la session de la page. */
    override suspend fun examens(): fr.vetbrain.vetnutri_mp.Examens.ServiceExamens =
            fr.vetbrain.vetnutri_mp.Examens.ClientExamens(api)

    /** Recherche : l'espace ouvert dans la page. */
    override suspend fun recherche(): fr.vetbrain.vetnutri_mp.Recherche.ServiceRecherche =
            fr.vetbrain.vetnutri_mp.Recherche.ClientRecherche(api, espace.id)

    override suspend fun auteurs(): fr.vetbrain.vetnutri_mp.Compte.ServiceAuteurs =
            fr.vetbrain.vetnutri_mp.Compte.ClientAuteurs(api, espace.id)

    override suspend fun cas(): fr.vetbrain.vetnutri_mp.Cas.ServiceCas = fr.vetbrain.vetnutri_mp.Cas.ClientCas(api)

    override suspend fun membres(): fr.vetbrain.vetnutri_mp.Compte.ServiceMembres =
            fr.vetbrain.vetnutri_mp.Compte.ClientMembres(api)

    override suspend fun identiteEspaces(): fr.vetbrain.vetnutri_mp.Compte.ServiceIdentiteEspace =
            fr.vetbrain.vetnutri_mp.Compte.ClientIdentiteEspace(api)

    override suspend fun annonces(): fr.vetbrain.vetnutri_mp.Compte.ServiceAnnonces =
            fr.vetbrain.vetnutri_mp.Compte.ClientAnnonces(api)

    /** « Mon compte » : la session de la page. */
    override suspend fun compte(): fr.vetbrain.vetnutri_mp.Compte.ServiceCompte =
            fr.vetbrain.vetnutri_mp.Compte.ClientCompte(api)

    /** Administration du site : la session de la page. */
    override suspend fun administration(): fr.vetbrain.vetnutri_mp.Administration.ServiceAdministration =
            fr.vetbrain.vetnutri_mp.Administration.ClientAdministration(api)
}
