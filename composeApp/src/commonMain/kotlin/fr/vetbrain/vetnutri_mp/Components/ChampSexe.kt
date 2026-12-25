package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import fr.vetbrain.vetnutri_mp.Enumer.Sex
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Animal
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Utils.isIosPlatform

/** « Non précisé » pour null : ne pas confondre avec un sexe saisi. */
fun libelleSexe(sexe: Sex?): String = sexe?.translateEnum() ?: translate("animal.sexNotSpecified")

/** Sexe d'un animal ; null, « non précisé », reste un choix possible. */
@Composable
fun ChampSexe(sexe: Sex?, onSexe: (Sex?) -> Unit, modifier: Modifier = Modifier) {
    var ouvert by remember { mutableStateOf(false) }
    Box(modifier) {
        ChampListe(
                valeur = libelleSexe(sexe),
                libelle = translate(Animal.SEX),
                action = translate(Animal.SEX),
                onOuvrir = { ouvert = true },
                modifier = Modifier.fillMaxWidth()
        )
        // iOS signale une fermeture dès l'ouverture (voir ComboBox)
        DropdownMenu(expanded = ouvert, onDismissRequest = { if (!isIosPlatform) ouvert = false }) {
            (listOf(null) + Sex.entries).forEach { choix ->
                DropdownMenuItem(
                        onClick = {
                            ouvert = false
                            onSexe(choix)
                        }
                ) { Text(libelleSexe(choix)) }
            }
        }
    }
}
