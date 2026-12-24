package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam

/**
 * Publication d'où vient une constante. Seuls les champs relevés sont remplis : une information
 * introuvable reste vide, elle n'est jamais devinée.
 */
data class PublicationThermique(
        val id: String,
        val auteurs: String,
        val annee: Int?,
        val titre: String,
        val revue: String,
        val adresse: String,
        val doi: String? = null
) {
    /** « Hamm, Lund (1978) » ; à défaut d'auteur, le début du titre. */
    val citationCourte: String
        get() = auteurs.ifBlank { titre } + (annee?.let { " ($it)" } ?: "")

    /** Nom de famille du premier auteur, sans ses initiales. */
    val premierAuteur: String
        get() = auteurs.substringBefore(',').split(' ').filterNot { it.endsWith('.') }.joinToString(" ").ifBlank { "Auteur inconnu" }

    /** Référence complète, présentée comme celle de l'import par DOI (`CrossRefService`) ; l'adresse à défaut de DOI. */
    val reference: String
        get() = listOf(auteurs + (annee?.let { " ($it)" } ?: ""), titre, revue, doi?.let { "DOI: $it" } ?: adresse)
                .filter { it.isNotBlank() }.joinToString(". ") { it.trimEnd('.') }

    fun versBiblioRef(uuid: String, commentaire: String): BiblioRef =
            BiblioRef(uuid = uuid, firstAuthor = premierAuteur, year = annee ?: BiblioRef.EMPTY.year, completeRef = reference, comments = commentaire)
}

/** Ce qui a été lu pour relever la valeur. */
enum class LectureSource {
    /** Publication entière, tableaux compris. */
    TEXTE_INTEGRAL,
    /** Résumé de la publication. */
    RESUME,
    /** Extrait ou tableau. */
    EXTRAIT,
    /** Valeur citée par un autre texte : l'original reste à vérifier. */
    CITATION
}

enum class ParametreCinetique {
    D, Z, EXTRUSION, PRESSAGE,
    /** Perte saisie à la place du calcul. */
    PERTE
}

/**
 * Ce qu'une publication dit d'un nutriment. [parametres] : constantes proposées qui en viennent ;
 * vide, la publication est donnée pour comparaison. Le constat est le texte
 * `fabrication.source.<cle>`.
 */
data class AppuiPublication(
        val cle: String,
        val publication: PublicationThermique,
        val nutriments: Set<String>,
        val parametres: Set<ParametreCinetique>,
        val lecture: LectureSource
)

/** Une constante utilisée par le calcul et ce qui la justifie. */
data class TraceConstante(
        val nutriment: String,
        val parametre: ParametreCinetique,
        /** Valeur utilisée ; null : pas de perte à la chaleur seule, ou pertes saisies étape par étape. */
        val valeur: Double?,
        /** Valeur proposée par l'application ; null si le nutriment n'est pas dans la liste proposée. */
        val proposee: Double?,
        val appuis: List<AppuiPublication>,
        /** Référence de la bibliographie de l'application citée par l'utilisateur. */
        val citation: BiblioRef?,
        val note: String
) {
    val modifiee: Boolean get() = valeur != proposee

    /** Ni publication ni référence citée : à justifier. */
    val sansSource: Boolean get() = appuis.isEmpty() && citation == null
}

