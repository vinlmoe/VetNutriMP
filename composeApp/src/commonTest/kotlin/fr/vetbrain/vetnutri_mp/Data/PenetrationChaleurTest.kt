package fr.vetbrain.vetnutri_mp.Data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PenetrationChaleurTest {

    private val alpha = 1.65e-7
    private val produit = ProprietesThermiques(conductivite = 0.6, masseVolumique = 1000.0, chaleurMassique = 0.6 / (1000.0 * alpha))

    /** Surface à la température du milieu. */
    private val sansResistance = 1e7
    private fun sterilisation(inertie: Double, retard: Double, montee: Double = 0.0, duree: Double = 90.0) =
            EtapeFabrication("s", TypeEtape.STERILISATION, consigne = 121.0, montee = montee, duree = duree, inertie = inertie, retard = retard)

    private val refroidissement = EtapeFabrication("r", TypeEtape.REFROIDISSEMENT, consigne = 20.0, montee = 5.0, duree = 60.0, inertie = 14.0, retard = 1.4)

    @Test
    fun coeur_rejointLaDroiteDePenetration() {
        // Loin du départ : écart = retard × exp(−t / inertie), et jamais au-dessus du milieu avant
        val p = simulerProcede(ProcedeFabrication(20.0, listOf(sterilisation(10.0, 2.0))))
        p.points.filter { it.temps > 50.0 }.forEach { assertEquals(2.0 * exp(-it.temps / 10.0), (121.0 - it.produit) / 101.0, 1e-3) }
        assertTrue(p.points.zipWithNext().all { (a, b) -> b.produit >= a.produit - 1e-9 && b.produit <= 121.0 })
        // Le retard proche de 1 redonne le premier ordre, sans saut
        val un = simulerProcede(ProcedeFabrication(20.0, listOf(sterilisation(10.0, 1.0))))
        val presque = simulerProcede(ProcedeFabrication(20.0, listOf(sterilisation(10.0, 1.0001))))
        un.points.indices.forEach { assertEquals(un.points[it].produit, presque.points[it].produit, 0.05) }
    }

    @Test
    fun avancer_neDependPasDuDecoupage() {
        // Solution exacte : un pas ou mille donnent la même température, montée comprise
        listOf(0.4, 1.0, 2.0, 3.5).forEach { j ->
            val d = ReponseThermique(20.0).apply { entrer(j); avancer(17.0, 30.0, 4.0, 9.0, j) }
            val n = ReponseThermique(20.0).apply { entrer(j); repeat(1000) { avancer(0.017, 30.0 + 4.0 * 0.017 * it, 4.0, 9.0, j) } }
            assertEquals(d.temperature, n.temperature, 1e-6, "j $j")
        }
    }

    /** Boîte de 72 × 104 mm : 80 premiers termes de la série de Fourier en deux dimensions, montée de 5 min puis eau froide. */
    @Test
    fun boite_suitLaConductionComplete() {
        val racines = doubleArrayOf(2.404826, 5.520078, 8.653728, 11.791534, 14.930918, 18.071064, 21.211637, 24.352472)
        val rayon = doubleArrayOf(1.601975, -1.064799, 0.851399, -0.729645, 0.648524, -0.589543, 0.544180, -0.507894)
        val a = alpha * 60.0
        val termes = racines.indices.flatMap { m ->
            (0 until 10).map { n -> rayon[m] * (4.0 / PI) * (if (n % 2 == 0) 1 else -1) / (2 * n + 1) to a * ((racines[m] / 0.036).pow(2) + ((2 * n + 1) * PI / 0.104).pow(2)) }
        }.sortedBy { it.second }
        val poids = termes.map { it.first }.toMutableList().also { it[it.lastIndex] += 1.0 - it.sum() }
        val etats = DoubleArray(termes.size) { 20.0 }
        fun avancer(h: Double, milieu: Double, pente: Double): Double {
            etats.indices.forEach { k ->
                val t = 1.0 / termes[k].second
                etats[k] = milieu + pente * (h - t) + (etats[k] - milieu + pente * t) * exp(-h / t)
            }
            return etats.indices.sumOf { poids[it] * etats[it] }
        }
        val p = penetrationEmballage(FormeEmballage.BOITE, listOf(72.0, 104.0), produit, sansResistance)!!
        val profil = simulerProcede(ProcedeFabrication(20.0, listOf(
                sterilisation(p.inertie, p.retard, montee = 5.0, duree = 80.0),
                EtapeFabrication("r", TypeEtape.REFROIDISSEMENT, consigne = 20.0, montee = 5.0, duree = 85.0, inertie = p.inertie, retard = p.retard)
        )))
        val pas = 0.25
        var f0Chauffage = 0.0
        var f0Froid = 0.0
        var ecarts = 0.0
        var plusGrand = 0.0
        var arrivee = 20.0
        for (i in 1..700) {
            val fin = i * pas
            val t = when {
                fin <= 5.0 -> avancer(pas, 20.0 + 101.0 / 5.0 * (fin - pas), 101.0 / 5.0)
                fin <= 85.0 -> avancer(pas, 121.0, 0.0).also { arrivee = it }
                // Le milieu redescend de la température du cœur, comme dans le calcul
                fin <= 90.0 -> avancer(pas, arrivee - (arrivee - 20.0) / 5.0 * (fin - pas - 85.0), -(arrivee - 20.0) / 5.0)
                else -> avancer(pas, 20.0, 0.0)
            }
            val effet = pas * 10.0.pow((t - ProfilThermique.TREF_F0) / ProfilThermique.Z_F0)
            if (fin <= 85.0) f0Chauffage += effet else f0Froid += effet
            val ecart = abs(t - profil.temperatureA(fin))
            ecarts += ecart * ecart
            plusGrand = maxOf(plusGrand, ecart)
        }
        val (chauffage, froid) = profil.tempsEquivalents(ProfilThermique.TREF_F0, ProfilThermique.Z_F0).toList()
        assertTrue(sqrt(ecarts / 700) < 1.0 && plusGrand < 3.0, "écart moyen ${sqrt(ecarts / 700)} °C, au plus $plusGrand °C")
        assertEquals(1.0, chauffage / f0Chauffage, 0.05, "$chauffage / $f0Chauffage")
        assertEquals(1.0, froid / f0Froid, 0.15, "$froid / $f0Froid")
    }

    @Test
    fun emballage_donneLesSolutionsConnues() {
        val plaque = penetrationEmballage(FormeEmballage.BARQUETTE, listOf(5000.0, 5000.0, 20.0), produit, sansResistance)!!
        assertEquals(0.02.pow(2) / (PI * PI * alpha) / 60.0, plaque.inertie, 0.02)
        // Relevé entre 30 et 3 % d'écart, un peu avant l'asymptote 4/π = 1,27
        assertEquals(4.0 / PI, plaque.retard, 0.03)
        val boudin = penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), produit, sansResistance)!!
        assertEquals(0.03.pow(2) / (2.4048.pow(2) * alpha) / 60.0, boudin.inertie, 0.02)
        assertEquals(1.602, boudin.retard, 0.01)
        // Boîte : 1/τ = α (β²/R² + π²/H²)
        val boite = penetrationEmballage(FormeEmballage.BOITE, listOf(72.0, 72.0), produit, sansResistance)!!
        assertEquals(1 / (alpha * ((2.4048 / 0.036).pow(2) + (PI / 0.072).pow(2))) / 60.0, boite.inertie, 0.1)
        assertEquals(RETARD_CONDUCTION, boite.retard, 0.03)
        // Deux fois plus grand : quatre fois plus lent
        assertEquals(4.0, penetrationEmballage(FormeEmballage.BOITE, listOf(144.0, 144.0), produit, sansResistance)!!.inertie / boite.inertie, 1e-4)
        assertNull(penetrationEmballage(FormeEmballage.BOITE, listOf(72.0, Double.NaN), produit))
        assertNull(penetrationEmballage(FormeEmballage.BOITE, listOf(72.0, 0.0), produit))
        assertNull(penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), produit, 0.0))
    }

    /** Première racine et poids des tables de conduction (Bi = 1), puis produit si mince ou si peu refroidi que tout y est à la même température. */
    @Test
    fun echangeEnSurface_redonneLesTablesEtLeCorpsHomogene() {
        // Bi = h × demi-épaisseur / k = 1
        val plaque = penetrationEmballage(FormeEmballage.BARQUETTE, listOf(5000.0, 5000.0, 20.0), produit, 60.0)!!
        assertEquals(0.01.pow(2) / (0.8603.pow(2) * alpha) / 60.0, plaque.inertie, 0.05)
        assertEquals(1.1191, plaque.retard, 0.01)
        val boudin = penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), produit, 20.0)!!
        assertEquals(0.03.pow(2) / (1.2558.pow(2) * alpha) / 60.0, boudin.inertie, 0.2)
        assertEquals(1.2071, boudin.retard, 0.01)
        // Bi très petit : masse × chaleur massique / (échange × surface), sans retard
        val lent = penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), produit, 0.1)!!
        assertEquals(1.0, lent.inertie / (0.06 / 4.0 * produit.masseVolumique * produit.chaleurMassique / 0.1 / 60.0), 0.01)
        assertEquals(1.0, lent.retard, 0.01)
        // Moins le milieu échange, plus le cœur est lent
        val inerties = MilieuEchange.entries.map { penetrationEmballage(FormeEmballage.BOITE, listOf(72.0, 104.0), CompositionProduit.HUMIDE, 121.0, 20.0, it)!!.inertie }
        assertTrue(inerties.zipWithNext().all { (a, b) -> b > a * 1.1 }, "$inerties")
    }

    @Test
    fun refroidissement_dansLAirBienPlusLentQueDansLEau() {
        fun boudin(milieu: MilieuEchange) = simulerProcede(ProcedeFabrication(10.0, listOf(
                EtapeFabrication(type = TypeEtape.PASTEURISATION, consigne = 85.0, montee = 5.0, duree = 60.0, inertie = 22.6, retard = 1.55),
                penetrationEmballage(FormeEmballage.BOUDIN, listOf(60.0), CompositionProduit.HUMIDE.avecHumidite(70.0), 85.0, 2.0, milieu)!!
                        .let { EtapeFabrication(type = TypeEtape.REFROIDISSEMENT, consigne = 2.0, montee = 5.0, duree = 600.0, inertie = it.inertie, retard = it.retard) }
        )))
        val (eau, souffle, calme) = listOf(MilieuEchange.EAU, MilieuEchange.AIR_PULSE, MilieuEchange.AIR_CALME).map { boudin(it).dureeRefroidissement(63.0, 10.0) }
        assertTrue(eau < 60.0 && souffle in 100.0..140.0 && calme in 180.0..260.0, "$eau / $souffle / $calme")
        // Le calcul se compte sur la courbe : même durée que la lecture point par point
        val p = boudin(MilieuEchange.EAU)
        val sommet = p.points.maxBy { it.produit }.temps
        assertEquals((0 until 60_000).count { sommet + it * 0.01 <= p.dureeTotale && p.temperatureA(sommet + it * 0.01) in 10.0..63.0 } * 0.01, eau, 0.1)
    }

    @Test
    fun calage_retrouveLesParametresQuiOntFaitLesMesures() {
        val avant = EtapeFabrication("e", TypeEtape.EMBOITAGE, consigne = 60.0, duree = 10.0, inertie = 25.0)
        val vrai = ProcedeFabrication(4.0, listOf(avant, sterilisation(17.0, 1.8, montee = 8.0, duree = 60.0), refroidissement))
        val profil = simulerProcede(vrai)
        val mesures = (0..26).map { MesureTemperature(5.0 * it, profil.temperatureA(10.0 + 5.0 * it)) }
        val depart = vrai.copy(etapes = vrai.etapes.map { if (it.id == "e") it else it.copy(inertie = 3.0, retard = 1.0) })
        val c = assertNotNull(calerSurMesures(depart, "s", mesures))
        assertEquals(listOf("s", "r"), c.etapesReglees.map { it.id })
        assertEquals(17.0, c.procede.etapes[1].inertie, 0.3)
        assertEquals(1.8, c.procede.etapes[1].retard, 0.05)
        assertEquals(14.0, c.procede.etapes[2].inertie, 0.5)
        assertEquals(1.4, c.procede.etapes[2].retard, 0.1)
        assertTrue(c.comparaison.ecart < 0.2, "${c.comparaison}")
        // Relevés espacés de 5 min : la ligne droite entre deux points coupe un peu la courbe
        assertEquals(1.0, c.comparaison.effetMesure / c.comparaison.effetCalcule, 0.1)
        assertTrue(abs(c.entreeMesuree!! - c.entreeCalculee) < 0.1)
        // L'étape d'avant, les durées et les températures du milieu ne bougent pas
        assertEquals(depart.etapes.map { listOf(it.consigne, it.montee, it.duree) }, c.procede.etapes.map { listOf(it.consigne, it.montee, it.duree) })
        assertEquals(avant, c.procede.etapes[0])
    }

    @Test
    fun calage_partielOuImpossible() {
        val procede = ProcedeFabrication(20.0, listOf(sterilisation(10.0, 1.5), refroidissement))
        val profil = simulerProcede(procede)
        fun mesures(vararg temps: Double) = temps.map { MesureTemperature(it, profil.temperatureA(it)) }
        // Relevés du seul chauffage : le refroidissement garde ses réglages
        val chauffage = assertNotNull(calerSurMesures(procede, "s", mesures(0.0, 10.0, 20.0, 40.0, 60.0)))
        assertEquals(listOf("s"), chauffage.etapesReglees.map { it.id })
        assertEquals(refroidissement, chauffage.procede.etapes[1])
        assertNull(calerSurMesures(procede, "s", mesures(0.0, 10.0, 20.0)))
        assertNull(calerSurMesures(procede, "absente", mesures(0.0, 10.0, 20.0, 40.0)))
        assertNull(calerSurMesures(procede.copy(etapes = procede.etapes.map { it.copy(duree = -1.0) }), "s", mesures(0.0, 10.0, 20.0, 40.0)))
        // Une inertie encore vide est justement ce qu'on règle
        assertNotNull(calerSurMesures(procede.copy(etapes = procede.etapes.map { it.copy(inertie = Double.NaN) }), "s", mesures(0.0, 10.0, 20.0, 40.0)))
        // Le produit entre plus chaud que dans le calcul : signalé
        val chaud = assertNotNull(calerSurMesures(procede.copy(temperatureInitiale = 5.0), "s", mesures(0.0, 10.0, 20.0, 40.0)))
        assertEquals(20.0, chaud.entreeMesuree)
        assertEquals(5.0, chaud.entreeCalculee)
    }

    @Test
    fun mesures_seComparentTantQueLeurEtapeExiste() {
        val procede = ProcedeFabrication(20.0, listOf(sterilisation(10.0, 1.5), refroidissement), listOf(MesureTemperature(10.0, 60.0), MesureTemperature(500.0, 20.0)), "s")
        // Un relevé après la fin du procédé n'est pas comparé
        assertEquals(1, comparerMesures(procede, simulerProcede(procede))!!.mesures.size)
        assertNull(comparerMesures(procede.copy(etapeMesures = "x"), simulerProcede(procede)))
        assertNull(comparerMesures(procede.copy(mesures = emptyList()), simulerProcede(procede)))
    }

    @Test
    fun lecture_acceptePlusieursPresentations() {
        val attendu = listOf(MesureTemperature(0.0, 30.3), MesureTemperature(5.5, 45.0), MesureTemperature(10.0, 76.8))
        listOf(
                "0;30,3\n5,5;45\n10;76,8",
                "Temps\tTempérature\n0\t30,3\n5,5\t45\n\n10\t76,8\n",
                "0 30.3\n5.5   45\n10 76.8",
                "min,°C\n0,30.3\n5.5,45\n10,76.8",
                "10 ; 76,8\n0 ; 30,3\n5,5 ; 45"
        ).forEach {
            val lecture = lireMesures(it)
            assertEquals(attendu, lecture.mesures, it)
            assertEquals(0, lecture.lignesIgnorees, it)
        }
        val fautive = lireMesures("0;30\nabc\n5;\n7;8;9\n-3;20\n6;900\n10;40")
        assertEquals(listOf(0.0, 10.0), fautive.mesures.map { it.temps })
        assertEquals(5, fautive.lignesIgnorees)
        assertEquals(LectureMesures(emptyList(), 0), lireMesures("  \n"))
    }
}
