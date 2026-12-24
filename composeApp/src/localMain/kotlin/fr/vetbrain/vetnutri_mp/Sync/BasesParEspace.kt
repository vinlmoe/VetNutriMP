package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Une base locale par espace (applications installées) : la base de l'appareil (`vetnutri.db`)
 * garde l'espace auquel elle est associée, chaque autre espace ouvert sur l'appareil a la sienne
 * (`vetnutri-<espace>.db`, à côté). Changer d'espace ouvre la base de l'autre espace au lieu de
 * mettre l'ancien de côté : ses modifications restent suivies dans son fichier et partent à sa
 * prochaine ouverture. Seule la base ouverte ([courante]) se synchronise.
 *
 * L'espace de chaque base est celui de sa table `SYNC_STATE` ; le registre (`bases_espaces.json`)
 * retient seulement le fichier de chaque espace et la base ouverte au dernier lancement.
 */
class BasesParEspace<B : Any>(
        private val principale: B,
        cheminPrincipal: String,
        /** Ouvre (ou crée) la base d'un chemin : sauvegarde, migrations et suivi comme la principale. */
        private val ouvrir: suspend (chemin: String) -> B,
        private val magasin: (B) -> SyncLocalStore,
        private val fs: FileSystem = FileSystem.SYSTEM
) {
    private val principal: Path = cheminPrincipal.toPath()
    private val dossier: Path = principal.parent ?: ".".toPath()
    private val fichierRegistre: Path = dossier / FICHIER_REGISTRE
    private val verrou = Mutex()
    private val ouvertes = mutableMapOf<String, B>(principal.name to principale)

    private val _courante = MutableStateFlow(principale)
    /** Base ouverte : l'application est reconstruite sur elle à chaque changement. */
    val courante: StateFlow<B> = _courante.asStateFlow()

    @Serializable
    private data class Entree(val espaceId: String, val fichier: String, val nom: String? = null)

    @Serializable
    private data class Registre(val courante: String? = null, val bases: List<Entree> = emptyList())

    private fun lireRegistre(): Registre = try {
        if (!fs.exists(fichierRegistre)) Registre()
        else json.decodeFromString(Registre.serializer(), fs.read(fichierRegistre) { readUtf8() })
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        AppLog.w("BasesParEspace", "Registre illisible, ignoré : ${e.message}")
        Registre()
    }

    private fun ecrireRegistre(r: Registre) {
        val temporaire = dossier / "$FICHIER_REGISTRE.tmp"
        fs.write(temporaire) { writeUtf8(json.encodeToString(Registre.serializer(), r)) }
        fs.atomicMove(temporaire, fichierRegistre)
    }

    /** Fichier de la base d'un espace (identifiant réduit aux caractères sûrs). */
    internal fun fichierPour(espaceId: String): String =
            "vetnutri-" + espaceId.filter { it.isLetterOrDigit() || it == '-' }.take(64) + ".db"

    private suspend fun base(fichier: String): B =
            ouvertes[fichier] ?: ouvrir((dossier / fichier).toString()).also { ouvertes[fichier] = it }

    /** Au lancement : rouvre la base de l'espace ouvert la dernière fois (sinon la principale). */
    suspend fun demarrer(): B = verrou.withLock {
        withContext(AppDispatchers.IO) {
            val r = lireRegistre()
            val entree = r.bases.firstOrNull { it.espaceId == r.courante }
            val choisie = if (entree == null || entree.fichier == principal.name || !fs.exists(dossier / entree.fichier)) principale
            else try {
                base(entree.fichier)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("BasesParEspace", "Base de l'espace non ouverte, base de l'appareil à la place : ${e.message}")
                principale
            }
            _courante.value = choisie
            choisie
        }
    }

    /**
     * Ouvre la base de [espace] (créée au premier passage) à la place de la base ouverte. Une base
     * neuve reçoit le serveur et le compte de [source] et l'espace : son premier passage télécharge
     * la base partagée puis les fiches de l'espace. Retourne un message d'erreur, ou null.
     */
    suspend fun basculer(espace: EspaceApi, source: EtatSyncLocal): String? = verrou.withLock {
        withContext(AppDispatchers.IO) {
            val r = lireRegistre()
            val espacePrincipal = magasin(principale).lireEtat().workspaceId
            val fichier = when {
                espacePrincipal == espace.id -> principal.name
                else -> r.bases.firstOrNull { it.espaceId == espace.id }?.fichier ?: fichierPour(espace.id)
            }
            val cible = try {
                base(fichier)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                return@withContext e.message ?: translate("sync.erreur.baseEspace")
            }
            val store = magasin(cible)
            val etat = store.lireEtat()
            when (etat.workspaceId) {
                espace.id -> Unit
                null -> store.modifierEtat {
                    it.copy(serverUrl = source.serverUrl, accountId = source.accountId, accountEmail = source.accountEmail,
                            accountName = source.accountName, workspaceId = espace.id, workspaceName = espace.name,
                            workspaceType = espace.type, workspaceRole = espace.role, trackingEnabled = true,
                            initialUploadDone = false, lastRevision = 0)
                }
                // Base dissociée puis associée ailleurs : ne pas y mêler un autre espace
                else -> return@withContext translate("sync.erreur.baseAutreEspace")
            }
            val bases = r.bases.filterNot { it.espaceId == espace.id } + Entree(espace.id, fichier, espace.name)
            ecrireRegistre(Registre(courante = espace.id, bases = bases))
            _courante.value = cible
            null
        }
    }

    companion object {
        const val FICHIER_REGISTRE = "bases_espaces.json"
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    }
}
