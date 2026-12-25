package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Data.TeneurProduit
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Data.toApi
import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Export.ExportData
import fr.vetbrain.vetnutri_mp.Export.FicheAliment
import fr.vetbrain.vetnutri_mp.Export.SectionFiche
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Service.AlimentExcelService
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.instantNow
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreReductions
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreSignificatif
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape

/** Formats d'export du produit fini. */
enum class FormatAlimentFini {
    /** Fichier JSON de l'application : s'importe dans une autre base, bibliographie comprise. */
    VETNUTRI,
    /** Tableur, au format de l'import CSV des aliments. */
    TABLEUR,
    /** Fiche à lire ou à remettre. */
    FICHE
}

/** Produit fini prêt à être écrit par la plateforme. */
sealed interface ExportAlimentFini {
    val nomFichier: String

    data class Json(val enveloppe: ApiEnvelope, override val nomFichier: String) : ExportAlimentFini
    data class Csv(val texte: String, override val nomFichier: String) : ExportAlimentFini
    data class Pdf(val donnees: ExportData, override val nomFichier: String) : ExportAlimentFini
}

internal fun exporterAlimentFini(r: ResultatFabrication, aliment: AlimentEv, format: FormatAlimentFini): ExportAlimentFini {
    val base = nomFichierAliment(aliment.nom.orEmpty())
    return when (format) {
        FormatAlimentFini.VETNUTRI -> ExportAlimentFini.Json(
                ApiEnvelope(
                        version = "2.0.0",
                        generatedAtEpochMs = instantNow().toEpochMilliseconds(),
                        animals = emptyList(),
                        foods = listOf(aliment.toApi()),
                        biblioRefs = aliment.biblioRefs.map { it.toApi() }
                ),
                "$base.json"
        )
        FormatAlimentFini.TABLEUR -> ExportAlimentFini.Csv(AlimentExcelService().exportToCsv(listOf(aliment)), "$base.csv")
        FormatAlimentFini.FICHE -> ExportAlimentFini.Pdf(
                ExportData(animal = null, ration = null, reference = null, title = aliment.nom.orEmpty(), fiche = ficheAlimentFini(r, aliment)),
                "$base.pdf"
        )
    }
}

/** Nom de fichier tiré du nom de l'aliment, sans accent ni caractère réservé. */
internal fun nomFichierAliment(nom: String): String =
        Recherche.normaliser(nom)
                .map { if (it.isLetterOrDigit() && it.code < 128) it else '-' }.joinToString("")
                .replace(Regex("-+"), "-").trim('-').take(80).ifEmpty { "aliment" }

/** Matières premières par part décroissante du mélange de départ. */
internal fun ingredientsFabrication(r: ResultatFabrication): String =
        r.recette.filter { it.part > 0.0 }.sortedByDescending { it.part }.joinToString { "${it.matiere.nom} ${pourcent(nombre(it.part, 2))}" }

/**
 * Fiche du produit fini. Elle dit aussi ce qui n'est pas conforme et ce qui n'est pas renseigné :
 * lue seule, loin de l'écran, elle ne doit pas passer pour un aliment validé.
 */
