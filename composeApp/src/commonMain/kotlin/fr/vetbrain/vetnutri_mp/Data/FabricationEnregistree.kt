package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Une matière première saisie. NaN : champ illisible, null : champ vide. */
data class MatiereSaisie(
        val aliment: AlimentEv,
        val min: Double? = null,
        val max: Double? = null,
        val cible: Double? = null,
        val prix: Double? = null,
        /** Étape d'incorporation ; null (ou étape disparue) : la première. */
        val etapeId: String? = null
) {
    val valable: Boolean
        get() = listOf(min, max, cible, prix).all { it == null || (it.isFinite() && it >= 0.0) } &&
                (min ?: 0.0) <= (max ?: 100.0) && (max ?: 100.0) <= 100.0 && (cible ?: 0.0) <= 100.0
}

/** Saisie de l'écran de fabrication d'un aliment complet. */
data class ParametresFabrication(
        /** Animaux à nourrir : seuls l'espèce, les référentiels, la grille et les seuils ignorés servent. */
        val animaux: ParametresExploration = ParametresExploration(),
        val matieres: List<MatiereSaisie> = emptyList(),
        val procede: ProcedeFabrication = procedeType(ProcedeType.CROQUETTES),
        val cinetiques: List<CinetiqueNutriment> = CinetiqueNutriment.PAR_DEFAUT,
        val mode: ModeFormule = ModeFormule.PROCHE_RECETTE,
        val energie: ModeEnergie = ModeEnergie.EQUATION_COMPLET,
        val margeSecurite: Double = 0.0,
        val tailleLot: Double = 100.0,
        val conservation: ConservationProduit = ConservationProduit(),
        val contaminationDepart: Double = AnalyseBacteries.CONTAMINATION_PROPOSEE
)

/** Rang de l'étape où entre une matière. */
fun ParametresFabrication.rangEtape(m: MatiereSaisie): Int =
        procede.etapes.indexOfFirst { it.id == m.etapeId }.coerceAtLeast(0)

/**
 * Étape d'incorporation proposée : une graisse ou une huile se met à l'enrobage quand il y en a un
 * (trop de matière grasse empêche l'expansion à l'extrusion), le reste au début.
 */
fun etapeProposee(aliment: AlimentEv, etapes: List<EtapeFabrication>): String? =
        etapes.firstOrNull { it.type == TypeEtape.ENROBAGE && (aliment.valMap[NutrientMain.LIPIDE]?.value ?: 0.0) >= 80.0 }?.id
                ?: etapes.firstOrNull()?.id

// --- Enregistrement --------------------------------------------------------------------------------

@Serializable
data class MatiereJson(
        val alimentId: String,
        val min: Double? = null,
        val max: Double? = null,
        val cible: Double? = null,
        val prix: Double? = null,
        val etapeId: String? = null
)

@Serializable
data class EtapeJson(
        val id: String,
        val type: String,
        val nom: String = "",
        val consigne: Double? = null,
        val montee: Double? = null,
        val duree: Double? = null,
        val inertie: Double? = null,
        val humiditeSortie: Double? = null,
        /** Absent d'une fabrication d'avant : produit homogène, comme elle a été calculée. */
        val retard: Double? = 1.0,
        val tempsCongelation: Double? = null
)

@Serializable
data class MesureJson(val temps: Double, val temperature: Double)

@Serializable
data class CinetiqueJson(
        val nutriment: String,
        val dReference: Double? = null,
        val temperatureReference: Double? = null,
        val z: Double? = null,
        val perteExtrusion: Double? = null,
        val fiabilite: String = FiabiliteCinetique.SAISIE.name,
        val active: Boolean = true,
        val biblioRefId: String? = null,
        val note: String = "",
        val modePerte: String = ModePerte.CALCULEE.name,
        val perteTotale: Double? = null,
        val pertesEtapes: Map<String, Double> = emptyMap(),
        val pertePressage: Double? = 0.0
)

/**
 * Fabrication enregistrée dans la même table que les explorations (MULTI_RATION_EXPLORATIONS, JSON
 * libre) : [nature] les distingue, et chaque écran ne montre que les siennes.
 */
@Serializable
data class FabricationJson(
        val nature: String = NATURE,
        val version: Int = 1,
        val espece: String = "CHIEN",
        val referenceIds: List<String> = emptyList(),
        val poidsDe: String = "5",
        val poidsA: String = "30",
        val poidsPas: String = "5",
        val kDe: String = "0.8",
        val kA: String = "1.2",
        val kPas: String = "0.1",
        val besoinsIgnores: Set<String> = emptySet(),
        val ignorerOptimax: Boolean = true,
        val matieres: List<MatiereJson> = emptyList(),
        val temperatureInitiale: Double? = 20.0,
        val etapes: List<EtapeJson> = emptyList(),
        val mesures: List<MesureJson> = emptyList(),
        val etapeMesures: String? = null,
        val cinetiques: List<CinetiqueJson> = emptyList(),
        val mode: String = ModeFormule.PROCHE_RECETTE.name,
        val energie: String = ModeEnergie.EQUATION_COMPLET.name,
        val margeSecurite: Double? = 0.0,
        val tailleLot: Double? = 100.0,
        /** Absents d'une fabrication d'avant : jugée à la sortie de l'usine, comme elle a été calculée. */
        val conservationMois: Double? = 0.0,
        val conservationTemperature: Double? = ConservationProduit.TEMPERATURE_REFERENCE,
        val contaminationDepart: Double? = AnalyseBacteries.CONTAMINATION_PROPOSEE
) {
    fun versJson(): String = format.encodeToString(serializer(), this)

    companion object {
        const val NATURE = "FABRICATION"

        private val format = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun depuisJson(json: String): FabricationJson = format.decodeFromString(serializer(), json)

        /** Une fabrication, et non une configuration d'exploration des rations. */
        fun estFabrication(exploration: ExplorationEnregistree): Boolean =
                try {
                    format.decodeFromString(NatureJson.serializer(), exploration.configurationJson).nature == NATURE
                } catch (e: SerializationException) {
                    false
                }
    }
}

