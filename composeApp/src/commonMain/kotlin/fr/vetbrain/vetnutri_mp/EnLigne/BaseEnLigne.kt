package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.DataBase.NutrientValueEntity
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.CleSync
import fr.vetbrain.vetnutri_mp.Sync.InfosServeur
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Nature d'une modification calculée à la fin d'une écriture en ligne. */
enum class NatureModification { CREATION, MODIFICATION, SUPPRESSION }

/**
 * Écriture en cours (élément du contexte de coroutine) : les DAO en ligne lisent et écrivent dans
 * [ecarts] (ligne écrite, ou null si supprimée) au-dessus des données de l'espace ; [BaseEnLigne]
 * calcule à la fin ce qui a changé et l'envoie en un seul `POST …/sync`.
 */
class EcritureEnLigne(
        /**
         * Versions de base imposées par la saisie (table → clé → version lue à l'ouverture). Une
         * table présente ici est **couverte** : une de ses lignes absente de la carte (ajoutée
         * ailleurs après l'ouverture) n'est jamais supprimée par cette écriture.
         */
        val versionsImposees: Map<String, Map<String, Long?>>,
        /** Modifications que cette écriture a le droit d'envoyer (les autres sont ignorées). */
        val filtre: (table: String, nature: NatureModification) -> Boolean
) : AbstractCoroutineContextElement(Cle) {
    companion object Cle : CoroutineContext.Key<EcritureEnLigne>

    val ecarts = LinkedHashMap<String, LinkedHashMap<String, Any?>>()

    fun ecart(table: String): LinkedHashMap<String, Any?> = ecarts.getOrPut(table) { LinkedHashMap() }

    /** Lignes écrites par un import ([ImportEnCours]) : recréées même si elles avaient été supprimées. */
    internal val importees = HashMap<String, MutableSet<String>>()
}

/**
 * Import en cours (élément du contexte de coroutine) : importer un fichier, un cas ou une copie est
 * un geste voulu, qui recrée aussi les lignes supprimées avant l'ouverture de la page (fiche de
 * lecture d'un cas rouvert, animal supprimé puis réimporté). Sans lui, une ligne supprimée ailleurs
 * n'est jamais recréée par une fiche ouverte avant.
 */
object ImportEnCours : AbstractCoroutineContextElement(ImportEnCours.Cle) {
    object Cle : CoroutineContext.Key<ImportEnCours>
}

/**
 * Import de fichier en cours (élément du contexte de coroutine) : un identifiant déjà pris par un
 * autre espace est noté ici au lieu d'être montré, l'import recommence sous de nouveaux
 * identifiants (`ExportImportRepository.importerFichier`).
 */
class SuiviImport : AbstractCoroutineContextElement(Cle) {
    companion object Cle : CoroutineContext.Key<SuiviImport>

    /** Espace où un identifiant du fichier a été refusé ; null : aucun refus de ce genre. */
    var espaceDuRefus: String? = null
        internal set
}

/**
 * Tables de l'application servies depuis l'espace en ligne (version web) : la base partagée
 * ([CatalogueEnLigne], lecture seule), les fiches de groupe (lecture seule) et les lignes de
 * l'espace ([MagasinEnLigne]), vues comme les tables Room par [DaosEnLigne].
 *
 * Écritures : un DAO appelé hors d'une écriture ouvre la sienne ; les dépôts en ligne regroupent
 * chaque opération (enregistrer une consultation, ses rations et leurs lignes…) dans une seule
 * écriture ([ecrire]). À la fin, seules les lignes qui ont réellement changé partent, chacune sur
 * la version de base suivante :
 * - la version imposée par la saisie (`AnimalEv.versionEnLigne`, `ConsultationEv.versionEnLigne`
 *   et les versions des lignes rattachées lues à l'ouverture, `versionsLignesEnLigne`) ;
 * - sinon la version de la **première lecture** de la ligne par ce poste : une relecture (liste
 *   réaffichée, « Actualiser ») ne la remplace pas, seuls les enregistrements de ce poste la font
 *   avancer ; après un conflit, elle passe à la version du serveur (la saisie suivante est faite
 *   en connaissance de cause) ;
 * - une ligne jamais lue par ce poste (ajoutée ailleurs depuis) n'est pas supprimée, une ligne vue
 *   supprimée ailleurs n'est pas recréée (une ligne supprimée par ce poste, ou importée, peut l'être).
 * L'envoi est tout ou rien (`atomic`) : un conflit ou un refus n'enregistre rien.
 * Une ligne de la base partagée ou d'un groupe qui changerait fait refuser toute l'écriture
 * (« Dupliquer dans ma base »). Une fiche personnelle citée que le serveur refuse de modifier en
 * place (`versioned_row_in_use`) devient une nouvelle version, créée par le serveur.
 */