/** Provenance des constantes de [CinetiqueNutriment.PAR_DEFAUT] et des repères sanitaires. */
object SourcesThermiques {
    private val deNoya = PublicationThermique("denoya2014", "DeNoya S., Aldrich G., Jones C. K.", 2014,
            "Effects of processing on water soluble B-vitamins in a canned cat diet", "Joint Annual Meeting ADSA-ASAS",
            "https://asas.confex.com/asas/jam2014/webprogram/Paper7571.html")
    private val ariahu = PublicationThermique("ariahu2000", "Ariahu C. C., Ogunsua A. O.", 2000,
            "Thermal degradation kinetics of thiamine in periwinkle based formulated low acidity foods",
            "International Journal of Food Science & Technology, 35(3), 315-321", "https://academic.oup.com/ijfst/article/35/3/315/7912807", "10.1046/j.1365-2621.2000.00366.x")
    private val simpson = PublicationThermique("simpson1993", "Simpson R., Torres J. A., Bouzas J., Nasri H.", 1993,
            "An unsteady-state method to determine kinetic parameters for heat inactivation of quality factors: conduction-heated foods", "",
            "https://katalog.lib.cas.cz/KNAV/EdsRecord/edsair,edsair.doi...........66f5e3e20e48ce459d7619e31eb40bf4")
    private val wilkinson = PublicationThermique("wilkinson1981", "Wilkinson S. A., Earle M. D., Cleland A. C.", 1981,
            "Kinetics of vitamin A degradation in beef liver puree on heat processing", "Journal of Food Science, 46(1), 32",
            "https://ift.onlinelibrary.wiley.com/doi/10.1111/j.1365-2621.1981.tb14523.x", "10.1111/j.1365-2621.1981.tb14523.x")
    private val sachdeva = PublicationThermique("sachdeva2021", "Sachdeva B., Kaushik R., Arora S., Khan A.", 2021,
            "Effect of processing conditions on the stability of native vitamin A and fortified retinol acetate in milk",
            "International Journal for Vitamin and Nutrition Research, 91(1-2), 133-142",
            "https://doi.org/10.1024/0300-9831/a000617", "10.1024/0300-9831/a000617")
    private val awuah = PublicationThermique("awuah2007", "Awuah G. B., Ramaswamy H. S., Economides A.", 2007,
            "Thermal processing and quality: principles and overview", "Chemical Engineering and Processing, 46(6), 584-602",
            "https://doi.org/10.1016/j.cep.2006.08.004", "10.1016/j.cep.2006.08.004")
    private val tran = PublicationThermique("tran2008", "Tran Q. D., Hendriks, van der Poel", 2008,
            "Effects of extrusion processing on nutrients in dry pet food", "Journal of the Science of Food and Agriculture, 88(9), 1487-1493",
            "https://doi.org/10.1002/jsfa.3247", "10.1002/jsfa.3247")
    private val morin = PublicationThermique("morin2021", "Morin P., Gorman A., Lambrakis L.", 2021,
            "A literature review on vitamin retention during the extrusion of dry pet food", "Animal Feed Science and Technology",
            "https://www.sciencedirect.com/science/article/abs/pii/S0377840121001619", "10.1016/j.anifeedsci.2021.114975")
    private val petitsPois = PublicationThermique("pois1981", "Rao M. A., Lee C. Y., Katz J., Cooley H. J.", 1981,
            "A kinetic study of the loss of vitamin C, color, and firmness during thermal processing of canned peas", "Journal of Food Science, 46(2), 636-637",
            "https://www.researchgate.net/publication/229994954_A_Kinetic_Study_of_the_Loss_of_Vitamin_C_Color_and_Firmness_During_Thermal_Processing_of_Canned_Peas")
    private val lathrop = PublicationThermique("lathrop1980", "Lathrop, Leung", 1980,
            "Rates of ascorbic acid degradation during thermal processing of canned peas", "Journal of Food Science, 45(1), 152-153",
            "https://scilit.com/publications/3a7f22cd30833bd56f6f9dde401c1a59")
    private val riaz = PublicationThermique("riaz2009", "Riaz M., Asif M., Ali R.", 2009,
            "Stability of vitamins during extrusion", "Critical Reviews in Food Science and Nutrition, 49, 361-368", "https://pubmed.ncbi.nlm.nih.gov/19234945/",
            "10.1080/10408390802067290")
    private val sheraz = PublicationThermique("sheraz2014", "Sheraz M. A., Kazi S. H., Ahmed S., Anwar Z., Ahmad I.", 2014,
            "Photo, thermal and chemical degradation of riboflavin", "Beilstein Journal of Organic Chemistry, 10, 1999-2012",
            "https://doi.org/10.3762/bjoc.10.208", "10.3762/bjoc.10.208")
    private val hamm = PublicationThermique("hamm1978", "Hamm, Lund", 1978,
            "Kinetic parameters for thermal inactivation of pantothenic acid", "Journal of Food Science, 43(2), 631-633",
            "https://ift.onlinelibrary.wiley.com/doi/10.1111/j.1365-2621.1978.tb02371.x", "10.1111/j.1365-2621.1978.tb02371.x")
    private val nguyen = PublicationThermique("nguyen2003", "Nguyen M. T., Oey I., Hendrickx M.", 2003,
            "Model studies on the stability of folic acid and 5-methyltetrahydrofolic acid degradation during thermal treatment in combination with high hydrostatic pressure",
            "Journal of Agricultural and Food Chemistry, 51(11), 3352-3357", "https://pubs.acs.org/doi/10.1021/jf026234e", "10.1021/jf026234e")
    private val evans = PublicationThermique("evans1981", "Evans S. R., Gregory J. F., Kirk J. R.", 1981,
            "Thermal degradation kinetics of pyridoxine hydrochloride in dehydrated model food systems", "Journal of Food Science, 46(2), 555-558",
            "https://ift.onlinelibrary.wiley.com/doi/abs/10.1111/j.1365-2621.1981.tb04909.x", "10.1111/j.1365-2621.1981.tb04909.x")
    private val ceribeli = PublicationThermique("ceribeli2023", "Ceribeli C., Otte J., Cardoso D. R., Ahrné L. M.", 2023,
            "Kinetics of vitamin B12 thermal degradation in cow's milk", "Journal of Food Engineering, 357, 111633",
            "https://doi.org/10.1016/j.jfoodeng.2023.111633", "10.1016/j.jfoodeng.2023.111633")
    private val regimes = PublicationThermique("regimes", "", null,
            "Thermal sterilization affects the content of selected compounds in diets for laboratory animals", "Acta Scientiarum Polonorum Technologia Alimentaria",
            "https://www.jafs.com.pl/Thermal-sterilization-affects-the-content-of-selected-compounds-in-diets-for-laboratory-animals,65672,0,2.html")
    private val mooney = PublicationThermique("mooney", "Mooney A.", 2016,
            "Stability of essential nutrients in pet food manufacturing and storage", "Mémoire de master, Kansas State University",
            "https://krex.k-state.edu/server/api/core/bitstreams/a9e2da80-4b1f-48a5-93a4-37a7c0e81801/content")
    private val yang = PublicationThermique("yang2020", "Yang P., Wang H., Zhu M., Ma Y.", 2020,
            "Evaluation of extrusion temperatures, pelleting parameters, and vitamin forms on vitamin stability in feed", "Animals, 10(5), 894",
            "https://doi.org/10.3390/ani10050894", "10.3390/ani10050894")
    private val dainton2023 = PublicationThermique("dainton2023", "Dainton A. N., Molnar L. M., Aldrich C. G.", 2023,
            "Effects of container type and size on thermal processing characteristics and B-vitamin retention of canned cat food",
            "Frontiers in Veterinary Science, 10, 1175819", "https://doi.org/10.3389/fvets.2023.1175819", "10.3389/fvets.2023.1175819")
    private val dainton2022 = PublicationThermique("dainton2022", "Dainton A. N., Miller M. F., White B., Lambrakis L., Aldrich C. G.", 2022,
            "Composition and thermal processing evaluation of yeast ingredients as thiamin sources compared to a standard vitamin premix for canned cat food",
            "PLoS ONE, 17(8), e0271600", "https://doi.org/10.1371/journal.pone.0271600", "10.1371/journal.pone.0271600")
    private val galli = PublicationThermique("galli2024", "Galli G. M., Andretta I., Martinez N., Wernick B., Shastak Y., Gordillo A., Gobi J.", 2024,
            "Stability of vitamin A at critical points in pet-feed manufacturing and during premix storage",
            "Frontiers in Veterinary Science, 11, 1309754", "https://doi.org/10.3389/fvets.2024.1309754", "10.3389/fvets.2024.1309754")
    private val hagen = PublicationThermique("hagen2017", "Hagen-Plantinga E. A., Orlanes D. F., Bosch G., Hendriks W. H., van der Poel A. F. B.", 2017,
            "Retorting conditions affect palatability and physical characteristics of canned cat food", "Journal of Nutritional Science, 6, e23",
            "https://doi.org/10.1017/jns.2017.17", "10.1017/jns.2017.17")
    private val fao = PublicationThermique("fao", "FAO", null, "Temps de destruction thermique de Clostridium botulinum (intitulé descriptif)", "Document X6932E",
            "https://www.fao.org/4/x6932e/X6932E03.htm")
    private val mapaq = PublicationThermique("mapaq", "MAPAQ", null, "Barème de pasteurisation équivalent à 70 °C (intitulé descriptif)", "Gouvernement du Québec",
            "https://www.mapaq.gouv.qc.ca/SiteCollectionDocuments/TransformationPortail/PRIS/Baremedepasteurisationequivalent70-2.pdf")

