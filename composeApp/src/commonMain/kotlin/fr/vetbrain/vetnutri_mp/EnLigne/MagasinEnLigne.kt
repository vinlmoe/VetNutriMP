package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.ChangementEnvoye
import fr.vetbrain.vetnutri_mp.Sync.ChangementRecu
import fr.vetbrain.vetnutri_mp.Sync.CleSync
import fr.vetbrain.vetnutri_mp.Sync.ReseauException
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Ligne d'un espace telle que le serveur l'a renvoyée, et sa version (pour l'envoi suivant). */
data class LigneEnLigne(val row: JsonObject, val rowVersion: Long?)

/**
 * Modification à envoyer : ligne complète (création, mise à jour) ou clé seule ([supprimer]).
 *
 * [versionDeBase] est la version de la ligne sur laquelle la saisie a été faite (lue à l'ouverture
 * de la fiche ou du formulaire), null pour une création : le serveur répond par un conflit si la
 * ligne a changé depuis. Ce n'est jamais la version que le magasin connaît au moment de l'envoi,
 * qui a pu être relue entre-temps (« Actualiser », autre enregistrement) : la saisie faite sur
 * l'ancienne version écraserait alors sans conflit ce qui a été écrit ailleurs.
 */
data class ModificationEnLigne(
        val table: String,
        val row: JsonObject,
        val versionDeBase: Long?,
        val supprimer: Boolean = false
)

/** Modification refusée parce que la ligne a changé sur le serveur ; la version du serveur a été relue. */
class ConflitEnLigneException(message: String) : SyncException(message)

/**
 * Données d'un espace, en mémoire seulement (version web : rien n'est écrit sur le poste).
 *
 * [charger] lit tout l'espace par la réception (`GET …/sync?since=0`, pages successives) ;
 * [enregistrer] envoie aussitôt les modifications (`POST …/sync`), chacune sur la version où la
 * saisie a été faite ([ModificationEnLigne.versionDeBase]), puis relit les révisions nouvelles (la
 * sienne comprise : cascades, versions des lignes). Une modification refusée lève une
 * [SyncException] (en conflit : [ConflitEnLigneException]) dont le message est destiné à
 * l'utilisateur ; la ligne du serveur a alors été relue.
 */
class MagasinEnLigne(private val api: ClientApiEnLigne) {

    private val verrou = Mutex()
    private val tables = mutableMapOf<String, LinkedHashMap<String, LigneEnLigne>>()

    /** Clés vues supprimées depuis le chargement (une fiche ouverte avant ne doit pas les recréer). */
    private val supprimees = mutableMapOf<String, MutableSet<String>>()
    private var revision = 0L

    /** Un envoi a échoué sur le réseau : il a pu être appliqué, l'espace est relu avant le suivant. */
    private var aRelire = false

    /** Espace chargé (null avant [charger]). */
    var espace: String? = null
        private set

    private val _version = MutableStateFlow(0L)

    /** Change à chaque modification des données en mémoire. */
    val version: StateFlow<Long> = _version.asStateFlow()

    suspend fun charger(espaceId: String) = verrou.withLock {
        effacer()
        espace = espaceId
        recevoirDepuis(espaceId, 0L)
        _version.value++
    }

    /** Oublie l'espace et ses données (déconnexion, session perdue). */
    suspend fun vider() = verrou.withLock {
        effacer()
        espace = null
        _version.value++
    }

    private fun effacer() {
        tables.clear()
        supprimees.clear()
        revision = 0L
        aRelire = false
    }

    /** Relit les révisions nouvelles de l'espace (changements faits ailleurs). */
    suspend fun rafraichir() = verrou.withLock {
        val id = espace ?: return@withLock
        recevoirDepuis(id, revision)
        _version.value++
    }

    /** Lignes vivantes de [table]. */
    fun lignes(table: String): List<JsonObject> = tables[table]?.values?.map { it.row }.orEmpty()

    fun ligne(table: String, cle: String): LigneEnLigne? = tables[table]?.get(cle)

    /** Vrai si la ligne [cle] de [table] a été vue supprimée depuis le chargement de l'espace. */
    fun estSupprimee(table: String, cle: String): Boolean = supprimees[table]?.contains(cle) == true

    suspend fun enregistrer(modifications: List<ModificationEnLigne>) {
        if (modifications.isEmpty()) return
        verrou.withLock {
            val id = espace ?: throw SyncException("Aucun espace n'est ouvert.")
            if (aRelire) {
                recevoirDepuis(id, revision)
                aRelire = false
                _version.value++
            }
            val changements = modifications.map { m -> ChangementEnvoye(m.table, m.row, m.versionDeBase, m.supprimer) }
            val reponse = try {
                api.envoyer(id, changements)
            } catch (e: ReseauException) {
                // Réponse perdue : l'envoi a pu être appliqué. Un nouvel essai renvoie les mêmes
                // lignes (mêmes identifiants) : le serveur répond « inchangé » au lieu de doubler.
                aRelire = true
                throw e
            }
            val refus = reponse.results.filter { it.status != "applied" }
            recevoirDepuis(id, revision)
            _version.value++
            if (refus.isNotEmpty()) {
                val premier = refus.first()
                if (premier.status == "conflict") {
                    throw ConflitEnLigneException(
                            "Cette fiche a été modifiée ailleurs : la version du serveur est affichée, refaites la modification."
                    )
                }
                throw SyncException(premier.error?.message?.takeIf { it.isNotBlank() } ?: "Modification refusée par le serveur.")
            }
        }
    }

    private suspend fun recevoirDepuis(id: String, depuis: Long) {
        var curseur = depuis
        while (true) {
            val page = try {
                api.recevoir(id, curseur)
            } catch (e: ApiException) {
                if (e.code != "sync_reset_required" || curseur == 0L) throw e
                // Le serveur ne connaît pas cette révision (restauration) : tout relire.
                tables.clear()
                supprimees.clear()
                curseur = 0L
                continue
            }
            page.changes.forEach { appliquer(it) }
            curseur = page.nextSince
            revision = page.nextSince
            if (!page.hasMore) break
        }
    }

    private fun appliquer(c: ChangementRecu) {
        if (!TablesSynchronisees.estSynchronisee(c.table)) return
        val cle = cleDeLigne(c.table, c.row)
        val table = tables.getOrPut(c.table) { LinkedHashMap() }
        if (c.deleted) {
            table.remove(cle)
            supprimees.getOrPut(c.table) { mutableSetOf() } += cle
        } else {
            table[cle] = LigneEnLigne(c.row, c.rowVersion)
            supprimees[c.table]?.remove(cle)
        }
    }

    companion object {
        /** Clé d'identité d'une ligne (même texte que le moteur de synchronisation des applications). */
        fun cleDeLigne(table: String, row: JsonObject): String =
                CleSync.texte(TablesSynchronisees.requise(table).cle.map { nom ->
                    val p = row[nom] as? JsonPrimitive
                    when {
                        p == null || p is JsonNull -> null
                        p.isString -> p.content
                        else -> p.content.toLongOrNull() ?: p.content.toDoubleOrNull()?.toLong() ?: p.content
                    }
                })

        /** Clé d'une ligne à clé simple (`uuid`). */
        fun cleSimple(valeur: String): String = CleSync.texte(listOf(valeur))
    }
}
