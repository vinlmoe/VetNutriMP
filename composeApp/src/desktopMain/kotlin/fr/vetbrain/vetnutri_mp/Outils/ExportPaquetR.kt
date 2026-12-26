package fr.vetbrain.vetnutri_mp.Outils

import androidx.room.Room
import androidx.room.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.CalculMetabolique
import fr.vetbrain.vetnutri_mp.Data.ConformiteResult
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.EquationSource
import fr.vetbrain.vetnutri_mp.Data.Labelable
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.RationAnalysisCalculations
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.ValeurNutritionnelle
import fr.vetbrain.vetnutri_mp.Data.VariablesEtape
import fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRationAvecEquations
import fr.vetbrain.vetnutri_mp.Data.calculerBesoinAbsolu
import fr.vetbrain.vetnutri_mp.Data.calculerConformite
import fr.vetbrain.vetnutri_mp.Data.calculerContributionsIngredients
import fr.vetbrain.vetnutri_mp.Data.calculerPositionsReferences
import fr.vetbrain.vetnutri_mp.Data.determinerCategorieNutriment
import fr.vetbrain.vetnutri_mp.Data.estNutrimentAnalysisRatio
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Data.obtenirTitreCategorie
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.LecteurLignesRoom
import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.FoodKind
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientOther
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.Sex
import fr.vetbrain.vetnutri_mp.Enumer.StadePhysio
import fr.vetbrain.vetnutri_mp.Enumer.UnitReqEnum
import fr.vetbrain.vetnutri_mp.Enumer.VariableKind
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.RoomRepositories
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.EquationEvaluator
import fr.vetbrain.vetnutri_mp.Utils.ExpressionMathematique
import fr.vetbrain.vetnutri_mp.View.nomVariable
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream

/**
 * Données de référence du paquet R `vetnutriR`, qui lit la base locale et refait l'analyse de
 * ration en R :
 *
 * - `dictionnaires/` : nutriments, espèces, sexes… tels que l'application les définit et les nomme ;
 * - `exemple/base.sql` : base fictive ([ExemplePaquetR]) écrite par les dépôts de l'application ;
 * - `exemple/attendu_*.csv` : résultats de l'application sur cette base. Les tests du paquet
 *   exigent les mêmes nombres : le calcul en R ne peut pas s'écarter de celui de l'application.
 *
 * Sortie déterministe ; `ExportPaquetRTest` échoue si les fichiers du dépôt ne sont plus ceux que
 * produit le code (tâche `:composeApp:exportPaquetR` pour les refaire).
 */
object ExportPaquetR {

    /** Tables lues par le paquet, dans l'ordre d'écriture. */
    val TABLES = listOf(
        "ANIMALS", "CONSULTATIONS", "WEIGHT", "RATIONS", "ALIMENTS", "SUPPLEMENTAL_VARIABLES",
        "RATION_SUPPLEMENTAL_VARIABLES", "CONSULTATION_KEYWORDS", "FOOD", "NUTRIENT_VALUES", "ENERGY_PER_SPECIES",
        "CUSTOM_NUTRIENTS", "BIBLIO_REFS", "EQUATIONS", "REFERENCE_EV", "REFERENCE_EV_EQUATIONS",
        "REFERENCE_EV_COEFFICIENTS", "REFERENCE_EV_NUTRIENTS"
    )

