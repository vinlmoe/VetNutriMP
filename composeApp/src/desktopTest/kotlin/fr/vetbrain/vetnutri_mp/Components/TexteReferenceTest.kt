package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Un clic sur le DOI ouvre la publication ; ailleurs sur la carte, il garde son effet habituel. */
@OptIn(ExperimentalTestApi::class)
class TexteReferenceTest {
    private val ouvertes = mutableListOf<String>()
    private var cartes = 0
    private val navigateur = object : UriHandler {
        override fun openUri(uri: String) {
            ouvertes += uri
        }
    }

    @BeforeTest fun francais() = LocalizationManager.initialize("fr")

    @Test
    fun leDoiSOuvre_etLeResteDeLaCarteModifieLaReference() = runDesktopComposeUiTest(width = 900, height = 300) {
        setContent {
            CompositionLocalProvider(LocalUriHandler provides navigateur) {
                Column(Modifier.clickable { cartes++ }) { TexteReference(BiblioRef(uuid = "a", completeRef = "10.1234/abcdefghij. Suite de la référence")) }
            }
        }
        val texte = onNode(hasText("Suite de la référence", substring = true), useUnmergedTree = true)
        texte.performMouseInput { click(Offset(20f, height / 2f)) }
        assertEquals(listOf("https://doi.org/10.1234/abcdefghij") to 0, ouvertes.toList() to cartes)
        texte.performMouseInput { click(Offset(width - 10f, height / 2f)) }
        assertEquals(1 to 1, ouvertes.size to cartes)
    }

    @Test
    fun boutonsPresentsSeulementQuandIlYAQuelqueChoseAOuvrir() = runDesktopComposeUiTest(width = 900, height = 400) {
        setContent {
            CompositionLocalProvider(LocalUriHandler provides navigateur) {
                Column {
                    IconeOuvrirReference(BiblioRef(uuid = "a", completeRef = "NRC2006"))
                    BoutonOuvrirReference("Product Book scientifique 2026.pdf")
                    IconeOuvrirReference(BiblioRef(uuid = "b", completeRef = "Voir https://exemple.test/a."))
                    BoutonOuvrirReference("Freeman 2006", "doi = {10.1111/x},")
                }
            }
        }
        // Un seul de chaque : les deux premiers n'ont rien à ouvrir
        onNodeWithContentDescription(translate("biblioRef.ouvrir")).performClick()
        onNodeWithText(translate("biblioRef.ouvrir")).performClick()
        assertEquals(listOf("https://exemple.test/a", "https://doi.org/10.1111/x"), ouvertes)
    }
}
