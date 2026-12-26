package fr.vetbrain.vetnutri_mp.Outils

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword
import fr.vetbrain.vetnutri_mp.Data.NutrientQuantity
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.SupplementalvariableP
import fr.vetbrain.vetnutri_mp.Data.TypeAnimalTroupeau
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.Enumer.ContEnum
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrient
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrientRegistry
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.FoodKind
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientResolver
import fr.vetbrain.vetnutri_mp.Enumer.Sex
import fr.vetbrain.vetnutri_mp.Enumer.UnitEnum
import fr.vetbrain.vetnutri_mp.Enumer.VariableKind
import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Export.RichTextContent
import fr.vetbrain.vetnutri_mp.Export.SectionCategory
import fr.vetbrain.vetnutri_mp.Export.TextBlock
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/**
 * Animaux, consultations, rations et aliments **fictifs** de la base d'exemple du paquet R. Chaque
 * cas exerce une règle du calcul : poids idéal, coefficients, référence maladie, énergie
 * complémentaire (équation ENERCOMP), étape de plan, énergie par espèce, énergie calculée par une
 * équation, acides aminés masqués (VF24), nutriment personnalisé, consultation sans poids, troupeau.
 *
 * Les textes contiennent exprès des caractères spéciaux de LaTeX (`%`, `&`, `_`) et des accents.
 */
internal object ExemplePaquetR {

    // Référentiels et aliments repris du catalogue livré
    const val REF_CHIEN_GRAND = "105a39b1-c797-4b72-a4db-79035df1c19d"
    const val REF_CHIEN_CROISSANCE = "b2f03b6e-014f-49f2-9e08-a644cb1bec17"
    const val REF_CHAT = "a4c16357-5ca0-40e0-b6a7-10fb2891c77a"
    const val REF_CKD_CHIEN = "84f4633d-cfeb-4c03-96a6-1d6d7c0eccd2"
    const val REF_CKD_CHAT = "e494287e-5532-4f89-85ad-aaa8248053b4"
    const val REF_EFFORT_CHIEN = "f0bfc8e0-3ab3-44eb-9914-fe4c7af6db08"
    val REFERENCES = setOf(
        REF_CHIEN_GRAND, REF_CHIEN_CROISSANCE, REF_CHAT, REF_CKD_CHIEN, REF_CKD_CHAT, REF_EFFORT_CHIEN
    )

    private const val POULET = "d574eae6-f154-4fa7-9c9b-843efa52268f"
    private const val RIZ = "2fb7deae-e18d-4bab-901b-3422a93ae058"
    private const val COURGETTE = "c30f67bf-8724-474e-ba83-baf9e66471b6"
    private const val COLZA = "2deafdd8-c18d-45ce-8e73-f5b76db05151"
    private const val SEL = "9e4b45dd-7953-49a3-a79a-7b36a7dbc7d7"
    val ALIMENTS_DU_CATALOGUE = setOf(POULET, RIZ, COURGETTE, COLZA, SEL)

    private const val DATE_FICHES = "2026-01-15"

    /** Date fixe des conseils : le fichier d'exemple ne change pas à chaque export. */
    private val EPOQUE = Instant.fromEpochMilliseconds(0)

    private fun nutriment(etiquette: String): Nutrient = NutrientResolver.resolveStoredLabel(etiquette)

    private fun aliment(
        uuid: String, nom: String, type: FoodKind, especes: List<Espece>, energies: Map<Espece, Double>,
        base: String, valeurs: Map<String, Double>
    ) = AlimentEv(
        uuid = uuid, nom = nom, typeAliment = type, brand = "Marque fictive", gamme = "Exemple", dataB = base,
        consistent = true, lastUpdateDate = DATE_FICHES, especes = especes.map { it.name }.toMutableList(),
        energieParEspece = energies.mapKeys { it.key.name },
        valMap = valeurs.entries.associateTo(linkedMapOf()) { (etiquette, valeur) ->
            nutriment(etiquette).let { it to NutrientQuantity(valeur, it.unite) }
        }
    )

