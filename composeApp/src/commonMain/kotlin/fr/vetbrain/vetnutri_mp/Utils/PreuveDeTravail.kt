package fr.vetbrain.vetnutri_mp.Utils

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.yield

/**
 * Preuve de calcul du défi anti-robot de l'inscription (serveur : `Auth/RegistrationChallenge`).
 *
 * Il faut trouver un nombre `solution` tel que SHA-256(« défi:solution ») commence par `bits`
 * bits à zéro : environ 2^bits essais, une fraction de seconde pour une inscription, un coût réel
 * pour qui en envoie des milliers. Rien n'est demandé à la personne.
 *
 * SHA-256 est écrit ici (pas de bibliothèque commune à toutes les cibles, wasmJs compris) ; les
 * blocs entiers du défi ne sont calculés qu'une fois, chaque essai ne traite que la fin.
 */
object PreuveDeTravail {

    private val K = intArrayOf(
            0x428a2f98u.toInt(), 0x71374491u.toInt(), 0xb5c0fbcfu.toInt(), 0xe9b5dba5u.toInt(),
            0x3956c25bu.toInt(), 0x59f111f1u.toInt(), 0x923f82a4u.toInt(), 0xab1c5ed5u.toInt(),
            0xd807aa98u.toInt(), 0x12835b01u.toInt(), 0x243185beu.toInt(), 0x550c7dc3u.toInt(),
            0x72be5d74u.toInt(), 0x80deb1feu.toInt(), 0x9bdc06a7u.toInt(), 0xc19bf174u.toInt(),
            0xe49b69c1u.toInt(), 0xefbe4786u.toInt(), 0x0fc19dc6u.toInt(), 0x240ca1ccu.toInt(),
            0x2de92c6fu.toInt(), 0x4a7484aau.toInt(), 0x5cb0a9dcu.toInt(), 0x76f988dau.toInt(),
            0x983e5152u.toInt(), 0xa831c66du.toInt(), 0xb00327c8u.toInt(), 0xbf597fc7u.toInt(),
            0xc6e00bf3u.toInt(), 0xd5a79147u.toInt(), 0x06ca6351u.toInt(), 0x14292967u.toInt(),
            0x27b70a85u.toInt(), 0x2e1b2138u.toInt(), 0x4d2c6dfcu.toInt(), 0x53380d13u.toInt(),
            0x650a7354u.toInt(), 0x766a0abbu.toInt(), 0x81c2c92eu.toInt(), 0x92722c85u.toInt(),
            0xa2bfe8a1u.toInt(), 0xa81a664bu.toInt(), 0xc24b8b70u.toInt(), 0xc76c51a3u.toInt(),
            0xd192e819u.toInt(), 0xd6990624u.toInt(), 0xf40e3585u.toInt(), 0x106aa070u.toInt(),
            0x19a4c116u.toInt(), 0x1e376c08u.toInt(), 0x2748774cu.toInt(), 0x34b0bcb5u.toInt(),
            0x391c0cb3u.toInt(), 0x4ed8aa4au.toInt(), 0x5b9cca4fu.toInt(), 0x682e6ff3u.toInt(),
            0x748f82eeu.toInt(), 0x78a5636fu.toInt(), 0x84c87814u.toInt(), 0x8cc70208u.toInt(),
            0x90befffau.toInt(), 0xa4506cebu.toInt(), 0xbef9a3f7u.toInt(), 0xc67178f2u.toInt()
    )

    private val INITIAL = intArrayOf(
            0x6a09e667u.toInt(), 0xbb67ae85u.toInt(), 0x3c6ef372u.toInt(), 0xa54ff53au.toInt(),
            0x510e527fu.toInt(), 0x9b05688cu.toInt(), 0x1f83d9abu.toInt(), 0x5be0cd19u.toInt()
    )