class BaseEnLigne(val magasin: MagasinEnLigne, val catalogue: CatalogueEnLigne) {

    init {
        // « Actualiser », « Synchroniser maintenant », publication : la base partagée suit.
        magasin.apresRafraichissement = { catalogue.actualiser() }
    }


    private val verrouEcriture = Mutex()

    /**
     * Version de chaque ligne de l'espace à sa première lecture hors écriture (table → clé →
     * version), avancée seulement par les écritures de ce poste et après un conflit.
     */
    private val versionsLues = HashMap<String, HashMap<String, Long?>>()

    /** Lignes créées par ce poste (table → clés) : supprimables même hors d'une table couverte. */
    private val creesIci = HashMap<String, MutableSet<String>>()

    /**
     * Lignes supprimées par ce poste (table → clés) : il peut les recréer (fiche de lecture d'un cas
     * retirée au retour puis réimportée sous les mêmes identifiants à la réouverture). Une ligne
     * supprimée ailleurs, elle, n'est jamais recréée par une fiche ouverte avant. Lignes enfants
     * supprimées en cascade par le serveur comprises. La restauration part de la version de la
     * suppression ([MagasinEnLigne.versionSupprimee]) : le serveur refuse une création sur une ligne supprimée.
     */
    private val supprimeesIci = HashMap<String, MutableSet<String>>()

    /**
     * Versions produites par les écritures de ce poste (table → clé → version de base → version
     * obtenue). Une saisie ouverte avant un enregistrement fait ici (fiche gardée à l'écran après
     * « Sauvegarder ») porte encore l'ancienne version : elle est suivie le long de cette chaîne,
     * qui s'arrête à la première version écrite ailleurs (vrai conflit).
     */
    private val successeurs = HashMap<String, HashMap<String, HashMap<Long, Long>>>()

    /** Fin de session : plus aucune trace des fiches lues ou créées par le compte précédent. */
    suspend fun oublier() = verrouEcriture.withLock {
        versionsLues.clear()
        creesIci.clear()
        supprimeesIci.clear()
        successeurs.clear()
    }

    private fun versionSuivie(table: String, cle: String, version: Long): Long {
        val chaine = successeurs[table]?.get(cle) ?: return version
        var v = version
        val vues = HashSet<Long>()
        while (vues.add(v)) v = chaine[v] ?: break
        return v
    }

    /**
     * Lignes de l'espace d'une table, décodées, et leurs clés par fiche parente : sans cet index,
     * chaque lecture des enfants d'une fiche parcourait et réencodait toute la table (liste de
     * 300 animaux : plusieurs secondes).
     */
    private class Cache(val version: Long, val lignes: LinkedHashMap<String, Any>, val parParent: Map<String, List<String>>)

    private val caches = HashMap<String, Cache>()

    /** Lignes de l'espace (avec version) par fiche parente, pour [versionsDesLignes]. */
    private class IndexVersions(val version: Long, val parParent: Map<String, List<Pair<String, LigneEnLigne>>>)

    private val indexVersions = HashMap<String, IndexVersions>()

