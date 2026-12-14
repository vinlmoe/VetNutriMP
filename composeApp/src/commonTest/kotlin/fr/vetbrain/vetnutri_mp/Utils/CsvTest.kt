package fr.vetbrain.vetnutri_mp.Utils

import kotlin.test.Test
import kotlin.test.assertEquals

class CsvTest {

    @Test
    fun texteQuiCommenceCommeUneFormuleEstNeutralise() {
        assertEquals("'=HYPERLINK(\"https://exemple.test\")", Csv.neutraliser("=HYPERLINK(\"https://exemple.test\")"))
        assertEquals("'+cmd|' /c calc'!A1", Csv.neutraliser("+cmd|' /c calc'!A1"))
        assertEquals("'-2+3", Csv.neutraliser("-2+3"))
        assertEquals("'@SUM(A1:A9)", Csv.neutraliser("@SUM(A1:A9)"))
        assertEquals("'\t=1", Csv.neutraliser("\t=1"))
        assertEquals("'\r=1", Csv.neutraliser("\r=1"))
    }

    @Test
    fun nombresEtTexteOrdinaireInchanges() {
        for (valeur in listOf("", "Rex", "E-2026-042", "12", "-12.5", "+3", "-1,5", "1e-3", "a=b", "Croquettes + pâtée")) {
            assertEquals(valeur, Csv.neutraliser(valeur), valeur)
        }
        // Un texte qui ressemble à un nombre spécial reste du texte neutralisé.
        assertEquals("'-Infinity", Csv.neutraliser("-Infinity"))
        assertEquals("'-", Csv.neutraliser("-"))
    }

    @Test
    fun champProtegeSeparateurGuillemetsEtSautsDeLigne() {
        assertEquals("Rex", Csv.champ("Rex"))
        assertEquals("\"a;b\"", Csv.champ("a;b"))
        assertEquals("a,b", Csv.champ("a,b"))
        assertEquals("\"a,b\"", Csv.champ("a,b", separateur = ','))
        assertEquals("\"dit \"\"oui\"\"\"", Csv.champ("dit \"oui\""))
        assertEquals("\"ligne 1\nligne 2\"", Csv.champ("ligne 1\nligne 2"))
        assertEquals("\"Rex\"", Csv.champ("Rex", toujoursEntreGuillemets = true))
        assertEquals("\"'=1+1;2\"", Csv.champ("=1+1;2"))
    }

    @Test
    fun relectureRetireLaNeutralisation() {
        for (valeur in listOf("=A1", "+ de protéines", "-light", "@home", "Rex", "'apostrophe", "12")) {
            assertEquals(valeur, Csv.retirerNeutralisation(Csv.neutraliser(valeur)), valeur)
        }
    }
}