    /** Traite un bloc de 64 octets de [bloc] à partir de [debut] ; [w] : tampon de 64 mots. */
    private fun compresser(etat: IntArray, bloc: ByteArray, debut: Int, w: IntArray) {
        for (i in 0 until 16) {
            val p = debut + i * 4
            w[i] = ((bloc[p].toInt() and 0xff) shl 24) or ((bloc[p + 1].toInt() and 0xff) shl 16) or
                    ((bloc[p + 2].toInt() and 0xff) shl 8) or (bloc[p + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val a = w[i - 15]
            val b = w[i - 2]
            val s0 = a.rotateRight(7) xor a.rotateRight(18) xor (a ushr 3)
            val s1 = b.rotateRight(17) xor b.rotateRight(19) xor (b ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = etat[0]; var b = etat[1]; var c = etat[2]; var d = etat[3]
        var e = etat[4]; var f = etat[5]; var g = etat[6]; var h = etat[7]
        for (i in 0 until 64) {
            val t1 = h + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + K[i] + w[i]
            val t2 = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
            h = g; g = f; f = e; e = d + t1
            d = c; c = b; b = a; a = t1 + t2
        }
        etat[0] += a; etat[1] += b; etat[2] += c; etat[3] += d
        etat[4] += e; etat[5] += f; etat[6] += g; etat[7] += h
    }

    /**
     * Empreinte en cours d'un message dont le début ([prefixe]) ne change pas : ses blocs entiers
     * sont traités une fois, [terminer] ne calcule que le reste suivi de la fin donnée.
     */
    private class Calcul(prefixe: ByteArray, finMax: Int) {
        private val w = IntArray(64)
        private val base = INITIAL.copyOf()
        private val etat = IntArray(8)
        private val reste = prefixe.size % 64
        private val dejaTraites = prefixe.size - reste
        private val tampon = ByteArray(((reste + finMax + 9 + 63) / 64) * 64)

        init {
            var p = 0
            while (p < dejaTraites) {
                compresser(base, prefixe, p, w)
                p += 64
            }
            prefixe.copyInto(tampon, 0, dejaTraites, prefixe.size)
        }

        /** État final (8 mots) du message préfixe + [longueur] octets de [fin] à partir de [depuis]. */
        fun terminer(fin: ByteArray, depuis: Int, longueur: Int): IntArray {
            var n = reste
            fin.copyInto(tampon, n, depuis, depuis + longueur)
            n += longueur
            val bits = (dejaTraites + n).toLong() * 8
            tampon[n++] = 0x80.toByte()
            val total = ((n + 8 + 63) / 64) * 64
            while (n < total - 8) tampon[n++] = 0
            for (i in 0 until 8) tampon[n++] = (bits ushr (56 - 8 * i)).toByte()
            base.copyInto(etat)
            var p = 0
            while (p < total) {
                compresser(etat, tampon, p, w)
                p += 64
            }
            return etat
        }
    }

    /** SHA-256 de [octets] (32 octets). */
    fun sha256(octets: ByteArray): ByteArray {
        val etat = Calcul(octets, 0).terminer(ByteArray(0), 0, 0)
        return ByteArray(32) { i -> (etat[i / 4] ushr (24 - 8 * (i % 4))).toByte() }
    }

    /** Vrai si l'état commence par au moins [bits] bits à zéro. */
    private fun assezDeZeros(etat: IntArray, bits: Int): Boolean {
        var restants = bits
        var i = 0
        while (restants >= 32) {
            if (etat[i++] != 0) return false
            restants -= 32
        }
        return restants == 0 || (etat[i] ushr (32 - restants)) == 0
    }

    /** La [solution] répond-elle au [defi] pour cette difficulté ? */
    fun verifie(defi: String, solution: String, bits: Int): Boolean {
        val fin = solution.encodeToByteArray()
        return bits in 0..256 && assezDeZeros(Calcul("$defi:".encodeToByteArray(), fin.size).terminer(fin, 0, fin.size), bits)
    }

    /**
     * Cherche la solution du [defi] (nombre décimal). Le calcul rend la main toutes les
     * [tranche] millisecondes environ : la page reste vivante et l'annulation est prise en compte.
     */
    suspend fun resoudre(defi: String, bits: Int, tranche: Int = 25): String {
        require(bits in 0..40) { "Difficulté hors limites : $bits" }
        val calcul = Calcul("$defi:".encodeToByteArray(), 20)
        // Compteur décimal tenu en chiffres (pas de conversion ni d'allocation par essai).
        val chiffres = ByteArray(20) { '0'.code.toByte() }
        var debut = 19
        var repere = TimeSource.Monotonic.markNow()
        var essais = 0
        while (true) {
            if (assezDeZeros(calcul.terminer(chiffres, debut, 20 - debut), bits)) {
                return chiffres.decodeToString(debut, 20)
            }
            // Suivant.
            var i = 19
            while (true) {
                if (chiffres[i] != '9'.code.toByte()) {
                    chiffres[i]++
                    break
                }
                chiffres[i] = '0'.code.toByte()
                i--
                if (i < debut) {
                    debut = i
                    chiffres[i] = '1'.code.toByte()
                    break
                }
            }
            if (++essais and 0x3ff == 0 && repere.elapsedNow() >= tranche.milliseconds) {
                yield()
                repere = TimeSource.Monotonic.markNow()
            }
        }
    }
}
