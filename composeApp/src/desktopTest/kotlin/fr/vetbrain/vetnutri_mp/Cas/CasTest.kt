package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Data.AnimalApi
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.ConsultationApi
import fr.vetbrain.vetnutri_mp.Data.FoodApi
import fr.vetbrain.vetnutri_mp.Data.RationApi
import fr.vetbrain.vetnutri_mp.Data.RationItemApi
import fr.vetbrain.vetnutri_mp.Data.preparerCasAEnvoyer
import fr.vetbrain.vetnutri_mp.Data.anonymiserAnimal
import fr.vetbrain.vetnutri_mp.Data.NOM_ANIMAL_ANONYME
import fr.vetbrain.vetnutri_mp.Data.preparerCasRecu
import fr.vetbrain.vetnutri_mp.Data.elementsDuCas
import fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas
import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Cas envoyés pour avis ou correction : préparation de la fiche entière, fiche de lecture et
 * duplicata, parcours envoi → lien → commentaires, cas vivant et boîte de dépôt contre un faux
 * serveur.
 */
class CasTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private fun ration(id: String, consultation: String, numero: Int) = RationApi(
            uuid = id, consultationId = consultation, name = "Ration $numero", coef = 1.0, isCurrent = numero == 1, number = numero,
            specie = null, isRecipe = false, description = "",
            items = listOf(RationItemApi(uuid = "l-$id", foodId = "f-1", quantity = 120.0, proportion = 1.0))
    )

    private fun export(): String = json.encodeToString(ApiEnvelope.serializer(), ApiEnvelope(
            version = "1", generatedAtEpochMs = 0,
            animals = listOf(AnimalApi(
                    uuid = "a-1", name = "Rex", isDead = false, externalId = "250268", sexId = 1, specieId = "1",
                    ownerName = "Mme Durand", breed = "Beagle", summary = "", exam = true, examStudentNumber = "EX1",
                    consultations = listOf(
                            ConsultationApi(uuid = "c-1", objective = "Surpoids", weightKg = 14.0, rations = listOf(ration("r-1", "c-1", 1), ration("r-2", "c-1", 2))),
                            ConsultationApi(uuid = "c-2", objective = "Contrôle")
                    )
            )),
            foods = listOf(FoodApi(uuid = "f-1", name = "Croquettes test"))
    ))

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    @Test
    fun leCasPorteLAnimalEntierEtAnonymise() {
        val cas = preparerCasAEnvoyer(export(), anonymiser = true)
        val animal = json.decodeFromString(ApiEnvelope.serializer(), cas).animals.single()
        assertEquals(listOf("c-1", "c-2"), animal.consultations.map { it.uuid }, "toutes les consultations partent")
        assertEquals(listOf("r-1", "r-2"), animal.consultations.first().rations.map { it.uuid })
        assertEquals("anonyme", animal.ownerName)
        assertEquals("anonyme", animal.externalId)
        assertFalse(animal.exam, "un cas n'est pas une copie d'examen")
        assertNull(animal.examStudentNumber)

        val nominatif = json.decodeFromString(ApiEnvelope.serializer(), preparerCasAEnvoyer(export(), anonymiser = false)).animals.single()
        assertEquals("Mme Durand", nominatif.ownerName)
    }

    @Test
    fun lAnonymisationRetireAussiLeNomDeLAnimalEtLeJourDeNaissance() {
        val animal = AnimalApi(
                uuid = "a-1", name = "Rex", isDead = false, externalId = "250268", sexId = 1, specieId = "1",
                ownerName = "Mme Jeanne Durand", birthdate = kotlinx.datetime.LocalDate(2024, 5, 17), breed = "Beagle",
                summary = "Rex vit chez Mme Durand ; REX est gourmand. Durandal n'est pas visé.",
                consultations = listOf(ConsultationApi(uuid = "c-1", observation = "Puce 250268, propriétaire Jeanne."))
        )
        val a = anonymiserAnimal(animal)
        assertEquals(NOM_ANIMAL_ANONYME, a.name)
        assertEquals(kotlinx.datetime.LocalDate(2024, 5, 1), a.birthdate, "le mois reste")
        assertEquals("[…] vit chez Mme […] ; […] est gourmand. Durandal n'est pas visé.", a.summary, "mots entiers seulement")
        assertEquals("Puce […], propriétaire […].", a.consultations.single().observation)
    }

    @Test
    fun lAnonymisationEffaceAussiLesNomsDesRations() {
        val animal = AnimalApi(
                uuid = "a-1", name = "Rex", isDead = false, externalId = "", sexId = 1, specieId = "1",
                ownerName = "Mme Durand", breed = "Beagle", summary = "",
                consultations = listOf(ConsultationApi(uuid = "c-1", rations = listOf(
                        ration("r-1", "c-1", 1).copy(name = "Ration Rex – Mme Durand")
                )))
        )
        val a = anonymiserAnimal(animal)
        assertEquals(NOM_ANIMAL_ANONYME, a.name, "le nom posé à la racine n'est pas relu")
        assertEquals("Ration […] – Mme […]", a.consultations.single().rations.single().name)
    }

    @Test
    fun lAnonymisationEffaceLesNomsDeTousLesTextesDeLaFiche() {
        // Anamnèse, examen clinique, texte additionnel, nom de ration : tout champ texte est parcouru
        val animal = AnimalApi(
                uuid = "a-Durand", name = "Rex", isDead = false, externalId = "", sexId = 1, specieId = "1",
                ownerName = "M. Paul Durand", birthdate = null, breed = "Beagle", summary = "",
                consultations = listOf(ConsultationApi(
                        uuid = "c-Durand-1",
                        prescriptionAnamnese = "Rex vit chez M. Durand depuis 2022.",
                        prescriptionExamenClinique = "Paul signale une polyurie.",
                        prescriptionAdditionalText = "Rappeler Durand.",
                        methodAnalysis = "pesée"
                ))
        )
        val c = anonymiserAnimal(animal).consultations.single()
        assertEquals("[…] vit chez M. […] depuis 2022.", c.prescriptionAnamnese)
        assertEquals("[…] signale une polyurie.", c.prescriptionExamenClinique)
        assertEquals("Rappeler […].", c.prescriptionAdditionalText)
        assertEquals("pesée", c.methodAnalysis)
        // Les identifiants ne sont pas touchés (les accroches des commentaires en dépendent)
        assertEquals("c-Durand-1", c.uuid)
        assertEquals("a-Durand", anonymiserAnimal(animal).uuid)
    }

    @Test
    fun leDuplicataDUnCasAnonymiseEstNommeDApresLeTitre() {
        val casId = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val contenu = preparerCasAEnvoyer(export(), true)
        val duplicata = preparerCasRecu(casId, contenu, emptySet(), emptySet(), titreDuCas = "Chien · Surpoids")
        val importe = json.decodeFromString(ApiEnvelope.serializer(), assertNotNull(duplicata.json))
        assertEquals("Chien · Surpoids", importe.animals.single().name)
        // La fiche de lecture garde le nom neutre
        val lecture = preparerCasRecu(casId, contenu, emptySet(), emptySet(), lecture = true, titreDuCas = "Chien · Surpoids")
        assertEquals(NOM_ANIMAL_ANONYME, json.decodeFromString(ApiEnvelope.serializer(), assertNotNull(lecture.json)).animals.single().name)
        // Duplicatas reconnus dans la base ; une fiche de lecture n'en est pas un
        val ids = listOf(duplicata.animalId!!, lecture.animalId!!, "autre")
        assertEquals(mapOf(casId to duplicata.animalId), fr.vetbrain.vetnutri_mp.Cas.duplicatasDesCas(ids))
    }

    @Test
    fun chaqueLecteurImporteLeCasSousSesPropresIdentifiants() {
        val casId = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val contenu = preparerCasAEnvoyer(export(), true)
        fun importe(lecture: Boolean, lecteur: String?) = preparerCasRecu(casId, contenu, emptySet(), emptySet(), lecture = lecture, lecteur = lecteur)
        val martin = importe(true, "u-martin/e-martin")
        val bernard = importe(true, "u-bernard/e-ecole")
        val bernardAilleurs = importe(true, "u-bernard/e-perso")
        val ids = listOf(martin, bernard, bernardAilleurs).map { assertNotNull(it.animalId) }
        // Deux destinataires (ou un compte dans deux espaces) n'ont jamais les mêmes identifiants
        assertEquals(3, ids.toSet().size)
        assertEquals(ids[0], importe(true, "u-martin/e-martin").animalId, "stable pour un même lecteur")
        // Même cas, même élément d'origine pour tous
        assertTrue(ids.all { fr.vetbrain.vetnutri_mp.Data.remiseDeLAnimal(it) == casId })
        assertTrue(ids.all { identifiantDansLeCas(it) == "a-1" }, ids.toString())
        // Lecture : numéro pair ; duplicata : impair, reconnu comme tel
        val duplicata = assertNotNull(importe(false, "u-martin/e-martin").animalId)
        assertTrue(ids.none { fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas(it) })
        assertTrue(fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas(duplicata))
        assertEquals(mapOf(casId to duplicata), fr.vetbrain.vetnutri_mp.Cas.duplicatasDesCas(ids + duplicata))
        // Fiches restées : seulement les fiches de lecture de ce lecteur (ni duplicata, ni celle d'un collègue, ni un autre cas)
        val ancienne = assertNotNull(importe(true, null).animalId)
        assertEquals(listOf(ids[0], ancienne), fr.vetbrain.vetnutri_mp.Data.fichesDeLectureRestees(
                ids + duplicata + ancienne + "copie-11111111-2222-3333-4444-555555555555-0-a-1", setOf(casId), "u-martin/e-martin"))
        // Anciennes fiches (sans lecteur) : 0 en lecture, 1 pour le duplicata
        assertTrue(assertNotNull(importe(true, null).animalId).startsWith("copie-$casId-0-"))
        assertTrue(fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas(importe(false, null).animalId))
    }

    @Test
    fun lesAuteursDesConsultationsVoyagentAvecLeCas() {
        val a = fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation(
                consultationId = "c-1", createdBy = fr.vetbrain.vetnutri_mp.Compte.AuteurLigne("u-petit", "Dr Petit"), createdAt = "2026-12-01T10:00:00Z",
                updatedBy = fr.vetbrain.vetnutri_mp.Compte.AuteurLigne("u-durand", "Dr Durand"), updatedAt = "2026-12-02T10:00:00Z"
        )
        // Une consultation hors du cas n'est pas jointe ; les identifiants de compte ne partent pas
        val contenu = preparerCasAEnvoyer(export(), true, mapOf("c-1" to a, "c-autre" to a.copy(consultationId = "c-autre")))
        val lus = fr.vetbrain.vetnutri_mp.Data.auteursDuCas(contenu)
        assertEquals(setOf("c-1"), lus.keys)
        assertEquals("Dr Petit", lus["c-1"]?.createdBy?.displayName)
        assertEquals("", lus["c-1"]?.createdBy?.userId)
        assertFalse(contenu.contains("u-petit"))
        // Le contenu reste un export lisible ; l'import l'ignore ; le texte reste stable
        assertEquals(1, json.decodeFromString(ApiEnvelope.serializer(), contenu).animals.size)
        assertNotNull(preparerCasRecu("7c9e6679-7425-40de-944b-e07fc1f90ae7", contenu, emptySet(), emptySet(), lecture = true).json)
        assertEquals(contenu, preparerCasAEnvoyer(export(), true, mapOf("c-1" to a)))
        // Cas sans auteurs (ancien envoi, application sans compte)
        assertEquals(emptyMap(), fr.vetbrain.vetnutri_mp.Data.auteursDuCas(preparerCasAEnvoyer(export(), true)))
    }

    @Test
    fun lesContactsSontProposesSansDoublon() {
        val petit = fr.vetbrain.vetnutri_mp.Cas.ContactCas("u-petit", "Dr Petit", workspace = "Clinique des Tilleuls")
        val contacts = fr.vetbrain.vetnutri_mp.Cas.ContactsCas(
                recent = listOf(fr.vetbrain.vetnutri_mp.Cas.ContactCas("u-martin", "Dr Martin", lastAt = "2026-12-10T10:00:00Z"), petit.copy(workspace = null)),
                colleagues = listOf(petit, fr.vetbrain.vetnutri_mp.Cas.ContactCas("u-roux", "Dr Roux", workspace = "Clinique des Tilleuls"))
        )
        assertEquals(listOf("u-martin", "u-petit", "u-roux"), contacts.suggestions().map { it.userId })
        val vm = CasViewModel({ null }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        vm.ajouterContact(petit)
        vm.ajouterContact(petit)
        assertEquals(listOf("u-petit"), vm.ecran.value.destinatairesChoisis.map { it.userId })
        assertEquals("Clinique des Tilleuls", vm.ecran.value.destinatairesChoisis.single().structure)
    }

    @Test
    fun deuxPreparationsDeLaMemeFicheDonnentLeMemeTexte() {
        // La date de l'export ne compte pas : un cas vivant ne repart que si la fiche a changé
        val plusTard = export().replace("\"generatedAtEpochMs\":0", "\"generatedAtEpochMs\":123456")
        assertTrue(plusTard != export())
        assertEquals(preparerCasAEnvoyer(export(), true), preparerCasAEnvoyer(plusTard, true))
    }

    @Test
    fun lesElementsDuCasNommentChaqueAccroche() {
        val elements = elementsDuCas(preparerCasAEnvoyer(export(), true))
        assertEquals("Surpoids", elements[AncreCas.CONSULTATION to "c-1"]?.objet)
        assertNull(elements[AncreCas.CONSULTATION to "c-1"]?.rationId)
        val ration = assertNotNull(elements[AncreCas.RATION to "r-2"])
        assertEquals("c-1" to "Ration 2", ration.consultationId to ration.ration)
        val ligne = assertNotNull(elements[AncreCas.LIGNE to "l-r-1"])
        assertEquals(Triple("c-1", "r-1", "Croquettes test"), Triple(ligne.consultationId, ligne.rationId, ligne.aliment))
        assertNull(elements[AncreCas.LIGNE to "inconnue"])
        assertTrue(elementsDuCas("pas du json").isEmpty())
        assertTrue(elementsDuCas(null).isEmpty())
    }

    @Test
    fun leDuplicataADesIdentifiantsPropresEtNEstPasUnExamen() {
        val prete = preparerCasRecu("cas-9", preparerCasAEnvoyer(export(), true), alimentsConnus = setOf("f-1"), referencesConnues = emptySet())
        assertNull(prete.erreur)
        val importe = json.decodeFromString(ApiEnvelope.serializer(), assertNotNull(prete.json))
        val animal = importe.animals.single()
        assertEquals(prete.animalId, animal.uuid)
        assertTrue(animal.uuid != "a-1" && animal.uuid.contains("cas-9"), "identifiant propre au cas : ${animal.uuid}")
        assertFalse(animal.exam)
        assertNull(animal.examStudentId)
        assertEquals(2, animal.consultations.size, "la fiche importée est entière")
        assertTrue(importe.foods.isEmpty(), "un aliment connu du destinataire est cité, pas réécrit")
        assertEquals("f-1", animal.consultations.first().rations.first().items.single().foodId)
    }

    @Test
    fun laFicheDeLectureGardeLesAccrochesDeLAuteurSansToucherAuDuplicata() {
        val casId = "0f8fad5b-d9cb-469f-a165-70867728950e"
        val contenu = preparerCasAEnvoyer(export(), true)
        val lecture = preparerCasRecu(casId, contenu, emptySet(), emptySet(), lecture = true)
        val duplicata = preparerCasRecu(casId, contenu, emptySet(), emptySet())
        assertTrue(lecture.animalId != duplicata.animalId, "la fiche de lecture ne remplace jamais le duplicata")
        val animal = json.decodeFromString(ApiEnvelope.serializer(), assertNotNull(lecture.json)).animals.single()
        // Les identifiants importés ramènent à ceux de la fiche de l'auteur : mêmes accroches pour tous
        assertEquals("a-1", identifiantDansLeCas(animal.uuid))
        assertEquals(listOf("c-1", "c-2"), animal.consultations.map { identifiantDansLeCas(it.uuid) })
        val ration = animal.consultations.first().rations.first()
        assertEquals("r-1", identifiantDansLeCas(ration.uuid))
        assertEquals("l-r-1", identifiantDansLeCas(ration.items.single().uuid))
        assertEquals("r-1", identifiantDansLeCas("r-1"), "un identifiant de l'auteur reste tel quel")
    }

    /** Faux serveur : un cas, son jeton, ses commentaires. */
    private class FauxApi : AppelApi {
        var contenu: String? = null
        var vivant = false
        var misesAJour = 0
        var depot: String? = null
        val boites = mutableListOf<String>() // noms ; jeton = "BOITE-<n>"
        var jeton = "JETON"
        val commentaires = mutableListOf<Triple<String, String, Boolean>>() // id, corps JSON, traité
        var retire = false

        private fun cas(mien: Boolean, avecContenu: Boolean = false) = buildJsonObject {
            put("id", JsonPrimitive("k-1")); put("title", JsonPrimitive("Rex")); put("mine", JsonPrimitive(mien))
            put("open", JsonPrimitive(!retire)); put("revoked", JsonPrimitive(retire)); put("comments", JsonPrimitive(commentaires.size))
            put("live", JsonPrimitive(vivant))
            if (mien) put("animalId", JsonPrimitive("a-1"))
            if (misesAJour > 0) put("updatedAt", JsonPrimitive("2026-12-14T10:00:00Z"))
            if (avecContenu) put("content", JsonPrimitive(contenu))
        }.toString()

        private fun boite(i: Int, nom: String) = """{"id": "b-$i", "title": "$nom", "token": "BOITE-$i", "cases": 0}"""

        private fun commentaire(c: Triple<String, String, Boolean>): String {
            val o = Json.parseToJsonElement(c.second).jsonObject
            return buildJsonObject {
                put("id", JsonPrimitive(c.first)); put("resolved", JsonPrimitive(c.third)); put("mine", JsonPrimitive(true))
                listOf("anchorType", "anchorId", "kind", "body", "parentId").forEach { cle -> o[cle]?.let { put(cle, it) } }
            }.toString()
        }

        override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = when {
            chemin == "/cases" && methode == "GET" -> """{"sent": [${if (contenu != null) cas(true) else ""}], "received": []}"""
            chemin == "/cases" -> {
                val envoi = Json.parseToJsonElement(corps!!).jsonObject
                contenu = envoi["content"]!!.jsonPrimitive.content
                vivant = envoi["live"]?.jsonPrimitive?.content == "true"
                depot = envoi["dropbox"]?.jsonPrimitive?.content
                """{"case": ${cas(true)}, "token": "$jeton"}"""
            }
            chemin == "/cases/k-1/content" -> {
                if (!vivant) throw ApiException(409, "shared_case_frozen", "Ce cas est figé.")
                contenu = Json.parseToJsonElement(corps!!).jsonObject["content"]!!.jsonPrimitive.content
                misesAJour++
                """{"case": ${cas(true)}}"""
            }
            chemin == "/case-dropboxes" && methode == "GET" ->
                """{"dropboxes": [${boites.mapIndexed { i, nom -> boite(i, nom) }.joinToString(",")}]}"""
            chemin == "/case-dropboxes" -> {
                boites += Json.parseToJsonElement(corps!!).jsonObject["title"]!!.jsonPrimitive.content
                """{"dropbox": ${boite(boites.size - 1, boites.last())}}"""
            }
            chemin == "/case-dropboxes/check" -> {
                val i = boites.indices.firstOrNull { corps!!.contains("BOITE-$it") }
                        ?: throw ApiException(404, "dropbox_not_found", "Ce lien de dépôt n'est pas valable.")
                """{"title": "${boites[i]}", "owner": {"userId": "u-9", "displayName": "Pr Martin"}}"""
            }
            methode == "DELETE" && chemin.startsWith("/case-dropboxes/") -> "".also { boites.clear() }
            chemin == "/cases/open" -> {
                if (!corps!!.contains(jeton) || retire) throw ApiException(404, "shared_case_not_found", "Ce lien n'est pas valable.")
                """{"case": ${cas(false)}}"""
            }
            chemin == "/cases/k-1" && methode == "GET" -> """{"case": ${cas(false, avecContenu = true)}}"""
            chemin == "/cases/k-1/revoke" -> "".also { retire = true }
            chemin == "/cases/k-1/comments" && methode == "GET" -> """{"comments": [${commentaires.joinToString(",") { commentaire(it) }}]}"""
            chemin == "/cases/k-1/comments" -> Triple("m-${commentaires.size + 1}", corps!!, false).also { commentaires += it }.let { commentaire(it) }
            chemin.endsWith("/resolve") -> {
                val i = commentaires.indexOfFirst { chemin.contains("/${it.first}/") }
                commentaires[i] = commentaires[i].copy(third = corps!!.contains("true"))
                commentaire(commentaires[i])
            }
            methode == "DELETE" && chemin.startsWith("/cases/k-1/comments/") -> "".also { commentaires.removeAll { c -> chemin.endsWith(c.first) } }
            else -> throw ApiException(404, "not_found", "Route inconnue : $methode $chemin")
        }
    }

    @Test
    fun envoiLienPuisCommentairesAccroches() = runBlocking {
        val api = FauxApi()
        val vm = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)

        vm.envoyer("Rex", "Votre avis ?", "a-1", anonymiser = true, options = OptionsEnvoiCas(joursValidite = 30)) { export() }.join()
        assertEquals("https://vetnutri.fr/#cas=JETON", vm.ecran.value.lienCree)
        assertFalse(assertNotNull(api.contenu).contains("Mme Durand"), "le propriétaire ne part pas")
        assertTrue(api.contenu!!.contains("c-2"), "la fiche entière part")
        assertEquals(listOf("k-1"), vm.ecran.value.envoyes.map { it.id })

        // Le destinataire colle le lien : le cas et son contenu sont remis à la fiche animal
        var ouverts = 0
        vm.ouvrirLien("mauvais lien") { ouverts++ }.join()
        assertNotNull(vm.ecran.value.erreur)
        assertNull(vm.ecran.value.ouvert)
        var recu: CasEnvoye? = null
        vm.ouvrirLien(vm.ecran.value.lienCree!!) { recu = it; ouverts++ }.join()
        assertEquals(1, ouverts)
        assertEquals(api.contenu, recu?.content)
        assertEquals("k-1", vm.ecran.value.ouvert?.id)
        assertNull(vm.ecran.value.animalOuvert, "aucune fiche ne montre encore le cas")
        vm.rattacher("copie-k-1-0-a-1")
        assertEquals("copie-k-1-0-a-1", vm.ecran.value.animalOuvert)

        vm.commenter(AncreCas.LIGNE, "l-r-1", NatureCommentaire.ERREUR, "  ").join()
        assertTrue(vm.ecran.value.commentaires.isEmpty(), "un commentaire vide ne part pas")
        vm.commenter(AncreCas.LIGNE, "l-r-1", NatureCommentaire.ERREUR, "Quantité trop élevée").join()
        val commentaire = vm.ecran.value.commentaires.single()
        assertEquals("l-r-1", commentaire.anchorId)
        assertEquals(NatureCommentaire.ERREUR, commentaire.kind)

        vm.commenter(AncreCas.LIGNE, "l-r-1", NatureCommentaire.REMARQUE, "Corrigé", parentId = commentaire.id).join()
        assertEquals(commentaire.id, vm.ecran.value.commentaires.last().parentId)

        vm.traiter(commentaire, true).join()
        assertTrue(vm.ecran.value.commentaires.first().resolved)

        // Le commentaire supprimé emporte sa réponse
        vm.supprimerCommentaire(commentaire).join()
        assertTrue(vm.ecran.value.commentaires.isEmpty())

        vm.fermer().join()
        assertNull(vm.ecran.value.ouvert)
        assertNull(vm.ecran.value.animalOuvert)
        vm.retirerLien(vm.ecran.value.envoyes.single()).join()
        assertTrue(api.retire)
        assertTrue(vm.ecran.value.envoyes.single().revoked)
    }

    @Test
    fun unCasVivantSuitLaFicheEtUnCasFigeNeBougePas() = runBlocking {
        val api = FauxApi()
        val vm = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        var fiche = export()

        vm.envoyer("Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas(vivant = true)) { fiche }.join()
        assertTrue(api.vivant)
        assertEquals(listOf("k-1"), vm.ecran.value.casVivants("a-1").map { it.id })
        assertTrue(vm.ecran.value.casVivants("autre").isEmpty())

        // Fiche quittée sans changement : rien ne repart ; un autre animal ne touche pas au cas
        vm.actualiserCasVivants("a-1") { fiche }.join()
        vm.actualiserCasVivants("autre") { error("l'export d'un animal sans cas vivant n'est pas demandé") }.join()
        assertEquals(0, api.misesAJour)

        // Fiche modifiée : le cas reçoit la nouvelle fiche, toujours anonymisée
        fiche = fiche.replace("Surpoids", "Surpoids, régime revu")
        vm.actualiserCasVivants("a-1") { fiche }.join()
        assertEquals(1, api.misesAJour)
        assertTrue(api.contenu!!.contains("régime revu"))
        assertFalse(api.contenu!!.contains("Mme Durand"))
        assertNotNull(vm.ecran.value.envoyes.single().updatedAt)
        vm.actualiserCasVivants("a-1") { fiche }.join()
        assertEquals(1, api.misesAJour, "un contenu déjà envoyé ne repart pas")

        // Un cas figé n'est jamais renvoyé
        val fige = FauxApi()
        val vmFige = CasViewModel({ ClientCas(fige) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        vmFige.envoyer("Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas()) { fiche }.join()
        vmFige.actualiserCasVivants("a-1") { error("un cas figé ne demande pas d'export") }.join()
        assertEquals(0, fige.misesAJour)
        assertNull(vmFige.ecran.value.erreur)
    }

    @Test
    fun laBoiteDeDepotDUnEnseignantRecoitLeCas() = runBlocking {
        val api = FauxApi()
        val enseignant = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr/" }, Dispatchers.Unconfined)
        enseignant.creerBoite("  ").join()
        assertTrue(api.boites.isEmpty())
        enseignant.creerBoite("TD nutrition A3").join()
        val boite = enseignant.ecran.value.boites.single()
        val lien = enseignant.lienDeLaBoite(boite)
        assertEquals("https://vetnutri.fr/#depot=BOITE-0", lien)
        assertTrue(estLienDeDepot(lien))
        assertFalse(estLienDeDepot("https://vetnutri.fr/#cas=JETON"))

        // L'étudiant colle le lien de dépôt là où s'ouvrent les cas : rien ne s'ouvre, le lien est gardé
        val etudiant = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        etudiant.ouvrirLien(lien) { error("un lien de dépôt n'ouvre aucun cas") }.join()
        assertEquals(lien, etudiant.ecran.value.dernierDepot)
        assertEquals("Pr Martin", etudiant.ecran.value.boiteVerifiee?.owner?.displayName)
        assertNotNull(etudiant.ecran.value.message)

        // Un lien de dépôt faux n'envoie rien
        etudiant.envoyer("Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas(depot = "https://vetnutri.fr/#depot=INCONNU")) { export() }.join()
        assertNull(api.contenu)
        assertNotNull(etudiant.ecran.value.erreur)

        etudiant.envoyer("Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas(depot = lien)) { export() }.join()
        assertEquals(lien, api.depot)
        assertEquals("TD nutrition A3", etudiant.ecran.value.depotFait?.title)
        assertNull(etudiant.ecran.value.erreur)

        enseignant.supprimerBoite(boite).join()
        assertTrue(enseignant.ecran.value.boites.isEmpty())
    }

    @Test
    fun sansCompteLEcranLExplique() = runBlocking {
        val vm = CasViewModel({ null }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        vm.charger().join()
        assertFalse(vm.ecran.value.disponible)
        assertNull(vm.ecran.value.erreur)
    }

    @Test
    fun boiteDeReceptionFiltreeParEtatEtRecherche() {
        fun recu(id: String, etat: String?, nonLu: Boolean = false, nouveaux: Int = 0, de: String = "Léa", boite: String? = null) =
                fr.vetbrain.vetnutri_mp.Cas.CasEnvoye(id = id, title = "Cas $id", status = etat, unread = nonLu, newComments = nouveaux,
                        sender = fr.vetbrain.vetnutri_mp.Cas.PersonneCas("u", de), dropbox = boite)
        val recus = listOf(
                recu("a", EtatCas.A_TRAITER, nonLu = true, boite = "TD A3"),
                recu("b", EtatCas.EN_COURS, de = "Dr Élodie"),
                recu("c", EtatCas.AVIS_RENDU),
                // Avis rendu, puis réponse de l'auteur : le cas revient dans « À traiter »
                recu("d", EtatCas.AVIS_RENDU, nouveaux = 2)
        )
        // Un cas en cours (premier commentaire fait) reste à traiter jusqu'à l'avis rendu
        assertEquals(listOf("a", "b", "d"), recus.filtres(FiltreReception.A_TRAITER).map { it.id })
        assertEquals(listOf("b"), recus.filtres(FiltreReception.EN_COURS).map { it.id })
        assertEquals(listOf("c"), recus.filtres(FiltreReception.AVIS_RENDUS).map { it.id })
        assertEquals(4, recus.filtres(FiltreReception.TOUS).size)
        // Recherche sans accents ni casse : auteur, boîte de dépôt
        assertEquals(listOf("b"), recus.filtres(FiltreReception.TOUS, "elodie").map { it.id })
        assertEquals(listOf("a"), recus.filtres(FiltreReception.TOUS, "td a3").map { it.id })
        assertEquals(2, recus.nouveautes())

        val envoyes = listOf(fr.vetbrain.vetnutri_mp.Cas.CasEnvoye(id = "e", title = "Chat obèse", mine = true,
                recipients = listOf(fr.vetbrain.vetnutri_mp.Cas.DestinataireCas(displayName = "Pr Martin"))))
        assertEquals(listOf("e"), envoyes.recherches("martin").map { it.id })
        assertTrue(envoyes.recherches("dupont").isEmpty())
    }

    @Test
    fun leDestinataireDitOuIlEnEst() = runBlocking {
        var etat = EtatCas.A_TRAITER
        var nonLu = true
        val appels = mutableListOf<String>()
        fun cas() = """{"id": "k-1", "title": "Rex", "mine": false, "status": "$etat", "unread": $nonLu, "newComments": 1}"""
        val api = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
                appels += "$methode $chemin"
                return when {
                    chemin == "/cases" -> """{"sent": [], "received": [${cas()}]}"""
                    chemin == "/case-dropboxes" -> """{"dropboxes": []}"""
                    chemin == "/cases/k-1/status" -> {
                        etat = Json.parseToJsonElement(corps!!).jsonObject["status"]!!.jsonPrimitive.content
                        """{"case": ${cas()}}"""
                    }
                    else -> throw ApiException(404, "not_found", "Route inconnue : $methode $chemin")
                }
            }
        }
        val vm = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Default)
        // Pastille de l'icône : lecture silencieuse, sans barre de progression
        vm.chargerEnSilence().join()
        assertEquals(1, vm.ecran.value.nouveautes)
        assertEquals(false, vm.ecran.value.chargement)
        val recu = vm.ecran.value.recus.single()
        assertTrue(recu.unread)

        vm.changerEtat(recu, EtatCas.AVIS_RENDU).join()
        assertNull(vm.ecran.value.erreur)
        assertEquals(EtatCas.AVIS_RENDU, vm.ecran.value.recus.single().status)
        assertTrue("POST /cases/k-1/status" in appels)

        // Filtre et onglet gardés par le modèle (aller-retour vers la fiche)
        vm.choisirOnglet(1)
        vm.choisirFiltre(FiltreReception.TOUS)
        assertEquals(1, vm.ecran.value.onglet)
        assertEquals(FiltreReception.TOUS, vm.ecran.value.filtre)
    }

    @Test
    fun unEtudiantAdresseSonCasAUnEnseignantDeLAnnuaire() = runBlocking {
        val requetes = mutableListOf<Pair<String, String?>>()
        val api = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
                requetes += "$methode $chemin" to corps
                return when {
                    chemin == "/directory/me" -> """{"entry": null, "allowed": false, "kind": null}"""
                    chemin.startsWith("/directory") -> """{"entries": [
                        {"userId": "u-1", "displayName": "Pr Paul", "kind": "enseignant", "specialties": ["nutrition"], "structure": "École", "acceptsCases": true},
                        {"userId": "u-2", "displayName": "Dr Fermé", "kind": "veterinaire", "acceptsCases": false}]}"""
                    chemin == "/case-notifications" && methode == "GET" -> """{"mail": "each"}"""
                    chemin == "/case-notifications" -> corps!!
                    chemin == "/cases" && methode == "POST" -> """{"case": {"id": "k-9", "title": "Rex", "mine": true}, "token": "T"}"""
                    else -> throw ApiException(404, "not_found", "$methode $chemin")
                }
            }
        }
        val vm = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)

        // Un étudiant ne s'inscrit pas : les enseignants lui sont proposés d'abord
        vm.chargerAnnuaire().join()
        assertEquals("GET /directory?kind=enseignant", requetes.last().first)
        assertEquals(listOf("u-1", "u-2"), vm.ecran.value.annuaire.map { it.userId })
        assertFalse(assertNotNull(vm.ecran.value.monAnnuaire).allowed)
        assertEquals(CourrielsCas.CHAQUE, vm.ecran.value.courriels)
        vm.chercherAnnuaire(" élodie lyon ", null, "nephrologie").join()
        assertEquals("GET /directory?q=%C3%A9lodie%20lyon&specialty=nephrologie", requetes.last().first)

        // Un compte qui ne prend pas de cas ne se choisit pas ; pas de doublon
        val (paul, ferme) = vm.ecran.value.annuaire
        vm.ajouterDestinataire(ferme)
        assertTrue(vm.ecran.value.destinatairesChoisis.isEmpty())
        vm.ajouterDestinataire(paul)
        vm.ajouterDestinataire(paul)
        assertEquals(listOf("u-1"), vm.ecran.value.destinatairesChoisis.map { it.userId })

        vm.envoyer("Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas(destinataires = listOf("u-1"), urgence = UrgenceCas.SOUS_48H)) { export() }.join()
        val envoi = Json.parseToJsonElement(assertNotNull(requetes.last().second)).jsonObject
        assertEquals(listOf("u-1"), envoi["recipients"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("soon", envoi["urgency"]!!.jsonPrimitive.content)
        assertEquals(listOf("Pr Paul"), vm.ecran.value.adresseA)
        assertTrue(vm.ecran.value.destinatairesChoisis.isEmpty(), "le choix ne vaut que pour cet envoi")
        vm.oublierLien()
        assertTrue(vm.ecran.value.adresseA.isEmpty())

        // Sans destinataire, l'urgence ne part pas
        vm.envoyer("Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas(urgence = UrgenceCas.URGENT)) { export() }.join()
        val simple = Json.parseToJsonElement(assertNotNull(requetes.last().second)).jsonObject
        assertNull(simple["recipients"])
        assertNull(simple["urgency"])

        vm.choisirCourriels(CourrielsCas.AUCUN).join()
        assertEquals(CourrielsCas.AUCUN, vm.ecran.value.courriels)

        // Serveur sans annuaire : l'onglet le dit, sans erreur
        val ancien = CasViewModel({ ClientCas(object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = throw ApiException(404, "not_found", "Route inconnue")
        }) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        ancien.chargerAnnuaire().join()
        assertFalse(ancien.ecran.value.annuaireDisponible)
        assertNull(ancien.ecran.value.erreur)
        assertEquals(TypeAnnuaire.ENSEIGNANT, MonAnnuaire(allowed = false).typeProposeParDefaut())
        assertNull(MonAnnuaire(allowed = true).typeProposeParDefaut())
    }

    @Test
    fun retourDeRefereEtEnvoiParAdresse() = runBlocking {
        val requetes = mutableListOf<String?>()
        val api = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = when {
                chemin == "/cases" && methode == "GET" -> """{"sent": [], "received": [
                    {"id": "0f8fad5b-d9cb-469f-a165-70867728950e", "title": "Rex", "mine": false, "sender": {"userId": "u-7", "displayName": "Dr Traitant"}},
                    {"id": "k-2", "title": "Retour : Félix", "mine": false, "readOnly": true, "replyTo": {"id": "k-1", "title": "Félix"},
                     "invitations": [{"email": "a@b.fr"}]}]}"""
                chemin == "/case-dropboxes" -> """{"dropboxes": []}"""
                chemin == "/cases" -> { requetes += corps; """{"case": {"id": "k-3", "title": "Retour", "mine": true}, "token": "T"}""" }
                else -> throw ApiException(404, "not_found", "$methode $chemin")
            }
        }
        val vm = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        vm.charger().join()
        val (origine, retour) = vm.ecran.value.recus
        assertTrue(retour.readOnly)
        assertEquals("Félix", retour.replyTo?.title)

        // La fiche dupliquée d'un cas reçu propose le retour à son auteur ; une autre fiche, non
        assertEquals(origine, casRecuDOrigine("copie-0f8fad5b-d9cb-469f-a165-70867728950e-1-a-1", vm.ecran.value.recus))
        assertNull(casRecuDOrigine("a-1", vm.ecran.value.recus))

        vm.envoyer("Retour : Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas(
                reponseA = origine.id, lectureSeule = true, courriels = listOf(" Confrere@Exemple.fr ", "confrere@exemple.fr"), urgence = UrgenceCas.URGENT
        )) { export() }.join()
        val corps = Json.parseToJsonElement(assertNotNull(requetes.last())).jsonObject
        assertEquals(origine.id, corps["replyTo"]!!.jsonPrimitive.content)
        assertEquals("true", corps["readOnly"]!!.jsonPrimitive.content)
        assertEquals(listOf("Confrere@Exemple.fr"), corps["emails"]!!.jsonArray.map { it.jsonPrimitive.content }, "une adresse, une fois")
        assertEquals("urgent", corps["urgency"]!!.jsonPrimitive.content)
        assertEquals(listOf("Confrere@Exemple.fr", "Dr Traitant"), vm.ecran.value.adresseA)

        assertTrue(adresseValide(" a.b@exemple.fr "))
        assertFalse(adresseValide("a.b@exemple"))
        assertFalse(adresseValide("a b@exemple.fr"))
    }

    @Test
    fun coAuteursEtMiseAJourDUnCasFigeDansLeMemeFil() = runBlocking {
        val requetes = mutableListOf<Pair<String, String?>>()
        val api = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = when {
                chemin == "/cases" && methode == "GET" -> """{"sent": [], "received": [
                    {"id": "k-9", "title": "Rex", "mine": false, "coauthor": true, "animalId": "a-1", "status": "new"}]}"""
                chemin == "/case-dropboxes" -> """{"dropboxes": []}"""
                chemin == "/cases/settings" && methode == "GET" -> """{"importWorkspaceId": null}"""
                chemin == "/cases/settings" -> { requetes += chemin to corps; """{"importWorkspaceId": "w-clinique"}""" }
                chemin == "/cases" -> { requetes += chemin to corps; """{"case": {"id": "k-1", "title": "Rex", "mine": true}, "token": "T"}""" }
                chemin == "/cases/k-1/content" -> { requetes += chemin to corps; """{"case": {"id": "k-1", "title": "Rex", "mine": true, "updatedAt": "2026-12-16T10:00:00Z"}}""" }
                else -> throw ApiException(404, "not_found", "$methode $chemin")
            }
        }
        val auteur = { id: String, nom: String -> fr.vetbrain.vetnutri_mp.Compte.AuteurLigne(id, nom) }
        val auteurs = mapOf("c-1" to fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation(
                consultationId = "c-1", createdBy = auteur("u-petit", "Dr Petit"), updatedBy = auteur("u-roux", "Dr Roux")))
        val vm = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined, auteurs = { auteurs })

        // Co-auteur : suit le cas, ne le « traite » pas tant qu'il n'y a rien de nouveau
        vm.charger().join()
        val suivi = vm.ecran.value.recus.single()
        assertTrue(suivi.coauthor)
        assertEquals(emptyList(), listOf(suivi).filtres(fr.vetbrain.vetnutri_mp.Cas.FiltreReception.A_TRAITER))

        // Les comptes des consultations partent comme co-auteurs (le serveur ne garde que les collègues)
        vm.envoyer("Rex", "", "a-1", anonymiser = true, options = OptionsEnvoiCas()) { export() }.join()
        val envoi = Json.parseToJsonElement(assertNotNull(requetes.last().second)).jsonObject
        assertEquals(listOf("u-petit", "u-roux"), envoi["coAuthors"]!!.jsonArray.map { it.jsonPrimitive.content })

        // Cas figé : « Mettre à jour le cas » renvoie la fiche du moment ; inchangée, rien ne part
        val cas = vm.ecran.value.envoyes.first()
        vm.mettreAJourCas(cas, "a-1") { export() }.join()
        assertEquals("/cases", requetes.last().first, "fiche inchangée : pas d'envoi")
        vm.mettreAJourCas(cas, "a-1") { export().replace("Surpoids", "Surpoids, contrôle à 1 mois") }.join()
        assertEquals("/cases/k-1/content", requetes.last().first)
        assertEquals("2026-12-16T10:00:00Z", vm.ecran.value.envoyes.first().updatedAt)

        // Espace des cas reçus
        vm.chargerReglage().join()
        assertTrue(vm.ecran.value.reglageDisponible)
        vm.choisirEspaceDesCas("w-clinique").join()
        assertEquals("w-clinique", vm.ecran.value.espaceDesCas)
    }

    @Test
    fun unDuplicataSeDeplaceSousLeNumeroDuNouvelEspace() {
        val cas = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        // Duplicata importé dans l'espace de départ
        val depart = preparerCasRecu(cas, export(), emptySet(), emptySet(), lecteur = "u-1/w-perso")
        val animalDepart = assertNotNull(depart.animalId)
        assertTrue(fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas(animalDepart))
        // Préfixe retiré partout : la fiche redevient celle du cas, et se réimporte sous un autre numéro
        val contenu = assertNotNull(fr.vetbrain.vetnutri_mp.Cas.contenuADeplacer(assertNotNull(depart.json), animalDepart))
        assertFalse(contenu.contains(animalDepart.removeSuffix("a-1")))
        val arrivee = preparerCasRecu(cas, contenu, emptySet(), emptySet(), lecteur = "u-1/w-clinique")
        val animalArrivee = assertNotNull(arrivee.animalId)
        assertTrue(animalArrivee != animalDepart && fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas(animalArrivee))
        assertEquals("a-1", fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas(animalArrivee), "les commentaires suivent")
        assertTrue(assertNotNull(arrivee.json).contains(fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas(animalArrivee)))
        // Une fiche ordinaire ou une fiche de lecture ne se déplace pas
        assertNull(fr.vetbrain.vetnutri_mp.Cas.contenuADeplacer(export(), "a-1"))
        val lecture = assertNotNull(preparerCasRecu(cas, export(), emptySet(), emptySet(), lecture = true, lecteur = "u-1/w-perso").animalId)
        assertNull(fr.vetbrain.vetnutri_mp.Cas.contenuADeplacer(export(), lecture))
    }
}
