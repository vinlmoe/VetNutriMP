package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Sync.CleSync
import fr.vetbrain.vetnutri_mp.Sync.TableSync
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Conversion entre une ligne de l'API (colonnes Room du schéma 43, `server/README.md`, « Format
 * d'une ligne ») et l'entité Room de la table, pour servir les DAO depuis l'espace en ligne
 * ([DaosEnLigne]). Les colonnes sont celles de l'entité (noms des propriétés) ; les valeurs sont
 * ramenées au type de la colonne avec les règles de SQLite : un booléen est un entier 0 / 1, un
 * `12` lu pour une colonne réelle vaut `12.0`, une colonne non nulle absente prend la valeur par
 * défaut de l'entité ou zéro / texte vide. La ligne produite a exactement les colonnes envoyées
 * par les applications installées (booléens en 0 / 1, colonnes propres à l'appareil retirées).
 */
class CodecLigne<E : Any>(val table: String, private val serializer: KSerializer<E>) {

    val definition: TableSync = TablesSynchronisees.requise(table)

    private enum class Genre { BOOLEEN, ENTIER, REEL, TEXTE, AUTRE }

    private class Colonne(val nom: String, val genre: Genre, val nullable: Boolean, val facultative: Boolean)

    private val colonnes: List<Colonne> = serializer.descriptor.let { d ->
        (0 until d.elementsCount).map { i ->
            val e = d.getElementDescriptor(i)
            Colonne(d.getElementName(i), genre(e.kind), e.isNullable, d.isElementOptional(i))
        }
    }

    private fun genre(kind: SerialKind): Genre = when (kind) {
        PrimitiveKind.BOOLEAN -> Genre.BOOLEEN
        PrimitiveKind.INT, PrimitiveKind.LONG, PrimitiveKind.SHORT, PrimitiveKind.BYTE -> Genre.ENTIER
        PrimitiveKind.DOUBLE, PrimitiveKind.FLOAT -> Genre.REEL
        PrimitiveKind.STRING, PrimitiveKind.CHAR -> Genre.TEXTE
        else -> Genre.AUTRE
    }

    private val ignorees = definition.colonnesIgnorees

    /** Entité de la ligne [row] (colonnes inconnues ignorées). */
    fun entite(row: JsonObject): E {
        val valeurs = LinkedHashMap<String, JsonElement>()
        for (c in colonnes) {
            val brute = row[c.nom]
            if (brute == null || brute is JsonNull) {
                when {
                    c.nullable -> valeurs[c.nom] = JsonNull
                    c.facultative -> Unit // valeur par défaut de l'entité
                    else -> valeurs[c.nom] = zero(c.genre)
                }
                continue
            }
            val p = brute as? JsonPrimitive
            valeurs[c.nom] = if (p == null) brute else when (c.genre) {
                Genre.BOOLEEN -> JsonPrimitive(p.booleanOrNull ?: ((p.doubleOrNull ?: p.content.toDoubleOrNull() ?: 0.0) != 0.0))
                Genre.ENTIER -> JsonPrimitive(p.longOrNull ?: p.doubleOrNull?.toLong() ?: p.booleanOrNull?.let { if (it) 1L else 0L }
                ?: p.content.toLongOrNull() ?: 0L)
                Genre.REEL -> JsonPrimitive(p.doubleOrNull ?: p.content.toDoubleOrNull() ?: 0.0)
                Genre.TEXTE -> JsonPrimitive(p.content)
                Genre.AUTRE -> p
            }
        }
        return json.decodeFromJsonElement(serializer, JsonObject(valeurs))
    }

    private fun zero(genre: Genre): JsonPrimitive = when (genre) {
        Genre.BOOLEEN -> JsonPrimitive(false)
        Genre.ENTIER -> JsonPrimitive(0L)
        Genre.REEL -> JsonPrimitive(0.0)
        else -> JsonPrimitive("")
    }

    /** Ligne de l'API pour [entite] (booléens en 0 / 1, comme les lit SQLite). */
    fun ligne(entite: E): JsonObject {
        val brute = json.encodeToJsonElement(serializer, entite).jsonObject
        val ligne = LinkedHashMap<String, JsonElement>()
        for (c in colonnes) {
            // Colonne propre à l'appareil (`id` auto-incrémenté d'ESPECES_ALIMENTS) : envoyée vide,
            // comme le fait le moteur des applications installées (le serveur attend la colonne).
            if (c.nom in ignorees) {
                ligne[c.nom] = JsonNull
                continue
            }
            val v = brute[c.nom] ?: JsonNull
            ligne[c.nom] = if (c.genre == Genre.BOOLEEN && v is JsonPrimitive && v !is JsonNull) {
                JsonPrimitive(if (v.booleanOrNull == true) 1L else 0L)
            } else v
        }
        return JsonObject(ligne)
    }

    /** Ligne [row] ramenée à la forme que produit [ligne] (pour comparer deux lignes). */
    fun canonique(row: JsonObject): JsonObject = ligne(entite(row))

    /** Clé de synchronisation de [entite] (même texte que [MagasinEnLigne.cleDeLigne]). */
    fun cle(entite: E): String = MagasinEnLigne.cleDeLigne(table, ligne(entite))

    /** Clé formée des [valeurs] des colonnes de la clé, dans leur ordre. */
    fun cleDe(vararg valeurs: Any?): String = CleSync.texte(valeurs.map { if (it is Int) it.toLong() else it })

    /** Objet ne contenant que les colonnes de la clé (suppression). */
    fun ligneCle(row: JsonObject): JsonObject = JsonObject(definition.cle.associateWith { row[it] ?: JsonNull })

    /** Valeur texte de la colonne parente de [entite] (null pour une table sans parent). */
    fun parentDe(entite: E): String? {
        val colonne = definition.parent?.colonne ?: return null
        return (ligne(entite)[colonne] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    }

    /**
     * Valeur saisie par une personne pour [colonne], au type de la colonne : nombre (virgule
     * admise), 0 ou 1 pour un booléen, texte ; vide : null si la colonne l'admet. Null : la
     * saisie ne convient pas, ou la colonne est inconnue.
     */
    fun saisie(colonne: String, texte: String): JsonElement? {
        val c = colonnes.firstOrNull { it.nom == colonne } ?: return null
        val nombre = texte.trim().replace(',', '.')
        if (nombre.isEmpty() && c.nullable) return JsonNull
        return when (c.genre) {
            Genre.BOOLEEN -> nombre.toLongOrNull()?.takeIf { it == 0L || it == 1L }?.let { JsonPrimitive(it) }
            Genre.ENTIER -> nombre.toLongOrNull()?.let { JsonPrimitive(it) }
            Genre.REEL -> nombre.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
            Genre.TEXTE, Genre.AUTRE -> JsonPrimitive(texte)
        }
    }

    companion object {
        private val json = Json { encodeDefaults = true; explicitNulls = true; ignoreUnknownKeys = true }
    }
}
