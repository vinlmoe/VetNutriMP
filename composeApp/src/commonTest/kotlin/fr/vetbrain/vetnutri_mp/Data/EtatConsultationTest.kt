package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.VariableKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class EtatConsultationTest {
    private val jour = LocalDate(2026, 12, 22)
    private val croissance = ReferenceEv(uuid = "ref", nom = "Croissance")
            .apply { equationBEE = Equation(equationScript = "(254-135*BW/AW)*BW^0.75") }

    @Test
    fun consultationVide_ditToutCeQuiManque() {
        val m = ConsultationEv(uuid = "c").copy(date = null, weight = null).manques(emptyList())
        assertTrue(m.date && m.poids && m.referentiel)
    }

    @Test
    fun variableDuReferentiel_manquanteTantQuElleNEstPasSaisie() {
        val c = ConsultationEv(uuid = "c", date = jour, weight = 5.0, referenceGeneraleId = "ref")
        assertEquals(listOf(VariableKind.AdultWeight), c.manques(listOf(croissance)).variables)
        assertTrue(c.manques(emptyList()).complete, "référentiels pas encore lus : rien d'inventé")
        val saisie = c.copy(suppVarp = mutableListOf(SupplementalvariableP(variable = VariableKind.AdultWeight, varue = 25.0)))
        assertTrue(saisie.manques(listOf(croissance)).complete)
    }

    @Test
    fun troupeau_lesGroupesRemplacentPoidsEtReferentiel() {
        val c = ConsultationEv(uuid = "c", date = jour)
        assertTrue(c.manques(emptyList(), emptyList()).complete)
        assertEquals(listOf("Chiots"), c.manques(emptyList(), listOf("Chiots")).groupes)
    }

    @Test
    fun suivi_reprendTraitementMaisPasLesMesures() {
        val origine = ConsultationEv(
                uuid = "c", date = LocalDate(2026, 11, 3), weight = 12.0, idealWeight = 10.0, BCS = 7,
                observation = "Boiterie", referenceGeneraleId = "ref", k1Value = 0.8,
                rations = mutableListOf(Ration(uuid = "r", idConsult = "c", name = "Ménagère"))
        )
        val suivi = origine.consultationDeSuivi(jour)
        assertEquals(jour, suivi.date)
        assertNull(suivi.weight)
        assertNull(suivi.BCS)
        assertEquals("", suivi.observation)
        assertEquals(listOf(10.0, 0.8), listOf(suivi.idealWeight, suivi.k1Value))
        assertEquals(listOf("Ménagère"), suivi.rations.map { it.name })
        assertTrue(suivi.uuid != "c" && suivi.manques(emptyList()).poids)
        assertEquals(12.0, origine.weight)
        assertEquals(12.0 to LocalDate(2026, 11, 3), dernierPoidsConnu(listOf(origine), suivi))
    }

    @Test
    fun dernierPoids_ignoreLesConsultationsPosterieures() {
        fun c(id: String, mois: Int, poids: Double?) = ConsultationEv(uuid = id, date = LocalDate(2026, mois, 1), weight = poids)
        val toutes = listOf(c("a", 3, 10.0), c("b", 5, 11.0), c("s", 6, null), c("z", 9, 14.0))
        assertEquals(11.0, dernierPoidsConnu(toutes, toutes[2])?.first)
        assertNull(dernierPoidsConnu(toutes, toutes[0]))
    }
}
