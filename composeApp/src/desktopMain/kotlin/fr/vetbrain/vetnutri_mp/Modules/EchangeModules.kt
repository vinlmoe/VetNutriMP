package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.getDatabasePath
import fr.vetbrain.vetnutri_mp.DataBase.restreindreAuCompte
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Animal et consultation d'un document Word ou PowerPoint, sous le [code] que portent ses valeurs. [consultation] vide : la dernière. */
internal data class DossierDocument(val code: String, val animal: String, val consultation: String, val libelle: String)

/** Ce qu'un document sait recevoir. */
internal enum class Genre(val cle: String) {
    VALEUR("valeur"), FIGURE("figure"), TABLEAU("tableau");

    companion object {
        fun lire(cle: String): Genre? = entries.firstOrNull { it.cle == cle }
    }
}

/** Valeur, figure ou tableau inséré dans un document. */
internal data class ElementDocument(val code: String, val genre: Genre, val nom: String)

internal enum class ModeChoix { LIBRE, WORD, POWERPOINT, ANIMAL }

/** Ce que l'utilisateur a choisi dans la fenêtre. */
internal sealed interface Choix {
    data class Element(val animal: String, val consultation: String, val genre: Genre, val nom: String, val largeur: Double = 0.0) : Choix
    data class Groupes(val genre: Genre, val nom: String, val largeur: Double = 0.0) : Choix

    /** Le code [remplace] du document parlera désormais de cet animal. */
    data class Animal(val animal: String, val consultation: String, val remplace: String) : Choix
}

/** Fenêtre à montrer ; [reponse] reçoit le choix, null si l'utilisateur renonce. [ration] et [onglet] : ce qu'elle montre d'abord. */
internal class DemandeChoix(
    val mode: ModeChoix, val animal: String? = null, val consultation: String? = null, val documents: List<DossierDocument> = emptyList(),
    val ration: String? = null, val onglet: OngletChoix = OngletChoix.FIGURE
) {
    val reponse = CompletableDeferred<Choix?>()
}

/** Demande d'une macro : lignes « nom=colonnes », colonnes séparées par une tabulation. */
internal class DemandeOffice(texte: String) {
    private val lignes = texte.lines().filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=').split('\t') }
    private fun colonnes(nom: String, n: Int) = lignes.filter { it.first == nom }.map { (_, c) -> List(n) { c.getOrElse(it) { "" } } }

    val module: String = colonnes("module", 1).firstOrNull()?.single().orEmpty()
    val action: String = colonnes("action", 1).firstOrNull()?.single().orEmpty()
    val courant: String = colonnes("courant", 1).firstOrNull()?.single().orEmpty()
    val documents = colonnes("dossier", 4).map { (code, animal, consultation, libelle) -> DossierDocument(code, animal, consultation, libelle) }
    val elements = colonnes("element", 3)
        .mapNotNull { (code, genre, nom) -> Genre.lire(genre)?.let { ElementDocument(code, it, nom) } }.distinct()
}

/**
 * Lien entre le logiciel ouvert et les documents. Les macros et vetnutri.sty déposent un fichier de demande, le
 * logiciel répond à côté : ni port réseau, ni programme à lancer. [dossier] n'est lisible que du compte de l'ordinateur.
 */
internal class LienDocuments(private val dossier: File, private val base: () -> AppDatabase) {
    val comparaisons = Comparaisons(File(dossier, "comparaisons.json"))
    val latex = DocumentsLatex(File(dossier, "documents-latex.json"))

    private val _fenetre = MutableStateFlow<DemandeChoix?>(null)

    /** Fenêtre de choix à montrer. */
    val fenetre: StateFlow<DemandeChoix?> = _fenetre.asStateFlow()

    private val uneFenetre = Mutex()
    private val lecture = Mutex()
    private val enCours: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var source: Triple<AppDatabase, String, SourceModules>? = null

    /** Base relue seulement si elle a changé : un document fait souvent plusieurs demandes de suite. */
    private suspend fun source(): SourceModules {
        val b = base()
        val neuve = SourceModules(b)
        val etat = neuve.etat() ?: return neuve
        source?.let { (deja, avant, s) -> if (deja === b && avant == etat) return s }
        return neuve.also { source = Triple(b, etat, it) }
    }

