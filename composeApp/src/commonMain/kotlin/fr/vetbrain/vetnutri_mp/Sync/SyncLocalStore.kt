package fr.vetbrain.vetnutri_mp.Sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** État local de la synchronisation (ligne SYNC_STATE). */
data class EtatSyncLocal(
        val serverUrl: String? = null,
        val accountId: String? = null,
        val accountEmail: String? = null,
        val accountName: String? = null,
        val workspaceId: String? = null,
        val workspaceName: String? = null,
        val workspaceType: String? = null,
        val workspaceRole: String? = null,
        val trackingEnabled: Boolean = false,
        val initialUploadDone: Boolean = false,
        val lastRevision: Long = 0,
        val catalogVersion: Int? = null,
        val catalogSha256: String? = null,
        val catalogForceReload: Boolean = false,
        val visibleFingerprint: String? = null,
        val lastSyncAt: Long? = null,
        val lastError: String? = null
)

/** Opérations d'une modification locale. */
object OperationSync {
    const val UPSERT = "upsert"
    const val DELETE = "delete"
}

/** Modification locale en attente (ligne SYNC_PENDING). */
data class ModificationLocale(
        val table: String,
        val cle: String,
        val op: String,
        val changedAt: Long,
        val blockedCode: String? = null,
        val blockedMessage: String? = null,
        val attempts: Int = 0
) {
    val suppression: Boolean get() = op == OperationSync.DELETE
}

/** Ce que l'appareil sait d'une ligne côté serveur (ligne SYNC_ROW_META). */
data class MetaLigne(
        val table: String,
        val cle: String,
        val portee: String,
        val rowVersion: Long? = null,
        val serverVersion: Int? = null,
        val deprecated: Boolean? = null,
        val remplacePar: String? = null,
        val serverRowJson: String? = null,
        /** Espace d'origine d'une ligne d'un ancien espace (portées `former_*`). */
        val workspaceId: String? = null
)

/** Ligne reçue qui n'a pas pu être appliquée, réessayée plus tard (ligne SYNC_INBOX). */
data class RecueEnInstance(
        val table: String,
        val cle: String,
        val changeJson: String,
        val revision: Long?,
        val erreur: String?,
        val tentatives: Int
)

/** Version écartée d'une ligne (ligne SYNC_CONFLICTS), consultable par l'utilisateur. */
data class ConflitSync(
        val id: Long,
        val table: String,
        val cle: String,
        val type: String,
        val gardee: String,
        val ligneEcartee: String?,
        val suppressionEcartee: Boolean,
        val detail: String?,
        val createdAt: Long,
        val vu: Boolean
)

/** Types de conflits enregistrés dans SYNC_CONFLICTS. */
object TypeConflit {
    /** Même ligne modifiée ici et sur le serveur : la plus récente gardée. */
    const val MODIFICATION = "modification"
    /** Ligne supprimée d'un côté, modifiée de l'autre : la modification est gardée. */
    const val SUPPRESSION = "suppression"
    /** Ligne déjà présente sur le serveur à l'envoi initial : la version du serveur est gardée. */
    const val ENVOI_INITIAL = "envoi_initial"
    /** Fiche partagée ou de groupe modifiée localement : modification non envoyée. */
    const val LECTURE_SEULE = "lecture_seule"
    /** Fiche standard modifiée localement, convertie en fiche personnelle. */
    const val CONVERSION = "conversion"
    /** Fiche personnelle citée modifiée : nouvelle version créée sur le serveur. */
    const val NOUVELLE_VERSION = "nouvelle_version"
    /** Ligne locale qui a la même valeur unique qu'une ligne reçue : la version du serveur est gardée. */
    const val DOUBLON = "doublon"
}

/** Clé d'identité d'une ligne : tableau JSON des valeurs (même texte que `json_array` de SQLite). */
object CleSync {
    fun texte(valeurs: List<Any?>): String = JsonArray(valeurs.map { v ->
        when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is Long -> JsonPrimitive(v)
            is Int -> JsonPrimitive(v.toLong())
            is Double -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(if (v) 1L else 0L)
            else -> JsonPrimitive(v.toString())
        }
    }).toString()

    fun valeurs(cle: String): List<Any?> =
            kotlinx.serialization.json.Json.parseToJsonElement(cle).let { it as JsonArray }.map { e ->
                val p = e as? JsonPrimitive ?: return@map null
                when {
                    p is kotlinx.serialization.json.JsonNull -> null
                    p.isString -> p.content
                    else -> p.content.toLongOrNull() ?: p.content.toDoubleOrNull()
                }
            }
}

/**
 * Accès du moteur à la base locale. Implémentation Room : `DataBase/RoomSyncLocalStore`.
 * Les lignes sont échangées au format de l'API (objet JSON, colonnes Room).
 */
interface SyncLocalStore {
    suspend fun lireEtat(): EtatSyncLocal
    suspend fun modifierEtat(transformation: (EtatSyncLocal) -> EtatSyncLocal): EtatSyncLocal

    /** Modifications en attente (non bloquées sauf [inclureBloquees]). */
    suspend fun attente(inclureBloquees: Boolean = false): List<ModificationLocale>
    suspend fun compterAttente(): Pair<Int, Int>
    suspend fun bloquer(modification: ModificationLocale, code: String, message: String) {
        bloquerSiInchangee(modification, code, message)
    }

    /** Bloque la modification si elle n'a pas changé depuis sa lecture ; false sinon. */
    suspend fun bloquerSiInchangee(modification: ModificationLocale, code: String, message: String): Boolean
    suspend fun debloquerTout(): Int