    private fun lignesParParent(table: String, colonne: String): Map<String, List<Pair<String, LigneEnLigne>>> {
        val v = magasin.version.value
        indexVersions[table]?.takeIf { it.version == v }?.let { return it.parParent }
        val index = HashMap<String, MutableList<Pair<String, LigneEnLigne>>>()
        for (l in magasin.lignesAvecVersion(table)) {
            val parent = (l.row[colonne] as? JsonPrimitive)?.contentOrNull ?: continue
            index.getOrPut(parent) { ArrayList() } += MagasinEnLigne.cleDeLigne(table, l.row) to l
        }
        indexVersions[table] = IndexVersions(v, index)
        return index
    }

    // --- Lecture ---------------------------------------------------------------------------

    private suspend fun ecritureCourante(): EcritureEnLigne? = coroutineContext[EcritureEnLigne]

    /** Lignes de l'espace décodées (cache relu à chaque changement du magasin). */
    @Suppress("UNCHECKED_CAST")
    private fun <E : Any> espace(codec: CodecLigne<E>): LinkedHashMap<String, E> = cache(codec).lignes as LinkedHashMap<String, E>

    private fun cache(codec: CodecLigne<*>): Cache {
        val v = magasin.version.value
        caches[codec.table]?.takeIf { it.version == v }?.let { return it }
        val lignes = LinkedHashMap<String, Any>()
        val parents = HashMap<String, String?>()
        val colonne = codec.definition.parent?.colonne
        fun ajouter(l: LigneEnLigne) {
            val cle = MagasinEnLigne.cleDeLigne(codec.table, l.row)
            lignes[cle] = codec.entite(l.row)
            if (colonne != null) parents[cle] = (l.row[colonne] as? JsonPrimitive)?.contentOrNull
        }
        for (l in magasin.lignesGroupe(codec.table)) ajouter(l)
        for (l in magasin.lignesAvecVersion(codec.table)) ajouter(l)
        // Dans l'ordre des lignes : les enfants d'une fiche gardent l'ordre de la table.
        val parParent = HashMap<String, MutableList<String>>()
        for (cle in lignes.keys) parents[cle]?.let { parParent.getOrPut(it) { ArrayList() } += cle }
        return Cache(v, lignes, parParent).also { caches[codec.table] = it }
    }

    /**
     * Première lecture d'une ligne : sa version devient la base des saisies. Une relecture ne la
     * remplace pas (une saisie ouverte avant la relecture écraserait sinon sans conflit ce qui a
     * été écrit ailleurs entre-temps).
     */
    private fun noterLecture(table: String, cle: String) {
        val lues = versionsLues.getOrPut(table) { HashMap() }
        if (lues.containsKey(cle)) return
        val l = magasin.ligne(table, cle) ?: return
        lues[cle] = l.rowVersion
    }

    /**
     * Versions des lignes de l'espace rattachées à la fiche [table] / [id] (enfants, petits-enfants…
     * limités à [tables]), telles qu'elles sont connues maintenant : à garder dans l'objet ouvert
     * (`versionsLignesEnLigne`) et à repasser à [ecrire]. Chaque table de [tables] est présente,
     * même vide : une ligne ajoutée ailleurs ensuite ne sera pas supprimée par cette saisie.
     */
    fun versionsDesLignes(table: String, id: String, tables: Set<String>): Map<String, Map<String, Long?>> {
        val resultat = LinkedHashMap<String, LinkedHashMap<String, Long?>>()
        for (t in tables) resultat[t] = LinkedHashMap()
        fun parcourir(parent: String, idParent: String) {
            for (enfant in TablesSynchronisees.enfants(parent)) {
                if (enfant.nom !in tables) continue
                for ((cle, l) in lignesParParent(enfant.nom, enfant.parent!!.colonne)[idParent].orEmpty()) {
                    resultat.getValue(enfant.nom)[cle] = l.rowVersion
                    val idEnfant = enfant.cle.singleOrNull()?.let { (l.row[it] as? JsonPrimitive)?.contentOrNull }
                    if (idEnfant != null) parcourir(enfant.nom, idEnfant)
                }
            }
        }
        parcourir(table, id)
        return resultat
    }

