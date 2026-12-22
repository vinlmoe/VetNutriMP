package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProcedeThermiqueTest {

    private fun palier(temperature: Double, duree: Double, type: TypeEtape = TypeEtape.STERILISATION) =
            EtapeFabrication(type = type, consigne = temperature, duree = duree)

    private fun simuler(vararg etapes: EtapeFabrication, initiale: Double = 20.0) =
            simulerProcede(ProcedeFabrication(initiale, etapes.toList()))

    @Test
    fun f0_palierA121_1_vautSaDuree() {
        assertEquals(12.0, simuler(palier(121.1, 12.0)).f0, 1e-9)
        // 10 °C de moins : dix fois moins d'effet
        assertEquals(1.2, simuler(palier(111.1, 12.0)).f0, 1e-9)
        assertEquals(2.0, simuler(palier(70.0, 2.0)).p70, 1e-9)
    }

    @Test
    fun f0_monteeLineaire_egaleLIntegraleExacte() {
        // De 101,1 à 121,1 °C en 20 min : ∫ 10^((T−121,1)/10) dt = 10/ln10 × (1 − 10⁻²)
        val e = EtapeFabrication(type = TypeEtape.STERILISATION, consigne = 121.1, montee = 20.0, duree = 0.0)
        val attendu = 10.0 / kotlin.math.ln(10.0) * (1 - 0.01)
        assertEquals(attendu, simuler(e, initiale = 101.1).f0, 1e-9)
    }

    @Test
    fun produit_suitLeMilieuAvecSonInertie() {
        val profil = simuler(EtapeFabrication(type = TypeEtape.CUISSON, consigne = 100.0, duree = 30.0, inertie = 10.0))
        profil.points.filter { it.temps > 0 }.forEach { p ->
            assertEquals(100.0 - 80.0 * exp(-p.temps / 10.0), p.produit, 1e-9)
        }
        // Montée : régime établi en retard de pente × inertie
        val rampe = simuler(EtapeFabrication(type = TypeEtape.CUISSON, consigne = 220.0, montee = 200.0, duree = 0.0, inertie = 10.0))
        assertEquals(220.0 - 10.0, rampe.points.last().produit, 1e-6)
    }

    @Test
    fun courbe_continueEntreEtapesEtBornesExactes() {
        ProcedeType.entries.forEach { type ->
            val procede = procedeType(type)
            assertTrue(procede.etapes.all { erreursEtape(it).isEmpty() }, type.name)
            val profil = simulerProcede(procede)
            assertEquals(procede.etapes.sumOf { it.dureeTotale }, profil.dureeTotale, 1e-9)
            profil.points.zipWithNext { a, b ->
                assertTrue(b.temps >= a.temps)
                if (procede.etapes[b.etape].inertie > 0 && a.etape != b.etape) assertEquals(a.produit, b.produit, 1e-9)
            }
        }
    }

    @Test
    fun procedesTypes_atteignentLeurObjectifSanitaire() {
        assertTrue(simulerProcede(procedeType(ProcedeType.HUMIDE)).f0 > ProfilThermique.F0_MINIMAL)
        assertTrue(simulerProcede(procedeType(ProcedeType.PASTEURISE)).p70 > ProfilThermique.P70_REPERE)
        assertTrue(FabricantAliment.avisProcede(procedeType(ProcedeType.HUMIDE), simulerProcede(procedeType(ProcedeType.HUMIDE))).isEmpty())
        val court = procedeType(ProcedeType.HUMIDE).let { p ->
            p.copy(etapes = p.etapes.map { if (it.type == TypeEtape.STERILISATION) it.copy(duree = 5.0) else it })
        }
        assertEquals("f0Insuffisant", FabricantAliment.avisProcede(court, simulerProcede(court)).single().cle)
    }

    @Test
    fun retention_uneDureeDPerd90Pourcent() {
        val c = CinetiqueNutriment("X", dReference = 60.0, temperatureReference = 121.0, z = 25.0, perteExtrusion = 30.0)
        assertEquals(0.1, c.retentions(simuler(palier(121.0, 60.0))).single(), 1e-9)
        assertEquals(0.1, c.retentions(simuler(palier(146.0, 6.0))).single(), 1e-9)
        // L'extrusion ajoute sa perte propre
        assertEquals(0.1 * 0.7, c.retentions(simuler(palier(121.0, 60.0, TypeEtape.EXTRUSION))).single(), 1e-9)
        assertEquals(1.0, c.copy(active = false).retentions(simuler(palier(121.0, 60.0))).single())
        assertEquals(1.0, c.copy(dReference = -1.0).retentions(simuler(palier(121.0, 60.0))).single())
    }

    @Test
    fun courbeRetention_finitSurLeProduitDesEtapes() {
        val profil = simulerProcede(procedeType(ProcedeType.CROQUETTES))
        CinetiqueNutriment.PAR_DEFAUT.filter { it.active }.forEach { c ->
            val parEtape = c.retentions(profil)
            for (depuis in profil.etapes.indices) {
                val attendu = parEtape.drop(depuis).fold(1.0) { a, b -> a * b }
                val courbe = c.courbeRetention(profil, depuis)
                assertEquals(attendu, courbe.last(), 1e-9, "${c.nutriment} depuis $depuis")
                assertTrue(courbe.toList().zipWithNext().all { (a, b) -> b <= a + 1e-12 }, c.nutriment)
            }
        }
    }

    /**
     * Les paramètres proposés redonnent les observations dont ils viennent : thiamine d'un aliment
     * pour chat stérilisé à 121 °C (5,11 mg/kg à 45 min, 2,53 à 90 min dans un essai, 2,96 dans un
     * autre), folates (75 % détruits en 20 min à 120 °C).
     */
    @Test
    fun parametresProposes_redonnentLesObservations() {
        fun reste(label: String, temperature: Double, duree: Double): Double =
                CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == label }.retentions(simuler(palier(temperature, duree))).single()
        val thiamine = reste(NutrientVitam.VITB1.label, 121.0, 45.0)
        assertTrue(thiamine in (2.53 / 5.11 - 0.02)..(2.96 / 5.11 + 0.02), "thiamine $thiamine")
        assertEquals(0.25, reste(NutrientVitam.VITB9.label, 120.0, 20.0), 0.01)
        // Riboflavine : D = 3268, 540 et 109 min à 90, 120 et 140 °C
        listOf(90.0 to 3268.0, 120.0 to 540.0, 140.0 to 109.0).forEach { (t, d) ->
            val modele = 540.0 * 10.0.pow((120.0 - t) / 34.0)
            assertTrue(abs(modele / d - 1.0) < 0.3, "riboflavine à $t °C : $modele")
        }
    }

    @Test
    fun bilan_conserveLaMatiereSeche() {
        val etapes = listOf(
                EtapeFabrication(type = TypeEtape.MELANGE, consigne = 20.0, duree = 1.0),
                EtapeFabrication(type = TypeEtape.EXTRUSION, consigne = 120.0, duree = 1.0, humiditeSortie = 25.0),
                EtapeFabrication(type = TypeEtape.SECHAGE, consigne = 90.0, duree = 1.0, humiditeSortie = 8.0),
                EtapeFabrication(type = TypeEtape.ENROBAGE, consigne = 40.0, duree = 1.0)
        )
        val farine = EntreeMatiere("f", "farine", 90.0, 9.0)
        val graisse = EntreeMatiere("g", "graisse", 10.0, 0.0)
        val bilan = bilanMatiere(etapes, listOf(listOf(farine), emptyList(), emptyList(), listOf(graisse)))
        assertEquals(90.0, bilan[0].masse, 1e-9)
        assertEquals(81.0 / 0.75, bilan[1].masse, 1e-9)
        assertEquals(81.0 / 0.75 - 90.0, bilan[1].eauAjoutee, 1e-9)
        assertEquals(81.0 / 0.92, bilan[2].masse, 1e-9)
        assertEquals(81.0 / 0.75 - 81.0 / 0.92, bilan[2].eauRetiree, 1e-9)
        assertEquals(81.0 / 0.92 + 10.0, bilan[3].masse, 1e-9)
        assertEquals(91.0, bilan[3].masse * (1 - bilan[3].humidite / 100), 1e-9)
        assertTrue(bilan.none { it.humiditeHorsPortee })
    }

    @Test
    fun bilan_signaleUneHumiditeQueLEtapeNePeutPasAtteindre() {
        val etapes = listOf(EtapeFabrication(type = TypeEtape.MELANGE, consigne = 20.0, duree = 1.0, humiditeSortie = 20.0))
        val bilan = bilanMatiere(etapes, listOf(listOf(EntreeMatiere("v", "viande", 100.0, 70.0)))).single()
        assertTrue(bilan.humiditeHorsPortee)
        assertEquals(70.0, bilan.humidite, 1e-9)
        assertEquals(100.0, bilan.masse, 1e-9)
    }
}
