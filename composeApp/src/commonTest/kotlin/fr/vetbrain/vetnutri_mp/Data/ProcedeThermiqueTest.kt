package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
                // Seule la filière d'une extrudeuse change la température d'un coup : l'eau s'y évapore
                if (procede.etapes[a.etape].type == TypeEtape.EXTRUSION && a.etape != b.etape) assertTrue(b.produit < 100.0 && b.produit < a.produit)
                else if (procede.etapes[b.etape].inertie > 0 && a.etape != b.etape) assertEquals(a.produit, b.produit, 1e-9)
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

    private val croquettes = simulerProcede(procedeType(ProcedeType.CROQUETTES))
    private val thiamine = CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == NutrientVitam.VITB1.label }
    private fun perte(c: CinetiqueNutriment, profil: ProfilThermique = croquettes) = CinetiqueNutriment.perteCumulee(c.retentions(profil))

    @Test
    fun perteTotaleSaisie_seRepartitCommeLeCalcul() {
        val calculees = thiamine.retentions(croquettes)
        val saisie = thiamine.copy(mode = ModePerte.TOTALE, perteTotale = 40.0)
        val r = saisie.retentions(croquettes)
        assertEquals(40.0, perte(saisie), 1e-9)
        // Même part de la perte à chaque étape, sur l'échelle où les pertes s'ajoutent
        val rapport = ln(0.6) / calculees.sumOf { ln(it) }
        r.indices.forEach { assertEquals(rapport * ln(calculees[it]), ln(r[it]), 1e-9) }
        // La valeur du calcul, saisie, ne change rien
        thiamine.copy(mode = ModePerte.TOTALE, perteTotale = perte(thiamine)).retentions(croquettes)
                .forEachIndexed { i, x -> assertEquals(calculees[i], x, 1e-9) }
        // Constantes illisibles : la perte totale reste utilisable
        assertEquals(40.0, perte(saisie.copy(dReference = Double.NaN)), 1e-9)
    }

    @Test
    fun perteTotaleSansConstantes_vaALEtapeLaPlusChaude() {
        val stable = CinetiqueNutriment("X", dReference = null, mode = ModePerte.TOTALE, perteTotale = 30.0)
        val r = stable.retentions(croquettes)
        val chaude = croquettes.etapes.indices.maxByOrNull { croquettes.temperatureMax(it) }!!
        r.indices.forEach { assertEquals(if (it == chaude) 0.7 else 1.0, r[it], 1e-12) }
        listOf(0.0, 100.0).forEach { assertEquals(it, perte(stable.copy(perteTotale = it)), 1e-9) }
        assertEquals(100.0, perte(thiamine.copy(mode = ModePerte.TOTALE, perteTotale = 100.0)), 1e-9)
    }

    @Test
    fun perteSaisieParEtape_lesAutresRestentCalculees() {
        val calculees = thiamine.retentions(croquettes)
        val extrusion = croquettes.etapes.indexOfFirst { it.type == TypeEtape.EXTRUSION }
        val c = thiamine.copy(mode = ModePerte.PAR_ETAPE, pertesEtapes = mapOf(croquettes.etapes[extrusion].id to 5.0, "étape disparue" to 80.0))
        val r = c.retentions(croquettes)
        r.indices.forEach { assertEquals(if (it == extrusion) 0.95 else calculees[it], r[it], 1e-12) }
        assertTrue(c.perteSaisie && !c.copy(pertesEtapes = emptyMap()).perteSaisie)
    }

    @Test
    fun courbeDUnePerteSaisie_finitSurLaValeurSaisie() {
        val stable = CinetiqueNutriment("X", dReference = null)
        val etapes = croquettes.etapes
        listOf(
                thiamine.copy(mode = ModePerte.TOTALE, perteTotale = 40.0),
                thiamine.copy(mode = ModePerte.TOTALE, perteTotale = 0.0),
                thiamine.copy(mode = ModePerte.TOTALE, perteTotale = 100.0),
                stable.copy(mode = ModePerte.TOTALE, perteTotale = 30.0),
                thiamine.copy(mode = ModePerte.TOTALE, perteTotale = 40.0, dReference = Double.NaN),
                thiamine.copy(mode = ModePerte.PAR_ETAPE, pertesEtapes = mapOf(etapes[1].id to 50.0, etapes.last().id to 10.0)),
                stable.copy(mode = ModePerte.PAR_ETAPE, pertesEtapes = etapes.associate { it.id to 3.0 })
        ).forEach { c ->
            val parEtape = c.retentions(croquettes)
            for (depuis in etapes.indices) {
                val courbe = c.courbeRetention(croquettes, depuis)
                assertEquals(parEtape.drop(depuis).fold(1.0) { a, b -> a * b }, courbe.last(), 1e-9, "$c depuis $depuis")
                assertTrue(courbe.all { it in 0.0..1.0 }, "$c")
                assertTrue(courbe.toList().zipWithNext().all { (a, b) -> b <= a + 1e-12 }, "$c")
            }
        }
    }

    @Test
    fun perteSaisie_bornesVerifiees() {
        fun totale(p: Double?) = thiamine.copy(mode = ModePerte.TOTALE, perteTotale = p).valable
        assertTrue(totale(0.0) && totale(100.0))
        listOf(null, -1.0, 100.1, Double.NaN).forEach { assertFalse(totale(it), "$it") }
        fun etape(p: Double) = thiamine.copy(mode = ModePerte.PAR_ETAPE, pertesEtapes = mapOf("a" to p)).valable
        assertTrue(etape(12.0))
        listOf(-1.0, 101.0, Double.NaN).forEach { assertFalse(etape(it), "$it") }
        // Une valeur fausse d'un mode non choisi ne gêne pas
        assertTrue(thiamine.copy(perteTotale = 300.0, pertesEtapes = mapOf("a" to Double.NaN)).valable)
        // Eau, énergie, rapports et sommes ne se saisissent pas
        assertTrue(CinetiqueNutriment.perteModifiable(NutrientVitam.VITB1) && CinetiqueNutriment.perteModifiable(AAEnum.LYSINE))
        listOf(NutrientMain.HUMIDITE, NutrientMain.DM, NutrientMain.ENERGIE, NutrientAnalysis.PCa, NutrientAnalysis.MethCys)
                .forEach { assertFalse(CinetiqueNutriment.perteModifiable(it), it.label) }
    }

    /**
     * Les paramètres proposés redonnent les observations dont ils viennent : thiamine d'un aliment
     * pour chat stérilisé à 121 °C (5,11 mg/kg à 45 min, 2,53 à 90 min dans un essai, 2,96 dans un
     * autre), riboflavine du lait de soja.
     */
    @Test
    fun parametresProposes_redonnentLesObservations() {
        fun reste(label: String, temperature: Double, duree: Double): Double =
                CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == label }.retentions(simuler(palier(temperature, duree))).single()
        val thiamine = reste(NutrientVitam.VITB1.label, 121.0, 45.0)
        assertTrue(thiamine in (2.53 / 5.11 - 0.02)..(2.96 / 5.11 + 0.02), "thiamine $thiamine")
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

    /** À la filière, la vapeur emporte de l'eau ; le refroidisseur sèche les granulés. */
    @Test
    fun eau_partALaFiliereEtAuRefroidissement() {
        val etapes = listOf(
                EtapeFabrication(type = TypeEtape.PRECONDITIONNEMENT, consigne = 90.0, duree = 1.0, humiditeSortie = 28.0),
                EtapeFabrication(type = TypeEtape.EXTRUSION, consigne = 130.0, duree = 1.0, humiditeSortie = 20.0),
                EtapeFabrication(type = TypeEtape.REFROIDISSEMENT, consigne = 20.0, duree = 1.0, humiditeSortie = 18.0)
        )
        val bilan = bilanMatiere(etapes, listOf(listOf(EntreeMatiere("f", "farine", 100.0, 10.0))))
        assertTrue(bilan.none { it.humiditeHorsPortee })
        assertEquals(listOf(28.0, 20.0, 18.0), bilan.map { kotlin.math.round(it.humidite * 1e6) / 1e6 })
        assertEquals(90.0 / 0.72 - 90.0 / 0.80, bilan[1].eauRetiree, 1e-9)
        // Les procédés types atteignent toutes leurs humidités
        ProcedeType.entries.filter { it == ProcedeType.CROQUETTES || it == ProcedeType.GRANULES }.forEach { t ->
            val p = procedeType(t)
            assertTrue(bilanMatiere(p.etapes, listOf(listOf(EntreeMatiere("f", "farine", 100.0, 10.0)))).none { it.humiditeHorsPortee }, t.name)
        }
    }

    /** Un dosage porte sur tout le contenu : les bords d'une boîte perdent plus que son cœur. */
    @Test
    fun produitEpais_perdPlusQueSonCoeur() {
        fun boite(retard: Double) = simuler(
                EtapeFabrication(type = TypeEtape.STERILISATION, consigne = 121.0, montee = 5.0, duree = 60.0, inertie = 15.0, retard = retard),
                EtapeFabrication(type = TypeEtape.REFROIDISSEMENT, consigne = 20.0, montee = 5.0, duree = 60.0, inertie = 15.0, retard = retard)
        )
        fun auCoeur(p: ProfilThermique) = 100.0 * (1 - 10.0.pow(-p.tempsEquivalents(thiamine.temperatureReference, thiamine.z).sum() / thiamine.dReference!!))
        // Homogène : la perte est celle du cœur
        assertEquals(auCoeur(boite(1.0)), perte(thiamine, boite(1.0)), 1e-9)
        val epais = boite(RETARD_CONDUCTION)
        assertTrue(perte(thiamine, epais) > auCoeur(epais) + 5.0, "${perte(thiamine, epais)} / ${auCoeur(epais)}")
        // Toujours entre le cœur et un produit partout à la température du milieu
        assertTrue(perte(thiamine, epais) < perte(thiamine, simuler(EtapeFabrication(type = TypeEtape.STERILISATION, consigne = 121.0, duree = 80.0))))
        // La courbe finit sur le produit des étapes, étape de départ comprise
        for (depuis in 0..1) assertEquals(thiamine.retentions(epais).drop(depuis).fold(1.0) { a, b -> a * b }, thiamine.courbeRetention(epais, depuis).last(), 1e-9)
        // Tout détruit : ni division par zéro, ni valeur hors bornes
        val fragile = thiamine.copy(dReference = 1e-3)
        assertTrue(fragile.retentions(epais).all { it in 0.0..1.0 } && fragile.courbeRetention(epais).all { it in 0.0..1.0 })
    }

    @Test
    fun retardEtPressage_bornesVerifiees() {
        val e = EtapeFabrication(type = TypeEtape.STERILISATION, consigne = 121.0, duree = 10.0, inertie = 5.0)
        assertTrue(erreursEtape(e.copy(retard = 1.0)).isEmpty() && erreursEtape(e.copy(retard = RETARD_MAX)).isEmpty())
        listOf(0.9, 6.0, Double.NaN).forEach { assertEquals(listOf(ErreurEtape.RETARD), erreursEtape(e.copy(retard = it)).toList(), "$it") }
        val c = CinetiqueNutriment("X", dReference = null, pertePressage = 20.0)
        assertTrue(c.agit && c.valable)
        assertEquals(0.8, c.retentions(simuler(palier(20.0, 1.0, TypeEtape.PRESSAGE))).single(), 1e-12)
        assertEquals(1.0, c.retentions(simuler(palier(20.0, 1.0, TypeEtape.EXTRUSION))).single())
        listOf(-1.0, 101.0, Double.NaN).forEach { assertFalse(c.copy(pertePressage = it).valable) }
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
