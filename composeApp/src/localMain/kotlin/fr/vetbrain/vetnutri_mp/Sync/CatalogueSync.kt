package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.TimeStamp
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.SYSTEM
import okio.Path
import okio.buffer
import okio.use

/**
 * Lecture de l'instantané du catalogue partagé (`GET /catalog/snapshot`) : une ligne de table par
 * ligne de texte (format écrit par `CatalogSnapshots.php`), lue en flux sans tout charger.
 */
object LecteurInstantane {
    const val FORMAT = "vetnutri-catalog-snapshot"

    private val DEBUT_TABLE = Regex("""^"([A-Za-z_][A-Za-z0-9_]*)": \[(\])?,?$""")

    data class Entete(val version: Int, val roomVersion: Int?)

    /**
     * Parcourt [fichier] : [ligne] est appelée pour chaque ligne de table (`_server` retiré et
     * passé à part), dans l'ordre du fichier (ordre topologique des tables).
     */
    suspend fun parcourir(
            fichier: Path,
            ligne: suspend (table: String, row: JsonObject, server: InfosServeur?) -> Unit
    ): Entete = withContext(AppDispatchers.IO) {
        FileSystem.SYSTEM.source(fichier).buffer().use { source ->
            val premiere = source.readUtf8Line() ?: throw SyncException(messageCatalogue("Instantané du catalogue vide."))
            val entete = try {
                Json.parseToJsonElement(premiere.trim().removeSuffix("{").trimEnd() + "{}}").jsonObject
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                throw SyncException(messageCatalogue("Instantané du catalogue illisible."), e)
            }
            if (entete["format"]?.jsonPrimitive?.contentOrNull != FORMAT) {
                throw SyncException(messageCatalogue("Instantané du catalogue : format inattendu."))
            }
            val version = entete["version"]?.jsonPrimitive?.intOrNull
                    ?: throw SyncException(messageCatalogue("Instantané du catalogue : version absente."))
            var table: String? = null
            var fin = false
            while (true) {
                val texte = source.readUtf8Line() ?: break
                val brut = texte.trim()
                if (brut.isEmpty()) continue
                if (brut == "}}") { fin = true; break }
                if (brut.startsWith("{")) {
                    val nom = table ?: throw SyncException(messageCatalogue("Instantané du catalogue : ligne hors table."))
                    val objet = Json.parseToJsonElement(brut.removeSuffix(",")).jsonObject
                    val server = (objet["_server"] as? JsonObject)?.let { s ->
                        InfosServeur(
                                version = s["version"]?.jsonPrimitive?.intOrNull,
                                deprecated = s["deprecated"]?.jsonPrimitive?.booleanOrNull,
                                remplacePar = s["remplacePar"]?.jsonPrimitive?.contentOrNull
                        )
                    }
                    ligne(nom, JsonObject(objet - "_server"), server)
                    continue
                }
                if (brut == "]" || brut == "],") { table = null; continue }
                val debut = DEBUT_TABLE.matchEntire(brut) ?: throw SyncException(messageCatalogue("Instantané du catalogue : ligne inattendue."))
                table = if (debut.groupValues[2].isEmpty()) debut.groupValues[1] else null
            }
            if (!fin) throw SyncException(messageCatalogue("Instantané du catalogue incomplet."))
            Entete(version, entete["roomVersion"]?.jsonPrimitive?.intOrNull)
        }
    }
}

/**
 * Comparaison du contenu de deux lignes au format de l'API : booléens et entiers comparés comme des
 * nombres (`true` = 1, `12` = `12.0`), colonnes ignorées de la table exclues.
 */
internal object ComparaisonLignes {
    private fun canon(e: JsonElement?): String = when {
        e == null || e is JsonNull -> "null"
        e is JsonPrimitive && e.isString -> "s:" + e.content
        e is JsonPrimitive -> e.booleanOrNull?.let { if (it) "n:1.0" else "n:0.0" }
                ?: e.content.toDoubleOrNull()?.let { "n:$it" } ?: "s:" + e.content
        else -> e.toString()
    }

    fun canonique(table: String, ligne: JsonObject): Map<String, String> {
        val ignorees = TablesSynchronisees.table(table)?.colonnesIgnorees.orEmpty()
        return ligne.filterKeys { it !in ignorees }.mapValues { canon(it.value) }
    }

