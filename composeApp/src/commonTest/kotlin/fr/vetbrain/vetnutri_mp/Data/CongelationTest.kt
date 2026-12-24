package fr.vetbrain.vetnutri_mp.Data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CongelationTest {

    private val maigre = CompositionProduit(eau = 74.0, proteines = 21.0, lipides = 4.0, glucides = 0.0, fibres = 0.0, cendres = 1.0)

    private fun congeler(duree: Double, temps: Double?, consigne: Double = -30.0, inertie: Double = 0.0, retard: Double = 1.0) =
            EtapeFabrication("g", TypeEtape.CONGELATION, consigne = consigne, duree = duree, inertie = inertie, retard = retard, tempsCongelation = temps)

    /** Pham (1986), exemple de l'article : bœuf maigre de 15 à −18 °C dans l'air à −30 °C, 16 W/m²·K. */
    @Test
    fun tempsDeCongelation_exempleDeLaPublication() {
        val publiees = ChaleursCongelation(nonGele = 3.65e6, gele = 1.90e6, glace = 2.09e8, conductivite = 1.55)
        fun heures(vararg mm: Double, c: ChaleursCongelation = publiees) =
                tempsCongelation(FormeEmballage.BARQUETTE, mm.toList(), c, 16.0, 15.0, -30.0, -18.0)!! / 60.0
        assertEquals(4.8, heures(100.0, 100.0, 100.0), 0.1)
        // Bloc de 1 m de côté : pas plus lent que la plaque de même épaisseur
        assertEquals(13.1, heures(1000.0, 100.0, 1000.0), 0.15)
        // Propriétés calculées de la composition au lieu des valeurs publiées
        assertEquals(4.8, heures(100.0, 100.0, 100.0, c = chaleursCongelation(maigre)!!), 0.4)
    }

    /** Handbook of Food Engineering (2007), pages 453-454 : tranche de bœuf maigre de 2 cm, de 10 à −10 °C dans l'air à −20 °C, 22 W/m²·K. */
    @Test
    fun tempsDeCongelation_exempleDuManuel() {
        val publiees = ChaleursCongelation(nonGele = 1055.9 * 3538.0, gele = 1000.3 * 2300.0, glace = 1000.3 * 0.61633 * 333500.0, conductivite = 1.45)
        fun secondes(vararg mm: Double) = tempsCongelation(FormeEmballage.BARQUETTE, mm.toList(), publiees, 22.0, 10.0, -20.0, -10.0)!! * 60.0
        assertEquals(7361.0, secondes(20.0, 10000.0, 10000.0), 15.0)
        // Tranche de 6 × 10 cm : le manuel passe par un facteur de forme, l'application par un côté équivalent
        assertEquals(5543.0, secondes(20.0, 60.0, 100.0), 0.05 * 5543.0)
    }

    @Test
    fun produitSecOuMilieuTiede_neGelePas() {
        assertNull(chaleursCongelation(CompositionProduit.CROQUETTE))
        val c = chaleursCongelation(CompositionProduit.HUMIDE)!!
        fun temps(milieu: Double, depart: Double = 4.0, echange: Double = 20.0) = tempsCongelation(FormeEmballage.BOUDIN, listOf(60.0), c, echange, depart, milieu)
        assertNotNull(temps(-30.0))
        assertNull(temps(-5.0))
        assertNull(temps(-30.0, depart = -20.0))
        assertNull(temps(-30.0, echange = 0.0))
        assertTrue(temps(-35.0)!! < temps(-30.0)!! && temps(-30.0, echange = 40.0)!! < temps(-30.0)!!)
        // Le cœur s'arrête à 5 °C du milieu s'il est moins froid que −23 °C
        assertEquals(-18.0, cibleCongelation(-35.0))
        assertEquals(-15.0, cibleCongelation(-20.0))
    }

    /** Un boudin de 60 mm : face à un calcul par différences finies, 171 min à −30 °C et 42 min dans une saumure à −35 °C. */
    @Test
    fun emballage_donneLeTempsDeCongelation() {
        fun temps(milieu: Double, echange: MilieuEchange) =
                penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), CompositionProduit.HUMIDE, 4.0, milieu, echange)!!.congelation!!
        assertEquals(171.0, temps(-30.0, MilieuEchange.AIR_PULSE), 8.0)
        assertEquals(42.0, temps(-35.0, MilieuEchange.EAU), 4.0)
        assertNull(penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), CompositionProduit.HUMIDE, 80.0, 4.0, MilieuEchange.EAU)!!.congelation)
        assertNull(penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), CompositionProduit.CROQUETTE, 4.0, -30.0, MilieuEchange.EAU)!!.congelation)
    }

    @Test
    fun coeur_sArreteAuPointDeCongelationPuisAtteintLaCible() {
        val p = penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), CompositionProduit.HUMIDE, 4.0, -30.0, MilieuEchange.AIR_PULSE)!!
        val temps = p.congelation!!
        val profil = simulerProcede(ProcedeFabrication(4.0, listOf(congeler(1.5 * temps, temps, inertie = p.inertie, retard = p.retard))))
        assertEquals(COEUR_SURGELE, profil.temperatureA(temps), 0.3)
        // Le palier : l'eau gèle vers −2 °C pendant une bonne part du temps
        val palier = (0..200).count { profil.temperatureA(temps * it / 200.0) in -3.0..-1.0 } / 200.0
        assertTrue(palier in 0.3..0.8, "$palier")
        // Toujours plus froid, jamais plus que le milieu
        profil.points.zipWithNext().forEach { (a, b) -> assertTrue(b.produit <= a.produit + 1e-9 && b.produit >= -30.0 - 1e-9) }
        assertTrue(profil.temperatureMoyenne(0, sortie = true) <= profil.temperatureSortie(0) + 1e-9)
    }

    @Test
    fun etapeDeCongelation_erreursEtBilanDeChaleur() {
        assertEquals(emptyList(), erreursEtape(congeler(200.0, null, inertie = 10.0)))
        assertEquals(listOf(ErreurEtape.CONGELATION), erreursEtape(congeler(200.0, 0.0)))
        assertEquals(listOf(ErreurEtape.CONGELATION), erreursEtape(congeler(200.0, Double.NaN)))
        // De 4 à −18 °C, un aliment humide rend surtout la chaleur de la glace : 0,7 × 334 kJ/kg
        val froid = enthalpie(CompositionProduit.HUMIDE, 4.0)!! - enthalpie(CompositionProduit.HUMIDE, -18.0)!!
        assertTrue(froid in 260.0..310.0, "$froid")
        assertTrue(partGlace(CompositionProduit.HUMIDE, -18.0) in 0.6..0.75)
        assertEquals(0.0, partGlace(CompositionProduit.HUMIDE, 0.0))
    }
}
