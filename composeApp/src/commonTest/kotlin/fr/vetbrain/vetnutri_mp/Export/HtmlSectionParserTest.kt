package fr.vetbrain.vetnutri_mp.Export

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Les attributs d'une section (identifiant, mots-clés) sont échappés : pas d'attribut injecté à l'export. */
class HtmlSectionParserTest {

    @Test
    fun identifiantEtMotsClesEchappes() {
        val section = HtmlSection(
                id = "x' onmouseover='alert(1)",
                title = "Conseil",
                content = RichTextContent(),
                tags = listOf("<b>gras</b>")
        )
        for (html in listOf(HtmlSectionParser.parseSectionToHtml(section), HtmlSectionParser.parseSectionToHtmlForExport(section))) {
            assertFalse("' onmouseover=" in html, html)
            assertTrue("data-section-id='x&#39; onmouseover=&#39;alert(1)'" in html, html)
        }
        assertFalse("<b>gras</b>" in HtmlSectionParser.parseSectionToHtml(section))
    }
}