    fun egales(table: String, a: JsonObject, b: JsonObject): Boolean = canonique(table, a) == canonique(table, b)

    /** Familles égales : mêmes lignes dans chaque table (ordre indifférent). */
    fun famillesEgales(a: Map<String, List<JsonObject>>, b: Map<String, List<JsonObject>>): Boolean =
            (a.keys + b.keys).all { table ->
                a[table].orEmpty().map { canonique(table, it) }.toSet() == b[table].orEmpty().map { canonique(table, it) }.toSet() &&
                        a[table].orEmpty().size == b[table].orEmpty().size
            }
}

/**
 * Application de l'instantané du catalogue partagé dans la base locale.
 *
 * Fiches partagées en lecture seule : chaque fiche racine reçoit `SYNC_ROW_META` (portée
 * `shared`, colonnes serveur version/deprecated/remplacePar) ; ses lignes enfants sont remplacées
 * par celles de l'instantané. Une fiche partagée absente du nouvel instantané est supprimée, sauf si
 * une ligne locale la cite (elle reste, marquée dépréciée).
 *
 * Conversion (étude, « Aliments standard modifiés en local ») : un aliment ou un référentiel
 * standard dont le contenu local diffère de l'instantané devient une fiche personnelle (nouvel
 * identifiant, lignes enfants copiées, rations, recettes et consultations rattachées à la copie)
 * avant que l'original ne soit remis à la version partagée : les analyses restent identiques.
 * Fiches examinées : celles qui ont une modification locale en attente et, à l'envoi initial, les
 * fiches citées et les aliments dont la date de mise à jour locale est postérieure à celle du
 * catalogue (modifiés par l'utilisateur).
 */
class CatalogueSync(private val store: SyncLocalStore) {

    /** Bilan d'une application. */
    data class Bilan(
            val version: Int,
            val lignes: Int,
            val conversions: Map<String, String>,
            val supprimees: Int,
            /** Lignes non appliquées : la version n'est pas retenue, l'instantané sera réappliqué. */
            val echecs: Int = 0
    )

    private val tablesConvertibles = setOf("FOOD", "REFERENCE_EV")

    suspend fun appliquer(fichier: Path, initial: Boolean, sha256: String?): Bilan {
        val familles = racinesEnAttente()
        // Passe 1 : contenu partagé des fiches candidates à la conversion.
        val candidates = HashMap<Pair<String, String>, MutableMap<String, MutableList<JsonObject>>>()
        val infosRacines = HashMap<Pair<String, String>, InfosServeur?>()
        val racinesRecettesPartagees = HashSet<String>()
        LecteurInstantane.parcourir(fichier) { table, ligne, server ->
            val def = TablesSynchronisees.table(table) ?: return@parcourir
            val racine = TablesSynchronisees.racineCatalogue(table) ?: return@parcourir
            if (table == "RECETTES") racinesRecettesPartagees += idRacine(def, ligne) ?: ""
            if (racine.nom !in tablesConvertibles) return@parcourir
            val id = idRacine(def, ligne) ?: return@parcourir
            val cle = racine.nom to id
            if (def.parent == null) {
                if (cle in familles || (initial && candidateInitiale(table, id, ligne))) {
                    candidates[cle] = mutableMapOf(table to mutableListOf(ligne))
                    infosRacines[cle] = server
                }
            } else {
                candidates[cle]?.getOrPut(table) { mutableListOf() }?.add(ligne)
            }
        }
        val conversions = convertir(candidates, infosRacines, racinesRecettesPartagees)

        // Passe 2 : application, par lots (une transaction par lot).
        val vues = HashMap<String, MutableSet<String>>()
        val lot = ArrayList<Triple<String, JsonObject, InfosServeur?>>(TAILLE_LOT)
        var total = 0
        var echecs = 0
        suspend fun vider() {
            if (lot.isEmpty()) return
            val copie = lot.toList()
            lot.clear()
            echecs += store.appliquer {
                copie.count { (table, ligne, server) -> !appliquerLigne(this, table, ligne, server, vues) }
            }
        }
        val entete = LecteurInstantane.parcourir(fichier) { table, ligne, server ->
            if (!TablesSynchronisees.estSynchronisee(table)) return@parcourir
            lot += Triple(table, ligne, server)
            total++
            if (lot.size >= TAILLE_LOT) vider()
        }
        vider()
        val supprimees = retirerDisparues(vues)
        store.nettoyerAttentePartagee()
        if (echecs == 0) {
            store.modifierEtat {
                it.copy(catalogVersion = entete.version, catalogSha256 = sha256, catalogForceReload = false)
            }
        } else {
            // Version non retenue : l'instantané sera réappliqué au passage suivant (rien d'ignoré
            // ne passe pour à jour).
            AppLog.w("CatalogueSync", "$echecs ligne(s) du catalogue non appliquée(s) : nouvel essai au prochain passage.")
            store.modifierEtat { it.copy(catalogForceReload = true) }
        }
        return Bilan(entete.version, total, conversions.mapKeys { "${it.key.first}/${it.key.second}" }, supprimees, echecs)
    }

