package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Localization.translate
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/** Logiciel de bureautique servi par un module. */
internal enum class ModuleOffice(val nom: String, val fichier: String, val source: String) {
    WORD("Word", "VetNutri.dotm", "word"),
    POWERPOINT("PowerPoint", "VetNutri.ppam", "powerpoint");

    /**
     * Macros du module, dans la langue de l'interface. [aLaMain] : pour un fichier `.bas` importé dans l'éditeur Visual Basic,
     * qui pose ses propres boutons ; sinon les commandes sont dans le ruban du fichier.
     */
    fun macros(aLaMain: Boolean): String {
        fun chaine(texte: String) = texte.replace("\"", "\"\"").replace("\n", " ")
        val (description, propre) = ressourceModule("$source.bas", ::chaine).split("\n\n", limit = 2)
        val sansObjet = if (aLaMain) "ruban" else "secours"
        return (ressourceModule("commun.bas", ::chaine).replace("@DESCRIPTION@", description).replace("@MODULE@", source) + "\n" + propre)
            .replace(Regex("(?s)'<$sansObjet>\n.*?'</$sansObjet>\n"), "").replace(Regex("'</?(ruban|secours)>\n"), "")
            .replace("\r\n", "\n").replace("\n", "\r\n")
    }

    /** Complément complet, à déposer dans le dossier de démarrage du logiciel. */
    fun complement(): ByteArray = if (this == WORD) complementWord(macros(aLaMain = false)) else complementPowerPoint(macros(aLaMain = false))
}

private const val RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val ENTETE = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

/** Module « ThisDocument », que Word attend dans tout projet. */
private val THIS_DOCUMENT = ModuleVba(
    "ThisDocument",
    listOf(
        "VB_Name = \"ThisDocument\"", "VB_Base = \"0{00020906-0000-0000-C000-000000000046}\"", "VB_GlobalNameSpace = False", "VB_Creatable = False",
        "VB_PredeclaredId = True", "VB_Exposed = True", "VB_TemplateDerived = False", "VB_Customizable = True"
    ).joinToString("") { "Attribute $it\r\n" }, document = true
)

private fun complementWord(macros: String): ByteArray = archive(
    principal = "word/document.xml",
    types = mapOf("word/document.xml" to "application/vnd.ms-word.template.macroEnabledTemplate.main+xml"),
    parties = mapOf(
        "word/document.xml" to """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p/><w:sectPr/></w:body></w:document>""",
        "word/_rels/document.xml.rels" to relations("macros" to ("http://schemas.microsoft.com/office/2006/relationships/vbaProject" to "vbaProject.bin"))
    ),
    binaires = mapOf("word/vbaProject.bin" to projetVba(listOf(THIS_DOCUMENT, ModuleVba("VetNutri", macros))))
)

private fun complementPowerPoint(macros: String): ByteArray {
    val espaces = """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="$RELATIONS" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main""""
    val vide = """<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>"""
    val type = "application/vnd.openxmlformats-officedocument"
    return archive(
        principal = "ppt/presentation.xml",
        types = mapOf(
            "ppt/presentation.xml" to "application/vnd.ms-powerpoint.addin.macroEnabled.main+xml",
            "ppt/slideMasters/slideMaster1.xml" to "$type.presentationml.slideMaster+xml",
            "ppt/slideLayouts/slideLayout1.xml" to "$type.presentationml.slideLayout+xml",
            "ppt/theme/theme1.xml" to "$type.theme+xml"
        ),
        parties = mapOf(
            "ppt/presentation.xml" to """<p:presentation $espaces><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="masque"/></p:sldMasterIdLst><p:sldSz cx="12192000" cy="6858000"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>""",
            "ppt/_rels/presentation.xml.rels" to relations(
                "masque" to ("$RELATIONS/slideMaster" to "slideMasters/slideMaster1.xml"),
                "theme" to ("$RELATIONS/theme" to "theme/theme1.xml"),
                "macros" to ("http://schemas.microsoft.com/office/2006/relationships/vbaProject" to "vbaProject.bin")
            ),
            "ppt/slideMasters/slideMaster1.xml" to """<p:sldMaster $espaces>$vide<p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="page"/></p:sldLayoutIdLst></p:sldMaster>""",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to relations(
                "page" to ("$RELATIONS/slideLayout" to "../slideLayouts/slideLayout1.xml"), "theme" to ("$RELATIONS/theme" to "../theme/theme1.xml")
            ),
            "ppt/slideLayouts/slideLayout1.xml" to """<p:sldLayout $espaces type="blank">$vide<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>""",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to relations("masque" to ("$RELATIONS/slideMaster" to "../slideMasters/slideMaster1.xml")),
            "ppt/theme/theme1.xml" to theme()
        ),
        binaires = mapOf("ppt/vbaProject.bin" to projetVba(listOf(ModuleVba("VetNutri", macros))))
    )
}

private fun theme(): String {
    val couleurs = listOf(
        "dk1" to "000000", "lt1" to "FFFFFF", "dk2" to "44546A", "lt2" to "E7E6E6", "accent1" to "4472C4", "accent2" to "ED7D31", "accent3" to "A5A5A5",
        "accent4" to "FFC000", "accent5" to "5B9BD5", "accent6" to "70AD47", "hlink" to "0563C1", "folHlink" to "954F72"
    ).joinToString("") { (nom, c) -> """<a:$nom><a:srgbClr val="$c"/></a:$nom>""" }
    val police = """<a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/>"""
    val fond = """<a:solidFill><a:schemeClr val="phClr"/></a:solidFill>"""
    return """<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="VetNutri"><a:themeElements><a:clrScheme name="Office">$couleurs</a:clrScheme><a:fontScheme name="Office"><a:majorFont>$police</a:majorFont><a:minorFont>$police</a:minorFont></a:fontScheme><a:fmtScheme name="Office"><a:fillStyleLst>${fond.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${"""<a:ln w="6350">$fond</a:ln>""".repeat(3)}</a:lnStyleLst><a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fond.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"""
}

