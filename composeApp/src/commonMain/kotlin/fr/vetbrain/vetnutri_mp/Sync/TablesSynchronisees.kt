package fr.vetbrain.vetnutri_mp.Sync

/**
 * Version du schéma Room des tables SYNCHRONISÉES : celle que le serveur échange
 * (`server/src/Schema/RoomTables.php`, `ROOM_VERSION`). Les versions suivantes du schéma Room
 * n'ont ajouté que des tables locales (SYNC_*) : les lignes échangées et l'export du catalogue
 * gardent ce numéro tant qu'aucune table synchronisée ne change.
 */
const val SYNC_ROOM_SCHEMA_VERSION = 43

/** Lien d'appartenance d'une ligne à sa ligne parente : [colonne] de la table enfant → clé du parent. */
data class LienParent(val table: String, val colonne: String)

/**
 * Table synchronisée, telle que l'échange le serveur (`RoomTables::TABLES`).
 *
 * @property cle clé d'identité de la synchronisation (clé primaire Room, sauf ESPECES_ALIMENTS :
 *   clé naturelle (refAliment, espece), son `id` auto-incrémenté reste propre à l'appareil).
 * @property catalogue table du catalogue (ligne partagée, de groupe ou personnelle) ; sinon donnée
 *   d'un espace.
 * @property versionnee fiche versionnée (nouvelle version au lieu d'une modification en place).
 * @property parent lien d'appartenance (suppression en cascade, restauration).
 * @property memeUnite la ligne part dans le même lot que son parent (consultation et variables,
 *   ration et lignes, fiche et lignes enfants).
 */
data class TableSync(
        val nom: String,
        val rang: Int,
        val cle: List<String>,
        val catalogue: Boolean,
        val versionnee: Boolean = false,
        val parent: LienParent? = null,
        val memeUnite: Boolean = false,
        val colonnesIgnorees: Set<String> = emptySet()
)

/**
 * Description des 29 tables synchronisées, dans l'ordre topologique du serveur
 * (`RoomTables::ORDER`, parents avant enfants). Un test la compare au schéma Room exporté et au
 * fichier `RoomTables.php` du serveur.
 */
object TablesSynchronisees {

    private fun t(
            nom: String,
            cle: List<String>,
            catalogue: Boolean,
            versionnee: Boolean = false,
            parent: LienParent? = null,
            memeUnite: Boolean = false,
            colonnesIgnorees: Set<String> = emptySet()
    ) = { rang: Int -> TableSync(nom, rang, cle, catalogue, versionnee, parent, memeUnite, colonnesIgnorees) }

