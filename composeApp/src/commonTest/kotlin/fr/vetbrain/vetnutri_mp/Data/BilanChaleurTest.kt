package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BilanChaleurTest {

    /** Valeurs relues dans CoolProp 8.1 (constituants alimentaires de Choi et Okos). */
    @Test
    fun proprietes_selonLaComposition() {
        val pure = assertNotNull(proprietesThermiques(CompositionProduit(1.0, 0.0, 0.0, 0.0, 0.0, 0.0), 20.0))
        assertEquals(0.604, pure.conductivite, 0.005)
        assertEquals(996.0, pure.masseVolumique, 3.0)
        assertEquals(4180.0, pure.chaleurMassique, 40.0)
        val humide = proprietesThermiques(CompositionProduit.HUMIDE, 120.0)!!
        assertEquals(1.63e-7, humide.diffusivite, 0.03e-7)
        // Plus sec : la chaleur va moins vite et il en faut moins
        val sec = proprietesThermiques(CompositionProduit.CROQUETTE, 120.0)!!
        assertTrue(sec.diffusivite < humide.diffusivite && sec.chaleurMassique < 0.6 * humide.chaleurMassique)
        // Seules les proportions comptent
        val double = CompositionProduit.HUMIDE.run { CompositionProduit(eau * 2, proteines * 2, lipides * 2, glucides * 2, fibres * 2, cendres * 2) }
        assertEquals(humide.diffusivite, proprietesThermiques(double, 120.0)!!.diffusivite, 1e-12)
        assertNull(proprietesThermiques(CompositionProduit(0.0, 0.0, 0.0, 0.0, 0.0, 0.0), 20.0))
        assertNull(proprietesThermiques(CompositionProduit.HUMIDE.copy(eau = Double.NaN), 20.0))
        assertNull(proprietesThermiques(CompositionProduit.HUMIDE, Double.NaN))
        CompositionProduit.HUMIDE.avecHumidite(60.0).run {
            assertEquals(100.0, eau + proteines + lipides + glucides + fibres + cendres, 1e-9)
            assertEquals(CompositionProduit.HUMIDE.lipides / CompositionProduit.HUMIDE.proteines, lipides / proteines, 1e-9)
        }
    }

    /** Exemple résolu du Handbook of Food Engineering (2007), page 403, à 20 °C : écarts de 0 à 2 %. */
    @Test
    fun proprietes_exempleDuManuel() {
        val p = proprietesThermiques(CompositionProduit(eau = 79.4, proteines = 2.0, lipides = 0.1, glucides = 17.6, fibres = 0.0, cendres = 0.9), 20.0)!!
        assertEquals(1.0, p.conductivite / 0.54, 0.025)
        assertEquals(1.0, p.masseVolumique / 1082.0, 0.01)
        assertEquals(1.0, p.chaleurMassique / 3650.0, 0.01)
        assertEquals(1.0, p.diffusivite / 0.137e-6, 0.03)
    }

    @Test
    fun composition_duProduitFini() {
        val aliment = AlimentEv(nom = "produit")
        assertNull(compositionThermique(aliment))
        mapOf(NutrientMain.HUMIDITE to 8.0, NutrientMain.PROTEINE to 30.0, NutrientMain.LIPIDE to 15.0, NutrientMain.CENDRE to 7.0).forEach { (n, v) -> aliment.setNutrient(n, v) }
        // Sans extractif non azoté : ce qui reste
        assertEquals(40.0, compositionThermique(aliment)!!.glucides, 1e-9)
        aliment.setNutrient(NutrientMain.ENA, 37.0)
        assertEquals(37.0, compositionThermique(aliment)!!.glucides, 1e-9)
    }

    @Test
    fun filiere_refroidieParLEauQuiSEvapore() {
        // 25 → 20 % : 62,5 g d'eau par kg, soit 141 kJ pris à 2,4 kJ/kg·K
        assertEquals(72.0, temperatureApresDetente(130.0, 25.0, 20.0), 1.0)
        // Rien d'évaporé d'après la saisie : à l'air libre, 100 °C au plus
        assertEquals(100.0, temperatureApresDetente(130.0, 25.0, 25.0))
        assertEquals(100.0, temperatureApresDetente(130.0, null, null))
        assertEquals(80.0, temperatureApresDetente(80.0, null, 20.0))

        fun extrusion(humidite: Double?) = ProcedeFabrication(20.0, listOf(
                EtapeFabrication(type = TypeEtape.PRECONDITIONNEMENT, consigne = 90.0, duree = 3.0, inertie = 0.5, humiditeSortie = 25.0),
                EtapeFabrication("e", TypeEtape.EXTRUSION, consigne = 130.0, duree = 1.0, inertie = 0.1, humiditeSortie = humidite),
                EtapeFabrication(type = TypeEtape.SECHAGE, consigne = 95.0, duree = 20.0, inertie = 3.0, humiditeSortie = 8.0)
        ))
        val profil = simulerProcede(extrusion(20.0))
        assertEquals(130.0, profil.temperatureSortie(1), 1.0)
        assertEquals(72.0, profil.points.first { it.etape == 2 }.produit, 1.0)
        assertEquals(DETENTE_MINIMUM, simulerProcede(extrusion(15.0)).points.first { it.etape == 2 }.produit, 1e-9)

        // Viande fraîche : 44 % d'eau dans le fourreau ; la chaleur du produit n'en évapore que 12 % de la masse
        val etapes = extrusion(20.0).etapes
        fun bilan(eau: Double) = bilanMatiere(etapes, listOf(listOf(EntreeMatiere("m", "m", 100.0, eau))))
        assertEquals(20.0, bilan(12.0)[1].humidite, 1e-9)
        assertTrue(!bilan(12.0)[1].humiditeHorsPortee)
        val frais = bilan(44.0)
        assertTrue(frais[1].humiditeHorsPortee && frais[1].humidite in 34.0..38.0, "${frais[1]}")
        assertEquals(44.0, frais[1].humiditeAvantEvaporation, 1e-9)
        assertEquals(DETENTE_MINIMUM, temperatureApresFiliere(profil, frais, 1)!!, 0.5)
        assertNull(temperatureApresFiliere(profil, frais, 2))
        // Le séchage retire le reste : même produit à l'arrivée, bien plus de chaleur à fournir
        assertEquals(8.0, frais[2].humidite, 1e-9)
        fun sechage(b: List<BilanMatiere>) = bilanChaleur(profil, b, CompositionProduit.CROQUETTE, 20.0)[2]!!.total / b[2].masse
        assertTrue(sechage(frais) > 2.0 * sechage(bilan(12.0)))
    }

    @Test
    fun chaleur_conserveeDUneEtapeALAutre() {
        val procede = procedeType(ProcedeType.CROQUETTES)
        val profil = simulerProcede(procede)
        val bilan = bilanMatiere(procede.etapes, List(procede.etapes.size) { if (it == 0) listOf(EntreeMatiere("m", "m", 1000.0, 110.0)) else emptyList() })
        val chaleur = bilanChaleur(profil, bilan, CompositionProduit.CROQUETTE, procede.temperatureInitiale).map { assertNotNull(it) }
        val i = procede.etapes.indexOfFirst { it.type == TypeEtape.SECHAGE }
        // Séchage : 0,63 à 0,65 kWh par kg d'eau évaporée, plus le produit réchauffé
        assertEquals(0.63, chaleur[i].evaporation / bilan[i].eauRetiree, 0.02)
        assertTrue(chaleur[i].produit > 0.0)
        // La filière évapore avec la chaleur du produit : rien à fournir de plus
        assertEquals(0.0, chaleur[i - 1].evaporation)
        assertTrue(bilan[i - 1].eauRetiree > 0.0)
        // Somme des étapes = ce que le produit et la vapeur ont emporté : produit à 21 °C et eau en vapeur
        val vapeur = bilan.sumOf { it.eauRetiree } * 0.7 + 0.0
        assertEquals(1.0, chaleur.sumOf { it.total } / vapeur, 0.15, "${chaleur.map { it.total }} / $vapeur")
        // Dernières étapes : chaleur à retirer
        assertTrue(chaleur.takeLast(3).all { it.total < 0.0 })
    }

    @Test
    fun chaleur_etapeQuiGele_rendLaChaleurDeLaGlace() {
        fun chaleur(duree: Double): List<ChaleurEtape?> {
            val procede = ProcedeFabrication(4.0, listOf(
                    EtapeFabrication(type = TypeEtape.MELANGE, consigne = 10.0, duree = 10.0, inertie = 5.0),
                    EtapeFabrication(type = TypeEtape.CONGELATION, consigne = -30.0, duree = duree, inertie = 10.0, tempsCongelation = 60.0)
            ))
            val bilan = bilanMatiere(procede.etapes, listOf(listOf(EntreeMatiere("m", "m", 10.0, 7.0))))
            return bilanChaleur(simulerProcede(procede), bilan, CompositionProduit.HUMIDE, 4.0)
        }
        // À 70 % d'eau, de 9 à −30 °C : 204 kJ/kg pour 61 % de glace, 37 avant la prise et 61 après
        val (melange, gel) = chaleur(400.0)
        assertTrue(melange!!.total > 0.0)
        assertEquals(-10.0 * 302.0 / 3600.0, gel!!.total, 0.03)
        // Sorti avant d'être pris à cœur : la part de glace n'est pas connue, rien n'est affiché
        assertNull(chaleur(30.0)[1])
    }

    @Test
    fun pasteurisation_refroidissementSurveille() {
        val procede = procedeType(ProcedeType.PASTEURISE)
        fun avis(p: ProcedeFabrication) = FabricantAliment.avisProcede(p, simulerProcede(p)).map { it.cle }
        fun froid(transformation: (EtapeFabrication) -> EtapeFabrication) = procede.copy(etapes = procede.etapes.map { if (it.type == TypeEtape.REFROIDISSEMENT) transformation(it) else it })
        assertEquals(emptyList(), avis(procede))
        // Le même boudin dans l'air d'une chambre froide
        assertEquals(listOf("refroidissementLent"), avis(froid { it.copy(inertie = 106.7, retard = 1.13, duree = 400.0) }))
        assertEquals(listOf("refroidissementIncomplet"), avis(froid { it.copy(duree = 20.0) }.let { p -> p.copy(etapes = p.etapes.dropLast(1)) }))
        // Une conserve stérile n'a pas ce risque
        assertEquals(emptyList(), avis(procedeType(ProcedeType.HUMIDE)))
    }
}
