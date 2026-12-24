package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Localization.deuxPoints
import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrient
import fr.vetbrain.vetnutri_mp.Enumer.MainNutrientEnum
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientEnergy
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientOther
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Utils.NutrientUtils
import fr.vetbrain.vetnutri_mp.Utils.TextUtils

/** Utilitaires d'analyse nutritionnelle d'une ration (totaux, ratios, sélection par préférences). */

/**
 * Vérifie si un nutriment est un ratio (ne doit pas être multiplié par la quantité)
 */
private fun estNutrimentRatio(nutriment: Nutrient): Boolean {
    // Seuls les vrais ratios (unite vide : KNA, CAP, O6O3, ZNCU, PROTP, nonOsPP) doivent passer
    // par le calcul de ratio global. Les NutrientAnalysis à valeur absolue (nonOsPhos/nonOsProt en
    // %, MethCys/PhenTyr en g) doivent être sommés comme un nutriment normal.
    return estNutrimentAnalysisRatio(nutriment)
}

/**
 * Calcule la quantité totale d'un nutriment dans une ration
 * Utilise getNutrientWithComplementary pour être cohérent avec le reste du système
 */
private suspend fun calculerQuantiteTotaleNutriment(
    ration: Ration,
    nutriment: Nutrient,
    equationRepository: EquationSource? = null,
    referenceEv: ReferenceEv? = null
): Double {
    var total = 0.0
    for (aliment in ration.alimentMutableList) {
        val valeur = if (equationRepository != null) {
            // Utiliser getNutrientWithComplementary pour être cohérent avec le reste du système
            aliment.getNutrientWithComplementary(
                nutrient = nutriment,
                equationRepository = equationRepository,
                referenceEv = referenceEv
            )
        } else {
            // Fallback sur getNutrient si pas de paramètres pour équations complémentaires
            aliment.getNutrient(nutriment)
        }
        if (valeur != null) {
            val contribution = (valeur * aliment.quantite) / 100.0
            total += contribution
        }
    }
    return total
}

/**
 * Vérifie si un nutriment est associé à une équation de type ratio
 */
private fun estNutrimentRatio(
    nutriment: Nutrient,
    referenceEv: ReferenceEv?
): Boolean {
    // PRIORITÉ 1: Vérifier si c'est un vrai ratio de NutrientAnalysis (unite vide). Les
    // NutrientAnalysis à valeur absolue (nonOsPhos/nonOsProt en %, MethCys/PhenTyr en g) ne sont
    // PAS des ratios : ils doivent être sommés comme un nutriment normal.
    if (estNutrimentAnalysisRatio(nutriment)) {
        return true
    }

    // PRIORITÉ 2: Vérifier dans les équations de la ReferenceEv
    referenceEv?.equationsNut?.forEach { eq ->
        if (eq.nutrient == nutriment && eq.ratio == true) {
            return true
        }
    }

    return false
}

/**
 * Calcule le ratio global d'une ration en utilisant les équations complémentaires de type ratio
 */
