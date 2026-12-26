package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import fr.vetbrain.vetnutri_mp.DataBase.LecteurLignesRoom
import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Sync.FauxServeur
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Version web : mêmes graphiques, tableaux et valeurs que sur ordinateur, copiés sans lien pour le logiciel où on les colle. */
class CopieEnLigneTest {
    private val travail = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val comparaisons = Comparaisons(CarnetEnMemoire())

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    @AfterTest
    fun nettoyer() = travail.cancel()

    private fun fenetre(animal: String, consultation: String? = null, onglet: OngletChoix = OngletChoix.FIGURE) = ChoixModulesViewModel(
        DemandeChoix(ModeChoix.COPIE, animal, consultation, onglet = onglet), { SourceEnLigne(page) }, comparaisons, travail
    )

    private suspend fun ChoixModulesViewModel.attendre(condition: (EtatChoix) -> Boolean): EtatChoix =
        withTimeout(30_000) { etat.first { it.erreur != null || condition(it) } }.also { assertNull(it.erreur) }

    @Test
    fun lEspaceEnLigneDonneLesMemesContenusQueLaBaseDeLOrdinateur() = runBlocking {
        val bureau = SourceBureau(BaseDocuments.base)
        val web = SourceEnLigne(page)
        assertEquals(bureau.animaux().sortedBy { it.id }, web.animaux().sortedBy { it.id })
        assertEquals(bureau.rations().map { it.id to it.animalId }.toSet(), web.rations().map { it.id to it.animalId }.toSet())
        assertEquals(bureau.rations().associate { r -> r.id to r.aliments.split(' ').sorted() }, web.rations().associate { r -> r.id to r.aliments.split(' ').sorted() })
        for (a in bureau.animaux().filter { it.consultations > 0 }) {
            assertEquals(bureau.consultations(a.id), web.consultations(a.id), a.nom)
            for (c in bureau.consultations(a.id)) {
                val attendu = bureau.dossier(a.id, c.id)
                val lu = web.dossier(a.id, c.id)
                assertEquals(attendu.valeurs(), lu.valeurs(), "${a.nom} ${c.date}")
                NomTableau.entries.forEach { assertEquals(attendu.tableau(it.cle), lu.tableau(it.cle), "${a.nom} ${c.date} ${it.cle}") }
            }
        }
    }

    @Test
    fun chaqueLogicielRecoitCeQuIlSaitLire() = runBlocking {
        val f = fenetre("ex-rex", "ex-rex-c2")
        f.attendre { it.apercu is Apercu.Image }
        f.choisirFigure(NomFigure.COUVERTURE)
        val figure = f.attendre { (it.apercu as? Apercu.Image)?.donnees != null && it.figure == NomFigure.COUVERTURE && it.apercu is Apercu.Image }
        assertIs<Copie.Image>(figure.copie(Destination.OFFICE))
        val tikz = assertIs<Copie.Texte>(figure.copie(Destination.LATEX)).texte
        assertTrue("\\begin{tikzpicture}" in tikz && "\\resizebox{14cm}" in tikz, tikz.take(300))
        assertTrue(assertIs<Copie.Texte>(figure.copie(Destination.R)).texte.contains("data.frame("))
        verifierLatex(tikz)

        f.choisirOnglet(OngletChoix.TABLEAU)
        val tableau = f.attendre { it.apercu is Apercu.Tableau }
        val office = assertIs<Copie.Texte>(tableau.copie(Destination.OFFICE))
        assertTrue("<table" in assertNotNull(office.html) && '\t' in office.texte)
        verifierLatex(assertIs<Copie.Texte>(tableau.copie(Destination.LATEX)).texte)

        f.choisirOnglet(OngletChoix.VALEUR)
        f.choisirValeur("besoin")
        val valeur = f.attendre { it.apercu is Apercu.Texte && it.valeur == "besoin" }
        val besoin = assertIs<Apercu.Texte>(valeur.apercu)
        assertEquals(besoin.texte, assertIs<Copie.Texte>(valeur.copie(Destination.OFFICE)).texte)
        assertEquals(besoin.valeur, assertIs<Copie.Texte>(valeur.copie(Destination.R)).texte.toDouble())
        f.choisirValeur("animal")
        assertEquals("\"Rex\"", assertIs<Copie.Texte>(f.attendre { (it.apercu as? Apercu.Texte)?.texte == "Rex" }.copie(Destination.R)).texte)
    }

    /** Rien de ce qui est collé ne demande le module LaTeX : couleurs définies, accolades fermées. */
    private fun verifierLatex(code: String) {
        assertFalse("\\vn" in code, code)
        assertEquals(code.replace("\\{", "").count { it == '{' }, code.replace("\\}", "").count { it == '}' }, code)
        val definies = Regex("""\\definecolor\{(\w+)}""").findAll(code).mapTo(HashSet()) { it.groupValues[1] }
        val citees = Regex("vetnutri[a-z]{2}").findAll(code).mapTo(HashSet()) { it.value }
        assertEquals(definies, citees)
    }

    @Test
    fun unTableauDevientDesColonnesR() {
        val t = TableauModule(
            "Apports", listOf(Colonne("Nutriment"), Colonne("Apport\n(g)", true), Colonne("Note")),
            listOf(LigneTableau(listOf("Protéines \"brutes\"", "1\u00a0234,5", ABSENT), groupe = "Macro"), LigneTableau(listOf("Calcium", "≥0,8", "a\\b")), LigneTableau(listOf("Eau", ABSENT, "−"))), listOf("Note de bas")
        )
        assertEquals(
            """
            # Apports
            # Note de bas
            vetnutri <- data.frame(
              "Groupe" = c("Macro", "Macro", "Macro"),
              "Nutriment" = c("Protéines \"brutes\"", "Calcium", "Eau"),
              "Apport (g)" = c(1234.5, 0.8, NA),
              "Apport (g) (minimum)" = c(FALSE, TRUE, FALSE),
              "Note" = c(NA, "a\\b", "−"),
              check.names = FALSE
            )

            """.trimIndent(), t.codeR()
        )
    }