    /** Aliments fictifs. Le nutriment personnalisé est déclaré avant d'être cité par son étiquette. */
    fun aliments(): List<AlimentEv> {
        CustomNutrientRegistry.register(CustomNutrient("Glucosamine", "GLUCOSAMINE", "mg", UnitEnum.BUmg))
        return listOf(
            // Ni énergie, ni ENA, ni cellulose : tout vient des équations du référentiel
            aliment(
                "ex-croquettes-chien", "Croquettes chien adulte (exemple)", FoodKind.COMPLET, listOf(Espece.CHIEN),
                emptyMap(), "EXEMPLE",
                mapOf(
                    "HUMIDITE" to 8.0, "PROTEINE" to 26.0, "LIPIDE" to 14.0, "CENDRE" to 6.5, "FIBRETOT" to 7.2,
                    "CAL" to 1.1, "PHOS" to 0.85, "NA" to 0.35, "K" to 0.7, "MG" to 0.12, "CHL" to 0.6,
                    "FE" to 18.0, "CU" to 1.5, "ZN" to 17.0, "MN" to 4.5, "I" to 200.0, "SE" to 25.0,
                    "VITA" to 1500.0, "VITD" to 100.0, "VITE" to 45.0, "O6" to 3.1, "O3" to 0.45,
                    "LYSINE" to 5.2, "METHIONINE" to 1.9, "CYSTEINE" to 1.1, "GLUCOSAMINE" to 40.0
                )
            ),
            // Énergie donnée pour le chat seulement
            aliment(
                "ex-patee-chat", "Pâtée chat stérilisé (exemple)", FoodKind.COMPLET, listOf(Espece.CHAT),
                mapOf(Espece.CHAT to 84.0), "EXEMPLE",
                mapOf(
                    "HUMIDITE" to 79.0, "PROTEINE" to 10.4, "LIPIDE" to 4.6, "CENDRE" to 2.0, "CELLULOSE" to 0.4,
                    "ENA" to 3.6, "CAL" to 0.26, "PHOS" to 0.22, "NA" to 0.11, "K" to 0.21, "MG" to 0.019,
                    "ZN" to 2.4, "CU" to 0.2, "TAURINE" to 0.07, "LYSINE" to 7.0
                )
            ).copy(cont = ContEnum.SACHET, quantInt = 60.0),
            // Énergie donnée pour le chien : pour un chat, l'application la calcule par l'équation.
            // Base « VF24 » : ses acides aminés ne sont jamais utilisés.
            aliment(
                "ex-croquettes-vf24", "Croquettes chien et chat (exemple)", FoodKind.COMPLET,
                listOf(Espece.CHIEN, Espece.CHAT), mapOf(Espece.CHIEN to 382.0), "VF24",
                mapOf(
                    "HUMIDITE" to 7.0, "PROTEINE" to 34.0, "LIPIDE" to 15.0, "CENDRE" to 7.5, "CELLULOSE" to 3.0,
                    "CAL" to 1.2, "PHOS" to 0.95, "NA" to 0.5, "K" to 0.8, "MG" to 0.08, "ZN" to 16.0, "CU" to 1.4,
                    "TAURINE" to 0.2, "LYSINE" to 5.5, "VITD" to 90.0
                )
            ),
            aliment(
                "ex-complement", "Complément minéral vitaminé (exemple)", FoodKind.COMPLEMENTAIRE,
                listOf(Espece.CHIEN, Espece.CHAT), emptyMap(), "EXEMPLE",
                mapOf(
                    "HUMIDITE" to 3.0, "PROTEINE" to 20.0, "LIPIDE" to 2.0, "CENDRE" to 50.0, "CELLULOSE" to 1.0,
                    "ENA" to 24.0, "CAL" to 16.0, "PHOS" to 4.5, "MG" to 0.3, "NA" to 0.2, "K" to 0.8,
                    "FE" to 90.0, "CU" to 9.0, "ZN" to 140.0, "MN" to 9.0, "I" to 3000.0, "SE" to 300.0,
                    "VITA" to 25000.0, "VITD" to 2500.0, "VITE" to 400.0, "VITB1" to 25.0
                )
            )
        )
    }

