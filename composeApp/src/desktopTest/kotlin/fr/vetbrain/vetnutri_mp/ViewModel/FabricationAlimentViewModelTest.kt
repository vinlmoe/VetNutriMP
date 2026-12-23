package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder
import fr.vetbrain.vetnutri_mp.Data.MilieuEchange
import fr.vetbrain.vetnutri_mp.Data.FormeEmballage
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Data.EtapeFabrication
import fr.vetbrain.vetnutri_mp.Data.FiabiliteCinetique
import fr.vetbrain.vetnutri_mp.Data.MesureTemperature
import fr.vetbrain.vetnutri_mp.Data.ModeFormule
import fr.vetbrain.vetnutri_mp.Data.ModePerte
import fr.vetbrain.vetnutri_mp.Data.ParametreCinetique
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.Penetration
import fr.vetbrain.vetnutri_mp.Data.ProcedeType
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.simulerProcede
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.UnitReqEnum
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.HtmlDocumentBuilder
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
import fr.vetbrain.vetnutri_mp.Repository.InMemoryMultiRationExplorationRepository
import fr.vetbrain.vetnutri_mp.RoomRepositories
import fr.vetbrain.vetnutri_mp.Service.AlimentExcelService
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import fr.vetbrain.vetnutri_mp.View.FabricationAlimentView
import java.io.ByteArrayOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

/** Fabrication d'un aliment complet, de la saisie à la fiche enregistrée, sur une base Room. */
@OptIn(ExperimentalCoroutinesApi::class)
class FabricationAlimentViewModelTest {
    private val base = BaseDeTest()
    private val depots = RoomRepositories(base.db)
    private val explorations = InMemoryMultiRationExplorationRepository()

    @BeforeTest fun preparer() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun terminer() {
        Dispatchers.resetMain()
        base.close()
    }

    private fun viewModel() = FabricationAlimentViewModel(
            foodRepository = depots.foodRepository, referenceEvRepository = depots.referenceRepository,
            equationRepository = depots.equationRepository, explorationRepository = explorations,
            biblioRefRepository = depots.biblioRefRepository
    )

    private fun aliment(id: String, vararg v: Pair<Nutrient, Double>) = AlimentEv(uuid = id, nom = id).apply { v.forEach { (n, x) -> setNutrient(n, x) } }

    private val viande = aliment("volaille", NutrientMain.HUMIDITE to 5.0, NutrientMain.PROTEINE to 65.0, NutrientMain.LIPIDE to 13.0,
            NutrientVitam.VITB1 to 0.2, NutrientMain.ENERGIE to 380.0)
    private val riz = aliment("riz", NutrientMain.HUMIDITE to 12.0, NutrientMain.PROTEINE to 7.0, NutrientMain.LIPIDE to 1.0,
            NutrientVitam.VITB1 to 0.1, NutrientMain.ENERGIE to 350.0)
    private val premix = aliment("premix", NutrientMain.HUMIDITE to 0.0, NutrientMain.PROTEINE to 0.0, NutrientMain.LIPIDE to 0.0,
            NutrientVitam.VITB1 to 500.0, NutrientMain.ENERGIE to 0.0)

    private suspend fun installer() {
        listOf(viande, riz, premix).forEach { depots.foodRepository.insertFood(it) }
        val source = BiblioRef(uuid = "ref-seuils", firstAuthor = "Seuils de test", year = 2026)
        depots.biblioRefRepository.insertBiblioRef(source)
        val reference = ReferenceEv(uuid = "ref-chien", nom = "Adulte test", espece = Espece.CHIEN).apply {
            equationBW = Equation(uuid = "eq-bw", equationScript = "BW ^ 0.75", bib = source)
            equationBEE = Equation(uuid = "eq-bee", equationScript = "100 * BW ^ 0.75", bib = source)
            definirNutriment(45.0, NutrientMain.PROTEINE, Reflevel.MIN, UnitReqEnum.PERKCAL, source)
            definirNutriment(0.56, NutrientVitam.VITB1, Reflevel.OPTIMIN, UnitReqEnum.PERKCAL, source)
        }
        depots.equationRepository.saveEquation(reference.equationBW!!)
        depots.equationRepository.saveEquation(reference.equationBEE!!)
        depots.referenceRepository.saveReferenceEv(reference)
    }

