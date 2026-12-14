package fr.vetbrain.vetnutri_mp.Utils

/**
 * Code QR calculé sans bibliothèque ni réseau (octets UTF-8, correction d'erreur M, versions 1 à 10 :
 * jusqu'à 213 octets), pour toutes les cibles, version web comprise. Sert à l'adresse `otpauth://`
 * de la double authentification : le secret ne quitte jamais l'application.
 */
object CodeQr {
    /** Longueur maximale du texte, en octets UTF-8. */
    const val OCTETS_MAX = 213

    private class Version(val ecParBloc: Int, val blocs1: Int, val donnees1: Int, val blocs2: Int = 0) {
        val octetsDonnees get() = blocs1 * donnees1 + blocs2 * (donnees1 + 1)
    }

    /** Niveau M : octets de correction par bloc, blocs et octets de données (ISO/IEC 18004, table 9). */
    private val VERSIONS = listOf(
            Version(10, 1, 16), Version(16, 1, 28), Version(26, 1, 44), Version(18, 2, 32), Version(24, 2, 43),
            Version(16, 4, 27), Version(18, 4, 31), Version(22, 2, 38, 2), Version(22, 3, 36, 2), Version(26, 4, 43, 1)
    )
    private val ALIGNEMENTS = listOf(
            listOf(), listOf(6, 18), listOf(6, 22), listOf(6, 26), listOf(6, 30),
            listOf(6, 34), listOf(6, 22, 38), listOf(6, 24, 42), listOf(6, 26, 46), listOf(6, 28, 50)
    )

    /**
     * Modules du code (`true` = noir), ligne par ligne, sans la marge blanche ; null si [texte] est
     * trop long. [masqueImpose] (0 à 7) ne sert qu'aux tests : sinon le masque le moins pénalisé.
     */
    fun matrice(texte: String, masqueImpose: Int? = null): List<BooleanArray>? {
        val octets = texte.encodeToByteArray()
        val numero = (1..VERSIONS.size).firstOrNull { octets.size <= capacite(it) } ?: return null
        val mots = entrelacer(VERSIONS[numero - 1], motsDeDonnees(octets, numero))
        val taille = 17 + 4 * numero
        val modules = Array(taille) { BooleanArray(taille) }
        val reserves = Array(taille) { BooleanArray(taille) }
        tracerMotifs(modules, reserves, numero)
        placer(modules, reserves, mots)
        val masques = masqueImpose?.let { listOf(it) } ?: (0..7).toList()
        return masques.map { masque ->
            val essai = Array(taille) { modules[it].copyOf() }
            masquer(essai, reserves, masque)
            tracerFormat(essai, reserves, masque)
            essai
        }.minBy { penalite(it) }.toList()
    }

    private fun capacite(numero: Int): Int =
            VERSIONS[numero - 1].octetsDonnees - if (numero < 10) 2 else 3

    private fun motsDeDonnees(octets: ByteArray, numero: Int): IntArray {
        val total = VERSIONS[numero - 1].octetsDonnees
        val bits = ArrayList<Boolean>(total * 8)
        fun ajouter(valeur: Int, longueur: Int) { for (i in longueur - 1 downTo 0) bits.add((valeur ushr i) and 1 == 1) }
        ajouter(0b0100, 4)
        ajouter(octets.size, if (numero < 10) 8 else 16)
        octets.forEach { ajouter(it.toInt() and 0xFF, 8) }
        ajouter(0, minOf(4, total * 8 - bits.size))
        ajouter(0, (8 - bits.size % 8) % 8)
        var bourrage = 0xEC
        while (bits.size < total * 8) { ajouter(bourrage, 8); bourrage = bourrage xor 0xEC xor 0x11 }
        return IntArray(total) { i -> (0..7).fold(0) { v, b -> (v shl 1) or (if (bits[i * 8 + b]) 1 else 0) } }
    }

    private fun entrelacer(version: Version, donnees: IntArray): IntArray {
        val diviseur = diviseurReedSolomon(version.ecParBloc)
        val blocs = ArrayList<IntArray>()
        var debut = 0
        for (i in 0 until version.blocs1 + version.blocs2) {
            val longueur = version.donnees1 + if (i < version.blocs1) 0 else 1
            blocs.add(donnees.copyOfRange(debut, debut + longueur))
            debut += longueur
        }
        val corrections = blocs.map { resteReedSolomon(it, diviseur) }
        val sortie = ArrayList<Int>()
        for (i in 0..version.donnees1) blocs.forEach { if (i < it.size) sortie.add(it[i]) }
        for (i in 0 until version.ecParBloc) corrections.forEach { sortie.add(it[i]) }
        return sortie.toIntArray()
    }

    private fun multiplier(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z and 0xFF
    }

    private fun diviseurReedSolomon(degre: Int): IntArray {
        val resultat = IntArray(degre)
        resultat[degre - 1] = 1
        var racine = 1
        repeat(degre) {
            for (j in 0 until degre) {
                resultat[j] = multiplier(resultat[j], racine)
                if (j + 1 < degre) resultat[j] = resultat[j] xor resultat[j + 1]
            }
            racine = multiplier(racine, 2)
        }
        return resultat
    }

    private fun resteReedSolomon(donnees: IntArray, diviseur: IntArray): IntArray {
        val reste = IntArray(diviseur.size)
        for (octet in donnees) {
            val facteur = octet xor reste[0]
            for (i in 0 until reste.size - 1) reste[i] = reste[i + 1]
            reste[reste.size - 1] = 0
            for (i in reste.indices) reste[i] = reste[i] xor multiplier(diviseur[i], facteur)
        }
        return reste
    }

