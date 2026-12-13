package fr.vetbrain.vetnutri_mp.DataBase

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Tables LOCALES de la synchronisation (préfixe SYNC_, schéma Room v44). Elles ne sont jamais
 * envoyées au serveur : le générateur du schéma serveur les ignore (DataSchema::LOCAL_TABLE_PREFIX).
 * Les moteurs y accèdent en SQL brut (DataBase/RoomSyncLocalStore.kt) ; les entités ne servent
 * qu'à faire créer et valider les tables par Room. Voir docs/SYNCHRONISATION_CLIENT.md.
 */

/**
 * État de la synchronisation (une seule ligne, id = 1) : serveur, compte, espace choisi, dernière
 * révision reçue, version du catalogue appliquée, empreinte des fiches de groupe.
 *
 * [trackingEnabled] et [applyingRemote] commandent les triggers de suivi : une modification n'est
 * notée dans SYNC_PENDING que si le suivi est actif (espace choisi) et qu'aucun changement reçu du
 * serveur n'est en cours d'application.
 */
@Entity(tableName = "SYNC_STATE")
data class SyncStateEntity(
        @PrimaryKey val id: Int = 1,
        val serverUrl: String? = null,
        val accountId: String? = null,
        val accountEmail: String? = null,
        val accountName: String? = null,
        val workspaceId: String? = null,
        val workspaceName: String? = null,
        val workspaceType: String? = null,
        val workspaceRole: String? = null,
        val trackingEnabled: Int = 0,
        val applyingRemote: Int = 0,
        val initialUploadDone: Int = 0,
        val lastRevision: Long = 0,
        val catalogVersion: Int? = null,
        val catalogSha256: String? = null,
        val catalogForceReload: Int = 0,
        val visibleFingerprint: String? = null,
        val lastSyncAt: Long? = null,
        val lastError: String? = null
)

/**
 * Modification locale à envoyer : une ligne par (table, clé). [rowKey] est le tableau JSON des
 * valeurs de la clé d'identité de la ligne (`["uuid"]`, `["idConsult",3]`), [op] `upsert` ou
 * `delete`. [blockedCode] : refus du serveur (la ligne n'est plus renvoyée tant qu'elle ne change
 * pas, ou jusqu'à « Réessayer »).
 */
@Entity(tableName = "SYNC_PENDING", primaryKeys = ["tableName", "rowKey"])
data class SyncPendingEntity(
        val tableName: String,
        val rowKey: String,
        val op: String,
        val changedAt: Long,
        val blockedCode: String? = null,
        val blockedMessage: String? = null,
        val attempts: Int = 0
)

/**
 * Ce que l'appareil sait d'une ligne côté serveur. [scope] : `workspace` (ligne de l'espace, avec
 * [rowVersion] et la dernière version reçue [serverRowJson]), `shared` (fiche de la base partagée,
 * ligne principale seulement) ou `group` (fiche de groupe, ligne principale seulement).
 * [serverVersion], [deprecated], [remplacePar] : colonnes serveur des fiches versionnées.
 *
 * Après une dissociation ou un changement d'espace, les lignes de l'ancien espace gardent leur méta
 * avec la portée `former_workspace` ou `former_group` et l'identifiant de cet espace dans
 * [workspaceId] : elles ne partent jamais vers un autre espace ; une nouvelle association au même
 * espace les reprend.
 */
@Entity(
        tableName = "SYNC_ROW_META",
        primaryKeys = ["tableName", "rowKey"],
        indices = [Index(value = ["scope", "tableName"])]
)
data class SyncRowMetaEntity(
        val tableName: String,
        val rowKey: String,
        val scope: String,
        val rowVersion: Long? = null,
        val serverVersion: Int? = null,
        val deprecated: Int? = null,
        val remplacePar: String? = null,
        val serverRowJson: String? = null,
        val workspaceId: String? = null
)

/**
 * Version écartée d'une ligne (conflit, ligne en lecture seule modifiée localement, fiche standard
 * convertie en fiche personnelle) : rien n'est perdu sans trace. [kept] : version gardée (`local`
 * ou `server`) ; [discardedRowJson] : la ligne écartée (null pour une suppression).
 */
@Entity(tableName = "SYNC_CONFLICTS", indices = [Index(value = ["tableName", "rowKey"])])
data class SyncConflictEntity(
        @PrimaryKey(autoGenerate = true) val id: Long = 0,
        val tableName: String,
        val rowKey: String,
        val kind: String,
        val kept: String,
        val discardedRowJson: String? = null,
        val discardedDeleted: Int = 0,
        val detail: String? = null,
        val createdAt: Long,
        val seen: Int = 0
)

/**
 * Ligne reçue du serveur qui n'a pas pu être appliquée (parent pas encore reçu, contrainte locale) :
 * gardée telle que reçue ([changeJson]) et réessayée après chaque page de réception, au lieu d'être
 * perdue quand la révision avance. Une version plus récente de la même ligne la remplace.
 */
@Entity(tableName = "SYNC_INBOX", primaryKeys = ["tableName", "rowKey"])
data class SyncInboxEntity(
        val tableName: String,
        val rowKey: String,
        val changeJson: String,
        val revision: Long? = null,
        val error: String? = null,
        val attempts: Int = 0,
        val receivedAt: Long
)