private suspend fun calculerRatioGlobalRation(
    ration: Ration,
    nutriment: Nutrient,
    equationRepository: EquationSource,
    referenceEv: ReferenceEv?
): Double {
    // Trouver l'équation complémentaire de type ratio pour ce nutriment
    val equation = findRatioEquation(nutriment, referenceEv)

    if (equation != null) {
        // Utiliser l'équation pour calculer le ratio avec les quantités totales de la ration
        val resultat = fr.vetbrain.vetnutri_mp.Utils.EquationEvaluator.evaluerBesoinNutritionnelAvecComplementaires(
            expression = equation.equationScript,
            poidsCorps = 0.0, // Pas utilisé pour les ratios
            besoinEnergetique = 0.0, // Pas utilisé pour les ratios
            poidsMetabolique = 0.0, // Pas utilisé pour les ratios
            variablesSupp = emptyList(),
            ration = ration,
            equationRepository = equationRepository,
            referenceEv = referenceEv
        ) ?: 0.0

        return resultat
    }

    // Fallback: calculer directement les ratios selon le type de nutriment
    return when (nutriment) {
        is fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis -> {
            when (nutriment.label) {
                "KNA" -> {
                    // Rapport K/Na = Potassium / Sodium
                    val k = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro.K, equationRepository, referenceEv)
                    val na = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro.NA, equationRepository, referenceEv)
                    if (na > 0) k / na else 0.0
                }
                "CAP" -> {
                    // Rapport Ca/P = Calcium / Phosphore
                    // Utiliser getNutrientWithComplementary pour être cohérent avec le reste du système
                    val ca = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro.CAL, equationRepository, referenceEv)
                    val p = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro.PHOS, equationRepository, referenceEv)
                    if (p > 0) ca / p else 0.0
                }
                "O6O3" -> {
                    // Rapport O6/O3 = Oméga 6 / Oméga 3
                    val o6 = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid.O6, equationRepository, referenceEv)
                    val o3 = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid.O3, equationRepository, referenceEv)
                    if (o3 > 0) o6 / o3 else 0.0
                }
                "ZNCU" -> {
                    // Rapport Zn/Cu = Zinc / Cuivre
                    val zn = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMin.ZN, equationRepository, referenceEv)
                    val cu = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMin.CU, equationRepository, referenceEv)
                    if (cu > 0) zn / cu else 0.0
                }
                "PROTP" -> {
                    // Rapport Protéines/Phosphore
                    val prot = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMain.PROTEINE, equationRepository, referenceEv)
                    val p = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro.PHOS, equationRepository, referenceEv)
                    if (p > 0) prot / p else 0.0
                }
                "nonOsPP" -> {
                    // Ratio Prot/Phos non osseux
                    val nonOsProt = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis.nonOsProt, equationRepository, referenceEv)
                    val nonOsPhos = calculerQuantiteTotaleNutriment(ration, fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis.nonOsPhos, equationRepository, referenceEv)
                    if (nonOsPhos > 0) nonOsProt / nonOsPhos else 0.0
                }
                else -> {
                    0.0
                }
            }
        }
        else -> {
            0.0
        }
    }
}

/**
 * Trouve l'équation complémentaire de type ratio pour un nutriment donné
 */
private fun findRatioEquation(
    nutriment: Nutrient,
    referenceEv: ReferenceEv?
): fr.vetbrain.vetnutri_mp.Data.Equation? {
    // Vérifier dans les équations de la ReferenceEv
    referenceEv?.equationsNut?.forEach { eq ->
        if (eq.nutrient == nutriment && eq.ratio == true) {
            return eq
        }
    }

    return null
}

/** « Poulet : 12.00 (40 %), Riz : NA » : apport et part de chaque ingrédient (null : teneur inconnue). */
private fun decrireContributions(contributions: List<Pair<String, Double?>>, total: Double, valeurConnue: Boolean): String {
    if (!valeurConnue || total <= 0) return translate("analnut.aucuneValeur")
    return contributions.joinToString(", ") { (nom, apport) ->
        "$nom${deuxPoints()} " +
                (apport?.let { "${TextUtils.formatDecimal(it, 2)} (${pourcent(TextUtils.formatDecimal(it / total * 100, 1))})" } ?: "NA")
    }
}

/**
 * Fonction qui analyse une ration et retourne une Map de tous les nutriments avec en clés le label
 * de chaque nutriment et en valeur ValeurNutritionnelle
 *
 * @param ration La ration à analyser
 * @return Map<String, ValeurNutritionnelle> contenant l'analyse nutritionnelle complète
 */
fun analyserValeursNutritionnellesRation(ration: Ration): Map<String, ValeurNutritionnelle> {
    val resultat = mutableMapOf<String, ValeurNutritionnelle>()

    // Obtenir tous les nutriments disponibles
    val tousLesNutriments = obtenirTousLesNutriments()

    // Pour chaque nutriment, calculer sa valeur dans la ration
    tousLesNutriments.forEach { nutriment ->
        val valeurNutritionnelle = calculerValeurNutrimentDansRation(ration, nutriment)
        resultat[nutriment.label] = valeurNutritionnelle
    }

    return resultat
}