    private fun ration(
        uuid: String, nom: String, actuelle: Boolean, numero: Int, espece: Espece,
        vararg quantites: Pair<String, Double>
    ) = Ration(
        uuid = uuid, name = nom, actual = actuelle, number = numero, espece = espece.label,
        alimentMutableList = quantites.mapIndexedTo(mutableListOf()) { i, (aliment, quantite) ->
            AlimentRation(uuid = "$uuid-l${i + 1}", uuidUnif = aliment, refAlimUnif = aliment, quantite = quantite, refRation = uuid)
        }
    )

    private fun pesees(animal: String, vararg valeurs: Pair<String, Double>) =
        valeurs.mapIndexedTo(mutableListOf()) { i, (date, poids) ->
            WeightDate(uuid = "$animal-p${i + 1}", refAnimal = animal, date = LocalDate.parse(date), value = poids)
        }

    private fun variable(type: VariableKind, valeur: Double) = SupplementalvariableP(type, valeur)

    val motsCles = listOf(
        ConsultationKeyword(uuid = "ex-mot-obesite", label = "Obésité"),
        ConsultationKeyword(uuid = "ex-mot-renal", label = "Maladie rénale chronique")
    )

    fun animaux(): List<AnimalEv> = listOf(
        AnimalEv(
            uuid = "ex-rex", nom = "Rex", id = "EX-001", sexId = Sex.MALE_CASTRE.id, specieId = Espece.CHIEN.label,
            ownerName = "Dominique Exemple", birthdate = LocalDate(2018, 4, 12), race = "Berger allemand",
            summary = "Surpoids ancien ; vit en maison & jardin.",
            weightHistory = pesees(
                "ex-rex", "2024-09-02" to 41.2, "2024-12-05" to 40.1, "2025-03-10" to 38.6, "2025-04-14" to 37.4,
                "2025-05-19" to 36.3, "2025-06-16" to 35.4, "2025-07-28" to 34.1, "2025-09-22" to 32.9
            )
        ),
        AnimalEv(
            uuid = "ex-mina", nom = "Mina", id = "EX-002", sexId = Sex.FEMELLE_STERILISEE.id, specieId = Espece.CHAT.label,
            ownerName = "Camille Exemple", birthdate = LocalDate(2016, 9, 1), race = "Européen",
            weightHistory = pesees("ex-mina", "2024-11-20" to 4.6, "2025-02-03" to 4.4, "2025-05-06" to 4.3)
        ),
        AnimalEv(
            uuid = "ex-pixel", nom = "Pixel", id = "EX-003", sexId = Sex.ID_NON_PRECISE, specieId = Espece.CHIEN.label,
            ownerName = "Camille Exemple", birthdate = LocalDate(2025, 5, 2), race = "Croisé",
            weightHistory = pesees("ex-pixel", "2025-07-01" to 4.1, "2025-08-04" to 6.8, "2025-09-08" to 9.2)
        ),
        AnimalEv(
            uuid = "ex-meute", nom = "Meute de la ferme", id = "EX-004", sexId = Sex.ID_NON_PRECISE,
            specieId = Espece.CHIEN.label, ownerName = "Dominique Exemple",
            typesTroupeau = mutableListOf(
                TypeAnimalTroupeau("ex-meute-a", "Adultes", 6, 28.0, Espece.CHIEN.name),
                TypeAnimalTroupeau("ex-meute-b", "Jeunes", 3, 14.0, Espece.CHIEN.name)
            )
        )
    )

    val conseils = listOf(
        HtmlSection(
            "ex-conseil-pesee", "Pesées",
            RichTextContent(listOf(
                TextBlock.Paragraph("ex-conseil-pesee-1", "Peser Rex à jeun."), TextBlock.ListBlock("ex-conseil-pesee-2", listOf("chaque semaine", "sur la même balance"))
            )), SectionCategory.CONSEIL_NUTRITIONNEL, createdAt = EPOQUE, updatedAt = EPOQUE
        )
    )