    /** Toutes les lignes visibles de [codec] (base partagée, groupe, espace, écriture en cours). */
    suspend fun <E : Any> toutes(codec: CodecLigne<E>): List<E> {
        val ecriture = ecritureCourante()
        val ecart = ecriture?.ecarts?.get(codec.table)
        val resultat = ArrayList<E>()
        val catalogue = if (codec.definition.catalogue) catalogue.contenu().table(codec) else null
        catalogue?.parCle?.forEach { (cle, e) -> if (ecart == null || cle !in ecart) resultat += e }
        for ((cle, e) in espace(codec)) {
            if (catalogue?.parCle?.containsKey(cle) == true) continue
            if (ecart != null && cle in ecart) continue
            if (ecriture == null) noterLecture(codec.table, cle)
            resultat += e
        }
        @Suppress("UNCHECKED_CAST")
        ecart?.values?.forEach { if (it != null) resultat += it as E }
        return resultat
    }

    /** Ligne de clé [cle], ou null. */
    @Suppress("UNCHECKED_CAST")
    suspend fun <E : Any> parCle(codec: CodecLigne<E>, cle: String): E? {
        val ecriture = ecritureCourante()
        ecriture?.ecarts?.get(codec.table)?.let { if (cle in it) return it[cle] as E? }
        espace(codec)[cle]?.let {
            if (ecriture == null) noterLecture(codec.table, cle)
            return it
        }
        if (!codec.definition.catalogue) return null
        return catalogue.contenu().table(codec)?.parCle?.get(cle)
    }

    suspend fun <E : Any> parId(codec: CodecLigne<E>, vararg valeurs: Any?): E? = parCle(codec, codec.cleDe(*valeurs))

    /** Lignes enfants de la fiche [parent] (colonne d'appartenance de la table). */
    suspend fun <E : Any> enfants(codec: CodecLigne<E>, parent: String): List<E> {
        val colonne = codec.definition.parent?.colonne ?: return toutes(codec).filter { codec.parentDe(it) == parent }
        val ecriture = ecritureCourante()
        val ecart = ecriture?.ecarts?.get(codec.table)
        val resultat = ArrayList<E>()
        if (codec.definition.catalogue) {
            val c = catalogue.contenu()
            val catalogues: List<E> = if (codec.table == "NUTRIENT_VALUES") {
                @Suppress("UNCHECKED_CAST")
                c.valeurs.pour(parent) as List<E>
            } else c.table(codec)?.parParent?.get(parent).orEmpty()
            for (e in catalogues) if (ecart == null || codec.cle(e) !in ecart) resultat += e
        }
        val cache = cache(codec)
        for (cle in cache.parParent[parent].orEmpty()) {
            if (ecart != null && cle in ecart) continue
            @Suppress("UNCHECKED_CAST")
            val e = cache.lignes[cle] as E? ?: continue
            if (ecriture == null) noterLecture(codec.table, cle)
            resultat += e
        }
        @Suppress("UNCHECKED_CAST")
        ecart?.values?.forEach { if (it != null && codec.parentDe(it as E) == parent) resultat += it }
        return resultat
    }

    /** Lignes de l'espace et de l'écriture en cours seulement (sans la base partagée). */
    suspend fun <E : Any> deLEspace(codec: CodecLigne<E>): List<E> {
        val ecriture = ecritureCourante()
        val ecart = ecriture?.ecarts?.get(codec.table)
        val resultat = ArrayList<E>()
        for ((cle, e) in espace(codec)) {
            if (ecart != null && cle in ecart) continue
            resultat += e
        }
        @Suppress("UNCHECKED_CAST")
        ecart?.values?.forEach { if (it != null) resultat += it as E }
        return resultat
    }

    // --- Écriture --------------------------------------------------------------------------

    /**
     * Exécute [bloc] dans une seule écriture (ou dans celle déjà ouverte), puis envoie ce qui a
     * changé. Une écriture refusée lève l'exception (message pour l'utilisateur, montré aussi par
     * `UserErrorDialog`) ; les données de l'espace sont alors celles du serveur.
     */
    suspend fun <T> ecrire(
            versionsImposees: Map<String, Map<String, Long?>> = emptyMap(),
            filtre: (table: String, nature: NatureModification) -> Boolean = { _, _ -> true },
            bloc: suspend () -> T
    ): T {
        if (ecritureCourante() != null) return bloc()
        return verrouEcriture.withLock {
            val ecriture = EcritureEnLigne(versionsImposees, filtre)
            val resultat = withContext(ecriture) { bloc() }
            valider(ecriture)
            resultat
        }
    }