    private suspend fun <T : Any> attendre(flux: kotlinx.coroutines.flow.Flow<T?>): T = withTimeout(20_000) { flux.first { it != null }!! }

    private suspend fun FabricationAlimentViewModel.preparer() {
        ouvrir()
        withTimeout(20_000) { references.first { it.isNotEmpty() } }
        modifierAnimaux { it.copy(espece = Espece.CHIEN, referenceIds = setOf("ref-chien")) }
        listOf(viande, riz, premix).forEach { ajouterMatiere(it) }
        modifierMatiere("volaille") { it.copy(max = 60.0, prix = 1.2) }
        modifierMatiere("riz") { it.copy(prix = 0.4) }
        modifierMatiere("premix") { it.copy(max = 3.0, prix = 5.0) }
        modifier { it.copy(mode = ModeFormule.MOINDRE_COUT) }
        choisirProcede(ProcedeType.CROQUETTES)
    }

    @Test
    fun deLaSaisieALaFiche_avecSesPublications() = runBlocking {
        installer()
        val vm = viewModel()
        vm.preparer()
        assertEquals(emptyList(), vm.problemes())
        vm.lancerCalcul()
        val r = attendre(vm.resultat)
        assertNull(vm.erreur.value)
        // La thiamine baisse à la cuisson, et la formule en tient compte
        assertTrue(r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }.retention < 0.95)