    fun consultations(): List<ConsultationEv> = listOf(
        // Poids idéal, K1 et coefficient d'ajustement
        ConsultationEv(
            uuid = "ex-rex-c1", idAnim = "ex-rex", date = LocalDate(2025, 3, 10), objectConsult = "Surpoids : perte de poids",
            observation = "Appétit conservé.\nEnviron 15 % de l'énergie vient des friandises & restes de table.",
            cRendu = "Objectif : 32 kg, sans dépasser 1 % du poids par semaine.",
            weight = 38.6, idealWeight = 32.0, BCS = 8, k1Id = "ex-k1", k1Value = 0.9, coefficientAjustement = 0.85,
            referenceGeneraleId = REF_CHIEN_GRAND, keywordIds = mutableListOf("ex-mot-obesite"),
            rations = mutableListOf(
                ration("ex-rex-c1-r1", "Croquettes actuelles", true, 1, Espece.CHIEN, "ex-croquettes-chien" to 385.0),
                ration(
                    "ex-rex-c1-r2", "Ration ménagère", false, 2, Espece.CHIEN,
                    POULET to 420.0, RIZ to 180.0, COURGETTE to 420.0, COLZA to 18.0, "ex-complement" to 14.0, SEL to 1.0
                )
            )
        ),
        // Référence maladie et plan : l'étape a son propre poids, jamais le poids idéal
        ConsultationEv(
            uuid = "ex-rex-c2", idAnim = "ex-rex", date = LocalDate(2025, 6, 16), objectConsult = "Suivi : créatinine à 160_µmol/L",
            observation = "Perte de poids régulière.", weight = 35.4, idealWeight = 32.0, BCS = 7, coefficientAjustement = 0.8,
            referenceGeneraleId = REF_CHIEN_GRAND, referencesMaladies = mutableListOf(REF_CKD_CHIEN),
            keywordIds = mutableListOf("ex-mot-obesite", "ex-mot-renal"),
            prescriptionAnamnese = "Stérilisé à 1 an.\nBoit davantage depuis deux mois.", prescriptionExamenClinique = "Bon état général.",
            prescriptionFacteurNutritionnelClef = "Phosphore et protéines", prescriptionAdditionalText = "Prochaine visite dans 3 mois.",
            prescriptionSelectedRationIds = mutableListOf("ex-rex-c2-r1"), prescriptionSelectedConseilIds = mutableListOf("ex-conseil-pesee"),
            prescriptionLocalHtmlSections = mutableListOf(
                HtmlSection("ex-local", "Transition", RichTextContent(listOf(TextBlock.RawHtml("ex-local-1", "<p>Sur <b>7&nbsp;jours</b>.</p><ul><li>25 %</li><li>50 %</li></ul>"))), createdAt = EPOQUE, updatedAt = EPOQUE)
            ),
            rations = mutableListOf(
                ration(
                    "ex-rex-c2-r1", "Ration ménagère", true, 1, Espece.CHIEN,
                    POULET to 280.0, RIZ to 215.0, COURGETTE to 380.0, COLZA to 28.0, "ex-complement" to 12.0
                ),
                ration(
                    "ex-rex-c2-r2", "Étape à 33 kg", false, 2, Espece.CHIEN,
                    POULET to 285.0, RIZ to 220.0, COURGETTE to 380.0, COLZA to 28.0, "ex-complement" to 12.0
                ).copy(etapeEvolutive = true, poids = 33.0, refRationParente = "ex-rex-c2-r1")
            )
        ),
        // Énergie complémentaire (distance, poids porté) ; la distance de l'étape remplace celle de la consultation
        ConsultationEv(
            uuid = "ex-rex-c3", idAnim = "ex-rex", date = LocalDate(2025, 9, 22), objectConsult = "Reprise de la randonnée",
            observation = "Randonnée 3 fois par semaine.", weight = 32.9, BCS = 5, MCS = 1,
            referenceGeneraleId = REF_CHIEN_GRAND, referencesMaladies = mutableListOf(REF_EFFORT_CHIEN),
            suppVarp = mutableListOf(variable(VariableKind.D, 12.0), variable(VariableKind.CW, 2.0)),
            rations = mutableListOf(
                ration(
                    "ex-rex-c3-r1", "Croquettes et complément", true, 1, Espece.CHIEN,
                    "ex-croquettes-chien" to 530.0, "ex-croquettes-vf24" to 80.0, COURGETTE to 150.0
                ),
                ration(
                    "ex-rex-c3-r2", "Jour de sortie", false, 2, Espece.CHIEN, "ex-croquettes-chien" to 680.0, COLZA to 10.0
                ).copy(etapeEvolutive = true, refRationParente = "ex-rex-c3-r1", suppVarp = mutableListOf(variable(VariableKind.D, 20.0)))
            )
        ),
        // Contact sans poids, ni référentiel, ni ration
        ConsultationEv(
            uuid = "ex-mina-c1", idAnim = "ex-mina", date = LocalDate(2025, 2, 3), objectConsult = "Contact téléphonique",
            observation = "Demande de renseignements."
        ),
        ConsultationEv(
            uuid = "ex-mina-c2", idAnim = "ex-mina", date = LocalDate(2025, 5, 6), objectConsult = "Maladie rénale, stade 2",
            weight = 4.3, BCS = 5, referenceGeneraleId = REF_CHAT, referencesMaladies = mutableListOf(REF_CKD_CHAT),
            keywordIds = mutableListOf("ex-mot-renal"), prescriptionSelectedRationIds = mutableListOf("ex-mina-c2-r1"),
            rations = mutableListOf(
                ration(
                    "ex-mina-c2-r1", "Pâtée et croquettes", true, 1, Espece.CHAT,
                    "ex-patee-chat" to 150.0, "ex-croquettes-vf24" to 36.0
                )
            )
        ),
        ConsultationEv(
            uuid = "ex-pixel-c1", idAnim = "ex-pixel", date = LocalDate(2025, 9, 8), objectConsult = "Croissance",
            weight = 9.2, BCS = 5, referenceGeneraleId = REF_CHIEN_CROISSANCE,
            suppVarp = mutableListOf(variable(VariableKind.AdultWeight, 25.0)),
            rations = mutableListOf(
                ration("ex-pixel-c1-r1", "Croquettes", true, 1, Espece.CHIEN, "ex-croquettes-vf24" to 280.0)
            )
        ),
        ConsultationEv(
            uuid = "ex-meute-c1", idAnim = "ex-meute", date = LocalDate(2025, 10, 1), objectConsult = "Ration du troupeau",
            rations = mutableListOf(
                ration("ex-meute-c1-r1", "Croquettes", true, 1, Espece.CHIEN, "ex-croquettes-chien" to 3200.0)
            )
        )
    )