    /** Écrit [entite] (création ou remplacement). [remplacer] faux : erreur si la clé existe (`@Insert`). */
    suspend fun <E : Any> ecrireLigne(codec: CodecLigne<E>, entite: E, remplacer: Boolean = true) {
        val ecriture = ecritureCourante() ?: return ecrire { ecrireLigne(codec, entite, remplacer) }
        val cle = codec.cle(entite)
        if (!remplacer && parCle(codec, cle) != null) {
            throw IllegalStateException("UNIQUE constraint failed: ${codec.table} $cle")
        }
        ecriture.ecart(codec.table)[cle] = entite
        if (coroutineContext[ImportEnCours.Cle] != null) ecriture.importees.getOrPut(codec.table) { mutableSetOf() } += cle
    }

    /** Met à jour [entite] si elle existe (`@Update`). */
    suspend fun <E : Any> mettreAJour(codec: CodecLigne<E>, entite: E) {
        val ecriture = ecritureCourante() ?: return ecrire { mettreAJour(codec, entite) }
        val cle = codec.cle(entite)
        if (parCle(codec, cle) != null) ecriture.ecart(codec.table)[cle] = entite
    }

    /** Supprime la ligne [cle] et, comme les clés étrangères de Room, ses lignes enfants. */
    suspend fun supprimerCle(table: String, cle: String) {
        val ecriture = ecritureCourante() ?: return ecrire { supprimerCle(table, cle) }
        @Suppress("UNCHECKED_CAST")
        val codec = CodecsEnLigne.de(table) as CodecLigne<Any>
        val existante = parCle(codec, cle)
        ecriture.ecart(table)[cle] = null
        val def = codec.definition
        if (existante == null || def.cle.size != 1) return
        val id = (codec.ligne(existante)[def.cle.single()] as? JsonPrimitive)?.contentOrNull ?: return
        for (enfant in TablesSynchronisees.enfants(table)) {
            @Suppress("UNCHECKED_CAST")
            val c = CodecsEnLigne.de(enfant.nom) as CodecLigne<Any>
            for (e in enfants(c, id)) supprimerCle(enfant.nom, c.cle(e))
        }
    }

    suspend fun <E : Any> supprimer(codec: CodecLigne<E>, entite: E) = supprimerCle(codec.table, codec.cle(entite))

    suspend fun <E : Any> supprimerSi(codec: CodecLigne<E>, condition: (E) -> Boolean) {
        ecrire { for (e in toutes(codec).filter(condition)) supprimer(codec, e) }
    }

    suspend fun <E : Any> supprimerEnfants(codec: CodecLigne<E>, parent: String) {
        ecrire { for (e in enfants(codec, parent)) supprimer(codec, e) }
    }

    // --- Validation ------------------------------------------------------------------------

    private class Envoi(val modification: ModificationEnLigne, val nature: NatureModification)