    /** Racines (table, id) du catalogue qui ont une modification locale en attente. */
    private suspend fun racinesEnAttente(): Set<Pair<String, String>> {
        val resultat = HashSet<Pair<String, String>>()
        for (m in store.attente(inclureBloquees = true)) {
            val racine = TablesSynchronisees.racineCatalogue(m.table) ?: continue
            if (racine.nom !in tablesConvertibles) continue
            racineDe(store, m.table, m.cle)?.let { resultat += it }
        }
        return resultat
    }

    private suspend fun candidateInitiale(table: String, id: String, partagee: JsonObject): Boolean {
        if (store.estCitee(table, id)) return true
        if (table != "FOOD") return false
        val locale = store.lireLigne(table, CleSync.texte(listOf(id))) ?: return false
        val dateLocale = DatesSync.jour(locale["lastUpdateDate"]?.let { (it as? JsonPrimitive)?.contentOrNull })
        val datePartagee = DatesSync.jour(partagee["lastUpdateDate"]?.let { (it as? JsonPrimitive)?.contentOrNull })
        return dateLocale != null && (datePartagee == null || dateLocale > datePartagee)
    }

    /** Convertit les fiches candidates dont le contenu local diffère. Retourne ancien → nouvel id. */
    private suspend fun convertir(
            candidates: Map<Pair<String, String>, Map<String, List<JsonObject>>>,
            infosRacines: Map<Pair<String, String>, InfosServeur?>,
            recettesPartagees: Set<String>
    ): Map<Pair<String, String>, String> {
        val resultat = LinkedHashMap<Pair<String, String>, String>()
        for ((cle, partagee) in candidates) {
            val (table, id) = cle
            val locale = lireFamille(store, table, id) ?: continue
            if (ComparaisonLignes.famillesEgales(locale, partagee)) continue
            val nouvelId = genUUID()
            val enAttente = famillesEnAttente(table, id)
            store.appliquer {
                copierFamille(this, table, locale, nouvelId)
                rattacher(this, table, id, nouvelId, recettesPartagees)
                for (m in enAttente) retirerAttente(m.table, m.cle)
                // L'original est remis à sa version partagée dans la même transaction : si
                // l'application de l'instantané est interrompue ensuite, un nouvel essai le trouve
                // identique au catalogue et ne le convertit pas une seconde fois.
                remettreVersionPartagee(this, table, id, partagee, infosRacines[cle])
                noterConflit(table, CleSync.texte(listOf(id)), TypeConflit.CONVERSION, "local", null, false, nouvelId)
            }
            AppLog.d("CatalogueSync", "Fiche standard modifiée convertie : $table/$id → $nouvelId")
            resultat[cle] = nouvelId
        }
        return resultat
    }

    private suspend fun remettreVersionPartagee(
            e: EcritureLocale,
            table: String,
            id: String,
            partagee: Map<String, List<JsonObject>>,
            server: InfosServeur?
    ) {
        for (enfant in TablesSynchronisees.enfants(table)) e.supprimerOu(enfant.nom, enfant.parent!!.colonne, id)
        val cle = e.ecrire(table, partagee[table]!!.single())
        for (enfant in TablesSynchronisees.enfants(table)) {
            for (ligne in partagee[enfant.nom].orEmpty()) e.ecrire(enfant.nom, ligne)
        }
        e.ecrireMeta(MetaLigne(table, cle, TablesSynchronisees.PORTEE_PARTAGEE, null,
                server?.version, server?.deprecated, server?.remplacePar, null))
    }

