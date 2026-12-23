package fr.vetbrain.vetnutri_mp.Data

import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReductionBacteriesTest {

    private fun maintien(temperature: Double, minutes: Double, type: TypeEtape = TypeEtape.PASTEURISATION) =
            simulerProcede(ProcedeFabrication(temperature, listOf(EtapeFabrication("c", type, consigne = temperature, duree = minutes))))

    private fun AnalyseBacteries.de(g: GermeCible) = germes.first { it.germe == g }

    private fun AnalyseBacteries.objectif(cle: String) = objectifs.first { it.cle == cle }.etat

    @Test
    fun reduction_aTemperatureConstante() {
        val a = AnalyseBacteries.analyser(maintien(65.0, 21.0), listOf(75.0))
        assertEquals(10.0, a.de(GermeCible.SALMONELLA).total, 1e-6)
        assertEquals(21.0 / 2.4, a.de(GermeCible.LISTERIA).total, 1e-6)
        // Un z de moins : dix fois plus vite
        assertEquals(10.0, AnalyseBacteries.analyser(maintien(65.0 + 6.57, 2.1), listOf(75.0)).de(GermeCible.SALMONELLA).total, 1e-6)
        // Sous 55 °C, rien n'est compté, même longtemps
        assertEquals(0.0, AnalyseBacteries.analyser(maintien(50.0, 600.0), listOf(75.0)).de(GermeCible.SALMONELLA).total)
    }

    /**
     * Murphy et al. (2004), doi 10.4315/0362-028x-67.7.1394 : dinde hachée, D de 55 à 70 °C. Essai
     * indépendant des constantes : le calcul doit tuer moins vite, jamais plus.
     */
    @Test
    fun constantes_plusPrudentesQuUnEssaiIndependant() {
        mapOf(GermeCible.ECOLI to (19.05 to 0.038), GermeCible.SALMONELLA to (43.10 to 0.096), GermeCible.LISTERIA to (33.11 to 0.12)).forEach { (g, d) ->
            fun calcule(t: Double) = g.d * 10.0.pow((g.temperatureReference - t) / g.z)
            assertTrue(calcule(55.0) / d.first in 1.0..3.0, "$g à 55 °C : ${calcule(55.0)}")
            assertTrue(calcule(70.0) / d.second in 1.0..8.0, "$g à 70 °C : ${calcule(70.0)}")
        }
    }

    /** 2 min à 70 °C : le repère de six réductions de Listeria, presque atteint avec des constantes plus prudentes. */
    @Test
    fun pasteurisation_repereDe70Degres() {
        val a = AnalyseBacteries.analyser(maintien(70.0, 2.0), listOf(75.0))
        assertTrue(a.de(GermeCible.LISTERIA).total in 5.0..6.0, "${a.de(GermeCible.LISTERIA).total}")
        assertEquals(CategorieReglementaire.TRANSFORME, a.categorie)
        // 70 °C ne suffit pas au règlement : 90 °C dans tout le produit
        assertEquals(EtatObjectif.NON_ATTEINT, a.objectif("t90"))
        assertEquals(EtatObjectif.ATTEINT, AnalyseBacteries.analyser(maintien(90.0, 1.0), listOf(75.0)).objectif("t90"))
        assertEquals(EtatObjectif.PAR_ANALYSE, a.objectif("salmonelles"))
        // Les spores n'ont d'objectif que dans une conserve
        assertNull(a.de(GermeCible.BOTULINUM).objectif)
        assertTrue(a.de(GermeCible.BOTULINUM).total < 0.01)
    }

    @Test
    fun conserve_douzeReductionsDesSpores() {
        val juste = AnalyseBacteries.analyser(maintien(121.1, 3.0, TypeEtape.STERILISATION), listOf(78.0))
        assertEquals(CategorieReglementaire.CONSERVE, juste.categorie)
        assertEquals(12.0 * 3.0 / 2.45, juste.de(GermeCible.BOTULINUM).total, 0.05)
        assertEquals(true, juste.de(GermeCible.BOTULINUM).atteint)
        assertEquals(listOf("fc3" to EtatObjectif.ATTEINT), juste.objectifs.map { it.cle to it.etat })
        val court = AnalyseBacteries.analyser(maintien(121.1, 2.0, TypeEtape.STERILISATION), listOf(78.0))
        assertEquals(false, court.de(GermeCible.BOTULINUM).atteint)
        assertEquals(EtatObjectif.NON_ATTEINT, court.objectif("fc3"))
    }

    @Test
    fun produitSec_nEstPasCompte() {
        val a = AnalyseBacteries.analyser(maintien(95.0, 30.0, TypeEtape.SECHAGE), listOf(8.0))
        assertEquals(0.0, a.de(GermeCible.SALMONELLA).total)
        assertEquals(listOf(0), a.etapesSeches)
        // Non compté n'est pas « non atteint » : on ne sait pas
        assertNull(a.de(GermeCible.SALMONELLA).atteint)
        // Humidités visées : l'extrudeuse travaille avant que l'eau ne parte à la filière
        val croquettes = procedeType(ProcedeType.CROQUETTES)
        val h = AnalyseBacteries.humidites(croquettes.etapes, null)
        val extrusion = croquettes.etapes.indexOfFirst { it.type == TypeEtape.EXTRUSION }
        val sechage = croquettes.etapes.indexOfFirst { it.type == TypeEtape.SECHAGE }
        assertTrue(h[extrusion]!! >= AnalyseBacteries.HUMIDITE_MINIMALE && h[sechage]!! < AnalyseBacteries.HUMIDITE_MINIMALE, "$h")
        val profil = AnalyseBacteries.analyser(simulerProcede(croquettes), h)
        assertTrue(sechage in profil.etapesSeches && extrusion !in profil.etapesSeches)
        assertEquals(true, profil.de(GermeCible.SALMONELLA).atteint)
    }

    @Test
    fun matiereAjouteeApresLaCuisson_estSignalee() {
        val procede = ProcedeFabrication(20.0, listOf(
                EtapeFabrication("c", TypeEtape.PASTEURISATION, consigne = 90.0, duree = 30.0, inertie = 3.0),
                EtapeFabrication("r", TypeEtape.REFROIDISSEMENT, consigne = 10.0, duree = 30.0, inertie = 3.0),
                EtapeFabrication("e", TypeEtape.ENROBAGE, consigne = 40.0, duree = 5.0, inertie = 3.0)
        ))
        val a = AnalyseBacteries.analyser(simulerProcede(procede), listOf(75.0, 75.0, 75.0), listOf("viande" to 0, "graisse" to 2))
        assertEquals(listOf("graisse"), a.matieresPeuTraitees)
        // Un aliment cru n'a pas de matière « ajoutée après » : rien n'y est traité
        val cru = AnalyseBacteries.analyser(maintien(4.0, 60.0, TypeEtape.REFROIDISSEMENT), listOf(70.0), listOf("viande" to 0))
        assertEquals(CategorieReglementaire.CRU, cru.categorie)
        assertEquals(emptyList(), cru.matieresPeuTraitees)
        assertEquals(1.0, cru.risqueControle, 1e-9)
    }

    @Test
    fun controle_salmonellesAttendues() {
        // 1000 par gramme, sept réductions : 0,0125 dans 125 g
        val a = AnalyseBacteries.analyser(maintien(65.0, 7.0 * 2.1), listOf(75.0), contaminationDepart = 3.0)
        assertEquals(0.0125, a.salmonellesAttendues, 1e-6)
        assertEquals(0.0124, a.risqueControle, 1e-4)
    }
}
