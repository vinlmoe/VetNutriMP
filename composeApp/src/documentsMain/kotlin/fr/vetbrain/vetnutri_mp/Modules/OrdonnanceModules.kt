package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.AnimalDetail
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Evolutive
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.PlanEvolutif
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.rationsDeLOrdonnance
import fr.vetbrain.vetnutri_mp.Export.HtmlDocumentBuilder
import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Export.TextBlock
import fr.vetbrain.vetnutri_mp.Localization.translate

/*
 * Ordonnance d'une consultation : les rations, les conseils et les notes que la fiche de l'animal imprime
 * (HtmlDocumentBuilder.buildPrescriptionHtml), en texte et en tableau.
 */

/** Rations principales cochées ; les étapes d'un plan suivent leur ration. */
private fun DossierConsultation.rationsPrescrites(): List<Ration> {
    val cochees = consultation.rationsDeLOrdonnance()
    return rations.filter { it.refRationParente == null && it.uuid in cochees }
}

/** Ration à donner et son nom ; un plan évolutif compte une ration par étape. */
private fun DossierConsultation.rationsADonner(): List<Pair<String, Ration>> = rationsPrescrites().flatMap { r ->
    if (PlanEvolutif.aUnPlan(consultation, r)) etapes(r).map { (libelle, etape) -> listOf(r.name, libelle).filter { it.isNotBlank() }.joinToString(", ") to etape }
    else listOf(r.name to r)
}

/** Étapes d'un plan et leur libellé, dans l'ordre de l'ordonnance. */
private fun DossierConsultation.etapes(parent: Ration): List<Pair<String, Ration>> {
    val distinctives = PlanEvolutif.variablesDistinctives(consultation, parent)
    return PlanEvolutif.planTrie(consultation, parent).map { etape ->
        val libelle = PlanEvolutif.libelleEtape(consultation, etape, distinctives)
        (if (PlanEvolutif.estRationParente(etape)) translate(Evolutive.STEP_LABEL_REAL, libelle) else libelle) to etape
    }
}

private fun nomComplet(a: AlimentRation): String =
    a.aliment?.let { HtmlDocumentBuilder.formatAlimentDisplayName(it) } ?: translate("documents.alimentAbsent")

/** « 2 sachet(s) de 60 g » ; null si l'aliment ne se compte pas ainsi. */
private fun enUnites(a: AlimentRation): String? = HtmlDocumentBuilder.calculerQuantiteEnUnites(a) { x, decimales -> nombre(x, decimales, zeros = false) }

/** Tout ce que l'ordonnance imprime sous l'en-tête ; null tant qu'elle ne contient ni ration, ni conseil, ni note. */
internal fun DossierConsultation.texteOrdonnance(): String? {
    val aDonner = rationsADonner().map { (nom, r) ->
        val lignes = r.alimentMutableList.map { a ->
            val unites = enUnites(a)?.let { " ($it)" }.orEmpty()
            "- ${nomComplet(a)} : ${avecUnite(nombre(a.quantite, 1, zeros = false), "g")}$unites"
        }
        (listOf(translate("doc.rationNommee", nom).takeIf { nom.isNotBlank() } ?: translate("doc.compositionRation")) + lignes).joinToString("\n")
    }
    val choisis = texteConseils()
    val notes = consultation.prescriptionAdditionalText.trim()
    if (aDonner.isEmpty() && choisis == null && notes.isEmpty()) return null
    val conseils = listOfNotNull(translate("doc.conseils"), "- " + translate(AnimalDetail.DEFAULT_ADVICE_HYDRATION)).joinToString("\n")
    return (aDonner + conseils + listOfNotNull(notes.takeIf { it.isNotEmpty() }?.let { translate("doc.notes") + "\n" + it }, choisis)).joinToString("\n\n")
}

/** Conseils choisis pour l'ordonnance, chacun sous son titre ; null s'il n'y en a pas. */
internal fun DossierConsultation.texteConseils(): String? =
    conseils.joinToString("\n\n") { it.enTexte() }.trim().ifEmpty { null }

private fun HtmlSection.enTexte(): String = (listOf(title.trim()) + content.blocks.map { bloc ->
    when (bloc) {
        is TextBlock.Paragraph -> bloc.text.trim()
        is TextBlock.Heading -> bloc.text.trim()
        is TextBlock.ListBlock -> bloc.items.mapIndexed { i, x -> (if (bloc.isOrdered) "${i + 1}. " else "- ") + x.trim() }.joinToString("\n")
        is TextBlock.TableBlock -> (listOf(bloc.headers) + bloc.rows).filter { it.isNotEmpty() }.joinToString("\n") { it.joinToString(" | ") }
        is TextBlock.RawHtml -> htmlEnTexte(bloc.html)
    }
}).filter { it.isNotEmpty() }.joinToString("\n")

