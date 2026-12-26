package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.room.useWriterConnection
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Theme.VetNutriTheme
import java.io.File
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate

/** Fenêtre où choisir un graphique, une valeur, un tableau ou des groupes de rations. */
class ChoixModulesTest {
    private val dossier = BaseDocuments.dossier("choix-${System.nanoTime()}")
    private val comparaisons = Comparaisons(CarnetFichier(File(dossier, "comparaisons.json")))
    private val travail = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    @AfterTest
    fun nettoyer() {
        travail.cancel()
        dossier.deleteRecursively()
    }

    private fun fenetre(demande: DemandeChoix) = ChoixModulesViewModel(demande, { SourceBureau(BaseDocuments.base) }, comparaisons, travail)

    private fun demande(mode: ModeChoix, animal: String? = null, consultation: String? = null, documents: List<DossierDocument> = emptyList()) =
        DemandeChoix(mode, animal, consultation, documents)

    private suspend fun ChoixModulesViewModel.attendre(condition: (EtatChoix) -> Boolean): EtatChoix =
        withTimeout(30_000) { etat.first { it.erreur != null || condition(it) } }.also { assertNull(it.erreur) }

    private fun essai(faire: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { faire() }

    @Test
    fun laFenetreSOuvreSurCeQueLeDocumentMontre() = essai {
        val d = demande(ModeChoix.WORD, "ex-rex", "ex-rex-c1")
        val f = fenetre(d)
        val etat = f.attendre { it.apercu is Apercu.Image }
        assertEquals("ex-rex", etat.animal)
        assertEquals("ex-rex-c1", etat.consultation)
        assertTrue(etat.animaux!!.all { it.consultations > 0 })
        assertEquals(etat.animaux.sortedByDescending { it.derniere }.map { it.derniere }, etat.animaux.map { it.derniere })
        assertEquals(etat.consultations.sortedByDescending { it.date }, etat.consultations)
        f.choisirFigure(NomFigure.COUVERTURE)
        f.choisirNutriments(listOf("CAL", "PHOS"))
        f.choisirLargeur(12.5)
        f.attendre { it.choix != null && it.nomFigure == "couverture.CAL+PHOS" && it.apercu is Apercu.Image }
        f.valider()
        assertEquals(Choix.Element("ex-rex", "ex-rex-c1", Genre.FIGURE, "couverture.CAL+PHOS", 12.5), d.reponse.await())
    }

    @Test
    fun depuisLaFicheLaFenetreMontreSaRationEtLaSuit() = essai {
        val rations = SourceBureau(BaseDocuments.base).dossier("ex-rex", "ex-rex-c2").rations
        val seconde = rations[1]
        val f = fenetre(DemandeChoix(ModeChoix.LIBRE, "ex-rex", "ex-rex-c2", ration = seconde.uuid, onglet = OngletChoix.TABLEAU))
        val etat = f.attendre { it.apercu is Apercu.Tableau }
        assertEquals("ration2.aliments", etat.nomTableau)
        f.choisirTableau(NomTableau.APPORTS)
        suspend fun renommer(nom: String) = BaseDocuments.base.useWriterConnection { c ->
            c.usePrepared("UPDATE RATIONS SET name = ? WHERE uuid = ?") { it.bindText(1, nom); it.bindText(2, seconde.uuid); it.step() }
        }
        // La ration change dans la fiche, puis l'utilisateur revient à la fenêtre
        renommer(seconde.name + " bis")
        try {
            f.relire()
            val relu = f.attendre { it.contenu?.dossier?.rations?.any { r -> r.name == seconde.name + " bis" } == true && it.apercu is Apercu.Tableau }
            assertEquals(seconde.uuid, relu.contenu!!.dossier.rations[relu.ration].uuid)
            assertEquals("ration2.apports", relu.nomTableau)
        } finally {
            renommer(seconde.name)
        }
    }

    @Test
    fun rienDeVideNEstPropose() = essai {
        val f = fenetre(demande(ModeChoix.LIBRE))
        for (animal in f.attendre { it.contenu != null }.animaux!!) {
            f.choisirAnimal(animal.id, "")
            val c = f.attendre { it.animal == animal.id && it.contenu != null }.contenu!!
            assertTrue(c.figures.isNotEmpty() || animal.troupeau, animal.nom)
            c.figures.filter { it != NomFigure.EVOLUTION }.forEach { assertNotNull(c.dossier.figure(it.cle) { emptyList() }, "${animal.nom} ${it.cle}") }
            c.tableaux.forEach { assertNotNull(c.dossier.tableau(it.cle), "${animal.nom} ${it.cle}") }
            assertTrue(c.valeurs.none { it.texte.isNullOrBlank() })
        }
    }

    @Test
    fun uneValeurSeCherche() = essai {
        val d = demande(ModeChoix.WORD, "ex-rex", "ex-rex-c2")
        val f = fenetre(d)
        f.attendre { it.contenu != null }
        f.choisirOnglet(OngletChoix.VALEUR)
        f.chercherValeur("proteine 1000")
        val etat = f.attendre { it.valeur == "PROTEINE.1000kcal" && it.apercu is Apercu.Texte }
        assertTrue(etat.valeursProposees.none { it.cle.startsWith("ration2.") })
        f.choisirRation(1)
        f.attendre { it.valeur == "ration2.PROTEINE.1000kcal" }
        f.valider()
        assertEquals(Choix.Element("ex-rex", "ex-rex-c2", Genre.VALEUR, "ration2.PROTEINE.1000kcal"), d.reponse.await())
    }

    @Test
    fun remplacerUnAnimalDuDocument() = essai {
        val d = demande(ModeChoix.ANIMAL, "ex-rex", "", listOf(DossierDocument("a1", "ex-rex", "", "Rex"), DossierDocument("a2", "ex-mina", "", "Mina")))
        val f = fenetre(d)
        assertEquals("", f.attendre { it.contenu != null }.consultation)
        f.chercher("mina")
        // Seul animal trouvé : choisi d'office ; « toujours la dernière » est gardé
        f.attendre { it.animal == "ex-mina" && it.contenu != null }
        f.choisirRemplace("a2")
        f.valider()
        assertEquals(Choix.Animal("ex-mina", "", "a2"), d.reponse.await())
    }

    @Test
    fun desRationsSeRangentEnGroupes() = essai {
        val d = demande(ModeChoix.POWERPOINT)
        val f = fenetre(d)
        f.attendre { it.contenu != null }
        assertNull(f.etat.value.rations, "Lues seulement pour les groupes")
        f.choisirOnglet(OngletChoix.GROUPES)
        f.attendre { it.rations != null }
        f.montrerRationsTrouvees(true)
        val rations = f.etat.value.rationsProposees.map { it.id }
        assertTrue(rations.size >= 3)
        f.nommerComparaison("Croquettes / ménagère")
        f.basculerRation(rations[0])
        f.basculerRation(rations[1])
        f.choisirGroupe(1)
        f.basculerRation(rations[2])
        // Déjà dans le premier groupe : elle change de groupe
        f.basculerRation(rations[1])
        val groupes = f.etat.value.comparaison.groupes
        assertEquals(listOf(listOf(rations[0]), listOf(rations[2], rations[1])), groupes.map { it.rations })
        assertFalse(f.nommerGroupe(1, groupes[0].nom), "Deux groupes de même nom")
        assertTrue(f.nommerGroupe(1, "Ménagère"))
        val etat = f.attendre { it.choix != null && it.comparaisons.singleOrNull()?.groupes?.lastOrNull()?.nom == "Ménagère" }
        assertEquals("croquettes-menagere", etat.comparaison.cle)
        f.choisirValeursGroupes(listOf("energie", "CALPHOS", "PROTEINE").filter { v -> f.valeursComparables().any { it.cle == v } })
        f.attendre { it.apercu is Apercu.Image }
        f.valider()
        val choix = assertIs<Choix.Groupes>(d.reponse.await())
        assertEquals(Genre.FIGURE, choix.genre)
        assertTrue(choix.nom.startsWith("groupes.croquettes-menagere.energie"))
        assertTrue(choix.nom.endsWith("PROTEINE.densite"))

        // Un groupe vidé disparaît, mais la comparaison enregistrée reste : un document l'appelle peut-être
        f.retirerGroupe(1)
        f.retirerGroupe(0)
        delay(200)
        assertEquals(1, comparaisons.lire().size)
        f.oublierComparaison()
        withTimeout(10_000) { while (comparaisons.lire().isNotEmpty()) delay(20) }
    }

    @Test
    fun leCodeLatexDesigneLAnimalSansAmbiguite() = essai {
        val f = fenetre(demande(ModeChoix.LIBRE, "ex-rex", "ex-rex-c1"))
        val date = f.attendre { it.apercu is Apercu.Image }.consultations.first { it.id == "ex-rex-c1" }.date
        assertEquals("\\vnanimal[$date]{Rex}\n\\vnfigure[width=14cm]{poids}", f.etat.value.codeLatex())
        f.choisirOnglet(OngletChoix.VALEUR)
        f.choisirConsultation("")
        f.attendre { it.contenu != null && it.choix != null }
        f.choisirValeur("besoin")
        assertEquals("\\vnanimal{Rex} \\vnvaleur{besoin}", f.etat.value.codeLatex())

        fun animal(id: String, nom: String, numero: String) = AnimalResume(id, nom, numero, "", "", false, 1, null)
        val tous = listOf(animal("a", "Médor", "12"), animal("b", "medor", "13"), animal("c", "Tom & Co", ""), animal("d", "12", ""))
        assertEquals(listOf("12", "13", "c", "d"), tous.map { designerAnimal(tous, it) })
        val jour = LocalDate(2026, 3, 2)
        val visites = listOf(ConsultationResume("u", jour, "", 0), ConsultationResume("v", jour, "", 0), ConsultationResume("w", LocalDate(2026, 4, 2), "", 0))
        assertEquals(listOf("u", "2026-04-02", ""), listOf("u", "w", "").map { designerConsultation(visites, it) })
    }

    @Test
    fun unTableauSeCopie() = essai {
        val f = fenetre(demande(ModeChoix.LIBRE, "ex-rex", "ex-rex-c2"))
        f.attendre { it.contenu != null }
        f.choisirOnglet(OngletChoix.TABLEAU)
        val t = (f.attendre { it.apercu is Apercu.Tableau }.apercu as Apercu.Tableau).tableau
        assertTrue(t.texte().lines().first().split("\t").size == t.colonnes.size)
        assertEquals(t.lignes.size, Regex("<tr>").findAll(t.html()).count() - 1 - t.lignes.mapNotNull { it.groupe }.distinct().size)
        assertFalse("<script" in t.html())
    }

    /** La fenêtre se dessine dans chaque mode ; VETNUTRI_MODULES_SORTIE garde les images pour les regarder. */
    @Test
    fun laFenetreSeDessine() = runBlocking {
        // Compose dessine sur un seul fil
        val fil = coroutineContext[ContinuationInterceptor]!!
        val sortie = System.getenv("VETNUTRI_MODULES_SORTIE")?.let { File(it) }
        suspend fun montrer(nom: String, f: ChoixModulesViewModel, largeur: Int = 1180) {
            delay(400)
            val scene = ImageComposeScene(largeur, 770, Density(1f), fil) { VetNutriTheme { ContenuBureau(f) {} } }
            try {
                repeat(8) { scene.render(it * 100_000_000L); delay(40) }
                val image = scene.render(1_000_000_000L)
                assertEquals(largeur, image.width)
                sortie?.let { File(it, "fenetre-$nom.png").writeBytes(image.encodeToData()!!.bytes) }
            } finally {
                scene.close()
            }
        }
        val f = fenetre(demande(ModeChoix.LIBRE, "ex-rex", "ex-rex-c2"))
        f.attendre { it.apercu is Apercu.Image }
        f.choisirFigure(NomFigure.COUVERTURE)
        montrer("figure", f)
        f.choisirOnglet(OngletChoix.VALEUR)
        f.choisirValeur("ordonnance")
        montrer("valeur", f)
        f.choisirOnglet(OngletChoix.TABLEAU)
        f.choisirTableau(NomTableau.ORDONNANCE)
        montrer("tableau", f)
        f.choisirTableau(NomTableau.APPORTS)
        montrer("apports", f)
        f.choisirOnglet(OngletChoix.GROUPES)
        montrer("groupes-vide", f)
        f.montrerRationsTrouvees(true)
        val rations = f.etat.value.rationsProposees.map { it.id }
        rations.take(3).forEach { f.basculerRation(it) }
        f.choisirGroupe(1)
        rations.drop(3).forEach { f.basculerRation(it) }
        montrer("groupes", f)
        // Des clics rapprochés n'enregistrent qu'une comparaison
        assertEquals(listOf("comparaison-de-rations"), comparaisons.lire().map { it.cle })
        montrer("animal", fenetre(demande(ModeChoix.ANIMAL, "ex-rex", "", listOf(DossierDocument("a1", "ex-rex", "", "Rex"), DossierDocument("a2", "ex-mina", "", "Mina")))), 460)
    }

    @Test
    fun parametresInstalleEtRelie() = runBlocking {
        val fil = coroutineContext[ContinuationInterceptor]!!
        val lien = LienDocuments(File(dossier, "modules")) { BaseDocuments.base }
        val reglages = DocumentsViewModel(lien, InstallationModules(Poste.WINDOWS, dossier, File(dossier, "reglages")) { null }, travail)
        suspend fun fini(geste: () -> Unit): EtatDocuments {
            geste()
            return withTimeout(30_000) { reglages.etat.first { !it.occupe } }.also { assertFalse(it.erreur, it.message) }
        }
        assertTrue(fini {}.installes.isEmpty())
        assertEquals(ModuleOffice.entries.toSet(), ModuleOffice.entries.map { fini { reglages.installer(it) } }.last().installes)
        assertTrue(File(dossier, "reglages/Microsoft/Word/STARTUP/VetNutri.dotm").isFile)
        assertEquals(setOf(ModuleOffice.WORD), fini { reglages.retirer(ModuleOffice.POWERPOINT) }.installes)
        assertNotNull(fini { reglages.enregistrerFichiers(dossier) }.message)
        assertTrue(File(dossier, "Modules VetNutri/LISEZMOI.txt").isFile)

        val tex = File(dossier, "compte-rendu.tex").apply { writeText("\\documentclass{article}\n\\usepackage{vetnutri}\n\\begin{document}\n\\vnanimal{Rex}\\vnvaleur{poids} \\vnfigure{couvertur}\n\\end{document}\n") }
        val relie = fini { reglages.relier(tex) }
        assertTrue(relie.surLatex && "couvertur" in relie.message.orEmpty(), "La faute de frappe est dite : ${relie.message}")
        assertTrue(File(dossier, "vetnutri.sty").isFile)
        assertEquals(listOf(tex.absolutePath), reglages.latex.value)

        val scene = ImageComposeScene(1000, 820, Density(1f), fil) { VetNutriTheme { ContenuDocuments(reglages, {}, {}) } }
        try {
            repeat(4) { scene.render(it * 100_000_000L); delay(40) }
            val image = scene.render(1_000_000_000L)
            System.getenv("VETNUTRI_MODULES_SORTIE")?.let { File(it, "reglages.png").writeBytes(image.encodeToData()!!.bytes) }
        } finally {
            scene.close()
        }
        fini { reglages.oublierLatex(tex.absolutePath) }
        assertTrue(reglages.latex.value.isEmpty() && tex.isFile)
    }
}
