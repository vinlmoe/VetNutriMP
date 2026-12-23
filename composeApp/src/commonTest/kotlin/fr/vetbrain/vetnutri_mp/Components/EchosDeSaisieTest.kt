package fr.vetbrain.vetnutri_mp.Components

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EchosDeSaisieTest {

    @Test
    fun retourEnRetardNEffacePasLaLettreSuivante() {
        val echos = EchosDeSaisie()
        assertTrue(echos.emettre("p", ""))
        assertTrue(echos.emettre("po", ""))
        assertTrue(echos.emettre("pou", ""))
        // L'écran rend « p » puis « pou » alors que « poul » est déjà affiché
        assertFalse(echos.remplace("p", "pou"))
        assertTrue(echos.emettre("poul", "p"))
        assertFalse(echos.remplace("pou", "poul"))
        assertFalse(echos.remplace("poul", "poul"))
    }

    @Test
    fun effacerParLEcranRemplaceLeTexte() {
        val echos = EchosDeSaisie()
        assertTrue(echos.emettre("riz", ""))
        assertFalse(echos.remplace("riz", "riz"))
        assertTrue(echos.remplace("", "riz"), "bouton effacer")
        // Après un remplacement, le même texte se retape et repart
        assertTrue(echos.emettre("riz", ""))
        assertFalse(echos.emettre("riz", ""), "déjà transmis")
    }
}