/**
 * Variante qui intègre les équations complémentaires par ingrédient via
 * getNutrientWithComplementary
 */
suspend fun analyserValeursNutritionnellesRationAvecEquations(
        ration: Ration,
        equationRepository: EquationSource,
        referenceEv: ReferenceEv? = null
): Map<String, ValeurNutritionnelle> {
    val resultat = mutableMapOf<String, ValeurNutritionnelle>()
    val tousLesNutriments = obtenirTousLesNutriments()

    tousLesNutriments.forEach { nutriment ->
        var valeurTotale = 0.0
        val contributions = mutableListOf<Pair<String, Double?>>()
        var tousLesIngredientsOntUneValeur = true
        var auMoinsUnIngredientAUneValeur = false

        val isRatio = estNutrimentRatio(nutriment, referenceEv)

        if (isRatio) {
            // Pour les ratios, calculer le ratio global de la ration entière
            valeurTotale = calculerRatioGlobalRation(ration, nutriment, equationRepository, referenceEv)
            auMoinsUnIngredientAUneValeur = valeurTotale > 0.0
        } else {
            // Pour les autres nutriments, calculer la somme pondérée des contributions
            ration.alimentMutableList.forEach { alimentRation ->
                val nomIngredient = alimentRation.aliment?.nom ?: translate("analnut.ingredientInconnu")
                val quantiteIngredient = alimentRation.quantite

                // Pour l'énergie, utiliser getEnergie() qui sélectionne correctement equationDEcom ou equationDEraw
                // selon le type d'aliment (COMPLET/COMPLEMENTAIRE vs autres)
                val valeurPour100g: Double? = if (nutriment == NutrientMain.ENERGIE) {
                    // Utiliser getEnergie() qui utilise EquationEvaluator.calculerEnergiePour100g()
                    // pour sélectionner correctement l'équation énergétique du référentiel
                    val energieTotale = alimentRation.getEnergie(referenceEv, equationRepository)
                    // Convertir en valeur pour 100g
                    if (quantiteIngredient > 0.0) {
                        (energieTotale / quantiteIngredient) * 100.0
                    } else {
                        null
                    }
                } else {
                    // Utiliser la logique unifiée: valeur table > 0 sinon équation complémentaire
                    // (évite que 0.0 bloque l'utilisation de l'équation)
                    val valeurCalculee =
                            alimentRation.getNutrientWithComplementary(
                            nutrient = nutriment,
                            equationRepository = equationRepository,
                            referenceEv = referenceEv
                    )
                    valeurCalculee
                }

                if (valeurPour100g != null) {
                    // Alignement avec la logique hors-équations: les AA sont exprimés en % de protéines
                    val contributionIngredient = if (nutriment is AAEnum) {
                        val teneurProteines = alimentRation.aliment?.getNutrient(NutrientMain.PROTEINE) ?: 0.0
                        val valeurAminoAcideEnPourcentAliment = (valeurPour100g * teneurProteines) / 100.0
                        (valeurAminoAcideEnPourcentAliment * quantiteIngredient) / 100.0
                    } else {
                        (valeurPour100g * quantiteIngredient) / 100.0
                    }
                    valeurTotale += contributionIngredient
                    auMoinsUnIngredientAUneValeur = true
                    contributions += nomIngredient to contributionIngredient
                } else {
                    tousLesIngredientsOntUneValeur = false
                    contributions += nomIngredient to null
                }
            }
        }

        val description = decrireContributions(contributions, valeurTotale, auMoinsUnIngredientAUneValeur)

        resultat[nutriment.label] =
                ValeurNutritionnelle(
                        nutriment = nutriment,
                        unite = nutriment.ue,
                        valeur = valeurTotale,
                        description = description,
                        complete = tousLesIngredientsOntUneValeur && auMoinsUnIngredientAUneValeur
                )
    }

    return resultat
}