    fun nouvelleSource(): SourceModules = SourceModules(base())

    /** Montre la fenêtre et attend le choix. Une demande d'un document remplace la fenêtre ouverte depuis Paramètres. */
    suspend fun choisir(demande: DemandeChoix): Choix? {
        _fenetre.value?.takeIf { it.mode == ModeChoix.LIBRE }?.reponse?.complete(null)
        return uneFenetre.withLock {
            _fenetre.value = demande
            try {
                demande.reponse.await()
            } finally {
                _fenetre.value = null
            }
        }
    }

    // ---- Surveillance ---------------------------------------------------------------------------------------

    /** Répond aux demandes jusqu'à l'annulation de la coroutine. */
    suspend fun surveiller(): Unit = withContext(AppDispatchers.IO) {
        try {
            dossier.mkdirs()
            restreindreAuCompte(dossier)
            // Une macro lance le logiciel par cette adresse quand il est fermé
            System.getProperty("jpackage.app-path")?.let { File(dossier, PROGRAMME).writeText(coder(it)) }
            File(dossier, OUVERT).writeText("oui")
        } catch (e: IOException) {
            AppLog.w("Modules", "Dossier d'échange indisponible : ${e.message}")
            return@withContext
        }
        try {
            coroutineScope {
                var tour = 0
                var rapides = 0
                while (true) {
                    if (tour % MENAGE == 0) retirerAnciens()
                    releverOffice(this)
                    val latexEnAttente = latex.demandes(relister = tour % 10 == 0)
                    latexEnAttente.forEach { fichier -> releverLatex(fichier) }
                    tour++
                    // Une compilation fait ses demandes l'une après l'autre : la suivante arrive aussitôt
                    if (latexEnAttente.isNotEmpty()) rapides = 50 else if (rapides > 0) rapides--
                    delay(if (rapides > 0) 20 else PERIODE)
                }
            }
        } finally {
            File(dossier, OUVERT).delete()
        }
    }

