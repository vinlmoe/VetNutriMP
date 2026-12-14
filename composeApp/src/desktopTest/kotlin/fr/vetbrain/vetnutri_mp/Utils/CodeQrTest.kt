package fr.vetbrain.vetnutri_mp.Utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import qrcode.QRCode
import qrcode.raw.ErrorCorrectionLevel
import qrcode.raw.MaskPattern

/** [CodeQr] comparé module par module à qrcode-kotlin (même version, niveau M, même masque). */
class CodeQrTest {
    private fun dessin(matrice: List<BooleanArray>) = matrice.joinToString("\n") { l -> l.joinToString("") { if (it) "#" else "." } }

    @Test
    fun memeCodeQueLaBibliothequeDeReferencePourChaqueVersionEtMasque() {
        val base = "otpauth://totp/VetNutri:é@example.org?secret=JBSWY3DPEHPK3PXP&issuer=VetNutri"
        // Longueurs qui couvrent les versions 1 à 10 (dont les limites de capacité).
        val longueurs = listOf(1, 14, 15, 26, 42, 62, 84, 106, 122, 152, 180, 181, 213)
        val versions = mutableSetOf<Int>()
        for (longueur in longueurs) {
            val texte = base.repeat(4).take(longueur).let {
                // Longueur exacte en octets UTF-8 (le « é » en compte deux).
                var t = it
                while (t.encodeToByteArray().size > longueur) t = t.dropLast(1)
                t.padEnd(t.length + longueur - t.encodeToByteArray().size, 'x')
            }
            assertEquals(longueur, texte.encodeToByteArray().size)
            for (masque in 0..7) {
                val matrice = assertNotNull(CodeQr.matrice(texte, masque), "longueur $longueur")
                val version = (matrice.size - 17) / 4
                versions += version
                val reference = QRCode.ofSquares()
                        .withErrorCorrectionLevel(ErrorCorrectionLevel.MEDIUM)
                        .withInformationDensity(version)
                        .withMaskPattern(MaskPattern.entries[masque])
                        .build(texte).rawData
                assertEquals(
                        reference.joinToString("\n") { l -> l.joinToString("") { if (it.dark) "#" else "." } },
                        dessin(matrice),
                        "longueur $longueur, version $version, masque $masque"
                )
            }
        }
        assertEquals((1..10).toSet(), versions)
    }

    @Test
    fun texteTropLongRefuse() {
        assertNotNull(CodeQr.matrice("a".repeat(CodeQr.OCTETS_MAX)))
        assertNull(CodeQr.matrice("a".repeat(CodeQr.OCTETS_MAX + 1)))
    }

    @Test
    fun masqueChoisiDonneUnCodeDeLaBonneTaille() {
        val matrice = assertNotNull(CodeQr.matrice("otpauth://totp/VetNutri:a@b.fr?secret=JBSWY3DPEHPK3PXP&issuer=VetNutri"))
        assertEquals(matrice.size, matrice[0].size)
        assertEquals(0, (matrice.size - 17) % 4)
    }
}