    private suspend fun valider(ecriture: EcritureEnLigne) {
        val contenu = catalogue.contenu()
        val creationsEtModifs = ArrayList<Envoi>()
        val suppressions = ArrayList<Envoi>()
        val supprimees = HashMap<String, MutableSet<String>>() // table → identifiants supprimés (racines à clé simple)
        for (definition in TablesSynchronisees.tables) {
            val ecart = ecriture.ecarts[definition.nom] ?: continue
            @Suppress("UNCHECKED_CAST")
            val codec = CodecsEnLigne.de(definition.nom) as CodecLigne<Any>
            for ((cle, valeur) in ecart) {
                val connue = magasin.ligne(definition.nom, cle)
                if (valeur == null) {
                    if (connue == null) {
                        if (contenu.contient(definition.nom, cle) || magasin.ligneGroupe(definition.nom, cle) != null) {
                            lectureSeule()
                        }
                        continue
                    }
                    // Ligne supprimée par ce poste (cascade comprise) : il pourra la recréer
                    supprimeesIci.getOrPut(definition.nom) { mutableSetOf() } += cle
                    if (definition.cle.size == 1) {
                        (connue.row[definition.cle.single()] as? JsonPrimitive)?.contentOrNull?.let {
                            supprimees.getOrPut(definition.nom) { mutableSetOf() } += it
                        }
                    }
                    val parent = definition.parent
                    if (parent != null) {
                        val idParent = (connue.row[parent.colonne] as? JsonPrimitive)?.contentOrNull
                        if (idParent != null && supprimees[parent.table]?.contains(idParent) == true) continue // cascade du serveur
                    }
                    val imposee = ecriture.versionsImposees[definition.nom]
                    val version = when {
                        imposee != null && cle in imposee -> imposee[cle]?.let { versionSuivie(definition.nom, cle, it) } ?: connue.rowVersion
                        imposee != null && creesIci[definition.nom]?.contains(cle) != true ->
                            null.also { AppLog.d("BaseEnLigne", "${definition.nom} $cle ajoutée ailleurs après l'ouverture : gardée.") }
                        versionsLues[definition.nom]?.containsKey(cle) == true -> versionsLues[definition.nom]!![cle]
                        else -> null.also { AppLog.d("BaseEnLigne", "${definition.nom} $cle jamais lue ici : gardée.") }
                    } ?: continue
                    if (ecriture.filtre(definition.nom, NatureModification.SUPPRESSION)) {
                        suppressions += Envoi(ModificationEnLigne(definition.nom, codec.ligneCle(connue.row), version, supprimer = true),
                                NatureModification.SUPPRESSION)
                    }
                    continue
                }
                val ligne = codec.ligne(valeur)
                // Valeurs nutritionnelles de la base partagée : index compact, hors des tables du
                // catalogue (sans lui, réimporter un aliment partagé inchangé partait au serveur, refusé).
                val partagee = (if (valeur is NutrientValueEntity) {
                    contenu.valeurs.pour(valeur.refAliment).firstOrNull { it.nutrientLabel == valeur.nutrientLabel }
                } else contenu.table(codec)?.parCle?.get(cle)) ?: magasin.ligneGroupe(definition.nom, cle)?.let { codec.entite(it.row) }
                if (partagee != null && connue == null) {
                    if (codec.ligne(partagee) != ligne) lectureSeule(codec.ligne(partagee))
                    continue
                }
                if (connue == null) {
                    val restauree = magasin.estSupprimee(definition.nom, cle)
                    if (restauree && supprimeesIci[definition.nom]?.contains(cle) != true &&
                            ecriture.importees[definition.nom]?.contains(cle) != true) continue
                    if (ecriture.filtre(definition.nom, NatureModification.CREATION)) {
                        val base = if (restauree) magasin.versionSupprimee(definition.nom, cle) else null
                        creationsEtModifs += Envoi(ModificationEnLigne(definition.nom, ligne, base), NatureModification.CREATION)
                    }
                    continue
                }
                val relue = codec.canonique(connue.row)
                if (memesLignes(relue, ligne)) continue
                if (!ecriture.filtre(definition.nom, NatureModification.MODIFICATION)) continue
                val imposee = ecriture.versionsImposees[definition.nom]
                val version = when {
                    imposee != null && cle in imposee -> imposee[cle]?.let { versionSuivie(definition.nom, cle, it) } ?: connue.rowVersion
                    else -> versionsLues[definition.nom]?.get(cle) ?: connue.rowVersion
                }
                // Colonnes inchangées : valeur exacte du serveur (un "[]" écrit ailleurs reste "[]").
                val envoyee = JsonObject(ligne.mapValues { (colonne, v) -> if (memeValeur(colonne, relue[colonne], v)) connue.row[colonne] ?: v else v })
                creationsEtModifs += Envoi(ModificationEnLigne(definition.nom, envoyee, version), NatureModification.MODIFICATION)
            }
        }
        // Enfants supprimés avant leurs parents ; créations et modifications parents d'abord.
        var aEnvoyer = suppressions.asReversed().map { it.modification } + creationsEtModifs.map { it.modification }
        var nouvellesVersions = 0
        while (aEnvoyer.isNotEmpty()) {
            try {
                envoyer(aEnvoyer)
                aEnvoyer = emptyList()
            } catch (e: RefusEnLigneException) {
                val refusee = e.modification
                if (e.code != "versioned_row_in_use" || refusee == null) {
                    val suivi = if (e.code == "id_unavailable") coroutineContext[SuiviImport] else null
                    if (suivi != null) suivi.espaceDuRefus = magasin.espace else signaler(e)
                    throw e
                }
                // Envoi tout ou rien : rien n'est écrit. La fiche citée devient une nouvelle
                // version (créée par le serveur avec le contenu saisi), le reste repart.
                val famille = nouvelleVersion(ecriture, refusee)
                val restantes = aEnvoyer.filterNot { famille.contient(it) }
                if (restantes.size == aEnvoyer.size) throw e
                aEnvoyer = restantes
                nouvellesVersions++
            } catch (e: ConflitEnLigneException) {
                // La saisie suivante part de la version du serveur, relue et affichée.
                for (m in e.modifications) {
                    val cle = MagasinEnLigne.cleDeLigne(m.table, m.row)
                    val actuelle = magasin.ligne(m.table, cle)
                    if (actuelle == null) versionsLues[m.table]?.remove(cle)
                    else versionsLues.getOrPut(m.table) { HashMap() }[cle] = actuelle.rowVersion
                }
                signaler(e)
                throw e
            } catch (e: SyncException) {
                signaler(e)
                throw e
            }
        }
        if (nouvellesVersions > 0) {
            UserErrors.report(
                    translate("enLigne.nouvelleVersion")
            )
        }
    }

