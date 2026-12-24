package fr.vetbrain.vetnutri_mp.Data

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Teneurs des aliments livrés avec l'application. Jusqu'aux données 3.3.19, les aliments du Fichier
 * canadien sur les éléments nutritifs (FCEN) avaient le calcium à la place du fer, le DPA à la place
 * du DHA, l'acide folique ajouté à la place des folates et des fibres comptées deux fois ; la
 * vitamine A du FCEN et de Ciqual était en µg de rétinol dans un champ en UI. Jusqu'aux données
 * 3.3.20, des aliments industriels avaient une vitamine ou des acides aminés dans une autre unité
 * (`docs/VERIFICATION_FONCTIONS_ET_BASE_2026-12-23.tex`).
 */
class ValeursAlimentsInitiauxTest {

    private class Fiche(
        val nom: String,
        val marque: String,
        val base: String,
        val complet: Boolean,
        val valeurs: Map<String, Double>,
    ) {
        operator fun get(label: String): Double? = valeurs[label]
    }

    private companion object {
        const val CIQUAL = "0"
        const val FCEN = "1"

        val donnees: JsonObject by lazy {
            val module = File(System.getProperty("user.dir")).let { d ->
                if (File(d, "src/commonMain").isDirectory) d else File(d, "composeApp")
            }
            val texte = File(module, "src/commonMain/resources/data/vetnutri_export_init.json").readText()
            Json.parseToJsonElement(texte).jsonObject
        }

        val fiches: List<Fiche> by lazy {
            donnees.getValue("foods").jsonArray.map { element ->
                val fiche = element.jsonObject
                Fiche(
                    nom = fiche.getValue("name").jsonPrimitive.content,
                    marque = fiche["brand"]?.jsonPrimitive?.content.orEmpty(),
                    complet = fiche["kind"]?.jsonPrimitive?.content == "COMPLET",
                    base = fiche["dataB"]?.jsonPrimitive?.content.orEmpty(),
                    valeurs = (fiche["nutrients"] as? JsonObject).orEmpty().mapValues { it.value.jsonPrimitive.double },
                )
            }
        }

        fun fiche(nom: String, base: String = FCEN): Fiche =
            assertNotNull(fiches.firstOrNull { it.nom == nom && it.base == base }, "Aliment absent : $nom")
    }

