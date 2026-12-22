package fr.vetbrain.vetnutri_mp.Examens

import kotlinx.serialization.Serializable

/*
 * Notation d'examen en ligne : formats de l'API (`/workspaces/{id}/exams…`, `/student/…`).
 * Conception : docs/NOTATION_EXAMEN_EN_LIGNE.tex.
 */

/** États d'un examen côté serveur. */
object EtatExamen {
    const val BROUILLON = "brouillon"
    const val PUBLIE = "publie"
    const val CLOS = "clos"
    val TOUS = listOf(BROUILLON, PUBLIE, CLOS)
}

/** Examen vu par un enseignant (membre de l'école). */
@Serializable
data class ExamenEnLigne(
        val id: String,
        val workspaceId: String = "",
        val examCode: String,
        val exerciseCode: String,
        val title: String,
        val instructions: String = "",
        val opensAt: String,
        val closesAt: String,
        val status: String,
        /** Remise possible maintenant (publié, entre l'ouverture et la clôture). */
        val open: Boolean = false,
        val gradesPublished: Boolean = false,
        val gradesPublishedAt: String? = null,
        val submissions: Int = 0,
        val results: Int = 0,
        val rowVersion: Int = 1,
        /** Réservé aux étudiants de [groupIds] ; vide avec la réservation : les groupes ont été supprimés. */
        val groupRestricted: Boolean = false,
        val groupIds: List<String> = emptyList()
)

/** Saisie d'un examen (création, modification ; [rowVersion] : version lue, contrôle des modifications). */
@Serializable
data class SaisieExamen(
        val examCode: String,
        val exerciseCode: String,
        val title: String,
        val instructions: String = "",
        val opensAt: String,
        val closesAt: String,
        val status: String = EtatExamen.BROUILLON,
        val rowVersion: Int? = null,
        /** Groupes à qui l'examen est réservé ; vide : toute l'école ; null : inchangé (non envoyé). */
        val groupIds: List<String>? = null
)

/** Groupe d'étudiants d'une école (année, TD). */
@Serializable
data class GroupeEtudiants(val id: String, val name: String = "", val students: Int = 0)

/**
 * [SaisieExamen.groupIds] d'après le formulaire : null si la réservation n'a pas changé, vide pour
 * ouvrir l'examen à toute l'école.
 */
fun groupesAEnvoyer(existant: ExamenEnLigne?, reserve: Boolean, choisis: Set<String>): List<String>? = when {
    !reserve -> if (existant?.groupRestricted == true) emptyList() else null
    existant?.groupRestricted == true && choisis == existant.groupIds.toSet() -> null
    else -> choisis.toList()
}

/** Remise de l'étudiant (dernière copie rendue). */
@Serializable
data class RemiseEtudiant(
        val attempt: Int,
        val firstSubmittedAt: String? = null,
        val submittedAt: String,
        val bytes: Int = 0,
        val animalName: String = ""
)

/** Un critère de la note publiée. */
@Serializable
data class DetailNotePubliee(val label: String, val points: Double, val maxPoints: Double, val ok: Boolean = false)

/** Note d'une copie (publiée, pour l'étudiant ; enregistrée, pour l'enseignant). */
@Serializable
data class NotePubliee(
        val score: Double,
        val maxScore: Double,
        val detail: List<DetailNotePubliee> = emptyList(),
        val comment: String? = null,
        /** Remise notée ; [outdated] : l'étudiant a rendu une nouvelle copie depuis. */
        val gradedAttempt: Int = 1,
        val outdated: Boolean = false,
        val publishedAt: String? = null
)

/** Examen vu par un étudiant inscrit dans l'école (sa remise, sa note une fois publiée). */
@Serializable
data class ExamenEtudiant(
        val id: String,
        val schoolId: String,
        val schoolName: String = "",
        val examCode: String,
        val exerciseCode: String,
        val title: String,
        val instructions: String = "",
        val opensAt: String,
        val closesAt: String,
        val status: String,
        val open: Boolean = false,
        val gradesPublished: Boolean = false,
        val submission: RemiseEtudiant? = null,
        val result: NotePubliee? = null
)

/** École où le compte est inscrit comme étudiant. */
@Serializable
data class EcoleEtudiant(
        val workspaceId: String,
        val name: String,
        val studentNumber: String? = null,
        val enrolledAt: String? = null,
        /** L'école ferme : examens, copies et notes sont effacés à cette date. */
        val closingAt: String? = null
)

/** Copie rendue, vue par l'enseignant (identité déchiffrée par le serveur ; [copy] : export JSON). */
@Serializable
data class CopieRemise(
        val id: String,
        val studentUserId: String,
        val displayName: String? = null,
        val email: String? = null,
        val studentNumber: String? = null,
        val enrolled: Boolean = true,
        val attempt: Int = 1,
        val firstSubmittedAt: String? = null,
        val submittedAt: String = "",
        val bytes: Int = 0,
        val animalName: String = "",
        val result: NotePubliee? = null,
        val copy: String? = null
)

/** Étudiant inscrit dans l'école (vue de l'enseignant). */
@Serializable
data class EtudiantInscrit(
        val userId: String,
        val displayName: String,
        val email: String,
        val studentNumber: String? = null,
        val enrolledAt: String? = null,
        val groupIds: List<String> = emptyList()
)

/**
 * Note envoyée par l'enseignant pour une copie : [attempt] est la remise réellement notée (celle
 * de la copie chargée) ; une note d'une remise précédente reste signalée « périmée ».
 */
@Serializable
data class NoteAEnvoyer(
        val submissionId: String,
        val attempt: Int,
        val score: Double,
        val maxScore: Double,
        val detail: List<DetailNotePubliee> = emptyList(),
        val comment: String? = null
)

/** Clé d'invitation des étudiants (renvoyée une seule fois). */
@Serializable
data class CleInvitationEtudiants(val key: String, val expiresAt: String? = null, val maxUses: Int = 0)

@Serializable internal data class ReponseExamens(val exams: List<ExamenEnLigne> = emptyList())
@Serializable internal data class ReponseExamensEtudiant(val exams: List<ExamenEtudiant> = emptyList())
@Serializable internal data class ReponseEcolesEtudiant(val schools: List<EcoleEtudiant> = emptyList())
@Serializable internal data class ReponseCopiesRemises(val submissions: List<CopieRemise> = emptyList(), val nextOffset: Int? = null)
@Serializable internal data class ReponseEtudiants(val students: List<EtudiantInscrit> = emptyList())
@Serializable internal data class ReponseGroupes(val groups: List<GroupeEtudiants> = emptyList())
@Serializable internal data class CorpsNotes(val results: List<NoteAEnvoyer>)
/** Notes enregistrées : nombre, dont [outdated] portent sur une remise précédente, et l'examen à jour. */
@Serializable data class NotesEnregistrees(val saved: Int = 0, val outdated: Int = 0, val exam: ExamenEnLigne)
@Serializable internal data class CorpsRemise(val copy: String, val studentNumber: String? = null)
@Serializable internal data class CorpsNumero(val studentNumber: String)
@Serializable internal data class CorpsCle(val key: String)
@Serializable internal data class CorpsInvitation(val role: String, val expiresAt: String, val maxUses: Int)
@Serializable internal data class EspaceRejoint(val id: String, val type: String = "", val name: String = "", val role: String? = null)
@Serializable internal data class ReponseRejoindre(val workspace: EspaceRejoint)
