package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Le calcul face à des mesures publiées. Essais indépendants des constantes, sauf indication
 * contraire. Détail et limites : `docs/FABRICATION_ALIMENT_COMPLET.tex`, « Confrontation à des
 * mesures publiées ».
 */
class ValidationThermiqueTest {

    /**
     * Dainton, Molnar et Aldrich (2023), doi 10.3389/fvets.2023.1175819 : aliment pour chat stérilisé
     * à 122 °C. [coeur] : température au centre toutes les 5 min, relevée sur la figure ; [f0],
     * [pertes] : valeurs publiées (texte et tableau complémentaire 2).
     */
    private class Emballage(
            val nom: String, val montee: Double, val finChauffage: Double, val descente: Double, val froid: Double,
            val f0: Double, val b1: Double, val b2: Double, val coeur: List<Double>
    ) {
        val mesures = coeur.mapIndexed { i, t -> MesureTemperature(5.0 * i, t) }
        val procede = ProcedeFabrication(coeur.first(), listOf(
                EtapeFabrication("s", TypeEtape.STERILISATION, consigne = 122.3, montee = montee, duree = finChauffage - montee, inertie = 8.0),
                EtapeFabrication("r", TypeEtape.REFROIDISSEMENT, consigne = froid, montee = descente, duree = mesures.last().temps - finChauffage - descente, inertie = 8.0)
        ))
    }

    private val emballages = listOf(
            Emballage("boîte 85 g", 3.0, 35.5, 4.5, 25.0, 9.23 + 3.45, 30.5, 16.3,
                    listOf(30.3, 45.5, 76.8, 98.8, 110.4, 116.6, 119.5, 120.8, 117.5, 90.9, 67.7, 51.2, 41.0)),
            Emballage("boîte 156 g", 3.0, 45.6, 7.0, 27.0, 9.76 + 3.06, 35.6, 16.3,
                    listOf(33.2, 37.4, 54.2, 73.4, 91.7, 102.3, 110.2, 114.8, 117.5, 119.5, 119.9, 111.3, 90.3, 74.0, 61.6, 52.4, 45.4, 40.4)),
            Emballage("barquette petite", 15.0, 36.1, 28.0, 25.0, 9.28 + 5.87, 30.2, 23.1,
                    listOf(30.0, 43.0, 65.4, 89.5, 106.3, 115.2, 119.6, 121.3, 121.0, 112.6, 101.1, 87.0, 70.4, 54.9, 44.0, 36.2, 31.1, 28.6, 27.5, 26.7)),
            Emballage("barquette moyenne", 15.0, 46.4, 30.0, 25.0, 9.49 + 5.88, 31.9, 19.6,
                    listOf(33.8, 41.7, 58.1, 80.9, 97.4, 106.4, 112.3, 116.0, 118.3, 120.2, 120.9, 115.7, 105.1, 89.4, 74.0, 60.4, 49.7, 41.8)),
            Emballage("sachet petit", 17.0, 29.5, 32.0, 24.0, 10.23 + 4.79, 25.6, 20.1,
                    listOf(28.9, 47.4, 76.5, 95.8, 114.9, 121.0, 122.3, 118.0, 102.1, 87.6, 74.5, 60.7, 44.6, 33.9, 27.4, 24.8)),
            Emballage("sachet moyen", 17.0, 32.8, 32.0, 24.0, 10.42 + 4.01, 28.6, 13.1,
                    listOf(31.2, 47.0, 73.3, 95.5, 111.3, 118.5, 120.9, 121.4, 113.1, 97.8, 84.6, 72.3, 57.6, 43.8, 34.4, 28.8, 26.6, 25.8))
    )

