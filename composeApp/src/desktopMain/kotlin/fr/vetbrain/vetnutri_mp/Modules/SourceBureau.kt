package fr.vetbrain.vetnutri_mp.Modules

import androidx.room.useReaderConnection
import androidx.sqlite.SQLiteStatement
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.RoomRepositories
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Base de l'application de bureau, lue pour les documents. */
internal class SourceBureau(private val database: AppDatabase) : SourceModules(depots(database)) {

    private suspend fun <T> lire(sql: String, vararg parametres: String, ligne: (SQLiteStatement) -> T): List<T> =
        withContext(AppDispatchers.IO) {
            database.useReaderConnection { connexion ->
                connexion.usePrepared(sql) { s ->
                    parametres.forEachIndexed { i, p -> s.bindText(i + 1, p) }
                    buildList { while (s.step()) add(ligne(s)) }
                }
            }
        }

    private fun SQLiteStatement.texte(i: Int): String = if (isNull(i)) "" else getText(i)
    private fun SQLiteStatement.date(i: Int): LocalDate? = dateDe(texte(i))

    /** Fichier de la base et sa taille ; null pour une base en mémoire. */
    override suspend fun etat(): String? {
        val base = lire("PRAGMA database_list") { s -> s.texte(1) to s.texte(2) }.firstOrNull { it.first == "main" }?.second.orEmpty()
        if (base.isEmpty()) return null
        return listOf(base, "$base-wal").map { File(it) }.filter { it.length() > 0 }.joinToString("\n", "$base\n") { "${it.length()} ${it.lastModified()}" }
    }

    override suspend fun lireAnimaux() = lire(
        """SELECT a.uuid, a.nom, a.id, a.race, a.ownerName, a.herdTypesJson IS NOT NULL, COUNT(c.uuid), MAX(NULLIF(c.date, ''))
           FROM ANIMALS a LEFT JOIN CONSULTATIONS c ON c.idAnim = a.uuid GROUP BY a.uuid ORDER BY a.rowid"""
    ) { s -> AnimalResume(s.texte(0), s.texte(1), s.texte(2), s.texte(3), s.texte(4), s.getLong(5) == 1L, s.getLong(6).toInt(), s.date(7)) }

    override suspend fun lireConsultations(animalId: String) = lire(
        """SELECT c.uuid, c.date, c.objectConsult, (SELECT COUNT(*) FROM RATIONS r WHERE r.idConsult = c.uuid)
           FROM CONSULTATIONS c WHERE c.idAnim = ? ORDER BY c.rowid""", animalId
    ) { s -> ConsultationResume(s.texte(0), s.date(1), s.texte(2), s.getLong(3).toInt()) }

    override suspend fun lireRations() = lire(
        """SELECT r.uuid, c.uuid, a.uuid, a.nom, c.date, r.name, GROUP_CONCAT(f.nameDef, ' ')
           FROM RATIONS r JOIN CONSULTATIONS c ON c.uuid = r.idConsult JOIN ANIMALS a ON a.uuid = c.idAnim
                LEFT JOIN ALIMENTS l ON l.refRation = r.uuid LEFT JOIN FOOD f ON f.uuid = l.refAlimUnif
           WHERE a.herdTypesJson IS NULL GROUP BY r.uuid ORDER BY r.rowid"""
    ) { s -> RationResume(s.texte(0), s.texte(1), s.texte(2), s.texte(3), s.date(4), s.texte(5), s.texte(6)) }

    private companion object {
        fun depots(database: AppDatabase) = RoomRepositories(database).run {
            DepotsDocuments(animalRepository, consultationRepository, foodRepository, referenceRepository, equationRepository, conseilRepository)
        }
    }
}
