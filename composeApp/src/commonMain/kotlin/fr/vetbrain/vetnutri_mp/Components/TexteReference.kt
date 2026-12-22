package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LocalTextStyle
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.LiensReference
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation

/** Ouvre une page web ; si l'appareil ne le peut pas, l'adresse est montrée pour être recopiée. */
@Composable
fun rememberOuvrirAdresse(): (String) -> Unit {
    val uri = LocalUriHandler.current
    return remember(uri) {
        { adresse ->
            try {
                uri.openUri(adresse)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                UserErrors.report(adresse, e)
            }
        }
    }
}

/** [texte] souligné, qui ouvre [adresse]. */
fun AnnotatedString.Builder.lien(texte: String, adresse: String, ouvrir: (String) -> Unit) {
    val style = SpanStyle(color = VetNutriColors.Primary, textDecoration = TextDecoration.Underline)
    withLink(LinkAnnotation.Url(adresse, TextLinkStyles(style)) { ouvrir(adresse) }) { append(texte) }
}

/** Référence complète dont le DOI et les adresses web s'ouvrent d'un clic. */
@Composable
fun TexteReference(
        reference: BiblioRef,
        modifier: Modifier = Modifier,
        style: TextStyle = LocalTextStyle.current,
        color: Color = Color.Unspecified
) {
    val ouvrir = rememberOuvrirAdresse()
    val texte = reference.completeRef.trim()
    val libelleOuvrir = translate("biblioRef.ouvrir")
    val annote = remember(texte, reference.bibtex, libelleOuvrir, ouvrir) {
        val liens = LiensReference.liens(texte)
        buildAnnotatedString {
            var suite = 0
            liens.forEach { l ->
                append(texte.substring(suite, l.debut))
                lien(texte.substring(l.debut, l.fin), l.adresse, ouvrir)
                suite = l.fin
            }
            append(texte.substring(suite))
            // Adresse connue seulement par la fiche BibTeX
            if (liens.isEmpty()) LiensReference.adresse("", reference.bibtex)?.let {
                if (texte.isNotEmpty()) append(' ')
                lien(libelleOuvrir, it, ouvrir)
            }
        }
    }
    Text(annote, modifier = modifier, style = style, color = color)
}

/** [texte] entier cliquable quand [reference] a un DOI ou une adresse, texte ordinaire sinon. */
@Composable
fun TexteOuvrantReference(texte: String, reference: BiblioRef, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified) {
    val adresse = remember(reference) { LiensReference.adresse(reference.completeRef, reference.bibtex) }
    val ouvrir = rememberOuvrirAdresse()
    Text(buildAnnotatedString { if (adresse == null) append(texte) else lien(texte, adresse, ouvrir) }, modifier = modifier, style = style, color = color)
}

/** Bouton « Ouvrir la publication », absent quand la référence n'a ni DOI ni adresse. */
@Composable
fun BoutonOuvrirReference(reference: String, bibtex: String = "", modifier: Modifier = Modifier) {
    val adresse = remember(reference, bibtex) { LiensReference.adresse(reference, bibtex) } ?: return
    val ouvrir = rememberOuvrirAdresse()
    TextButton(onClick = { ouvrir(adresse) }, modifier = modifier, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(translate("biblioRef.ouvrir")) }
}

/** Le même en icône, là où la référence est coupée faute de place. */
@Composable
fun IconeOuvrirReference(reference: BiblioRef, modifier: Modifier = Modifier) {
    val adresse = remember(reference) { LiensReference.adresse(reference.completeRef, reference.bibtex) } ?: return
    val ouvrir = rememberOuvrirAdresse()
    IconButton(onClick = { ouvrir(adresse) }, modifier = modifier) {
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = translate("biblioRef.ouvrir"), tint = VetNutriColors.Primary)
    }
}