/** Texte lisible d'un fragment HTML : ni balise, ni script, une ligne par bloc. */
internal fun htmlEnTexte(html: String): String = html
    .replace(Regex("""(?is)<!--.*?-->|<(script|style|svg)\b.*?</\1\s*>"""), "")
    .replace(Regex("""\s+"""), " ")
    .replace(Regex("""(?i)<li\b[^>]*>"""), "\n- ")
    .replace(Regex("""(?i)</t[dh]\s*>\s*(?=<t[dh]\b)"""), " | ")
    .replace(Regex("""(?i)<br\s*/?>|</?(p|div|h[1-6]|ul|ol|table|tr|section|blockquote)\b[^>]*>"""), "\n")
    .replace(Regex("""<[^>]*>"""), "")
    .replace(Regex("""&(#x?[0-9a-fA-F]+|[a-zA-Z]+);""")) { m ->
        val nom = m.groupValues[1]
        val code = if (nom.startsWith("#x", ignoreCase = true)) nom.drop(2).toIntOrNull(16) else if (nom[0] == '#') nom.drop(1).toIntOrNull() else null
        when {
            code != null && code in 32..0x10FFFF -> caractere(code)
            else -> ENTITES[nom] ?: m.value
        }
    }
    .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

private fun caractere(code: Int): String =
    if (code < 0x10000) code.toChar().toString()
    else charArrayOf((0xD800 + ((code - 0x10000) shr 10)).toChar(), (0xDC00 + ((code - 0x10000) and 0x3FF)).toChar()).concatToString()

private val ENTITES = mapOf(
    "nbsp" to "\u00a0", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "eacute" to "é", "egrave" to "è", "agrave" to "à", "ecirc" to "ê",
    "ccedil" to "ç", "laquo" to "«", "raquo" to "»", "deg" to "°", "euro" to "€", "rsquo" to "’", "ndash" to "–", "mdash" to "—", "hellip" to "…",
    "amp" to "&"
)

/** Aliments à donner, ration par ration : quantités en grammes et en sachets, cuillères… quand l'aliment le permet. */
internal fun DossierConsultation.tableauOrdonnance(): TableauModule? {
    val lignes = rationsADonner().flatMap { (nom, r) ->
        r.alimentMutableList.map { a -> Triple(nom, a, enUnites(a)) }
    }
    if (lignes.isEmpty()) return null
    val avecUnites = lignes.any { it.third != null }
    val decimales = if (lignes.all { it.second.quantite % 1.0 == 0.0 }) 0 else 1
    return TableauModule(
        translate("documents.tableau.ordonnance"),
        listOf(Colonne(translate("documents.colonne.aliment")), Colonne(translate("documents.colonne.quantite"), true)) +
            (if (avecUnites) listOf(Colonne(translate("documents.colonne.soit"))) else emptyList()),
        lignes.map { (nom, a, unites) ->
            LigneTableau(listOf(nomComplet(a), nombre(a.quantite, decimales)) + (if (avecUnites) listOf(unites ?: "") else emptyList()), groupe = nom.ifBlank { null })
        }
    )
}

/** Plan évolutif de la ration [numero], ou de la première qui en a un : une ligne par aliment, une colonne par étape. */
internal fun DossierConsultation.tableauPlan(numero: Int?): TableauModule? {
    val choisie = if (numero == null) rations.firstOrNull { PlanEvolutif.aUnPlan(consultation, it) } else rations.getOrNull(numero - 1)
    val parent = choisie?.let { PlanEvolutif.parentDe(consultation, it) }?.takeIf { PlanEvolutif.aUnPlan(consultation, it) } ?: return null
    val etapes = etapes(parent)
    val matrice = PlanEvolutif.matriceSynthese(consultation, parent)
    val totaux = etapes.map { (_, e) -> e.alimentMutableList.sumOf { it.quantite } }
    val decimales = if (matrice.all { l -> l.quantites.all { (it ?: 0.0) % 1.0 == 0.0 } }) 0 else 1
    val energies = etapes.map { (_, e) -> analyses.firstOrNull { it.ration.uuid == e.uuid }?.bilan?.apport }
    return TableauModule(
        listOf(translate(Evolutive.PRESCRIPTION_TITLE), parent.name).filter { it.isNotBlank() }.joinToString(", "),
        listOf(Colonne(translate(Evolutive.INGREDIENT))) + etapes.map { (libelle, _) -> Colonne(libelle, true) },
        matrice.map { l ->
            val nom = l.aliment?.let { HtmlDocumentBuilder.formatAlimentDisplayName(it) } ?: translate("documents.alimentAbsent")
            LigneTableau(listOf(nom) + l.quantites.map { q -> q?.let { nombre(it, decimales) } ?: ABSENT })
        } + LigneTableau(listOf(translate(Evolutive.TOTAL_ROW)) + totaux.map { nombre(it, decimales) }, gras = true) +
            (if (energies.all { it == null }) emptyList()
            else listOf(LigneTableau(listOf(translate(Evolutive.ENERGY_ROW)) + energies.map { e -> e?.let { nombre(it, 0) } ?: ABSENT }, gras = true))),
        listOf(translate(Evolutive.PRESCRIPTION_HINT))
    )
}