private fun relations(vararg liens: Pair<String, Pair<String, String>>): String = liens.joinToString(
    "", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""", "</Relationships>"
) { (id, lien) -> """<Relationship Id="$id" Type="${lien.first}" Target="${lien.second}"/>""" }

/** Document Office : [parties], [binaires], onglet « VetNutri » du ruban. Le même contenu donne toujours les mêmes octets. */
private fun archive(principal: String, types: Map<String, String>, parties: Map<String, String>, binaires: Map<String, ByteArray>): ByteArray {
    val textes = linkedMapOf(
        "[Content_Types].xml" to types.entries.joinToString(
            "",
            """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="bin" ContentType="application/vnd.ms-office.vbaProject"/><Default Extension="png" ContentType="image/png"/>""",
            "</Types>"
        ) { """<Override PartName="/${it.key}" ContentType="${it.value}"/>""" },
        "_rels/.rels" to relations(
            "document" to ("$RELATIONS/officeDocument" to principal),
            "ruban" to ("http://schemas.microsoft.com/office/2006/relationships/ui/extensibility" to "customUI/customUI.xml")
        )
    ) + parties + mapOf(
        "customUI/customUI.xml" to ruban(),
        "customUI/_rels/customUI.xml.rels" to relations(*CommandeRuban.entries.map { it.image to ("$RELATIONS/image" to "${it.image}.png") }.toTypedArray())
    )
    val images = CommandeRuban.entries.associate { "customUI/${it.image}.png" to it.icone() }
    return ByteArrayOutputStream().also { sortie ->
        ZipOutputStream(sortie).use { zip ->
            (textes.mapValues { (ENTETE + it.value).toByteArray() } + binaires + images).forEach { (nom, contenu) ->
                // Date fixe, dans le fuseau du poste : celle de l'écriture rendrait chaque fichier différent
                zip.putNextEntry(ZipEntry(nom).apply { setTimeLocal(java.time.LocalDateTime.of(2020, 1, 1, 0, 0)) })
                zip.write(contenu)
                zip.closeEntry()
            }
        }
    }.toByteArray()
}

private fun ruban(): String = CommandeRuban.entries.joinToString(
    "",
    """<customUI xmlns="http://schemas.microsoft.com/office/2006/01/customui"><ribbon><tabs><tab id="vetnutriOnglet" label="VetNutri"><group id="vetnutriGroupe" label="VetNutri MP">""",
    "</group></tab></tabs></ribbon></customUI>"
) {
    """<button id="${it.image}" label="${xml(translate(it.cle))}" screentip="${xml(translate(it.cle))}" supertip="${xml(translate(it.cle + ".aide"))}" size="large" image="${it.image}" onAction="${it.macro}"/>"""
}

private fun xml(texte: String): String = texte.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

/** Commande du ruban ; [image] sert aussi d'identifiant. L'icône est dessinée ici : aucune image à livrer. */
private enum class CommandeRuban(val image: String, val cle: String, val macro: String, private val dessiner: Graphics2D.() -> Unit) {
    INSERER("vetnutriInserer", "documents.macro.inserer", "VetNutri_RubanInserer", {
        listOf(8.0 to 20.0, 24.0 to 34.0, 40.0 to 27.0).forEach { (x, h) -> fill(Rectangle2D.Double(x, 54 - h, 11.0, h)) }
        color = ACCENT
        fill(Rectangle2D.Double(44.0, 4.0, 6.0, 20.0))
        fill(Rectangle2D.Double(37.0, 11.0, 20.0, 6.0))
    }),
    ACTUALISER("vetnutriActualiser", "documents.macro.actualiser", "VetNutri_RubanActualiser", {
        draw(Arc2D.Double(12.0, 12.0, 40.0, 40.0, 60.0, 270.0, Arc2D.OPEN))
        color = ACCENT
        fill(fleche(40.0, 4.0, 58.0, 14.0, 42.0, 28.0))
    }),
    CHANGER("vetnutriChanger", "documents.macro.changerAnimal", "VetNutri_RubanChangerAnimal", {
        // Une patte, et la flèche du changement
        fill(Ellipse2D.Double(17.0, 28.0, 26.0, 22.0))
        listOf(8.0 to 20.0, 19.0 to 9.0, 32.0 to 9.0, 43.0 to 20.0).forEach { (x, y) -> fill(Ellipse2D.Double(x, y, 10.0, 14.0)) }
        color = ACCENT
        fill(Rectangle2D.Double(30.0, 54.0, 20.0, 5.0))
        fill(fleche(48.0, 48.0, 60.0, 56.5, 48.0, 64.0))
    });

    fun icone(): ByteArray {
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            stroke = BasicStroke(6f)
            color = ENCRE_ICONE
            dessiner()
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }
}

private val ENCRE_ICONE = Color(0x00, 0x8B, 0x8B)
private val ACCENT = Color(0xE0, 0x7A, 0x1F)

private fun fleche(x1: Double, y1: Double, x2: Double, y2: Double, x3: Double, y3: Double): Path2D =
    Path2D.Double().apply { moveTo(x1, y1); lineTo(x2, y2); lineTo(x3, y3); closePath() }