    private val disabatino = PublicationThermique("disabatino2021", "DiSabatino B., Parr J. M., Kritikos G., Monteith G., Verbrugghe A.", 2021,
            "In extruded feline diets, thiamine degraded at a similar rate when stored at -20°C, compared to room temperature",
            "The Canadian Veterinary Journal, 62(4), 374-378", "https://pmc.ncbi.nlm.nih.gov/articles/PMC7953928/")
    private val daintonStockage = PublicationThermique("dainton2022stockage", "Dainton A. N., White B., Lambrakis L., Aldrich C. G.", 2022,
            "Impacts of vitamin premix and/or yeast ingredient inclusion in a canned cat food on thiamin retention during 6 months of storage",
            "Frontiers in Veterinary Science, 9, 1090695", "https://doi.org/10.3389/fvets.2022.1090695", "10.3389/fvets.2022.1090695")
    private val voelker = PublicationThermique("voelker2021", "Voelker A. L., Taylor L. S., Mauer L. J.", 2021,
            "Effect of pH and concentration on the chemical stability and reaction kinetics of thiamine mononitrate and thiamine chloride hydrochloride in solution",
            "BMC Chemistry, 15, 47", "https://doi.org/10.1186/s13065-021-00773-y", "10.1186/s13065-021-00773-y")
    private val kritikos = PublicationThermique("kritikos2017", "Kritikos G., Parr J. M., Verbrugghe A.", 2017,
            "The role of thiamine and effects of deficiency in dogs and cats", "Veterinary Sciences, 4(4), 59",
            "https://doi.org/10.3390/vetsci4040059", "10.3390/vetsci4040059")
    private val pham = PublicationThermique("pham1986", "Pham Q. T.", 1986, "Simplified equation for predicting the freezing time of foodstuffs",
            "Journal of Food Technology, 21(2), 209-219", "https://doi.org/10.1111/j.1365-2621.1986.tb00442.x", "10.1111/j.1365-2621.1986.tb00442.x")
    private val silva = PublicationThermique("silva2025", "da Silva M. U., Bernardino A. C. R., Henríquez L. B. F., Janeiro V., Vasconcellos R. S.", 2025,
            "Sorption isotherm curves in dry extruded pet foods: evaluation and comparison with the drying curve",
            "Journal of Animal Physiology and Animal Nutrition", "https://doi.org/10.1111/jpn.70040", "10.1111/jpn.70040")
    private val horn = PublicationThermique("horn2016", "Horn, Olsen, Hasell, Cook", 2016, "Standardising D and Z values for cooking raw meat",
            "MPI Technical Paper 2016/05, New Zealand", "https://www.mpi.govt.nz/dmsdocument/44044/direct")
    private val campylobacter = PublicationThermique("campylobacter2024", "", 2024,
            "Résistance à la chaleur de Salmonella et de Campylobacter dans le foie de poulet (intitulé descriptif)", "Poultry Science",
            "https://wpcdn.web.wsu.edu/wp-labs/uploads/sites/1254/2024/06/1-s2.0-S0032579124005406-main.pdf")
    private val bianchini = PublicationThermique("bianchini2014", "Bianchini et al.", 2014,
            "Use of Enterococcus faecium as a surrogate for Salmonella enterica during extrusion of a balanced carbohydrate-protein meal",
            "Journal of Food Protection", "https://agris.fao.org/search/en/records/65de77fb4c5aef494fdc82f3")
    private val reglement = PublicationThermique("ue142", "Commission européenne", 2011,
            "Règlement (UE) n° 142/2011, annexe XIII, chapitre II (aliments pour animaux familiers), modifié par le règlement (UE) 2020/762", "EUR-Lex",
            "https://eur-lex.europa.eu/eli/reg/2011/142")

