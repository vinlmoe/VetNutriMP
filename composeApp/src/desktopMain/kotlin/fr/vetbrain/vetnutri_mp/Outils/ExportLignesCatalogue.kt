package fr.vetbrain.vetnutri_mp.Outils

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.LecteurLignesRoom
import fr.vetbrain.vetnutri_mp.RoomRepositories
import fr.vetbrain.vetnutri_mp.Sync.SYNC_ROOM_SCHEMA_VERSION
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import java.io.File
import java.io.Writer
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream

/**
 * Export des lignes Room du catalogue partagé, pour alimenter la base du serveur (mêmes noms de
 * tables et de colonnes que le schéma Room).
 *
 * Le JSON d'initialisation (format domaine) est importé dans une base Room en mémoire par le même
 * code que l'application (`ExportImportRepository.importAll`), puis chaque table du catalogue est
 * relue telle quelle ([LecteurLignesRoom]) et écrite au format :
 *
 * ```
 * { "format": "vetnutri-room-rows", "roomVersion": 43, "sourceVersion": "…",
 *   "tables": { "FOOD": [ { "uuid": "…", … }, … ], … } }
 * ```
 *
 * Sortie déterministe : colonnes dans l'ordre du schéma, lignes dans l'ordre de la clé primaire,
 * aucune date d'export. `roomVersion` est la version des tables synchronisées
 * ([SYNC_ROOM_SCHEMA_VERSION]) : les tables locales SYNC_* des versions suivantes n'en font pas partie.
 */
object ExportLignesCatalogue {

    const val FORMAT = "vetnutri-room-rows"

    /** Tables du catalogue partagé, dans l'ordre d'écriture. */
    val TABLES: List<String> = listOf(
        "FOOD", "NUTRIENT_VALUES", "ENERGY_PER_SPECIES", "ESPECES_ALIMENTS", "INDICATIONS_ALIMENTS",
        "ALIMENT_BIBLIO_REFS", "BIBLIO_REFS", "EQUATIONS", "REFERENCE_EV", "REFERENCE_EV_EQUATIONS",
        "REFERENCE_EV_COEFFICIENTS", "REFERENCE_EV_NUTRIENTS", "CUSTOM_NUTRIENTS", "RECETTES",
        "ALIMENTS_RECETTES", "HTML_SECTIONS", "HTML_SECTION_LIBRARIES", "CONSULTATION_KEYWORDS"
    )

    /** Résultat d'un export : version de la source et nombre de lignes par table. */
    data class Resume(val sourceVersion: String, val lignesParTable: Map<String, Long>)

    // Même configuration que la lecture du JSON intégré au démarrage (ResourceReader)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** Importe [source] dans une base Room en mémoire puis écrit les lignes du catalogue dans [sortie]. */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun export(source: File, sortie: File): Resume {
        val envelope = withContext(AppDispatchers.IO) {
            source.inputStream().buffered().use { json.decodeFromStream(ApiEnvelope.serializer(), it) }
        }
        val database = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(AppDispatchers.IO)
            .build()
        try {
            // Même câblage que l'application (AppContainer)
            val exportImport = RoomRepositories(database).exportImportRepository
            exportImport.importAll(envelope).requireComplete()
            // Fait à chaque démarrage de l'application : même état que la base d'un utilisateur
            exportImport.mergeDuplicateKeywords()
            val lignes = ecrire(LecteurLignesRoom(database), envelope.version, sortie)
            return Resume(envelope.version, lignes)
        } finally {
            database.close()
        }
    }

    private suspend fun ecrire(lecteur: LecteurLignesRoom, sourceVersion: String, sortie: File): Map<String, Long> {
        val comptes = LinkedHashMap<String, Long>()
        withContext(AppDispatchers.IO) { sortie.absoluteFile.parentFile?.mkdirs() }
        // Fichier temporaire renommé à la fin : pas de fichier tronqué en cas d'échec
        val temporaire = File(sortie.absoluteFile.parentFile, sortie.name + ".tmp")
        try {
            withContext(AppDispatchers.IO) { temporaire.bufferedWriter(Charsets.UTF_8) }.use { w ->
                w.write("{\n")
                w.write("  \"format\": ${chaine(FORMAT)},\n")
                w.write("  \"roomVersion\": $SYNC_ROOM_SCHEMA_VERSION,\n")
                w.write("  \"sourceVersion\": ${chaine(sourceVersion)},\n")
                w.write("  \"tables\": {")
                TABLES.forEachIndexed { t, table ->
                    w.write(if (t == 0) "\n" else ",\n")
                    w.write("    ${chaine(table)}: [")
                    var n = 0L
                    lecteur.forEachRow(table) { ligne ->
                        w.write(if (n == 0L) "\n      " else ",\n      ")
                        ecrireLigne(w, table, ligne)
                        n++
                    }
                    w.write(if (n == 0L) "]" else "\n    ]")
                    comptes[table] = n
                }
                w.write("\n  }\n}\n")
            }
            withContext(AppDispatchers.IO) {
                check(temporaire.renameTo(sortie) || (sortie.delete() && temporaire.renameTo(sortie))) {
                    "Impossible d'écrire ${sortie.path}"
                }
            }
        } finally {
            withContext(AppDispatchers.IO) { temporaire.delete() }
        }
        return comptes
    }

    private fun ecrireLigne(w: Writer, table: String, ligne: Map<String, Any?>) {
        w.write("{")
        var premiere = true
        for ((colonne, valeur) in ligne) {
            if (!premiere) w.write(", ")
            premiere = false
            w.write(chaine(colonne))
            w.write(": ")
            w.write(
                when (valeur) {
                    null -> "null"
                    is Long -> valeur.toString()
                    is Double -> {
                        check(valeur.isFinite()) { "Valeur non finie : $table.$colonne = $valeur" }
                        JsonPrimitive(valeur).toString()
                    }
                    is String -> chaine(valeur)
                    else -> error("Type inattendu ${valeur::class.simpleName} : $table.$colonne")
                }
            )
        }
        w.write("}")
    }

    private fun chaine(texte: String): String = JsonPrimitive(texte).toString()
}

/**
 * Point d'entrée : `ExportLignesCatalogueKt <json d'initialisation> <fichier de sortie>`
 * (tâche Gradle `:composeApp:exportCatalogRows`).
 */
suspend fun main(args: Array<String>) {
    require(args.size == 2) { "Usage : ExportLignesCatalogue <vetnutri_export_init.json> <sortie.json>" }
    val source = File(args[0])
    val sortie = File(args[1])
    require(source.isFile) { "Fichier introuvable : ${source.path}" }
    val resume = ExportLignesCatalogue.export(source, sortie)
    val total = resume.lignesParTable.values.sum()
    val lignes = buildString {
        appendLine("Catalogue ${resume.sourceVersion} (schéma Room $SYNC_ROOM_SCHEMA_VERSION) : $total lignes → ${sortie.path}")
        resume.lignesParTable.forEach { (table, n) -> appendLine("  $table : $n") }
    }
    AppLog.w("ExportLignesCatalogue", lignes.trimEnd())
}
