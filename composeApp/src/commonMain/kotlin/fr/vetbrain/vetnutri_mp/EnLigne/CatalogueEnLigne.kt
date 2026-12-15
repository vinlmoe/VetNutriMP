package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.DataBase.AlimentBiblioRefEntity
import fr.vetbrain.vetnutri_mp.DataBase.AlimentRationEntity
import fr.vetbrain.vetnutri_mp.DataBase.AlimentRecetteEntity
import fr.vetbrain.vetnutri_mp.DataBase.AnimalEntity
import fr.vetbrain.vetnutri_mp.DataBase.BiblioRefEntity
import fr.vetbrain.vetnutri_mp.DataBase.ConsultationEntity
import fr.vetbrain.vetnutri_mp.DataBase.ConsultationKeywordEntity
import fr.vetbrain.vetnutri_mp.DataBase.CustomNutrientEntity
import fr.vetbrain.vetnutri_mp.DataBase.EnergyPerSpeciesEntity
import fr.vetbrain.vetnutri_mp.DataBase.EquationEntity
import fr.vetbrain.vetnutri_mp.DataBase.EspeceAlimentEntity
import fr.vetbrain.vetnutri_mp.DataBase.ExamGradeEntity
import fr.vetbrain.vetnutri_mp.DataBase.ExamGradingRuleEntity
import fr.vetbrain.vetnutri_mp.DataBase.FoodEntity
import fr.vetbrain.vetnutri_mp.DataBase.HtmlSectionEntity
import fr.vetbrain.vetnutri_mp.DataBase.HtmlSectionLibraryEntity
import fr.vetbrain.vetnutri_mp.DataBase.IndicationAlimentEntity
import fr.vetbrain.vetnutri_mp.DataBase.MultiRationExplorationEntity
import fr.vetbrain.vetnutri_mp.DataBase.NutrientValueEntity
import fr.vetbrain.vetnutri_mp.DataBase.RationEntity
import fr.vetbrain.vetnutri_mp.DataBase.RationSupplementalVariableEntity
import fr.vetbrain.vetnutri_mp.DataBase.RecetteEntity
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvCoefficientEntity
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvEntity
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvEquationEntity
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvNutrientEntity
import fr.vetbrain.vetnutri_mp.DataBase.SupplementalVariableEntity
import fr.vetbrain.vetnutri_mp.DataBase.WeightEntity
import fr.vetbrain.vetnutri_mp.DataBase.WeightForecastLogEntity
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.InfosServeur
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** Codecs des 29 tables synchronisées (entité Room ↔ ligne de l'API). */
object CodecsEnLigne {
    val ANIMALS = CodecLigne("ANIMALS", AnimalEntity.serializer())
    val CONSULTATIONS = CodecLigne("CONSULTATIONS", ConsultationEntity.serializer())
    val WEIGHT = CodecLigne("WEIGHT", WeightEntity.serializer())
    val RATIONS = CodecLigne("RATIONS", RationEntity.serializer())
    val RECETTES = CodecLigne("RECETTES", RecetteEntity.serializer())
    val SUPPLEMENTAL_VARIABLES = CodecLigne("SUPPLEMENTAL_VARIABLES", SupplementalVariableEntity.serializer())
    val FOOD = CodecLigne("FOOD", FoodEntity.serializer())
    val ALIMENTS = CodecLigne("ALIMENTS", AlimentRationEntity.serializer())
    val ALIMENTS_RECETTES = CodecLigne("ALIMENTS_RECETTES", AlimentRecetteEntity.serializer())
    val ESPECES_ALIMENTS = CodecLigne("ESPECES_ALIMENTS", EspeceAlimentEntity.serializer())
    val INDICATIONS_ALIMENTS = CodecLigne("INDICATIONS_ALIMENTS", IndicationAlimentEntity.serializer())
    val NUTRIENT_VALUES = CodecLigne("NUTRIENT_VALUES", NutrientValueEntity.serializer())
    val BIBLIO_REFS = CodecLigne("BIBLIO_REFS", BiblioRefEntity.serializer())
    val ALIMENT_BIBLIO_REFS = CodecLigne("ALIMENT_BIBLIO_REFS", AlimentBiblioRefEntity.serializer())
    val EQUATIONS = CodecLigne("EQUATIONS", EquationEntity.serializer())
    val CONSULTATION_KEYWORDS = CodecLigne("CONSULTATION_KEYWORDS", ConsultationKeywordEntity.serializer())
    val REFERENCE_EV = CodecLigne("REFERENCE_EV", ReferenceEvEntity.serializer())
    val REFERENCE_EV_EQUATIONS = CodecLigne("REFERENCE_EV_EQUATIONS", ReferenceEvEquationEntity.serializer())
    val REFERENCE_EV_COEFFICIENTS = CodecLigne("REFERENCE_EV_COEFFICIENTS", ReferenceEvCoefficientEntity.serializer())
    val REFERENCE_EV_NUTRIENTS = CodecLigne("REFERENCE_EV_NUTRIENTS", ReferenceEvNutrientEntity.serializer())
    val EXAM_GRADING_RULES = CodecLigne("EXAM_GRADING_RULES", ExamGradingRuleEntity.serializer())
    val EXAM_GRADES = CodecLigne("EXAM_GRADES", ExamGradeEntity.serializer())
    val HTML_SECTIONS = CodecLigne("HTML_SECTIONS", HtmlSectionEntity.serializer())
    val HTML_SECTION_LIBRARIES = CodecLigne("HTML_SECTION_LIBRARIES", HtmlSectionLibraryEntity.serializer())
    val CUSTOM_NUTRIENTS = CodecLigne("CUSTOM_NUTRIENTS", CustomNutrientEntity.serializer())
    val ENERGY_PER_SPECIES = CodecLigne("ENERGY_PER_SPECIES", EnergyPerSpeciesEntity.serializer())
    val RATION_SUPPLEMENTAL_VARIABLES = CodecLigne("RATION_SUPPLEMENTAL_VARIABLES", RationSupplementalVariableEntity.serializer())
    val MULTI_RATION_EXPLORATIONS = CodecLigne("MULTI_RATION_EXPLORATIONS", MultiRationExplorationEntity.serializer())
    val WEIGHT_FORECAST_LOGS = CodecLigne("WEIGHT_FORECAST_LOGS", WeightForecastLogEntity.serializer())

    val tous: List<CodecLigne<*>> = listOf(
            ANIMALS, CONSULTATIONS, WEIGHT, RATIONS, RECETTES, SUPPLEMENTAL_VARIABLES, FOOD, ALIMENTS,
            ALIMENTS_RECETTES, ESPECES_ALIMENTS, INDICATIONS_ALIMENTS, NUTRIENT_VALUES, BIBLIO_REFS,
            ALIMENT_BIBLIO_REFS, EQUATIONS, CONSULTATION_KEYWORDS, REFERENCE_EV, REFERENCE_EV_EQUATIONS,
            REFERENCE_EV_COEFFICIENTS, REFERENCE_EV_NUTRIENTS, EXAM_GRADING_RULES, EXAM_GRADES, HTML_SECTIONS,
            HTML_SECTION_LIBRARIES, CUSTOM_NUTRIENTS, ENERGY_PER_SPECIES, RATION_SUPPLEMENTAL_VARIABLES,
            MULTI_RATION_EXPLORATIONS, WEIGHT_FORECAST_LOGS
    )

    private val parTable = tous.associateBy { it.table }

    fun de(table: String): CodecLigne<*> = parTable[table] ?: throw IllegalArgumentException("Table sans codec : $table")
}

/** Lignes d'une table de la base partagée : par clé, et par fiche parente pour une table enfant. */
class TableCatalogue<E : Any>(val parCle: Map<String, E>, val parParent: Map<String, List<E>>)

/**
 * Valeurs nutritionnelles de la base partagée (la plus grande table : 500 000 lignes, 45 Mo de
 * texte) en index compact : libellés partagés, et par aliment un tableau d'indices de libellés et
 * un tableau de valeurs. Les entités ne sont construites qu'à la lecture d'un aliment.
 */
class ValeursNutritivesCompactes private constructor(
        val libelles: Array<String>,
        private val parAliment: Map<String, Pair<IntArray, DoubleArray>>
) {
    val taille: Int get() = parAliment.values.sumOf { it.first.size }

    fun pour(aliment: String): List<NutrientValueEntity> {
        val (indices, valeurs) = parAliment[aliment] ?: return emptyList()
        return List(indices.size) { i -> NutrientValueEntity(aliment, libelles[indices[i]], valeurs[i]) }
    }

    fun contient(aliment: String): Boolean = aliment in parAliment

    /** Construction ligne à ligne ; lignes regroupées par aliment à la fin. */
    class Constructeur {
        private val libelles = LinkedHashMap<String, Int>()
        private val aliments = LinkedHashMap<String, Int>()
        private var refs = IntArray(1 shl 16)
        private var labels = IntArray(1 shl 16)
        private var valeurs = DoubleArray(1 shl 16)
        private var n = 0

        fun ajouter(aliment: String, libelle: String, valeur: Double) {
            if (n == refs.size) {
                refs = refs.copyOf(n * 2)
                labels = labels.copyOf(n * 2)
                valeurs = valeurs.copyOf(n * 2)
            }
            refs[n] = aliments.getOrPut(aliment) { aliments.size }
            labels[n] = libelles.getOrPut(libelle) { libelles.size }
            valeurs[n] = valeur
            n++
        }

        /** Ligne de l'instantané : lecture directe des trois colonnes, JSON complet en dernier recours. */
        fun ajouterLigne(ligne: String) {
            val a = texteApres(ligne, "\"refAliment\":")
            val l = texteApres(ligne, "\"nutrientLabel\":")
            val v = nombreApres(ligne, "\"value\":")
            if (a != null && l != null && v != null) {
                ajouter(a, l, v)
                return
            }
            try {
                val o = json.parseToJsonElement(ligne).jsonObject
                val aliment = (o["refAliment"] as? JsonPrimitive)?.contentOrNull ?: return
                val libelle = (o["nutrientLabel"] as? JsonPrimitive)?.contentOrNull ?: return
                val valeur = (o["value"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0
                ajouter(aliment, libelle, valeur)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.d("ValeursNutritivesCompactes", "Ligne illisible : ${e.message}")
            }
        }

        private fun texteApres(ligne: String, cle: String): String? {
            val i = ligne.indexOf(cle)
            if (i < 0) return null
            var d = i + cle.length
            while (d < ligne.length && ligne[d] == ' ') d++
            if (d >= ligne.length || ligne[d] != '"') return null
            val f = ligne.indexOf('"', d + 1)
            if (f < 0) return null
            val t = ligne.substring(d + 1, f)
            return if ('\\' in t) null else t
        }

        private fun nombreApres(ligne: String, cle: String): Double? {
            val i = ligne.indexOf(cle)
            if (i < 0) return null
            var d = i + cle.length
            while (d < ligne.length && ligne[d] == ' ') d++
            var f = d
            while (f < ligne.length && ligne[f] != ',' && ligne[f] != '}') f++
            val t = ligne.substring(d, f).trim()
            return if (t == "null") 0.0 else t.toDoubleOrNull()
        }

        fun construire(): ValeursNutritivesCompactes {
            val nb = aliments.size
            val compte = IntArray(nb)
            for (i in 0 until n) compte[refs[i]]++
            val indices = Array(nb) { IntArray(compte[it]) }
            val vals = Array(nb) { DoubleArray(compte[it]) }
            val pos = IntArray(nb)
            for (i in 0 until n) {
                val r = refs[i]
                indices[r][pos[r]] = labels[i]
                vals[r][pos[r]] = valeurs[i]
                pos[r]++
            }
            val parAliment = HashMap<String, Pair<IntArray, DoubleArray>>(nb * 2)
            for ((nom, idx) in aliments) parAliment[nom] = indices[idx] to vals[idx]
            val tableLibelles = Array(libelles.size) { "" }
            for ((nom, idx) in libelles) tableLibelles[idx] = nom
            return ValeursNutritivesCompactes(tableLibelles, parAliment)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        val VIDE: ValeursNutritivesCompactes = Constructeur().construire()
    }
}

/**
 * Lecture à la demande des valeurs nutritionnelles de la base partagée (version web) : l'instantané
 * allégé ne les contient pas, la page lit celles des aliments ouverts ou cités par une ration, et
 * la colonne d'un nutriment pour trier ou filtrer une liste.
 */
interface SourceValeursNutritives {
    /** Valeurs (libellé, valeur) des aliments partagés demandés ; un aliment sans valeur est absent. */
    suspend fun pourAliments(aliments: List<String>): Map<String, List<Pair<String, Double>>>

    /** Valeur de [libelle] pour chaque aliment partagé qui l'a. */
    suspend fun pourLibelle(libelle: String): Map<String, Double>
}

/**
 * Valeurs nutritionnelles de la base partagée vues par [BaseEnLigne] : index complet lu dans
 * l'instantané ([compactes]), ou, avec l'instantané allégé, lecture à la demande par [distante],
 * gardée en mémoire par aliment et par libellé pour la durée de la page (la base partagée ne
 * change pas pendant ce temps : elle n'est relue qu'au rechargement de la page).
 */
class ValeursNutritivesPartagees(
        private val compactes: ValeursNutritivesCompactes,
        private val distante: SourceValeursNutritives?,
        libellesConnus: List<String>,
        private val estPartage: (String) -> Boolean
) {
    val libelles: List<String> = if (distante == null) compactes.libelles.asList() else libellesConnus

    /** Vrai quand les valeurs se lisent à la demande. */
    val aLaDemande: Boolean get() = distante != null

    private val verrou = Mutex()
    private val parAliment = HashMap<String, List<NutrientValueEntity>>()
    private val parLibelle = HashMap<String, Map<String, Double>>()

    /** Valeurs de l'aliment [aliment] (vide s'il n'est pas de la base partagée). */
    suspend fun pour(aliment: String): List<NutrientValueEntity> = pourAliments(listOf(aliment))[aliment].orEmpty()

    /** Valeurs de plusieurs aliments, en un seul appel par lot de [LOT] aliments encore inconnus. */
    suspend fun pourAliments(aliments: Collection<String>): Map<String, List<NutrientValueEntity>> {
        if (distante == null) return aliments.distinct().associateWith { compactes.pour(it) }
        val demandes = aliments.distinct().filter(estPartage)
        if (demandes.isEmpty()) return emptyMap()
        return verrou.withLock {
            val manquants = demandes.filter { it !in parAliment }
            for (lot in manquants.chunked(LOT)) {
                val recus = withContext(AppDispatchers.IO) { distante.pourAliments(lot) }
                for (id in lot) {
                    parAliment[id] = recus[id].orEmpty().map { (libelle, valeur) -> NutrientValueEntity(id, libelle, valeur) }
                }
            }
            demandes.associateWith { parAliment[it].orEmpty() }
        }
    }

    /**
     * Valeurs du nutriment [libelle] pour [aliments]. Longue liste : la colonne entière du
     * nutriment, en un appel, plutôt que toutes les valeurs de chaque aliment.
     */
    suspend fun pourLibelle(aliments: Collection<String>, libelle: String): List<NutrientValueEntity> {
        if (distante == null || aliments.size <= SEUIL_COLONNE) {
            return pourAliments(aliments).values.flatMap { l -> l.filter { it.nutrientLabel == libelle } }
        }
        val colonne = verrou.withLock {
            parLibelle[libelle] ?: withContext(AppDispatchers.IO) { distante.pourLibelle(libelle) }.also { parLibelle[libelle] = it }
        }
        return aliments.distinct().mapNotNull { id -> colonne[id]?.let { NutrientValueEntity(id, libelle, it) } }
    }

    companion object {
        /** Aliments par appel (limite du serveur : 1000). */
        const val LOT = 500

        /** Au-delà de ce nombre d'aliments, un nutriment se lit par colonne. */
        const val SEUIL_COLONNE = 40
    }
}

/** Mesures du dernier chargement de l'instantané (journal et rapport de la version web). */
data class MesureCatalogue(val millisecondes: Long, val lignes: Int, val valeursNutritives: Int)

/**
 * Base partagée en lecture seule pour la version web : l'instantané est parcouru une seule fois,
 * table par table, à la première lecture ; chaque table devient des entités Room indexées par clé
 * et par fiche parente ([TableCatalogue]), les valeurs nutritionnelles un index compact
 * ([ValeursNutritivesCompactes]) ; le texte est ensuite libéré ([SourceInstantane.liberer]).
 * Les colonnes serveur des fiches versionnées (`_server` : version, dépréciée, remplacée par)
 * sont gardées pour le bandeau des fiches et les remplacements.
 */
class CatalogueEnLigne(
        private val valeursDistantes: SourceValeursNutritives? = null,
        /** Version publiée de la base partagée (null : inconnue) ; sert à savoir quand relire. */
        private val versionPubliee: (suspend () -> Int?)? = null,
        private val source: suspend () -> SourceInstantane
) {

    class Contenu(
            val tables: Map<String, TableCatalogue<*>>,
            val valeurs: ValeursNutritivesPartagees,
            val serveur: Map<String, Map<String, InfosServeur>>
    ) {
        @Suppress("UNCHECKED_CAST")
        fun <E : Any> table(codec: CodecLigne<E>): TableCatalogue<E>? = tables[codec.table] as TableCatalogue<E>?

        fun contient(table: String, cle: String): Boolean = tables[table]?.parCle?.containsKey(cle) == true

        companion object {
            val VIDE = Contenu(emptyMap(), ValeursNutritivesPartagees(ValeursNutritivesCompactes.VIDE, null, emptyList()) { false }, emptyMap())
        }
    }

    private val verrou = Mutex()
    private var contenu: Contenu? = null

    /** Dernier chargement (null avant le premier). */
    var mesure: MesureCatalogue? = null
        private set

    /**
     * Contenu de la base partagée (chargé à la première demande). Instantané non publié (404) :
     * vide. Session absente ou réseau coupé : vide pour cette fois, relu à la demande suivante.
     */
    suspend fun contenu(): Contenu = contenu ?: verrou.withLock {
        contenu ?: withContext(AppDispatchers.IO) { charger() }
    }

    /** Version publiée connue juste avant le dernier chargement réussi. */
    private var versionLue: Int? = null

    /**
     * Relit la base partagée si le serveur en a publié une nouvelle version depuis le chargement
     * (révision acceptée, import) ; vrai si le contenu a changé. Sans chargement préalable, ou si
     * la version ne se lit pas, rien n'est fait ; une lecture qui échoue garde l'ancien contenu.
     */
    suspend fun actualiser(): Boolean {
        val lire = versionPubliee ?: return false
        if (contenu == null) return false
        val publiee = try {
            withContext(AppDispatchers.IO) { lire() }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("CatalogueEnLigne", "Version de la base partagée illisible : ${e.message}")
            null
        } ?: return false
        if (publiee == versionLue) return false
        return verrou.withLock {
            val avant = contenu
            withContext(AppDispatchers.IO) { charger(publiee) }
            contenu !== avant
        }
    }

    private suspend fun charger(versionConnue: Int? = null): Contenu {
        val debut = TimeSource.Monotonic.markNow()
        val version = versionConnue ?: try {
            versionPubliee?.invoke()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            null
        }
        val s = try {
            source()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("CatalogueEnLigne", "Instantané de la base partagée indisponible : ${e.message}")
            if (e is ApiException && e.status == 404) contenu = Contenu.VIDE
            return Contenu.VIDE
        }
        val json = Json { ignoreUnknownKeys = true }
        val tables = LinkedHashMap<String, TableCatalogue<*>>()
        val serveur = LinkedHashMap<String, Map<String, InfosServeur>>()
        var lignes = 0
        val valeurs = ValeursNutritivesCompactes.Constructeur()
        val idsAliments = HashSet<String>()
        for (definition in TablesSynchronisees.tables.filter { it.catalogue }) {
            if (definition.nom == "NUTRIENT_VALUES") {
                s.parcourir(definition.nom) { valeurs.ajouterLigne(it); lignes++ }
                continue
            }
            @Suppress("UNCHECKED_CAST")
            val codec = CodecsEnLigne.de(definition.nom) as CodecLigne<Any>
            val parCle = LinkedHashMap<String, Any>()
            val parParent = HashMap<String, MutableList<Any>>()
            val infos = HashMap<String, InfosServeur>()
            s.parcourir(definition.nom) { texte ->
                try {
                    val brute = json.parseToJsonElement(texte).jsonObject
                    val row = JsonObject(brute - "_server")
                    val entite = codec.entite(row)
                    val cle = MagasinEnLigne.cleDeLigne(definition.nom, row)
                    parCle[cle] = entite
                    if (definition.nom == "FOOD") {
                        (row[definition.cle.first()] as? JsonPrimitive)?.contentOrNull?.let { idsAliments += it }
                    }
                    definition.parent?.let { p ->
                        (row[p.colonne] as? JsonPrimitive)?.contentOrNull?.let { parParent.getOrPut(it) { mutableListOf() } += entite }
                    }
                    (brute["_server"] as? JsonObject)?.let { srv ->
                        val id = (row[definition.cle.first()] as? JsonPrimitive)?.contentOrNull
                        if (id != null) infos[id] = InfosServeur(
                                version = (srv["version"] as? JsonPrimitive)?.intOrNull,
                                deprecated = (srv["deprecated"] as? JsonPrimitive)?.booleanOrNull,
                                remplacePar = (srv["remplacePar"] as? JsonPrimitive)?.contentOrNull
                        )
                    }
                    lignes++
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.d("CatalogueEnLigne", "Ligne ${definition.nom} illisible : ${e.message}")
                }
            }
            tables[definition.nom] = TableCatalogue(parCle, parParent)
            if (infos.isNotEmpty()) serveur[definition.nom] = infos
        }
        // Instantané allégé : pas de valeurs nutritionnelles, lues à la demande (libellés fournis).
        val libelles = s.libellesNutritifs()
        s.liberer()
        val compactes = valeurs.construire()
        val partagees = ValeursNutritivesPartagees(
                compactes,
                valeursDistantes.takeIf { libelles != null },
                libelles.orEmpty()
        ) { it in idsAliments }
        mesure = MesureCatalogue(debut.elapsedNow().inWholeMilliseconds, lignes, compactes.taille)
        AppLog.d("CatalogueEnLigne", "Base partagée chargée : $mesure (valeurs à la demande : ${partagees.aLaDemande})")
        return Contenu(tables, partagees, serveur).also {
            contenu = it
            versionLue = version
        }
    }
}
