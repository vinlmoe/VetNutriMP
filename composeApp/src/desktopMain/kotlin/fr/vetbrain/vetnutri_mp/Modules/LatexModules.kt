package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.Csv
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import java.io.File
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate as DateJava

/** Appel d'un document LaTeX : l'animal, et la figure ou le tableau s'il n'est pas de ceux préparés d'office. */
internal data class DemandeLatex(val animal: String = "", val consultation: String = "", val figure: String = "", val tableau: String = "")

/**
 * Écrit dans [dossier] (le dossier « vetnutri » d'un document) ce que vetnutri.sty y lit : un sous-dossier par
 * consultation, `index.tex` qui l'associe aux mots du document, et les comparaisons par groupes. Rien n'est
 * refait tant que la base n'a pas changé, ni pendant la même compilation ([faits]) : LuaLaTeX s'arrête si une
 * figure change après qu'il l'a lue.
 */
internal class EcritureLatex(
    private val source: SourceModules, private val comparaisons: Comparaisons, private val dossier: File,
    private val faits: MutableSet<String> = mutableSetOf()
) {
    private val index = File(dossier, "index.tex")

    /** Répond à [demande] ; une erreur est écrite dans le dossier, où le document la montre. */
    suspend fun repondre(demande: DemandeLatex): String? {
        dossier.mkdirs()
        val erreur = File(dossier, "erreur.tex")
        return try {
            preparer(demande)
            erreur.delete()
            null
        } catch (e: ErreurModule) {
            val message = e.message.orEmpty()
            erreur.writeText("\\vnerreur{${message.replace(Regex("[{}%#\\\\\\s]+"), " ").trim()}}\n")
            message
        }
    }

    private suspend fun preparer(d: DemandeLatex) {
        val groupes = lireNomGroupes(d.figure) ?: lireNomGroupes(d.tableau)
        if (groupes != null) return comparer(if (d.figure.isNotEmpty()) "figure" else "tableau", d.figure.ifEmpty { d.tableau }, groupes)
        val (dossierConsultation, sortie) = animal(d.animal, d.consultation)
        val pdf = File(sortie, "figures/${d.figure}.pdf")
        if (d.figure.isNotEmpty() && !pdf.isFile) {
            val x = dossierConsultation ?: ouvrir(d.animal, d.consultation)
            (x.figure(d.figure) { source.historique(x) } ?: figureVide()).ecrirePdf(pdf)
        }
    }

    private suspend fun ouvrir(animal: String, consultation: String) = source.dossier(source.trouver(animal).id, consultation)

    /** Sous-dossier de la consultation, et son contenu s'il a fallu la relire. */
    private suspend fun animal(animal: String, consultation: String): Pair<DossierConsultation?, File> {
        val debut = "\\vnassocier{$animal}{$consultation}{"
        val lignes = if (index.isFile) index.readLines() else emptyList()
        val empreinte = empreinte()
        lignes.firstOrNull { it.startsWith(debut) }?.let { ligne ->
            val connu = File(dossier, ligne.removePrefix(debut).removeSuffix("}"))
            if (connu.name in faits || empreinte != null && lireTexte(File(connu, EMPREINTE)) == empreinte) return null to connu.also { faits += it.name }
        }
        val d = ouvrir(animal, consultation)
        val nom = listOfNotNull(nomDeFichier(d.animal.nom), d.consultation.date?.toString()).filter { it.isNotEmpty() }.joinToString("-").ifEmpty { "consultation" }
        // Deux animaux du même nom vus le même jour : dossiers séparés par l'identifiant
        val occupe = lireTexte(File(dossier, "$nom/$CONSULTATION"))
        val sortie = File(dossier, if (occupe == null || occupe == d.consultation.uuid) nom else "$nom-${d.consultation.uuid.filter { it.isLetterOrDigit() }.take(8)}")
        if (faits.add(sortie.name)) {
            ecrireConsultation(d, sortie)
            File(sortie, CONSULTATION).writeText(d.consultation.uuid)
            File(sortie, EMPREINTE).writeText(empreinte.orEmpty())
        }
        index.writeText((lignes.filterNot { it.startsWith(debut) || it.isBlank() } + "$debut${sortie.name}}").joinToString("\n", postfix = "\n"))
        return d to sortie
    }

    private suspend fun ecrireConsultation(d: DossierConsultation, sortie: File) {
        val figures = File(sortie, "figures").apply { mkdirs() }
        val tableaux = File(sortie, "tableaux").apply { mkdirs() }
        val valeurs = d.valeurs()
        File(sortie, "valeurs.tex").writeText(valeurs.joinToString("\n", "% ${translate("documents.latex.neRienModifier")}\n", "\n") { v ->
            val brut = v.valeur?.takeIf { it.isFinite() }?.let { BigDecimal(it).round(MathContext(10)).stripTrailingZeros().toPlainString() }.orEmpty()
            "\\vndefinir{${v.cle}}{${v.texte?.let { echapperLatex(it) }.orEmpty()}}{$brut}"
        })
        File(sortie, "valeurs.csv").writeText(
            (listOf(listOf("documents.latex.cle", "documents.latex.description", "documents.latex.texte").map { translate(it) }) +
                valeurs.map { listOf(it.cle, it.description, it.texte.orEmpty()) }).joinToString("\n", "\ufeff", "\n") { l -> l.joinToString(";") { Csv.champ(it) } }
        )
        val aTableaux = NomTableau.entries.flatMap { parRation(it.cle, it.parRation, d) }
        val aFigures = NomFigure.entries.filter { it != NomFigure.EVOLUTION }.flatMap { parRation(it.cle, it.parRation, d) }
        tableaux.garderSeulement(aTableaux, ".tex") { nom, f -> d.tableau(nom)?.let { f.writeText(it.latex()) } != null }
        // Une figure avec un choix, demandée une fois par le document, est refaite aussi
        figures.garderSeulement(aFigures, ".pdf") { nom, f -> d.figure(nom) { source.historique(d) }?.ecrirePdf(f) != null }
    }

    /** Écrit les fichiers [noms] et refait ceux déjà là ; retire ceux que [ecrire] ne sait plus remplir (une ration de moins…). */
    private suspend fun File.garderSeulement(noms: List<String>, fin: String, ecrire: suspend (String, File) -> Boolean) {
        val presents = listFiles { f -> f.name.endsWith(fin) }.orEmpty().map { it.name.removeSuffix(fin) }
        for (nom in (noms + presents).distinct()) {
            val f = File(this, nom + fin)
            val rempli = try {
                ecrire(nom, f)
            } catch (e: ErreurModule) {
                AppLog.d("Modules", "$nom : ${e.message}")
                false
            }
            if (!rempli) f.delete()
        }
    }

    /** « apports », « ration1.apports », « ration2.apports »… */
    private fun parRation(cle: String, parRation: Boolean, d: DossierConsultation): List<String> =
        listOf(cle) + if (parRation) d.rations.indices.map { "ration${it + 1}.$cle" } else emptyList()

    private suspend fun comparer(genre: String, nom: String, groupes: Pair<String, String>) {
        val sortie = File(dossier, if (genre == "figure") "figures/$nom.pdf" else "tableaux/$nom.tex")
        val temoin = File(sortie.path + ".txt")
        val empreinte = empreinte()?.plus("\n${comparaisons.date()}")
        if (sortie.isFile && (sortie.name in faits || empreinte != null && lireTexte(temoin) == empreinte)) return
        faits += sortie.name
        val donnees = source.donneesGroupes(groupes, comparaisons)
        sortie.parentFile.mkdirs()
        if (genre == "figure") (donnees.figure() ?: figureVide()).ecrirePdf(sortie) else sortie.writeText(donnees.tableau()?.latex() ?: "---\n")
        temoin.writeText(empreinte.orEmpty())
    }

    /** Ce qui, en changeant, oblige à relire : la base, la langue, le jour (valeur « aujourdhui »), le logiciel. Null : base en mémoire. */
    private suspend fun empreinte(): String? =
        source.etat()?.let { listOf(it, LocalizationManager.currentLocale, DateJava.now().toString(), VERSION_LATEX).joinToString("\n") }

    private fun lireTexte(f: File): String? = if (f.isFile) f.readText() else null

    companion object {
        private const val EMPREINTE = "empreinte.txt"
        private const val CONSULTATION = "consultation.txt"

        /** À augmenter quand ce qui est écrit change : les documents déjà préparés se refont. */
        private const val VERSION_LATEX = "1"

        internal fun nomDeFichier(nom: String) = Recherche.normaliser(nom).replace(Regex("[^a-z0-9]+"), "-").trim('-')

        private val COMMENTAIRE = Regex("""(?m)(?<!\\)%.*$""")
        private val APPEL = Regex("""\\vn(dossier|animal|figure|tableau)\s*(?:\[([^\]]*)\])?\s*\{([^}]*)\}""")

        /** Ce que demande le texte d'un document, dans l'ordre, sans doublon. */
        fun demandes(texte: String): List<DemandeLatex> {
            var animal: DemandeLatex? = null
            return APPEL.findAll(texte.replace(COMMENTAIRE, "")).filterNot { '#' in it.value }.mapNotNull { m ->
                val (commande, option, nom) = m.destructured
                val groupes = nom.startsWith("groupes.", ignoreCase = true)
                when {
                    commande == "dossier" -> null.also { animal = null }
                    commande == "animal" -> DemandeLatex(nom, option).also { animal = it }
                    commande == "figure" && groupes -> DemandeLatex(figure = nom)
                    commande == "tableau" && groupes -> DemandeLatex(tableau = nom)
                    commande == "figure" -> animal?.copy(figure = nom)
                    else -> null
                }
            }.toList().distinct()
        }
    }

    /** Prépare tout ce que le document [tex] appelle ; rend les erreurs, à montrer. */
    suspend fun preparer(tex: File): List<String> = demandes(tex.readText()).mapNotNull {
        try {
            repondre(it)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Modules", "Document LaTeX : ${e.message}", e)
            translate("documents.erreur.interne")
        }
    }.distinct()
}
