package fr.vetbrain.vetnutri_mp.View.AnalNut

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SaisieQuantiteTest {
    private val enregistrees = mutableListOf<Triple<String, String, Double>>()
    private fun vers(cible: String): (String, Double) -> Unit = { id, q -> enregistrees += Triple(cible, id, q) }

    @Test
    fun quitterLeChamp_enregistreUneSeuleFois() {
        val saisie = SaisieQuantite()
        saisie.noter("r", "a", 35.0, vers("r"))
        saisie.noter("r", "a", 350.0, vers("r"))
        assertEquals("a" to 350.0, saisie.valider())
        assertNull(saisie.valider())
        assertEquals(listOf(Triple("r", "a", 350.0)), enregistrees)
    }

    @Test
    fun champVideInchangeOuAbandonne_rienNEstEnregistre() {
        val saisie = SaisieQuantite()
        assertNull(saisie.valider())
        saisie.noter("r", "a", 3.0, vers("r"))
        saisie.noter("r", "a", null, vers("r"))
        assertNull(saisie.valider())
        saisie.noter("r", "a", 3.0, vers("r"))
        saisie.oublier()
        assertNull(saisie.valider())
        assertEquals(emptyList(), enregistrees)
    }

    @Test
    fun changementDeRation_laSaisieResteALaSienne() {
        val saisie = SaisieQuantite()
        saisie.noter("r1", "a", 350.0, vers("r1"))
        saisie.suivre("r1", vers("r1 à jour"))
        saisie.suivre("r2", vers("r2"))
        saisie.valider()
        assertEquals(listOf(Triple("r1 à jour", "a", 350.0)), enregistrees)
    }
}
