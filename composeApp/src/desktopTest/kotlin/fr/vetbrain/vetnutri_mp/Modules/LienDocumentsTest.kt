package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Échange par fichiers entre le logiciel et un document : une macro de Word ou de PowerPoint, une compilation LaTeX. */
class LienDocumentsTest {
    private val dossier = BaseDocuments.dossier("echange-${System.nanoTime()}")
    private val echange = File(dossier, "modules")
    private val lien = LienDocuments(echange) { BaseDocuments.base }

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    @AfterTest
    fun nettoyer() {
        if (System.getenv("VETNUTRI_MODULES_SORTIE") == null) dossier.deleteRecursively()
        LocalizationManager.initialize("fr")
    }

    /** Fait tourner le logiciel le temps de [faire]. */
    private fun logicielOuvert(faire: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) {
        val surveillance = launch { lien.surveiller() }
        try {
            withTimeout(60_000) { faire() }
        } finally {
            surveillance.cancelAndJoin()
        }
    }

    /** Ce que fait une macro : écrire sa demande, la renommer, attendre la réponse. */
    private suspend fun demander(numero: String, vararg lignes: String): List<List<String>> {
        deposer(numero, *lignes)
        return attendre(numero)
    }

    private suspend fun deposer(numero: String, vararg lignes: String) {
        while (!File(echange, LienDocuments.OUVERT).exists()) delay(20)
        val provisoire = File(echange, "$numero.nouveau")
        provisoire.writeText(LienDocuments.coder(lignes.joinToString("\r\n")))
        assertTrue(provisoire.renameTo(File(echange, "$numero${LienDocuments.DEMANDE}")))
    }

    private suspend fun attendre(numero: String): List<List<String>> {
        val reponse = File(echange, "$numero${LienDocuments.REPONSE}")
        while (!reponse.exists()) delay(20)
        val texte = reponse.readText()
        assertTrue(texte.all { it.code in 32..126 }, "Une seule ligne d'ASCII")
        return LienDocuments.decoder(texte).split("\n").map { it.split("\t") }
    }

    @Test
    fun leTexteCodeRevientIntact() {
        val texte = "Énergie « 2 » \\u0041 \\ 𝄞\t≥ 3\r\nfin\u000b"
        assertEquals(texte, LienDocuments.decoder(LienDocuments.coder(texte)))
    }

    @Test
    fun insererUneValeurPuisUneFigure() = logicielOuvert {
        deposer("1", "module=word", "action=choisir")
        val fenetre = assertNotNull(lien.fenetre.first { it != null })
        assertEquals(ModeChoix.WORD, fenetre.mode)
        assertTrue(File(echange, "1${LienDocuments.RECU}").exists())
        fenetre.reponse.complete(Choix.Element("ex-rex", "", genre = Genre.VALEUR, nom = "poids"))
        val reponse = attendre("1")
        assertEquals(listOf("OK"), reponse[0])
        val code = reponse[1][1]
        assertEquals(4, code.length)
        assertEquals(listOf("dossier", code, "ex-rex", ""), reponse[2].take(4))
        assertTrue(reponse[2][4].startsWith("Rex, dernière consultation, "))
        assertEquals(listOf("valeur", code, "poids", "Poids"), reponse[3].take(4))
        assertTrue(reponse[3][4].endsWith("kg"))
        assertEquals(4, reponse.size)
        lien.fenetre.first { it == null }

        // Le même animal garde son code ; la fenêtre s'ouvre sur lui
        deposer("2", "module=powerpoint", "action=choisir", "courant=$code", reponse[2].joinToString("\t").replaceFirst("dossier\t", "dossier="))
        val seconde = assertNotNull(lien.fenetre.first { it != null })
        assertEquals("ex-rex" to "", seconde.animal to seconde.consultation)
        assertEquals(ModeChoix.POWERPOINT, seconde.mode)
        seconde.reponse.complete(Choix.Element("ex-rex", "", genre = Genre.FIGURE, nom = "couverture", largeur = 12.5))
        val figure = attendre("2").last()
        assertEquals(listOf("figure", code, "couverture"), figure.take(3))
        assertEquals("12.5", figure[5])
        assertNotNull(ImageIO.read(File(echange, figure[4])))
    }

