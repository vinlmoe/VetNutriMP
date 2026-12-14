package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.TimeStamp
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.SYSTEM
import okio.Path.Companion.toPath

/**
 * Moteur de synchronisation d'un espace (étude, « Synchronisation entre le site et les
 * applications installées ») : aucun état propre hors de la base, aucune interface.
 *
 * Un passage ([synchroniser]) : (1) instantané du catalogue si sa version a changé ; (2) fiches de
 * groupe visibles ; (3) envoi des modifications locales par lots ; (4) réception paginée.
 *
 * Conflits, « le dernier enregistrement l'emporte, fiche par fiche », sans rien perdre (la version
 * écartée va dans SYNC_CONFLICTS) :
 * - ligne modifiée des deux côtés : la plus récente gagne (date de la modification locale contre
 *   `updatedAt` du serveur ; égalité : la locale) ;
 * - ligne supprimée d'un côté et modifiée de l'autre : la modification gagne (restauration sur le
 *   serveur avec ses lignes enfants, ou ligne serveur remise en place localement) ;
 * - ligne envoyée sans version de base (envoi initial, ligne jamais synchronisée) déjà présente sur
 *   le serveur : la version du serveur gagne.
 * Une ligne reçue n'écrase jamais une modification locale en attente d'envoi.
 *
 * Fiche personnelle versionnée citée, modifiée en place (refus `versioned_row_in_use`) : le
 * moteur demande au serveur une nouvelle version (`new-version`) avec le contenu local, puis
 * remet la fiche d'origine dans son dernier état serveur ; la nouvelle fiche arrive par la
 * réception. Les rations qui citaient l'ancienne la gardent, comme sur le serveur.
 *
 * Les appels réseau et les écritures se font hors du thread principal (Ktor, [SyncLocalStore]) ;
 * un seul passage à la fois est garanti par l'appelant ([SyncManager]).
 */
