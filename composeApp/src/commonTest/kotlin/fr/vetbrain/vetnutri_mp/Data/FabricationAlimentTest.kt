package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.FoodKind
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.UnitReqEnum
import fr.vetbrain.vetnutri_mp.Repository.InMemoryEquationRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class FabricationAlimentTest {

    /** BEE = 100 × BW^0,75 ; seuils pour 1000 kcal de BEE. */
    private fun reference(decom: String? = null): ReferenceEv =
            ReferenceEv(nom = "Adulte test", espece = Espece.CHIEN).apply {
                equationBW = Equation(equationScript = "BW ^ 0.75")
                equationBEE = Equation(equationScript = "100 * BW ^ 0.75")
                equationDEcom = decom?.let { Equation(equationScript = it) }
                seuil(NutrientMain.PROTEINE, Reflevel.MIN, 45.0)
                seuil(NutrientMain.PROTEINE, Reflevel.OPTIMIN, 60.0)
                seuil(NutrientMain.LIPIDE, Reflevel.OPTIMIN, 14.0)
                seuil(NutrientMacro.CAL, Reflevel.OPTIMIN, 1.0)
                seuil(NutrientMacro.CAL, Reflevel.MAX, 4.5)
                seuil(NutrientMacro.PHOS, Reflevel.OPTIMIN, 0.75)
                seuil(NutrientVitam.VITB1, Reflevel.OPTIMIN, 0.56)
                seuil(AAEnum.LYSINE, Reflevel.OPTIMIN, 1.0)
                definirNutriment(1.0, NutrientAnalysis.PCa, Reflevel.OPTIMIN, UnitReqEnum.RATIO, BiblioRef())
                definirNutriment(2.0, NutrientAnalysis.PCa, Reflevel.MAX, UnitReqEnum.RATIO, BiblioRef())
            }

    private fun ReferenceEv.seuil(n: Nutrient, niveau: Reflevel, valeur: Double) =
            definirNutriment(valeur, n, niveau, UnitReqEnum.PERKCAL, BiblioRef())

    private fun aliment(nom: String, vararg valeurs: Pair<Nutrient, Double>): AlimentEv =
            AlimentEv(uuid = nom, nom = nom).apply { valeurs.forEach { (n, v) -> setNutrient(n, v) } }

    private val viande = aliment("farine de volaille", NutrientMain.HUMIDITE to 5.0, NutrientMain.PROTEINE to 65.0, NutrientMain.LIPIDE to 13.0,
            NutrientMacro.CAL to 2.0, NutrientMacro.PHOS to 1.3, NutrientVitam.VITB1 to 0.2, AAEnum.LYSINE to 6.0, NutrientMain.ENERGIE to 380.0)
    private val riz = aliment("riz", NutrientMain.HUMIDITE to 12.0, NutrientMain.PROTEINE to 7.0, NutrientMain.LIPIDE to 1.0,
            NutrientMacro.CAL to 0.01, NutrientMacro.PHOS to 0.1, NutrientVitam.VITB1 to 0.1, AAEnum.LYSINE to 3.5, NutrientMain.ENERGIE to 350.0)
    private val graisse = aliment("graisse", NutrientMain.HUMIDITE to 0.0, NutrientMain.PROTEINE to 0.0, NutrientMain.LIPIDE to 100.0,
            NutrientMacro.CAL to 0.0, NutrientMacro.PHOS to 0.0, NutrientVitam.VITB1 to 0.0, AAEnum.LYSINE to 0.0, NutrientMain.ENERGIE to 900.0)
    private val premix = aliment("prémélange", NutrientMain.HUMIDITE to 0.0, NutrientMain.PROTEINE to 0.0, NutrientMain.LIPIDE to 0.0,
            NutrientMacro.CAL to 20.0, NutrientMacro.PHOS to 0.0, NutrientVitam.VITB1 to 500.0, AAEnum.LYSINE to 0.0, NutrientMain.ENERGIE to 0.0)

    private fun matieres(etapePremix: Int = 0) = listOf(
            MatierePremiere(viande, maxPct = 60.0, prixKg = 1.2),
            MatierePremiere(riz, prixKg = 0.4),
            MatierePremiere(graisse, maxPct = 20.0, prixKg = 1.0, etape = 4),
            MatierePremiere(premix, maxPct = 3.0, prixKg = 5.0, etape = etapePremix)
    )

    private fun configuration(
            matieres: List<MatierePremiere> = matieres(),
            mode: ModeFormule = ModeFormule.MOINDRE_COUT,
            k: List<Double> = listOf(0.8, 1.0, 1.2),
            reference: ReferenceEv = reference(),
            procede: ProcedeType = ProcedeType.CROQUETTES
    ) = ConfigurationFabrication(listOf(reference), listOf(5.0, 20.0), k, matieres, procedeType(procede), mode = mode, tailleLot = 250.0)

    private suspend fun fabriquer(c: ConfigurationFabrication) = FabricantAliment(InMemoryEquationRepository()).fabriquer(c)

    @Test
    fun seuils_leKLePlusFaibleImposeLaDensite() {
        val seuils = seuilsPourMilleKcal(reference(), listOf(5.0, 20.0), listOf(0.8, 1.0, 1.25))
        val proteines = seuils.first { it.nutriment == NutrientMain.PROTEINE && it.niveau == Reflevel.OPTIMIN }
        assertEquals(60.0 / 0.8, proteines.valeur, 1e-9)
        assertEquals(0.8, proteines.k)
        val calciumMax = seuils.first { it.nutriment == NutrientMacro.CAL && it.niveau == Reflevel.MAX }
        assertEquals(4.5 / 1.25, calciumMax.valeur, 1e-9)
        assertEquals(1.25, calciumMax.k)
        // Un rapport ne dépend pas de l'énergie ingérée
        assertEquals(1.0, seuils.first { it.nutriment == NutrientAnalysis.PCa && it.niveau == Reflevel.OPTIMIN }.valeur, 1e-9)
    }

    @Test
    fun formule_respecteTousLesSeuilsApresFabrication() = runTest {
        ModeFormule.entries.filter { it != ModeFormule.RECETTE_FIXE }.forEach { mode ->
            val r = fabriquer(configuration(mode = mode))
            assertEquals(100.0, r.recette.sumOf { it.part }, 1e-6)
            assertEquals(emptyList(), r.seuilsManques.map { "${it.seuil.nutriment.label} ${it.seuil.niveau} ${it.valeur}/${it.seuil.valeur}" }, mode.name)
            assertEquals(6, r.conformites.size)
            assertTrue(r.conformites.all { it.manques.isEmpty() && it.nonRenseignes.isEmpty() }, mode.name)
            assertEquals(250.0, r.bilan.last().masse, 1e-6)
            assertEquals(r.masseMatieres + r.bilan.sumOf { it.eauAjoutee - it.eauRetiree }, 250.0, 1e-6)
            // Seule la thiamine a une cinétique ici : elle est surdosée au mélange pour compenser
            val thiamine = r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }
            assertTrue(thiamine.retention in 0.5..0.75, "rétention ${thiamine.retention}")
            assertEquals(100.0 * (1.0 - thiamine.retention), thiamine.pertesParEtape.sum(), 1e-6)
            assertEquals(1.0, r.teneurs.first { it.nutriment == NutrientMacro.CAL }.retention, 1e-9)
        }
    }

    @Test
    fun moindreCout_estMoinsCherQueLaRecetteProche() = runTest {
        val cout = fabriquer(configuration())
        val proche = fabriquer(configuration(matieres = matieres().map { it.copy(ciblePct = if (it.aliment === viande) 55.0 else null) }, mode = ModeFormule.PROCHE_RECETTE))
        assertEquals(55.0, proche.recette.first().part, 1e-3)
        fun coutEnergie(r: ResultatFabrication) = r.coutKg!! / r.energie
        assertTrue(coutEnergie(cout) < coutEnergie(proche))
        assertTrue(cout.recette.first().part < 55.0)
    }

    @Test
    fun matiereAjouteeApresLExtrusion_perdMoins() = runTest {
        val debut = fabriquer(configuration(matieres = matieres(0)))
        val fin = fabriquer(configuration(matieres = matieres(4)))
        fun retention(r: ResultatFabrication) = r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }.retention
        assertTrue(retention(fin) > retention(debut) + 0.02, "${retention(fin)} / ${retention(debut)}")
        assertEquals(listOf("graisse", "prémélange"), fin.bilan[4].entrees.map { it.nom }.sorted())
    }

    @Test
    fun produitFini_donneLesMemesValeursDansLAnalyseDUneRation() = runTest {
        val reference = reference(decom = "3.5 * PROTEINE + 8.5 * LIPIDE + 3.5 * (100 - HUMIDITE - PROTEINE - LIPIDE)")
        val r = fabriquer(configuration(reference = reference))
        val produit = r.produit.copy(uuid = "produit", nom = "Croquettes")
        assertEquals(FoodKind.COMPLET, produit.typeAliment)
        // L'énergie est celle de l'équation des aliments complets appliquée au produit fini
        val valeurs = produit.valMap
        val p = valeurs.getValue(NutrientMain.PROTEINE).value
        val l = valeurs.getValue(NutrientMain.LIPIDE).value
        assertEquals(3.5 * p + 8.5 * l + 3.5 * (100 - r.humidite - p - l), r.energie, 1e-6)
        val profil = r.conformites.first { it.poids == 20.0 && it.k == 1.0 }
        val ration = Ration(alimentMutableList = mutableListOf(AlimentRation(aliment = produit, quantite = profil.quantite)))
        val analyse = analyserValeursNutritionnellesRationSelective(
                ration, nutrimentsAvecSeuil(reference).map { it.label } + NutrientMain.ENERGIE.label, InMemoryEquationRepository(), reference)
        val bee = CalculMetabolique.besoinEnergetiqueStandard(20.0, reference)!!
        assertEquals(bee, analyse.getValue(NutrientMain.ENERGIE.label).valeur, 1e-6)
        assertTrue(r.seuilsManques.isEmpty())
        analyse.values.forEach { v ->
            assertNull(calculerConformite(v, reference, bee, 20.0, CalculMetabolique.poidsMetabolique(20.0, reference)), v.nutriment.label)
        }
        // Lysine : enregistrée en % des protéines, comme les aliments du catalogue
        assertTrue(valeurs.getValue(AAEnum.LYSINE).value in 3.5..6.0)
        assertTrue(analyse.getValue(NutrientAnalysis.PCa.label).valeur in 1.0..2.0)
    }

    @Test
    fun seuilInatteignable_formuleQuandMemeEtLeDit() = runTest {
        val r = fabriquer(configuration(matieres = matieres().filter { it.aliment !== premix }, mode = ModeFormule.PROCHE_RECETTE))
        assertEquals(100.0, r.recette.sumOf { it.part }, 1e-6)
        assertTrue(r.seuilsManques.any { it.seuil.nutriment == NutrientVitam.VITB1 })
        // Le minimum passe avant l'optimum
        assertTrue(r.seuilsManques.none { it.seuil.prioritaire })
        assertTrue(r.conformites.any { c -> c.manques.any { it.endsWith("OPTIMIN") } })
    }

    @Test
    fun recetteFixe_estEvalueeTelleQuelle() = runTest {
        val r = fabriquer(configuration(
                matieres = matieres().map { it.copy(ciblePct = if (it.aliment === riz) 60.0 else if (it.aliment === viande) 20.0 else null) },
                mode = ModeFormule.RECETTE_FIXE))
        assertEquals(listOf(25.0, 75.0, 0.0, 0.0), r.recette.map { it.part })
        assertTrue(r.seuilsManques.isNotEmpty())
    }

    @Test
    fun teneurManquante_signaleeSansEtreInventee() = runTest {
        val sansCalcium = AlimentEv(uuid = "riz2", nom = "riz sans calcium",
                valMap = riz.valMap.filterKeys { it != NutrientMacro.CAL && it != NutrientMain.HUMIDITE }.toMutableMap())
        val r = fabriquer(configuration(matieres = matieres().map { if (it.aliment === riz) it.copy(aliment = sansCalcium) else it }))
        val calcium = r.teneurs.first { it.nutriment == NutrientMacro.CAL }
        assertTrue(calcium.partielle)
        assertEquals(r.recette[1].part, calcium.partInconnue, 1e-6)
        assertEquals("riz sans calcium", assertNotNull(r.avis.firstOrNull { it.cle == "humiditeInconnue" }).arguments.single())
    }

    @Test
    fun sterilisation_detruitPlusQueLExtrusion() = runTest {
        val humide = fabriquer(configuration(matieres = matieres().map { it.copy(etape = 0) }, procede = ProcedeType.HUMIDE))
        assertTrue(humide.humidite in 77.9..78.1, "humidité ${humide.humidite}")
        assertTrue(humide.seuilsManques.isEmpty())
        assertTrue(humide.teneurs.first { it.nutriment == NutrientVitam.VITB1 }.retention < 0.7)
        // F0 suffisant ; le référentiel de test n'a pas d'équation d'aliment complet
        assertEquals(listOf("equationAbsente", "vitaminesB9B12Conserve"), humide.avis.map { it.cle })
        // Une perte saisie pour les deux vitamines : plus rien à signaler
        val dosees = CinetiqueNutriment.PAR_DEFAUT.map {
            if (it.nutriment == NutrientVitam.VITB9.label || it.nutriment == NutrientVitam.VITB12.label) it.copy(mode = ModePerte.TOTALE, perteTotale = 50.0) else it
        }
        val saisi = fabriquer(configuration(matieres = matieres().map { it.copy(etape = 0) }, procede = ProcedeType.HUMIDE).copy(cinetiques = dosees))
        assertTrue(saisi.avis.none { it.cle == "vitaminesB9B12Conserve" })
    }

    /** Une vitamine apportée surtout par les ingrédients, et chauffée, est signalée : la perte calculée est celle d'un prémélange. */
    @Test
    fun vitaminesNaturelles_signaleesSansPremelange() = runTest {
        val vitamines = listOf(NutrientVitam.VITE, NutrientVitam.VITB6, NutrientVitam.VITB9, NutrientVitam.VITB12)
        fun enrichi(a: AlimentEv, teneur: Double, type: FoodKind = FoodKind.MEN) =
                a.copy(typeAliment = type, valMap = a.valMap.toMutableMap()).apply { vitamines.forEach { setNutrient(it, teneur) } }
        val foie = enrichi(viande, 1.0)
        fun recette(teneurPremix: Double, type: FoodKind = FoodKind.COMPLEMENTAIRE, etapeFoie: Int = 0) = listOf(
                MatierePremiere(foie, ciblePct = 50.0, etape = etapeFoie), MatierePremiere(riz, ciblePct = 49.0),
                MatierePremiere(enrichi(premix, teneurPremix, type), ciblePct = 1.0))
        suspend fun signalees(matieres: List<MatierePremiere>, procede: ProcedeType = ProcedeType.HUMIDE, cinetiques: List<CinetiqueNutriment> = CinetiqueNutriment.PAR_DEFAUT) =
                fabriquer(configuration(matieres, ModeFormule.RECETTE_FIXE, procede = procede).copy(cinetiques = cinetiques)).avis
        fun noms(vararg v: NutrientVitam) = v.joinToString { nomTraduitNutriment(it) }
        fun List<AvisFabrication>.naturelles() = firstOrNull { it.cle == "vitaminesNaturelles" }?.arguments?.single()

        val sans = signalees(recette(0.0))
        assertEquals(noms(*vitamines.toTypedArray()), sans.naturelles())
        // L'avis sur les essais contradictoires porte sur un prémélange : il ferait double emploi
        assertTrue(sans.none { it.cle == "vitaminesB9B12Conserve" })
        // Le prémélange apporte plus de la moitié ; mal typé, il passe pour un ingrédient
        val avec = signalees(recette(60.0))
        assertNull(avec.naturelles())
        assertTrue(avec.any { it.cle == "vitaminesB9B12Conserve" })
        assertNotNull(signalees(recette(60.0, FoodKind.MEN)).naturelles())
        // À 85 °C, seuls les folates ; une matière ajoutée après la chaleur n'est pas concernée
        assertEquals(noms(NutrientVitam.VITB9), signalees(recette(0.0), ProcedeType.PASTEURISE).naturelles())
        assertEquals(noms(*vitamines.toTypedArray()), signalees(recette(0.0), ProcedeType.CROQUETTES).naturelles())
        assertNull(signalees(recette(0.0, etapeFoie = 4), ProcedeType.CROQUETTES).naturelles())
        // Une perte ou un D choisis par l'utilisateur valent pour sa recette
        val choisies = CinetiqueNutriment.PAR_DEFAUT.map {
            when (it.nutriment) {
                NutrientVitam.VITB9.label -> it.copy(mode = ModePerte.TOTALE, perteTotale = 95.0)
                NutrientVitam.VITB6.label -> it.copy(dReference = 290.0)
                else -> it
            }
        }
        assertEquals(noms(NutrientVitam.VITE, NutrientVitam.VITB12), signalees(recette(0.0), cinetiques = choisies).naturelles())
    }

    @Test
    fun configurationsImpossibles_sontRefuseesAvecLeurRaison() = runTest {
        suspend fun cle(c: ConfigurationFabrication) = assertFailsWith<FabricationException> { fabriquer(c) }.cle
        val base = configuration()
        assertEquals("sansReferentiel", cle(base.copy(references = emptyList())))
        assertEquals("sansMatiere", cle(base.copy(matieres = emptyList())))
        assertEquals("sansEtape", cle(base.copy(procede = ProcedeFabrication())))
        assertEquals("maximumsTropBas", cle(base.copy(matieres = matieres().filter { it.aliment !== riz })))
        assertEquals("minimumsTropHauts", cle(base.copy(matieres = matieres().map { it.copy(minPct = it.maxPct) })))
        assertEquals("prixManquant", cle(base.copy(matieres = matieres().map { it.copy(prixKg = null) })))
        assertEquals("recetteVide", cle(base.copy(mode = ModeFormule.RECETTE_FIXE)))
        assertEquals("beeAbsente", cle(base.copy(references = listOf(reference().apply { equationBEE = null }))))
    }

    @Test
    fun grilleTropLarge_seuilsContradictoiresSignales() = runTest {
        // Calcium : au moins 1/0,2 = 5 g et au plus 4,5/1,2 = 3,75 g pour 1000 kcal
        val r = fabriquer(configuration(k = listOf(0.2, 1.2)))
        assertTrue(r.avis.any { it.cle == "seuilsContradictoires" })
        assertTrue(r.seuilsManques.isNotEmpty())
    }

    @Test
    fun seuilHorsDePortee_estSignaleEtNeDeformePasLaFormule() = runTest {
        // Le riz apporte des traces de vitamine D, loin du minimum : seul, ce seuil prioritaire pousserait tout vers lui
        val rizD = aliment("riz", *riz.valMap.map { (n, v) -> n to v.value }.toTypedArray(), NutrientVitam.VITD to 0.1)
        val exigeante = reference().apply { seuil(NutrientVitam.VITD, Reflevel.MIN, 500.0) }
        val sansExigence = fabriquer(configuration(matieres().map { if (it.aliment.uuid == "riz") it.copy(aliment = rizD) else it }))
        val avec = fabriquer(configuration(matieres().map { if (it.aliment.uuid == "riz") it.copy(aliment = rizD) else it }, reference = exigeante))
        assertTrue(avec.avis.any { it.cle == "seuilsHorsPortee" })
        assertTrue(sansExigence.avis.none { it.cle == "seuilsHorsPortee" })
        sansExigence.recette.zip(avec.recette).forEach { (a, b) -> assertEquals(a.part, b.part, 0.01, a.matiere.nom) }
        // Le seuil reste évalué et compté comme non respecté
        assertTrue(avec.seuils.any { it.seuil.nutriment == NutrientVitam.VITD && !it.respecte })
    }

    @Test
    fun conservation_lesMinimumsTiennentJusquALaFin() = runTest {
        val frais = fabriquer(configuration())
        val garde = fabriquer(configuration().copy(conservation = ConservationProduit(12.0, 35.0)))
        fun premix(r: ResultatFabrication) = r.recette.first { it.matiere.aliment === premix }.part
        fun thiamine(r: ResultatFabrication) = r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }
        // Plus de prémélange, pour que le minimum soit encore couvert au bout de douze mois
        assertTrue(premix(garde) > premix(frais), "${premix(garde)} / ${premix(frais)}")
        assertEquals(emptyList(), garde.seuilsManques.map { it.seuil.nutriment.label })
        val attendu = VitesseConservation.pour(NutrientVitam.VITB1.label)!!.retention(ConservationProduit(12.0, 35.0))
        assertEquals(attendu, thiamine(garde).retentionConservation, 1e-9)
        assertEquals(thiamine(garde).valeur * attendu, thiamine(garde).enFinDeConservation, 1e-9)
        assertTrue(thiamine(garde).enFinDeConservation / garde.energie >= 0.56 / 0.8 / 1000.0 - 1e-6)
        assertEquals(1.0, thiamine(frais).retentionConservation)
        // La recette de l'aliment frais, gardée telle quelle, ne tient pas douze mois
        val recette = matieres().map { m -> m.copy(ciblePct = frais.recette.first { it.matiere.aliment === m.aliment }.part) }
        val figee = fabriquer(configuration(recette, ModeFormule.RECETTE_FIXE).copy(conservation = ConservationProduit(12.0, 35.0)))
        assertTrue(NutrientVitam.VITB1 in figee.seuilsManques.map { it.seuil.nutriment })
        // Les croquettes à 8 % d'eau : activité de l'eau et bactéries sont rendues avec la formule
        assertTrue(assertNotNull(frais.activiteEau).moyenne in 0.5..0.65)
        assertEquals(true, frais.bacteries.germes.first { it.germe == GermeCible.SALMONELLA }.atteint)
        assertEquals(listOf("graisse"), frais.bacteries.matieresPeuTraitees)
        assertEquals("conservationInvalide", assertFailsWith<FabricationException> { fabriquer(configuration().copy(conservation = ConservationProduit(-1.0))) }.cle)
        assertEquals("contaminationInvalide", assertFailsWith<FabricationException> { fabriquer(configuration().copy(contaminationDepart = Double.NaN)) }.cle)
    }

    /** La thiamine d'un aliment humide suit la vitesse mesurée en boîte, celle d'une croquette la vitesse des croquettes. */
    @Test
    fun conservation_thiaminePlusFragileDansUnAlimentHumide() = runTest {
        val garde = ConservationProduit(12.0, 20.0)
        fun thiamine(r: ResultatFabrication) = r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }.retentionConservation
        val sec = VitesseConservation.pour(NutrientVitam.VITB1.label)!!.retention(garde)
        val enBoite = VitesseConservation.pour(NutrientVitam.VITB1.label, humide = true)!!.retention(garde)
        assertTrue(enBoite < 0.7 && sec > 0.95, "$enBoite / $sec")
        val croquettes = fabriquer(configuration().copy(conservation = garde))
        assertEquals(sec, thiamine(croquettes), 1e-9)
        assertTrue(croquettes.avis.none { it.cle == "conservationHumide" })
        val boite = fabriquer(configuration(matieres().map { it.copy(etape = 0) }, procede = ProcedeType.HUMIDE).copy(conservation = garde))
        assertTrue(boite.humidite > ActiviteEau.HUMIDITE_MAX, "${boite.humidite}")
        assertEquals(enBoite, thiamine(boite), 1e-9)
        assertTrue(boite.avis.any { it.cle == "conservationHumide" } && boite.avis.none { it.cle == "convergence" })
        // Une recette fixe suit la même règle ; sans eau ajoutée, les mêmes matières donnent un produit sec
        val recette = matieres().map { m -> m.copy(etape = 0, ciblePct = boite.recette.first { it.matiere.aliment === m.aliment }.part) }
        val figee = fabriquer(configuration(recette, ModeFormule.RECETTE_FIXE, procede = ProcedeType.HUMIDE).copy(conservation = garde))
        assertEquals(enBoite, thiamine(figee), 1e-9)
        val seche = ProcedeFabrication(20.0, listOf(EtapeFabrication(type = TypeEtape.MELANGE, consigne = 20.0, duree = 5.0)))
        assertEquals(sec, thiamine(fabriquer(configuration(recette, ModeFormule.RECETTE_FIXE).copy(procede = seche, conservation = garde))), 1e-9)
    }
}