    private fun perte(n: NutrientVitam, profil: ProfilThermique) =
            CinetiqueNutriment.perteCumulee(CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == n.label }.retentions(profil))

    private val cales = emballages.map { e ->
        val c = checkNotNull(calerSurMesures(e.procede, "s", e.mesures)) { e.nom }
        Triple(e, c, simulerProcede(c.procede))
    }

    @Test
    fun temperaturesAuCoeur_suiviesAMoinsDeTroisDegres() {
        cales.forEach { (e, c, _) ->
            assertEquals(2, c.etapesReglees.size, e.nom)
            assertTrue(c.comparaison.ecart < 2.5, "${e.nom} : ${c.comparaison.ecart} °C")
        }
        // Sans facteur de retard, une boîte ne peut pas être suivie : c'est ce qui manquait
        val boite = cales.first()
        val homogene = (10..200).minOf { x ->
            val p = boite.first.procede.let { p -> p.copy(etapes = p.etapes.map { it.copy(inertie = x / 10.0) }, mesures = boite.first.mesures, etapeMesures = "s") }
            comparerMesures(p, simulerProcede(p))!!.ecart
        }
        assertTrue(homogene > 4.0 && boite.second.comparaison.ecart < 1.0, "$homogene / ${boite.second.comparaison.ecart}")
    }

    @Test
    fun valeurSterilisatrice_procheDesValeursPubliees() {
        // Un degré d'écart au palier change F0 de 26 % : trois degrés sur l'échelle de z couvrent ±30 %
        cales.forEach { (e, _, p) -> assertTrue(p.f0 / e.f0 in 0.7..1.3, "${e.nom} : ${p.f0} pour ${e.f0}") }
        assertEquals(1.0, cales.sumOf { it.third.f0 } / emballages.sumOf { it.f0 }, 0.1)
    }

    @Test
    fun thiamine_perdueCommeMesure() {
        cales.forEach { (e, _, p) ->
            val calcul = perte(NutrientVitam.VITB1, p)
            assertTrue(abs(calcul - e.b1) < 7.0, "${e.nom} : $calcul % pour ${e.b1} %")
        }
        // En moyenne 27 % calculés pour 30 % mesurés : le calcul reste un peu en dessous
        assertEquals(emballages.sumOf { it.b1 } / 6, cales.sumOf { perte(NutrientVitam.VITB1, it.third) } / 6, 4.0)
    }

    @Test
    fun autresVitaminesB_stablesOuUnPeuSousEstimees() {
        cales.forEach { (e, _, p) ->
            // Riboflavine : 13 à 23 % mesurés ; le calcul reste en dessous, sans s'en éloigner de plus de 14 points
            val b2 = perte(NutrientVitam.VITB2, p)
            assertTrue(b2 in e.b2 - 14.0..e.b2 + 2.0, "${e.nom} : $b2 % pour ${e.b2} %")
            // Aucune perte mesurée ; B9 et B12 : la constante vient de cet essai
            listOf(NutrientVitam.VITB5, NutrientVitam.VITB6, NutrientVitam.VITB9, NutrientVitam.VITB12).forEach { assertTrue(perte(it, p) < 4.0, "${e.nom} ${it.label}") }
        }
    }

    /**
     * Vitamine A : aucun dosage dans ces emballages. Le calcul est donné pour ce qu'il est : la perte qu'annonce le
     * document, plus forte que celle de la thiamine, et inférieure à ce que donnait la purée de foie (D de 40 min à 122 °C).
     */
    @Test
    fun vitamineA_perteCalculeeEnBoite() {
        val foie = CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == NutrientVitam.VITA.label }.copy(dReference = 40.0, temperatureReference = 122.0)
        cales.forEach { (e, _, p) ->
            val calcul = perte(NutrientVitam.VITA, p)
            assertTrue(calcul in 44.0..62.0, "${e.nom} : $calcul %")
            assertTrue(calcul > perte(NutrientVitam.VITB1, p) && calcul < CinetiqueNutriment.perteCumulee(foie.retentions(p)), e.nom)
        }
    }

    private fun boite(dimensions: List<Double>, depart: Double, consigne: Double, montee: Double, palier: Double, descente: Double): ProfilThermique {
        val chaud = penetrationEmballage(FormeEmballage.BOITE, dimensions, CompositionProduit.HUMIDE, depart, consigne, MilieuEchange.VAPEUR)!!
        val froid = penetrationEmballage(FormeEmballage.BOITE, dimensions, CompositionProduit.HUMIDE, consigne, 20.0, MilieuEchange.EAU)!!
        return simulerProcede(ProcedeFabrication(depart, listOf(
                EtapeFabrication(type = TypeEtape.STERILISATION, consigne = consigne, montee = montee, duree = palier, inertie = chaud.inertie, retard = chaud.retard),
                EtapeFabrication(type = TypeEtape.REFROIDISSEMENT, consigne = 20.0, montee = descente, duree = 75.0, inertie = froid.inertie, retard = froid.retard)
        )))
    }

    /** Hagen-Plantinga et al. (2017), doi 10.1017/jns.2017.17 : F0 de 30, 30 et 39 min. Les dimensions et la composition seules, sans constante choisie sur cet essai. */
    @Test
    fun boiteDe400g_f0RetrouveParSesDimensions() {
        val f0 = listOf(Triple(113.0, 23.8, 232.0), Triple(120.0, 27.9, 103.0), Triple(127.0, 35.7, 60.0))
                .map { (t, montee, palier) -> boite(listOf(72.0, 104.0), 20.0, t, montee, palier, 6.0).f0 }
        listOf(30.0, 30.0, 39.0).forEachIndexed { i, publie -> assertTrue(f0[i] / publie in 0.85..1.15, "$f0") }
    }

    /**
     * Dainton, Dogan et Aldrich (2021), doi 10.3390/foods10102506 : boîte 300 × 407 (76 mm, 98 mm de
     * contenu sous 14 mm de vide), 55,7 °C au départ, 81 min à 121 °C puis eau à 20 °C. F0 de 18,5 à
     * 20,2 min, dont 8,2 à 9,6 au refroidissement. Le calcul donne 12,9 min, dont 6,5 au
     * refroidissement : un tiers de moins, ce qu'expliquerait un cœur plus chaud de 1,7 °C.
     */
    @Test
    fun boiteDe405g_leRefroidissementCompteDansF0() {
        val profil = boite(listOf(76.2, 98.0), 55.7, 121.0, 10.0, 71.25, 5.0)
        val (chauffage, froid) = profil.tempsEquivalents(ProfilThermique.TREF_F0, ProfilThermique.Z_F0).toList()
        assertTrue(profil.f0 in 12.0..20.2, "$chauffage + $froid")
        // La part du refroidissement dans F0 : 44 à 48 % mesurés, 50 % calculés
        assertTrue(froid / profil.f0 in 0.38..0.52, "$chauffage + $froid")
    }

    /**
     * Les deux boîtes de Dainton et al. (2023), dimensions extérieures d'après leurs formats (209.5 × 107 et
     * 307 × 109.3) : l'inertie prévue au chauffage dans la vapeur et au refroidissement dans l'eau, face à
     * celle que donnent les températures mesurées. L'échange de 137 W/m²·K vient d'un autre essai (Mohamed, 2007).
     */
    @Test
    fun boites_inertiePrevueAuChauffageEtAuRefroidissement() {
        listOf(listOf(65.9, 36.5), listOf(87.3, 40.2)).forEachIndexed { i, dimensions ->
            val (e, calage, _) = cales[i]
            val chaud = penetrationEmballage(FormeEmballage.BOITE, dimensions, CompositionProduit.HUMIDE, e.coeur.first(), 122.3, MilieuEchange.VAPEUR)!!
            val froid = penetrationEmballage(FormeEmballage.BOITE, dimensions, CompositionProduit.HUMIDE, 122.3, e.froid, MilieuEchange.EAU)!!
            assertEquals(1.0, chaud.inertie / calage.etapesReglees[0].inertie, 0.2, e.nom)
            assertEquals(1.0, froid.inertie / calage.etapesReglees[1].inertie, 0.2, e.nom)
            // Une surface à la température de l'eau refroidirait trop vite
            val sans = penetrationEmballage(FormeEmballage.BOITE, dimensions, CompositionProduit.HUMIDE, 122.3, e.froid, MilieuEchange.VAPEUR)!!
            assertTrue(sans.inertie < 0.9 * calage.etapesReglees[1].inertie, "${e.nom} : ${sans.inertie}")
        }
    }

    /** Galli et al. (2024), doi 10.3389/fvets.2024.1309754 : 26 % de la vitamine A perdue après le préconditionnement, 34 % après extrusion et séchage entre 90 et 100 °C. */
    @Test
    fun sechage_partDuProduitRefroidiParLaFiliere() {
        val croquettes = procedeType(ProcedeType.CROQUETTES)
        val sechage = croquettes.etapes.indexOfFirst { it.type == TypeEtape.SECHAGE }
        val profil = simulerProcede(croquettes)
        val vitamineA = CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == NutrientVitam.VITA.label }
        // Au plus 11 % de ce qui restait (8 points sur 74, extrusion comprise) ; le calcul en perd 5 %
        assertTrue(100.0 * (1.0 - vitamineA.retentions(profil)[sechage]) in 3.0..11.0)
        assertTrue(profil.temperatureMoyenne(sechage, sortie = false) in 65.0..85.0)
    }

    /** Yang et al. (2020), d'où viennent les pertes forfaitaires, et Galli et al. (2024) : aliments extrudés ou granulés. */
    @Test
    fun aliments_secs_dansLesIntervallesMesures() {
        val croquettes = simulerProcede(procedeType(ProcedeType.CROQUETTES))
        val granules = simulerProcede(procedeType(ProcedeType.GRANULES))
        // Vitamine A : 34 % perdus dans une usine d'aliment pour chien, 54 à 69 % au laboratoire
        assertTrue(perte(NutrientVitam.VITA, croquettes) in 34.0..69.0)
        assertTrue(perte(NutrientVitam.VITB6, croquettes) in 20.0..30.0)
        assertTrue(perte(NutrientVitam.VITK, croquettes) in 85.0..95.0)
        mapOf(NutrientVitam.VITA to 8.0, NutrientVitam.VITD to 12.0, NutrientVitam.VITB1 to 20.0, NutrientVitam.VITB2 to 4.0, NutrientVitam.VITK to 72.0).forEach { (n, mesure) ->
            assertEquals(mesure, perte(n, granules), 5.0, n.label)
        }
    }

    /**
     * Mooney (2016) : croquettes extrudées à 90 °C au plus, séchées 20 min à 104 °C ou 12 min à 127 °C.
     * Reste de chaque vitamine, teneur au séchoir sur teneur visée. Les pertes d'extrusion retenues
     * viennent d'essais plus chauds (100 à 180 °C) : pour une extrusion douce, elles sont trop fortes.
     */
    @Test
    fun croquettesExtrudeesDoucement_pertesSurestimees() {
        val type = procedeType(ProcedeType.CROQUETTES)
        val doux = simulerProcede(type.copy(etapes = type.etapes.map {
            when (it.type) {
                TypeEtape.PRECONDITIONNEMENT -> it.copy(consigne = 97.5)
                TypeEtape.EXTRUSION -> it.copy(consigne = 90.0)
                TypeEtape.SECHAGE -> it.copy(consigne = 104.0, duree = 20.0)
                else -> it
            }
        }))
        fun reste(n: NutrientVitam) = 100.0 - perte(n, doux)
        // Dans l'intervalle mesuré, à cinq points près
        assertTrue(reste(NutrientVitam.VITD) in 63.0..89.0, "D ${reste(NutrientVitam.VITD)}")
        assertTrue(reste(NutrientVitam.VITB9) in 73.0..96.0, "B9 ${reste(NutrientVitam.VITB9)}")
        assertTrue(reste(NutrientVitam.VITE) in 70.0..92.0, "E ${reste(NutrientVitam.VITE)}")
        // Vitamine A : 71 % retrouvés ; thiamine : 89 à 94 %. Le calcul perd 15 à 30 points de trop
        assertTrue(71.0 - reste(NutrientVitam.VITA) in 5.0..25.0, "A ${reste(NutrientVitam.VITA)}")
        assertTrue(89.0 - reste(NutrientVitam.VITB1) in 10.0..30.0, "B1 ${reste(NutrientVitam.VITB1)}")
    }

    /** Bianchini et al. (2014) : cinq réductions de salmonelles dès 60,6 °C à l'extrudeuse. Le calcul en compte moins : il est prudent. */
    @Test
    fun salmonelles_extrusionJamaisSurestimee() {
        val essai = simulerProcede(ProcedeFabrication(60.6, listOf(EtapeFabrication(type = TypeEtape.EXTRUSION, consigne = 60.6, duree = 1.0))))
        assertTrue(AnalyseBacteries.analyser(essai, listOf(28.0)).germes.first { it.germe == GermeCible.SALMONELLA }.total < 5.0)
    }
}