    @Test
    fun uneComparaisonDeGroupesSeCopieAvecChaqueRation() = runBlocking {
        val f = fenetre("ex-rex", onglet = OngletChoix.GROUPES)
        val rations = f.attendre { it.rations != null && it.animal != null }.rationsProposees
        rations.take(2).forEach { f.basculerRation(it.id) }
        val etat = f.attendre { it.apercu is Apercu.Image && it.comparaison.groupes.sumOf { g -> g.rations.size } == 2 }
        val donnees = assertNotNull((etat.apercu as Apercu.Image).donnees)
        assertEquals(2 * etat.valeursGroupes.size, donnees.lignes.size)
        assertTrue("\"valeur\" = c(" in assertIs<Copie.Texte>(etat.copie(Destination.R)).texte)
        verifierLatex(assertIs<Copie.Texte>(etat.copie(Destination.LATEX)).texte)
        assertFalse(comparaisons.lire().isEmpty(), "Gardée tant que la page est ouverte")
    }

    /** Toutes les figures et tous les tableaux, écrits en LaTeX et en R ; VETNUTRI_MODULES_SORTIE les garde pour les compiler. */
    @Test
    fun toutSEcritEnLatexEtEnR() = runBlocking {
        val source = SourceEnLigne(page)
        val latex = StringBuilder()
        val r = StringBuilder()
        for (a in source.animaux().filter { it.consultations > 0 }) {
            val d = source.dossier(a.id, "")
            val historique = d.consultations.map { source.dossier(a.id, it.uuid) }
            for (n in NomFigure.entries) {
                val figure = d.figure(if (n == NomFigure.EVOLUTION) "evolution.energie" else n.cle) { historique } ?: continue
                latex.append(figure.tikz(14.0).also(::verifierLatex)).append("\n\n")
            }
            for (n in NomTableau.entries) {
                val t = d.tableau(n.cle) ?: continue
                latex.append(t.latex(seul = true).also(::verifierLatex)).append("\n\n")
                r.append(t.codeR()).append("stopifnot(nrow(vetnutri) == ${t.lignes.size})\n")
            }
        }
        assertTrue(latex.length > 10_000 && r.length > 1_000)
        System.getenv("VETNUTRI_MODULES_SORTIE")?.let {
            File(it, "copie-web.tex").writeText(
                "\\documentclass{article}\n\\usepackage[a4paper,margin=2cm]{geometry}\n\\usepackage[utf8]{inputenc}\n\\usepackage[T1]{fontenc}\n\\usepackage[french]{babel}\n" +
                    "\\usepackage{tikz}\n\\usepackage{array,booktabs,longtable,tabularx}\n\\begin{document}\n$latex\\end{document}\n"
            )
            File(it, "copie-web.R").writeText(r.toString())
        }
        Unit
    }

    /** Sur ordinateur et sur téléphone ; VETNUTRI_MODULES_SORTIE garde les images. */
    @Test
    fun laFenetreSeDessine() = runBlocking {
        val fil = coroutineContext[ContinuationInterceptor]!!
        val f = fenetre("ex-rex", "ex-rex-c2")
        f.attendre { it.apercu is Apercu.Image }
        f.choisirFigure(NomFigure.COUVERTURE)
        f.attendre { it.apercu is Apercu.Image && it.figure == NomFigure.COUVERTURE }
        for ((l, h) in listOf(1240 to 780, 390 to 800)) {
            val scene = ImageComposeScene(l, h, Density(1f), fil) { VetNutriTheme { ContenuEnLigne(f) {} } }
            try {
                repeat(8) { scene.render(it * 100_000_000L); delay(40) }
                val image = scene.render(1_000_000_000L)
                assertEquals(l, image.width)
                System.getenv("VETNUTRI_MODULES_SORTIE")?.let { File(it, "fenetre-web-$l.png").writeBytes(image.encodeToData()!!.bytes) }
            } finally {
                scene.close()
            }
        }
    }

    internal companion object {
        /** Serveur dont l'espace contient la base d'exemple ; des aliments, seulement ceux que citent les rations. */
        fun serveurExemple(): FauxServeur = runBlocking {
            val serveur = FauxServeur()
            val lecteur = LecteurLignesRoom(BaseDocuments.base)
            val utiles = lecteur.readRows("ALIMENTS").mapTo(HashSet()) { it["refAlimUnif"] }
            for (table in TablesSynchronisees.tables) {
                if (table.nom.startsWith("ALIMENT_BIBLIO") || table.nom.startsWith("ALIMENTS_RECETTES")) continue
                val aliment = when {
                    table.nom == "FOOD" -> "uuid"
                    table.parent?.table == "FOOD" -> table.parent!!.colonne
                    else -> null
                }
                lecteur.forEachRow(table.nom) { ligne ->
                    if (aliment == null || ligne[aliment] in utiles) {
                        serveur.ecrireDirectement(table.nom, JsonObject(ligne.filterKeys { it !in table.colonnesIgnorees }.mapValues { (_, v) -> json(v) }))
                    }
                }
            }
            serveur
        }

        val page: ConteneurWeb by lazy {
            val serveur = serveurExemple()
            ConteneurWeb(serveur.client(), "http://serveur.test").also {
                runBlocking {
                    it.api.connecter("veto@test.invalid", "secret")
                    it.magasin.charger(serveur.espace)
                }
            }
        }

        private fun json(v: Any?) = when (v) {
            null -> JsonNull
            is Number -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }
    }
}