class SyncEngine(
        private val store: SyncLocalStore,
        private val api: SyncApiClient,
        private val dossierTemporaire: String = FileSystem.SYSTEM_TEMPORARY_DIRECTORY.toString(),
        private val progression: (EtapeSync) -> Unit = {}
) {
    private val catalogue = CatalogueSync(store)

    // --- Passages ----------------------------------------------------------------------------

    /** Passage complet. L'envoi initial doit avoir été fait ([envoiInitial]). */
    suspend fun synchroniser(): BilanSync {
        val etat = store.lireEtat()
        val espace = etat.workspaceId ?: throw SyncException("Aucun espace choisi.")
        if (!etat.initialUploadDone) throw SyncException("Envoyez d'abord les données de cet appareil.")
        val nettoyees = store.nettoyerAttenteOrpheline()
        if (nettoyees > 0) AppLog.i(TAG, "$nettoyees modification(s) sans ligne ou sans parent retirée(s) de la file.")
        AppLog.i(TAG, "Passage : révision ${etat.lastRevision}, catalogue v${etat.catalogVersion}, à envoyer ${resumeAttente()}.")
        val lectureSeule = classerModificationsEnLectureSeule()
        progression(EtapeSync.CATALOGUE)
        val bilanCatalogue = mettreAJourCatalogue(initial = false, forcer = lectureSeule.catalogue || etat.catalogForceReload)
        progression(EtapeSync.FICHES_DE_GROUPE)
        mettreAJourFichesDeGroupe(espace, forcer = lectureSeule.groupe)
        progression(EtapeSync.ENVOI)
        var envoi = envoyer(espace)
        progression(EtapeSync.RECEPTION)
        val recues = recevoir(espace)
        if (aRenvoyer) {
            // Lignes remises en attente par la réception (suppression reçue alors que des lignes
            // rattachées étaient modifiées ici, serveur restauré) : renvoyées dans ce passage.
            progression(EtapeSync.ENVOI)
            val second = envoyer(espace)
            envoi = envoi.copy(
                    envoyees = envoi.envoyees + second.envoyees,
                    conflits = envoi.conflits + second.conflits,
                    refusees = envoi.refusees + second.refusees,
                    nouvellesVersions = envoi.nouvellesVersions + second.nouvellesVersions
            )
        }
        store.modifierEtat { it.copy(lastSyncAt = TimeStamp(), lastError = null) }
        val (restantes, bloquees) = store.compterAttente()
        AppLog.i(TAG, "Passage terminé : ${envoi.envoyees} envoyée(s), $recues reçue(s), ${envoi.conflits} conflit(s), " +
                "${envoi.refusees} refusée(s), ${envoi.nouvellesVersions} nouvelle(s) version(s) ; " +
                "reste $restantes en attente, $bloquees refusée(s) ; révision ${store.lireEtat().lastRevision}.")
        return envoi.copy(
                recues = recues,
                conversions = bilanCatalogue?.conversions?.size ?: 0,
                catalogueVersion = bilanCatalogue?.version
        )
    }

    /** Modifications en attente par table (« RATIONS 3, ALIMENTS 12 »), pour le journal. */
    private suspend fun resumeAttente(): String {
        val parTable = store.attente(inclureBloquees = true).groupingBy { it.table }.eachCount()
        return if (parTable.isEmpty()) "rien" else parTable.entries.joinToString(", ") { "${it.key} ${it.value}" }
    }

    /**
     * Envoi initial vers l'espace choisi (première connexion) : catalogue partagé (avec conversion
     * des aliments et référentiels standard modifiés), fiches de groupe, toutes les données locales
     * marquées à envoyer, puis un passage complet.
     */
    suspend fun envoiInitial(): BilanSync {
        val etat = store.lireEtat()
        val espace = etat.workspaceId ?: throw SyncException("Aucun espace choisi.")
        // Nouvelle association à un espace déjà quitté : ses lignes redeviennent les siennes.
        store.reprendreAncienEspace(espace)
        progression(EtapeSync.CATALOGUE)
        val bilanCatalogue = mettreAJourCatalogue(initial = true, forcer = true)
        progression(EtapeSync.FICHES_DE_GROUPE)
        mettreAJourFichesDeGroupe(espace, forcer = true)
        val marquees = store.marquerToutEnAttente()
        // Contrôle du doublon de la base partagée : les fiches du catalogue marquées ici partent comme
        // fiches personnelles de l'espace. Celles de l'instantané (portée « shared ») n'y sont jamais.
        val racines = store.attente(inclureBloquees = true)
                .filter { TablesSynchronisees.table(it.table)?.let { t -> t.catalogue && t.parent == null } == true }
                .groupingBy { it.table }.eachCount()
        AppLog.i(TAG, "Envoi initial : $marquees ligne(s) à envoyer (${resumeAttente()}). Catalogue reçu : " +
                "${bilanCatalogue?.lignes ?: 0} ligne(s), ${bilanCatalogue?.echecs ?: 0} échec(s), " +
                "${bilanCatalogue?.conversions?.size ?: 0} conversion(s). Fiches envoyées comme personnelles (absentes de la " +
                "base partagée) : ${if (racines.isEmpty()) "aucune" else racines.entries.joinToString(", ") { "${it.key} ${it.value}" }}.")
        if ((bilanCatalogue?.echecs ?: 0) > 0) {
            AppLog.w(TAG, "Des lignes du catalogue partagé n'ont pas été appliquées : leurs fiches locales partent " +
                    "comme fiches personnelles (doublon possible de la base partagée).")
        }
        store.modifierEtat { it.copy(initialUploadDone = true, trackingEnabled = true, lastRevision = 0) }
        return synchroniser().let {
            it.copy(
                    conversions = it.conversions + (bilanCatalogue?.conversions?.size ?: 0),
                    catalogueVersion = it.catalogueVersion ?: bilanCatalogue?.version
            )
        }
    }

    private data class LectureSeule(val catalogue: Boolean, val groupe: Boolean)

    /**
     * Modifications locales de lignes partagées ou de groupe (lecture seule) : un aliment ou un
     * référentiel partagé modifié sera converti en fiche personnelle par l'application du catalogue
     * (forcée) ; toute autre est écartée (gardée dans SYNC_CONFLICTS) et la ligne sera remise dans
     * l'état du serveur.
     */
    private suspend fun classerModificationsEnLectureSeule(): LectureSeule {
        var catalogueForce = false
        var groupeForce = false
        for (m in store.attente(inclureBloquees = true)) {
            if (estDUnAncienEspace(m)) continue
            val racineTable = TablesSynchronisees.racineCatalogue(m.table) ?: continue
            val racine = CatalogueSync.racineDe(store, m.table, m.cle) ?: continue
            val meta = store.meta(racineTable.nom, CleSync.texte(listOf(racine.second))) ?: continue
            when (meta.portee) {
                TablesSynchronisees.PORTEE_PARTAGEE -> {
                    catalogueForce = true
                    if (racineTable.nom !in setOf("FOOD", "REFERENCE_EV")) ecarterLectureSeule(m)
                }
                TablesSynchronisees.PORTEE_GROUPE -> {
                    groupeForce = true
                    ecarterLectureSeule(m)
                }
            }
        }
        if (groupeForce) store.modifierEtat { it.copy(visibleFingerprint = null) }
        return LectureSeule(catalogueForce, groupeForce)
    }

    /**
     * Modification d'une ligne d'un espace quitté (ou rattachée à l'une d'elles, ou d'une fiche d'un
     * tel espace) : elle reste sur l'appareil et n'est jamais envoyée vers l'espace associé.
     * Retirée de la file (une ligne nouvelle reçoit la méta de son parent) ; true dans ce cas.
     */
    private suspend fun estDUnAncienEspace(m: ModificationLocale): Boolean {
        var table = m.table
        var cle = m.cle
        var origine: MetaLigne? = null
        for (niveau in 0..6) {
            val meta = store.meta(table, cle)
            if (meta != null) {
                if (TablesSynchronisees.estAncienne(meta.portee)) origine = meta
                break
            }
            val def = TablesSynchronisees.table(table) ?: break
            val lien = def.parent ?: break
            val ligne = store.lireLigne(table, cle) ?: break
            val id = (ligne[lien.colonne] as? JsonPrimitive)?.contentOrNull ?: break
            table = lien.table
            cle = CleSync.texte(listOf(id))
        }
        val ancienne = origine ?: return false
        store.appliquer {
            if (m.table != ancienne.table || m.cle != ancienne.cle) {
                if (meta(m.table, m.cle) == null && lire(m.table, m.cle) != null) {
                    ecrireMeta(MetaLigne(m.table, m.cle, ancienne.portee, workspaceId = ancienne.workspaceId))
                }
            }
            retirerAttente(m.table, m.cle)
        }
        return true
    }

    private suspend fun ecarterLectureSeule(m: ModificationLocale) {
        val ligne = store.lireLigne(m.table, m.cle)
        store.appliquer {
            noterConflit(m.table, m.cle, TypeConflit.LECTURE_SEULE, "server", ligne, m.suppression,
                    "Fiche en lecture seule : modification locale non envoyée.")
            retirerAttente(m.table, m.cle)
        }
    }

    // --- (1) Catalogue partagé ---------------------------------------------------------------

    /** Télécharge et applique l'instantané si sa version a changé ([forcer] : même version). */
    suspend fun mettreAJourCatalogue(initial: Boolean, forcer: Boolean): CatalogueSync.Bilan? {
        val distante = api.versionCatalogue() ?: return null
        val etat = store.lireEtat()
        val aJour = etat.catalogVersion == distante.version && etat.catalogSha256 == distante.sha256
        if (aJour && !forcer) return null
        val fichier = "$dossierTemporaire/vetnutri-catalogue-${genUUID()}.json".toPath()
        try {
            val etag = if (aJour && !forcer) "W/\"${distante.version}-${distante.sha256}\"" else null
            when (api.telechargerInstantane(fichier, etag)) {
                is TelechargementInstantane.Inchange -> return null
                is TelechargementInstantane.Telecharge -> Unit
            }
            return catalogue.appliquer(fichier, initial, distante.sha256).also {
                AppLog.i(TAG, "Catalogue partagé v${it.version} appliqué : ${it.lignes} ligne(s), ${it.conversions.size} " +
                        "conversion(s), ${it.supprimees} fiche(s) retirée(s), ${it.echecs} échec(s).")
            }
        } finally {
            try {
                FileSystem.SYSTEM.delete(fichier, mustExist = false)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("SyncEngine", "Fichier temporaire du catalogue non supprimé : ${e.message}")
            }
        }
    }

    // --- (2) Fiches de groupe ----------------------------------------------------------------

    /** Remplace la copie locale des fiches de groupe lisibles par l'espace (liste + empreinte). */
    suspend fun mettreAJourFichesDeGroupe(espace: String, forcer: Boolean) {
        val etat = store.lireEtat()
        val reponse = api.fichesVisibles(espace, if (forcer) null else etat.visibleFingerprint)
        if (reponse.unchanged) return
        val vues = HashMap<String, MutableSet<String>>()
        val echecs = store.appliquer {
            var echecs = 0
            for (c in reponse.changes) {
                val def = TablesSynchronisees.table(c.table) ?: continue
                try {
                    essayer {
                        if (def.catalogue && def.parent == null) {
                            val id = CatalogueSync.idRacine(def, c.row) ?: return@essayer
                            val existante = meta(c.table, CleSync.texte(listOf(id)))
                            // Fiche de l'espace ou partagée : jamais remplacée ; fiche d'un espace
                            // quitté visible par un groupe : reprise comme fiche de groupe.
                            if (existante != null && existante.portee != TablesSynchronisees.PORTEE_GROUPE &&
                                    !TablesSynchronisees.estAncienne(existante.portee)) return@essayer
                            vues.getOrPut(c.table) { HashSet() } += id
                            for (enfant in TablesSynchronisees.enfants(c.table)) supprimerOu(enfant.nom, enfant.parent!!.colonne, id)
                            DoublonsSync.resoudre(this, c.table, c.row)
                            val cle = ecrire(c.table, c.row)
                            ecrireMeta(MetaLigne(c.table, cle, TablesSynchronisees.PORTEE_GROUPE, c.rowVersion,
                                    c.server?.version, c.server?.deprecated, c.server?.remplacePar, null))
                        } else if (def.catalogue) {
                            val racine = TablesSynchronisees.racineCatalogue(c.table)!!
                            val id = CatalogueSync.idRacine(def, c.row) ?: return@essayer
                            if (id in vues[racine.nom].orEmpty()) {
                                DoublonsSync.resoudre(this, c.table, c.row)
                                ecrire(c.table, c.row)
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    echecs++
                    AppLog.w("SyncEngine", "Fiche de groupe non appliquée (${c.table}) : ${e.message}")
                }
            }
            echecs
        }
        // Fiches qui ne sont plus lisibles : supprimées sauf si une ligne locale les cite.
        for (table in TablesSynchronisees.famillesCatalogue.keys) {
            for (meta in store.metas(TablesSynchronisees.PORTEE_GROUPE, table)) {
                val id = CleSync.valeurs(meta.cle).first().toString()
                if (id in vues[table].orEmpty()) continue
                val citee = store.estCitee(table, id)
                store.appliquer {
                    if (citee) {
                        ecrireMeta(meta.copy(deprecated = true))
                    } else {
                        try {
                            supprimer(table, meta.cle)
                        } catch (e: Exception) {
                            e.rethrowIfCancellation()
                            AppLog.w("SyncEngine", "Fiche de groupe retirée gardée ($table) : ${e.message}")
                        }
                        supprimerMeta(table, meta.cle)
                    }
                }
            }
        }
        // Une ligne non appliquée : l'empreinte n'est pas retenue, la liste est relue au passage suivant.
        store.modifierEtat { it.copy(visibleFingerprint = if (echecs == 0) reponse.fingerprint else null) }
    }

    // --- (3) Envoi ---------------------------------------------------------------------------

    private class Preparee(val modification: ModificationLocale, val changement: ChangementEnvoye, val unite: String, val rang: Int)

    suspend fun envoyer(espace: String): BilanSync {
        var bilan = BilanSync()
        val reessais = HashMap<String, Pair<ModificationLocale, ErreurApi>>()
        refusParRole.clear()
        for (tour in 1..TOURS_MAX) {
            // Refus de rôle de ce passage : écartés à la fin, pas renvoyés aux tours suivants.
            val ecartees = refusParRole.mapTo(HashSet()) { it.first.modification.table to it.first.modification.cle }
            val preparees = preparer(store.attente().filter { (it.table to it.cle) !in ecartees })
            if (preparees.isEmpty()) break
            var progres = false
            for (lot in lots(preparees)) {
                val reponse = envoyerLot(espace, lot.map { it.changement })
                for (r in reponse.results) {
                    val p = lot.getOrNull(r.index) ?: continue
                    val issue = traiterResultat(espace, p, r, tour, reessais)
                    bilan = bilan.copy(
                            envoyees = bilan.envoyees + (if (issue == Issue.APPLIQUEE) 1 else 0),
                            conflits = bilan.conflits + (if (issue == Issue.CONFLIT) 1 else 0),
                            refusees = bilan.refusees + (if (issue == Issue.REFUSEE) 1 else 0),
                            nouvellesVersions = bilan.nouvellesVersions + (if (issue == Issue.NOUVELLE_VERSION) 1 else 0)
                    )
                    if (issue != Issue.A_REESSAYER) progres = true
                }
            }
            if (!progres) break
        }
        // Refus encore présents après les nouveaux essais : bloqués (pas de boucle d'un passage à l'autre).
        for ((m, erreur) in reessais.values) {
            AppLog.w(TAG, "Refus définitif de ce passage : ${m.table} ${m.cle} → ${erreur.code} : ${erreur.message}")
            if (store.bloquerSiInchangee(m, erreur.code, erreur.message.ifBlank { erreur.code })) {
                bilan = bilan.copy(refusees = bilan.refusees + 1)
            }
        }
        ecarterRefusParRole()
        return bilan
    }

    /** Modifications refusées faute de droit d'écriture (rôle « lecture ») pendant [envoyer]. */
    private val refusParRole = mutableListOf<Pair<Preparee, String>>()

    /**
     * Rôle sans droit d'écriture dans l'espace : la modification locale est écartée (gardée dans
     * SYNC_CONFLICTS) et la ligne remise dans son dernier état serveur ; une ligne que le serveur
     * n'a jamais eue est retirée de l'appareil. L'appareil ne garde pas une version que le
     * serveur n'a pas.
     */
    private suspend fun ecarterRefusParRole() {
        if (refusParRole.isEmpty()) return
        val liste = refusParRole.toList()
        refusParRole.clear()
        store.appliquer {
            for ((p, message) in liste) {
                val m = p.modification
                noterConflit(m.table, m.cle, TypeConflit.LECTURE_SEULE, "server", lire(m.table, m.cle), m.suppression,
                        "Rôle sans droit d'écriture dans cet espace : $message")
                retirerAttente(m.table, m.cle)
            }
            // Parents d'abord pour les remises en état, enfants d'abord pour les retraits.
            for ((p, _) in liste.sortedBy { it.first.rang }) {
                val m = p.modification
                val serveur = meta(m.table, m.cle)?.serverRowJson ?: continue
                try {
                    essayer { ecrire(m.table, Json.parseToJsonElement(serveur).jsonObject) }
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.w("SyncEngine", "Ligne non remise dans son état serveur (${m.table}) : ${e.message}")
                }
            }
            for ((p, _) in liste.sortedByDescending { it.first.rang }) {
                val m = p.modification
                if (meta(m.table, m.cle)?.serverRowJson != null) continue
                try {
                    essayer { supprimer(m.table, m.cle) }
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.w("SyncEngine", "Ligne refusée non retirée (${m.table}) : ${e.message}")
                }
            }
        }
        store.nettoyerAttenteOrpheline()
    }

    private enum class Issue { APPLIQUEE, CONFLIT, REFUSEE, A_REESSAYER, NOUVELLE_VERSION, ECARTEE }

    /** Prépare les modifications : ligne actuelle, version de base, unité d'envoi. */
    private suspend fun preparer(modifications: List<ModificationLocale>): List<Preparee> {
        val liste = mutableListOf<Preparee>()
        for (m in modifications) {
            val def = TablesSynchronisees.table(m.table)
            if (def == null) {
                store.retirerAttenteSiInchangee(m)
                continue
            }
            val meta = store.meta(m.table, m.cle)
            if (meta != null && meta.portee != TablesSynchronisees.PORTEE_ESPACE) {
                // Ligne partagée ou de groupe : jamais envoyée (traitée par classerModificationsEnLectureSeule).
                continue
            }
            if (estDUnAncienEspace(m)) continue
            val ligne = if (m.suppression) null else store.lireLigne(m.table, m.cle)
            val changement = when {
                ligne != null -> ChangementEnvoye(m.table, ligne, meta?.rowVersion)
                meta?.rowVersion != null -> ChangementEnvoye(m.table, ligneDeCle(def, m.cle), meta.rowVersion, deleted = true)
                else -> {
                    // Supprimée avant d'avoir été envoyée : rien à faire.
                    store.retirerAttenteSiInchangee(m)
                    continue
                }
            }
            val (unite, rang) = unite(def, m, ligne)
            liste += Preparee(m, changement, unite, rang)
        }
        return liste
    }

    private fun ligneDeCle(def: TableSync, cle: String): JsonObject {
        val valeurs = CleSync.valeurs(cle)
        return JsonObject(def.cle.mapIndexed { i, nom ->
            nom to when (val v = valeurs.getOrNull(i)) {
                null -> kotlinx.serialization.json.JsonNull
                is Long -> JsonPrimitive(v)
                is Double -> JsonPrimitive(v)
                else -> JsonPrimitive(v.toString())
            }
        }.toMap())
    }

    /**
     * Unité d'envoi : une consultation et ses variables, une ration et ses lignes, une fiche et
     * ses lignes enfants partent ensemble. Rang : fiches du catalogue d'abord (les rations les
     * citent), puis données de l'espace dans l'ordre topologique.
     */
    private fun unite(def: TableSync, m: ModificationLocale, ligne: JsonObject?): Pair<String, Int> {
        val parent = def.parent
        val porteur = if (def.memeUnite && parent != null) {
            val id = (ligne?.get(parent.colonne) as? JsonPrimitive)?.contentOrNull
                    ?: def.cle.indexOf(parent.colonne).takeIf { it >= 0 }?.let { CleSync.valeurs(m.cle)[it]?.toString() }
            if (id != null) parent.table to CleSync.texte(listOf(id)) else def.nom to m.cle
        } else def.nom to m.cle
        val table = TablesSynchronisees.requise(porteur.first)
        val rang = (if (table.catalogue) 0 else 100) + table.rang
        return "${porteur.first}|${porteur.second}" to rang
    }

    /** Lots d'au plus [TAILLE_LOT] modifications et [OCTETS_LOT] octets, sans couper une unité. */
    private fun lots(preparees: List<Preparee>): List<List<Preparee>> {
        val creations = preparees.filter { !it.changement.deleted }.sortedWith(compareBy({ it.rang }, { it.unite }))
        val suppressions = preparees.filter { it.changement.deleted }.sortedWith(compareBy({ -it.rang }, { it.unite }))
        val lots = mutableListOf<List<Preparee>>()
        var courant = mutableListOf<Preparee>()
        var octets = 0
        for (unite in (creations + suppressions).groupByOrdered { it.unite + "|" + it.changement.deleted }) {
            val taille = unite.sumOf { it.changement.row.toString().length + 64 }
            if (courant.isNotEmpty() && (courant.size + unite.size > TAILLE_LOT || octets + taille > OCTETS_LOT)) {
                lots += courant; courant = mutableListOf(); octets = 0
            }
            for (p in unite) {
                if (courant.size >= TAILLE_LOT) { lots += courant; courant = mutableListOf(); octets = 0 }
                courant += p
            }
            octets += taille
        }
        if (courant.isNotEmpty()) lots += courant
        return lots
    }

    private fun <T> List<T>.groupByOrdered(cle: (T) -> String): List<List<T>> {
        val groupes = LinkedHashMap<String, MutableList<T>>()
        for (e in this) groupes.getOrPut(cle(e)) { mutableListOf() } += e
        return groupes.values.toList()
    }

    /** Envoie un lot ; 503 : attend `Retry-After` puis renvoie le même lot ; 413 : le coupe en deux. */
    private suspend fun envoyerLot(espace: String, lot: List<ChangementEnvoye>): ReponseEnvoi {
        var essais = 0
        while (true) {
            try {
                return api.envoyer(espace, lot)
            } catch (e: ApiException) {
                if (e.status == 503 && essais < 2) {
                    essais++
                    delay(((e.retryAfterSeconds ?: 5).coerceIn(1, 60)) * 1000L)
                    continue
                }
                if (e.status == 413 && lot.size > 1) {
                    val moitie = lot.size / 2
                    val a = envoyerLot(espace, lot.subList(0, moitie))
                    val b = envoyerLot(espace, lot.subList(moitie, lot.size))
                    return ReponseEnvoi(b.revision, a.results + b.results.map { it.copy(index = it.index + moitie) })
                }
                throw e
            }
        }
    }

    private suspend fun traiterResultat(
            espace: String,
            p: Preparee,
            r: ResultatEnvoi,
            tour: Int,
            reessais: MutableMap<String, Pair<ModificationLocale, ErreurApi>>
    ): Issue {
        val m = p.modification
        val c = p.changement
        val code = r.error?.code.orEmpty()
        val message = r.error?.message?.ifBlank { null } ?: code
        if (r.status != "applied") {
            AppLog.w(TAG, "Envoi (tour $tour) ${m.table} ${m.cle} ${if (c.deleted) "suppression" else "écriture"} " +
                    "base=${c.baseRowVersion} → ${r.status} $code : $message")
        }
        return when (r.status) {
            "applied" -> {
                reessais.remove(m.table + "|" + m.cle)
                store.appliquer {
                    if (r.deleted || c.deleted) supprimerMeta(m.table, m.cle)
                    else ecrireMeta(MetaLigne(m.table, m.cle, TablesSynchronisees.PORTEE_ESPACE, r.rowVersion,
                            serverRowJson = c.row.toString()))
                }
                store.retirerAttenteSiInchangee(m)
                Issue.APPLIQUEE
            }
            "conflict" -> {
                val serveur = r.serverRow
                if (serveur == null) {
                    store.bloquer(m, "conflict", message); Issue.REFUSEE
                } else {
                    resoudreConflit(p, serveur); Issue.CONFLIT
                }
            }
            else -> when {
                code == "row_missing" -> {
                    // Ligne absente du serveur (restauré ?) : renvoyée comme création.
                    store.appliquer { supprimerMeta(m.table, m.cle) }
                    Issue.A_REESSAYER
                }
                code in CODES_A_REESSAYER && tour < TOURS_MAX -> {
                    reessais[m.table + "|" + m.cle] = m to (r.error ?: ErreurApi(code, message))
                    Issue.A_REESSAYER
                }
                code == "versioned_row_in_use" -> nouvelleVersion(espace, m, message)
                code == "insufficient_role" || r.status == "forbidden" -> {
                    reessais.remove(m.table + "|" + m.cle)
                    refusParRole += p to message
                    Issue.ECARTEE
                }
                r.status == "read_only" -> {
                    // Ligne devenue partagée (fiche publiée) : modification locale écartée.
                    val ligne = store.lireLigne(m.table, m.cle)
                    store.appliquer {
                        noterConflit(m.table, m.cle, TypeConflit.LECTURE_SEULE, "server", ligne, m.suppression, message)
                        retirerAttente(m.table, m.cle)
                    }
                    store.modifierEtat { it.copy(catalogForceReload = true) }
                    Issue.ECARTEE
                }
                else -> {
                    store.bloquer(m, code.ifBlank { r.status }, message)
                    Issue.REFUSEE
                }
            }
        }
    }

    private suspend fun resoudreConflit(p: Preparee, serveur: ChangementRecu) {
        val m = p.modification
        val c = p.changement
        val locale = if (c.deleted) null else c.row
        val metaServeur = MetaLigne(m.table, m.cle, TablesSynchronisees.PORTEE_ESPACE, serveur.rowVersion,
                serveur.server?.version, serveur.server?.deprecated, serveur.server?.remplacePar, serveur.row.toString())
        when {
            c.baseRowVersion == null && !c.deleted -> {
                // Jamais synchronisée et déjà sur le serveur : la version du serveur l'emporte.
                store.appliquer {
                    noterConflit(m.table, m.cle, TypeConflit.ENVOI_INITIAL, "server", locale, false, null)
                    appliquerRecue(this, serveur, metaServeur)
                    retirerAttente(m.table, m.cle)
                }
            }
            c.deleted -> {
                // Supprimée ici, modifiée sur le serveur : la modification l'emporte.
                store.appliquer {
                    noterConflit(m.table, m.cle, TypeConflit.SUPPRESSION, "server", null, true, null)
                    appliquerRecue(this, serveur, metaServeur)
                    retirerAttente(m.table, m.cle)
                }
            }
            serveur.deleted -> {
                // Modifiée ici, supprimée sur le serveur : restaurée avec ses lignes enfants.
                val descendants = descendantsLocaux(m.table, m.cle)
                store.appliquer {
                    noterConflit(m.table, m.cle, TypeConflit.SUPPRESSION, "local", serveur.row, true, null)
                    ecrireMeta(metaServeur)
                    val maintenant = TimeStamp()
                    for ((table, cle) in descendants) {
                        if (attente(table, cle) == null) marquerAttente(table, cle, OperationSync.UPSERT, maintenant)
                    }
                }
            }
            else -> {
                val dateServeur = DatesSync.millisecondes(serveur.updatedAt) ?: 0L
                if (m.changedAt >= dateServeur) {
                    store.appliquer {
                        noterConflit(m.table, m.cle, TypeConflit.MODIFICATION, "local", serveur.row, false, null)
                        ecrireMeta(metaServeur)
                    }
                } else {
                    store.appliquer {
                        noterConflit(m.table, m.cle, TypeConflit.MODIFICATION, "server", locale, false, null)
                        appliquerRecue(this, serveur, metaServeur)
                        retirerAttente(m.table, m.cle)
                    }
                }
            }
        }
    }

    /** Lignes locales rattachées à la ligne (liens d'appartenance, récursivement). */
    private suspend fun descendantsLocaux(table: String, cle: String): List<Pair<String, String>> {
        val resultat = mutableListOf<Pair<String, String>>()
        val ligne = store.lireLigne(table, cle) ?: return resultat
        val def = TablesSynchronisees.requise(table)
        if (def.cle.size != 1) return resultat
        val id = (ligne[def.cle.single()] as? JsonPrimitive)?.contentOrNull ?: return resultat
        for (enfant in TablesSynchronisees.enfants(table)) {
            for (l in store.lireEnfants(enfant.nom, enfant.parent!!.colonne, id)) {
                val cleEnfant = cleDeLigne(enfant, l)
                resultat += enfant.nom to cleEnfant
                resultat += descendantsLocaux(enfant.nom, cleEnfant)
            }
        }
        return resultat
    }

    /**
     * Fiche personnelle versionnée citée : nouvelle version créée par le serveur avec le contenu
     * local, fiche d'origine remise dans son dernier état serveur.
     */
    private suspend fun nouvelleVersion(espace: String, m: ModificationLocale, message: String): Issue {
        val racine = CatalogueSync.racineDe(store, m.table, m.cle)
                ?: return Issue.REFUSEE.also { store.bloquer(m, "versioned_row_in_use", message) }
        val (table, id) = racine
        val famille = CatalogueSync.lireFamille(store, table, id)
                ?: return Issue.REFUSEE.also { store.bloquer(m, "versioned_row_in_use", message) }
        val contenu = buildJsonObject {
            put("table", table)
            put("rowId", id)
            put("rows", JsonObject(famille.mapValues { JsonArray(it.value) }))
        }
        val reponse = try {
            api.nouvelleVersion(espace, table, id, contenu)
        } catch (e: ApiException) {
            if (e.authentificationRequise || e.status >= 500) throw e
            store.bloquer(m, e.code, e.message ?: message)
            return Issue.REFUSEE
        }
        val enAttente = store.attente(inclureBloquees = true).filter { CatalogueSync.racineDe(store, it.table, it.cle) == racine }
        store.appliquer {
            for (a in enAttente) {
                val serveur = meta(a.table, a.cle)?.serverRowJson?.let { Json.parseToJsonElement(it).jsonObject }
                try {
                    if (serveur != null) ecrire(a.table, serveur) else supprimer(a.table, a.cle)
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.w("SyncEngine", "Restauration de ${a.table} impossible : ${e.message}")
                }
                retirerAttente(a.table, a.cle)
            }
            noterConflit(table, CleSync.texte(listOf(id)), TypeConflit.NOUVELLE_VERSION, "server", famille[table]?.firstOrNull(),
                    false, reponse.id)
        }
        return Issue.NOUVELLE_VERSION
    }

    // --- (4) Réception -----------------------------------------------------------------------

    /** Lignes remises en attente pendant la réception : un second envoi suit dans le même passage. */
    private var aRenvoyer = false

    /**
     * Réception paginée depuis la dernière révision. Retourne le nombre de lignes appliquées.
     *
     * Une ligne qui ne peut pas être appliquée (parent reçu plus loin : le serveur trie par dernière
     * révision, un parent modifié après la création de ses enfants arrive après eux ; contrainte
     * locale) n'est jamais perdue : elle est gardée dans SYNC_INBOX et réessayée après chaque page
     * et à chaque passage, la révision peut donc avancer.
     */
    suspend fun recevoir(espace: String): Int {
        var total = 0
        var reinitialisation: MutableSet<String>? = null
        aRenvoyer = false
        while (true) {
            val depuis = store.lireEtat().lastRevision
            val page = try {
                api.recevoir(espace, depuis, TAILLE_PAGE)
            } catch (e: ApiException) {
                if (e.status == 409 && e.code == "sync_reset_required" && reinitialisation == null) {
                    AppLog.w("SyncEngine", "Révision inconnue du serveur : réception complète.")
                    reinitialisation = HashSet()
                    store.modifierEtat { it.copy(lastRevision = 0) }
                    continue
                }
                throw e
            }
            val restauration = reinitialisation != null
            total += store.appliquer {
                var appliquees = 0
                for (c in page.changes) {
                    val def = TablesSynchronisees.table(c.table) ?: continue
                    val cle = cleDeLigne(def, c.row)
                    reinitialisation?.add(c.table + "|" + cle)
                    if (appliquerOuGarder(this, c, cle, restauration)) appliquees++
                }
                appliquees + reprendreEnInstance(this, restauration)
            }
            store.modifierEtat { it.copy(lastRevision = page.nextSince) }
            if (!page.hasMore) break
        }
        reinitialisation?.let { vues -> renvoyerLignesInconnues(vues) }
        val restantes = store.compterRecuesEnInstance()
        if (restantes > 0) AppLog.w("SyncEngine", "$restantes ligne(s) reçue(s) en attente d'application.")
        return total
    }

    /** Applique une ligne reçue, ou la garde dans SYNC_INBOX si elle échoue. True si appliquée. */
    private suspend fun appliquerOuGarder(e: EcritureLocale, c: ChangementRecu, cle: String, restauration: Boolean): Boolean =
            try {
                val appliquee = e.essayer { appliquerChangement(this, c, cle, restauration) }
                // Appliquée, ou rendue inutile (écho, modification locale en attente) : une version
                // plus ancienne gardée en instance n'a plus lieu d'être.
                e.retirerInstance(c.table, cle)
                appliquee
            } catch (ex: Exception) {
                ex.rethrowIfCancellation()
                AppLog.w(TAG, "Ligne reçue gardée pour plus tard (${c.table} $cle, révision ${c.revision}) : ${ex.message}")
                e.mettreEnInstance(c.table, cle, Json.encodeToString(ChangementRecu.serializer(), c), c.revision,
                        ex.message ?: ex::class.simpleName)
                false
            }

    /** Réessaie les lignes reçues gardées, jusqu'à ce que plus aucune ne passe. Retourne le nombre appliqué. */
    private suspend fun reprendreEnInstance(e: EcritureLocale, restauration: Boolean): Int {
        var total = 0
        while (true) {
            val enInstance = e.enInstance().mapNotNull { r ->
                val c = try {
                    Json.decodeFromString(ChangementRecu.serializer(), r.changeJson)
                } catch (ex: IllegalArgumentException) {
                    AppLog.w("SyncEngine", "Ligne gardée illisible (${r.table}) : ${ex.message}")
                    e.retirerInstance(r.table, r.cle)
                    return@mapNotNull null
                }
                val rang = TablesSynchronisees.table(c.table)?.rang ?: 0
                Triple(r, c, if (c.deleted) 1000 - rang else rang)
            }.sortedWith(compareBy({ it.third }, { it.first.revision ?: 0L }))
            if (enInstance.isEmpty()) return total
            var progres = false
            for ((r, c, _) in enInstance) {
                try {
                    if (e.essayer { appliquerChangement(this, c, r.cle, restauration) }) total++
                    e.retirerInstance(r.table, r.cle)
                    progres = true
                } catch (ex: Exception) {
                    ex.rethrowIfCancellation()
                    AppLog.d("SyncEngine", "Ligne gardée toujours non applicable (${r.table}) : ${ex.message}")
                }
            }
            if (!progres) return total
        }
    }

    /**
     * Après une réception complète forcée (serveur restauré) : les lignes que l'appareil croyait
     * sur le serveur mais qu'il n'a pas reçues sont renvoyées comme créations.
     */
    private suspend fun renvoyerLignesInconnues(vues: Set<String>) {
        val maintenant = TimeStamp()
        for (table in TablesSynchronisees.tables) {
            val manquantes = store.metas(TablesSynchronisees.PORTEE_ESPACE, table.nom).filter { (table.nom + "|" + it.cle) !in vues }
            if (manquantes.isEmpty()) continue
            store.appliquer {
                for (meta in manquantes) {
                    supprimerMeta(meta.table, meta.cle)
                    if (lire(meta.table, meta.cle) != null) marquerAttente(meta.table, meta.cle, OperationSync.UPSERT, maintenant)
                }
            }
            aRenvoyer = true
        }
    }

    /**
     * Applique une ligne reçue (dans un point de reprise : une exception annule ses écritures).
     * Retourne true si elle a été écrite.
     *
     * [restauration] : réception complète après un 409 (serveur restauré d'une sauvegarde) ; une
     * version reçue plus ancienne que celle que l'appareil connaît ne remplace pas la ligne locale,
     * qui est renvoyée avec la version restaurée comme base.
     */
    private suspend fun appliquerChangement(e: EcritureLocale, c: ChangementRecu, cle: String, restauration: Boolean): Boolean {
        val def = TablesSynchronisees.table(c.table) ?: return false
        val meta = MetaLigne(c.table, cle, TablesSynchronisees.PORTEE_ESPACE, c.rowVersion,
                c.server?.version, c.server?.deprecated, c.server?.remplacePar, c.row.toString())
        val enAttente = e.attente(c.table, cle)
        val connue = e.meta(c.table, cle)
        if (enAttente != null && enAttente.blockedCode == null && connue?.rowVersion != null && connue.rowVersion == c.rowVersion) {
            return false // déjà pris en compte (conflit résolu à l'envoi)
        }
        if (enAttente != null && c.deleted && e.lire(c.table, cle) != null) {
            // Supprimée sur le serveur, modifiée ici (même refusée) : la modification l'emporte.
            garderContreSuppression(e, c, cle, meta, "Supprimée sur le serveur pendant une modification locale.")
            return false
        }
        if (enAttente != null && enAttente.blockedCode != null) {
            // Modification locale refusée par le serveur : la version reçue la remplace (gardée).
            e.noterConflit(c.table, cle, TypeConflit.MODIFICATION, "server", e.lire(c.table, cle),
                    enAttente.suppression, enAttente.blockedMessage)
            e.retirerAttente(c.table, cle)
        } else if (enAttente == null) {
            val versionConnue = connue?.rowVersion
            if (!c.deleted && c.movedToShared == null && versionConnue != null && versionConnue == c.rowVersion) {
                // Écho d'une ligne envoyée par cet appareil : déjà dans cet état (après une
                // restauration du serveur, seulement si le contenu est bien le même).
                if (!restauration || memeContenu(c.table, connue.serverRowJson, c.row)) return false
            }
            if (restauration && versionConnue != null) {
                val locale = e.lire(c.table, cle)
                val versionRecue = c.rowVersion
                if (locale != null && versionRecue != null && versionRecue < versionConnue) {
                    // Serveur revenu à une version antérieure : la version de l'appareil, plus
                    // récente, est gardée et renvoyée (base : la version restaurée).
                    e.noterConflit(c.table, cle, TypeConflit.MODIFICATION, "local", if (c.deleted) null else c.row, c.deleted,
                            "Serveur restauré d'une sauvegarde : la version plus récente de l'appareil est renvoyée.")
                    e.ecrireMeta(meta)
                    e.marquerAttente(c.table, cle, OperationSync.UPSERT, TimeStamp())
                    aRenvoyer = true
                    return false
                }
                if (locale != null && (c.deleted || !ComparaisonLignes.egales(c.table, locale, c.row))) {
                    e.noterConflit(c.table, cle, TypeConflit.MODIFICATION, "server", locale, false,
                            "Serveur restauré d'une sauvegarde : version du serveur gardée.")
                }
            }
        } else {
            // Modification locale pas encore envoyée : elle n'est pas écrasée ; elle repartira avec
            // la version du serveur comme base (la plus récente l'emportera à l'envoi).
            e.noterConflit(c.table, cle, TypeConflit.MODIFICATION,
                    "local", c.row, c.deleted, "Reçue pendant une modification locale en attente.")
            e.ecrireMeta(meta)
            return false
        }
        if (c.deleted && e.lire(c.table, cle) != null) {
            // Lignes rattachées modifiées ici (consultation, ligne de ration…) ou fiche encore citée
            // par une ligne de l'appareil : la suppression ne les efface pas (cascade locale).
            val descendants = descendantsLocaux(e, c.table, cle)
            val modifies = descendants.filter { (t, k) -> e.attente(t, k) != null }
            val citee = def.catalogue && def.parent == null &&
                    CleSync.valeurs(cle).singleOrNull()?.let { e.estCitee(c.table, it.toString()) } == true
            if (modifies.isNotEmpty() || citee) {
                garderContreSuppression(e, c, cle, meta,
                        if (citee) "Supprimée sur le serveur mais citée par une ligne de cet appareil : remise sur le serveur."
                        else "Supprimée sur le serveur alors que des lignes rattachées ont été modifiées ici : remise sur le serveur.",
                        descendants)
                return false
            }
        }
        if (!c.deleted) DoublonsSync.resoudre(e, c.table, c.row)
        appliquerRecue(e, c, meta)
        return true
    }

    /**
     * La modification l'emporte sur la suppression : la ligne (et ses lignes rattachées) reste sur
     * l'appareil et repart vers le serveur, base = la version supprimée (le serveur la restaure).
     */
    private suspend fun garderContreSuppression(
            e: EcritureLocale,
            c: ChangementRecu,
            cle: String,
            meta: MetaLigne,
            detail: String,
            descendants: List<Pair<String, String>>? = null
    ) {
        val rattachees = descendants ?: descendantsLocaux(e, c.table, cle)
        e.noterConflit(c.table, cle, TypeConflit.SUPPRESSION, "local", null, true, detail)
        e.ecrireMeta(meta)
        val maintenant = TimeStamp()
        val propre = e.attente(c.table, cle)
        e.marquerAttente(c.table, cle, OperationSync.UPSERT, propre?.changedAt ?: maintenant)
        for ((table, k) in rattachees) {
            val a = e.attente(table, k)
            if (a == null || a.blockedCode != null) e.marquerAttente(table, k, OperationSync.UPSERT, a?.changedAt ?: maintenant)
        }
        aRenvoyer = true
    }

    /** Contenus égaux (texte JSON de la dernière version reçue contre une ligne). */
    private fun memeContenu(table: String, texte: String?, ligne: JsonObject): Boolean {
        texte ?: return false
        return try {
            ComparaisonLignes.egales(table, Json.parseToJsonElement(texte).jsonObject, ligne)
        } catch (ex: IllegalArgumentException) {
            AppLog.d("SyncEngine", "Version connue illisible ($table) : ${ex.message}")
            false
        }
    }

    /** Lignes locales rattachées à la ligne (liens d'appartenance, récursivement), dans la transaction. */
    private suspend fun descendantsLocaux(e: EcritureLocale, table: String, cle: String): List<Pair<String, String>> {
        val resultat = mutableListOf<Pair<String, String>>()
        val ligne = e.lire(table, cle) ?: return resultat
        val def = TablesSynchronisees.requise(table)
        if (def.cle.size != 1) return resultat
        val id = (ligne[def.cle.single()] as? JsonPrimitive)?.contentOrNull ?: return resultat
        for (enfant in TablesSynchronisees.enfants(table)) {
            for (l in e.lireEnfants(enfant.nom, enfant.parent!!.colonne, id)) {
                val cleEnfant = cleDeLigne(enfant, l)
                resultat += enfant.nom to cleEnfant
                resultat += descendantsLocaux(e, enfant.nom, cleEnfant)
            }
        }
        return resultat
    }

    /** Écrit (ou supprime) une ligne du serveur dans la base locale et met sa méta à jour. */
    private suspend fun appliquerRecue(e: EcritureLocale, c: ChangementRecu, meta: MetaLigne) {
        if (c.deleted) {
            e.supprimer(c.table, meta.cle)
            e.supprimerMeta(c.table, meta.cle)
            return
        }
        e.ecrire(c.table, c.row)
        val def = TablesSynchronisees.requise(c.table)
        if (c.movedToShared != null) {
            // Fiche passée dans la base partagée : lecture seule, retrouvée dans l'instantané.
            if (def.catalogue && def.parent == null) {
                e.ecrireMeta(meta.copy(portee = TablesSynchronisees.PORTEE_PARTAGEE, rowVersion = null, serverRowJson = null))
            } else {
                e.supprimerMeta(c.table, meta.cle)
            }
            return
        }
        e.ecrireMeta(meta)
    }

    companion object {
        private const val TAG = "SyncEngine"
        const val TAILLE_LOT = 500
        const val OCTETS_LOT = 4 * 1024 * 1024
        const val TAILLE_PAGE = 500
        const val TOURS_MAX = 4

        /** Refus qu'un autre envoi du même passage peut lever (parent ou fiche citée envoyés plus tard). */
        val CODES_A_REESSAYER = setOf("parent_missing", "reference_missing", "still_referenced", "unique_violation")

        /** Clé d'identité (texte JSON) d'une ligne au format de l'API. */
        fun cleDeLigne(def: TableSync, ligne: JsonObject): String = CleSync.texte(def.cle.map { nom ->
            val p = ligne[nom] as? JsonPrimitive
            when {
                p == null || p is kotlinx.serialization.json.JsonNull -> null
                p.isString -> p.content
                else -> p.content.toLongOrNull() ?: p.content.toDoubleOrNull()?.toLong() ?: p.content
            }
        })
    }
}

/**
 * Contraintes d'unicité locales (index uniques autres que la clé, mêmes qu'au serveur :
 * ALIMENTS(refAlimUnif, refRation), ALIMENTS_RECETTES(refAlimUnif, refRecipe),
 * CONSULTATION_KEYWORDS(label)…) : avant d'écrire une ligne reçue, une ligne locale d'une autre clé
 * qui a la même valeur unique est retirée. Si elle avait une modification en attente, elle est
 * gardée dans SYNC_CONFLICTS (type [TypeConflit.DOUBLON]) ; si le serveur la connaissait, sa
 * suppression part au prochain envoi. Sans cela l'écriture échouerait et les deux appareils
 * divergeraient.
 */
internal object DoublonsSync {
    suspend fun resoudre(e: EcritureLocale, table: String, ligne: JsonObject) {
        for (autre in e.doublons(table, ligne)) {
            val attente = e.attente(table, autre)
            val meta = e.meta(table, autre)
            if (attente != null) {
                e.noterConflit(table, autre, TypeConflit.DOUBLON, "server", e.lire(table, autre), attente.suppression,
                        "Même valeur unique qu'une ligne reçue du serveur : la version du serveur est gardée.")
            }
            e.supprimer(table, autre)
            e.retirerAttente(table, autre)
            if (attente != null && meta?.portee == TablesSynchronisees.PORTEE_ESPACE && meta.rowVersion != null) {
                e.marquerAttente(table, autre, OperationSync.DELETE, TimeStamp())
            } else if (meta?.portee == TablesSynchronisees.PORTEE_ESPACE) {
                e.supprimerMeta(table, autre)
            }
        }
    }
}