/**
 * Calcule la valeur d'un nutriment spécifique dans une ration
 *
 * @param ration La ration à analyser
 * @param nutriment Le nutriment à calculer
 * @return ValeurNutritionnelle pour ce nutriment
 */
private fun calculerValeurNutrimentDansRation(
        ration: Ration,
        nutriment: Nutrient
): ValeurNutritionnelle {
    // Pas de dérivation automatique: les analyses (CAP, KNA, ...) ne sont pas calculées ici.
    var valeurTotale = 0.0
    val contributions = mutableListOf<Pair<String, Double?>>()
    var tousLesIngredientsOntUneValeur = true
    var auMoinsUnIngredientAUneValeur = false

    

    if (estNutrimentRatio(nutriment)) {
        // Pour les ratios, on ne peut pas les calculer ici car on n'a pas accès aux équations
        // On retourne 0.0 pour indiquer qu'il faut utiliser la version avec équations
        valeurTotale = 0.0
        auMoinsUnIngredientAUneValeur = false
    } else {
        // Pour les autres nutriments, calculer la somme pondérée
        ration.alimentMutableList.forEach { alimentRation ->
            val nomIngredient = alimentRation.aliment?.nom ?: translate("analnut.ingredientInconnu")
            val quantiteIngredient = alimentRation.quantite

            // Obtenir la valeur du nutriment pour cet ingrédient (pour 100g)
            val valeurNutrimentPour100g = alimentRation.aliment?.getNutrient(nutriment)

            if (valeurNutrimentPour100g != null) {
                // Calculer la contribution pondérée par la quantité
                val contributionIngredient = if (nutriment is AAEnum) {
                    // Pour les acides aminés, les valeurs sont en % de protéines
                    // Il faut multiplier par la teneur en protéines de l'aliment
                    val teneurProteines = alimentRation.aliment?.getNutrient(NutrientMain.PROTEINE) ?: 0.0
                    val valeurAminoAcideEnPourcentAliment = (valeurNutrimentPour100g * teneurProteines) / 100.0
                    val contribution = (valeurAminoAcideEnPourcentAliment * quantiteIngredient) / 100.0
                    contribution
                } else {
                    // Pour les autres nutriments, calcul normal
                    (valeurNutrimentPour100g * quantiteIngredient) / 100.0
                }
                valeurTotale += contributionIngredient

                // Calculer le pourcentage d'apport de cet ingrédient
                auMoinsUnIngredientAUneValeur = true

                // On stocke temporairement la contribution pour calculer les pourcentages après
                contributions += nomIngredient to contributionIngredient
            } else {
                // L'ingrédient n'a pas de valeur pour ce nutriment
                tousLesIngredientsOntUneValeur = false
                contributions += nomIngredient to null
            }
        }
    }

    // Calculer les pourcentages d'apport et construire la description
    val description = decrireContributions(contributions, valeurTotale, auMoinsUnIngredientAUneValeur)

    return ValeurNutritionnelle(
            nutriment = nutriment,
            unite = nutriment.ue,
            valeur = valeurTotale,
            description = description,
            complete = tousLesIngredientsOntUneValeur && auMoinsUnIngredientAUneValeur
    )
}

/**
 * Obtient la liste de tous les nutriments disponibles dans le système
 *
 * @return Liste de tous les nutriments
 */