    /** Manuel lu pour ces vitamines ; il cite les essais, dont les originaux n'ont pas été lus. Adresse : celle de l'éditeur, page de copyright. */
    private val villota = PublicationThermique("villota2007", "Villota R., Hawkes J. G.", 2007, "Reaction kinetics in food systems",
            "Handbook of Food Engineering, 2nd ed. (Heldman D. R., Lund D. B., eds), CRC Press, ISBN 978-0-8247-5331-3, 125-286", "https://www.crcpress.com")

    private fun appui(cle: String, publication: PublicationThermique, lecture: LectureSource, nutriments: List<String>, vararg parametres: ParametreCinetique) =
            AppuiPublication(cle, publication, nutriments.toSet(), parametres.toSet(), lecture)

    private val b1 = listOf(NutrientVitam.VITB1.label)
    private val b2 = listOf(NutrientVitam.VITB2.label)
    private val b5 = listOf(NutrientVitam.VITB5.label)
    private val b6 = listOf(NutrientVitam.VITB6.label)
    private val a = listOf(NutrientVitam.VITA.label, NutrientVitam.RETINOL.label)
    private val c = listOf(NutrientVitam.VITC.label)
    private val d = listOf(NutrientVitam.VITD.label)
    private val e = listOf(NutrientVitam.VITE.label)
    private val b9 = listOf(NutrientVitam.VITB9.label)
    private val b12 = listOf(NutrientVitam.VITB12.label)
    private val k = listOf(NutrientVitam.VITK.label)

