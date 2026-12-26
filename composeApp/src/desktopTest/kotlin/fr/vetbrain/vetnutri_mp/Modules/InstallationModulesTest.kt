package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Compléments de Word et de PowerPoint fabriqués par le logiciel, et leur installation. */
class InstallationModulesTest {
    private val dossier = BaseDocuments.dossier("installation-${System.nanoTime()}")

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    @AfterTest
    fun nettoyer() {
        if (System.getenv("VETNUTRI_MODULES_SORTIE") == null) dossier.deleteRecursively()
        LocalizationManager.initialize("fr")
    }

    private fun contenu(archive: ByteArray): Map<String, ByteArray> = ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
        generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
    }

    /** Inverse de [compresserVba]. */
    private fun decompresser(x: ByteArray): ByteArray {
        val sortie = java.io.ByteArrayOutputStream()
        fun u16(i: Int) = (x[i].toInt() and 0xFF) or (x[i + 1].toInt() and 0xFF shl 8)
        assertEquals(1, x[0])
        var i = 1
        while (i < x.size) {
            val entete = u16(i)
            assertEquals(0xB, entete ushr 12)
            val fin = i + (entete and 0xFFF) + 3
            i += 2
            var bloc = ByteArray(0)
            while (i < fin) {
                val drapeaux = x[i++].toInt()
                for (rang in 0 until 8) {
                    if (i >= fin) break
                    if (drapeaux ushr rang and 1 == 0) bloc += x[i++] else {
                        var bits = 4
                        while (1 shl bits < bloc.size) bits++
                        val jeton = u16(i)
                        i += 2
                        val distance = (jeton ushr (16 - bits)) + 1
                        repeat((jeton and (0xFFFF ushr bits)) + 3) { bloc += bloc[bloc.size - distance] }
                    }
                }
            }
            sortie.write(bloc)
        }
        return sortie.toByteArray()
    }

    @Test
    fun laCompressionVbaSeRelit() {
        val textes = listOf("a", "aaaaaaaaaaaaaaaaaaaaaaaaaa", "#aaabcdefaaaaghijaaaaaklaaamnopqaaaaaaaaaaaarstuvwxyzaaa", ModuleOffice.WORD.macros(false), "x".repeat(9000))
        textes.forEach { assertContentEquals(it.toByteArray(), decompresser(compresserVba(it.toByteArray()))) }
        // Exemple de la spécification [MS-OVBA], 3.2.3 : 73 fois la même lettre
        assertEquals("0103B0026145 00".replace(" ", ""), compresserVba("a".repeat(73).toByteArray()).joinToString("") { "%02X".format(it) })
    }

    @Test
    fun lesMacrosSontCompletesDansChaqueLangue() {
        listOf("fr", "en", "zh").forEach { langue ->
            LocalizationManager.initialize(langue)
            ModuleOffice.entries.forEach { module ->
                listOf(true, false).forEach { aLaMain ->
                    val macros = module.macros(aLaMain)
                    assertFalse("{{" in macros || "@MODULE@" in macros || "@DESCRIPTION@" in macros || "<ruban>" in macros || "<secours>" in macros)
                    assertEquals(!aLaMain, "IRibbonControl" in macros)
                    assertEquals(aLaMain, "CommandBar" in macros)
                    // L'éditeur Visual Basic lit la page de code 1252, et refuse les lignes trop longues
                    assertEquals(macros, String(macros.toByteArray(charset("windows-1252")), charset("windows-1252")))
                    assertTrue(macros.lines().all { it.length < 1000 })
                    // Chaque ligne se termine comme Windows l'attend
                    assertEquals(macros.count { it == '\n' }, macros.count { it == '\r' })
                    assertEquals(Regex("(?m)^(Public|Private) (Sub|Function) ").findAll(macros).count(), Regex("(?m)^End (Sub|Function)").findAll(macros).count())
                    if (langue == "en") assertFalse("l'animal" in macros.lines().filterNot { it.trimStart().startsWith("'") }.joinToString())
                }
            }
        }
    }

    @Test
    fun lesComplementsSontDesFichiersOfficeComplets() {
        ModuleOffice.entries.forEach { module ->
            val octets = module.complement()
            assertContentEquals(octets, module.complement(), "Le même complément à chaque fois")
            val parties = contenu(octets)
            parties.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }.forEach { (_, xml) ->
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml))
            }
            // Chaque cible d'une relation existe
            parties.filterKeys { it.endsWith(".rels") }.forEach { (nom, xml) ->
                val base = File("/" + nom.substringBefore("_rels/"))
                Regex("Target=\"([^\"]+)\"").findAll(xml.decodeToString()).forEach { cible ->
                    assertTrue(File(base, cible.groupValues[1]).normalize().path.drop(1) in parties, "$nom -> ${cible.groupValues[1]}")
                }
            }
            val ruban = parties.getValue("customUI/customUI.xml").decodeToString()
            val macros = module.macros(aLaMain = false)
            Regex("onAction=\"([^\"]+)\"").findAll(ruban).toList().also { assertEquals(3, it.size) }.forEach { assertTrue("Public Sub ${it.groupValues[1]}(" in macros) }
            if (System.getenv("VETNUTRI_MODULES_SORTIE") != null) File(dossier, module.fichier).writeBytes(octets)
        }
    }

    @Test
    fun installerSousWindows() {
        val reglages = File(dossier, "Roaming")
        var choisi: File? = null
        val installation = InstallationModules(Poste.WINDOWS, dossier, reglages) { choisi }
        assertFalse(installation.installe(ModuleOffice.WORD))
        installation.mettreAJour()
        assertFalse(reglages.exists(), "Rien n'est posé sans qu'on l'ait demandé")
        assertEquals(File(reglages, "Microsoft/Word/STARTUP/VetNutri.dotm"), installation.installer(ModuleOffice.WORD))
        assertEquals(File(reglages, "Microsoft/AddIns/VetNutri.ppam"), installation.installer(ModuleOffice.POWERPOINT))
        assertTrue(installation.installe(ModuleOffice.WORD))

        val word = File(reglages, "Microsoft/Word/STARTUP/VetNutri.dotm")
        word.setLastModified(1_000_000_000_000)
        installation.mettreAJour()
        assertEquals(1_000_000_000_000, word.lastModified(), "À jour : pas réécrit")
        LocalizationManager.initialize("en")
        installation.mettreAJour()
        assertContentEquals(ModuleOffice.WORD.complement(), word.readBytes())

        installation.retirer(ModuleOffice.WORD)
        assertFalse(word.exists())
        assertTrue(installation.installe(ModuleOffice.POWERPOINT))
        choisi = File(dossier, "Modèles").apply { mkdirs() }
        assertEquals(File(choisi, "VetNutri.dotm"), installation.installer(ModuleOffice.WORD))
    }

    @Test
    fun installerSurMac() {
        val installation = InstallationModules(Poste.MAC, dossier, File(dossier, "sans objet")) { null }
        ModuleOffice.entries.forEach { installation.installer(it) }
        val groupe = File(dossier, "Library/Group Containers/UBF8T346G9.Office/User Content.localized")
        assertTrue(File(groupe, "Startup.localized/Word/VetNutri.dotm").isFile)
        assertTrue(File(groupe, "Add-Ins.localized/VetNutri.ppam").isFile)
        val scripts = listOf("com.microsoft.Word", "com.microsoft.Powerpoint").map { File(dossier, "Library/Application Scripts/$it/VetNutri.applescript") }
        assertTrue(scripts.all { it.isFile })
        assertTrue(scripts.first().readText().all { it.code < 127 })
        installation.retirer(ModuleOffice.WORD)
        assertEquals(listOf(false, true), scripts.map { it.isFile })
    }

    @Test
    fun ailleursIlResteLesFichiersEtLatex() {
        val installation = InstallationModules(Poste.AUTRE, dossier, dossier) { null }
        assertFalse(installation.disponible)
        assertNull(installation.fichier(ModuleOffice.WORD))
        assertFailsWith<ErreurModule> { installation.installer(ModuleOffice.WORD) }
        val fichiers = InstallationModules.enregistrerDans(File(dossier, "a-distribuer"))
        assertEquals(listOf("VetNutri.dotm", "VetNutri.ppam", "vetnutri.sty", "VetNutri.applescript", "LISEZMOI.txt"), fichiers.map { it.name })
        assertTrue(fichiers.all { it.length() > 500 })
    }
}