    /** Envoie [modifications] et note les versions obtenues (base des prochaines saisies de ce poste). */
    private suspend fun envoyer(modifications: List<ModificationEnLigne>) {
        val obtenues = magasin.enregistrer(modifications)
        for ((i, m) in modifications.withIndex()) {
            val cle = MagasinEnLigne.cleDeLigne(m.table, m.row)
            val avant = m.versionDeBase
            val obtenue = obtenues.getOrNull(i)
            if (avant != null && obtenue != null && !m.supprimer) {
                successeurs.getOrPut(m.table) { HashMap() }.getOrPut(cle) { HashMap() }[avant] = obtenue
            }
            if (avant == null && !m.supprimer) creesIci.getOrPut(m.table) { mutableSetOf() } += cle
            if (!m.supprimer) supprimeesIci[m.table]?.remove(cle)
            val apres = magasin.ligne(m.table, cle)
            if (apres == null) versionsLues[m.table]?.remove(cle)
            else versionsLues.getOrPut(m.table) { HashMap() }[cle] = apres.rowVersion
        }
    }

    /** Fiche du catalogue (racine [racine], identifiant [id]) et ses lignes enfants. */
    private class Famille(val racine: String, val id: String) {
        fun contient(m: ModificationEnLigne): Boolean {
            val def = TablesSynchronisees.table(m.table) ?: return false
            if (m.table == racine) return (m.row[def.cle.single()] as? JsonPrimitive)?.contentOrNull == id
            val parent = def.parent ?: return false
            return parent.table == racine && (m.row[parent.colonne] as? JsonPrimitive)?.contentOrNull == id
        }
    }

    /**
     * Colonnes JSON de listes : une liste vide s'écrit `null`, `""` ou `"[]"` selon l'application qui
     * l'a enregistrée (le serveur les tient pour égales) ; ce n'est pas une modification.
     */
    private fun memeValeur(colonne: String, a: JsonElement?, b: JsonElement?): Boolean {
        if (a == b) return true
        if (!colonne.endsWith("Json")) return false
        fun vide(e: JsonElement?) = e == null || e is JsonNull || (e is JsonPrimitive && e.isString && e.content.let { it == "" || it == "[]" })
        return vide(a) && vide(b)
    }

