package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Data.rationsDeLOrdonnance
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.ExportData
import fr.vetbrain.vetnutri_mp.Export.HtmlDocumentBuilder
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Outils.ExportPaquetR
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument

/** Base fictive du paquet R, partagée par les tests des modules : la remplir prend quelques secondes. */
internal object BaseDocuments {
    private val module: File = File(System.getProperty("user.dir")).let { if (File(it, "src/commonMain").isDirectory) it else File(it, "composeApp") }
    val base: AppDatabase by lazy {
        LocalizationManager.initialize("fr")
        runBlocking { ExportPaquetR.baseExemple(File(module, "src/commonMain/resources/data/vetnutri_export_init.json")) }
    }

    /** Dossier de sortie : temporaire, ou celui de VETNUTRI_MODULES_SORTIE pour regarder les figures. */
    fun dossier(nom: String): File =
        System.getenv("VETNUTRI_MODULES_SORTIE")?.let { File(it, nom).apply { mkdirs() } } ?: Files.createTempDirectory(nom).toFile().apply { deleteOnExit() }
}

/** Valeurs, tableaux et graphiques qu'un document Word, PowerPoint ou LaTeX demande au logiciel. */
class DocumentsModulesTest {
    private val source = SourceBureau(BaseDocuments.base)
    private val dossier = BaseDocuments.dossier("figures")

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    @AfterTest
    fun nettoyer() {
        if (System.getenv("VETNUTRI_MODULES_SORTIE") == null) dossier.deleteRecursively()
        LocalizationManager.initialize("fr")
    }

    private suspend fun dossierDe(animal: String, consultation: String = "") = source.dossier(source.trouver(animal).id, consultation)

    @Test
    fun animalEtConsultationSeTrouventParLeurNomOuLeurDate() = runBlocking {
        assertEquals("ex-rex", source.trouver("REX").id)
        assertEquals("ex-rex", source.trouver("ex-001").id)
        assertFailsWith<ErreurModule> { source.trouver("Médor") }
        val derniere = dossierDe("Rex")
        assertEquals(derniere.consultations.last().uuid, derniere.consultation.uuid)
        val premiere = derniere.consultations.first()
        assertEquals(premiere.uuid, dossierDe("Rex", premiere.date.toString()).consultation.uuid)
        val (annee, mois, jour) = premiere.date.toString().split('-')
        assertEquals(premiere.uuid, dossierDe("Rex", "${jour.toInt()}/${mois.toInt()}/$annee").consultation.uuid)
        assertFailsWith<ErreurModule> { dossierDe("Rex", "1999-01-01") }
        Unit
    }

    @Test
    fun uneValeurSAppelleParSonNomEtUneFauteEstExpliquee() = runBlocking {
        val valeurs = dossierDe("Rex").valeurs()
        assertEquals("Rex", valeurs.nommee("animal")?.texte)
        assertEquals(valeurs.nommee("PROTEINE"), valeurs.nommee("proteine"))
        assertEquals(valeurs.nommee("energie")?.texte, valeurs.nommee("ration1.energie")?.texte)
        assertNull(valeurs.nommee("ration9.energie"))
        assertTrue("poids" in suggestion("pods", valeurs.map { it.cle }))
        assertEquals("", suggestion("xyzxyzxyz", valeurs.map { it.cle }))
        assertEquals(valeurs.size, valeurs.map { it.cle }.distinct().size, "Un nom ne désigne qu'une valeur")
    }