    val APPUIS: List<AppuiPublication> = listOf(
            appui("b1Chat", deNoya, LectureSource.RESUME, b1, ParametreCinetique.D),
            appui("b1Bigorneau", ariahu, LectureSource.RESUME, b1, ParametreCinetique.Z),
            appui("b1Pois", simpson, LectureSource.EXTRAIT, b1),
            appui("b1Boites", dainton2023, LectureSource.TEXTE_INTEGRAL, b1),
            appui("b1Levures", dainton2022, LectureSource.TEXTE_INTEGRAL, b1),
            appui("b1Extrusion", morin, LectureSource.EXTRAIT, b1, ParametreCinetique.EXTRUSION),
            appui("b1Pressage", yang, LectureSource.TEXTE_INTEGRAL, b1, ParametreCinetique.PRESSAGE),
            appui("aLait", sachdeva, LectureSource.TEXTE_INTEGRAL, a, ParametreCinetique.D),
            appui("aTableau", awuah, LectureSource.EXTRAIT, a, ParametreCinetique.Z),
            appui("aFoie", wilkinson, LectureSource.RESUME, a),
            appui("aExtrusion", tran, LectureSource.EXTRAIT, a, ParametreCinetique.EXTRUSION),
            appui("aUsine", galli, LectureSource.TEXTE_INTEGRAL, a, ParametreCinetique.EXTRUSION),
            appui("aPressage", yang, LectureSource.TEXTE_INTEGRAL, a, ParametreCinetique.PRESSAGE),
            appui("cPois", petitsPois, LectureSource.CITATION, c, ParametreCinetique.D),
            appui("cEnergie", lathrop, LectureSource.CITATION, c, ParametreCinetique.Z),
            appui("cExtrusion", riaz, LectureSource.CITATION, c, ParametreCinetique.EXTRUSION),
            appui("b2Soja", sheraz, LectureSource.EXTRAIT, b2, ParametreCinetique.D, ParametreCinetique.Z),
            appui("b2Extrusion", yang, LectureSource.TEXTE_INTEGRAL, b2, ParametreCinetique.EXTRUSION),
            appui("b2Boites", dainton2023, LectureSource.TEXTE_INTEGRAL, b2),
            appui("b5Aliments", hamm, LectureSource.RESUME, b5, ParametreCinetique.D, ParametreCinetique.Z),
            appui("b5Extrusion", yang, LectureSource.TEXTE_INTEGRAL, b5, ParametreCinetique.EXTRUSION),
            appui("b5Boites", dainton2023, LectureSource.TEXTE_INTEGRAL, b5),
            appui("b9Boites", dainton2023, LectureSource.TEXTE_INTEGRAL, b9, ParametreCinetique.D),
            appui("b9Chat", deNoya, LectureSource.RESUME, b9),
            appui("b9Naturel", nguyen, LectureSource.RESUME, b9),
            appui("b9Naturelle", villota, LectureSource.CITATION, b9),
            appui("b9Extrusion", tran, LectureSource.EXTRAIT, b9, ParametreCinetique.EXTRUSION),
            appui("b6Cereale", evans, LectureSource.RESUME, b6, ParametreCinetique.D, ParametreCinetique.Z),
            appui("b6Extrusion", yang, LectureSource.TEXTE_INTEGRAL, b6, ParametreCinetique.EXTRUSION),
            appui("b6Boites", dainton2023, LectureSource.TEXTE_INTEGRAL, b6),
            appui("b6Naturelle", villota, LectureSource.CITATION, b6),
            appui("b12Boites", dainton2023, LectureSource.TEXTE_INTEGRAL, b12, ParametreCinetique.D),
            appui("b12Chat", deNoya, LectureSource.RESUME, b12),
            appui("b12Lait", ceribeli, LectureSource.RESUME, b12),
            appui("b12Naturelle", villota, LectureSource.CITATION, b12),
            appui("eAutoclave", regimes, LectureSource.CITATION, e, ParametreCinetique.D),
            appui("eExtrusion", tran, LectureSource.EXTRAIT, e, ParametreCinetique.EXTRUSION),
            appui("eAliment", yang, LectureSource.TEXTE_INTEGRAL, e),
            appui("eNaturelle", villota, LectureSource.CITATION, e),
            appui("dExtrusion", mooney, LectureSource.TEXTE_INTEGRAL, d, ParametreCinetique.EXTRUSION),
            appui("dAliment", yang, LectureSource.TEXTE_INTEGRAL, d, ParametreCinetique.EXTRUSION, ParametreCinetique.PRESSAGE),
            appui("kAliment", yang, LectureSource.TEXTE_INTEGRAL, k, ParametreCinetique.EXTRUSION, ParametreCinetique.PRESSAGE)
    )

