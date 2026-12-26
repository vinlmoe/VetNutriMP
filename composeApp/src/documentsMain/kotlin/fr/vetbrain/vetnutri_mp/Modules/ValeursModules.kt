package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrientRegistry
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Localization.traduireRace
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.View.nomVariable
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/**
 * Valeur d'une consultation, sous le nom ([cle]) qui l'appelle dans un document : « poids »,
 * « ration2.couverture », « PROTEINE.1000kcal ». [texte] null : non renseignée.
 */
internal data class ValeurModule(
    val cle: String, val description: String, val texte: String?, val valeur: Double? = null, val unite: String = ""
)

/** Nutriments proposés dans un document : ceux de l'application, puis les personnalisés de la base. */
internal fun tousLesNutriments(): List<Nutrient> {
    val connus = nutrimentsDeLApplication()
    val noms = connus.mapTo(HashSet()) { it.label }
    return connus + CustomNutrientRegistry.all().filter { it.label !in noms }.sortedBy { it.label }
}

private fun texteOuNull(t: String?): String? = t?.trim()?.takeIf { it.isNotEmpty() }

private fun nombreDe(cle: String, description: String, x: Double?, unite: String = "", decimales: Int? = null, suffixe: String = ""): ValeurModule {
    val connu = x?.takeIf { it.isFinite() }
    // Deux décimales au plus : « 4 kg » plutôt que « 4,00 kg »
    return ValeurModule(cle, description, connu?.let { avecUnite(nombre(it, decimales, zeros = decimales != 2) + suffixe, unite) }, connu, unite)
}

/** Valeurs de la consultation, de sa première ration, puis de chaque ration sous « rationN. ». */
internal fun DossierConsultation.valeurs(): List<ValeurModule> = buildList {
    val troupeau = animal.typesTroupeau != null
    val espece = animal.getEspece().takeUnless { troupeau }
    fun texte(cle: String, description: String, t: String?) = add(ValeurModule(cle, description, texteOuNull(t)))
    texte("animal", translate("documents.valeur.animal"), animal.nom)
    texte("dossier", translate("documents.valeur.dossier"), animal.id)
    texte("espece", translate("documents.valeur.espece"), espece?.translateEnum())
    texte("race", translate("documents.valeur.race"), animal.race.takeIf { it.isNotBlank() }?.let { traduireRace(it, espece) })
    texte("sexe", translate("documents.valeur.sexe"), animal.sexe()?.takeUnless { troupeau }?.translateEnum())
    texte("naissance", translate("documents.valeur.naissance"), animal.birthdate?.let { dateLongue(it) })
    texte("age", translate("documents.valeur.age"), age(animal.birthdate, consultation.date))
    texte("proprietaire", translate("documents.valeur.proprietaire"), animal.ownerName)
    texte("resume", translate("documents.valeur.resume"), animal.summary)
    texte("date", translate("documents.valeur.date"), consultation.date?.let { dateLongue(it) })
    texte("date_courte", translate("documents.valeur.dateCourte"), consultation.date?.let { dateCourte(it) })
    texte("objet", translate("documents.valeur.objet"), consultation.objectConsult)
    texte("observation", translate("documents.valeur.observation"), consultation.observation)
    texte("compte_rendu", translate("documents.valeur.compteRendu"), consultation.cRendu)
    texte("anamnese", translate("documents.valeur.anamnese"), consultation.prescriptionAnamnese)
    texte("examen_clinique", translate("documents.valeur.examenClinique"), consultation.prescriptionExamenClinique)
    texte("facteur_cle", translate("documents.valeur.facteurCle"), consultation.prescriptionFacteurNutritionnelClef)
    texte("ordonnance", translate("documents.valeur.ordonnance"), texteOrdonnance())
    texte("conseils", translate("documents.valeur.conseils"), texteConseils())
    texte("notes", translate("documents.valeur.notes"), consultation.prescriptionAdditionalText)
    add(nombreDe("poids", translate("documents.valeur.poids"), consultation.weight.nonNul(), "kg", 2))
    add(nombreDe("poids_ideal", translate("documents.valeur.poidsIdeal"), consultation.idealWeight.nonNul(), "kg", 2))
    add(nombreDe("nec", translate("documents.valeur.nec"), consultation.BCS?.toDouble().nonNul(), "", 0, "/9"))
    add(nombreDe("mcs", translate("documents.valeur.mcs"), consultation.MCS?.toDouble().nonNul(), "", 0))
    add(nombreDe("masse_grasse", translate("documents.valeur.masseGrasse"), consultation.bodyFat.nonNul(), "%", 1))
    texte("variables", translate("documents.valeur.variables"), consultation.suppVarp.mapNotNull { v ->
        val variable = v.variable ?: return@mapNotNull null
        v.varue?.let { "${nomVariable(variable)} = ${nombre(it, 4, zeros = false)}" }
    }.sortedBy { Recherche.normaliser(it) }.joinToString(" ; "))
    texte("referentiel", translate("documents.valeur.referentiel"), referentiel)
    texte("referentiels_maladie", translate("documents.valeur.referentielsMaladie"), referentielsMaladie.joinToString(" ; "))
    texte("mots_cles", translate("documents.valeur.motsCles"), motsCles.joinToString(" ; "))
    add(nombreDe("nombre_rations", translate("documents.valeur.nombreRations"), rations.size.toDouble(), "", 0))
    texte("aujourdhui", translate("documents.valeur.aujourdhui"), dateLongue(Clock.System.todayIn(TimeZone.currentSystemDefault())))
    if (rations.isNotEmpty()) addAll(valeursRation(0))
    rations.indices.forEach { i ->
        valeursRation(i).mapTo(this) {
            it.copy(cle = "ration${i + 1}.${it.cle}", description = translate("documents.valeur.deLaRation", it.description, (i + 1).toString()))
        }
    }
}