        vm.enregistrerAliment("Croquettes maison", avecPartielles = true, citerPublications = true)
        val fiche = attendre(vm.alimentEnregistre)
        val relue = assertNotNull(depots.foodRepository.getFoodsByUuids(listOf(fiche.uuid))[fiche.uuid])
        assertEquals("Croquettes maison", relue.nom)
        val bibliographie = depots.biblioRefRepository.getAllBiblioRefs().first()
        assertTrue(bibliographie.any { it.firstAuthor.startsWith("DeNoya") && it.year == 2014 })
        // Une seconde copie ne double rien
        vm.effacerMessage()
        vm.copierPublications()
        attendre(vm.message)
        assertEquals(bibliographie.size, depots.biblioRefRepository.getAllBiblioRefs().first().size)
        val csv = vm.csvFabrication()
        assertTrue("Croquettes" !in csv && "DeNoya" in csv && "https://asas.confex.com" in csv, csv.takeLast(600))
    }

    @Test
    fun valeurSaisie_perdSaSourceEtCiteUneReference() = runBlocking {
        installer()
        val dosage = BiblioRef(uuid = "ref-labo", firstAuthor = "Labo", year = 2026, completeRef = "Rapport de dosage")
        depots.biblioRefRepository.insertBiblioRef(dosage)
        val vm = viewModel()
        vm.preparer()
        val b1 = NutrientVitam.VITB1.label
        fun d(p: ParametresFabrication = vm.parametres.value, biblio: List<BiblioRef> = listOf(dosage)) =
                vm.traces(p, biblio).first { it.nutriment == b1 && it.parametre == ParametreCinetique.D }
        val defaut = vm.parametres.value.cinetiques.first { it.nutriment == b1 }

        vm.modifierCinetique(b1) { it.copy(dReference = 120.0) }
        assertEquals(FiabiliteCinetique.SAISIE, vm.parametres.value.cinetiques.first { it.nutriment == b1 }.fiabilite)
        assertTrue(d().sansSource)
        vm.modifierCinetique(b1) { it.copy(biblioRefId = "ref-labo", note = "lot 12") }
        assertFalse(d().sansSource)

        // Enregistrée puis rechargée, la fabrication garde la référence citée
        vm.enregistrerFabrication("Essai")
        attendre(vm.fabricationCourante)
        vm.commencer(ProcedeType.CROQUETTES)
        assertEquals(0, vm.parametres.value.matieres.size)
        val uuid = withTimeout(20_000) { vm.fabrications.first { !it.isNullOrEmpty() } }!!.single().uuid
        vm.chargerFabrication(uuid)
        val rechargee = withTimeout(20_000) { vm.parametres.first { it.matieres.size == 3 } }
        assertEquals("Rapport de dosage", d(rechargee).citation?.completeRef)
        assertEquals("lot 12", d(rechargee).note)

        // La valeur proposée retrouve sa publication
        vm.modifierCinetique(b1) { it.copy(dReference = defaut.dReference) }
        assertEquals(defaut.fiabilite, vm.parametres.value.cinetiques.first { it.nutriment == b1 }.fiabilite)
        assertTrue(d().appuis.isNotEmpty())
    }

    @Test
    fun perteModifieeDansLesResultats_recalculeLaFormule() = runBlocking {
        installer()
        val vm = viewModel()
        vm.preparer()
        vm.lancerCalcul()
        val avant = attendre(vm.resultat)
        val b1 = NutrientVitam.VITB1.label
        fun premix(r: fr.vetbrain.vetnutri_mp.Data.ResultatFabrication) = r.recette.first { it.matiere.aliment.uuid == "premix" }.part

        vm.appliquerPerte(vm.cinetiqueDe(b1).copy(mode = ModePerte.TOTALE, perteTotale = 80.0))
        val apres = withTimeout(20_000) { vm.resultat.first { it != null && it !== avant }!! }
        val teneur = apres.teneurs.first { it.nutriment == NutrientVitam.VITB1 }
        assertEquals(0.2, teneur.retention, 1e-6)
        assertTrue(premix(apres) > premix(avant), "la formule compense : ${premix(avant)} → ${premix(apres)}")
        assertEquals(FiabiliteCinetique.SAISIE, vm.cinetiqueDe(b1).fiabilite)
        assertEquals(listOf(ParametreCinetique.PERTE), vm.traces(vm.parametres.value, emptyList()).filter { it.nutriment == b1 }.map { it.parametre })

        // Un nutriment tenu pour stable : ajouté avec sa perte ; sans perte, rien n'est ajouté
        val nombre = vm.parametres.value.cinetiques.size
        val proteines = vm.cinetiqueDe(NutrientMain.PROTEINE.label)
        vm.appliquerPerte(proteines.copy(mode = ModePerte.TOTALE, perteTotale = 0.0))
        assertEquals(nombre, vm.parametres.value.cinetiques.size)
        vm.appliquerPerte(proteines.copy(mode = ModePerte.TOTALE, perteTotale = 10.0))
        val fin = withTimeout(20_000) { vm.resultat.first { r -> r != null && r.teneurs.first { it.nutriment == NutrientMain.PROTEINE }.retention < 0.95 }!! }
        assertEquals(0.9, fin.teneurs.first { it.nutriment == NutrientMain.PROTEINE }.retention, 1e-6)

        // De retour au calcul, la valeur proposée retrouve sa publication
        vm.modifierCinetique(b1) { it.copy(mode = ModePerte.CALCULEE) }
        assertTrue(vm.cinetiqueDe(b1).fiabilite != FiabiliteCinetique.SAISIE)
    }

    @Test
    fun pertesParEtape_partentAvecLesEtapes() = runBlocking<Unit> {
        installer()
        val vm = viewModel()
        vm.preparer()
        val b1 = NutrientVitam.VITB1.label
        val (premiere, seconde) = vm.parametres.value.procede.etapes.take(2).map { it.id }
        vm.modifierCinetique(b1) { it.copy(mode = ModePerte.PAR_ETAPE, pertesEtapes = mapOf(premiere to 5.0, seconde to 6.0)) }
        vm.retirerEtape(seconde)
        assertEquals(mapOf(premiere to 5.0), vm.cinetiqueDe(b1).pertesEtapes)
        assertNull(vm.message.value)
        vm.choisirProcede(ProcedeType.HUMIDE)
        assertEquals(ModePerte.CALCULEE to emptyMap(), vm.cinetiqueDe(b1).let { it.mode to it.pertesEtapes })
        assertNotNull(vm.message.value)
    }

    @Test
    fun etapeReglee_parLEmballagePuisParDesMesures() = runBlocking<Unit> {
        installer()
        val vm = viewModel()
        vm.preparer()
        vm.choisirProcede(ProcedeType.HUMIDE)
        fun etape(t: TypeEtape) = vm.parametres.value.procede.etapes.first { it.type == t }
        val sterilisation = etape(TypeEtape.STERILISATION).id
        val f0 = vm.profil.value!!.f0
        // Sans formule calculée : un aliment courant, à l'humidité saisie au mélange
        val produit = vm.produitAEtape(sterilisation)
        assertTrue(!produit.calculee && produit.composition.eau == 78.0)
        assertTrue(produit.composition.proteines > produit.composition.glucides)
        val boite = { id: String, milieu: MilieuEchange -> vm.penetrationEtape(id, FormeEmballage.BOITE, listOf(72.0, 104.0), produit.composition, milieu) }
        // Le procédé type est réglé comme cela : boîte de 400 g, vapeur puis eau
        listOf(TypeEtape.STERILISATION to MilieuEchange.VAPEUR, TypeEtape.REFROIDISSEMENT to MilieuEchange.EAU).forEach { (type, milieu) ->
            val p = assertNotNull(boite(etape(type).id, milieu))
            assertEquals(etape(type).inertie, p.inertie, 0.1)
            assertEquals(etape(type).retard, p.retard, 0.01)
        }
        assertNull(vm.penetrationEtape(sterilisation, FormeEmballage.BOITE, listOf(72.0, Double.NaN), produit.composition, MilieuEchange.EAU))
        vm.reglerPenetration(listOf(TypeEtape.STERILISATION, TypeEtape.REFROIDISSEMENT).associate { etape(it).id to Penetration(8.04, 1.956) })
        listOf(TypeEtape.STERILISATION, TypeEtape.REFROIDISSEMENT).forEach { assertEquals(8.0 to 1.96, etape(it).let { e -> e.inertie to e.retard }) }
        assertEquals(1.0, etape(TypeEtape.EMBOITAGE).retard)
        assertTrue(vm.profil.value!!.f0 > f0)

        // Des relevés d'une boîte plus lente : l'étape les suit, puis les garde pour les comparer
        val lente = simulerProcede(vm.parametres.value.procede.let { p -> p.copy(etapes = p.etapes.map { if (it.id == sterilisation) it.copy(inertie = 15.0, retard = 1.5) else it }) })
        val debut = lente.bornes[vm.parametres.value.procede.etapes.indexOfFirst { it.id == sterilisation }]
        val calage = assertNotNull(vm.caler(sterilisation, (0..16).map { MesureTemperature(5.0 * it, lente.temperatureA(debut + 5.0 * it)) }))
        assertEquals(8.0, etape(TypeEtape.STERILISATION).inertie, "rien ne change avant d'appliquer")
        vm.appliquerCalage(calage)
        assertEquals(15.0, etape(TypeEtape.STERILISATION).inertie, 0.5)
        assertEquals(17, vm.parametres.value.procede.mesures.size)
        assertNotNull(vm.message.value)
        // Les relevés partent avec leur étape, ou seuls
        vm.retirerEtape(etape(TypeEtape.MELANGE).id)
        assertEquals(sterilisation, vm.parametres.value.procede.etapeMesures)
        vm.retirerEtape(sterilisation)
        assertTrue(vm.parametres.value.procede.let { it.mesures.isEmpty() && it.etapeMesures == null })
        vm.appliquerCalage(calage)
        vm.retirerMesures()
        assertTrue(vm.parametres.value.procede.mesures.isEmpty())
        assertEquals(15.0, etape(TypeEtape.STERILISATION).inertie, 0.5)
    }

    @Test
    fun alimentFini_sExporteSansEcrireEtSeReimporteAilleurs() = runBlocking<Unit> {
        installer()
        val vm = viewModel()
        vm.preparer()
        assertNull(vm.preparerExport("Croquettes", FormatAlimentFini.VETNUTRI, true, true))
        vm.lancerCalcul()
        val r = attendre(vm.resultat)
        val b1 = r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }.valeur
        val aliments = depots.foodRepository.getAllFoodIds().size
        val references = depots.biblioRefRepository.getAllBiblioRefs().first().size

        val json = vm.preparerExport("Croquettes été", FormatAlimentFini.VETNUTRI, true, true) as ExportAlimentFini.Json
        assertEquals("croquettes-ete.json", json.nomFichier)
        val encore = vm.preparerExport("Croquettes été", FormatAlimentFini.VETNUTRI, true, true) as ExportAlimentFini.Json
        assertEquals(json.enveloppe.foods.single().uuid, encore.enveloppe.foods.single().uuid)
        assertEquals(json.enveloppe.biblioRefs.map { it.uuid }, encore.enveloppe.biblioRefs.map { it.uuid })
        // Rien n'a été écrit dans la base de départ
        assertEquals(aliments, depots.foodRepository.getAllFoodIds().size)
        assertEquals(references, depots.biblioRefRepository.getAllBiblioRefs().first().size)

        // Fichier VetNutri lu dans une autre base, bibliographie comprise
        val ailleurs = BaseDeTest()
        try {
            val d = RoomRepositories(ailleurs.db)
            val import = ExportImportRepository(
                    animalRepository = d.animalRepository, foodRepository = d.foodRepository, biblioRepository = d.biblioRefRepository
            )
            val compte = import.importAll(Json.encodeToString(ApiEnvelope.serializer(), json.enveloppe))
            assertEquals(0, compte.errorCount)
            val uuid = json.enveloppe.foods.single().uuid
            val lu = assertNotNull(d.foodRepository.getFoodsByUuids(listOf(uuid))[uuid])
            assertEquals("Croquettes été", lu.nom)
            assertEquals(b1, assertNotNull(lu.getNutrient(NutrientVitam.VITB1)), 1e-6)
            assertTrue(lu.biblioRefs.any { it.firstAuthor.startsWith("DeNoya") }, lu.biblioRefs.toString())
        } finally {
            ailleurs.close()
        }

        // Tableur : relu par l'import CSV des aliments
        val csv = vm.preparerExport("Croquettes été", FormatAlimentFini.TABLEUR, true, true) as ExportAlimentFini.Csv
        val relu = AlimentExcelService().importFromCsv(csv.texte)
        val ligne = relu.aliments.single()
        assertEquals("Croquettes été", ligne.nom)
        assertEquals(b1, assertNotNull(ligne.getNutrient(NutrientVitam.VITB1)), 1e-3)
        assertEquals(json.enveloppe.foods.single().uuid, ligne.uuid)

        // Fiche imprimable : textes traduits, et rendue par le moteur PDF de l'application
        LocalizationManager.initialize("fr")
        val pdf = vm.preparerExport("Croquettes <été>", FormatAlimentFini.FICHE, true, true) as ExportAlimentFini.Pdf
        val html = HtmlDocumentBuilder.buildHtml(DocumentType.FICHE_ALIMENT, pdf.donnees)
        assertTrue("Croquettes &lt;été&gt;" in html && "<été>" !in html)
        assertTrue("volaille" in html && "DeNoya" in html)
        assertFalse("fabrication." in html, html.substringAfter("fabrication.").take(80))
        assertTrue("<a href='https://asas.confex.com/" in html)
        val octets = ByteArrayOutputStream().also { PdfRendererBuilder().withHtmlContent(html, null).toStream(it).run() }.toByteArray()
        assertEquals("%PDF", octets.decodeToString(0, 4))
    }

    @Test
    fun atelier_ditCeQuiManqueEtCeQuiNestPasEnregistre() = runBlocking<Unit> {
        installer()
        val vm = viewModel()
        vm.ouvrir()
        assertNull(vm.etape.value)
        withTimeout(20_000) { vm.references.first { it.isNotEmpty() } }

        // Une fabrication commencée s'ouvre sur les animaux ; tant qu'on n'a rien saisi, rien n'est à enregistrer
        vm.commencer(ProcedeType.HUMIDE)
        assertEquals(EtapeAtelier.ANIMAUX, vm.etape.value)
        assertFalse(vm.modifiee.value)
        assertEquals(listOf(EtapeAtelier.ANIMAUX, EtapeAtelier.MATIERES), vm.problemesParEtape().filterValues { it.isNotEmpty() }.keys.toList())
        // Sans tout ce qu'il faut, l'étape du résultat s'affiche mais ne calcule pas
        vm.allerA(EtapeAtelier.RESULTAT)
        assertNull(vm.erreur.value)
        assertFalse(vm.calculEnCours.value)

        vm.preparer()
        assertTrue(vm.modifiee.value)
        assertNull(vm.etapeIncomplete())
        vm.allerA(EtapeAtelier.RESULTAT)
        val r = attendre(vm.resultat)
        vm.enregistrerFabrication("Croquettes de l'atelier")
        attendre(vm.fabricationCourante)
        assertFalse(vm.modifiee.value)

        // L'accueil résume la fabrication ; l'ouvrir mène au résultat, calculé sans autre geste
        vm.retourAccueil()
        assertTrue(vm.ouverte.value)
        val resume = withTimeout(20_000) { vm.fabrications.first { !it.isNullOrEmpty() } }!!.single()
        assertEquals(listOf<Any?>(Espece.CHIEN, 3, vm.parametres.value.procede.etapes.size), listOf<Any?>(resume.espece, resume.nombreMatieres, resume.temperatures.size))
        vm.commencer(ProcedeType.GRANULES)
        vm.chargerFabrication(resume.uuid)
        withTimeout(20_000) { vm.etape.first { it == EtapeAtelier.RESULTAT } }
        assertEquals(r.recette.map { it.part }, attendre(vm.resultat).recette.map { it.part })
        assertFalse(vm.modifiee.value)

        // Supprimée sans changement en cours, elle se ferme ; avec des changements, ils restent à enregistrer
        vm.modifier { it.copy(tailleLot = 250.0) }
        vm.supprimerFabrication(resume.uuid)
        withTimeout(20_000) { vm.fabricationCourante.first { it == null } }
        assertTrue(vm.ouverte.value && vm.modifiee.value)
    }

    /** À l'écran, de l'accueil au résultat : grand écran (tableau, ligne de fabrication) et téléphone (cartes). */
    @OptIn(ExperimentalTestApi::class)
    private fun parcours(largeur: Int, hauteur: Int) {
        LocalizationManager.initialize("fr")
        runBlocking { installer() }
        val vm = viewModel()
        fun t(cle: String, vararg a: String) = translate("fabrication.$cle", *a)
        runDesktopComposeUiTest(largeur, hauteur) {
            setContent { FabricationAlimentView(vm, exploration = null, onVersExploration = {}, onNavigateBack = {}) }
            waitUntil(timeoutMillis = 20_000) { vm.references.value.isNotEmpty() }
            fun toucher(texte: String) {
                onAllNodesWithText(texte)[0].performClick()
                waitForIdle()
            }
            onNodeWithText(t("procede.CROQUETTES")).performScrollTo()
            toucher(t("procede.CROQUETTES"))
            assertEquals(EtapeAtelier.ANIMAUX, vm.etape.value)
            // Ce qui manque à l'étape est dit avant même d'avancer
            onNodeWithText(translate("multiration.probleme.referentiel", Espece.CHIEN.translateEnum().lowercase())).assertExists()
            vm.modifierAnimaux { it.copy(referenceIds = setOf("ref-chien")) }
            waitForIdle()
            toucher(t("atelier.suivant.MATIERES"))
            onNodeWithText(t("aucuneMatiere")).assertExists()
            listOf(viande, riz, premix).forEach { vm.ajouterMatiere(it) }
            waitForIdle()
            if (largeur > 1000) onNodeWithContentDescription("${t("max")}, premix").performTextReplacement("3")
            else vm.modifierMatiere("premix") { it.copy(max = 3.0) }
            waitForIdle()
            assertEquals(3.0, vm.parametres.value.matieres.first { it.aliment.uuid == "premix" }.max)
            toucher(t("atelier.suivant.PROCEDE"))
            // L'étape la plus chaude est ouverte d'office sur grand écran, à toucher sur un téléphone
            if (largeur < 1000) onNodeWithText(t("etape.EXTRUSION")).performScrollTo().performClick()
            waitForIdle()
            onNodeWithText(t("consigne")).assertExists()
            toucher(t("calculer"))
            waitUntil(timeoutMillis = 20_000) { vm.resultat.value != null }
            waitForIdle()
            assertEquals(EtapeAtelier.RESULTAT, vm.etape.value)
            listOf("fabrication", "nutriments", "securite", "publications", "formule").forEach { onAllNodesWithText(t("resultats.$it"))[0].performClick(); waitForIdle() }
            onNodeWithText(t("enregistrerAliment")).assertExists()
        }
    }

    @Test fun parcoursSurGrandEcran() = parcours(1400, 900)

    @Test fun parcoursSurTelephone() = parcours(400, 800)

    @Test
    fun conservationEtBacteries_duReglageAuxExports() = runBlocking<Unit> {
        installer()
        val vm = viewModel()
        vm.preparer()
        vm.modifier { it.copy(conservation = it.conservation.copy(mois = Double.NaN)) }
        assertEquals(1, vm.problemes().size)
        vm.modifier { it.copy(conservation = it.conservation.copy(mois = 12.0, temperature = 35.0)) }
        vm.lancerCalcul()
        val r = attendre(vm.resultat)
        assertTrue(r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }.retentionConservation < 0.8)
        val p = vm.parametres.value
        // Avec ou sans formule à jour, le même procédé donne la même réduction
        val profil = simulerProcede(p.procede)
        assertEquals(r.bacteries, vm.bacteries(p, profil, r))
        assertEquals(r.bacteries.germes.map { it.total > 7.0 }, vm.bacteries(p, profil, null).germes.map { it.total > 7.0 })
        val csv = vm.csvFabrication()
        listOf("bacterie;", "avertissement", "fin_de_conservation_100g").forEach { assertTrue(it in csv, it) }
    }

    @Test
    fun congelation_tempsReprisDeLEmballage() = runBlocking<Unit> {
        val vm = viewModel()
        vm.modifier { it.copy(procede = it.procede.copy(etapes = listOf(EtapeFabrication("g", TypeEtape.CONGELATION, consigne = -30.0, duree = 240.0, inertie = 5.0)))) }
        vm.reglerPenetration(mapOf("g" to Penetration(30.0, 1.5, 168.04)))
        assertEquals(168.0, vm.parametres.value.procede.etapes.single().tempsCongelation)
    }
}
