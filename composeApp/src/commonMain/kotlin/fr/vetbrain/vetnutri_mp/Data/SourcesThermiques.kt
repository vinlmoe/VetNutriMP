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

/** Ce qui a été lu pour relever la valeur : aucune publication n'a été lue en texte intégral. */
enum class LectureSource {
    /** Résumé de la publication. */
    RESUME,
    /** Extrait ou tableau. */
    EXTRAIT,
    /** Valeur citée par un autre texte : l'original reste à vérifier. */
    CITATION
}

enum class ParametreCinetique {
    D, Z, EXTRUSION,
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
            "International Journal of Food Science & Technology, 35(3), 315-321", "https://academic.oup.com/ijfst/article/35/3/315/7912807")
    private val simpson = PublicationThermique("simpson1993", "Simpson R., Torres J. A., Bouzas J., Nasri H.", 1993,
            "An unsteady-state method to determine kinetic parameters for heat inactivation of quality factors: conduction-heated foods", "",
            "https://katalog.lib.cas.cz/KNAV/EdsRecord/edsair,edsair.doi...........66f5e3e20e48ce459d7619e31eb40bf4")
    private val wilkinson = PublicationThermique("wilkinson1981", "Wilkinson S. A., Earle M. D., Cleland A. C.", 1981,
            "Kinetics of vitamin A degradation in beef liver puree on heat processing", "Journal of Food Science, 46(1), 32",
            "https://ift.onlinelibrary.wiley.com/doi/10.1111/j.1365-2621.1981.tb14523.x", "10.1111/j.1365-2621.1981.tb14523.x")
    private val awuah = PublicationThermique("awuah2007", "Awuah G. B., Ramaswamy H. S., Economides A.", 2007,
            "Thermal processing and quality: principles and overview", "Chemical Engineering and Processing, 46(6), 584-602",
            "https://doi.org/10.1016/j.cep.2006.08.004", "10.1016/j.cep.2006.08.004")
    private val tran = PublicationThermique("tran2008", "Tran Q. D., Hendriks, van der Poel", 2008,
            "Effects of extrusion processing on nutrients in dry pet food", "Journal of the Science of Food and Agriculture, 88(9), 1487-1493",
            "https://doi.org/10.1002/jsfa.3247", "10.1002/jsfa.3247")
    private val morin = PublicationThermique("morin2021", "Morin P., Gorman A., Lambrakis L.", 2021,
            "A literature review on vitamin retention during the extrusion of dry pet food", "Animal Feed Science and Technology",
            "https://www.sciencedirect.com/science/article/abs/pii/S0377840121001619")
    private val petitsPois = PublicationThermique("pois1981", "", null,
            "A kinetic study of the loss of vitamin C, color, and firmness during thermal processing of canned peas", "Journal of Food Science",
            "https://www.researchgate.net/publication/229994954_A_Kinetic_Study_of_the_Loss_of_Vitamin_C_Color_and_Firmness_During_Thermal_Processing_of_Canned_Peas")
    private val lathrop = PublicationThermique("lathrop1980", "Lathrop, Leung", 1980,
            "Rates of ascorbic acid degradation during thermal processing of canned peas", "Journal of Food Science, 45(1), 152-153",
            "https://scilit.com/publications/3a7f22cd30833bd56f6f9dde401c1a59")
    private val riaz = PublicationThermique("riaz2009", "Riaz, Asif et al.", 2009,
            "Stability of vitamins during extrusion", "Critical Reviews in Food Science and Nutrition", "https://pubmed.ncbi.nlm.nih.gov/19234945/")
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
    private val mooney = PublicationThermique("mooney", "Mooney", null,
            "Stability of essential nutrients in pet food manufacturing and storage", "Kansas State University",
            "https://krex.k-state.edu/server/api/core/bitstreams/a9e2da80-4b1f-48a5-93a4-37a7c0e81801/content")
    private val fao = PublicationThermique("fao", "FAO", null, "Temps de destruction thermique de Clostridium botulinum (intitulé descriptif)", "Document X6932E",
            "https://www.fao.org/4/x6932e/X6932E03.htm")
    private val mapaq = PublicationThermique("mapaq", "MAPAQ", null, "Barème de pasteurisation équivalent à 70 °C (intitulé descriptif)", "Gouvernement du Québec",
            "https://www.mapaq.gouv.qc.ca/SiteCollectionDocuments/TransformationPortail/PRIS/Baremedepasteurisationequivalent70-2.pdf")

    private fun appui(cle: String, publication: PublicationThermique, lecture: LectureSource, nutriments: List<String>, vararg parametres: ParametreCinetique) =
            AppuiPublication(cle, publication, nutriments.toSet(), parametres.toSet(), lecture)

    private val b1 = listOf(NutrientVitam.VITB1.label)
    private val a = listOf(NutrientVitam.VITA.label, NutrientVitam.RETINOL.label)
    private val b9 = listOf(NutrientVitam.VITB9.label)

    val APPUIS: List<AppuiPublication> = listOf(
            appui("b1Chat", deNoya, LectureSource.RESUME, b1, ParametreCinetique.D),
            appui("b1Bigorneau", ariahu, LectureSource.RESUME, b1, ParametreCinetique.Z),
            appui("b1Pois", simpson, LectureSource.EXTRAIT, b1),
            appui("b1Extrusion", morin, LectureSource.EXTRAIT, b1, ParametreCinetique.EXTRUSION),
            appui("aFoie", wilkinson, LectureSource.RESUME, a, ParametreCinetique.D),
            appui("aTableau", awuah, LectureSource.EXTRAIT, a, ParametreCinetique.D, ParametreCinetique.Z),
            appui("aExtrusion", tran, LectureSource.EXTRAIT, a, ParametreCinetique.EXTRUSION),
            appui("cPois", petitsPois, LectureSource.CITATION, listOf(NutrientVitam.VITC.label), ParametreCinetique.D),
            appui("cEnergie", lathrop, LectureSource.CITATION, listOf(NutrientVitam.VITC.label), ParametreCinetique.Z),
            appui("cExtrusion", riaz, LectureSource.CITATION, listOf(NutrientVitam.VITC.label), ParametreCinetique.EXTRUSION),
            appui("b2Soja", sheraz, LectureSource.EXTRAIT, listOf(NutrientVitam.VITB2.label), ParametreCinetique.D, ParametreCinetique.Z),
            appui("b5Aliments", hamm, LectureSource.RESUME, listOf(NutrientVitam.VITB5.label), ParametreCinetique.D, ParametreCinetique.Z),
            appui("b9Energie", nguyen, LectureSource.RESUME, b9, ParametreCinetique.Z),
            appui("b9Chat", deNoya, LectureSource.CITATION, b9, ParametreCinetique.D),
            appui("b9Extrusion", tran, LectureSource.EXTRAIT, b9, ParametreCinetique.EXTRUSION),
            appui("b6Cereale", evans, LectureSource.RESUME, listOf(NutrientVitam.VITB6.label), ParametreCinetique.D, ParametreCinetique.Z),
            appui("b12Lait", ceribeli, LectureSource.RESUME, listOf(NutrientVitam.VITB12.label), ParametreCinetique.Z),
            appui("b12Chat", deNoya, LectureSource.RESUME, listOf(NutrientVitam.VITB12.label), ParametreCinetique.D),
            appui("eAutoclave", regimes, LectureSource.CITATION, listOf(NutrientVitam.VITE.label), ParametreCinetique.D),
            appui("eExtrusion", tran, LectureSource.EXTRAIT, listOf(NutrientVitam.VITE.label), ParametreCinetique.EXTRUSION),
            appui("dExtrusion", mooney, LectureSource.RESUME, listOf(NutrientVitam.VITD.label), ParametreCinetique.EXTRUSION)
    )

    /** Repères sanitaires : F0 minimal et 70 °C pendant 2 min. */
    val F0: AppuiPublication = appui("f0", fao, LectureSource.EXTRAIT, emptyList())
    val P70: AppuiPublication = appui("p70", mapaq, LectureSource.EXTRAIT, emptyList())

    fun appuis(nutriment: String): List<AppuiPublication> = APPUIS.filter { nutriment in it.nutriments }

    /**
     * Ce qui justifie chaque constante de [c]. Une valeur que l'utilisateur a changée n'est plus
     * celle de la publication : elle ne s'appuie que sur la référence qu'il a citée. Une constante
     * sans effet (pas de D, donc pas de z ; pas de perte d'extrusion) n'est pas listée. Une perte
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
            }
            if (c.perteExtrusion > 0.0 || (defaut?.perteExtrusion ?: 0.0) != c.perteExtrusion)
                add(trace(ParametreCinetique.EXTRUSION, c.perteExtrusion, defaut?.perteExtrusion, c.perteExtrusion == defaut?.perteExtrusion))
        }
    }

    fun traces(cinetiques: List<CinetiqueNutriment>, bibliographie: Map<String, BiblioRef> = emptyMap()): List<TraceConstante> =
            cinetiques.filter { it.active }.flatMap { traces(it, bibliographie) }

    /** Publications sur lesquelles s'appuient ces constantes, et les constantes de chacune. */
    fun parPublication(traces: List<TraceConstante>): Map<PublicationThermique, List<Pair<TraceConstante, AppuiPublication>>> =
            traces.flatMap { t -> t.appuis.map { t to it } }.groupBy { it.second.publication }
}