    /** Boîte de 400 g suivie au cœur : d'où viennent la boîte proposée et la diffusivité. */
    val PENETRATION: AppuiPublication = appui("penetration", hagen, LectureSource.TEXTE_INTEGRAL, emptyList())

    /** Repères sanitaires : F0 minimal et 70 °C pendant 2 min. */
    val F0: AppuiPublication = appui("f0", fao, LectureSource.EXTRAIT, emptyList())
    val P70: AppuiPublication = appui("p70", mapaq, LectureSource.EXTRAIT, emptyList())

    /** Temps de congélation, et activité de l'eau d'un aliment sec. */
    val CONGELATION: AppuiPublication = appui("congelation", pham, LectureSource.TEXTE_INTEGRAL, emptyList())
    val ACTIVITE_EAU: AppuiPublication = appui("activiteEau", silva, LectureSource.TEXTE_INTEGRAL, emptyList())

    /** Vitesses de [VitesseConservation.PAR_DEFAUT] et de [VitesseConservation.HUMIDE]. */
    val CONSERVATION: List<AppuiPublication> = listOf(
            appui("conservationCroquettes", mooney, LectureSource.TEXTE_INTEGRAL, a + d + e + b9 + b1),
            appui("conservationB1", disabatino, LectureSource.TEXTE_INTEGRAL, b1),
            appui("conservationB1Boite", daintonStockage, LectureSource.TEXTE_INTEGRAL, b1),
            appui("conservationB1Chaleur", voelker, LectureSource.TEXTE_INTEGRAL, b1),
            appui("conservationB1Contraire", kritikos, LectureSource.CITATION, b1)
    )

    /** Résistance à la chaleur des bactéries de [GermeCible] et objectifs du règlement. */
    val BACTERIES: List<AppuiPublication> = listOf(
            appui("reglement", reglement, LectureSource.EXTRAIT, emptyList()),
            appui("bacteries", horn, LectureSource.EXTRAIT, emptyList()),
            appui("campylobacter", campylobacter, LectureSource.EXTRAIT, emptyList()),
            appui("bacteriesExtrusion", bianchini, LectureSource.EXTRAIT, emptyList())
    )