    /** Retire une modification envoyée si elle n'a pas changé depuis sa lecture. */
    suspend fun retirerAttenteSiInchangee(modification: ModificationLocale): Boolean

    /** Retire les modifications en attente des fiches partagées ou de groupe (lecture seule). */
    suspend fun nettoyerAttentePartagee(): Int

    /**
     * Marque toutes les lignes non partagées et non de groupe comme à envoyer (envoi initial), sauf
     * celles d'un ancien espace (et leurs lignes rattachées).
     */
    suspend fun marquerToutEnAttente(): Int

    /**
     * Modifications en attente de lignes qui n'existent plus localement : retirées (jamais
     * envoyées) ou changées en suppression (connues du serveur). Retourne le nombre traité.
     */
    suspend fun nettoyerAttenteOrpheline(): Int

    /** Nouvelle association à [espace] : les lignes de cet ancien espace redeviennent les siennes. */
    suspend fun reprendreAncienEspace(espace: String): Int

    /** Lignes d'anciens espaces gardées sur l'appareil (plus synchronisées). */
    suspend fun compterDonneesAnciensEspaces(): Int

    /** Retire de l'appareil les lignes des anciens espaces (sauf celles encore citées). */
    suspend fun supprimerDonneesAnciensEspaces(): Int

    /** Lignes reçues en attente d'application (SYNC_INBOX). */
    suspend fun compterRecuesEnInstance(): Int

    suspend fun lireLigne(table: String, cle: String): JsonObject?
    suspend fun meta(table: String, cle: String): MetaLigne?
    suspend fun metas(portee: String, table: String): List<MetaLigne>
    suspend fun conflits(): List<ConflitSync>

    /** Nombre de lignes de [table] (table synchronisée), pour l'aperçu de l'envoi initial. */
    suspend fun compterLignes(table: String): Int
    suspend fun marquerConflitsVus()

    /** Fiche [table]/[uuid] citée par une ligne d'espace (ration, recette, consultation). */
    suspend fun estCitee(table: String, uuid: String): Boolean

    /** Ligne la plus récente de la table pour [colonne] = [valeur] (lignes enfants d'une fiche). */
    suspend fun lireEnfants(table: String, colonne: String, valeur: String): List<JsonObject>

    /**
     * Applique des changements dans une transaction, triggers de suivi suspendus (sauf écritures
     * notées explicitement par [EcritureLocale.marquerAttente]).
     */
    suspend fun <R> appliquer(bloc: suspend EcritureLocale.() -> R): R

    /** Émet à chaque changement de SYNC_PENDING (modification locale notée par les triggers). */
    fun changementsAttente(): kotlinx.coroutines.flow.Flow<Unit>

    /**
     * Quitte l'espace (dissociation, changement d'espace) : file d'attente et lignes reçues en
     * instance effacées, état remis à zéro ; les lignes de l'espace et ses fiches de groupe gardent
     * une méta `former_*` avec l'identifiant de l'espace (jamais envoyées vers un autre espace).
     */
    suspend fun reinitialiser(garderServeur: Boolean)
}

/** Écritures possibles pendant [SyncLocalStore.appliquer]. */
interface EcritureLocale {
    suspend fun lire(table: String, cle: String): JsonObject?
    suspend fun lireEnfants(table: String, colonne: String, valeur: String): List<JsonObject>

    /** Insère ou met à jour la ligne (par sa clé) ; retourne sa clé. */
    suspend fun ecrire(table: String, ligne: JsonObject): String

    /** Supprime la ligne (cascade des clés étrangères comprise) ; false si absente. */
    suspend fun supprimer(table: String, cle: String): Boolean

    /** Supprime les lignes de [table] dont [colonne] = [valeur]. */
    suspend fun supprimerOu(table: String, colonne: String, valeur: String): Int

    /**
     * Remplace [ancienne] par [nouvelle] dans [colonne] de [table] ([dansTexte] : occurrence dans
     * un texte JSON) pour les lignes dont la condition SQL [filtre] est vraie. Retourne les clés
     * modifiées.
     */
    suspend fun remplacerReference(
            table: String,
            colonne: String,
            ancienne: String,
            nouvelle: String,
            dansTexte: Boolean = false
    ): List<String>

    suspend fun ecrireMeta(meta: MetaLigne)
    suspend fun supprimerMeta(table: String, cle: String)
    suspend fun meta(table: String, cle: String): MetaLigne?
    suspend fun marquerAttente(table: String, cle: String, op: String, changedAt: Long)
    suspend fun retirerAttente(table: String, cle: String)
    suspend fun attente(table: String, cle: String): ModificationLocale?
    suspend fun noterConflit(
            table: String,
            cle: String,
            type: String,
            gardee: String,
            ligneEcartee: JsonObject?,
            suppressionEcartee: Boolean,
            detail: String?
    )

    /**
     * Exécute [bloc] dans un point de reprise : s'il échoue, ses écritures sont annulées (le reste
     * de la transaction continue) et l'exception est relancée.
     */
    suspend fun <R> essayer(bloc: suspend EcritureLocale.() -> R): R

    /** Clés des lignes locales de [table] (autres que [ligne]) qui ont la même valeur d'un index unique. */
    suspend fun doublons(table: String, ligne: JsonObject): List<String>

    /** Fiche [table]/[uuid] citée par une ligne locale. */
    suspend fun estCitee(table: String, uuid: String): Boolean

    suspend fun mettreEnInstance(table: String, cle: String, changeJson: String, revision: Long?, erreur: String?)
    suspend fun retirerInstance(table: String, cle: String)
    suspend fun enInstance(): List<RecueEnInstance>
}
