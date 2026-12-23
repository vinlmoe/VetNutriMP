package fr.vetbrain.vetnutri_mp.Data

import kotlin.math.exp
import kotlin.math.pow

// Réduction des principales bactéries par la chaleur et objectifs réglementaires. Calcul pur, à but
// pédagogique : il ne remplace ni la validation d'un barème, ni les analyses, ni un plan HACCP.
// Valeurs, sources et limites : docs/FABRICATION_ALIMENT_COMPLET.tex.

/**
 * Une bactérie suivie. [d] : minutes à [temperatureReference] °C au cœur pour en détruire 90 %
 * (une réduction décimale) ; [z] : °C qui divisent D par 10. Sous [temperatureMinimale], rien n'est
 * compté : les valeurs n'y ont pas été mesurées et la bactérie peut même s'y multiplier.
 */
enum class GermeCible(
        val d: Double,
        val temperatureReference: Double,
        val z: Double,
        /** Réductions décimales visées d'habitude ; null : pas d'objectif publié retrouvé. */
        val objectif: Double?,
        val temperatureMinimale: Double = 55.0,
        /** Forme résistante, que seule une stérilisation détruit. */
        val spore: Boolean = false
) {
    SALMONELLA(2.1, 65.0, 6.57, 7.0),
    LISTERIA(2.4, 65.0, 6.25, 6.0),
    ECOLI(1.3, 65.0, 6.92, 6.0),
    CAMPYLOBACTER(2.22, 55.0, 4.6, null),
    /** 2,45 min à 121,1 °C pour douze réductions : mêmes constantes que le F0. */
    BOTULINUM(2.45 / 12.0, ProfilThermique.TREF_F0, ProfilThermique.Z_F0, 12.0, Double.NEGATIVE_INFINITY, spore = true)
}

/** Ce que devient une bactérie au cours du procédé. */
data class ReductionGerme(
        val germe: GermeCible,
        /** Réductions décimales à chaque étape, au point le plus froid du produit. */
        val parEtape: List<Double>,
        /** Objectif qui s'applique à ce produit ; null : aucun. */
        val objectif: Double?,
        /** Une étape chaude n'a pas pu être comptée : le total est un minimum. */
        val incomplet: Boolean = false
) {
    val total: Double
        get() = parEtape.sum()
    /** Null : pas d'objectif, ou total trop bas pour conclure alors qu'une étape manque. */
    val atteint: Boolean?
        get() = objectif?.let { if (total >= it) true else if (incomplet) null else false }
}

/** Catégorie du produit selon le règlement (UE) n° 142/2011, annexe XIII, chapitre II. */
enum class CategorieReglementaire {
    /** Stérilisé dans un emballage fermé. */
    CONSERVE,
    /** Chauffé, sans être stérilisé : croquettes, granulés, produits pasteurisés. */
    TRANSFORME,
    /** Jamais chauffé. */
    CRU
}

enum class EtatObjectif {
    ATTEINT, NON_ATTEINT,
    /** Critère sur le produit fini : seule une analyse le vérifie. */
    PAR_ANALYSE
}

/** Un objectif du règlement : [cle] désigne un texte `fabrication.bacteries.objectif.…`. */
data class ObjectifReglementaire(val cle: String, val etat: EtatObjectif, val arguments: List<String> = emptyList())

