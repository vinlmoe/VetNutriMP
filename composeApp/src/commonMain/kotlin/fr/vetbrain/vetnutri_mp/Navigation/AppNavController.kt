package fr.vetbrain.vetnutri_mp.Navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Enumer.Espece

internal class AppNavController {
    var screen by mutableStateOf<Screen>(Screen.List)
    var selectedAnimal by mutableStateOf<AnimalEv?>(null)
    var isEditing by mutableStateOf(false)
    var selectedFoodUuid by mutableStateOf<String?>(null)
    var selectedBiblioRefId by mutableStateOf<String?>(null)
    var selectedReferenceEvId by mutableStateOf<String?>(null)
    var selectedEquationId by mutableStateOf<String?>(null)
    var selectedConseilId by mutableStateOf<String?>(null)
    var selectedCalculationTab by mutableStateOf(0)
    var selectedReferenceIdsForBulk by mutableStateOf<List<String>>(emptyList())
    var selectedSpecies by mutableStateOf<Espece?>(null)
    /** Écran de retour de la fiche animal (liste, ou exploration multiration). */
    var detailReturnScreen by mutableStateOf<Screen>(Screen.List)
    /** Onglet où s'ouvre Paramètres la prochaine fois (6 : compte et synchronisation), puis 0. */
    var ongletParametres by mutableStateOf(0)

    /** Écran d'où Paramètres a été ouvert : son bouton Retour y ramène. */
    var retourParametres by mutableStateOf<Screen>(Screen.List)

    fun navigate(target: Screen) { screen = target }

    /** Ouvre Paramètres depuis l'écran affiché (les sous-écrans de Paramètres y reviennent par [navigate]). */
    fun ouvrirParametres() {
        if (screen != Screen.Settings) retourParametres = screen
        screen = Screen.Settings
    }
}