    private suspend fun famillesEnAttente(table: String, id: String): List<ModificationLocale> =
            store.attente(inclureBloquees = true).filter { racineDe(store, it.table, it.cle) == (table to id) }

    private suspend fun copierFamille(e: EcritureLocale, table: String, famille: Map<String, List<JsonObject>>, nouvelId: String) {
        val maintenant = TimeStamp()
        val racine = famille[table]!!.single()
        val cleRacine = e.ecrire(table, JsonObject(racine + (cleUuid(table) to JsonPrimitive(nouvelId))))
        e.marquerAttente(table, cleRacine, OperationSync.UPSERT, maintenant)
        for (enfant in TablesSynchronisees.enfants(table)) {
            for (ligne in famille[enfant.nom].orEmpty()) {
                var copie = ligne + (enfant.parent!!.colonne to JsonPrimitive(nouvelId))
                if (enfant.cle == listOf("uuid")) copie = copie + ("uuid" to JsonPrimitive(genUUID()))
                val cle = e.ecrire(enfant.nom, JsonObject(copie))
                e.marquerAttente(enfant.nom, cle, OperationSync.UPSERT, maintenant)
            }
        }
    }

    /** Rattache à la copie les lignes locales (non partagées) qui citaient l'original. */
    private suspend fun rattacher(e: EcritureLocale, table: String, ancien: String, nouveau: String, recettesPartagees: Set<String>) {
        val maintenant = TimeStamp()
        suspend fun noter(t: String, cles: List<String>) = cles.forEach { e.marquerAttente(t, it, OperationSync.UPSERT, maintenant) }
        when (table) {
            "FOOD" -> {
                noter("ALIMENTS", e.remplacerReference("ALIMENTS", "refAlimUnif", ancien, nouveau))
                for (ligne in e.lireEnfants("ALIMENTS_RECETTES", "refAlimUnif", ancien)) {
                    val recette = (ligne["refRecipe"] as? JsonPrimitive)?.contentOrNull ?: continue
                    if (recette in recettesPartagees) continue
                    val cle = e.ecrire("ALIMENTS_RECETTES", JsonObject(ligne + ("refAlimUnif" to JsonPrimitive(nouveau))))
                    e.marquerAttente("ALIMENTS_RECETTES", cle, OperationSync.UPSERT, maintenant)
                }
            }
            "REFERENCE_EV" -> {
                noter("CONSULTATIONS", e.remplacerReference("CONSULTATIONS", "referenceGeneraleId", ancien, nouveau))
                noter("CONSULTATIONS", e.remplacerReference("CONSULTATIONS", "referencesMaladiesJson", ancien, nouveau, dansTexte = true))
                noter("CONSULTATIONS", e.remplacerReference("CONSULTATIONS", "herdParamsJson", ancien, nouveau, dansTexte = true))
            }
        }
    }

    /** Applique une ligne de l'instantané ; false si elle n'a pas pu l'être. */
    private suspend fun appliquerLigne(
            e: EcritureLocale,
            table: String,
            ligne: JsonObject,
            server: InfosServeur?,
            vues: MutableMap<String, MutableSet<String>>
    ): Boolean {
        val def = TablesSynchronisees.requise(table)
        return try {
            e.essayer {
                if (def.catalogue && def.parent == null) {
                    val id = idRacine(def, ligne) ?: return@essayer
                    vues.getOrPut(table) { HashSet() } += id
                    for (enfant in TablesSynchronisees.enfants(table)) supprimerOu(enfant.nom, enfant.parent!!.colonne, id)
                    DoublonsSync.resoudre(this, table, ligne)
                    val cle = ecrire(table, ligne)
                    ecrireMeta(MetaLigne(table, cle, TablesSynchronisees.PORTEE_PARTAGEE, null,
                            server?.version, server?.deprecated, server?.remplacePar, null))
                } else {
                    DoublonsSync.resoudre(this, table, ligne)
                    ecrire(table, ligne)
                }
                Unit
            }
            true
        } catch (ex: Exception) {
            ex.rethrowIfCancellation()
            AppLog.w("CatalogueSync", "Ligne du catalogue non appliquée ($table) : ${ex.message}")
            false
        }
    }