private fun obtenirTousLesNutriments(): List<Nutrient> {
    val nutriments = mutableListOf<Nutrient>()

    // Ajouter tous les types de nutriments
    nutriments.addAll(NutrientMain.entries)
    nutriments.addAll(NutrientMacro.entries)
    nutriments.addAll(NutrientMin.entries)
    nutriments.addAll(NutrientVitam.entries)
    nutriments.addAll(NutrientLipid.entries)
    nutriments.addAll(NutrientAnalysis.entries)
    nutriments.addAll(AAEnum.entries)
    nutriments.addAll(NutrientOther.entries)
    nutriments.addAll(NutrientEnergy.entries)

    // Ajouter les nutriments personnalisés présents dans les aliments de la ration
    // à l'étape d'analyse (sinon ils restent invisibles dans les résultats).
    // Ici, on garde uniquement ceux connus dans le resolver/registry de la session.
    nutriments.addAll(
            fr.vetbrain.vetnutri_mp.Enumer.CustomNutrientRegistry
                    .all()
                    .filter { custom -> nutriments.none { it.label == custom.label } }
    )

    return nutriments
}

/**
 * Obtient une liste filtrée de nutriments selon les préférences utilisateur
 *
 * @param nutrimentsSelectionnes Liste des labels des nutriments sélectionnés dans les préférences
 * @return Liste des nutriments correspondant aux préférences
 */
fun obtenirNutrimentsSelonPreferences(nutrimentsSelectionnes: List<String>): List<Nutrient> {
    // Obtenir tous les nutriments disponibles
    val tousLesNutriments = obtenirTousLesNutriments()

    // Filtrer selon les préférences (comparaison par label)
    return tousLesNutriments.filter { nutriment ->
        nutrimentsSelectionnes.contains(nutriment.label)
    }
}

/**
 * Obtient une liste filtrée de nutriments selon les préférences utilisateur (version alternative
 * avec enum names)
 *
 * @param nutrimentsSelectionnes Liste des noms d'enum des nutriments sélectionnés dans les
 * préférences
 * @return Liste des nutriments correspondant aux préférences
 */
fun obtenirNutrimentsSelonPreferencesParNom(nutrimentsSelectionnes: List<String>): List<Nutrient> {
    // Obtenir tous les nutriments disponibles
    val tousLesNutriments = obtenirTousLesNutriments()

    // Filtrer selon les préférences (comparaison par label puisque les nutriments sont labelable)
    return tousLesNutriments.filter { nutriment ->
        nutrimentsSelectionnes.contains(nutriment.label)
    }
}

/**
 * Version modifiée de analyserValeursNutritionnellesRation qui ne traite que les nutriments
 * sélectionnés
 *
 * @param ration La ration à analyser
 * @param nutrimentsSelectionnes Liste des labels des nutriments à analyser
 * @return Map<String, ValeurNutritionnelle> contenant uniquement l'analyse des nutriments
 * sélectionnés
 */