data class AnalyseBacteries(
        val categorie: CategorieReglementaire,
        val germes: List<ReductionGerme>,
        val objectifs: List<ObjectifReglementaire>,
        /** Étapes chaudes où le produit est trop sec pour que les valeurs s'appliquent : non comptées. */
        val etapesSeches: List<Int>,
        /** Matières qui entrent après le traitement et n'en reçoivent qu'une partie. */
        val matieresPeuTraitees: List<String>,
        /** Salmonelles supposées au départ (log10 UFC/g). */
        val contaminationDepart: Double
) {
    /** Salmonelles attendues dans les 125 g d'un contrôle (cinq prélèvements de 25 g). */
    val salmonellesAttendues: Double
        get() = MASSE_CONTROLEE * 10.0.pow(contaminationDepart - germes.first { it.germe == GermeCible.SALMONELLA }.total)

    /** Probabilité qu'au moins un des cinq prélèvements soit positif (répartition au hasard). */
    val risqueControle: Double
        get() = 1.0 - exp(-salmonellesAttendues)

    companion object {
        /** Cinq prélèvements de 25 g. */
        const val MASSE_CONTROLEE = 125.0

        /** Au-delà, un nombre de réductions n'a plus de sens mesurable : il s'écrit « plus de 12 ». */
        const val REDUCTIONS_MONTREES = 12.0

        /** Hypothèse de départ (log10 UFC/g), modifiable. */
        const val CONTAMINATION_PROPOSEE = 3.0

        /** Humidité (%) sous laquelle une étape n'est pas comptée : à sec, les salmonelles résistent bien plus. */
        const val HUMIDITE_MINIMALE = 20.0

        /** Température (°C) à atteindre dans tout le produit pour un aliment transformé. */
        const val TEMPERATURE_TRANSFORME = 90.0

        /** Cœur (°C) à partir duquel un produit est dit chauffé. */
        private const val CHAUFFE = 60.0

        fun categorie(profil: ProfilThermique): CategorieReglementaire = when {
            profil.etapes.any { it.type == TypeEtape.STERILISATION } -> CategorieReglementaire.CONSERVE
            profil.points.any { it.produit >= CHAUFFE } -> CategorieReglementaire.TRANSFORME
            else -> CategorieReglementaire.CRU
        }

        /**
         * Humidité (%) du produit pendant chaque étape. Le bilan de matière la donne ; sans formule,
         * ce sont les humidités visées, null avant la première connue. Un produit qui sèche est
         * compté à sa sortie, la plus sèche ; dans une extrudeuse, l'eau ne part qu'à la filière.
         */
        fun humidites(etapes: List<EtapeFabrication>, bilan: List<BilanMatiere>?): List<Double?> {
            if (bilan != null) return etapes.indices.map { i -> if (etapes[i].type == TypeEtape.EXTRUSION) bilan[i].humiditeAvantEvaporation else bilan[i].humidite }
            var courante: Double? = null
            return etapes.map { e ->
                val avant = courante
                courante = e.humiditeSortie ?: courante
                if (e.type == TypeEtape.EXTRUSION) listOfNotNull(avant, courante).maxOrNull() else courante
            }
        }

        /**
         * [matieres] : nom et rang de l'étape d'entrée de chaque matière de la formule. Une humidité
         * inconnue est comptée comme suffisante.
         */
        fun analyser(
                profil: ProfilThermique,
                humidites: List<Double?>,
                matieres: List<Pair<String, Int>> = emptyList(),
                contaminationDepart: Double = CONTAMINATION_PROPOSEE
        ): AnalyseBacteries {
            val categorie = categorie(profil)
            val assezHumide = profil.etapes.indices.map { (humidites.getOrNull(it) ?: 100.0) >= HUMIDITE_MINIMALE }
            val seches = profil.etapes.indices.filter { !assezHumide[it] && profil.temperatureMax(it) >= CHAUFFE }
            val germes = GermeCible.entries.map { g ->
                val minutes = minutesEfficaces(profil, g)
                ReductionGerme(g, minutes.mapIndexed { i, m -> if (assezHumide[i]) m / g.d else 0.0 },
                        g.objectif.takeIf { !g.spore || categorie == CategorieReglementaire.CONSERVE }, incomplet = seches.isNotEmpty())
            }
            val salmonelles = germes.first { it.germe == GermeCible.SALMONELLA }
            val visee = salmonelles.objectif ?: 0.0
            return AnalyseBacteries(
                    categorie, germes, objectifs(categorie, profil),
                    etapesSeches = seches,
                    matieresPeuTraitees = if (salmonelles.total < visee) emptyList()
                    else matieres.filter { (_, etape) -> salmonelles.parEtape.drop(etape).sum() < visee }.map { it.first },
                    contaminationDepart = contaminationDepart
            )
        }

        private fun objectifs(categorie: CategorieReglementaire, profil: ProfilThermique): List<ObjectifReglementaire> {
            fun etat(atteint: Boolean) = if (atteint) EtatObjectif.ATTEINT else EtatObjectif.NON_ATTEINT
            val maximum = profil.points.maxOf { it.produit }
            return when (categorie) {
                CategorieReglementaire.CONSERVE -> listOf(
                        ObjectifReglementaire("fc3", etat(profil.f0 >= ProfilThermique.F0_MINIMAL), listOf(formaterQuantite(profil.f0)))
                )
                CategorieReglementaire.TRANSFORME -> listOf(
                        ObjectifReglementaire("t90", etat(maximum >= TEMPERATURE_TRANSFORME), listOf(formaterQuantite(maximum))),
                        ObjectifReglementaire("salmonelles", EtatObjectif.PAR_ANALYSE),
                        ObjectifReglementaire("enterobacteriesTransforme", EtatObjectif.PAR_ANALYSE)
                )
                CategorieReglementaire.CRU -> listOf(
                        ObjectifReglementaire("salmonelles", EtatObjectif.PAR_ANALYSE),
                        ObjectifReglementaire("enterobacteriesCru", EtatObjectif.PAR_ANALYSE)
                )
            }
        }

        /** Minutes équivalentes à la température de référence, étape par étape, au cœur ; rien sous la température minimale. */
        private fun minutesEfficaces(profil: ProfilThermique, g: GermeCible): DoubleArray {
            val total = DoubleArray(profil.etapes.size)
            profil.points.zipWithNext().forEach { (a, b) ->
                if (a.etape != b.etape) return@forEach
                val haut = maxOf(a.produit, b.produit)
                val bas = minOf(a.produit, b.produit)
                if (haut <= g.temperatureMinimale) return@forEach
                // Part du segment, pris droit, au-dessus de la température minimale
                val part = if (bas >= g.temperatureMinimale) 1.0 else (haut - g.temperatureMinimale) / (haut - bas)
                total[a.etape] += ProfilThermique.tempsEquivalent((b.temps - a.temps) * part, maxOf(bas, g.temperatureMinimale), haut, g.temperatureReference, g.z)
            }
            return total
        }
    }
}