    private val definitions = listOf(
            t("ANIMALS", listOf("uuid"), false),
            t("CONSULTATIONS", listOf("uuid"), false, parent = LienParent("ANIMALS", "idAnim")),
            t("WEIGHT", listOf("uuid"), false, parent = LienParent("ANIMALS", "refAnimal"), memeUnite = true),
            t("RATIONS", listOf("uuid"), false, parent = LienParent("CONSULTATIONS", "idConsult")),
            t("RECETTES", listOf("uuid"), true),
            t("SUPPLEMENTAL_VARIABLES", listOf("idConsult", "variableKind"), false,
                    parent = LienParent("CONSULTATIONS", "idConsult"), memeUnite = true),
            t("FOOD", listOf("uuid"), true, versionnee = true),
            t("ALIMENTS", listOf("uuid"), false, parent = LienParent("RATIONS", "refRation"), memeUnite = true),
            t("ALIMENTS_RECETTES", listOf("uuid"), true, parent = LienParent("RECETTES", "refRecipe"), memeUnite = true),
            t("ESPECES_ALIMENTS", listOf("refAliment", "espece"), true,
                    parent = LienParent("FOOD", "refAliment"), memeUnite = true, colonnesIgnorees = setOf("id")),
            t("INDICATIONS_ALIMENTS", listOf("refAliment", "indication"), true,
                    parent = LienParent("FOOD", "refAliment"), memeUnite = true),
            t("NUTRIENT_VALUES", listOf("refAliment", "nutrientLabel"), true,
                    parent = LienParent("FOOD", "refAliment"), memeUnite = true),
            t("BIBLIO_REFS", listOf("uuid"), true, versionnee = true),
            t("ALIMENT_BIBLIO_REFS", listOf("alimentUuid", "biblioRefUuid"), true,
                    parent = LienParent("FOOD", "alimentUuid"), memeUnite = true),
            t("EQUATIONS", listOf("uuid"), true, versionnee = true),
            t("CONSULTATION_KEYWORDS", listOf("uuid"), true),
            t("REFERENCE_EV", listOf("uuid"), true, versionnee = true),
            t("REFERENCE_EV_EQUATIONS", listOf("referenceEvId", "equationType"), true,
                    parent = LienParent("REFERENCE_EV", "referenceEvId"), memeUnite = true),
            t("REFERENCE_EV_COEFFICIENTS", listOf("uuid"), true,
                    parent = LienParent("REFERENCE_EV", "referenceEvId"), memeUnite = true),
            t("REFERENCE_EV_NUTRIENTS", listOf("uuid"), true,
                    parent = LienParent("REFERENCE_EV", "referenceEvId"), memeUnite = true),
            t("EXAM_GRADING_RULES", listOf("examId", "exerciseId"), false),
            t("EXAM_GRADES", listOf("examId", "exerciseId", "studentId"), false),
            t("HTML_SECTIONS", listOf("id"), true),
            t("HTML_SECTION_LIBRARIES", listOf("id"), true),
            t("CUSTOM_NUTRIENTS", listOf("label"), true, versionnee = true),
            t("ENERGY_PER_SPECIES", listOf("refAliment", "espece"), true,
                    parent = LienParent("FOOD", "refAliment"), memeUnite = true),
            t("RATION_SUPPLEMENTAL_VARIABLES", listOf("idRation", "variableKind"), false,
                    parent = LienParent("RATIONS", "idRation"), memeUnite = true),
            t("MULTI_RATION_EXPLORATIONS", listOf("uuid"), false),
            t("WEIGHT_FORECAST_LOGS", listOf("uuid"), false)
    )

    /** Tables dans l'ordre topologique. */
    val tables: List<TableSync> = definitions.mapIndexed { i, f -> f(i) }

    private val parNom: Map<String, TableSync> = tables.associateBy { it.nom }

    /** Préfixe des tables locales, jamais synchronisées. */
    const val PREFIXE_TABLES_LOCALES = "SYNC_"

    /** Portées de SYNC_ROW_META. */
    const val PORTEE_ESPACE = "workspace"
    const val PORTEE_PARTAGEE = "shared"
    const val PORTEE_GROUPE = "group"

    /** Lignes d'un espace quitté (dissociation, changement d'espace) : jamais envoyées ailleurs. */
    const val PORTEE_ANCIEN_ESPACE = "former_workspace"

    /** Fiches de groupe d'un espace quitté. */
    const val PORTEE_ANCIEN_GROUPE = "former_group"

    fun estAncienne(portee: String?): Boolean = portee == PORTEE_ANCIEN_ESPACE || portee == PORTEE_ANCIEN_GROUPE

    fun table(nom: String): TableSync? = parNom[nom]

    fun requise(nom: String): TableSync = parNom[nom] ?: throw IllegalArgumentException("Table non synchronisée : $nom")

    fun estSynchronisee(nom: String): Boolean = nom in parNom

    /**
     * Table de la fiche racine d'une ligne du catalogue (FOOD pour NUTRIENT_VALUES…), ou la table
     * elle-même pour une racine. Null pour une table de données d'espace.
     */
    fun racineCatalogue(nom: String): TableSync? {
        val table = parNom[nom] ?: return null
        if (!table.catalogue) return null
        val parent = table.parent ?: return table
        return parNom[parent.table]
    }

    /** Tables enfants (lien d'appartenance) de [nom]. */
    fun enfants(nom: String): List<TableSync> = tables.filter { it.parent?.table == nom }

    /** Familles du catalogue : racine → tables enfants (FOOD → NUTRIENT_VALUES…). */
    val famillesCatalogue: Map<String, List<TableSync>> =
            tables.filter { it.catalogue && it.parent == null }.associate { r -> r.nom to enfants(r.nom) }
}