internal fun ficheAlimentFini(r: ResultatFabrication, aliment: AlimentEv): FicheAliment {
    val config = r.configuration
    val sections = mutableListOf<SectionFiche>()
    sections += SectionFiche(translate("fabrication.fiche.ingredients"), ingredientsFabrication(r), remarque = translate("fabrication.fiche.ingredientsAide"))

    // --- Composition : les teneurs gardées dans l'aliment, par famille
    fun ligne(t: TeneurProduit): List<String> {
        val unite = t.nutriment.ue.displayName
        return listOf(
                nomTraduitNutriment(t.nutriment) + if (t.partielle) " *" else "",
                nombreSignificatif(t.valeur) + " " + unite,
                if (r.energie > 0.0) nombreSignificatif(t.valeur / r.energie * 1000.0) + " " + unite else "",
                pourcent(nombre(t.retention * 100.0, if (t.retention > 0.99) 1 else 0))
        )
    }
    val gardees = r.teneurs.filter { it.nutriment in aliment.valMap && it.sansPerte > 0.0 }
    val familles = listOf<Pair<String, (TeneurProduit) -> Boolean>>(
            "constituants" to { it.nutriment is NutrientMain },
            "mineraux" to { it.nutriment is NutrientMacro || it.nutriment is NutrientMin },
            "vitamines" to { it.nutriment is NutrientVitam },
            "lipides" to { it.nutriment is NutrientLipid },
            "acidesAmines" to { it.nutriment is AAEnum }
    )
    val entetes = listOf("nutriment", "pour100g", "pour1000kcal", "conserve").map { translate("fabrication.fiche.$it") }
    val classees = familles.map { (cle, critere) -> cle to gardees.filter(critere) }
    val autres = gardees - classees.flatMap { it.second }.toSet()
    (classees + ("autres" to autres)).filter { it.second.isNotEmpty() }.forEach { (cle, lignes) ->
        sections += SectionFiche(
                translate("fabrication.fiche.$cle"), entetes = entetes,
                lignes = lignes.sortedWith(compareBy({ it.nutriment.coef }, { nomTraduitNutriment(it.nutriment) })).map(::ligne),
                remarque = if (lignes.any { it.partielle }) translate("fabrication.fiche.partielle") else ""
        )
    }

    // --- Quantité par jour, donné seul
    r.conformites.groupBy { it.reference }.forEach { (reference, lignes) ->
        val k = lignes.map { it.k }.distinct()
        sections += SectionFiche(
                translate("fabrication.fiche.quantites", reference.nom),
                entetes = listOf(translate("fabrication.fiche.poids")) + k.map { "K " + nombre(it, 2) },
                lignes = lignes.groupBy { it.poids }.map { (poids, parK) ->
                    listOf(nombre(poids, 1) + " kg") + k.map { x -> parK.firstOrNull { it.k == x }?.let { nombre(it.quantite, 0) } ?: "" }
                },
                remarque = translate("fabrication.fiche.quantitesAide")
        )
    }

    // --- Fabrication
    sections += SectionFiche(
            translate("fabrication.fiche.fabrication"),
            entetes = listOf("etape", "milieu", "duree", "produitMax", "humidite").map { translate("fabrication.fiche.$it") },
            lignes = r.bilan.map { b ->
                val e = config.procede.etapes[b.etape]
                listOf("${b.etape + 1}. ${nomEtape(e)}", nombre(e.consigne, 1) + " °C", nombre(e.dureeTotale, 1) + " min",
                        nombre(r.profil.temperatureMax(b.etape), 1) + " °C", pourcent(nombre(b.humidite, 1)))
            }
    )

    // --- Bactéries : une lecture pédagogique, dite comme telle
    sections += SectionFiche(
            translate("fabrication.bacteries.titre"),
            entetes = listOf("bacterie", "reductions", "objectif").map { translate("fabrication.fiche.$it") },
            lignes = r.bacteries.germes.map { g ->
                listOf(translate("fabrication.germe.${g.germe.name}"), nombreReductions(g.total), g.objectif?.let { nombre(it, 1) } ?: "")
            },
            remarque = translate("fabrication.bacteries.pedagogique")
    )
    val stockage = config.conservation
    if (stockage.agit) sections += SectionFiche(
            translate("fabrication.conservation.resultat", nombre(stockage.mois, 1), nombre(stockage.temperature, 0)),
            entetes = listOf("nutriment", "pour100g", "finConservation").map { translate("fabrication.fiche.$it") },
            lignes = gardees.filter { it.retentionConservation < 1.0 }.sortedBy { it.retentionConservation }.map { t ->
                val unite = " " + t.nutriment.ue.displayName
                listOf(nomTraduitNutriment(t.nutriment), nombreSignificatif(t.valeur) + unite, nombreSignificatif(t.enFinDeConservation) + unite)
            },
            remarque = translate("fabrication.conservation.resultatAide")
    )

    // --- Ce qui reste à corriger ou à vérifier
    val manques = r.seuilsManques.map { nomTraduitNutriment(it.seuil.nutriment) + " · " + translate("multiration.niveau.${it.seuil.niveau.name}") + " (${it.seuil.reference.nom})" }.distinct()
    val pertesSaisies = config.cinetiques.filter { it.agit && it.perteSaisie }
            .map { FabricationAlimentViewModel.nomNutrimentDe(it.nutriment) }
            .let { if (it.isEmpty()) emptyList() else listOf(translate("fabrication.fiche.pertesSaisies", it.joinToString())) }
    val avis = r.avis.filter { it.alerte }.map { translate("fabrication.avis.${it.cle}", *it.arguments.toTypedArray()) }
    sections += SectionFiche(
            translate("fabrication.fiche.verifier"),
            texte = (listOf(
                    if (manques.isEmpty()) translate("fabrication.fiche.conforme", r.seuils.size.toString())
                    else translate("fabrication.fiche.manques", manques.size.toString(), r.seuils.size.toString(), manques.joinToString())
            ) + avis + pertesSaisies).joinToString("\n"),
            remarque = translate("fabrication.fiche.portee")
    )
    if (aliment.biblioRefs.isNotEmpty()) sections += SectionFiche(
            translate("fabrication.fiche.sources"), texte = aliment.biblioRefs.joinToString("\n") { it.completeRef.ifBlank { it.toString() } }
    )

    val especes = config.references.map { it.espece }.distinct().joinToString { it.translateEnum().lowercase() }
    return FicheAliment(
            translate("fabrication.fiche.sousTitre", especes, nombre(r.energie, 0), nombre(r.humidite, 1), aliment.lastUpdateDate ?: ""),
            sections
    )
}
