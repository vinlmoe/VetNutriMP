package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourcesThermiquesTest {

    private fun defaut(n: NutrientVitam) = CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == n.label }

    /** z (°C) d'une énergie d'activation (kJ/mol) autour d'une température (°C). */
    private fun z(energie: Double, temperature: Double): Double = (temperature + 273.15).let { t -> ln(10.0) * 8.314e-3 * t * t / energie }

    @Test
    fun chaqueConstanteProposeeEtActive_aUnePublication() {
        val sans = SourcesThermiques.traces(CinetiqueNutriment.PAR_DEFAUT).filter { it.sansSource }.map { "${it.nutriment} ${it.parametre}" }
        // z de la vitamine E : aucune publication retrouvée, l'écran le signale
        assertEquals(listOf("${NutrientVitam.VITE.label} Z"), sans)
    }

    @Test
    fun valeursProposees_seRetrouventDansLesChiffresPublies() {
        val kcal = 4.184
        // Énergies d'activation publiées → z proposé
        assertEquals(defaut(NutrientVitam.VITC).z, z(41.0 * kcal, 121.1), 0.5)
        assertEquals(defaut(NutrientVitam.VITB6).z, z(29.8 * kcal, 121.1), 0.5)
        assertTrue(defaut(NutrientVitam.VITB5).z in z(38.0 * kcal, 121.1)..z(20.0 * kcal, 121.1))
        // Constantes de vitesse publiées → D
        assertEquals(defaut(NutrientVitam.VITB2).dReference!!, ln(10.0) / 4.26e-3, 5.0)
        assertEquals(defaut(NutrientVitam.VITB2).z, 50.0 / log10(2.12e-2 / 7.05e-4), 1.0)
        // Vitamine A : six laits gardés 15 min à 121 °C, UI/L avant et après (Sachdeva et al., 2021, tableau 2)
        val laits = listOf(325.0 to 206.0, 332.0 to 162.0, 336.0 to 147.0, 2838.0 to 2261.0, 2809.0 to 1906.0, 2809.0 to 1581.0).map { (avant, apres) -> 15.0 / log10(avant / apres) }
        listOf(NutrientVitam.VITA, NutrientVitam.RETINOL).forEach { n ->
            assertEquals(121.0, defaut(n).temperatureReference, n.label)
            assertEquals(exp(laits.sumOf { ln(it) } / laits.size), defaut(n).dReference!!, 1.0, n.label)
        }
        assertTrue(laits.min() in 41.0..43.0 && laits.max() in 150.0..154.0, "$laits")
        assertTrue(defaut(NutrientVitam.VITB5).dReference!! in 38.0 * 60..40.0 * 60)
        // Thiamine : entre les deux séries de l'aliment pour chat (45 → 90 min)
        val seriesChat = listOf(5.11 to 2.96, 5.11 to 2.53).map { (debut, fin) -> 45.0 / log10(debut / fin) }
        assertTrue(defaut(NutrientVitam.VITB1).dReference!! in seriesChat.min()..seriesChat.max(), seriesChat.toString())
        // Pertes d'extrusion dans l'intervalle publié
        assertTrue(defaut(NutrientVitam.VITA).perteExtrusion in 20.0..65.0)
        assertTrue(defaut(NutrientVitam.VITB9).perteExtrusion in 14.0..30.0)
        // Yang et al. (2020), vitamines non enrobées : reste (%) après extrusion à 100, 140 et 180 °C
        mapOf(NutrientVitam.VITD to listOf(74, 53, 40), NutrientVitam.VITK to listOf(7, 6, 12), NutrientVitam.VITB2 to listOf(99, 88, 90),
                NutrientVitam.VITB5 to listOf(99, 84, 86), NutrientVitam.VITB6 to listOf(74, 78, 72)).forEach { (n, reste) ->
            assertTrue(100.0 - defaut(n).perteExtrusion in reste.min().toDouble()..reste.max().toDouble(), n.label)
        }
    }

    /** Une stabilité mesurée a sa source, comme une perte. */
    @Test
    fun absenceDePerteMesuree_aUnePublication() {
        listOf(NutrientVitam.VITB9, NutrientVitam.VITB12).forEach { n ->
            val d = SourcesThermiques.traces(defaut(n)).first { it.parametre == ParametreCinetique.D }
            assertNull(d.valeur)
            assertTrue(!d.modifiee && d.appuis.map { it.publication.id } == listOf("dainton2023"), n.label)
            // Une perte à la chaleur saisie par l'utilisateur n'a plus cette source
            assertTrue(SourcesThermiques.traces(defaut(n).copy(dReference = 60.0)).first { it.parametre == ParametreCinetique.D }.sansSource)
        }
        assertTrue(SourcesThermiques.traces(defaut(NutrientVitam.VITK)).none { it.parametre == ParametreCinetique.D })
    }

    @Test
    fun valeurChangee_perdSaPublicationMaisPasLesAutres() {
        val thiamine = defaut(NutrientVitam.VITB1)
        val traces = SourcesThermiques.traces(thiamine.copy(dReference = 120.0)).associateBy { it.parametre }
        val d = traces.getValue(ParametreCinetique.D)
        assertTrue(d.sansSource && d.modifiee)
        assertEquals(165.0, d.proposee)
        assertEquals(listOf("ariahu2000"), traces.getValue(ParametreCinetique.Z).appuis.map { it.publication.id })
        // Changer la température de référence change aussi le sens de D
        assertTrue(SourcesThermiques.traces(thiamine.copy(temperatureReference = 115.0)).first { it.parametre == ParametreCinetique.D }.sansSource)
    }

    @Test
    fun referenceCitee_justifieLaValeurSaisie() {
        val dosage = BiblioRef(uuid = "ref", firstAuthor = "Labo", year = 2026, completeRef = "Rapport de dosage")
        val c = defaut(NutrientVitam.VITB1).copy(dReference = 120.0, biblioRefId = "ref", note = "lot 12")
        val d = SourcesThermiques.traces(c, mapOf("ref" to dosage)).first { it.parametre == ParametreCinetique.D }
        assertFalse(d.sansSource)
        assertEquals(dosage, d.citation)
        assertEquals("lot 12", d.note)
        // Référence supprimée de la base : la valeur redevient sans source
        assertTrue(SourcesThermiques.traces(c).first { it.parametre == ParametreCinetique.D }.sansSource)
    }

    @Test
    fun perteSaisie_remplaceLesSourcesEtSeJustifieParUneReference() {
        val dosage = BiblioRef(uuid = "ref", firstAuthor = "Labo", year = 2026, completeRef = "Rapport de dosage")
        val totale = defaut(NutrientVitam.VITB1).copy(mode = ModePerte.TOTALE, perteTotale = 40.0)
        val t = SourcesThermiques.traces(totale).single()
        assertEquals(ParametreCinetique.PERTE to 40.0, t.parametre to t.valeur)
        assertTrue(t.sansSource)
        assertFalse(SourcesThermiques.traces(totale.copy(biblioRefId = "ref"), mapOf("ref" to dosage)).single().sansSource)
        // Par étape, les constantes des autres étapes gardent leurs publications
        val parEtape = SourcesThermiques.traces(defaut(NutrientVitam.VITB1).copy(mode = ModePerte.PAR_ETAPE, pertesEtapes = mapOf("a" to 5.0)))
        assertEquals(ParametreCinetique.PERTE, parEtape.first().parametre)
        assertNull(parEtape.first().valeur)
        assertTrue(parEtape.drop(1).isNotEmpty() && parEtape.drop(1).none { it.sansSource })
    }

    @Test
    fun nutrimentAjoute_estSansSource() {
        val traces = SourcesThermiques.traces(CinetiqueNutriment("inconnu", dReference = 500.0))
        assertEquals(listOf(ParametreCinetique.D, ParametreCinetique.Z), traces.map { it.parametre })
        assertTrue(traces.all { it.sansSource && it.proposee == null })
    }

    @Test
    fun parPublication_regroupeLesConstantes() {
        val groupes = SourcesThermiques.parPublication(SourcesThermiques.traces(CinetiqueNutriment.PAR_DEFAUT))
        val chat = assertNotNull(groupes.entries.firstOrNull { it.key.id == "denoya2014" })
        assertEquals(setOf(NutrientVitam.VITB1.label), chat.value.map { it.first.nutriment }.toSet())
        val extrusion = groupes.entries.first { it.key.id == "yang2020" }.value.map { it.first.nutriment to it.first.parametre }
        assertTrue(NutrientVitam.VITK.label to ParametreCinetique.PRESSAGE in extrusion && NutrientVitam.VITB6.label to ParametreCinetique.EXTRUSION in extrusion)
        // Une publication donnée pour comparaison n'est la source d'aucune constante
        assertNull(groupes.keys.firstOrNull { it.id == "simpson1993" })
        // Un nutriment désactivé n'est pas utilisé par le calcul
        assertTrue(SourcesThermiques.traces(CinetiqueNutriment.PAR_DEFAUT.map { it.copy(active = false) }).isEmpty())
    }

    @Test
    fun publications_adressesEtReferences() {
        val publications = (SourcesThermiques.APPUIS + SourcesThermiques.F0 + SourcesThermiques.P70).map { it.publication }.distinct()
        assertEquals(publications.size, publications.map { it.id }.distinct().size)
        publications.forEach { p ->
            assertTrue(p.adresse.startsWith("https://") && p.titre.isNotBlank(), p.id)
            val ref = p.versBiblioRef("u", "")
            assertTrue(p.titre in ref.completeRef && (p.doi ?: p.adresse) in ref.completeRef && ref.firstAuthor.isNotBlank(), p.id)
        }
        assertEquals("Hamm, Lund (1978)", publications.first { it.id == "hamm1978" }.citationCourte)
        assertEquals(SourcesThermiques.APPUIS.size, SourcesThermiques.APPUIS.map { it.cle }.distinct().size)
    }

    /** Même présentation qu'une référence importée par DOI (`CrossRefService`) : nom de famille seul, puis « (année). ». */
    @Test
    fun referenceCopiee_presenteeCommeUnImportParDoi() {
        val publications = SourcesThermiques.parPublication(SourcesThermiques.traces(CinetiqueNutriment.PAR_DEFAUT)).keys
        val wilkinson = SourcesThermiques.APPUIS.first { it.publication.id == "wilkinson1981" }.publication.versBiblioRef("u", "")
        assertEquals("Wilkinson", wilkinson.firstAuthor)
        assertEquals(
                "Wilkinson S. A., Earle M. D., Cleland A. C. (1981). Kinetics of vitamin A degradation in beef liver puree on heat processing. " +
                        "Journal of Food Science, 46(1), 32. DOI: 10.1111/j.1365-2621.1981.tb14523.x",
                wilkinson.completeRef
        )
        publications.forEach { p ->
            val ref = p.versBiblioRef("u", "")
            assertFalse('.' in ref.firstAuthor || ".." in ref.completeRef, ref.firstAuthor + " / " + ref.completeRef)
        }
        // Auteur et année introuvables : rien d'inventé
        val sansAuteur = publications.first { it.id == "regimes" }.versBiblioRef("u", "")
        assertEquals("Auteur inconnu", sansAuteur.firstAuthor)
        assertEquals(BiblioRef.EMPTY.year, sansAuteur.year)
        assertEquals("Rao M. A., Lee C. Y., Katz J., Cooley H. J. (1981)", publications.first { it.id == "pois1981" }.citationCourte)
    }

    /** Vitamines naturelles : D tirés des constantes de vitesse (par min) du tableau 2.3 de Villota et Hawkes (2007), pages 165 et 168-169. */
    @Test
    fun formesNaturelles_plusFragilesQueCellesDUnPremelange() {
        /** D à 121,1 °C par la droite d'Arrhenius des vitesses mesurées. */
        fun d(vararg vitesses: Pair<Double, Double>): Double {
            val x = vitesses.map { 1.0 / (it.first + 273.15) }
            val y = vitesses.map { ln(it.second) }
            val pente = x.indices.sumOf { (x[it] - x.average()) * (y[it] - y.average()) } / x.sumOf { (it - x.average()) * (it - x.average()) }
            return ln(10.0) / exp(y.average() + pente * (1.0 / 394.25 - x.average()))
        }
        assertEquals(770.0, d(133.0 to 0.0083, 118.0 to 0.0025, 105.0 to 0.0006), 10.0)
        val pyridoxamine = d(133.0 to 0.0187, 118.0 to 0.0064, 105.0 to 0.0021)
        val pyridoxal = d(133.0 to 0.0266, 118.0 to 0.0092, 105.0 to 0.0040)
        assertEquals(290.0, pyridoxamine, 10.0)
        assertEquals(190.0, pyridoxal, 10.0)
        assertTrue(maxOf(pyridoxamine, pyridoxal) < defaut(NutrientVitam.VITB6).dReference!! / 5.0)
        // 5-méthyltétrahydrofolate : solution à pH 7 et jus de tomate, avec ou sans oxygène
        listOf(d(150.0 to 1.63, 140.0 to 1.12, 120.0 to 0.488, 110.0 to 0.242), d(150.0 to 3.18, 140.0 to 1.65, 120.0 to 0.638, 110.0 to 0.3),
                d(130.0 to 1.065, 121.0 to 0.792, 110.0 to 0.508, 100.0 to 0.374), d(130.0 to 0.488, 121.0 to 0.353, 110.0 to 0.259, 100.0 to 0.16))
                .forEach { assertTrue(it in 2.5..7.0, "$it") }
        assertEquals(35.0, ln(10.0) / 0.0683, 2.0)
        // Chaque vitamine de l'avis a sa source
        listOf(NutrientVitam.VITE, NutrientVitam.VITB6, NutrientVitam.VITB9, NutrientVitam.VITB12).forEach { n ->
            assertTrue(SourcesThermiques.appuis(n.label).any { it.publication.id == "villota2007" }, n.label)
        }
    }

    @Test
    fun reperes_suiventLeProcede() {
        fun cles(p: ProcedeFabrication, mois: Double = 0.0) = SourcesThermiques.reperes(p, ConservationProduit(mois)).map { it.cle }
        val croquettes = cles(procedeType(ProcedeType.CROQUETTES), 12.0)
        assertTrue(listOf("reglement", "bacteries", "bacteriesExtrusion", "activiteEau", "conservationCroquettes", "conservationB1").all { it in croquettes }, "$croquettes")
        val humide = cles(procedeType(ProcedeType.HUMIDE))
        assertTrue("penetration" in humide && listOf("activiteEau", "conservationCroquettes", "bacteriesExtrusion", "congelation").none { it in humide }, "$humide")
        assertTrue("congelation" in cles(ProcedeFabrication(4.0, listOf(EtapeFabrication(type = TypeEtape.CONGELATION, consigne = -30.0, duree = 100.0)))))
        assertEquals(croquettes.size, croquettes.distinct().size)
        // Chaque vitesse de perte au stockage a sa publication
        (VitesseConservation.PAR_DEFAUT + VitesseConservation.HUMIDE).forEach { v -> assertTrue(SourcesThermiques.CONSERVATION.any { v.nutriment in it.nutriments }, v.nutriment) }
        val publications = SourcesThermiques.reperes(procedeType(ProcedeType.CROQUETTES), ConservationProduit(12.0)).map { it.publication }.distinct()
        assertEquals(publications.size, publications.map { it.id }.distinct().size)
        publications.forEach { assertTrue(it.adresse.startsWith("https://") && it.titre.isNotBlank(), it.id) }
    }
}