    private fun releverOffice(scope: CoroutineScope) {
        dossier.listFiles { f -> f.name.endsWith(DEMANDE) }?.forEach { f ->
            val numero = f.name.removeSuffix(DEMANDE)
            val recu = File(dossier, "$numero$RECU")
            // Renommer vaut accusé de réception, et un seul logiciel ouvert y réussit
            try {
                Files.move(f.toPath(), recu.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: IOException) {
                AppLog.d("Modules", "Demande déjà prise : ${e.message}")
                return@forEach
            }
            enCours += numero
            scope.launch { repondreOffice(numero, recu) }
        }
    }

    /** Fichiers d'échange oubliés (document fermé pendant une demande) : ils contiennent des données de consultations. */
    private fun retirerAnciens() {
        val maintenant = System.currentTimeMillis()
        dossier.listFiles { f -> ECHANGE.matches(f.name) }?.forEach { f ->
            val age = maintenant - f.lastModified()
            if (f.name.substringBefore('-').substringBefore('.') !in enCours && age > if (f.name.endsWith(DEMANDE)) 120_000 else 900_000) f.delete()
        }
    }

    // ---- Word et PowerPoint ---------------------------------------------------------------------------------

    private suspend fun repondreOffice(numero: String, recu: File) {
        var reponse = listOf(ANNULE)
        try {
            val demande = DemandeOffice(decoder(recu.readText()))
            reponse = coroutineScope {
                val travail = async { traiter(demande, numero) }
                val abandon = async { while (!File(dossier, "$numero$ABANDON").exists()) delay(PERIODE) }
                select {
                    travail.onAwait { it }
                    abandon.onAwait { null }
                }.also { travail.cancel(); abandon.cancel() }
            }?.let { listOf("OK") + it } ?: listOf(ANNULE)
        } catch (e: ErreurModule) {
            reponse = listOf(ERREUR, e.message.orEmpty())
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Modules", "Demande d'un document : ${e.message}", e)
            reponse = listOf(ERREUR, translate("documents.erreur.interne"))
        } finally {
            // Aussi quand le logiciel se ferme : le document n'attend pas pour rien
            deposer(File(dossier, "$numero$REPONSE"), coder(reponse.joinToString("\n")))
            enCours -= numero
        }
    }

    private suspend fun traiter(d: DemandeOffice, numero: String): List<String>? = when (d.action) {
        "choisir" -> inserer(d, numero)
        "animal" -> changerAnimal(d, numero)
        "actualiser" -> lecture.withLock { actualiser(d.documents, d.elements, numero) }
        else -> throw ErreurModule(translate("documents.erreur.demandeInconnue"))
    }

    private suspend fun inserer(d: DemandeOffice, numero: String): List<String>? {
        val courant = d.documents.firstOrNull { it.code == d.courant }
        val mode = if (d.module == "powerpoint") ModeChoix.POWERPOINT else ModeChoix.WORD
        val choix = choisir(DemandeChoix(mode, courant?.animal, courant?.consultation, d.documents)) ?: return null
        return lecture.withLock {
            val source = source()
            when (choix) {
                is Choix.Groupes -> listOf(groupes(source, choix.genre, choix.nom, numero, 1, nombreBrut(choix.largeur)))
                is Choix.Element -> {
                    val x = source.dossier(choix.animal, choix.consultation)
                    // Un code par animal et consultation du document, tiré au hasard : une valeur copiée dans un autre document n'y est pas reconnue
                    val code = d.documents.firstOrNull { it.animal == choix.animal && it.consultation == choix.consultation }?.code
                        ?: generateSequence { nouveauCode() }.first { neuf -> d.documents.none { it.code == neuf } }
                    listOf(ligne("courant", code), ligne("dossier", code, choix.animal, choix.consultation, libelle(x, choix.consultation.isEmpty()))) +
                        when (choix.genre) {
                            Genre.VALEUR -> valeur(x.valeurs(), code, choix.nom).first()
                            Genre.FIGURE -> figure(source, x, code, choix.nom, numero, 1, nombreBrut(choix.largeur)).first()
                            Genre.TABLEAU -> tableau(x, code, choix.nom).first()
                        }
                }
                is Choix.Animal -> null
            }
        }
    }

    private suspend fun changerAnimal(d: DemandeOffice, numero: String): List<String>? {
        if (d.documents.isEmpty()) throw ErreurModule(translate("documents.erreur.sansAnimal"))
        val courant = d.documents.firstOrNull { it.code == d.courant } ?: d.documents.first()
        val choix = choisir(DemandeChoix(ModeChoix.ANIMAL, courant.animal, courant.consultation, listOf(courant) + (d.documents - courant)))
        if (choix !is Choix.Animal) return null
        val documents = d.documents.map { if (it.code == choix.remplace) it.copy(animal = choix.animal, consultation = choix.consultation) else it }
        return listOf(ligne("courant", choix.remplace)) + lecture.withLock { actualiser(documents, d.elements, numero) }
    }

    /** Valeurs, figures et tableaux du document, relus dans la base. */
    private suspend fun actualiser(documents: List<DossierDocument>, elements: List<ElementDocument>, numero: String): List<String> {
        val source = source()
        var images = 0
        return elements.groupBy { it.code }.flatMap { (code, siens) ->
            if (code.equals(GROUPES, ignoreCase = true)) return@flatMap siens.map {
                try {
                    groupes(source, it.genre, it.nom, numero, ++images, "")
                } catch (e: ErreurModule) {
                    AppLog.d("Modules", "Comparaison : ${e.message}")
                    ligne("perdu", code, translate("documents.office.comparaison", it.nom.split('.').getOrElse(1) { "" }))
                }
            }
            val document = documents.firstOrNull { it.code == code } ?: return@flatMap siens.map { ligne("inconnu", code, it.nom) }
            val x = try {
                source.dossier(document.animal, document.consultation)
            } catch (e: ErreurModule) {
                AppLog.d("Modules", "Consultation : ${e.message}")
                return@flatMap listOf(ligne("perdu", code, document.libelle))
            }
            val valeurs = x.valeurs()
            listOf(ligne("dossier", code, document.animal, document.consultation, libelle(x, document.consultation.isEmpty()))) + siens.flatMap { e ->
                when (e.genre) {
                    Genre.VALEUR -> valeur(valeurs, code, e.nom)
                    Genre.FIGURE -> figure(source, x, code, e.nom, numero, ++images, "")
                    Genre.TABLEAU -> tableau(x, code, e.nom)
                }
            }
        }
    }

    /** Ligne de la valeur, puis celle qui la dit absente. */
    private fun valeur(valeurs: List<ValeurModule>, code: String, nom: String): List<String> {
        val v = valeurs.nommee(nom)
        val description = v?.description ?: nom
        return listOfNotNull(ligne("valeur", code, nom, description, v?.texte ?: ABSENT), if (v?.texte == null) ligne("absent", code, description) else null)
    }

    /** Ligne de la figure, puis celle qui la dit absente. */
    private suspend fun figure(source: SourceModules, x: DossierConsultation, code: String, nom: String, numero: String, rang: Int, largeur: String): List<String> {
        val f = try {
            x.figure(nom) { source.historique(x) }
        } catch (e: ErreurModule) {
            AppLog.d("Modules", "Figure : ${e.message}")
            null
        }
        val description = f?.description ?: listOf(NomFigure.entries.firstOrNull { it.cle == NomElement.lire(nom)?.nom }?.libelle ?: nom, x.animal.nom).joinToString(", ")
        return listOfNotNull(
            ligne("figure", code, nom, description, image(f ?: figureVide(), numero, rang), largeur), if (f == null) ligne("absent", code, description) else null
        )
    }

    /** Ligne du tableau, puis celle qui le dit absent. */
    private suspend fun tableau(x: DossierConsultation, code: String, nom: String): List<String> {
        val t = try {
            x.tableau(nom)
        } catch (e: ErreurModule) {
            AppLog.d("Modules", "Tableau : ${e.message}")
            null
        }
        val description = t?.titre ?: listOf(NomTableau.entries.firstOrNull { it.cle == NomElement.lire(nom)?.nom }?.libelle ?: nom, x.animal.nom).joinToString(", ")
        return listOfNotNull(ligneTableau(code, nom, description, t), if (t == null) ligne("absent", code, description) else null)
    }

    private suspend fun groupes(source: SourceModules, genre: Genre, nom: String, numero: String, rang: Int, largeur: String): String {
        val donnees = source.donneesGroupes(lireNomGroupes(nom) ?: throw ErreurModule(translate("documents.erreur.comparaisonInconnue", nom)), comparaisons)
        if (genre == Genre.TABLEAU) return ligneTableau(GROUPES, nom, donnees.nom, donnees.tableau())
        val f = donnees.figure() ?: figureVide()
        return ligne("figure", GROUPES, nom, f.description, image(f, numero, rang), largeur)
    }

    private fun image(f: FigureModule, numero: String, rang: Int): String = "$numero-figure$rang.png".also { f.ecrirePng(File(dossier, it)) }

    private fun libelle(x: DossierConsultation, derniere: Boolean): String = listOfNotNull(
        x.animal.nom.ifBlank { translate("documents.fenetre.sansNom") }, translate("documents.office.derniere").takeIf { derniere },
        x.consultation.date?.let { dateCourte(it) }
    ).joinToString(", ")

    /** Demandes d'une même compilation, qui se suivent ; [faits] : ce qu'elle a déjà fait écrire. */
    private class Compilation(var numero: Int = 0, val faits: MutableSet<String> = mutableSetOf())

    private val compilations = mutableMapOf<File, Compilation>()

    // ---- LaTeX ----------------------------------------------------------------------------------------------

    private suspend fun releverLatex(fichier: File) {
        val texte = try {
            fichier.readText()
        } catch (e: IOException) {
            AppLog.d("Modules", "Demande LaTeX illisible : ${e.message}")
            return
        }
        val champs = texte.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim() }
        // Fichier encore en cours d'écriture : au prochain passage
        if ("fin" !in champs) return
        fichier.delete()
        val sortie = File(latex.dossierDe(fichier), VETNUTRI)
        val reponse = File(sortie, "reponse.txt")
        val numero = champs["demande"]?.toIntOrNull() ?: return
        // Fin de la compilation : le même contenu qu'au début, sans quoi latexmk recompilerait sans fin
        if (numero == 0) {
            compilations -= sortie
            return ecrireSurPlace(reponse, "0")
        }
        ecrireSurPlace(reponse, "-$numero")
        val compilation = compilations[sortie]?.takeIf { it.numero == numero - 1 } ?: Compilation()
        compilation.numero = numero
        compilations[sortie] = compilation
        try {
            lecture.withLock {
                EcritureLatex(source(), comparaisons, sortie, compilation.faits).repondre(
                    DemandeLatex(champs["animal"].orEmpty(), champs["consultation"].orEmpty(), champs["figure"].orEmpty(), champs["tableau"].orEmpty())
                )
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Modules", "Demande LaTeX : ${e.message}", e)
        } finally {
            ecrireSurPlace(reponse, "$numero")
        }
    }

    /** Prépare un document LaTeX et le relie au logiciel, qui répondra pendant ses compilations. Rend les erreurs à montrer. */
    suspend fun relierLatex(tex: File, sty: String): List<String> = withContext(AppDispatchers.IO) {
        val sortie = File(tex.absoluteFile.parentFile, VETNUTRI)
        sortie.mkdirs()
        File(sortie, "lien.txt").writeText(translate("documents.latex.lien") + "\n")
        ecrireSurPlace(File(sortie, "reponse.txt"), "0")
        File(tex.absoluteFile.parentFile, "vetnutri.sty").writeText(sty)
        latex.ajouter(tex.absoluteFile)
        lecture.withLock { EcritureLatex(source(), comparaisons, sortie).preparer(tex) }
    }

    /** Windows refuse de remplacer un fichier que LaTeX lit au même instant : quelques essais. */
    private suspend fun ecrireSurPlace(fichier: File, texte: String) {
        repeat(20) {
            try {
                return fichier.writeText(texte + "\n")
            } catch (e: IOException) {
                if (it == 19) AppLog.w("Modules", "Réponse LaTeX non écrite : ${e.message}")
            }
            delay(20)
        }
    }

    companion object {
        const val DEMANDE = ".demande"
        const val RECU = ".recu"
        const val REPONSE = ".reponse"
        const val ABANDON = ".abandon"
        const val PROGRAMME = "programme.txt"
        const val OUVERT = "ouvert.txt"
        const val ANNULE = "ANNULE"
        const val ERREUR = "ERREUR"

        /** Tient lieu de code d'animal pour une comparaison de rations par groupes, qui n'en désigne aucun. */
        const val GROUPES = "groupes"
        private const val VETNUTRI = "vetnutri"
        private const val PERIODE = 250L
        private const val MENAGE = 240
        private val ECHANGE = Regex("""\d+(-figure\d+\.png|\.demande|\.recu|\.reponse|\.abandon|\.nouveau)""")

        /** À côté des données de l'application. */
        fun dossierParDefaut(): File = File(File(getDatabasePath()).parentFile.absoluteFile.parentFile, "modules")

        private fun nouveauCode(): String = String(CharArray(4) { "abcdefghijklmnopqrstuvwxyz0123456789".random(Random) })


        /** Une ligne de la réponse : ni tabulation ni saut de ligne dans un texte (saut de ligne d'Office : caractère 11). */
        private fun ligne(vararg colonnes: String): String =
            colonnes.joinToString("\t") { it.replace('\t', ' ').replace("\r\n", "\n").replace('\n', '\u000b').replace('\r', '\u000b') }

        /**
         * Tableau en une ligne : alignements (« g » ou « d » par colonne), puis rangées séparées par le caractère 30, cellules
         * par le caractère 31. Première lettre d'une rangée : E en-tête, G intertitre, L ligne, T total, N note.
         */
        fun ligneTableau(code: String, nom: String, description: String, tableau: TableauModule?): String {
            val t = tableau ?: TableauModule(description, listOf(Colonne("")), listOf(LigneTableau(listOf(translate("documents.tableau.vide")))))
            fun rangee(sorte: Char, cellules: List<String>) = sorte + cellules.joinToString("\u001f")
            val rangees = (if (t.avecEntetes) listOf(rangee('E', t.colonnes.map { it.entete })) else emptyList()) +
                t.lignes.flatMapIndexed { i, l ->
                    val intertitre = l.groupe?.takeIf { it != t.lignes.getOrNull(i - 1)?.groupe }
                    listOfNotNull(intertitre?.let { rangee('G', listOf(it)) }, rangee(if (l.gras) 'T' else 'L', l.cellules))
                } + t.notes.map { rangee('N', listOf(it)) }
            return ligne("tableau", code, nom, description, t.colonnes.joinToString("") { if (it.aDroite) "d" else "g" }, rangees.joinToString("\u001e"))
        }

        /** Texte réduit aux caractères imprimables de l'ASCII, sur une seule ligne : aucun intermédiaire ne peut l'abîmer. */
        fun coder(texte: String): String = buildString(texte.length) {
            texte.forEach { if (it.code in 32..126 && it != '\\') append(it) else append("\\u%04X".format(it.code)) }
        }

        fun decoder(texte: String): String = Regex("""\\u([0-9A-Fa-f]{4})""").replace(texte) { Char(it.groupValues[1].toInt(16)).toString() }

        /** Écrit à côté puis renommé : la macro ne lit jamais un fichier à moitié écrit. */
        private fun deposer(fichier: File, texte: String) {
            try {
                val provisoire = File(fichier.path.removeSuffix(REPONSE) + ".nouveau")
                provisoire.writeText(texte)
                Files.move(provisoire.toPath(), fichier.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (e: IOException) {
                AppLog.w("Modules", "Réponse non écrite : ${e.message}")
            }
        }
    }
}

/** Documents LaTeX reliés au logiciel : il surveille leur dossier, où vetnutri.sty dépose ses demandes. */
internal class DocumentsLatex(private val fichier: File) {
    private val _liste = MutableStateFlow(charger())

    /** Du plus récemment relié au plus ancien. */
    val liste: StateFlow<List<String>> = _liste.asStateFlow()

    private var sousDossiers: Map<File, List<File>> = emptyMap()

    private fun charger(): List<String> = try {
        if (fichier.isFile) Json.decodeFromString<List<String>>(fichier.readText()) else emptyList()
    } catch (e: IllegalArgumentException) {
        AppLog.w("Modules", "Liste des documents LaTeX illisible : ${e.message}")
        emptyList()
    } catch (e: IOException) {
        AppLog.w("Modules", "Liste des documents LaTeX illisible : ${e.message}")
        emptyList()
    }

    fun ajouter(tex: File) = garder(listOf(tex.path) + (_liste.value - tex.path))

    fun retirer(tex: String) = garder(_liste.value - tex)

    private fun garder(documents: List<String>) {
        fichier.absoluteFile.parentFile.mkdirs()
        fichier.writeText(Json.encodeToString(documents))
        _liste.value = documents
        sousDossiers = emptyMap()
    }

    /** Demandes en attente : à côté du document, ou dans le sous-dossier de sortie d'une compilation (« -output-directory »). */
    fun demandes(relister: Boolean): List<File> {
        if (relister || sousDossiers.isEmpty()) {
            sousDossiers = _liste.value.mapNotNull { File(it).parentFile }.distinct()
                .associateWith { d -> listOf(d) + d.listFiles { f -> f.isDirectory && !f.isHidden }.orEmpty() }
        }
        return sousDossiers.values.flatten().distinct().map { File(it, NOM) }.filter { it.isFile }
    }

    /** Dossier du document qui a fait cette demande. */
    fun dossierDe(demande: File): File = sousDossiers.entries.firstOrNull { demande.parentFile == it.key }?.key
        ?: sousDossiers.entries.firstOrNull { demande.parentFile in it.value }?.key ?: demande.parentFile

    private companion object {
        const val NOM = "vetnutri-demande.txt"
    }
}

/** « 12.5 », « 14 » : pour un programme, pas pour un lecteur. */
internal fun nombreBrut(x: Double): String = x.toBigDecimal().stripTrailingZeros().toPlainString()