    @Test
    fun chaqueFigureSEcritEnImageEtEnPdf() = runBlocking {
        val noms = listOf(
            "poids", "couverture", "ration2.couverture", "couverture.CAL+PHOS", "energie", "origine", "contributions", "contributions.PROTEINE+CAL",
            "evolution.besoin", "evolution.PROTEINE.1000kcal", "evolution.couverture"
        )
        for (langue in listOf("fr", "en")) {
            LocalizationManager.initialize(langue)
            val lecture = SourceBureau(BaseDocuments.base)
            for (animal in listOf("ex-rex", "ex-mina")) {
                val d = lecture.dossier(animal)
                noms.forEach { nom ->
                    val figure = d.figure(nom) { lecture.historique(d) } ?: return@forEach
                    val image = File(dossier, "$langue-$animal-$nom.png")
                    val pdf = File(dossier, "$langue-$animal-$nom.pdf")
                    figure.ecrirePng(image)
                    figure.ecrirePdf(pdf)
                    val lue = ImageIO.read(image)
                    assertEquals(figure.largeur / figure.hauteur, lue.width.toDouble() / lue.height, 0.02, nom)
                    PDDocument.load(pdf).use { assertEquals(figure.largeur * 72 / 2.54, it.getPage(0).mediaBox.width.toDouble(), 0.5, nom) }
                    assertTrue(figure.description.isNotBlank() && !figure.description.contains("documents."), figure.description)
                }
            }
        }
        val rex = dossierDe("Rex")
        assertNotNull(rex.figure("poids") { emptyList() })
        assertNull(rex.figure("ration9.couverture") { emptyList() })
        listOf("camembert", "couverture.XXX", "evolution", "poids.CAL").forEach { nom ->
            assertFailsWith<ErreurModule>(nom) { rex.figure(nom) { source.historique(rex) } }
        }
        assertFailsWith<ErreurModule> { rex.figure("evolution.besoins") { source.historique(rex) } }
        figureVide().ecrirePng(File(dossier, "vide.png"))
    }

    @Test
    fun lesTableauxOntToutesLeursColonnes() = runBlocking {
        for (langue in listOf("fr", "en")) {
            LocalizationManager.initialize(langue)
            source.animaux().forEach { a ->
                val d = SourceBureau(BaseDocuments.base).dossier(a.id)
                (NomTableau.entries.map { it.cle } + "ration2.aliments" + "ration9.apports").forEach { nom ->
                    val t = d.tableau(nom) ?: return@forEach
                    assertTrue(t.lignes.all { it.cellules.size == t.colonnes.size }, "$nom, ${a.nom}")
                    val textes = listOf(t.titre) + t.notes + t.colonnes.map { it.entete } + t.lignes.flatMap { it.cellules + listOfNotNull(it.groupe) }
                    assertTrue(textes.none { it.startsWith("documents.") || it == "null" }, "$nom, ${a.nom}")
                }
            }
        }
        LocalizationManager.initialize("fr")
        assertFailsWith<ErreurModule> { dossierDe("Rex").tableau("minerals") }
        Unit
    }

    @Test
    fun lOrdonnanceEstCelleQueLaFicheImprime() = runBlocking {
        val rex = dossierDe("Rex", "2025-06-16")
        val valeurs = rex.valeurs()
        assertEquals("Prochaine visite dans 3 mois.", valeurs.nommee("notes")?.texte)
        assertEquals("Phosphore et protéines", valeurs.nommee("facteur_cle")?.texte)
        assertEquals("Pesées\nPeser Rex à jeun.\n- chaque semaine\n- sur la même balance\n\nTransition\nSur 7\u00a0jours.\n- 25 %\n- 50 %", valeurs.nommee("conseils")?.texte)
        // La ration cochée et l'étape de son plan, puis les conseils, les notes et les conseils choisis
        val ordonnance = assertNotNull(valeurs.nommee("ordonnance")?.texte).split("\n\n")
        assertEquals(listOf("Ration : Ration ménagère, 32.0 kg (actuel)", "Ration : Ration ménagère, 33.0 kg", "Conseils", "Notes", "Pesées", "Transition"), ordonnance.map { it.lines().first() })
        assertEquals(5, ordonnance[0].lines().size - 1)
        val html = HtmlDocumentBuilder.buildHtml(
            DocumentType.PRESCRIPTION, ExportData(
                animal = rex.animal, ration = null, reference = null, additionalText = rex.consultation.prescriptionAdditionalText, htmlSections = rex.conseils, consultation = rex.consultation,
                rations = rex.consultation.rations.filter { it.uuid in rex.consultation.rationsDeLOrdonnance() }
            )
        )
        rex.rations[0].alimentMutableList.forEach { a ->
            val nom = HtmlDocumentBuilder.formatAlimentDisplayName(a.aliment!!)
            assertTrue(nom in html && nom in ordonnance[0], nom)
        }
        val plan = assertNotNull(rex.tableau("plan"))
        assertEquals(listOf("Ingrédient", "32.0 kg (actuel)", "33.0 kg"), plan.colonnes.map { it.entete })
        assertEquals(7, plan.lignes.size, "Cinq aliments, total et énergie")
        assertEquals(plan, rex.tableau("ration2.plan"), "Le plan se retrouve aussi par une de ses étapes")
        assertEquals(listOf("Ration ménagère, 32.0 kg (actuel)", "Ration ménagère, 33.0 kg"), rex.tableau("ordonnance")?.lignes?.map { it.groupe }?.distinct())

        // Aliment compté en sachets ; ni plan, ni conseil choisi
        val mina = dossierDe("Mina", "2025-05-06")
        assertNull(mina.tableau("plan"))
        assertNull(mina.valeurs().nommee("conseils")?.texte)
        val t = assertNotNull(mina.tableau("ordonnance"))
        assertEquals(listOf("Marque fictive, Exemple, Pâtée chat stérilisé (exemple)", "150", "2,5 sachet(s) de 60 g"), t.lignes[0].cellules)
        assertEquals("", t.lignes[1].cellules[2])
        // Rien de coché, rien de proposé : pas d'ordonnance
        val contact = dossierDe("Mina", "2025-02-03")
        assertNull(contact.tableau("ordonnance"))
        assertNull(contact.valeurs().nommee("ordonnance")?.texte)
        // Rien de coché : les rations proposées, comme dans la fiche
        assertEquals(listOf("Ration ménagère"), dossierDe("Rex", "2025-03-10").tableau("ordonnance")?.lignes?.mapNotNull { it.groupe }?.distinct())
    }

