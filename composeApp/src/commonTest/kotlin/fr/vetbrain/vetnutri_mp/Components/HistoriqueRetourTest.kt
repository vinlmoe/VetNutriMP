package fr.vetbrain.vetnutri_mp.Components

import kotlin.test.Test
import kotlin.test.assertEquals

class HistoriqueRetourTest {
    /** Historique d'un onglet : comme dans un navigateur, un déplacement n'a lieu qu'après coup. */
    private class Onglet : EntreesHistorique {
        val entrees = mutableListOf(0)
        var courante = 0
        private val enAttente = ArrayDeque<Int>()
        var signaler: () -> Unit = {}

        override val position get() = entrees[courante]
        override fun ajouter(position: Int) {
            while (entrees.size > courante + 1) entrees.removeAt(entrees.lastIndex)
            entrees += position
            courante++
        }
        override fun deplacer(pas: Int) { enAttente += pas }

        /** Exécute les déplacements demandés, un par un. */
        fun laisserFaire() {
            while (enAttente.isNotEmpty()) {
                courante += enAttente.removeFirst()
                signaler()
            }
        }
        fun fleche(pas: Int) { deplacer(pas); laisserFaire() }
    }

    private val onglet = Onglet()
    private var niveau = 0
    private var retenu = false
    private var retours = 0

    /** Application qui recule d'un écran à chaque Retour, sauf si elle le refuse ([retenu]). */
    private val historique = HistoriqueRetour(onglet) {
        retours++
        if (!retenu) niveau--
    }.also { h -> onglet.signaler = h::auDeplacement }

    private fun aller(profondeur: Int) {
        niveau = profondeur
        suivre()
    }
    private fun suivre() {
        historique.suivre(niveau)
        onglet.laisserFaire()
    }

    @Test
    fun flecheDuNavigateur_reculeDansLApplicationPuisLaQuitte() {
        aller(1)
        aller(2)
        assertEquals(listOf(0, 1, 2), onglet.entrees)
        onglet.fleche(-1); suivre()
        assertEquals(1, niveau)
        onglet.fleche(-1); suivre()
        assertEquals(0, niveau)
        assertEquals(2, retours)
        assertEquals(0, onglet.courante, "sur la liste, la flèche suivante quitte la page")
    }

    @Test
    fun boutonRetourDeLEcran_neCompteQuUneFois() {
        aller(2)
        aller(1)
        assertEquals(1, onglet.position)
        assertEquals(0, retours, "le déplacement demandé par l'application n'est pas un Retour")
        aller(0)
        assertEquals(0, onglet.position)
        assertEquals(0, retours)
    }

    @Test
    fun retourRefuse_laFlecheSertEncore() {
        aller(1)
        retenu = true
        onglet.fleche(-1); suivre()
        assertEquals(1, niveau)
        assertEquals(1, onglet.position, "l'écran est resté : son entrée est remise")
        retenu = false
        onglet.fleche(-1); suivre()
        assertEquals(0, niveau)
    }

    @Test
    fun flecheEnAvant_neRouvrePasUnEcranFerme() {
        aller(1)
        aller(0)
        onglet.fleche(1)
        assertEquals(0, retours)
        assertEquals(0, onglet.position)
    }

    @Test
    fun ecranOuvertPendantUnDeplacement_lHistoriqueSuit() {
        aller(2)
        niveau = 0
        historique.suivre(0)
        niveau = 1
        historique.suivre(1)
        onglet.laisserFaire(); suivre()
        assertEquals(1, onglet.position)
        assertEquals(0, retours)
    }
}
