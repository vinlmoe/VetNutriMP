package fr.vetbrain.vetnutri_mp.Utils

import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.PlatformFile.PlatformFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json

// Implémentations web (wasmJs) des déclarations communes de Utils/. La version web est entièrement
// en ligne : pas de fichiers, pas de préférences persistantes, pas de mises à jour à vérifier.

actual fun TimeStamp(): Long = dateActuelleMs().toLong()

actual val isIosPlatform: Boolean = false
actual val isAndroidPlatform: Boolean = false
actual val isWindowsPlatform: Boolean = estSousWindows()

actual fun isDebugBuild(): Boolean = false

actual class PlatformDispatcher actual constructor() {
    actual fun provideMainDispatcher(): CoroutineDispatcher = Dispatchers.Main
    actual fun provideIODispatcher(): CoroutineDispatcher = Dispatchers.Default
}

@Composable
actual fun AppLogo(modifier: Modifier, size: Dp, tint: Color, contentDescription: String?) {
    Icon(Icons.Filled.Pets, contentDescription = contentDescription, tint = tint, modifier = modifier.size(size))
}

@Composable
actual fun copyToClipboardComposable(text: String) {
    remember(text) { copierDansPressePapiers(text) }
}

@Composable
actual fun rememberCopierTexte(): (String) -> Unit = remember { { texte: String -> copierDansPressePapiers(texte) } }

/** Le navigateur ne donne le presse-papiers qu'en asynchrone, après autorisation : non lu ici. */
@Composable
actual fun getClipboardTextComposable(): String? = null

actual fun setFullscreen(isFullscreen: Boolean) {}

actual fun isFullscreen(): Boolean = false

actual fun Json.encodeEnvelopeToFile(envelope: ApiEnvelope, file: PlatformFile): Result<Unit> =
        Result.failure(UnsupportedOperationException(translate("web.indisponible")))

actual object PlatformUrlOpener {
    actual fun openUrl(url: String) = ouvrirAdresse(url)
}

/** Préférences gardées en mémoire le temps de la page (aucun stockage local dans la version web). */
actual class PreferencesStorage {
    private val valeurs = mutableMapOf<String, String>()
    actual suspend fun saveString(key: String, value: String) { valeurs[key] = value }
    actual suspend fun getString(key: String, defaultValue: String): String = valeurs[key] ?: defaultValue
    actual suspend fun remove(key: String) { valeurs.remove(key) }
    actual suspend fun contains(key: String): Boolean = key in valeurs
    actual suspend fun clear() = valeurs.clear()
}

private val preferencesDeLaPage = PreferencesStorage()

actual fun createPreferencesStorage(): PreferencesStorage = preferencesDeLaPage

@Composable
actual fun rememberShareLauncher(): (String) -> Unit = remember { { texte: String -> copierDansPressePapiers(texte) } }

actual object PlatformHttpClient {
    actual suspend fun fetchXml(url: String): String = throw UpdateException(translate("web.indisponible"))
    actual suspend fun fetchJson(url: String): String = throw UpdateException(translate("web.indisponible"))
}

internal actual object PlatformCrypto {
    actual fun secureRandomBytes(size: Int): ByteArray = throw UnsupportedOperationException(translate("web.indisponible"))
    actual fun aesCbcEncrypt(plain: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
            throw UnsupportedOperationException(translate("web.indisponible"))
    actual fun aesCbcDecrypt(cipher: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
            throw UnsupportedOperationException(translate("web.indisponible"))
}