    private fun memesLignes(a: JsonObject, b: JsonObject): Boolean =
            (a.keys + b.keys).all { memeValeur(it, a[it], b[it]) }

    /** Refus d'une écriture dans la base partagée ou un groupe ; [fiche] : la ligne visée, pour la nommer. */
    private fun lectureSeule(fiche: JsonObject? = null): Nothing {
        val nom = fiche?.let { listOf("name", "nom").firstNotNullOfOrNull { c -> (it[c] as? JsonPrimitive)?.takeIf { v -> v.isString }?.content } }
        val e = SyncException(
                if (nom.isNullOrBlank()) translate("enLigne.lectureSeule") else translate("enLigne.lectureSeuleNommee", nom)
        )
        signaler(e)
        throw e
    }

    private fun signaler(e: SyncException) {
        if (e is ApiException && e.authentificationRequise) return
        UserErrors.report(translate("enLigne.enregistrementImpossible", e.messageLisible()))
    }

    /**
     * Fiche personnelle citée (rations, consultations…) : le serveur crée une nouvelle version avec
     * le contenu saisi ; l'ancienne est dépréciée et remplacée par la nouvelle.
     */
    private suspend fun nouvelleVersion(ecriture: EcritureEnLigne, refusee: ModificationEnLigne): Famille {
        val racine = TablesSynchronisees.racineCatalogue(refusee.table)
        val espaceId = magasin.espace
        if (racine == null || espaceId == null) {
            val e = SyncException(translate("enLigne.ficheCitee"))
            signaler(e)
            throw e
        }
        val id: String? = if (racine.nom == refusee.table) {
            (refusee.row[racine.cle.single()] as? JsonPrimitive)?.contentOrNull
        } else {
            (refusee.row[TablesSynchronisees.requise(refusee.table).parent!!.colonne] as? JsonPrimitive)?.contentOrNull
        }
        if (id == null) throw SyncException(translate("sync.erreur.ficheCitee"))
        val rows = buildJsonObject {
            @Suppress("UNCHECKED_CAST")
            val codecRacine = CodecsEnLigne.de(racine.nom) as CodecLigne<Any>
            val ligneRacine = withContext(ecriture) { parCle(codecRacine, codecRacine.cleDe(id)) }
            put(racine.nom, JsonArray(listOfNotNull(ligneRacine?.let { codecRacine.ligne(it) })))
            for (enfant in TablesSynchronisees.enfants(racine.nom)) {
                @Suppress("UNCHECKED_CAST")
                val c = CodecsEnLigne.de(enfant.nom) as CodecLigne<Any>
                put(enfant.nom, JsonArray(withContext(ecriture) { enfants(c, id) }.map { c.ligne(it) }))
            }
        }
        val contenu = buildJsonObject {
            put("table", racine.nom)
            put("rowId", id)
            put("rows", rows)
        }
        try {
            magasin.api.nouvelleVersion(espaceId, racine.nom, id, contenu)
        } catch (e: SyncException) {
            signaler(e)
            throw e
        } finally {
            magasin.rafraichir()
        }
        return Famille(racine.nom, id)
    }

    // --- Fiches du catalogue ---------------------------------------------------------------

    /** Colonnes serveur d'une fiche versionnée : base partagée, groupe ou espace. */
    suspend fun infosServeur(table: String, id: String): Pair<String, InfosServeur?>? {
        val cle = CleSync.texte(listOf(id))
        magasin.ligne(table, cle)?.let { return PORTEE_ESPACE to it.server }
        magasin.ligneGroupe(table, cle)?.let { return PORTEE_GROUPE to it.server }
        val contenu = catalogue.contenu()
        if (contenu.contient(table, cle)) return PORTEE_PARTAGEE to contenu.serveur[table]?.get(id)
        return null
    }

    companion object {
        const val PORTEE_ESPACE = "workspace"
        const val PORTEE_GROUPE = "group"
        const val PORTEE_PARTAGEE = "shared"

        /** Ligne JSON réduite à une valeur texte nulle-sûre (tests). */
        internal fun texte(row: JsonObject, colonne: String): String? =
                (row[colonne] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    }
}