    private fun tracerMotifs(modules: Array<BooleanArray>, reserves: Array<BooleanArray>, numero: Int) {
        val taille = modules.size
        fun poser(x: Int, y: Int, noir: Boolean) {
            if (x !in 0 until taille || y !in 0 until taille) return
            modules[y][x] = noir
            reserves[y][x] = true
        }
        // Synchronisation
        for (i in 0 until taille) { poser(6, i, i % 2 == 0); poser(i, 6, i % 2 == 0) }
        // Repères de position (avec leur séparateur blanc)
        for ((cx, cy) in listOf(3 to 3, taille - 4 to 3, 3 to taille - 4)) {
            for (dy in -4..4) for (dx in -4..4) {
                val distance = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                poser(cx + dx, cy + dy, distance != 2 && distance != 4)
            }
        }
        // Repères d'alignement, sauf sur les trois repères de position
        val positions = ALIGNEMENTS[numero - 1]
        for ((i, cx) in positions.withIndex()) for ((j, cy) in positions.withIndex()) {
            val dernier = positions.size - 1
            if ((i == 0 && j == 0) || (i == 0 && j == dernier) || (i == dernier && j == 0)) continue
            for (dy in -2..2) for (dx in -2..2) poser(cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        }
        // Zones du format (remplies après le masque) et module noir
        tracerFormat(modules, reserves, 0)
        // Numéro de version (à partir de la version 7)
        if (numero >= 7) {
            var reste = numero
            repeat(12) { reste = (reste shl 1) xor ((reste ushr 11) * 0x1F25) }
            val bits = (numero shl 12) or reste
            for (i in 0 until 18) {
                val noir = (bits ushr i) and 1 == 1
                val a = taille - 11 + i % 3
                val b = i / 3
                poser(a, b, noir)
                poser(b, a, noir)
            }
        }
    }

    /** Format : niveau M (00) et masque, protégés par un code BCH (15, 5). */
    private fun tracerFormat(modules: Array<BooleanArray>, reserves: Array<BooleanArray>, masque: Int) {
        val taille = modules.size
        var reste = masque
        repeat(10) { reste = (reste shl 1) xor ((reste ushr 9) * 0x537) }
        val bits = ((masque shl 10) or reste) xor 0x5412
        fun bit(i: Int) = (bits ushr i) and 1 == 1
        fun poser(x: Int, y: Int, noir: Boolean) { modules[y][x] = noir; reserves[y][x] = true }
        for (i in 0..5) poser(8, i, bit(i))
        poser(8, 7, bit(6)); poser(8, 8, bit(7)); poser(7, 8, bit(8))
        for (i in 9..14) poser(14 - i, 8, bit(i))
        for (i in 0..7) poser(taille - 1 - i, 8, bit(i))
        for (i in 8..14) poser(8, taille - 15 + i, bit(i))
        poser(8, taille - 8, true)
    }

    private fun placer(modules: Array<BooleanArray>, reserves: Array<BooleanArray>, mots: IntArray) {
        val taille = modules.size
        var i = 0
        var droite = taille - 1
        while (droite >= 1) {
            if (droite == 6) droite = 5
            for (vertical in 0 until taille) for (j in 0..1) {
                val x = droite - j
                val versLeHaut = (droite + 1) and 2 == 0
                val y = if (versLeHaut) taille - 1 - vertical else vertical
                if (!reserves[y][x] && i < mots.size * 8) {
                    modules[y][x] = (mots[i ushr 3] ushr (7 - (i and 7))) and 1 == 1
                    i++
                }
            }
            droite -= 2
        }
    }

    private fun masquer(modules: Array<BooleanArray>, reserves: Array<BooleanArray>, masque: Int) {
        for (y in modules.indices) for (x in modules.indices) {
            if (reserves[y][x]) continue
            val inverser = when (masque) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> (x / 3 + y / 2) % 2 == 0
                5 -> x * y % 2 + x * y % 3 == 0
                6 -> (x * y % 2 + x * y % 3) % 2 == 0
                else -> ((x + y) % 2 + x * y % 3) % 2 == 0
            }
            if (inverser) modules[y][x] = !modules[y][x]
        }
    }

    /** Pénalité de lisibilité d'un masque (suites, blocs, faux repères, équilibre noir / blanc). */
    private fun penalite(m: Array<BooleanArray>): Int {
        val taille = m.size
        var total = 0
        fun ligne(lire: (Int) -> Boolean) {
            var suite = 1
            for (i in 1 until taille) {
                if (lire(i) == lire(i - 1)) suite++ else { if (suite >= 5) total += suite - 2; suite = 1 }
            }
            if (suite >= 5) total += suite - 2
            // Faux repère : 1011101 précédé ou suivi de quatre modules blancs
            for (i in 0..taille - 7) {
                if (lire(i) && !lire(i + 1) && lire(i + 2) && lire(i + 3) && lire(i + 4) && !lire(i + 5) && lire(i + 6)) {
                    val avant = (1..4).all { i - it < 0 || !lire(i - it) }
                    val apres = (1..4).all { i + 6 + it >= taille || !lire(i + 6 + it) }
                    if (avant || apres) total += 40
                }
            }
        }
        for (i in 0 until taille) { ligne { m[i][it] }; ligne { m[it][i] } }
        for (y in 0 until taille - 1) for (x in 0 until taille - 1) {
            val c = m[y][x]
            if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) total += 3
        }
        val noirs = m.sumOf { l -> l.count { it } }
        total += (kotlin.math.abs(noirs * 20 - taille * taille * 10) / (taille * taille)) * 10
        return total
    }
}
