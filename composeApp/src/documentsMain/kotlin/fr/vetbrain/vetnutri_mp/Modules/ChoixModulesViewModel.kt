package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.vetbrain.vetnutri_mp.Data.estFicheDeLecture
import fr.vetbrain.vetnutri_mp.Data.estNutrimentAnalysisRatio
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class OngletChoix { FIGURE, VALEUR, TABLEAU, GROUPES }

/** Ligne d'une liste où choisir plusieurs valeurs. */
internal data class ValeurProposee(val cle: String, val libelle: String)

/** Ce que la consultation choisie peut donner à un document : rien de vide n'est proposé. */
internal class ContenuDossier(
    val dossier: DossierConsultation, val valeurs: List<ValeurModule>, val figures: List<NomFigure>, val tableaux: List<NomTableau>,
    /** Valeurs qui se suivent d'une consultation à l'autre. */
    val suivies: List<ValeurModule>,
    val nutriments: List<ValeurProposee>
)

internal sealed interface Apercu {
    data object Attente : Apercu
    data class Message(val texte: String) : Apercu

    /** [donnees] : les mêmes valeurs en tableau, pour un logiciel de calcul ; null s'il n'y en a pas. */
    data class Image(val image: ImageBitmap, val figure: FigureModule, val donnees: TableauModule? = null) : Apercu
    data class Tableau(val tableau: TableauModule, val donnees: TableauModule? = null) : Apercu
    data class Texte(val texte: String, val valeur: Double? = null) : Apercu
}

internal data class EtatChoix(
    val mode: ModeChoix,
    val largeur: Double,
    val recherche: String = "",
    /** Animaux qui ont une consultation, les plus récemment vus d'abord ; null tant qu'ils ne sont pas lus. */
    val animaux: List<AnimalResume>? = null,
    val trouves: List<AnimalResume> = emptyList(),
    val animal: String? = null,
    val consultations: List<ConsultationResume> = emptyList(),
    /** Vide : toujours la dernière. */
    val consultation: String = "",
    val contenu: ContenuDossier? = null,
    val remplace: String = "",
    val onglet: OngletChoix = OngletChoix.FIGURE,
    val figure: NomFigure = NomFigure.POIDS,
    val ration: Int = 0,
    val suivie: String? = null,
    val nutriments: List<String> = emptyList(),
    val rechercheValeur: String = "",
    val valeur: String? = null,
    val tableau: NomTableau = NomTableau.ALIMENTS,
    val comparaisons: List<Comparaison> = emptyList(),
    /** Clé vide : pas encore enregistrée. */
    val comparaison: Comparaison = Comparaison("", "", emptyList()),
    /** Groupe que l'on remplit ; au-delà du dernier : un nouveau. */
    val groupe: Int = 0,
    val tousLesTrouves: Boolean = false,
    val rechercheRation: String = "",
    /** Null tant que l'onglet des groupes n'a pas été ouvert. */
    val rations: List<RationResume>? = null,
    val valeursGroupes: List<String> = listOf("PROTEINE", "LIPIDE", "CAL"),
    val expression: Expression = Expression.DENSITE,
    val groupesEnTableau: Boolean = false,
    val apercu: Apercu = Apercu.Attente,
    val erreur: String? = null
) {
    /** « ration2. » ; la première ration se nomme sans préfixe. */
    private val prefixe: String get() = if (ration == 0) "" else "ration${ration + 1}."

    val nomFigure: String
        get() = when {
            figure == NomFigure.EVOLUTION -> "evolution.${suivie.orEmpty()}"
            figure.parRation -> prefixe + figure.cle + if (nutriments.isEmpty()) "" else nutriments.joinToString("+", ".")
            else -> figure.cle
        }

    /** Tableau qui porte les valeurs du graphique choisi. */
    val nomDonnees: String?
        get() = when (figure) {
            NomFigure.POIDS -> NomTableau.PESEES.cle
            NomFigure.COUVERTURE -> prefixe + NomTableau.APPORTS.cle
            NomFigure.ENERGIE -> NomTableau.ENERGIE.cle
            else -> null
        }
    val nomTableau: String get() = (if (tableau.parRation) prefixe else "") + tableau.cle

    /** « PROTEINE » devient « PROTEINE.densite » ; une valeur de la ration ou un rapport ne s'exprime que d'une façon. */
    fun valeursComparees(): String = valeursGroupes.joinToString("+") { cle ->
        val simple = expression == Expression.JOUR || ValeurBilan.entries.any { it.cle == cle } ||
            tousLesNutriments().firstOrNull { it.label == cle }?.let { estNutrimentAnalysisRatio(it) } == true
        if (simple) cle else "$cle.${expression.cle}"
    }

    val valeursProposees: List<ValeurModule>
        get() {
            val mots = Recherche.mots(rechercheValeur)
            return contenu?.valeurs.orEmpty().filter {
                (if (prefixe.isEmpty()) !PAR_RATION.containsMatchIn(it.cle) else it.cle.startsWith(prefixe)) &&
                    Recherche.correspond(mots, Recherche.indexer(it.cle, it.description))
            }
        }

    val rationsProposees: List<RationResume>
        get() {
            val mots = Recherche.mots(rechercheRation)
            val animaux = if (tousLesTrouves) trouves.mapTo(HashSet()) { it.id } else setOfNotNull(animal)
            return rations.orEmpty().filter { it.animalId in animaux && Recherche.correspond(mots, Recherche.indexer(it.nom, it.animal, it.aliments)) }
        }

    /** Ce que la fenêtre rendra ; null tant que rien n'est à insérer. */
    val choix: Choix?
        get() {
            val a = animal
            if (onglet == OngletChoix.GROUPES && mode != ModeChoix.ANIMAL) {
                return if (comparaison.cle.isEmpty() || (apercu !is Apercu.Image && apercu !is Apercu.Tableau)) null
                else Choix.Groupes(if (groupesEnTableau) Genre.TABLEAU else Genre.FIGURE, "groupes.${comparaison.cle}.${valeursComparees()}", largeur)
            }
            if (a == null || contenu == null) return null
            if (mode == ModeChoix.ANIMAL) return Choix.Animal(a, consultation, remplace)
            return when (onglet) {
                OngletChoix.FIGURE -> if (apercu is Apercu.Image) Choix.Element(a, consultation, Genre.FIGURE, nomFigure, largeur) else null
                OngletChoix.VALEUR -> valeur?.let { Choix.Element(a, consultation, Genre.VALEUR, it) }
                else -> if (apercu is Apercu.Tableau) Choix.Element(a, consultation, Genre.TABLEAU, nomTableau) else null
            }
        }

    private companion object {
        val PAR_RATION = Regex("""^ration\d+\.""")
    }
}