    @Test
    fun actualiserDitCeQuiManque() = logicielOuvert {
        val r = demander(
            "3", "module=word", "action=actualiser", "dossier=aaaa\tex-rex\t\tRex", "dossier=bbbb\tdisparu\t\tMédor, 01/02/2024",
            "element=aaaa\tvaleur\tENERGIE.absente", "element=aaaa\tvaleur\tbesoin", "element=aaaa\tfigure\tpoids", "element=aaaa\tfigure\tration9.couverture",
            "element=bbbb\tvaleur\tpoids", "element=cccc\tvaleur\tpoids", "element=groupes\tfigure\tgroupes.inconnue.energie"
        )
        assertEquals("OK", r[0][0])
        assertEquals(listOf("dossier", "valeur", "absent", "valeur", "figure", "figure", "absent", "perdu", "inconnu", "perdu"), r.drop(1).map { it[0] })
        assertEquals(ABSENT, r[2][4])
        assertTrue(r[4][4].endsWith("kcal"))
        assertEquals("", r[5][5], "Largeur vide : celle du document est gardée")
        assertEquals(listOf("perdu", "bbbb", "Médor, 01/02/2024"), r[8])
        assertEquals(listOf("inconnu", "cccc", "poids"), r[9])
        assertEquals("comparaison « inconnue »", r[10][2])
    }

    @Test
    fun unTableauVoyageEnUneLigne() = logicielOuvert {
        lien.comparaisons.enregistrer(Comparaison("tous", "Tous", listOf(GroupeRations("Toutes", lien.nouvelleSource().rations().map { it.id }))))
        val r = demander(
            "10", "module=word", "action=actualiser", "dossier=aaaa\tex-mina\tex-mina-c2\tMina", "element=aaaa\ttableau\tordonnance",
            "element=aaaa\ttableau\taliments", "element=aaaa\ttableau\tplan", "element=groupes\ttableau\tgroupes.tous.energie", "element=aaaa\timage\tpoids"
        ).drop(2)
        assertEquals(listOf("tableau", "tableau", "tableau", "absent", "tableau"), r.map { it[0] })
        assertTrue(r.filter { it[0] == "tableau" }.all { it.size == 6 })
        fun rangees(i: Int) = r[i][5].split('\u001e').map { it.first() to it.drop(1).split('\u001f') }
        assertEquals("gdg", r[0][4])
        assertEquals("EGLL", rangees(0).map { it.first }.joinToString(""))
        assertEquals("2,5 sachet(s) de 60 g", rangees(0)[2].second[2])
        assertEquals("ELLT", rangees(1).map { it.first }.joinToString(""))
        rangees(1).forEach { (sorte, cellules) -> assertEquals(r[1][4].length, cellules.size, "$sorte") }
        assertEquals("g" to "L", r[2][4] to rangees(2).joinToString("") { it.first.toString() }, "Rien à montrer : une rangée qui le dit")
        assertEquals("Tous", r[4][3])

        // Chaque tableau du logiciel : autant de cellules que de colonnes, une seule dans un intertitre ou une note
        val tous = demander(
            "11", "module=word", "action=actualiser", "dossier=aaaa\tex-rex\tex-rex-c2\tRex", *NomTableau.entries.map { "element=aaaa\ttableau\t${it.cle}" }.toTypedArray()
        ).filter { it[0] == "tableau" }
        assertEquals(NomTableau.entries.map { it.cle }, tous.map { it[2] })
        tous.forEach { l ->
            l[5].split('\u001e').forEach { rangee ->
                val cellules = rangee.drop(1).split('\u001f').size
                assertEquals(if (rangee.first() in "GN") 1 else l[4].length, cellules, "${l[2]} : $rangee")
            }
        }
    }

    @Test
    fun changerDAnimalActualiseSesValeurs() = logicielOuvert {
        assertEquals(LienDocuments.ERREUR, demander("4", "module=word", "action=animal").first()[0])
        deposer("5", "module=word", "action=animal", "courant=bbbb", "dossier=aaaa\tex-rex\t\tRex", "dossier=bbbb\tex-rex\tex-rex-c1\tRex, 03/03/2025", "element=bbbb\tvaleur\tanimal")
        val fenetre = assertNotNull(lien.fenetre.first { it != null })
        assertEquals(listOf("bbbb", "aaaa"), fenetre.documents.map { it.code })
        fenetre.reponse.complete(Choix.Animal("ex-mina", "ex-mina-c2", "bbbb"))
        val r = attendre("5")
        assertEquals(listOf("courant", "bbbb"), r[1])
        assertEquals(listOf("dossier", "bbbb", "ex-mina", "ex-mina-c2"), r[2].take(4))
        assertEquals("Mina", r[3][4])
    }

