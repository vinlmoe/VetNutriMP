package fr.vetbrain.vetnutri_mp

import androidx.compose.ui.window.ComposeUIViewController
import fr.vetbrain.vetnutri_mp.DataBase.getDatabaseBuilder
import fr.vetbrain.vetnutri_mp.DataBase.getDatabasePath
import fr.vetbrain.vetnutri_mp.DataBase.getRoomDatabase
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController {
    // Initialisation de la localisation
    LocalizationManager.initialize()

    return ComposeUIViewController {
        AppWithDatabase(
            open = { getRoomDatabase(getDatabaseBuilder(), getDatabasePath()) },
            cheminPrincipal = getDatabasePath(),
            ouvrirChemin = { chemin ->
                getRoomDatabase(androidx.room.Room.databaseBuilder<fr.vetbrain.vetnutri_mp.DataBase.AppDatabase>(name = chemin), chemin)
            }
        )
    }
}
