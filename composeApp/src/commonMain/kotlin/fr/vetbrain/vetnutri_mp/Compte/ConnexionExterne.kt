package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.ProfilApi
import fr.vetbrain.vetnutri_mp.Utils.PreuveDeTravail
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Connexion par un compte Google ou Apple (routes `/auth/external/…` du serveur, OpenID Connect).
 *
 * Le navigateur va chez le fournisseur, qui renvoie le jeton d'identité au serveur ; le serveur le
 * vérifie et garde l'identité le temps de la connexion (10 minutes). Puis :
 *  - **version web** : la page revient avec un ticket dans l'ancre (`#externe=…`), lié au cookie
 *    du navigateur, et le présente à `POST /auth/external/complete` ;
 *  - **application installée** : elle ouvre la connexion dans le navigateur du système avec
 *    l'empreinte d'un secret qu'elle seule connaît ([DemandeConnexionExterne]), montre le
 *    [DemandeConnexionExterne.code], que la page du navigateur demande de confirmer, et
 *    interroge `complete` avec le secret jusqu'à la fin.
 * Aucun compte : `registration_required` ; la même connexion revient avec [InscriptionExterne].
 */
object FournisseursIdentite {
    const val GOOGLE = "google"
    const val APPLE = "apple"

    /**
     * Le site lui-même : l'application se connecte avec la session du navigateur (mots de passe
     * enregistrés compris), page `/connecter-application`. Applications installées seulement.
     */
    const val NAVIGATEUR = "vetnutri"

    /** Nom affiché du fournisseur (marque, non traduite). */
    fun nom(fournisseur: String): String = when (fournisseur) {
        GOOGLE -> "Google"
        APPLE -> "Apple"
        NAVIGATEUR -> "VetNutri"
        else -> fournisseur
    }

    /** Adresse de début de connexion (navigateur). [empreinte] : application installée. */
    fun adresseDebut(site: String, fournisseur: String, empreinte: String? = null): String =
            site.trimEnd('/') + "/api/v1/auth/external/" + fournisseur + "/start?mode=" +
                    (if (empreinte == null) "web" else "app&handoff=$empreinte")
}

@Serializable
data class ReponseFournisseurs(
        val providers: List<String> = emptyList(),
        /** Connexion d'une application par le navigateur ; absent : serveur antérieur. */
        val appLink: Boolean = false
) {
    /** Modes proposés à une application installée, le navigateur d'abord. */
    fun pourApplication(): List<String> = (if (appLink) listOf(FournisseursIdentite.NAVIGATEUR) else emptyList()) + providers
}

/** Formulaire d'inscription d'un compte créé par un fournisseur d'identité (adresse déjà vérifiée). */
data class InscriptionExterne(
        val nom: String,
        val profession: String,
        val numeroOrdre: String = "",
        val ecole: String = "",
        val conditionsAcceptees: Boolean,
        val versionConditions: String = VERSION_CONDITIONS
) {
    /** Clé de traduction de ce qui manque, ou null si le formulaire peut partir. */
    fun manque(): String? = when {
        nom.isBlank() -> "externe.inscription.nomRequis"
        profession == TypeCompte.ENSEIGNANT && ecole.isBlank() -> "profil.ecole.requise"
        !conditionsAcceptees -> "web.inscription.caseRequise"
        else -> null
    }
}

/** Connexion commencée par une application installée : secret gardé en mémoire seulement. */
class DemandeConnexionExterne(val fournisseur: String, val secret: String, val adresse: String) {
    val empreinte: String get() = ConnexionExterne.empreinte(secret)

    /** Code de contrôle, le même que celui de la page du navigateur (« A1B2-C3D4 »). */
    val code: String get() = ConnexionExterne.codeDeControle(empreinte)
}

/** Issue d'une tentative de fin de connexion. */
sealed class ResultatConnexionExterne {
    data class Connecte(val profil: ProfilApi) : ResultatConnexionExterne()

    /** Application : le navigateur n'a pas encore fini (fournisseur, confirmation). */
    data object EnAttente : ResultatConnexionExterne()

    data class CodeRequis(val message: String) : ResultatConnexionExterne()

    /** Aucun compte n'utilise cette adresse : formulaire d'inscription. */
    data class InscriptionRequise(val fournisseur: String, val email: String, val nomPropose: String?) : ResultatConnexionExterne()

    /** [definitive] : la connexion est perdue (expirée, refusée), il faut la recommencer. */
    data class Erreur(val message: String, val definitive: Boolean) : ResultatConnexionExterne()
}

object ConnexionExterne {
    private val json = Json { ignoreUnknownKeys = true }

    /** Secret de l'application (256 bits d'un générateur sûr : identifiants aléatoires de Kotlin). */
    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    fun nouveauSecret(): String = (1..2).joinToString("") { kotlin.uuid.Uuid.random().toHexString() }

    fun empreinte(secret: String): String = hex(PreuveDeTravail.sha256(secret.encodeToByteArray()))

    /** Même calcul que le serveur (`ExternalLogins::codeDeControle`). */
    fun codeDeControle(empreinte: String): String {
        val h = hex(PreuveDeTravail.sha256("vetnutri-code:$empreinte".encodeToByteArray())).take(8).uppercase()
        return h.take(4) + "-" + h.drop(4)
    }

    /** Corps de `POST /auth/external/complete`. */
    fun corpsFin(
            ticket: String? = null,
            secret: String? = null,
            codeTotp: String? = null,
            inscription: InscriptionExterne? = null,
            garderSession: Boolean = false
    ): String = buildJsonObject {
        ticket?.let { put("ticket", it) }
        secret?.let { put("handoff", it) }
        codeTotp?.trim()?.takeIf { it.isNotEmpty() }?.let { put("totp", it) }
        if (garderSession) put("remember", true)
        if (inscription != null) {
            put("register", true)
            put("displayName", inscription.nom.trim())
            put("profession", inscription.profession)
            inscription.numeroOrdre.trim().takeIf { it.isNotEmpty() }?.let { put("ordinalNumber", it) }
            inscription.ecole.trim().takeIf { it.isNotEmpty() }?.let { put("school", it) }
            put("acceptTerms", inscription.conditionsAcceptees)
            put("termsVersion", inscription.versionConditions)
        }
    }.toString()

    /** Traduit l'erreur du serveur en issue de la connexion. */
    fun resultat(e: ApiException): ResultatConnexionExterne = when (e.code) {
        "external_login_pending" -> ResultatConnexionExterne.EnAttente
        "totp_required" -> ResultatConnexionExterne.CodeRequis(e.message ?: "")
        "registration_required" -> {
            val champs = e.corps?.let { texte ->
                runCatching { json.parseToJsonElement(texte).jsonObject }.getOrNull()
            } ?: JsonObject(emptyMap())
            ResultatConnexionExterne.InscriptionRequise(
                    fournisseur = champs.texte("provider") ?: "",
                    email = champs.texte("email") ?: "",
                    nomPropose = champs.texte("displayName")
            )
        }
        // Champ du formulaire refusé, code faux : la même connexion peut repartir.
        "invalid_totp", "validation_error", "terms_not_accepted", "terms_outdated", "invalid_invitation" ->
            ResultatConnexionExterne.Erreur(e.message ?: e.code, definitive = false)
        else -> ResultatConnexionExterne.Erreur(e.message ?: e.code, definitive = true)
    }

    private fun JsonObject.texte(cle: String): String? = runCatching { this[cle]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun hex(octets: ByteArray): String = octets.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
