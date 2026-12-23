package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain

/**
 * Chaleur que le produit reçoit à une étape (kWh pour le lot) ; négative : chaleur à lui retirer.
 * C'est la chaleur utile, sans les pertes des machines, ni l'eau et l'emballage chauffés avec lui.
 */
data class ChaleurEtape(
        /** Changement de température du produit. */
        val produit: Double,
        /** Évaporation de l'eau retirée. */
        val evaporation: Double
) {
    val total: Double
        get() = produit + evaporation
}

/** Température (°C) du produit après la filière de l'étape [i], d'après l'eau vraiment évaporée ; null si ce n'est pas une extrusion. */
fun temperatureApresFiliere(profil: ProfilThermique, bilan: List<BilanMatiere>, i: Int): Double? {
    val b = bilan.getOrNull(i) ?: return null
    if (profil.etapes[i].type != TypeEtape.EXTRUSION) return null
    return temperatureApresDetente(profil.temperatureMoyenne(i, sortie = true), b.humiditeAvantEvaporation, b.humidite)
}

/** Constituants d'un aliment pour [proprietesThermiques] ; null si protéines ou lipides manquent. */
fun compositionThermique(aliment: AlimentEv): CompositionProduit? {
    fun valeur(vararg nutriments: NutrientMain): Double? = nutriments.firstNotNullOfOrNull { aliment.valMap[it]?.value }?.takeIf { it.isFinite() && it >= 0.0 }
    val eau = humiditeMatiere(aliment) ?: return null
    val proteines = valeur(NutrientMain.PROTEINE) ?: return null
    val lipides = valeur(NutrientMain.LIPIDE) ?: return null
    val fibres = valeur(NutrientMain.CELLULOSE) ?: 0.0
    val cendres = valeur(NutrientMain.CENDRE) ?: 0.0
    // Amidon et sucres : ce qui reste, comme l'extractif non azoté
    val glucides = valeur(NutrientMain.ENA) ?: (100.0 - eau - proteines - lipides - fibres - cendres).coerceAtLeast(0.0)
    return CompositionProduit(eau, proteines, lipides, glucides, fibres, cendres).takeIf { it.valable }
}

/**
 * Chaleur échangée à chaque étape, par conservation de l'énergie : ce qui sort (produit et vapeur)
 * moins ce qui entre (produit et matières ajoutées, prises à la température initiale). La glace qui se
 * forme dégage de la chaleur ([enthalpie]). Null pour une étape de congélation qui finit avant que le
 * cœur ait gelé : la part déjà prise en glace n'est pas connue.
 *
 * [composition] : produit fini ; seule son humidité change d'une étape à l'autre.
 */
fun bilanChaleur(profil: ProfilThermique, bilan: List<BilanMatiere>, composition: CompositionProduit, temperatureInitiale: Double): List<ChaleurEtape?> {
    /** Chaleur contenue (kJ) dans [masse] kg à [humidite] %, comptée depuis 0 °C. */
    fun contenue(masse: Double, humidite: Double, temperature: Double): Double = masse * enthalpie(composition.avecHumidite(humidite), temperature)
    val eauSeule = CompositionProduit(100.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    fun eau(masse: Double, temperature: Double) = if (masse == 0.0) 0.0 else masse * enthalpie(eauSeule, temperature.coerceAtLeast(0.0))

    return bilan.mapIndexed { i, b ->
        val debut = (if (i > 0) temperatureApresFiliere(profil, bilan, i - 1) else null) ?: profil.temperatureMoyenne(i, sortie = false)
        val fin = profil.temperatureMoyenne(i, sortie = true)
        if (profil.etapes[i].gele && profil.temperatureSortie(i) > POINT_CONGELATION - 1.0) return@mapIndexed null
        val ajouts = b.entrees.sumOf { contenue(it.masse, if (it.masse > 0.0) 100.0 * it.eau / it.masse else 0.0, temperatureInitiale) } + eau(b.eauAjoutee, temperatureInitiale)
        val avant = bilan.getOrNull(i - 1)?.let { contenue(it.masse, it.humidite, debut) } ?: 0.0
        // À la filière, l'eau s'évapore après l'étape, avec la chaleur du produit : rien à fournir de plus
        val detente = profil.etapes[i].type == TypeEtape.EXTRUSION
        val retiree = if (detente) 0.0 else b.eauRetiree
        val masse = if (detente) b.masse + b.eauRetiree else b.masse
        val humidite = if (detente) b.humiditeAvantEvaporation else b.humidite
        ChaleurEtape(
                produit = (contenue(masse, humidite, fin) + eau(retiree, fin) - avant - ajouts) / KJ_PAR_KWH,
                evaporation = retiree * chaleurEvaporation(fin) / KJ_PAR_KWH
        )
    }
}

private const val KJ_PAR_KWH = 3600.0