suspend fun analyserValeursNutritionnellesRationSelective(
        ration: Ration,
        nutrimentsSelectionnes: List<String>,
        equationRepository: EquationSource? = null,
        referenceEv: ReferenceEv? = null
): Map<String, ValeurNutritionnelle> {
    val resultat = mutableMapOf<String, ValeurNutritionnelle>()

    // Obtenir seulement les nutriments sélectionnés selon les préférences
    val nutrimentsAAnalyser = obtenirNutrimentsSelonPreferences(nutrimentsSelectionnes)

    // Pour chaque nutriment sélectionné, calculer sa valeur dans la ration
    nutrimentsAAnalyser.forEach { nutriment ->
        if (equationRepository != null) {

            // Vérifier si c'est un ratio AVANT de traiter
            val isRatio = estNutrimentRatio(nutriment, referenceEv)

            // Version intégrant les équations complémentaires par ingrédient
            var valeurTotale = 0.0
            val contributions = mutableListOf<Pair<String, Double?>>()
            var tousLesIngredientsOntUneValeur = true
            var auMoinsUnIngredientAUneValeur = false

            if (isRatio) {
                // Pour les ratios, calculer le ratio global de la ration entière

                valeurTotale = calculerRatioGlobalRation(ration, nutriment, equationRepository, referenceEv)
                auMoinsUnIngredientAUneValeur = valeurTotale > 0.0
            } else {
                // Pour les autres nutriments, calculer la somme pondérée des contributions

                ration.alimentMutableList.forEach { alimentRation ->
                val nomIngredient = alimentRation.aliment?.nom ?: translate("analnut.ingredientInconnu")
                val quantiteIngredient = alimentRation.quantite

                // Pour l'énergie, utiliser getEnergie() qui sélectionne correctement equationDEcom ou equationDEraw
                // selon le type d'aliment (COMPLET/COMPLEMENTAIRE vs autres)
                val valeurPour100g: Double? = if (nutriment == NutrientMain.ENERGIE) {
                    // Utiliser getEnergie() qui utilise EquationEvaluator.calculerEnergiePour100g()
                    // pour sélectionner correctement l'équation énergétique du référentiel
                    val energieTotale = alimentRation.getEnergie(referenceEv, equationRepository)
                    // Convertir en valeur pour 100g
                    if (quantiteIngredient > 0.0) {
                        (energieTotale / quantiteIngredient) * 100.0
                    } else {
                        null
                    }
                } else {
                    alimentRation.getNutrientWithComplementary(
                            nutrient = nutriment,
                            equationRepository = equationRepository,
                            referenceEv = referenceEv
                    )
                }

                if (valeurPour100g != null) {
                    val contributionIngredient =
                            if (nutriment is AAEnum) {
                                val teneurProteines =
                                        alimentRation.aliment
                                                ?.getNutrient(NutrientMain.PROTEINE)
                                                ?: 0.0
                                val valeurAA100g =
                                        (valeurPour100g * teneurProteines) / 100.0
                                (valeurAA100g * quantiteIngredient) / 100.0
                            } else {
                                (valeurPour100g * quantiteIngredient) / 100.0
                            }
                    valeurTotale += contributionIngredient
                    auMoinsUnIngredientAUneValeur = true
                    contributions += nomIngredient to contributionIngredient
                } else {
                    tousLesIngredientsOntUneValeur = false
                    contributions += nomIngredient to null
                }
            }
            }

            val description = decrireContributions(contributions, valeurTotale, auMoinsUnIngredientAUneValeur)

            resultat[nutriment.label] =
                    ValeurNutritionnelle(
                            nutriment = nutriment,
                            unite = nutriment.ue,
                            valeur = valeurTotale,
                            description = description,
                            complete =
                                    tousLesIngredientsOntUneValeur && auMoinsUnIngredientAUneValeur
                    )
        } else {
            val valeurNutritionnelle = calculerValeurNutrimentDansRation(ration, nutriment)
            resultat[nutriment.label] = valeurNutritionnelle
        }
    }

    return resultat
}

/**
 * Convertit les préférences d'une espèce en liste de labels de nutriments sélectionnés
 *
 * @param preferencesEspece Les préférences pour l'espèce
 * @return Liste des labels des nutriments sélectionnés
 */
fun convertirPreferencesVersLabelsNutriments(preferencesEspece: PreferencesEspece): List<String> {
    val labelsSelectionnes = mutableListOf<String>()

    // Parcourir chaque catégorie de nutriments dans les préférences
    preferencesEspece.nutrimentsSelectionnes.forEach { (categorieNom, coefsSelectionnes) ->
        // Convertir le nom de catégorie en enum
        val categorie =
                try {
                    MainNutrientEnum.valueOf(categorieNom)
                } catch (e: IllegalArgumentException) {
                    return@forEach // Ignorer les catégories non reconnues
                }

        // Obtenir tous les nutriments de cette catégorie
        val nutrimentsCategorie = NutrientUtils.getNutrientsForCategory(categorie)

        // Filtrer les nutriments sélectionnés et récupérer leurs labels
        coefsSelectionnes.forEach { coefSelectionne ->
            val nutrimentTrouve = nutrimentsCategorie.find { it.coef == coefSelectionne }
            nutrimentTrouve?.let { nutriment -> labelsSelectionnes.add(nutriment.label) }
        }
    }

    return labelsSelectionnes.distinct() // Éliminer les doublons éventuels
}