@Serializable
private data class NatureJson(val nature: String = "")

/** Un nombre illisible (NaN) s'enregistre comme un champ vide : le JSON ne connaît pas NaN. */
private fun Double?.fini(): Double? = this?.takeIf { it.isFinite() }

fun ParametresFabrication.versJson(): FabricationJson =
        FabricationJson(
                espece = animaux.espece.name,
                referenceIds = animaux.referenceIds.toList(),
                poidsDe = animaux.poidsDe, poidsA = animaux.poidsA, poidsPas = animaux.poidsPas,
                kDe = animaux.kDe, kA = animaux.kA, kPas = animaux.kPas,
                besoinsIgnores = animaux.besoinsIgnores,
                ignorerOptimax = animaux.ignorerOptimax,
                matieres = matieres.map { MatiereJson(it.aliment.uuid, it.min.fini(), it.max.fini(), it.cible.fini(), it.prix.fini(), it.etapeId) },
                temperatureInitiale = procede.temperatureInitiale.fini(),
                etapes = procede.etapes.map {
                    EtapeJson(it.id, it.type.name, it.nom, it.consigne.fini(), it.montee.fini(), it.duree.fini(), it.inertie.fini(), it.humiditeSortie.fini(), it.retard.fini(), it.tempsCongelation.fini())
                },
                mesures = procede.mesures.map { MesureJson(it.temps, it.temperature) },
                etapeMesures = procede.etapeMesures,
                cinetiques = cinetiques.map {
                    CinetiqueJson(it.nutriment, it.dReference.fini(), it.temperatureReference.fini(), it.z.fini(), it.perteExtrusion.fini(), it.fiabilite.name, it.active,
                            it.biblioRefId, it.note, it.mode.name, it.perteTotale.fini(), it.pertesEtapes.filterValues { v -> v.isFinite() }, it.pertePressage.fini())
                },
                mode = mode.name,
                energie = energie.name,
                margeSecurite = margeSecurite.fini(),
                tailleLot = tailleLot.fini(),
                conservationMois = conservation.mois.fini(),
                conservationTemperature = conservation.temperature.fini(),
                contaminationDepart = contaminationDepart.fini()
        )

/**
 * JSON enregistré → saisie. Renvoie aussi le nombre de référentiels et d'aliments introuvables
 * dans la base actuelle, qui sont ignorés.
 */
fun FabricationJson.versParametres(aliments: Map<String, AlimentEv>, referencesConnues: Set<String>): Triple<ParametresFabrication, Int, Int> {
    val references = referenceIds.filter { it in referencesConnues }.toSet()
    val trouvees = matieres.mapNotNull { m ->
        aliments[m.alimentId]?.let { MatiereSaisie(it, m.min, m.max, m.cible, m.prix, m.etapeId) }
    }
    val defaut = ParametresFabrication()
    val parametres = ParametresFabrication(
            animaux = ParametresExploration(
                    espece = Espece.entries.firstOrNull { it.name == espece } ?: Espece.CHIEN,
                    referenceIds = references,
                    poidsDe = poidsDe, poidsA = poidsA, poidsPas = poidsPas,
                    kDe = kDe, kA = kA, kPas = kPas,
                    besoinsIgnores = besoinsIgnores,
                    ignorerOptimax = ignorerOptimax
            ),
            matieres = trouvees,
            procede = ProcedeFabrication(
                    temperatureInitiale ?: Double.NaN,
                    etapes.mapNotNull { e ->
                        val type = TypeEtape.entries.firstOrNull { it.name == e.type } ?: return@mapNotNull null
                        EtapeFabrication(e.id.ifBlank { genUUID() }, type, e.nom, e.consigne ?: Double.NaN, e.montee ?: Double.NaN,
                                e.duree ?: Double.NaN, e.inertie ?: Double.NaN, e.humiditeSortie, e.retard ?: Double.NaN, e.tempsCongelation)
                    },
                    mesures.map { MesureTemperature(it.temps, it.temperature) },
                    etapeMesures
            ),
            cinetiques = cinetiques.map { c ->
                CinetiqueNutriment(
                        c.nutriment, c.dReference, c.temperatureReference ?: Double.NaN, c.z ?: Double.NaN, c.perteExtrusion ?: Double.NaN,
                        FiabiliteCinetique.entries.firstOrNull { it.name == c.fiabilite } ?: FiabiliteCinetique.SAISIE, c.active,
                        c.biblioRefId, c.note,
                        ModePerte.entries.firstOrNull { it.name == c.modePerte } ?: ModePerte.CALCULEE, c.perteTotale, c.pertesEtapes, c.pertePressage ?: Double.NaN
                )
            },
            mode = ModeFormule.entries.firstOrNull { it.name == mode } ?: defaut.mode,
            energie = ModeEnergie.entries.firstOrNull { it.name == energie } ?: defaut.energie,
            margeSecurite = margeSecurite ?: Double.NaN,
            tailleLot = tailleLot ?: Double.NaN,
            conservation = ConservationProduit(conservationMois ?: Double.NaN, conservationTemperature ?: Double.NaN),
            contaminationDepart = contaminationDepart ?: Double.NaN
    )
    return Triple(parametres, referenceIds.size - references.size, matieres.size - trouvees.size)
}