private fun Double?.nonNul(): Double? = this?.takeIf { it != 0.0 }

/** Toutes les valeurs, même absentes de cette ration : un modèle de document sert à plusieurs animaux. */
private fun DossierConsultation.valeursRation(i: Int): List<ValeurModule> = buildList {
    val a = analyses.getOrNull(i)
    val b = a?.bilan
    add(ValeurModule("ration", translate("documents.valeur.ration"), texteOuNull(rations[i].name)))
    add(nombreDe("quantite", translate("documents.valeur.quantite"), rations[i].alimentMutableList.sumOf { it.quantite }, "g", 0))
    add(nombreDe("poids_calcul", translate("documents.valeur.poidsCalcul"), b?.poids, "kg", 2))
    add(nombreDe("poids_metabolique", translate("documents.valeur.poidsMetabolique"), b?.poidsMetabolique, "", 1))
    add(nombreDe("besoin_entretien", translate("documents.valeur.besoinEntretien"), b?.besoinEntretien, "kcal", 0))
    add(nombreDe("coefficient", translate("documents.valeur.coefficient"), b?.coefficient, "", 2))
    add(nombreDe("besoin_apres_k", translate("documents.valeur.besoinApresK"), b?.besoinApresK, "kcal", 0))
    add(nombreDe("energie_additionnelle", translate("documents.valeur.energieAdditionnelle"), b?.energieAdditionnelle, "kcal", 0))
    add(nombreDe("besoin", translate("documents.valeur.besoin"), b?.besoin, "kcal", 0))
    add(nombreDe("energie", translate("documents.valeur.energie"), b?.apport, "kcal", 0))
    add(nombreDe("couverture", translate("documents.valeur.couverture"), b?.couverture, "%", 0))
    add(nombreDe("densite", translate("documents.valeur.densite"), b?.densite, "kcal/kg", 0))
    val nutriments = tousLesNutriments().filter { it != NutrientMain.ENERGIE }
    val lignes = a?.lignes.orEmpty().associateBy { it.etiquette }
    val pourMille = a?.exprimer(Expression.ENTRETIEN).orEmpty().associateBy { it.etiquette }
    fun apport(cle: String, description: String, l: LigneAnalyse?): ValeurModule = when {
        l == null || l.sansDonnee -> ValeurModule(cle, description, translate("documents.statut.nonRenseigne"), null, l?.unite.orEmpty())
        !l.valeur.isFinite() -> ValeurModule(cle, description, null, null, l.unite)
        else -> ValeurModule(cle, description, avecUnite(l.apportEcrit(), l.unite), l.valeur, l.unite)
    }
    nutriments.mapTo(this) { apport(it.label, nomTraduitNutriment(it), lignes[it.label]) }
    nutriments.mapTo(this) { apport("${it.label}.1000kcal", translate("documents.valeur.pour1000kcal", nomTraduitNutriment(it)), pourMille[it.label]) }
    nutriments.mapTo(this) {
        ValeurModule(
            "${it.label}.statut", translate("documents.valeur.statut", nomTraduitNutriment(it)),
            lignes[it.label]?.statutEcrit() ?: translate("documents.statut.nonRenseigne")
        )
    }
}

/** Valeur nommée, sans tenir compte de la casse ; null si ce nom n'existe pas. */
internal fun List<ValeurModule>.nommee(cle: String): ValeurModule? =
    firstOrNull { it.cle == cle } ?: firstOrNull { it.cle.equals(cle, ignoreCase = true) }

/** « Vouliez-vous dire : poids, poids_ideal ? », ou rien. */
internal fun suggestion(cle: String, cles: List<String>): String {
    val seuil = maxOf(2, cle.length / 4)
    val proches = cles.map { it to distance(cle.lowercase(), it.lowercase()) }.filter { it.second <= seuil }.sortedBy { it.second }.take(3)
    return if (proches.isEmpty()) "" else " " + translate("documents.erreur.suggestion", proches.joinToString(", ") { it.first })
}

/** Nombre de lettres à changer, ajouter ou retirer pour passer d'un mot à l'autre. */
private fun distance(a: String, b: String): Int {
    var ligne = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val suivante = IntArray(b.length + 1)
        suivante[0] = i
        for (j in 1..b.length) {
            suivante[j] = minOf(ligne[j] + 1, suivante[j - 1] + 1, ligne[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        ligne = suivante
    }
    return ligne[b.length]
}