/**
 * Fenêtre de choix : l'animal, la consultation, puis un graphique, une valeur ou un tableau, avec son aperçu, ou des
 * rations réparties en groupes. Rien n'est écrit dans la base ; les comparaisons sont gardées à côté.
 */
internal class ChoixModulesViewModel(
    private val demande: DemandeChoix,
    private val nouvelleSource: () -> SourceModules,
    private val comparaisons: Comparaisons,
    travail: CoroutineScope? = null
) : ViewModel() {
    private val travail = travail ?: viewModelScope
    private var source = nouvelleSource()

    /** État de la base que montre la fenêtre. */
    private var lu: String? = null

    /** Ration à montrer d'abord, tant que sa consultation n'est pas lue. */
    private var rationDemandee = demande.ration
    private val lecture = Mutex()
    private val enregistrement = Mutex()
    private var selection: Job? = null
    private var dessin: Job? = null
    private var ecriture: Job? = null
    private var index: Map<String, String> = emptyMap()

    private val _etat = MutableStateFlow(
        EtatChoix(
            demande.mode, largeur = if (demande.mode == ModeChoix.POWERPOINT) 22.0 else 14.0, remplace = demande.documents.firstOrNull()?.code.orEmpty(),
            onglet = demande.onglet
        )
    )
    val etat: StateFlow<EtatChoix> = _etat.asStateFlow()
    val documents: List<DossierDocument> get() = demande.documents

    /** Largeur du texte d'une page A4, ou d'une diapositive 16:9 (cm). */
    val largeurMax: Double = if (demande.mode == ModeChoix.POWERPOINT) 33.0 else 17.0

    init {
        lancer {
            lu = lire { etat() }
            val tous = lireListes()
            val depart = demande.animal?.takeIf { id -> tous.any { it.id == id } }
            choisirAnimal(depart ?: tous.firstOrNull()?.id, demande.consultation.takeIf { depart != null })
        }
    }

    /** Une erreur se montre dans la fenêtre, jamais dans l'autre : l'utilisateur regarde celle-ci. */
    private fun lancer(faire: suspend () -> Unit): Job = travail.launch {
        try {
            faire()
        } catch (e: ErreurModule) {
            _etat.update { it.copy(erreur = e.message) }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            signaler(e)
        }
    }

    /** Une lecture à la fois : la source garde ce qu'elle a déjà lu. */
    private suspend fun <T> lire(faire: suspend SourceModules.() -> T): T = withContext(AppDispatchers.IO) { lecture.withLock { source.faire() } }

    private suspend fun lireListes(): List<AnimalResume> {
        val tous = lire { animaux() }.filter { it.consultations > 0 && (!estFicheDeLecture(it.id) || it.id == demande.animal) }.sortedWith(compareByDescending(nullsFirst()) { it.derniere })
        index = tous.associate { it.id to Recherche.indexer(it.nom, it.dossier, it.race, it.proprietaire) }
        _etat.update { it.copy(animaux = tous, trouves = trouver(tous, it.recherche)) }
        if (_etat.value.onglet == OngletChoix.GROUPES || rationsLues) lireRations()
        return tous
    }

    /** Lues à la première ouverture de l'onglet des groupes : il y en a autant que de rations dans la base. */
    private var rationsLues = false

    private suspend fun lireRations() {
        rationsLues = true
        val rations = lire { rations() }
        _etat.update { it.copy(rations = rations) }
        relireComparaisons()
    }

    private fun trouver(animaux: List<AnimalResume>, texte: String): List<AnimalResume> =
        Recherche.mots(texte).let { mots -> animaux.filter { Recherche.correspond(mots, index[it.id].orEmpty()) } }

    /** Relit la base si elle a changé depuis, sans rien changer à ce qui est choisi. */
    fun relire() {
        if (_etat.value.animaux == null) return
        lancer {
            val neuve = nouvelleSource()
            val etat = withContext(AppDispatchers.IO) { neuve.etat() }
            if (etat != null && etat == lu) return@lancer
            lecture.withLock { source = neuve }
            lu = etat
            val tous = lireListes()
            val e = _etat.value
            if (e.animal == null || tous.none { it.id == e.animal }) return@lancer choisirAnimal(tous.firstOrNull()?.id)
            selection?.cancel()
            selection = lancer {
                val toutes = lire { consultations(e.animal) }.sortedWith(compareByDescending(nullsFirst()) { it.date })
                val choisie = e.consultation.takeIf { id -> toutes.any { it.id == id } }.orEmpty()
                _etat.update { it.copy(consultations = toutes, consultation = choisie) }
                charger(e.animal, choisie)
            }
        }
    }

    /** Échec d'une commande de la fenêtre. */
    fun signaler(e: Exception) {
        AppLog.w("Modules", "Fenêtre de choix : ${e.message}", e)
        _etat.update { it.copy(erreur = e.messageLisible()) }
    }

    fun oublierErreur() = _etat.update { it.copy(erreur = null) }

    // ---- Animal et consultation -----------------------------------------------------------------------------

    fun chercher(texte: String) {
        _etat.update { e -> e.copy(recherche = texte, trouves = trouver(e.animaux.orEmpty(), texte)) }
        // Un seul animal reste : c'est lui
        _etat.value.trouves.singleOrNull()?.takeIf { it.id != _etat.value.animal }?.let { choisirAnimal(it.id) }
    }

    /** [consultation] : celle à montrer d'abord, vide pour « toujours la dernière », null pour la plus récente. */
    fun choisirAnimal(id: String?, consultation: String? = null) {
        if (id == null) return _etat.update { it.copy(apercu = Apercu.Message(translate("documents.fenetre.aucunAnimal"))) }
        val toujoursLaDerniere = _etat.value.let { it.animal != null && it.consultation.isEmpty() && it.contenu != null }
        selection?.cancel()
        _etat.update { it.copy(animal = id, contenu = null, consultations = emptyList(), ration = 0) }
        selection = lancer {
            val toutes = lire { consultations(id) }.sortedWith(compareByDescending(nullsFirst()) { it.date })
            val choisie = when {
                consultation != null && (consultation.isEmpty() || toutes.any { it.id == consultation }) -> consultation
                toujoursLaDerniere -> ""
                else -> toutes.firstOrNull()?.id.orEmpty()
            }
            _etat.update { it.copy(consultations = toutes, consultation = choisie) }
            charger(id, choisie)
        }
    }

    fun choisirConsultation(id: String) {
        val animal = _etat.value.animal ?: return
        selection?.cancel()
        _etat.update { it.copy(consultation = id, contenu = null, ration = 0) }
        selection = lancer { charger(animal, id) }
    }

    private suspend fun charger(animal: String, consultation: String) {
        val contenu = lire { contenu(dossier(animal, consultation)) }
        val demandee = rationDemandee
        rationDemandee = null
        _etat.update { e ->
            e.copy(
                contenu = contenu,
                ration = contenu.dossier.rations.indexOfFirst { it.uuid == demandee }.takeIf { it >= 0 } ?: e.ration.coerceIn(0, maxOf(0, contenu.dossier.rations.lastIndex)),
                // Un choix qui existe aussi ici est gardé d'un animal à l'autre
                figure = e.figure.takeIf { it in contenu.figures } ?: contenu.figures.firstOrNull() ?: e.figure,
                tableau = e.tableau.takeIf { it in contenu.tableaux } ?: contenu.tableaux.firstOrNull() ?: e.tableau,
                suivie = e.suivie?.takeIf { cle -> contenu.suivies.any { it.cle == cle } } ?: (contenu.suivies.nommee("energie") ?: contenu.suivies.firstOrNull())?.cle,
                nutriments = e.nutriments.filter { cle -> contenu.nutriments.any { it.cle == cle } }
            ).avecUneValeur()
        }
        dessiner()
    }

    private suspend fun contenu(d: DossierConsultation): ContenuDossier {
        val nonRenseigne = translate("documents.statut.nonRenseigne")
        val valeurs = d.valeurs().filter { it.texte != null && it.texte != nonRenseigne }
        val suivies = valeurs.filter { it.valeur != null && !it.cle.startsWith("ration") && it.cle !in SANS_SUIVI }
        val cles = valeurs.mapTo(HashSet()) { it.cle }
        return ContenuDossier(
            d, valeurs,
            NomFigure.entries.filter { if (it == NomFigure.EVOLUTION) suivies.isNotEmpty() else d.figure(it.cle) { emptyList() } != null },
            NomTableau.entries.filter { d.tableau(it.cle) != null }, suivies,
            tousLesNutriments().filter { it.label in cles }.map { ValeurProposee(it.label, nomTraduitNutriment(it)) }
        )
    }

    private fun EtatChoix.avecUneValeur(): EtatChoix =
        valeursProposees.let { v -> if (v.any { it.cle == valeur }) this else copy(valeur = v.firstOrNull()?.cle) }

    fun choisirRemplace(code: String) = _etat.update { it.copy(remplace = code) }

    // ---- Graphique, valeur, tableau -------------------------------------------------------------------------

    private fun changer(retouche: EtatChoix.() -> EtatChoix) {
        _etat.update { it.retouche() }
        dessiner()
    }

    fun choisirOnglet(onglet: OngletChoix) {
        changer { copy(onglet = onglet, apercu = Apercu.Attente).avecUneValeur() }
        if (onglet == OngletChoix.GROUPES && !rationsLues) lancer { lireRations() }
    }
    fun choisirFigure(figure: NomFigure) = changer { copy(figure = figure) }
    fun choisirRation(rang: Int) = changer { copy(ration = rang).avecUneValeur() }
    fun choisirSuivie(cle: String) = changer { copy(suivie = cle) }
    fun choisirNutriments(cles: List<String>) = changer { copy(nutriments = cles) }
    fun choisirTableau(tableau: NomTableau) = changer { copy(tableau = tableau) }
    fun chercherValeur(texte: String) = changer { copy(rechercheValeur = texte).avecUneValeur() }
    fun choisirValeur(cle: String) = changer { copy(valeur = cle) }
    fun choisirLargeur(largeur: Double) = _etat.update { it.copy(largeur = largeur) }

    private fun dessiner() {
        dessin?.cancel()
        if (demande.mode == ModeChoix.ANIMAL) return
        dessin = lancer {
            val e = _etat.value
            val sansDonnees = Apercu.Message(translate("documents.fenetre.sansDonnees"))
            val apercu = try {
                when (e.onglet) {
                    OngletChoix.FIGURE -> {
                        val c = e.contenu ?: return@lancer
                        if (e.figure !in c.figures) sansDonnees else image(lire { c.dossier.figure(e.nomFigure) { historique(c.dossier) } }, e.nomDonnees?.let { c.dossier.tableau(it) }) ?: sansDonnees
                    }
                    OngletChoix.VALEUR -> e.contenu?.valeurs?.firstOrNull { it.cle == e.valeur }?.let { Apercu.Texte(it.texte.orEmpty(), it.valeur) } ?: sansDonnees
                    OngletChoix.TABLEAU -> {
                        val c = e.contenu ?: return@lancer
                        lire { c.dossier.tableau(e.nomTableau) }?.let { Apercu.Tableau(it) } ?: sansDonnees
                    }
                    OngletChoix.GROUPES -> when {
                        e.comparaison.groupes.isEmpty() -> Apercu.Message(translate("documents.fenetre.groupes.vide"))
                        e.valeursGroupes.isEmpty() -> Apercu.Message(translate("documents.fenetre.groupes.sansValeur"))
                        else -> {
                            val donnees = lire { donneesGroupes(e.comparaison, ValeurComparee.lire(e.valeursComparees())) }
                            if (e.groupesEnTableau) donnees.tableau()?.let { Apercu.Tableau(it, donnees.brutes()) } ?: sansDonnees else image(donnees.figure(), donnees.brutes()) ?: sansDonnees
                        }
                    }
                }
            } catch (erreur: ErreurModule) {
                Apercu.Message(erreur.message.orEmpty())
            }
            _etat.update { it.copy(apercu = apercu) }
        }
    }

    private suspend fun image(figure: FigureModule?, donnees: TableauModule?): Apercu.Image? =
        figure?.let { f -> withContext(AppDispatchers.IO) { Apercu.Image(f.enImage(150), f, donnees) } }

    // ---- Groupes de rations ---------------------------------------------------------------------------------

    /** Valeurs d'une ration, puis nutriments. */
    fun valeursComparables(): List<ValeurProposee> = ValeurBilan.entries.map { ValeurProposee(it.cle, it.libelle) } +
        tousLesNutriments().filter { it.label != "ENERGIE" }.map { ValeurProposee(it.label, nomTraduitNutriment(it)) }

    private suspend fun relireComparaisons() {
        val connues = _etat.value.rations.orEmpty().mapTo(HashSet()) { it.id }
        // Celles d'une autre base ne servent à rien ici
        val toutes = withContext(AppDispatchers.IO) { comparaisons.lire() }.filter { c -> c.groupes.any { g -> g.rations.any { it in connues } } }
        _etat.update { it.copy(comparaisons = toutes) }
    }

    fun choisirComparaison(cle: String) {
        ecriture?.cancel()
        lancer {
            enregistrement.withLock {
                // Un nom à peine tapé n'est pas encore écrit
                enregistrer()
                changer { copy(comparaison = comparaisons.firstOrNull { it.cle == cle } ?: Comparaison("", "", emptyList()), groupe = 0) }
            }
        }
    }

    fun nommerComparaison(nom: String) {
        changer { copy(comparaison = comparaison.copy(nom = nom)) }
        // Une lettre à la fois : écrire quand la frappe s'arrête
        garder(600)
    }

    fun choisirGroupe(rang: Int) = _etat.update { it.copy(groupe = rang) }

    /** Range la ration dans le groupe que l'on remplit ; elle en sort si elle y est. Elle n'est jamais dans deux groupes. */
    fun basculerRation(id: String) {
        val e = _etat.value
        val groupes = e.comparaison.groupes
        if (e.groupe >= groupes.size && groupes.size >= GROUPES_MAX) return
        val sortie = groupes.getOrNull(e.groupe)?.rations?.contains(id) == true
        val cible = groupes.getOrNull(e.groupe) ?: GroupeRations(nomLibre(groupes), emptyList())
        val rangs = if (e.groupe < groupes.size) groupes else groupes + cible
        poser(rangs.map { g -> g.copy(rations = (g.rations - id).let { if (g.nom == cible.nom && !sortie) it + id else it }) }, cible.nom)
    }

    fun retirerGroupe(rang: Int) = poser(_etat.value.comparaison.groupes.filterIndexed { i, _ -> i != rang }, null)

    /** Refusé sans rien dire tant que le nom est vide ou déjà pris : le champ garde ce qui est tapé. */
    fun nommerGroupe(rang: Int, nom: String): Boolean {
        val groupes = _etat.value.comparaison.groupes
        val propre = nom.trim()
        if (propre.isEmpty() || groupes.withIndex().any { (i, g) -> i != rang && g.nom == propre }) return false
        changer { copy(comparaison = comparaison.copy(groupes = groupes.mapIndexed { i, g -> if (i == rang) g.copy(nom = propre) else g })) }
        garder(600)
        return true
    }

    private fun nomLibre(groupes: List<GroupeRations>): String =
        generateSequence(groupes.size + 1) { it + 1 }.map { translate("documents.fenetre.groupes.nom", it.toString()) }.first { n -> groupes.none { it.nom == n } }

    private fun poser(groupes: List<GroupeRations>, cible: String?) {
        val gardes = groupes.filter { it.rations.isNotEmpty() }
        changer { copy(comparaison = comparaison.copy(groupes = gardes), groupe = gardes.indexOfFirst { it.nom == cible }.let { if (it < 0) minOf(groupe, gardes.size) else it }) }
        garder(0)
    }

    /** Une comparaison sans ration reste telle qu'elle était enregistrée : un document l'appelle peut-être. */
    private fun garder(attente: Long) {
        ecriture?.cancel()
        ecriture = lancer {
            delay(attente)
            // Un clic de plus n'interrompt pas l'écriture : la même comparaison serait enregistrée deux fois
            withContext(NonCancellable) { enregistrement.withLock { enregistrer() } }
        }
    }

    private suspend fun enregistrer() {
        val c = _etat.value.comparaison
        if (c.groupes.isEmpty() || (c.cle.isNotEmpty() && c.nom.isBlank())) return
        val enregistree = withContext(AppDispatchers.IO) {
            val nom = c.nom.ifBlank { translate("documents.groupes.titre") }
            val complete = if (c.cle.isNotEmpty()) c else {
                // Donnée une fois pour toutes, même si le nom change ensuite : des documents l'appellent
                val cle = comparaisons.nouvelleCle(nom)
                c.copy(cle = cle, nom = if (cle.matches(Regex(".*-\\d+"))) "$nom ${cle.substringAfterLast('-')}" else nom)
            }
            complete.also { comparaisons.enregistrer(it) }
        }
        _etat.update { e -> if (e.comparaison.cle == c.cle) e.copy(comparaison = e.comparaison.copy(cle = enregistree.cle, nom = if (c.cle.isEmpty()) enregistree.nom else e.comparaison.nom)) else e }
        relireComparaisons()
        if (c.cle.isEmpty()) dessiner()
    }

    fun oublierComparaison() {
        ecriture?.cancel()
        lancer {
            enregistrement.withLock {
                val cle = _etat.value.comparaison.cle
                changer { copy(comparaison = Comparaison("", "", emptyList()), groupe = 0) }
                if (cle.isNotEmpty()) withContext(AppDispatchers.IO) { comparaisons.oublier(cle) }
                relireComparaisons()
            }
        }
    }

    /** Fenêtre fermée juste après une frappe : le nom tapé est gardé. */
    override fun onCleared() {
        val c = _etat.value.comparaison
        if (c.cle.isEmpty() || c.nom.isBlank() || c.groupes.isEmpty() || _etat.value.comparaisons.any { it == c }) return
        try {
            comparaisons.enregistrer(c)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Modules", "Comparaison non enregistrée : ${e.message}")
        }
    }

    fun montrerRationsTrouvees(toutes: Boolean) = _etat.update { it.copy(tousLesTrouves = toutes) }
    fun chercherRation(texte: String) = _etat.update { it.copy(rechercheRation = texte) }
    fun choisirValeursGroupes(cles: List<String>) = changer { copy(valeursGroupes = cles.take(VALEURS_MAX)) }
    fun choisirExpression(expression: Expression) = changer { copy(expression = expression) }
    fun montrerEnTableau(tableau: Boolean) = changer { copy(groupesEnTableau = tableau, apercu = Apercu.Attente) }

    // ---- Fin ------------------------------------------------------------------------------------------------

    fun valider() {
        _etat.value.choix?.let { demande.reponse.complete(it) }
    }

    fun fermer() {
        demande.reponse.complete(null)
    }

    /** « rex-couverture » : sans accent ni signe qu'un système refuse. */
    fun nomDeFichier(): String {
        val e = _etat.value
        val nom = if (e.onglet == OngletChoix.GROUPES) e.comparaison.nom.ifBlank { "comparaison" } else e.animaux?.firstOrNull { it.id == e.animal }?.nom.orEmpty() + "-" + e.nomFigure
        return Recherche.normaliser(nom).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(80).ifEmpty { "figure" }
    }

    private companion object {
        val SANS_SUIVI = setOf("nombre_rations", "poids_calcul")
    }
}