    @Test
    fun aucuneColonneNEstLaCopieDUneAutre() {
        listOf(CIQUAL, FCEN).forEach { base ->
            val aliments = fiches.filter { it.base == base }
            val labels = aliments.flatMap { it.valeurs.keys }.distinct().sorted()
            labels.forEachIndexed { i, a ->
                labels.drop(i + 1).forEach { b ->
                    val rapports = aliments.mapNotNull { f ->
                        val x = f[a] ?: 0.0
                        val y = f[b] ?: 0.0
                        if (x > 0.0 && y > 0.0) x / y else null
                    }
                    if (rapports.size >= 300) {
                        listOf(0.001, 1.0, 1000.0).forEach { facteur ->
                            val egaux = rapports.count { abs(it / facteur - 1.0) < 1e-3 }
                            assertTrue(
                                egaux < 0.9 * rapports.size,
                                "Base $base : $a recopie $b (facteur $facteur, $egaux aliments sur ${rapports.size})",
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun teneursDuFcenConformesAuFichierDOrigine() {
        val lentilles = fiche("Lentilles, crues")
        assertEquals(6.51, lentilles["FE"])
        assertEquals(479.0, lentilles["VITB9"])
        assertEquals(3.58, assertNotNull(lentilles["THREONINE"]), 0.01)
        val huile = fiche("Huile de poisson, saumon")
        assertEquals(18.232, huile["AG226"])
        assertEquals(31.255, assertNotNull(huile["EPADHA"]), 1e-3)
        assertEquals(21.81, assertNotNull(fiche("Grains céréaliers, son de blé, brut")["ENA"]), 0.01)
    }

    @Test
    fun vitamineAEnUnitesInternationales() {
        assertEquals(100_000.0, fiche("Huile de poisson, foie de morue")["VITA"])
        assertEquals(100_000.0, fiche("Huile de foie de morue", CIQUAL)["VITA"])
        // Le bêta-carotène a sa colonne : un légume n'apporte pas de rétinol
        assertEquals(0.0, fiche("Épinard, cru")["VITA"])
    }

    @Test
    fun lesConstituantsNeDepassentPasCentPourCent() {
        val constituants = listOf("HUMIDITE", "PROTEINE", "LIPIDE", "ENA", "CELLULOSE", "CENDRE")
        listOf(CIQUAL, FCEN).forEach { base ->
            val complets = fiches.filter { f -> f.base == base && constituants.all { it in f.valeurs } }
            val trop = complets.filter { f -> constituants.sumOf { f.valeurs.getValue(it) } > 103.0 }
            assertTrue(
                trop.size < 0.01 * complets.size,
                "Base $base : ${trop.size} aliments sur ${complets.size}, dont ${trop.take(5).map { it.nom }}",
            )
        }
    }

    /** Un ordre de grandeur par nutriment : en dehors, la valeur a été saisie dans une autre unité. */
    @Test
    fun lesAlimentsCompletsOntLeursVitaminesDansLUniteDuChamp() {
        val bornes = mapOf(
            "VITB8" to 1.0..2_000.0, // µg
            "VITB9" to 5.0..5_000.0, // µg
            "VITB12" to 0.5..100.0, // µg
            "CHOLINE" to 10.0..1_000.0, // mg
            "TAURINE" to 0.0..5.0, // g
            "PROTEINE" to 1.0..90.0, // g
        )
        val hors = fiches.filter { it.complet && it.base != CIQUAL && it.base != FCEN }.flatMap { f ->
            bornes.mapNotNull { (label, borne) ->
                f[label]?.takeIf { it > 0.0 && it !in borne }?.let { "${f.marque} ${f.nom} : $label = $it" }
            }
        }
        assertTrue(hors.isEmpty(), "${hors.size} valeurs hors de l'unité du champ : ${hors.take(8)}")
    }

    /** Teneurs pour 100 g de protéines : saisies pour 100 g d'aliment, elles sont trois à dix fois trop basses. */
    @Test
    fun lesAcidesAminesSontPourCentGrammesDeProteines() {
        val reperes = mapOf("ARGININE" to 5.7, "LYSINE" to 5.4, "METHIONINE" to 2.6, "LEUCINE" to 8.3)
        val bas = fiches.filter { it.complet && it.base != CIQUAL && it.base != FCEN }.mapNotNull { f ->
            val rapports = reperes.mapNotNull { (label, repere) -> f[label]?.takeIf { it > 0.0 }?.div(repere) }
            if (rapports.isEmpty() || rapports.max() >= 0.35) null else "${f.marque} ${f.nom}"
        }
        assertTrue(bas.size <= 1, "Acides aminés pour 100 g d'aliment : $bas")
    }

    /** Un minéral ne pèse pas plus que les cendres, ni un acide gras plus que les lipides. */
    @Test
    fun aucunePartieNeDepasseLeTout() {
        val parties = mapOf(
            "CENDRE" to listOf("CAL", "PHOS", "K", "NA", "CHL", "MG"),
            "LIPIDE" to listOf("O6", "AG182", "AG183", "AG205", "AG226"),
        )
        val impossibles = fiches.filter { it.complet }.flatMap { f ->
            parties.flatMap { (tout, labels) ->
                val total = f[tout]?.takeIf { it > 0.0 } ?: return@flatMap emptyList()
                labels.filter { (f[it] ?: 0.0) > 1.2 * total }.map { "${f.marque} ${f.nom} : $it = ${f[it]}, $tout = $total" }
            }
        }
        assertTrue(impossibles.isEmpty(), "Valeurs impossibles : $impossibles")
    }

    @Test
    fun acidesAminesAbsentsDuFcenNonComptesNuls() {
        val nuls = fiches.filter { f -> f.base == FCEN && f["LEUCINE"] == null && f["VALINE"] == 0.0 }
        assertTrue(nuls.isEmpty(), "Valine inconnue comptée nulle : ${nuls.take(5).map { it.nom }}")
        val fromage = fiche("Produit de fromage fondu, cheddar, à tartiner")
        assertEquals(2.845, fromage["AG181"])
    }

    @Test
    fun cendresMesureesDeCiqual() {
        assertEquals(0.0, fiche("Huile de paraffine", CIQUAL)["CENDRE"])
        assertEquals(0.32, fiche("Vin (aliment moyen)", CIQUAL)["CENDRE"])
    }

    /** Toute publication citée par un référentiel existe, et aucune n'est un exemple de développement. */
    @Test
    fun bibliographieSansPublicationFictive() {
        val publications = donnees.getValue("biblioRefs").jsonArray.map {
            it.jsonObject.getValue("uuid").jsonPrimitive.content
        }
        assertTrue(publications.none { it.startsWith("test-") }, "Publications fictives : $publications")
        val citees = donnees.getValue("references").jsonArray.flatMap { reference ->
            reference.jsonObject["nutrients"]?.jsonArray.orEmpty().mapNotNull {
                it.jsonObject["biblioRefId"]?.jsonPrimitive?.contentOrNull
            }
        }.toSet()
        assertEquals(emptySet(), citees - publications.toSet() - "")
    }

    /** Accents perdus ou mal décodés (« bÃªta-glucanes », « sp\uF8FFcifi\uF8FFs »), dans tout le fichier. */
    @Test
    fun lesTextesSontLisibles() {
        val motif = Regex("[\\uE000-\\uF8FF\\uFFFD\\u0080-\\u009F]|Ã|Â|â€|Å“")
        val abimes = motif.findAll(donnees.toString()).map { m ->
            donnees.toString().let { it.substring(maxOf(0, m.range.first - 30), minOf(it.length, m.range.last + 20)) }
        }.take(20).toList()
        assertTrue(abimes.isEmpty(), "Textes abîmés : $abimes")
    }
}
