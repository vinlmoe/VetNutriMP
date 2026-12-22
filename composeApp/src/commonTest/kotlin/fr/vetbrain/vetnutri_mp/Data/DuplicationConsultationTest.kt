package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Data.PoidsChien.SelectionRationsPrevision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/** Une consultation dupliquée ne désigne plus rien de l'original. */
class DuplicationConsultationTest {

    private val original =
            ConsultationEv(
                    uuid = "c",
                    date = LocalDate(2026, 1, 5),
                    weight = 12.0,
                    versionEnLigne = 4L,
                    versionsLignesEnLigne = mapOf("RATIONS" to mapOf("p" to 2L)),
                    prescriptionSelectedRationIds = mutableListOf("e1", "disparue"),
                    selectionPrevisionPoids = SelectionRationsPrevision(listOf("autre"), listOf("p"), true),
                    rations =
                            mutableListOf(
                                    // Étape placée avant sa ration parente : l'ordre ne compte pas
                                    Ration(uuid = "e1", idConsult = "c", name = "Étape", refRationParente = "p", poids = 20.0),
                                    Ration(
                                            uuid = "p", idConsult = "c", name = "Principale",
                                            alimentMutableList = mutableListOf(
                                                    AlimentRation(uuid = "a", refAlimUnif = "x", quantite = 100.0, refRation = "p"))
                                    ),
                                    Ration(uuid = "autre", idConsult = "c", name = "Autre", actual = true)
                            )
            )

    @Test
    fun liensEntreRations_traduitsVersLaCopie() {
        val copie = original.dupliquer(LocalDate(2026, 12, 22))
        fun id(nom: String) = copie.rations.single { it.name == nom }.uuid

        assertEquals(id("Principale"), copie.rations.single { it.name == "Étape" }.refRationParente)
        assertNull(copie.rations.single { it.name == "Autre" }.refRationParente)
        assertEquals(listOf(id("Étape")), copie.prescriptionSelectedRationIds.toList())
        assertEquals(
                SelectionRationsPrevision(listOf(id("Autre")), listOf(id("Principale")), true),
                copie.selectionPrevisionPoids
        )
        assertEquals(id("Principale"), copie.rations.single { it.name == "Principale" }.alimentMutableList.single().refRation)
        assertTrue(PlanEvolutif.aUnPlan(copie, copie.rations.single { it.name == "Principale" }))
    }

    @Test
    fun nouveauxIdentifiants_etOriginalIntact() {
        val copie = original.dupliquer(LocalDate(2026, 12, 22))
        val anciens = setOf("c", "e1", "p", "autre", "a")
        val nouveaux =
                listOf(copie.uuid) + copie.rations.map { it.uuid } +
                        copie.rations.flatMap { r -> r.alimentMutableList.map { it.uuid } }
        assertTrue(nouveaux.none { it in anciens })
        assertTrue(copie.rations.all { it.idConsult == copie.uuid })
        assertEquals(LocalDate(2026, 12, 22), copie.date)
        assertNull(copie.versionEnLigne)
        assertNull(copie.versionsLignesEnLigne)
        copie.prescriptionSelectedRationIds.clear()
        copie.rations.clear()
        assertEquals("p", original.rations.first().refRationParente)
        assertEquals(2, original.prescriptionSelectedRationIds.size)
    }
}
