package fr.vetbrain.vetnutri_mp

import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import fr.vetbrain.vetnutri_mp.DataBase.getDatabaseBuilder
import fr.vetbrain.vetnutri_mp.DataBase.getDatabasePath
import fr.vetbrain.vetnutri_mp.DataBase.getRoomDatabase
import fr.vetbrain.vetnutri_mp.ExcelPlatform.ExcelFileOperationsBridge
import fr.vetbrain.vetnutri_mp.Localization.AndroidContext
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Theme.RessourcesALEchelle
import fr.vetbrain.vetnutri_mp.Utils.FullscreenManager

class MainActivity : ComponentActivity() {
    private val ressourcesALEchelle = RessourcesALEchelle { baseContext }

    override fun getResources(): Resources = ressourcesALEchelle.pour(super.getResources())

    override fun onCreate(savedInstanceState: Bundle?): Unit {
        super.onCreate(savedInstanceState)

        // Configuration plein écran
        FullscreenManager.enableFullscreen(this)

        // Initialisation du contexte Android
        AndroidContext.appContext = applicationContext
        AndroidContext.setCurrentActivity(this)

        // Enregistrement des ActivityResultLauncher pour l'import/export CSV
        // (doit se faire avant STARTED, donc ici plutôt que depuis un composable)
        ExcelFileOperationsBridge.register(this)
        JsonFileOperationsBridge.register(this)

        // Initialisation de la localisation avec détection de la langue du système
        val systemLocale = resources.configuration.locales[0].language
        val primaryLanguage =
                systemLocale.split("-")[
                        0] // Extraire la langue principale (ex: "de" depuis "de-DE")
        
        LocalizationManager.initialize(primaryLanguage)

        val context = applicationContext
        setContent {
            AppWithDatabase(
                open = { getRoomDatabase(getDatabaseBuilder(context), getDatabasePath(context)) },
                cheminPrincipal = getDatabasePath(context),
                // Base d'un autre espace, à côté de celle de l'appareil
                ouvrirChemin = { chemin ->
                    getRoomDatabase(androidx.room.Room.databaseBuilder(context.applicationContext, fr.vetbrain.vetnutri_mp.DataBase.AppDatabase::class.java, chemin), chemin)
                }
            )
        }
    }

    override fun onDestroy() {
        JsonFileOperationsBridge.unregister(isChangingConfigurations)
        super.onDestroy()
    }

    override fun onResume(): Unit {
        super.onResume()
        AndroidContext.setCurrentActivity(this)
    }

    override fun onPause(): Unit {
        super.onPause()
        AndroidContext.clearCurrentActivity()
    }
}
