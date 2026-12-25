package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import kotlin.math.exp
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConservationTest {

    private fun reste(n: NutrientVitam, mois: Double, temperature: Double) = VitesseConservation.pour(n.label)!!.retention(ConservationProduit(mois, temperature))

    /** Vitesse (par mois) aux moindres carrés sur le logarithme de ce qui reste de la teneur initiale. */
    private fun pente(mois: List<Double>, teneurs: List<Double>): Double =
            mois.indices.sumOf { mois[it] * ln(teneurs.first() / teneurs[it]) } / mois.sumOf { it * it }

    /** Mooney (2016) : croquettes à 50 °C (semaines) et à 20 °C (mois). */
    @Test
    fun vitesses_ajusteesSurLesTeneursPubliees() {
        val semaines = listOf(0.0, 3.0, 6.0, 12.0, 18.0, 24.0).map { it * 7.0 / 30.44 }
        fun k(n: NutrientVitam) = VitesseConservation.pour(n.label)!!
        assertEquals(pente(semaines, listOf(172442.0, 108192.0, 71033.0, 24687.0, 7633.0, 2743.0)), k(NutrientVitam.VITA).parMois50, 0.005)
        assertEquals(pente(semaines, listOf(25.7, 22.1, 18.2, 8.2, 3.7, 1.8)), k(NutrientVitam.VITB1).parMois50, 0.005)
        assertEquals(pente(semaines, listOf(960.6, 1092.6, 930.4, 943.6, 904.9, 856.7)), k(NutrientVitam.VITE).parMois50, 0.002)
        // D3 : la dernière valeur remonte, elle est écartée
        assertEquals(pente(semaines.dropLast(1), listOf(7821.8, 5692.5, 4001.4, 2124.8, 1656.1)), k(NutrientVitam.VITD).parMois50, 0.005)
        assertEquals(pente(listOf(0.0, 3.0, 6.0, 12.0, 18.0, 24.0), listOf(100.0, 153.0, 74.0, 109.0, 58.0, 78.0)), k(NutrientVitam.VITD).parMois20, 0.002)
        // Acide folique : la valeur de la sixième semaine, double de la première, est écartée
        assertEquals(pente(semaines.filterIndexed { i, _ -> i != 2 }, listOf(1.97, 2.03, 1.64, 1.42, 0.67)), k(NutrientVitam.VITB9).parMois50, 0.005)
        assertEquals(pente(listOf(0.0, 3.0, 6.0, 12.0, 18.0, 24.0), listOf(172442.0, 119939.0, 133721.0, 85734.0, 58920.0, 87658.0)), k(NutrientVitam.VITA).parMois20, 0.002)
        // DiSabatino et al. (2021) : environ 95 % de la thiamine à 12 mois
        assertEquals(0.95, reste(NutrientVitam.VITB1, 12.0, 24.0), 0.04)
    }

    /** Dainton et al. (2022), doi 10.3389/fvets.2022.1090695 : boîte pour chat dont la thiamine vient du seul prémélange, six mois en entrepôt. */
    @Test
    fun thiamineDUnAlimentHumide_perdueCommeEnBoite() {
        val boite = assertNotNull(VitesseConservation.pour(NutrientVitam.VITB1.label, humide = true))
        assertEquals(1.0 - 0.178, boite.retention(ConservationProduit(6.0, 20.0)), 0.005)
        // 20 kcal/mol, entre les 18 et 21 mesurées en solution à pH 6 (Voelker et al., 2021)
        val rapport = exp(20.0 * 4184.0 / 8.314 * (1.0 / 293.15 - 1.0 / 323.15))
        assertEquals(rapport, boite.parMois50 / boite.parMois20, 0.5)
        assertTrue(boite.valable && boite.parMois20 > VitesseConservation.pour(NutrientVitam.VITB1.label)!!.parMois20)
        // Aucune mesure en boîte pour les autres : la vitesse des croquettes reste
        assertEquals(VitesseConservation.pour(NutrientVitam.VITA.label), VitesseConservation.pour(NutrientVitam.VITA.label, humide = true))
        assertNull(VitesseConservation.pour(NutrientVitam.VITB12.label, humide = true))
        assertTrue(ActiviteEau.estHumide(78.0) && !ActiviteEau.estHumide(ActiviteEau.HUMIDITE_MAX) && !ActiviteEau.estHumide(8.0))
    }

    @Test
    fun retention_selonLaDureeEtLaTemperature() {
        assertEquals(1.0, reste(NutrientVitam.VITA, 0.0, 50.0))
        assertEquals(exp(-0.043 * 12.0), reste(NutrientVitam.VITA, 12.0, 20.0), 1e-9)
        assertTrue(reste(NutrientVitam.VITA, 6.0, 35.0) in reste(NutrientVitam.VITA, 6.0, 50.0)..reste(NutrientVitam.VITA, 6.0, 20.0))
        // Aucun gain au froid n'a été mesuré : aucun n'est compté
        assertEquals(reste(NutrientVitam.VITA, 12.0, 20.0), reste(NutrientVitam.VITA, 12.0, -20.0))
        assertNull(VitesseConservation.pour(NutrientVitam.VITB12.label))
        assertTrue(!ConservationProduit(-1.0).valable && !ConservationProduit(12.0, Double.NaN).valable && !ConservationProduit(0.0).agit)
        assertTrue(VitesseConservation.PAR_DEFAUT.all { it.valable })
    }

    /** Silva et al. (2025) : six croquettes, à 30 °C. */
    @Test
    fun activiteDeLEau_dUnAlimentSec() {
        val a = assertNotNull(ActiviteEau.depuisHumidite(8.0))
        assertEquals(0.576, a.moyenne, 0.005)
        assertTrue(a.minimum in 0.54..a.moyenne && a.maximum in a.moyenne..0.62)
        assertEquals(8.42, ActiviteEau.humiditePour(ActiviteEau.SEUIL_SUR), 0.05)
        assertEquals(0.73, ActiviteEau.depuisHumidite(12.0)!!.moyenne, 0.01)
        assertNull(ActiviteEau.depuisHumidite(78.0))
        assertNull(ActiviteEau.depuisHumidite(0.0))
    }
}