    /** Expressions vérifiées par l'évaluateur R : priorités, comparaisons, fonctions, erreurs. */
    val expressions: List<Pair<String, Map<String, Double>>> = run {
        val v = mapOf("BW" to 12.5, "x" to 3.0, "y" to -2.0)
        listOf(
            "130*BW^0.75", "2+3*4", "(2+3)*4", "2^3^2", "-2^2", "-(2^2)", "2^-1", "--3", "+4", "10-4-3", "20/4/5",
            "x*-2", "1 + 2 * x", "inconnue+1", "x>2", "x>=3", "x<3", "x<=2", "x==3", "x!=3", "1<2==1", "3>2>1",
            "if(x>2,10,20)", "if(x<2;10;20)", "IF(0,1,2)", "if(x>2,10;20)", "if(1,2)", "sqrt(16)", "sqrt(-1)", "ln(1)", "ln(0)",
            "log(1000)", "log(-1)", "exp(1)", "pow(2,10)", "min(3,1,2)", "max(3,1,2)", "min()", "abs(y)", "abs(-3.5)",
            "floor(2.7)", "ceil(2.1)", "round(2.5)", "round(3.5)", "round(-2.5)", "sin(1)", "cos(1)", "tan(1)", "asin(0.5)",
            "acos(0.5)", "atan(1)", "asin(2)", "1/0", "0/5", "1/(x-3)", ".5+1.", "1.2.3", "2 3", "3x", "x_1+1", "(1+2", "1+2)", "",
            "2*(3+", "foo(1)", "y^0.5", "1e3", "254.1-(135*BW/25)", "BW*(1+0.1*(x-5))"
        ).map { it to v } + listOf(
            "1" + "+1".repeat(999) to v, "1" + "+1".repeat(1000) to v,
            "(".repeat(63) + "1" + ")".repeat(63) to v, "(".repeat(64) + "1" + ")".repeat(64) to v
        )
    }
}