    @Test
    fun unConseilHtmlDevientUnTexte() {
        assertEquals("Titre\nA & B < C\nl'été", htmlEnTexte("<h2 class='x'>Titre</h2><script>alert(1)</script><p>A &amp; B &lt; C<br/>l&#39;&eacute;té</p>".replace("&eacute;té", "&eacute;t&#xE9;")))
        assertEquals("a | b\nc | d", htmlEnTexte("<table><tr><td>a</td><td>b</td></tr><tr><td>c</td> <td>d</td></tr></table>"))
        assertEquals("", htmlEnTexte("<style>p { color: red }</style><!-- rien -->"))
    }

    @Test
    fun lesRationsSeComparentParGroupes() = runBlocking {
        val fichier = File(dossier, "comparaisons.json")
        val comparaisons = Comparaisons(CarnetFichier(fichier))
        val rations = source.rations()
        val (avant, apres) = rations.partition { it.date.toString() < "2025-07-01" }
        val cle = comparaisons.nouvelleCle("Avant / après l'été")
        assertEquals("avant-apres-l-ete", cle)
        val c = Comparaison(cle, "Avant / après l'été", listOf(GroupeRations("Avant l'été", avant.map { it.id }), GroupeRations("Après", apres.map { it.id } + "absente")))
        comparaisons.enregistrer(c)
        assertEquals("$cle-2", comparaisons.nouvelleCle("avant apres l ete"))
        assertEquals(c, Comparaisons(CarnetFichier(fichier)).trouver("AVANT-APRES-L-ETE"))
        val nom = assertNotNull(lireNomGroupes("groupes.$cle.energie+PROTEINE.densite+CAL.1000kcal+coefficient"))
        val donnees = source.donneesGroupes(nom, comparaisons)
        assertEquals(4, donnees.panneaux.size)
        assertEquals(1, donnees.notes.size, "La ration absente de la base est dite")
        assertNotNull(donnees.figure()).ecrirePng(File(dossier, "groupes.png"))
        assertNotNull(donnees.tableau()).lignes.forEach { assertEquals(5, it.cellules.size) }
        val douze = "energie+couverture+densite+quantite+besoin+coefficient+PROTEINE.densite+LIPIDE.densite+CAL.densite+PHOS.kg+NA.kg_metabolique+K"
        assertNotNull(source.donneesGroupes(cle to douze, comparaisons).figure()).ecrirePng(File(dossier, "groupes12.png"))
        assertFailsWith<ErreurModule> { source.donneesGroupes(cle to "$douze+ZN", comparaisons) }
        assertFailsWith<ErreurModule> { source.donneesGroupes("autre" to "energie", comparaisons) }
        assertFailsWith<ErreurModule> { lireNomGroupes("groupes.$cle") }
        assertNull(lireNomGroupes("poids"))
        comparaisons.oublier(cle)
        assertEquals(emptyList(), comparaisons.lire())
    }
}
