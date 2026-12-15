package fr.vetbrain.vetnutri_mp.Utils

import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Preuve de calcul du défi anti-robot : même SHA-256 que le serveur (`hash('sha256', …)`). */
class PreuveDeTravailTest {

    private fun reference(octets: ByteArray) = MessageDigest.getInstance("SHA-256").digest(octets)

    private fun bitsAZero(empreinte: ByteArray): Int {
        var bits = 0
        for (octet in empreinte) {
            val v = octet.toInt() and 0xff
            if (v == 0) { bits += 8; continue }
            return bits + (Integer.numberOfLeadingZeros(v) - 24)
        }
        return bits
    }

    @Test
    fun sha256EgalACeluiDeLaPlateformeATouteLongueur() {
        val hasard = Random(2026)
        // Toutes les longueurs autour des limites de bloc (55, 56, 63, 64, 119, 120…).
        for (longueur in 0..200) {
            val octets = hasard.nextBytes(longueur)
            assertContentEquals(reference(octets), PreuveDeTravail.sha256(octets), "longueur $longueur")
        }
        assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                PreuveDeTravail.sha256("abc".encodeToByteArray()).joinToString("") { "%02x".format(it) }
        )
    }

    @Test
    fun solutionTrouveeEtVerifieeCommeLeServeur() = runBlocking {
        // Défis de longueurs variées : le début déjà calculé change de taille.
        for (defi in listOf("d", "v1.1797163200.12.0123456789abcdef0123456789abcdef." + "a".repeat(64), "x".repeat(63), "y".repeat(64), "z".repeat(130))) {
            val bits = 12
            val solution = PreuveDeTravail.resoudre(defi, bits)
            assertTrue(solution.all { it in '0'..'9' } && (solution == "0" || !solution.startsWith("0")), solution)
            val empreinte = reference("$defi:$solution".encodeToByteArray())
            assertTrue(bitsAZero(empreinte) >= bits, "$defi → $solution")
            assertTrue(PreuveDeTravail.verifie(defi, solution, bits))
            // C'est la première solution : aucun nombre plus petit ne convient.
            for (n in 0 until solution.toInt()) {
                assertFalse(bitsAZero(reference("$defi:$n".encodeToByteArray())) >= bits, "$n convenait déjà")
            }
        }
    }

    @Test
    fun solutionFausseRefusee() {
        val defi = "defi-de-test"
        val fausse = (0..1000).first { bitsAZero(reference("$defi:$it".encodeToByteArray())) < 8 }.toString()
        assertFalse(PreuveDeTravail.verifie(defi, fausse, 8))
        assertTrue(PreuveDeTravail.verifie(defi, fausse, 0))
    }
}