    /** Fiches partagées absentes du nouvel instantané : supprimées sauf si une ligne locale les cite. */
    private suspend fun retirerDisparues(vues: Map<String, Set<String>>): Int {
        var supprimees = 0
        for (table in TablesSynchronisees.famillesCatalogue.keys) {
            val vuesTable = vues[table].orEmpty()
            val disparues = store.metas(TablesSynchronisees.PORTEE_PARTAGEE, table)
                    .filter { CleSync.valeurs(it.cle).firstOrNull()?.toString() !in vuesTable }
            for (meta in disparues) {
                val id = CleSync.valeurs(meta.cle).first().toString()
                val citee = store.estCitee(table, id)
                store.appliquer {
                    if (citee) {
                        ecrireMeta(meta.copy(deprecated = true))
                    } else {
                        try {
                            supprimer(table, meta.cle)
                            supprimees++
                        } catch (ex: Exception) {
                            ex.rethrowIfCancellation()
                            AppLog.w("CatalogueSync", "Fiche disparue gardée ($table) : ${ex.message}")
                        }
                        supprimerMeta(table, meta.cle)
                    }
                }
            }
        }
        return supprimees
    }

    companion object {
        const val TAILLE_LOT = 2000

        internal fun cleUuid(table: String): String = TablesSynchronisees.requise(table).cle.single()

        /** Identifiant de la fiche racine d'une ligne du catalogue (racine : sa clé ; enfant : colonne parent). */
        internal fun idRacine(def: TableSync, ligne: JsonObject): String? {
            val colonne = def.parent?.colonne ?: def.cle.singleOrNull() ?: return null
            return (ligne[colonne] as? JsonPrimitive)?.contentOrNull
        }

        /**
         * Fiche racine (table, id) d'une ligne d'une famille du catalogue, à partir de sa clé, de la
         * ligne locale ou de la dernière version reçue du serveur.
         */
        internal suspend fun racineDe(store: SyncLocalStore, table: String, cle: String): Pair<String, String>? {
            val def = TablesSynchronisees.table(table) ?: return null
            val racine = TablesSynchronisees.racineCatalogue(table) ?: return null
            if (def.parent == null) return CleSync.valeurs(cle).singleOrNull()?.let { racine.nom to it.toString() }
            val colonne = def.parent.colonne
            val index = def.cle.indexOf(colonne)
            if (index >= 0) return CleSync.valeurs(cle).getOrNull(index)?.let { racine.nom to it.toString() }
            val ligne = store.lireLigne(table, cle)
                    ?: store.meta(table, cle)?.serverRowJson?.let { Json.parseToJsonElement(it).jsonObject }
                    ?: return null
            return (ligne[colonne] as? JsonPrimitive)?.contentOrNull?.let { racine.nom to it }
        }

        /** Famille locale d'une fiche racine : table → lignes. Null si la racine n'existe pas. */
        internal suspend fun lireFamille(store: SyncLocalStore, table: String, id: String): Map<String, List<JsonObject>>? {
            val racine = store.lireLigne(table, CleSync.texte(listOf(id))) ?: return null
            val famille = linkedMapOf(table to listOf(racine))
            for (enfant in TablesSynchronisees.enfants(table)) {
                famille[enfant.nom] = store.lireEnfants(enfant.nom, enfant.parent!!.colonne, id)
            }
            return famille
        }
    }
}

/** Dates utiles à la synchronisation. */
internal object DatesSync {
    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})""")
    private val FR = Regex("""^(\d{2})/(\d{2})/(\d{4})""")

    /** Jour d'une date du catalogue (`2026-08-01`, `04/07/2026`) sous la forme 20260801. */
    fun jour(texte: String?): Int? {
        val t = texte?.trim().orEmpty()
        ISO.find(t)?.let { m -> return m.groupValues[1].toInt() * 10000 + m.groupValues[2].toInt() * 100 + m.groupValues[3].toInt() }
        FR.find(t)?.let { m -> return m.groupValues[3].toInt() * 10000 + m.groupValues[2].toInt() * 100 + m.groupValues[1].toInt() }
        return null
    }

    /** Instant ISO 8601 du serveur en millisecondes (null si illisible). */
    fun millisecondes(iso: String?): Long? = try {
        iso?.let { kotlin.time.Instant.parse(it).toEpochMilliseconds() }
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        null
    }
}

/** Le détail technique va au journal ; l'utilisateur lit une phrase, dans sa langue. */
private fun messageCatalogue(detail: String): String {
    AppLog.w("CatalogueSync", detail)
    return translate("sync.erreur.catalogue")
}