    /** Nutriments dont la part de chaque aliment est vérifiée. */
    private val CONTRIBUTIONS: List<Nutrient> = listOf(
        NutrientMain.ENERGIE, NutrientMain.PROTEINE, NutrientMain.LIPIDE, NutrientMain.ENA, NutrientMacro.CAL,
        NutrientVitam.VITD, AAEnum.LYSINE
    )

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** Écrit tous les fichiers dans [dossier] ; [source] est le JSON d'initialisation. */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun export(source: File, dossier: File): List<File> {
        val init = withContext(AppDispatchers.IO) {
            source.inputStream().buffered().use { json.decodeFromStream(ApiEnvelope.serializer(), it) }
        }
        val fichiers = LinkedHashMap<String, String>()
        dictionnaires(fichiers)
        val database = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(AppDispatchers.IO)
            .build()
        try {
            val depots = RoomRepositories(database)
            remplir(depots, init)
            fichiers["exemple/base.sql"] = scriptSql(database)
            resultats(depots, fichiers)
        } finally {
            database.close()
        }
        return withContext(AppDispatchers.IO) {
            fichiers.map { (nom, contenu) ->
                File(dossier, nom).also { it.parentFile.mkdirs(); it.writeText(contenu, Charsets.UTF_8) }
            }
        }
    }

    // ---- Dictionnaires -------------------------------------------------------------------------

    private fun nutriments(): List<Nutrient> =
        NutrientMain.entries + NutrientMacro.entries + NutrientMin.entries + NutrientVitam.entries +
            NutrientLipid.entries + AAEnum.entries + NutrientAnalysis.entries + NutrientOther.entries

    /** Évalue [bloc] en français et en anglais ; laisse l'application en français. */
    private fun <T> deuxLangues(bloc: () -> T): Pair<T, T> {
        LocalizationManager.initialize("en")
        val en = bloc()
        LocalizationManager.initialize("fr")
        return bloc() to en
    }

    private fun <T> noms(valeurs: List<T>, nom: (T) -> String): List<Pair<String, String>> {
        val (fr, en) = deuxLangues { valeurs.map(nom) }
        return fr.zip(en)
    }

    private fun dictionnaires(fichiers: MutableMap<String, String>) {
        val tous = nutriments()
        val nomsNutriments = noms(tous) { nomTraduitNutriment(it) }
        fichiers["dictionnaires/nutriments.csv"] = csv(
            listOf("etiquette", "alias", "nom_fr", "nom_en", "unite", "categorie", "rapport", "acide_amine", "variable"),
            tous.mapIndexed { i, n ->
                listOf(
                    n.label,
                    (n as? NutrientVitam)?.altLabels.orEmpty().joinToString(" "),
                    nomsNutriments[i].first, nomsNutriments[i].second,
                    n.ue.displayName.ifBlank { n.unite },
                    determinerCategorieNutriment(n.label, n),
                    estNutrimentAnalysisRatio(n), n is AAEnum,
                    // Nutriments fournis comme variables aux équations par EquationEvaluator
                    n is NutrientMain || n is NutrientLipid || n is NutrientVitam || n is NutrientMacro || n is NutrientMin
                )
            }
        )
        val categories = tous.map { determinerCategorieNutriment(it.label, it) }.distinct()
        val nomsCategories = noms(categories) { obtenirTitreCategorie(it) }
        fichiers["dictionnaires/categories.csv"] = csv(
            listOf("code", "nom_fr", "nom_en"),
            categories.mapIndexed { i, c -> listOf(c, nomsCategories[i].first, nomsCategories[i].second) }
        )
        enumeration(fichiers, "especes", Espece.entries, "etiquette", "id") { listOf(it.label, it.id) }
        enumeration(fichiers, "sexes", Sex.entries, "id") { listOf(it.id) }
        enumeration(fichiers, "types_aliment", FoodKind.entries, "rang") { listOf(it.ordinal) }
        enumeration(fichiers, "stades", StadePhysio.entries) { emptyList() }
        enumeration(fichiers, "unites_besoin", UnitReqEnum.entries, "id") { listOf(it.id) }
        enumeration(fichiers, "niveaux", Reflevel.entries) { emptyList() }
        enumeration(fichiers, "variables", VariableKind.entries, "id", "variable", nom = ::nomVariable) {
            listOf(it.uuid, it.label)
        }
    }

    private fun <E> enumeration(
        fichiers: MutableMap<String, String>, fichier: String, entrees: List<E>, vararg colonnes: String,
        nom: (E) -> String = { it.translateEnum() }, valeurs: (E) -> List<Any?>
    ) where E : Enum<E>, E : Labelable {
        val noms = noms(entrees, nom)
        fichiers["dictionnaires/$fichier.csv"] = csv(
            listOf("code", *colonnes, "nom_fr", "nom_en"),
            entrees.mapIndexed { i, e -> listOf(e.name) + valeurs(e) + listOf(noms[i].first, noms[i].second) }
        )
    }

    // ---- Base d'exemple ------------------------------------------------------------------------

    private suspend fun remplir(depots: RoomRepositories, init: ApiEnvelope) {
        val references = init.references.filter { it.uuid in ExemplePaquetR.REFERENCES }
        check(references.size == ExemplePaquetR.REFERENCES.size) { "Référentiel d'exemple absent du catalogue" }
        val aliments = init.foods.filter { it.uuid in ExemplePaquetR.ALIMENTS_DU_CATALOGUE }
        check(aliments.size == ExemplePaquetR.ALIMENTS_DU_CATALOGUE.size) { "Aliment d'exemple absent du catalogue" }
        depots.exportImportRepository.importAll(
            ApiEnvelope(
                version = init.version, generatedAtEpochMs = 0, animals = emptyList(), foods = aliments,
                equations = init.equations, biblioRefs = init.biblioRefs, references = references
            )
        ).requireComplete()
        ExemplePaquetR.aliments().forEach { depots.foodRepository.insertFood(it) }
        ExemplePaquetR.motsCles.forEach { depots.consultationRepository.saveKeyword(it) }
        ExemplePaquetR.animaux().forEach { depots.animalRepository.saveAnimal(it) }
        ExemplePaquetR.consultations().forEach { depots.consultationRepository.saveConsultation(it) }
    }

    /** Une instruction par ligne : les sauts de ligne des textes deviennent `char(10)`. */
    private suspend fun scriptSql(database: AppDatabase): String {
        val lecteur = LecteurLignesRoom(database)
        val creations = withContext(AppDispatchers.IO) {
            database.useReaderConnection { c ->
                c.usePrepared("SELECT name, sql FROM sqlite_master WHERE type = 'table'") { s ->
                    buildMap { while (s.step()) put(s.getText(0), s.getText(1)) }
                }
            }
        }
        val version = withContext(AppDispatchers.IO) {
            database.useReaderConnection { c -> c.usePrepared("PRAGMA user_version") { s -> s.step(); s.getLong(0) } }
        }
        return buildString {
            appendLine("PRAGMA user_version = $version;")
            TABLES.forEach { appendLine(creations.getValue(it).replace('\n', ' ') + ";") }
            TABLES.forEach { table ->
                lecteur.forEachRow(table) { ligne ->
                    append("INSERT INTO `").append(table).append("` VALUES (")
                    append(ligne.values.joinToString(", ") { litteralSql(it) })
                    appendLine(");")
                }
            }
        }
    }

    private fun litteralSql(valeur: Any?): String = when (valeur) {
        null -> "NULL"
        is String -> "'" + valeur.replace("'", "''").replace("\r", "").replace("\n", "'||char(10)||'") + "'"
        else -> valeur.toString()
    }

    // ---- Résultats de l'application ------------------------------------------------------------

    private suspend fun resultats(depots: RoomRepositories, fichiers: MutableMap<String, String>) {
        val equations: EquationSource = depots.equationRepository
        val bilans = mutableListOf<List<Any?>>()
        val valeurs = mutableListOf<List<Any?>>()
        val contributions = mutableListOf<List<Any?>>()
        val animaux = ExemplePaquetR.animaux().filter { it.typesTroupeau == null }.map { it.uuid }
        for (animal in animaux) {
            val consultations = depots.consultationRepository.getConsultationsForAnimal(animal).sortedBy { it.uuid }
            for (resume in consultations) {
                // Relue en entier : rations, aliments et leurs valeurs, comme à l'ouverture de l'analyse
                val consultation = depots.consultationRepository.getConsultationById(resume.uuid)!!
                val generale = consultation.referenceGeneraleId?.let { depots.referenceRepository.getReferenceEvById(it) }
                val maladies = consultation.referencesMaladies.mapNotNull { depots.referenceRepository.getReferenceEvById(it) }
                val reference = generale ?: maladies.firstOrNull() ?: continue
                for (ration in consultation.rations.sortedBy { it.uuid }) {
                    val complete = ration.copy(
                        alimentMutableList = ration.alimentMutableList.sortedBy { it.uuid }.map {
                            it.copy(aliment = it.aliment ?: depots.foodRepository.getFood(it.refAlimUnif!!))
                        }.toMutableList()
                    )
                    val analyse = analyser(consultation, complete, reference, maladies, equations)
                    bilans.add(listOf(consultation.uuid, ration.uuid, reference.uuid) + analyse.bilan)
                    valeurs.addAll(analyse.nutriments)
                    for (n in CONTRIBUTIONS) {
                        calculerContributionsIngredients(complete, n, reference, equations).forEach {
                            contributions.add(listOf(ration.uuid, n.label, complete.alimentMutableList[it.index].refAlimUnif, it.contribution))
                        }
                    }
                }
            }
        }
        fichiers["exemple/attendu_bilans.csv"] = csv(
            listOf(
                "consultation", "ration", "reference", "poids", "poids_metabolique", "bee", "k", "besoin_apres_k",
                "energie_additionnelle", "besoin_total", "apport", "couverture"
            ), bilans
        )
        fichiers["exemple/attendu_nutriments.csv"] = csv(
            listOf(
                "ration", "etiquette", "valeur", "complet", "statut", "critique", "min", "optimin", "optimax", "max",
                "maladie_min", "maladie_max", "pct_bas", "niveau_bas", "pct_haut", "niveau_haut"
            ), valeurs
        )
        fichiers["exemple/attendu_contributions.csv"] =
            csv(listOf("ration", "etiquette", "aliment", "contribution"), contributions)
        fichiers["exemple/attendu_equations.csv"] = csv(
            listOf("expression", "variables", "resultat"),
            ExemplePaquetR.expressions.map { (expression, variables) ->
                listOf(
                    expression, variables.entries.joinToString(" ") { "${it.key}=${it.value}" },
                    ExpressionMathematique.evaluer(expression, variables)
                )
            }
        )
    }

    private class Analyse(val bilan: List<Any?>, val nutriments: List<List<Any?>>)

    /** Même enchaînement que l'écran d'analyse et que `BilanPlanEvolutif`. */
    private suspend fun analyser(
        consultation: ConsultationEv, ration: Ration, reference: ReferenceEv, maladies: List<ReferenceEv>,
        equations: EquationSource
    ): Analyse {
        val vue = VariablesEtape.consultationPourEtape(consultation, ration)
        val poids = vue.effectiveWeight
        val mw = poids?.let { CalculMetabolique.poidsMetabolique(it, reference, vue.suppVarp) }
        val bee = poids?.let { CalculMetabolique.besoinEnergetiqueStandard(it, reference, vue.suppVarp) }
        val k = RationAnalysisCalculations.calculerCoefficientGlobal(vue)
        val apresK = RationAnalysisCalculations.calculerBesoinApresK(bee, k)
        val additionnelle = if (poids != null && bee != null && apresK != null && mw != null) {
            EquationEvaluator.calculerEnergieAdditionnelle(
                referencesMaladies = maladies, poidsCorps = poids, besoinEnergetiqueApresK = apresK,
                besoinEnergetiqueStandard = bee, poidsMetabolique = mw, variablesSupp = vue.suppVarp, ration = ration,
                referenceEv = reference, equationRepository = equations
            )
        } else 0.0
        val total = RationAnalysisCalculations.calculerBesoinTotal(apresK, additionnelle)
        val apport = EquationEvaluator.calculerApportEnergetiqueRation(ration, equations, reference)
        val bilan = listOf(
            poids, mw, bee, k, apresK, additionnelle, total, apport,
            RationAnalysisCalculations.calculerPourcentageCouverture(apport, total)
        )

        val valeurs = analyserValeursNutritionnellesRationAvecEquations(ration, equations, reference)
        val (basses, hautes) = calculerPositionsReferences(valeurs.values, reference, bee, poids, mw, maladies)
        val lignes = (nutriments().map { it.label } + "GLUCOSAMINE").mapNotNull { etiquette ->
            val v = valeurs[etiquette] ?: return@mapNotNull null
            val conformite = calculerConformite(v, reference, bee, poids, mw, maladies, total)
            fun seuil(r: ReferenceEv, niveau: Reflevel): Double? {
                if (!r.contientNutriment(v.nutriment, niveau)) return null
                val quantite = r.obtenirNutriment(v.nutriment, niveau)
                return if (estNutrimentAnalysisRatio(v.nutriment)) quantite
                else calculerBesoinAbsolu(quantite, UnitReqEnum.getById(r.obtenirUniteNutriment(v.nutriment, niveau)), bee, poids, mw)
            }
            val seuils = listOf(Reflevel.MIN, Reflevel.OPTIMIN, Reflevel.OPTIMAX, Reflevel.MAX).map { seuil(reference, it) }
            val seuilsMaladies = listOf(
                maladies.mapNotNull { seuil(it, Reflevel.MIN) }.maxOrNull(),
                maladies.mapNotNull { seuil(it, Reflevel.MAX) }.minOrNull()
            )
            if (v.valeur == 0.0 && !v.complete && (seuils + seuilsMaladies).all { it == null }) return@mapNotNull null
            ligne(ration, v, conformite, seuils + seuilsMaladies) + listOf(
                basses[etiquette]?.pourcentage, basses[etiquette]?.niveau?.name,
                hautes[etiquette]?.pourcentage, hautes[etiquette]?.niveau?.name
            )
        }
        return Analyse(bilan, lignes)
    }

    private fun ligne(ration: Ration, v: ValeurNutritionnelle, c: ConformiteResult?, seuils: List<Double?>): List<Any?> =
        listOf(ration.uuid, v.nutriment.label, v.valeur, v.complete, c?.status?.name, c?.isCritical) + seuils

    // ---- CSV -----------------------------------------------------------------------------------

    /**
     * Fichier relu par les tests et par le paquet, jamais ouvert dans un tableur : les textes ne
     * sont pas neutralisés comme par `Utils/Csv` (une expression commence souvent par « - »).
     * Absent = cellule vide ; nombres avec un point et tous leurs chiffres.
     */
    private fun csv(entete: List<String>, lignes: List<List<Any?>>): String = buildString {
        appendLine(entete.joinToString(","))
        lignes.forEach { ligne ->
            check(ligne.size == entete.size) { "Ligne de ${ligne.size} cellules pour ${entete.size} colonnes : $ligne" }
            appendLine(ligne.joinToString(",") { cellule(it) })
        }
    }

    private fun cellule(valeur: Any?): String = when (valeur) {
        null -> ""
        is String -> "\"" + valeur.replace("\"", "\"\"") + "\""
        is Boolean -> if (valeur) "TRUE" else "FALSE"
        is Double -> valeur.toString() // « NaN » : résultat d'une expression, que les appelants écartent
        else -> valeur.toString()
    }
}

/** Point d'entrée de la tâche Gradle `:composeApp:exportPaquetR` : `<json d'initialisation> <dossier de sortie>`. */
suspend fun main(args: Array<String>) {
    require(args.size == 2) { "Usage : ExportPaquetR <vetnutri_export_init.json> <dossier extdata>" }
    val source = File(args[0])
    require(source.isFile) { "Fichier introuvable : ${source.path}" }
    val fichiers = ExportPaquetR.export(source, File(args[1]))
    AppLog.w("ExportPaquetR", "Fichiers écrits :\n" + fichiers.joinToString("\n") { "  ${it.path} (${it.length()} octets)" })
}
