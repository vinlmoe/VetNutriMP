package fr.vetbrain.vetnutri_mp.Localization

import fr.vetbrain.vetnutri_mp.Enumer.UnitReqEnum
import fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin
import fr.vetbrain.vetnutri_mp.Enumer.TypeConsultation
import fr.vetbrain.vetnutri_mp.Enumer.StadePhysio
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.ProfilEvolutif
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.NutrientOther
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.FoodKind
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.EquationType
import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Data.Labelable
import fr.vetbrain.vetnutri_mp.Sync.messageDuServeur
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class TraductionsTest {

    private val moduleDir = File(System.getProperty("user.dir")).let { dir ->
        if (File(dir, "src/commonMain").isDirectory) dir else File(dir, "composeApp")
    }

    private fun textes(langue: String): Map<String, String> =
            Json.decodeFromString<LocalizedStrings>(File(moduleDir, "src/commonMain/resources/strings_$langue.json").readText())
                    .translations

    private fun cles(langue: String): Set<String> = textes(langue).keys

    /** Fichiers Kotlin de l'application, toutes plateformes. */
    private val sources: List<File> by lazy {
        File(moduleDir, "src").listFiles().orEmpty().filter { it.name.endsWith("Main") }
                .flatMap { dossier -> dossier.walkTopDown().filter { it.extension == "kt" } }
    }

    @AfterTest
    fun francais() = LocalizationManager.initialize("fr")

    @Test
    fun cleAbsenteDUneLangue_afficheLAnglaisPuisLeFrancaisPasLaCle() {
        // Le chinois n'a pas (encore) les textes du mode troupeau
        LocalizationManager.initialize("zh")
        assertEquals("Whole herd", LocalizationManager.translate("troupeau.troupeauEntier"))
        LocalizationManager.initialize("en")
        assertEquals("Whole herd", LocalizationManager.translate("troupeau.troupeauEntier"))
        assertEquals("cle.inexistante", LocalizationManager.translate("cle.inexistante"))
        LocalizationManager.initialize("fr")
        assertEquals("Troupeau entier", LocalizationManager.translate("troupeau.troupeauEntier"))
    }

    /** Version web : la langue du navigateur vaut choix, tant que rien d'autre n'est enregistré. */
    @Test
    fun langueDuDemarrageGardeeSansChoixEnregistre() = kotlinx.coroutines.runBlocking {
        val maison = System.getProperty("user.home")
        val dossier = java.nio.file.Files.createTempDirectory("vetnutri-langue").toFile()
        System.setProperty("user.home", dossier.path)
        try {
            LocalizationManager.initialize("en")
            LocalizationManager.loadLocale()
            assertEquals("Whole herd", LocalizationManager.translate("troupeau.troupeauEntier"))
            // Langue aux textes incomplets, jamais proposée à l'écran : le français
            LocalizationManager.initialize("de")
            LocalizationManager.loadLocale()
            assertEquals("fr", LocalizationManager.currentLocale)
        } finally {
            System.setProperty("user.home", maison)
            dossier.deleteRecursively()
        }
    }

    @Test
    fun clesUtiliseesDansLeCode_existentEnFrancaisEtEnAnglais() {
        val fr = cles("fr")
        val en = cles("en")
        val formes = listOf(Regex("translate\\(\\s*\"([A-Za-z0-9_.+-]+)\""), Regex("\"([A-Za-z0-9_.+-]+)\"\\.translate\\(\\)"))
        val utilisees = sources
                .flatMap { f -> formes.flatMap { forme -> forme.findAll(f.readText()).map { it.groupValues[1] to f.name } } }
                .filterNot { (cle, _) -> cle.endsWith(".") } // préfixes complétés à l'exécution
        val manquantes = utilisees.filter { (cle, _) -> cle !in fr || cle !in en }.distinct()
        assertTrue(manquantes.isEmpty(), "Clés absentes de strings_fr/en.json : $manquantes")
    }

    /** Une clé absente s'afficherait telle quelle à l'écran. */
    @Test
    fun constantesDeCles_ontUnTexte() {
        val fr = cles("fr")
        val constantes = Regex("""val \w+\s*=\s*"([^"]+)"""").findAll(
                File(moduleDir, "src/commonMain/kotlin/fr/vetbrain/vetnutri_mp/Localization/LocalizationKeys.kt").readText()
        ).map { it.groupValues[1] }.toList()
        assertTrue(constantes.size > 500)
        assertEquals(emptyList(), constantes.filter { it !in fr }, "Constantes sans texte")
        assertEquals(cles("en"), fr, "Le français et l'anglais ont les mêmes clés")
    }

    /** Un texte affiché ne montre ni « \\n » ni « \\" », et l'anglais n'est pas du français oublié. */
    @Test
    fun textes_sansEchappementNiFrancaisOublie() {
        for (langue in listOf("fr", "en", "zh")) {
            val echappes = textes(langue).filterValues { "\\n" in it || "\\\"" in it }.keys
            assertEquals(emptySet(), echappes, "Échappement visible ($langue)")
        }
        val motsFrancais = Regex(
                """\b(le|la|les|des|du|une|est|et|dans|pour|avec|sans|aux|Ajouter|Supprimer|Modifier|Aucune?|Erreur|Chargement)\b|\b[ldnsc]'[a-z]{3}""",
                RegexOption.IGNORE_CASE
        )
        val francaisOublie = textes("en").filter { (cle, texte) -> cle != "settings.language.fr" && motsFrancais.containsMatchIn(texte) }
        assertEquals(emptyMap(), francaisOublie, "Textes anglais restés en français")
    }

    /** Les valeurs insérées (%1$s…) d'un texte sont les mêmes dans toutes les langues proposées. */
    @Test
    fun valeursInserees_identiquesDansChaqueLangue() {
        val repere = Regex("""%\d\$[sd]""")
        val fr = textes("fr")
        for (langue in listOf("en", "zh")) {
            val ecarts = textes(langue).filter { (cle, texte) ->
                val attendus = repere.findAll(fr.getValue(cle)).map { it.value }.toSet()
                val presents = repere.findAll(texte).map { it.value }.toSet()
                // Le chinois n'a pas de pluriel : la marque du pluriel des unités y manque à dessein
                if (langue == "zh" && cle.startsWith("alimentItem.unit.")) !attendus.containsAll(presents) else attendus != presents
            }.keys
            assertEquals(emptySet(), ecarts, "Valeurs insérées différentes du français ($langue)")
        }
    }

    /** Le serveur ne répond qu'en français : chacun de ses refus a un texte pour les autres langues. */
    @Test
    fun refusDuServeur_ontUnTexte() {
        val motif = Regex("""ApiException(?:::(?:badRequest|unauthorized|forbidden|notFound|conflict|gone))?\(\s*(?:\d+\s*,\s*)?'([a-z][a-z_0-9]+)'""")
        val codes = File(moduleDir.absoluteFile.parentFile, "server/src").walkTopDown().filter { it.extension == "php" }
                .flatMap { fichier -> motif.findAll(fichier.readText()).map { it.groupValues[1] } }.toSet()
        assertTrue(codes.size > 100, "codes lus : ${codes.size}")
        val connues = cles("fr")
        assertEquals(emptyList(), codes.filter { "serveur.$it" !in connues }.sorted())
        LocalizationManager.initialize("en")
        assertEquals("Wrong email address or password.", messageDuServeur("invalid_credentials", "Adresse ou mot de passe incorrect.", 401))
        assertEquals("Message propre au serveur.", messageDuServeur("code_inconnu", "Message propre au serveur.", 422))
        LocalizationManager.initialize("fr")
        assertEquals("Adresse ou mot de passe incorrect.", messageDuServeur("invalid_credentials", "Adresse ou mot de passe incorrect.", 401))
        assertEquals("Ressource introuvable.", messageDuServeur("", "", 404))
    }

    /** Un nutriment, une unité ou un stade s'affiche par son nom traduit, jamais par son code ni en français. */
    @Test
    fun libellesDesEnumerations_sontTraduits() {
        val nutriments: List<Nutrient> = NutrientMain.entries + NutrientMacro.entries + NutrientMin.entries + NutrientVitam.entries +
                NutrientLipid.entries + AAEnum.entries + NutrientOther.entries + NutrientAnalysis.entries
        val autres: List<Labelable> = StadePhysio.entries + Reflevel.entries + UnitReqEnum.entries + TypeExpressionBesoin.entries +
                Espece.entries + FoodKind.entries + EquationType.entries + TypeConsultation.entries + ProfilEvolutif.entries
        for (langue in listOf("fr", "en")) {
            LocalizationManager.initialize(langue)
            val codes = nutriments.filter { nomTraduitNutriment(it).let { nom -> nom.length > 4 && nom == nom.uppercase() && nom.all(Char::isLetter) } }
            assertEquals(emptyList(), codes.map { nomTraduitNutriment(it) }, "Codes affichés ($langue)")
        }
        val accentues = Regex("[àâçéèêëîïôùûœ]", RegexOption.IGNORE_CASE)
        assertEquals(emptyList(), (nutriments.map { nomTraduitNutriment(it) } + autres.map { it.translateEnum() }).filter(accentues::containsMatchIn))
        assertEquals(listOf("Growth", "per kg body weight", "Ash"),
                listOf(StadePhysio.CROISSANCE.translateEnum(), TypeExpressionBesoin.PAR_KG.translateEnum(), nomTraduitNutriment(NutrientMain.CENDRE)))
        LocalizationManager.initialize("fr")
    }
}
