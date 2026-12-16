package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Export.CliniqueInfo
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.ExportData
import fr.vetbrain.vetnutri_mp.Export.HtmlDocumentBuilder
import fr.vetbrain.vetnutri_mp.Export.IdentiteDocuments
import fr.vetbrain.vetnutri_mp.Export.PractitionerInfo
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdentiteEspaceTest {
    private val png = "iVBORw0KGgo="

    @AfterTest
    fun oublier() {
        IdentiteDocuments.courante = null
    }

    @Test
    fun lesCoordonneesGardentLesAutresChampsDuServeur() = runBlocking {
        var envoye: String? = null
        val api = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = when {
                chemin == "/workspaces/w-1" && methode == "GET" ->
                    """{"id": "w-1", "name": "Clinique des Tilleuls", "coordonnees": {"ville": "Valence", "siret": "123"}}"""
                chemin == "/workspaces/w-1" -> { envoye = corps; """{"id": "w-1", "name": "Clinique des Tilleuls", "coordonnees": {"ville": "Lyon", "siret": "123"}}""" }
                chemin == "/workspaces/w-1/logo" && methode == "GET" -> """{"logo": {"mime": "image/png", "data": "$png"}}"""
                else -> throw ApiException(404, "not_found", chemin)
            }
        }
        val client = ClientIdentiteEspace(api)
        val lue = client.identite("w-1")
        assertEquals("Valence", lue.coordonnees.ville)
        assertEquals("data:image/png;base64,$png", lue.pourDocuments()?.logoDataUri)
        val modifiee = client.modifierCoordonnees("w-1", lue.coordonnees.copy(ville = " Lyon "), lue.brut)
        val coord = Json.parseToJsonElement(envoye!!).jsonObject["coordonnees"]!!.jsonObject
        assertEquals("123", coord["siret"]!!.jsonPrimitive.content, "un champ inconnu de l'application reste")
        assertEquals("Lyon", coord["ville"]!!.jsonPrimitive.content)
        assertEquals("Lyon", modifiee.coordonnees.ville)
        // Rien de renseigné : pas d'en-tête d'espace
        assertNull(IdentiteEspace("Perso", CoordonneesEspace(), null).pourDocuments())
    }

    @Test
    fun lOrdonnanceEtLeCompteRenduPortentLeLogoDeLEspaceOuvert() = runBlocking {
        val praticien = PractitionerInfo("Dr Petit", "12345", "1 rue perso", "26000", "Valence", "0600000000", "perso@exemple.fr")
        IdentiteDocuments.courante = CliniqueInfo("Clinique des Tilleuls", "12 avenue des Tilleuls", "69000", "Lyon", "0400000000", "", "data:image/png;base64,$png")
        val ordonnance = HtmlDocumentBuilder.buildHtml(DocumentType.PRESCRIPTION, ExportData(null, null, null, practitioner = praticien))
        assertTrue(ordonnance.contains("<img src='data:image/png;base64,$png'"))
        assertTrue(ordonnance.contains("Dr Petit") && ordonnance.contains("12345"), "nom et numéro d'ordre du praticien")
        assertTrue(ordonnance.contains("12 avenue des Tilleuls") && ordonnance.contains("0400000000"), "coordonnées de la clinique")
        assertFalse(ordonnance.contains("1 rue perso"))
        assertTrue(ordonnance.contains("perso@exemple.fr"), "courriel vide pour la clinique : celui du praticien")
        val compteRendu = HtmlDocumentBuilder.buildHtml(DocumentType.RATION_ANALYSIS, ExportData(null, null, null))
        assertTrue(compteRendu.contains("Clinique des Tilleuls") && compteRendu.contains("<img src='data:image/png"))

        // Jamais une adresse externe ni une image d'un autre type
        IdentiteDocuments.courante = CliniqueInfo("X", "", "", "", "", "", "https://exemple.fr/logo.png")
        assertFalse(HtmlDocumentBuilder.buildHtml(DocumentType.PRESCRIPTION, ExportData(null, null, null, practitioner = praticien)).contains("<img"))
        IdentiteDocuments.courante = CliniqueInfo("X", "", "", "", "", "", "data:image/svg+xml;base64,PHN2Zz4=")
        assertFalse(HtmlDocumentBuilder.buildHtml(DocumentType.RATION_ANALYSIS, ExportData(null, null, null)).contains("<img"))
        // Sans espace : l'en-tête des préférences, comme avant
        IdentiteDocuments.courante = null
        val sansEspace = HtmlDocumentBuilder.buildHtml(DocumentType.PRESCRIPTION, ExportData(null, null, null, practitioner = praticien))
        assertTrue(sansEspace.contains("1 rue perso") && !sansEspace.contains("<img"))
    }
}
