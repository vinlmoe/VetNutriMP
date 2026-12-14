package fr.vetbrain.vetnutri_mp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.checkIntegrity

/** Applications installées : l'application commune sur la base Room de l'appareil. */
@Composable
fun App(appDatabase: AppDatabase) {
    val appContainer = rememberAppContainer(appDatabase)
    val options = remember(appDatabase) { OptionsApplication(verifierIntegrite = { appDatabase.checkIntegrity() }) }
    AppPrincipale(appContainer, options)
}