    @Test
    fun renoncerEtAbandonnerFermentLaFenetre() = logicielOuvert {
        deposer("6", "module=word", "action=choisir")
        assertNotNull(lien.fenetre.first { it != null }).reponse.complete(null)
        assertEquals(listOf(listOf(LienDocuments.ANNULE)), attendre("6"))
        lien.fenetre.first { it == null }
        deposer("7", "module=word", "action=choisir")
        lien.fenetre.first { it != null }
        File(echange, "7${LienDocuments.ABANDON}").writeText("oui")
        assertEquals(LienDocuments.ANNULE, attendre("7")[0][0])
        lien.fenetre.first { it == null }
        assertEquals(LienDocuments.ERREUR, demander("8", "action=effacer")[0][0])
    }

    @Test
    fun leLogicielFermeNeLaissePasAttendre() {
        runBlocking(Dispatchers.Default) {
            val surveillance = launch { lien.surveiller() }
            deposer("9", "module=word", "action=choisir")
            lien.fenetre.first { it != null }
            surveillance.cancelAndJoin()
            assertEquals(LienDocuments.ANNULE, withTimeout(5_000) { attendre("9") }[0][0])
            assertFalse(File(echange, LienDocuments.OUVERT).exists())
            assertNull(lien.fenetre.value)
        }
    }

    @Test
    fun lesDemandesDUnDocumentLatexSontLues() {
        val texte = """
            % \vnanimal{Commentaire}
            \vnanimal{Rex} \vnfigure[width=5cm]{poids} 15 \% de \vnfigure{evolution.besoin}
            \newcommand{\essai}[1]{\vnfigure{#1}}
            \vnanimal[2025-06-16]{Rex}\vntableau{energie}\vntableau{groupes.a.energie}\vnfigure{groupes.a.energie}
            \vndossier{export}\vnfigure{couverture}
        """.trimIndent()
        assertEquals(
            listOf(
                DemandeLatex("Rex"), DemandeLatex("Rex", figure = "poids"), DemandeLatex("Rex", figure = "evolution.besoin"),
                DemandeLatex("Rex", "2025-06-16"), DemandeLatex(tableau = "groupes.a.energie"), DemandeLatex(figure = "groupes.a.energie")
            ), EcritureLatex.demandes(texte)
        )
    }

    @Test
    fun leTexteEstEchappePourLatex() {
        assertEquals("15~\\% \\& C18\\string:2 $\\geq$ 3 \\vncaractere{1F600}\\newline é", echapperLatex("15\u00a0% & C18:2 ≥ 3 😀\né"))
        assertEquals("Total : 3", echapperLatex("Total : 3"))
    }

    private val document = """
        \documentclass{article}
        \usepackage[T1]{fontenc}
        \usepackage[french]{babel}
        \usepackage{vetnutri}
        \begin{document}
        \vnanimal{Rex}
        Rex pèse \vnvaleur{poids}, besoin \vnvaleur{besoin}. \vnfigure[width=8cm]{poids}
        \vntableau{energie} \vntableau{ration1.apports} \vntableau{aliments} \vntableau{comparaison} \vntableau{animal}
        \vnanimal[2025-06-16]{Rex}
        \vntableau{ordonnance} \vntableau{plan}

        \vnvaleur{ordonnance}

        \vnanimal[2025-05-06]{Mina}
        \vnvaleur{animal} : \vnvaleur{referentiels_maladie} \vntableau{ecarts} \vntableau{ordonnance} \vnfigure{couverture.CAL+PHOS}
        \vntableau{groupes.essai.energie+PROTEINE.densite} \vnfigure{groupes.essai.energie+PROTEINE.densite}
        \end{document}
    """.trimIndent()

