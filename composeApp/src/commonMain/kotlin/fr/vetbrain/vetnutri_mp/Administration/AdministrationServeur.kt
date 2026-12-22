package fr.vetbrain.vetnutri_mp.Administration

import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import kotlinx.serialization.Serializable

/*
 * État du serveur, organisations existantes et fiche d'un compte, pour l'administration du site
 * (serveur : `Admin/ServerStatus`, `Admin/Organisations`, `Routes/admin.php`).
 */

/** Ce qui demande une intervention sur le serveur ; libellé `admin.serveur.alerte.<code>` (%1$s : [count]). */
@Serializable
data class AlerteServeur(val code: String = "", val count: Int? = null) {
    /** À corriger sans attendre (sinon simple précaution). */
    val urgente: Boolean get() = code in URGENTES

    companion object {
        const val MIGRATIONS = "migrations_pending"
        const val ORGANISATIONS_SANS_RESPONSABLE = "organisations_without_manager"

        /** Codes connus de cette version (`ServerStatus::alertes`). */
        val CODES = listOf(
                MIGRATIONS, "cron_never", "cron_late", "debug_on", "mail_not_sent", "single_admin",
                ORGANISATIONS_SANS_RESPONSABLE, "closure_requested", "closure_blocked", "disk_low", "restore_test_due"
        )
        private val URGENTES = setOf(MIGRATIONS, "cron_never", "cron_late", "debug_on", "mail_not_sent", "disk_low")
    }
}

@Serializable
data class MigrationsServeur(val applied: Int = 0, val last: String? = null, val pending: List<String> = emptyList())

/** Dernière purge ; [origin] : `cron` (tâche planifiée) ou `admin`. [result] : lignes effacées par nature. */
@Serializable
data class PurgeServeur(
        val at: String? = null,
        val origin: String = "",
        val result: Map<String, Int> = emptyMap(),
        val lastCronAt: String? = null
)

@Serializable
data class CourrielServeur(val transport: String = "", val from: String = "")

/** Résumé quotidien de l'administrateur connecté ; [mail] : `daily` ou `none`. */
@Serializable
data class ResumeQuotidien(val mail: String = QUOTIDIEN, val lastSentAt: String? = null) {
    val actif: Boolean get() = mail == QUOTIDIEN

    companion object {
        const val QUOTIDIEN = "daily"
        const val AUCUN = "none"
    }
}

/**
 * Dernier essai de restauration d'une sauvegarde, noté par un administrateur ; [lastAt] null :
 * jamais. [due] : plus de [everyDays] jours, ou jamais fait.
 */
@Serializable
data class EssaiRestauration(val lastAt: String? = null, val days: Int? = null, val due: Boolean = false, val everyDays: Int = 0)

/** État technique : ni secret, ni chemin, ni nom d'hôte. */
@Serializable
data class EtatServeur(
        val generatedAt: String? = null,
        val environment: String = "",
        val phpVersion: String = "",
        val databaseVersion: String = "",
        val databaseBytes: Long = 0,
        /** null : l'hébergeur ne le donne pas. */
        val diskFreeBytes: Long? = null,
        val migrations: MigrationsServeur = MigrationsServeur(),
        /** null : aucun passage noté. */
        val purge: PurgeServeur? = null,
        val mail: CourrielServeur = CourrielServeur(),
        val accountValidation: Boolean = true,
        val workspaceValidation: Boolean = true,
        val alerts: List<AlerteServeur> = emptyList(),
        /** null : serveur antérieur, ou migration pas encore appliquée. */
        val digest: ResumeQuotidien? = null,
        /** null : serveur antérieur, ou migration pas encore appliquée. */
        val restoreTest: EssaiRestauration? = null
)

/** Cabinet ou école vu par l'administration : rien de ses données. */
@Serializable
data class OrganisationAdmin(
        val id: String,
        val type: String = "",
        val name: String = "",
        val createdAt: String? = null,
        val members: Int = 0,
        /** Responsables dont le compte est actif ; 0 : plus personne ne peut la gérer. */
        val activeManagers: Int = 0,
        val students: Int = 0,
        val activeKeys: Int = 0,
        val lastLoginAt: String? = null,
        /** Fermée par un responsable : effacée à cette date. */
        val closingAt: String? = null
) {
    val sansResponsable: Boolean get() = activeManagers == 0
}

@Serializable
data class MembreAdmin(
        val userId: String,
        val displayName: String = "",
        val email: String = "",
        val status: String = "",
        val role: String = "",
        val joinedAt: String? = null,
        val lastLoginAt: String? = null
)

@Serializable
data class DetailOrganisation(val workspace: OrganisationAdmin, val members: List<MembreAdmin> = emptyList())

@Serializable
data class EcoleInscrite(val id: String, val name: String = "", val enrolledAt: String? = null)

/** Session ouverte ; [persistent] : application installée (connexion retenue). */
@Serializable
data class SessionOuverte(val createdAt: String? = null, val lastSeenAt: String? = null, val persistent: Boolean = false)

/** Fiche d'un compte : où il est membre, ses sessions ouvertes, ce que l'administration a fait sur lui. */
@Serializable
data class FicheCompte(
        val account: CompteAdmin,
        val workspaces: List<EspaceApi> = emptyList(),
        val schools: List<EcoleInscrite> = emptyList(),
        val sessions: List<SessionOuverte> = emptyList(),
        val log: List<EntreeJournal> = emptyList()
)

/** Taille en mégaoctets, ou en gigaoctets avec une décimale à partir de 1 Go : (gigaoctets ?, nombre). */
fun tailleArrondie(octets: Long, virgule: String = ","): Pair<Boolean, String> {
    val mo = octets / 1_000_000
    if (mo < 1000) return false to mo.toString()
    val dixiemes = octets / 100_000_000
    return true to "${dixiemes / 10}$virgule${dixiemes % 10}"
}
