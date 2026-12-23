package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FabricationEnregistreeTest {

    private fun aliment(id: String) = AlimentEv(uuid = id, nom = "Aliment $id")

    private val parametres = procedeType(ProcedeType.HUMIDE).let { procede ->
        ParametresFabrication(
                animaux = ParametresExploration(espece = Espece.CHAT, referenceIds = setOf("r1", "r2"), poidsDe = "3", poidsA = "5", poidsPas = "1",
                        besoinsIgnores = setOf("NA"), ignorerOptimax = false),
                matieres = listOf(
                        MatiereSaisie(aliment("a"), min = 10.0, max = 60.0, cible = 40.0, prix = 1.5, etapeId = procede.etapes[1].id),
                        MatiereSaisie(aliment("b"))
                ),
                procede = procede,
                cinetiques = CinetiqueNutriment.PAR_DEFAUT.map { it.copy(z = it.z + 1.0, biblioRefId = "ref", note = "dosage du lot 12") },
                mode = ModeFormule.MOINDRE_COUT,
                energie = ModeEnergie.SOMME_MATIERES,
                margeSecurite = 5.0,
                tailleLot = 250.0
        )
    }

    private fun enregistree(json: String) = ExplorationEnregistree("u", "nom", "CHAT", json, 0L)

    @Test
    fun allerRetour_redonneLaMemeSaisie() {
        val json = parametres.versJson().versJson()
        val (relue, references, aliments) = FabricationJson.depuisJson(json).versParametres(listOf("a", "b").associateWith { aliment(it) }, setOf("r1", "r2"))
        assertEquals(0, references)
        assertEquals(0, aliments)
        assertEquals(parametres.procede, relue.procede)
        assertEquals(parametres.cinetiques, relue.cinetiques)
        assertEquals(parametres.matieres.map { it.copy(aliment = aliment("x")) }, relue.matieres.map { it.copy(aliment = aliment("x")) })
        assertEquals(listOf("a", "b"), relue.matieres.map { it.aliment.uuid })
        assertEquals(parametres.copy(matieres = emptyList()), relue.copy(matieres = emptyList()))
    }

    @Test
    fun pertesSaisies_gardeesEtUneAncienneFabricationSeRelit() {
        val etape = parametres.procede.etapes[2].id
        val saisies = parametres.cinetiques.mapIndexed { i, c ->
            when (i) {
                0 -> c.copy(mode = ModePerte.TOTALE, perteTotale = 42.5)
                1 -> c.copy(mode = ModePerte.PAR_ETAPE, pertesEtapes = mapOf(etape to 12.0))
                else -> c
            }
        }
        fun relire(json: String) = FabricationJson.depuisJson(json).versParametres(emptyMap(), emptySet()).first.cinetiques
        val json = parametres.copy(cinetiques = saisies).versJson().versJson()
        assertEquals(saisies, relire(json))
        // Champs absents d'une fabrication enregistrée avant la saisie des pertes
        val ancien = parametres.versJson().versJson().replace(Regex(""","modePerte":"CALCULEE"(,"perteTotale":null)?,"pertesEtapes":\{}"""), "")
        assertFalse("modePerte" in ancien || "pertesEtapes" in ancien, ancien.take(1500))
        assertEquals(parametres.cinetiques, relire(ancien))
        // Une saisie illisible reste à compléter
        val vide = parametres.copy(cinetiques = listOf(saisies[0].copy(perteTotale = Double.NaN)))
        assertFalse(relire(vide.versJson().versJson()).single().valable)
    }

    /** Une fabrication d'avant le facteur de retard se recalcule exactement comme elle l'avait été. */
    @Test
    fun retardEtMesures_gardesEtAbsentsDUneAncienneFabrication() {
        val sterilisation = parametres.procede.etapes.first { it.type == TypeEtape.STERILISATION }
        val procede = parametres.procede.copy(mesures = listOf(MesureTemperature(0.0, 30.3), MesureTemperature(5.0, 45.5)), etapeMesures = sterilisation.id)
        fun relire(json: String) = FabricationJson.depuisJson(json).versParametres(emptyMap(), emptySet()).first
        val json = parametres.copy(procede = procede).versJson().versJson()
        assertEquals(procede, relire(json).procede)

        val ancien = json.replace(Regex(""","retard":[0-9.]+"""), "").replace(Regex(""","pertePressage":[0-9.]+"""), "")
                .replace(Regex(""","mesures":\[[^\]]*\],"etapeMesures":"[^"]*""""), "")
        assertFalse("retard" in ancien || "pertePressage" in ancien || "esures" in ancien, ancien.take(1500))
        val relue = relire(ancien)
        assertTrue(relue.procede.etapes.all { it.retard == 1.0 } && relue.procede.mesures.isEmpty() && relue.procede.etapeMesures == null)
        assertTrue(relue.cinetiques.all { it.pertePressage == 0.0 })
        // Un champ vidé reste à compléter, il ne redevient pas 1
        val vide = parametres.copy(procede = procede.copy(etapes = listOf(sterilisation.copy(retard = Double.NaN))))
        assertEquals(setOf(ErreurEtape.RETARD), erreursEtape(relire(vide.versJson().versJson()).procede.etapes.single()).toSet())
    }

    @Test
    fun alimentOuReferentielDisparu_estCompteEtIgnore() {
        val (relue, references, aliments) = parametres.versJson().versParametres(mapOf("b" to aliment("b")), setOf("r2"))
        assertEquals(1, references)
        assertEquals(1, aliments)
        assertEquals(setOf("r2"), relue.animaux.referenceIds)
        assertEquals(listOf("b"), relue.matieres.map { it.aliment.uuid })
    }

    @Test
    fun saisieIllisible_sEnregistreCommeUnChampVide() {
        val etapes = parametres.procede.etapes
        val p = parametres.copy(procede = parametres.procede.copy(etapes = listOf(etapes[0].copy(consigne = Double.NaN))),
                matieres = listOf(MatiereSaisie(aliment("a"), min = Double.NaN)), tailleLot = Double.NaN)
        val relue = FabricationJson.depuisJson(p.versJson().versJson()).versParametres(mapOf("a" to aliment("a")), emptySet()).first
        assertTrue(relue.procede.etapes.single().consigne.isNaN())
        assertTrue(relue.tailleLot.isNaN())
        assertNull(relue.matieres.single().min)
    }

    @Test
    fun natureDistingueLaFabricationDeLExploration() {
        assertTrue(FabricationJson.estFabrication(enregistree(parametres.versJson().versJson())))
        assertFalse(FabricationJson.estFabrication(enregistree(ParametresExploration().versJson().versJson())))
        assertFalse(FabricationJson.estFabrication(enregistree("illisible")))
    }

    @Test
    fun graisse_entreALEnrobage() {
        val etapes = procedeType(ProcedeType.CROQUETTES).etapes
        val huile = aliment("huile").apply { setNutrient(NutrientMain.LIPIDE, 100.0) }
        assertEquals(TypeEtape.ENROBAGE, etapes.first { it.id == etapeProposee(huile, etapes) }.type)
        assertEquals(etapes.first().id, etapeProposee(aliment("riz"), etapes))
        // Sans enrobage, tout entre au début
        val humide = procedeType(ProcedeType.HUMIDE).etapes
        assertEquals(humide.first().id, etapeProposee(huile, humide))
    }

    @Test
    fun saisieDUneMatiere_bornesVerifiees() {
        assertTrue(MatiereSaisie(aliment("a")).valable)
        assertTrue(MatiereSaisie(aliment("a"), min = 10.0, max = 10.0).valable)
        assertFalse(MatiereSaisie(aliment("a"), min = 20.0, max = 10.0).valable)
        assertFalse(MatiereSaisie(aliment("a"), max = 120.0).valable)
        assertFalse(MatiereSaisie(aliment("a"), prix = Double.NaN).valable)
        assertFalse(MatiereSaisie(aliment("a"), cible = -1.0).valable)
    }

    /** Une fabrication d'avant la conservation est jugée à la sortie de l'usine, comme elle l'avait été. */
    @Test
    fun conservationEtCongelation_gardeesEtAbsentesDUneAncienneFabrication() {
        val etape = EtapeFabrication("g", TypeEtape.CONGELATION, consigne = -30.0, duree = 200.0, tempsCongelation = 168.5)
        val p = parametres.copy(procede = parametres.procede.copy(etapes = listOf(etape)), conservation = ConservationProduit(12.0, 25.0), contaminationDepart = 2.0)
        fun relire(json: String) = FabricationJson.depuisJson(json).versParametres(emptyMap(), emptySet()).first
        val json = p.versJson().versJson()
        relire(json).let { r ->
            assertEquals(p.procede, r.procede)
            assertEquals(p.conservation, r.conservation)
            assertEquals(2.0, r.contaminationDepart)
        }
        val ancien = json.replace(Regex(""","(conservationMois|conservationTemperature|contaminationDepart|tempsCongelation)":[0-9.]+"""), "")
        assertFalse("onservation" in ancien || "ongelation\":" in ancien, ancien.take(1500))
        val relue = relire(ancien)
        assertEquals(ConservationProduit(), relue.conservation)
        assertEquals(AnalyseBacteries.CONTAMINATION_PROPOSEE, relue.contaminationDepart)
        assertNull(relue.procede.etapes.single().tempsCongelation)
        // Un champ vidé reste à compléter
        assertFalse(relire(p.copy(conservation = ConservationProduit(Double.NaN)).versJson().versJson()).conservation.valable)
    }
}