    @Test
    fun relierUnDocumentLatexPrepareSonDossier() = logicielOuvert {
        val tex = File(dossier, "rapport/rapport.tex").apply { parentFile.mkdirs(); writeText(document) }
        val sty = ressourceModule("vetnutri.sty")
        assertFalse("{{" in sty.replace("{{\\", ""), "Tous les textes sont traduits")
        assertEquals(1, lien.relierLatex(tex, sty).size, "La comparaison « essai » n'existe pas")
        lien.comparaisons.enregistrer(Comparaison("essai", "Essai", listOf(GroupeRations("Toutes", lien.nouvelleSource().rations().map { it.id }))))
        assertEquals(emptyList(), lien.relierLatex(tex, sty))
        val vetnutri = File(tex.parentFile, "vetnutri")
        assertFalse(File(vetnutri, "erreur.tex").exists())
        assertTrue("\\vnassocier{Mina}{2025-05-06}{mina-2025-05-06}" in File(vetnutri, "index.tex").readText())
        assertTrue(File(vetnutri, "mina-2025-05-06/figures/couverture.CAL+PHOS.pdf").isFile)
        assertTrue(File(vetnutri, "tableaux/groupes.essai.energie+PROTEINE.densite.tex").isFile)
        assertEquals(listOf(tex.absolutePath), lien.latex.liste.value)
        assertEquals(lien.latex.liste.value, DocumentsLatex(File(echange, "documents-latex.json")).liste.value)

        // Ce que fait vetnutri.sty pendant une compilation
        val reponse = File(vetnutri, "reponse.txt")
        assertEquals("0", reponse.readText().trim())
        File(tex.parentFile, "vetnutri-demande.txt").writeText("demande=1\nanimal=Personne\nconsultation=\n\nfin=\n")
        while (reponse.readText().trim() != "1") delay(20)
        assertTrue("Personne" in File(vetnutri, "erreur.tex").readText())
        // Dans le dossier de sortie d'une compilation
        val sortie = File(tex.parentFile, "build").apply { mkdirs() }
        File(sortie, "vetnutri-demande.txt").writeText("demande=0\nanimal=\nconsultation=\n\nfin=\n")
        while (reponse.readText().trim() != "0") delay(20)
    }

    /** Vraie compilation, là où LaTeX est installé. */
    @Test
    fun unDocumentLatexSeCompileLogicielOuvertPuisFerme() {
        val programmes = listOf("pdflatex", "lualatex").filter { nom -> System.getenv("PATH").split(File.pathSeparator).any { File(it, nom).canExecute() } }
        val comparaison = Comparaison("essai", "Essai", listOf(GroupeRations("Toutes", runBlocking { lien.nouvelleSource().rations().map { it.id } })))
        lien.comparaisons.enregistrer(comparaison)
        programmes.forEach { programme ->
            val tex = File(dossier, "$programme/rapport.tex").apply { parentFile.mkdirs(); writeText(document.replace("\\vnfigure{couverture", "% \n\\vnfigure{couverture")) }
            suspend fun compiler(): String = withContext(Dispatchers.IO) {
                val p = ProcessBuilder(programme, "-interaction=nonstopmode", "-halt-on-error", "rapport.tex").directory(tex.parentFile)
                    .redirectErrorStream(true).redirectOutput(File(tex.parentFile, "sortie.txt")).start()
                assertTrue(p.waitFor(50, TimeUnit.SECONDS), programme)
                val journal = File(tex.parentFile, "rapport.log").readText()
                assertEquals(0, p.exitValue(), journal.takeLast(3000))
                journal
            }
            logicielOuvert {
                lien.relierLatex(tex, ressourceModule("vetnutri.sty"))
                // Ajouté après coup : préparé pendant la compilation
                tex.writeText(tex.readText().replace("\\end{document}", "\\vnfigure{contributions.PROTEINE}\n\\end{document}"))
                val journal = compiler()
                assertFalse("vetnutri Warning" in journal, journal.lines().filter { "vetnutri Warning" in it }.toString())
                assertTrue(File(tex.parentFile, "vetnutri/mina-2025-05-06/figures/contributions.PROTEINE.pdf").isFile)
                assertEquals("0", File(tex.parentFile, "vetnutri/reponse.txt").readText().trim())
            }
            runBlocking { assertTrue("ne répond pas" in compiler().replace("\n", ""), "Logiciel fermé : le document se compile quand même") }
        }
    }
}
