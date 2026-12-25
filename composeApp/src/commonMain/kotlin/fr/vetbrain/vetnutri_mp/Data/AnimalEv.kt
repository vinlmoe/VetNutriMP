package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Sex
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlinx.datetime.LocalDate

/**
 * Modèle animal côté app.
 * - Identité (uuid, nom, sexe, espèce), propriétaire, naissance.
 * - Suivi : consultations et historique de poids.
 * - Méthodes utilitaires pour convertir id/label vers enums.
 */
data class AnimalEv(
        var uuid: String = genUUID(),
        var nom: String = "",
        var dead: Boolean = false,
        var id: String? = null,
        var sexId: Int = Sex.MALE_ENTIER.id,
        var specieId: String = Espece.CHIEN.label,
        var ownerName: String = "",
        var birthdate: LocalDate? = null,
        var race: String = "",
        var summary: String = "",
        var jsonbinId: String? = null, // ID du bin jsonbin.io pour le partage en ligne
        var exam: Boolean = false, // Indique si l'animal a été créé en mode examen
        var examStudentId: String? = null, // Identifiant de l'étudiant (mode examen)
        var examStudentNumber: String? = null, // Numéro de l'étudiant (mode examen)
        var examExerciseId: String? = null, // ID de l'exercice (mode examen)
        var consultations: MutableList<ConsultationEv> = mutableListOf(),
        var weightHistory: MutableList<WeightDate> = mutableListOf(),
        // Troupeau : types d'animaux (effectif, poids) ; null = individu
        var typesTroupeau: MutableList<TypeAnimalTroupeau>? = null,
        // Version web : version de la ligne ANIMALS sur le serveur quand la fiche a été lue (base
        // du contrôle de version à l'enregistrement) ; null dans les applications installées.
        var versionEnLigne: Long? = null,
        // Version web : versions des lignes rattachées (pesées) lues à l'ouverture
        // (table → clé → version) ; une ligne absente (ajoutée ailleurs depuis) n'est jamais
        // supprimée par l'enregistrement. Null dans les applications installées.
        var versionsLignesEnLigne: Map<String, Map<String, Long?>>? = null
) {
    /** Vrai si l'animal représente un troupeau / groupe d'animaux. */
    val estTroupeau: Boolean
        get() = typesTroupeau != null

    /** Nombre d'animaux du troupeau (définition par défaut des types). */
    val effectifTroupeau: Int
        get() = typesTroupeau.orEmpty().sumOf { it.nombre.coerceAtLeast(0) }

    /** Sexe saisi ; null s'il n'est pas précisé. */
    fun sexe(): Sex? = Sex.entries.firstOrNull { it.id == sexId }

    /** Comme [sexe], mais « mâle entier » s'il n'est pas précisé : ne pas l'afficher. */
    fun getSex(): Sex {
        return Sex.values().firstOrNull { it.id == sexId } ?: Sex.MALE_ENTIER
    }

    fun setSex(sex: Sex) {
        this.sexId = sex.id
    }

    fun getEspece(): Espece {
        // Chercher d'abord par label (ce qui correspond à ce qui est stocké lors de l'import)
        val especeByLabel = Espece.values().firstOrNull { it.label == specieId }
        if (especeByLabel != null) {
            return especeByLabel
        }

        // Si pas de correspondance par label, essayer par nom d'énumération (pour la compatibilité)
        val especeByName = Espece.values().firstOrNull { it.name == specieId }
        if (especeByName != null) {
            return especeByName
        }

        // Si pas de correspondance, essayer par ID
        val especeById = Espece.values().firstOrNull { it.id == specieId }
        if (especeById != null) {
            return especeById
        }

        // Valeur par défaut
        return Espece.CHIEN
    }

    fun setEspece(espece: Espece) {
        this.specieId = espece.label
    }

    /** Retourne le BEE de la consultation active si disponible */
    fun getBEE(): Double? {
        val consult = consultations.lastOrNull()
        return consult?.let { c ->
            // Approximations: utiliser coefficientAjustement comme proxy si pas de calcul dédié
            val poids = c.weight?.toDouble()
            if (poids != null) {
                fr.vetbrain.vetnutri_mp.Utils.EquationEvaluator.calculerBesoinEnergetiqueBase(poids)
                        .also {
                            return it
                        }
            }
            null
        }
    }

    companion object {
        fun createTestAnimal(): AnimalEv {
            return AnimalEv(
                    nom = "Rex",
                    dead = false,
                    id = "TEST001",
                    sexId = Sex.MALE_ENTIER.id,
                    specieId = Espece.CHIEN.label,
                    ownerName = "Jean Dupont",
                    birthdate = LocalDate(2020, 1, 1),
                    race = "Labrador",
                    summary = "Animal de test"
            )
        }
    }
}