    /** Publications des repères et des calculs, hors constantes des nutriments, que ce procédé utilise. */
    fun reperes(procede: ProcedeFabrication, conservation: ConservationProduit): List<AppuiPublication> = buildList {
        val types = procede.etapes.map { it.type }
        addAll(BACTERIES.filter { it.cle != "bacteriesExtrusion" || TypeEtape.EXTRUSION in types })
        add(F0)
        if (TypeEtape.PASTEURISATION in types) add(P70)
        if (procede.etapes.any { it.retard > 1.0 }) add(PENETRATION)
        if (procede.etapes.any { it.gele }) add(CONGELATION)
        if (conservation.agit) addAll(CONSERVATION)
        procede.etapes.lastOrNull { it.humiditeSortie != null }?.humiditeSortie?.let { if (it <= ActiviteEau.HUMIDITE_MAX) add(ACTIVITE_EAU) }
    }

    fun appuis(nutriment: String): List<AppuiPublication> = APPUIS.filter { nutriment in it.nutriments }

    /**
     * Ce qui justifie chaque constante de [c]. Une valeur que l'utilisateur a changée n'est plus
     * celle de la publication : elle ne s'appuie que sur la référence qu'il a citée. Une constante
     * sans effet (pas de D, donc pas de z ; pas de perte d'extrusion ou de pressage) n'est pas
     * listée, sauf l'absence de perte à la chaleur qu'une publication a mesurée. Une perte
     * totale saisie remplace toutes les constantes ; des pertes saisies par étape s'y ajoutent.
     */
    fun traces(c: CinetiqueNutriment, bibliographie: Map<String, BiblioRef> = emptyMap()): List<TraceConstante> {
        val defaut = CinetiqueNutriment.PAR_DEFAUT.firstOrNull { it.nutriment == c.nutriment }
        val citation = c.biblioRefId?.let { bibliographie[it] }
        fun trace(p: ParametreCinetique, valeur: Double?, proposee: Double?, inchangee: Boolean) = TraceConstante(
                c.nutriment, p, valeur, proposee,
                if (inchangee && defaut != null) appuis(c.nutriment).filter { p in it.parametres } else emptyList(),
                citation, c.note
        )
        return buildList {
            if (c.perteSaisie) add(trace(ParametreCinetique.PERTE, c.perteTotale.takeIf { c.mode == ModePerte.TOTALE }, null, false))
            if (c.mode == ModePerte.TOTALE) return@buildList
            if (c.dReference != null) {
                // D ne vaut qu'avec sa température de référence
                add(trace(ParametreCinetique.D, c.dReference, defaut?.dReference,
                        c.dReference == defaut?.dReference && c.temperatureReference == defaut?.temperatureReference))
                add(trace(ParametreCinetique.Z, c.z, defaut?.z, c.z == defaut?.z))
            } else if (defaut != null && defaut.dReference == null && appuis(c.nutriment).any { ParametreCinetique.D in it.parametres })
                add(trace(ParametreCinetique.D, null, null, true))
            if (c.perteExtrusion > 0.0 || (defaut?.perteExtrusion ?: 0.0) != c.perteExtrusion)
                add(trace(ParametreCinetique.EXTRUSION, c.perteExtrusion, defaut?.perteExtrusion, c.perteExtrusion == defaut?.perteExtrusion))
            if (c.pertePressage > 0.0 || (defaut?.pertePressage ?: 0.0) != c.pertePressage)
                add(trace(ParametreCinetique.PRESSAGE, c.pertePressage, defaut?.pertePressage, c.pertePressage == defaut?.pertePressage))
        }
    }

    fun traces(cinetiques: List<CinetiqueNutriment>, bibliographie: Map<String, BiblioRef> = emptyMap()): List<TraceConstante> =
            cinetiques.filter { it.active }.flatMap { traces(it, bibliographie) }

    /** Publications sur lesquelles s'appuient ces constantes, et les constantes de chacune. */
    fun parPublication(traces: List<TraceConstante>): Map<PublicationThermique, List<Pair<TraceConstante, AppuiPublication>>> =
            traces.flatMap { t -> t.appuis.map { t to it } }.groupBy { it.second.publication }
}
