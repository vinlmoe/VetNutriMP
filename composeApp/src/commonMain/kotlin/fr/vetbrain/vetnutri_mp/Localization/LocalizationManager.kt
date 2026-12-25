package fr.vetbrain.vetnutri_mp.Localization

import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

import fr.vetbrain.vetnutri_mp.Utils.createPreferencesStorage
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CoroutineScope
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object LocalizationManager {
    private const val KEY_LOCALE = "selected_locale"

    /** Langues proposées à l'écran ; les autres fichiers de textes, incomplets, ne se choisissent pas seuls. */
    val LANGUES_PROPOSEES = setOf("fr", "en", "zh")

    private val scope = CoroutineScope(AppDispatchers.Main + SupervisorJob())
    private var strings by mutableStateOf<LocalizedStrings?>(null)
    // Une clé absente de la langue choisie s'affiche en anglais, puis en français : jamais brute
    private val langueDeSecours = mutableMapOf<String, LocalizedStrings>()
    private var currentLocaleState by mutableStateOf("fr")
    val currentLocale: String
        get() = currentLocaleState
    private val json = Json { ignoreUnknownKeys = true }
    private var resourceReader = ResourceReader()

    internal fun setResourceReader(reader: ResourceReader) {
        resourceReader = reader
    }

    /**
     * Charge la langue choisie par l'utilisateur ; sans choix enregistré, garde celle du démarrage
     * (langue du navigateur ou du système).
     */
    suspend fun loadLocale() {
        try {
            val storage = createPreferencesStorage()
            val savedLocale = storage.getString(KEY_LOCALE, currentLocaleState.takeIf { it in LANGUES_PROPOSEES } ?: "fr")
            initialize(savedLocale)
        } catch (ignored: Exception) {
            ignored.rethrowIfCancellation()
            initialize("fr")
        }
    }

    fun initialize(locale: String = "fr") {
        if (strings != null && currentLocaleState == locale) return
        currentLocaleState = locale
        loadStrings()
    }

    fun setLocale(locale: String) {
        if (currentLocaleState != locale) {
            currentLocaleState = locale
            loadStrings()
            scope.launch {
                try {
                    val storage = createPreferencesStorage()
                    storage.saveString(KEY_LOCALE, locale)
                } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("LocalizationManager", "Exception ignorée : ${ignored.message}") }
            }
        }
    }

    private fun loadStrings() {
        val resourceName = "strings_$currentLocaleState.json"
        try {
            val jsonString = resourceReader.readResource(resourceName)
            strings = json.decodeFromString<LocalizedStrings>(jsonString)
        } catch (ignored: Exception) {
            ignored.rethrowIfCancellation()
            if (currentLocaleState != "fr") {
                currentLocaleState = "fr"
                loadStrings()
            }
        }
    }

    /** Texte de la clé dans la langue choisie, sinon en anglais (sauf en français), sinon en français. */
    fun translate(key: String): String {
        strings?.translations?.get(key)?.let { return it }
        if (currentLocaleState != "fr") secours("en")?.translations?.get(key)?.let { return it }
        return secours("fr")?.translations?.get(key) ?: key
    }

    private fun secours(langue: String): LocalizedStrings? {
        // Langue courante déjà lue : la clé n'y est pas
        if (langue == currentLocaleState && strings != null) return null
        return langueDeSecours[langue] ?: try {
            json.decodeFromString<LocalizedStrings>(resourceReader.readResource("strings_$langue.json"))
                    .also { langueDeSecours[langue] = it }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.d("LocalizationManager", "Textes illisibles ($langue) : ${e.message}")
            null
        }
    }
}
