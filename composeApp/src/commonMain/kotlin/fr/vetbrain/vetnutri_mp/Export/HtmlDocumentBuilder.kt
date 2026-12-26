package fr.vetbrain.vetnutri_mp.Export

import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Data.EquationSource
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.PlanEvolutif
import fr.vetbrain.vetnutri_mp.Data.VariablesEtape
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.ValeurNutritionnelle
import fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRation
import fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRationAvecEquations
import fr.vetbrain.vetnutri_mp.Data.calculerAffichageNutriment
import fr.vetbrain.vetnutri_mp.Data.calculerCompositionPourcentages
import fr.vetbrain.vetnutri_mp.Data.calculerOrigineEnergetiquePourcentages
import fr.vetbrain.vetnutri_mp.Data.calculerBulletGraphData
import fr.vetbrain.vetnutri_mp.Data.estNutrimentAnalysisRatio
import fr.vetbrain.vetnutri_mp.Data.BulletGraphData
import fr.vetbrain.vetnutri_mp.Data.calculerContributionsIngredients
import fr.vetbrain.vetnutri_mp.Data.ContributionIngredient
import fr.vetbrain.vetnutri_mp.Data.grouperNutrimentsParCategorie
import fr.vetbrain.vetnutri_mp.Data.obtenirTitreCategorie
import fr.vetbrain.vetnutri_mp.Enumer.ContEnum
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientOther
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Evolutive
import fr.vetbrain.vetnutri_mp.Localization.deuxPoints
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Utils.LiensReference
import fr.vetbrain.vetnutri_mp.Utils.NumberUtils
import fr.vetbrain.vetnutri_mp.Utils.TextUtils

object HtmlDocumentBuilder {
    private fun escapeXml(text: String?): String {
        if (text == null) return ""
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")
    }

    internal fun formatAlimentDisplayName(aliment: fr.vetbrain.vetnutri_mp.Data.AlimentEv?): String {
        if (aliment == null) return "?"
        fun debugChars(input: String): String =
            input.map { c -> "${c.code.toString(16).padStart(4, '0')}(${c})" }.joinToString(" ")
        fun clean(value: String?): String? {
            if (value == null) return null
            var normalized = value.trim()
            while (normalized.length >= 2 &&
                ((normalized.startsWith("\"") && normalized.endsWith("\"")) ||
                    (normalized.startsWith("'") && normalized.endsWith("'")))) {
                normalized = normalized.substring(1, normalized.length - 1).trim()
            }
            normalized =
                normalized
                    .replace('\u00A0', ' ')
                    .replace(Regex("""^[\s"'`]+|[\s"'`]+$"""), "")
            if (normalized.isBlank()) return null
            val semantic = normalized.lowercase().filter { it.isLetterOrDigit() }
            if (semantic == "null" || semantic == "none" || semantic == "na") return null
            return normalized
        }
        val parts = listOfNotNull(
            clean(aliment.brand),
            clean(aliment.gamme),
            clean(aliment.nom)
        )
        return if (parts.isEmpty()) "?" else parts.joinToString(", ")
    }

    /**
     * Obtient le nom traduit d'un nutriment selon son type en utilisant les traductions JSON
     */
    private fun obtenirNomTraduitNutriment(nom: String, nutriment: Any): String {
        return when (nutriment) {
            is NutrientLipid -> nutriment.translateEnum()
            is NutrientMacro -> nutriment.translateEnum()
            is NutrientMain -> nutriment.translateEnum()
            is NutrientMin -> nutriment.translateEnum()
            is NutrientOther -> nutriment.translateEnum()
            is NutrientVitam -> nutriment.translateEnum()
            is AAEnum -> nutriment.translateEnum()
            is NutrientAnalysis -> nutriment.translateEnum()
            else -> nom // Fallback sur le nom original si le type n'est pas reconnu
        }
    }

    // calculerAffichageNutriment vit maintenant dans Data/NutrientDisplayCalculations.kt
    // (partagé avec l'écran RationsView).

    /**
     * Calcule la quantité en unités (sachet, cuillère, etc.) pour un aliment ration
     * @param alimentRation L'aliment ration
     * @param ecrire Écriture d'un nombre, avec tant de décimales au plus
     * @return Une chaîne de caractères représentant la quantité en unités ou null si non applicable
     */
    internal fun calculerQuantiteEnUnites(
            alimentRation: fr.vetbrain.vetnutri_mp.Data.AlimentRation,
            ecrire: (Double, Int) -> String = { x, decimales -> if (decimales == 1) NumberUtils.format(x, 1) else x.toString() }
    ): String? {
        val alim = alimentRation.aliment ?: return null
        val cont = alim.cont ?: return null
        val quantInt = alim.quantInt ?: return null

        // Vérifier que le cont n'est pas NO et que quantInt > 0
        if (cont == ContEnum.NO || quantInt <= 0) return null

        // Calculer le nombre d'unités
        val nombreUnites = alimentRation.quantite / quantInt

        return when (cont) {
            ContEnum.SACHET, ContEnum.CAN, ContEnum.ML, ContEnum.COMP, ContEnum.BOUCH, ContEnum.DOSETTE,
            ContEnum.GEL, ContEnum.PRESSION -> translate("doc.unite.${cont.name}", ecrire(nombreUnites, 1), ecrire(quantInt, 3))
            else -> null
        }
    }

    suspend fun buildHtml(documentType: DocumentType, donnees: ExportData): String {
        // Logo et coordonnées de l'espace ouvert, sauf s'ils sont donnés
        val data = if (donnees.clinique != null) donnees else donnees.copy(clinique = IdentiteDocuments.courante)
        return when (documentType) {
            DocumentType.RATION_ANALYSIS ->
                    buildRationAnalysisHtml(
                            animal = data.animal,
                            ration = data.ration,
                            reference = data.reference,
                            title = data.title,
                            additionalText = data.additionalText,
                            htmlSections = data.htmlSections,
                            isLandscape = data.isLandscape,
                            poidsAnimal = data.poidsAnimal,
                            poidsMetabolique = data.poidsMetabolique,
                            besoinEnergetiqueStandard = data.besoinEnergetiqueStandard,
                            besoinEnergetiqueTotal = data.besoinEnergetiqueTotal,
                            energieApportee = data.energieApportee,
                            energieAdditionnelle = data.energieAdditionnelle,
                            kCalcule = data.kCalcule,
                            kObserve = data.kObserve,
                            pourcentageCouverture = data.pourcentageCouverture,
                            equationRepository = data.equationRepository,
                            referencesMaladies = data.referencesMaladies,
                            typeExpressionBesoin = data.typeExpressionBesoin,
                            clinique = data.clinique
                    )
            DocumentType.PRESCRIPTION ->
                    buildPrescriptionHtml(
                            data.animal,
                            data.conseils,
                            data.title,
                            data.additionalText,
                            data.htmlSections,
                            data.rations,
                            data.practitioner,
                            data.reference,
                            data.poidsAnimal,
                            data.poidsMetabolique,
                            data.besoinEnergetiqueEntretien,
                            data.bulletGraphImages,
                            data.consultation,
                            data.equationRepository,
                            data.isLandscape,
                            data.clinique
                    )
            DocumentType.FICHE_ALIMENT -> buildFicheAlimentHtml(data.title, data.fiche, data.clinique, data.isLandscape)
        }
    }

    /** Fiche d'un aliment fabriqué : textes et tableaux, une ligne n'est jamais coupée entre deux pages. */
    /** Texte échappé dont les DOI et les adresses web sont des liens (cliquables dans le PDF). */
    private fun texteAvecLiens(texte: String): String = buildString {
        var suite = 0
        LiensReference.liens(texte).forEach { l ->
            append(escapeXml(texte.substring(suite, l.debut)))
            append("<a href='${escapeXml(l.adresse)}'>${escapeXml(texte.substring(l.debut, l.fin))}</a>")
            suite = l.fin
        }
        append(escapeXml(texte.substring(suite)))
    }
    private fun buildFicheAlimentHtml(titre: String, fiche: FicheAliment?, clinique: CliniqueInfo?, isLandscape: Boolean): String = buildString {
        append(buildHeader(titre, isLandscape))
        append(buildCliniqueHeader(clinique))
        if (fiche != null) {
            append("<p class='muted'>${escapeXml(fiche.sousTitre)}</p>")
            fiche.sections.forEach { s ->
                // Une section courte reste avec son titre ; une longue peut continuer page suivante
                val entiere = s.lignes.size <= 15 && s.texte.length < 1500
                append("<div class='section'${if (entiere) " style='page-break-inside: avoid;'" else ""}><h2>${escapeXml(s.titre)}</h2>")
                if (s.texte.isNotBlank()) append("<p style='word-wrap: break-word; overflow-wrap: anywhere;'>${texteAvecLiens(s.texte).replace("\n", "<br/>")}</p>")
                if (s.lignes.isNotEmpty()) {
                    fun ligne(cellules: List<String>, balise: String) = cellules.mapIndexed { i, c ->
                        "<$balise${if (i > 0) " class='right'" else ""}>${escapeXml(c)}</$balise>"
                    }.joinToString("", "<tr style='page-break-inside: avoid;'>", "</tr>")
                    append("<table class='small'>")
                    if (s.entetes.isNotEmpty()) append("<thead>${ligne(s.entetes, "th")}</thead>")
                    append("<tbody>${s.lignes.joinToString("") { ligne(it, "td") }}</tbody></table>")
                }
                if (s.remarque.isNotBlank()) append("<p class='muted small'>${escapeXml(s.remarque)}</p>")
                append("</div>")
            }
        }
        append(buildFooter())
    }

    private fun buildHeader(title: String, isLandscape: Boolean): String =
            """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset='UTF-8'/>
            <style>
                body { font-family: -apple-system, Segoe UI, Roboto, Helvetica, Arial, sans-serif; font-size: 12pt; color: #222; }
                h1 { font-size: 20pt; margin: 0 0 8px 0; }
                h2 { font-size: 14pt; margin: 16px 0 8px 0; }
                .section { margin-bottom: 16px; }
                table { width: 100%; border-collapse: collapse; }
                th, td { border: 1px solid #ccc; padding: 6px 8px; }
                th { background: #f5f5f5; text-align: left; }
                .muted { color: #666; }
                .small { font-size: 10pt; }
                .header-card { border: 2px solid #222; padding: 10px; margin-bottom: 12px; }
                .header-card .logo { margin-bottom: 6px; }
                .header-card .logo img { max-height: 70px; max-width: 220px; }
                .two-col { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
                .right { text-align: right; }

                /* Table nutriments : layout fixe requis pour que le bullet graph SVG (width:100%)
                   ait une largeur de colonne déjà connue, sinon le moteur PDF plante en essayant
                   de résoudre le pourcentage avant que la largeur de colonne soit calculée. */
                .nutrient-table { table-layout: fixed; }
                .nutrient-table col.col-nom { width: 28%; }
                .nutrient-table col.col-valeur { width: 27%; }
                .nutrient-table col.col-repere { width: 45%; }
                .nutrient-table tr { break-inside: avoid; page-break-inside: avoid; }
                .bullet-graph { width: 100%; border-collapse: collapse; table-layout: fixed; page-break-inside: avoid; break-inside: avoid; }
                .bullet-graph td { border: 0; padding: 0; line-height: 0; font-size: 0; }
                .bullet-graph-zone td { height: 8px; }
                .bullet-graph-apport td { height: 4px; }
                
                /* Styles pour les bullet graphs */
                .bullet-graphs-container { margin-top: 12px; }
                .bullet-graph-item { margin-bottom: 20px; padding: 12px; border: 1px solid #ddd; border-radius: 6px; background: #fafafa; }
                .bullet-graph-item h3 { margin: 0 0 8px 0; font-size: 12pt; color: #333; }
                .bullet-graph-image { max-width: 100%; height: auto; border: 1px solid #ccc; border-radius: 4px; }
                ${
                        if (isLandscape)
                                "@page { size: A4 landscape; margin: 1cm; }"
                        else ""
                }
            </style>
            <title>${escapeXml(title)}</title>
        </head>
        <body>
            <h1>${escapeXml(title)}</h1>
    """.trimIndent()
    /**
     * En-tête de l'ordonnance : praticien (nom, numéro d'ordre) et, si l'espace ouvert en a, logo et
     * coordonnées de la clinique à la place de celles des préférences.
     */
    private fun buildPractitionerHeader(info: PractitionerInfo?, clinique: CliniqueInfo? = null): String {
        if (info == null) return buildCliniqueHeader(clinique)
        val adressePostale = clinique?.adressePostale?.takeIf { it.isNotBlank() } ?: info.adressePostale
        val codePostal = if (clinique?.adressePostale.isNullOrBlank()) info.codePostal else clinique!!.codePostal
        val ville = if (clinique?.adressePostale.isNullOrBlank()) info.ville else clinique!!.ville
        val telephone = clinique?.telephone?.takeIf { it.isNotBlank() } ?: info.telephone
        val email = clinique?.email?.takeIf { it.isNotBlank() } ?: info.email
        val adresse = listOfNotNull(clinique?.nom?.takeIf { it.isNotBlank() }, adressePostale, "$codePostal $ville".trim())
                .filter { it.isNotBlank() }
                .map { escapeXml(it) }
                .joinToString("<br/>")
        return """
            <div class='header-card'>
                ${logoHtml(clinique)}
                <div class='two-col'>
                    <div>
                        <div><b>${escapeXml(info.nom)}</b></div>
                        <div>${texte("doc.numeroOrdre", info.numeroOrdre)}</div>
                        <div>${adresse}</div>
                    </div>
                    <div class='right'>
                        <div>${texte("cr.telephone", telephone)}</div>
                        <div>${texte("doc.courriel", email)}</div>
                    </div>
                </div>
            </div>
        """.trimIndent()
    }

    /** En-tête du compte rendu : logo et coordonnées de l'espace ouvert, s'il en a. */
    private fun buildCliniqueHeader(clinique: CliniqueInfo?): String {
        if (clinique == null) return ""
        val gauche = listOf(clinique.nom, clinique.adressePostale, "${clinique.codePostal} ${clinique.ville}".trim())
                .filter { it.isNotBlank() }.joinToString("<br/>") { escapeXml(it) }
        val droite = listOfNotNull(
                clinique.telephone.takeIf { it.isNotBlank() }?.let { texte("cr.telephone", it) },
                clinique.email.takeIf { it.isNotBlank() }?.let { texte("doc.courriel", it) }
        ).joinToString("<br/>")
        return """
            <div class='header-card'>
                ${logoHtml(clinique)}
                <div class='two-col'>
                    <div>${gauche}</div>
                    <div class='right'>${droite}</div>
                </div>
            </div>
        """.trimIndent()
    }

    /** Logo : seulement une image PNG ou JPEG embarquée (jamais une adresse externe). */
    private fun logoHtml(clinique: CliniqueInfo?): String {
        val uri = clinique?.logoDataUri?.takeIf { logoSur.matches(it) } ?: return ""
        return "<div class='logo'><img src='${uri}' alt='Logo'/></div>"
    }

    private val logoSur = Regex("^data:image/(png|jpeg);base64,[A-Za-z0-9+/=]+$")


    /** Texte traduit, échappé pour le document. */
    private fun texte(cle: String, vararg args: String): String = escapeXml(translate(cle, *args))

    /** « Nom : » en français, « Name: » ailleurs. */
    private fun etiquette(cle: String): String = texte(cle) + deuxPoints()

    private fun buildFooter(): String = """
        </body>
        </html>
    """.trimIndent()

    private fun buildAnimalBlock(animal: AnimalEv?): String {
        if (animal == null) return ""
        val espece = animal.getEspece().translateEnum()
        return """
            <div class='section'>
                <h2>${texte("doc.animal")}</h2>
                <div><b>${etiquette("doc.identification")}</b> ${escapeXml(animal.id)}</div>
                <div><b>${etiquette("doc.nom")}</b> ${escapeXml(animal.nom)}</div>
                <div><b>${etiquette("doc.espece")}</b> ${escapeXml(espece)}</div>
                <div class='small muted'><b>${etiquette("doc.identifiant")}</b> ${escapeXml(animal.uuid)}</div>
            </div>
        """.trimIndent()
    }

    // Même palette que VetNutriColors.FeedColors (Theme/Colors.kt), en hexadécimal brut pour
    // l'export HTML : sert à la fois de repère couleur dans la liste des aliments et de couleur
    // des segments de contribution dans le bullet graph, pour que les deux se correspondent.
    private val FEED_COLORS_HEX = listOf(
        "#2E7D32", "#1565C0", "#EF6C00", "#AD1457", "#6A1B9A",
        "#00838F", "#D84315", "#4527A0", "#37474F", "#C2185B"
    )

    private fun feedColorHex(index: Int): String = FEED_COLORS_HEX[index % FEED_COLORS_HEX.size]

    private fun buildRationBlock(ration: Ration?): String {
        if (ration == null) return ""
        val rows =
                ration.alimentMutableList.mapIndexed { index, a ->
                    val nom = formatAlimentDisplayName(a.aliment)
                    val qte = TextUtils.formatDecimal(a.quantite.toDouble(), 1)
                    val quantiteUnites = calculerQuantiteEnUnites(a)

                    val quantiteCell =
                            if (quantiteUnites != null) {
                                "${qte} g<br/><small style='color: #666;'>${escapeXml(quantiteUnites)}</small>"
                            } else {
                                "${qte} g"
                            }
                    val couleurCell =
                            "<div style='width:14px;height:14px;border-radius:2px;background:${feedColorHex(index)};'></div>"

                    "<tr><td>${couleurCell}</td><td>${escapeXml(nom)}</td><td style='text-align:right'>${quantiteCell}</td></tr>"
                }.joinToString("\n")
        return """
            <div class='section'>
                <h2>${texte("doc.compositionRation")}</h2>
                <table>
                    <thead><tr><th>${texte("doc.couleur")}</th><th>${texte("doc.aliment")}</th><th>${texte("doc.quantite")}</th></tr></thead>
                    <tbody>
                        ${rows}
                    </tbody>
                </table>
            </div>
        """.trimIndent()
    }

    private fun buildRationsBlocks(rations: List<Ration>): String {
        if (rations.isEmpty()) return ""
        return buildString {
            rations.forEach { ration ->
                val header = if (ration.name.isNotBlank()) "<h2>${texte("doc.rationNommee", ration.name)}</h2>" else ""
                val block = buildRationBlock(ration)
                append("<div class='section'>${header}${block}</div>")
            }
        }
    }

    private fun buildReferencesBlock(reference: ReferenceEv?): String {
        if (reference == null) return ""
        return """
            <div class='section'>
                <h2>${texte("doc.referentiel")}</h2>
                <div><b>${etiquette("doc.nom")}</b> ${escapeXml(reference.nom)}</div>
                <div class='small muted'><b>${etiquette("doc.identifiant")}</b> ${escapeXml(reference.uuid)}</div>
            </div>
        """.trimIndent()
    }

    private fun buildConseilsBlock(conseils: List<String>): String {
        if (conseils.isEmpty()) return ""
        val items = conseils.joinToString("\n") { "<li>${escapeXml(it)}</li>" }
        return """
            <div class='section'>
                <h2>${texte("doc.conseils")}</h2>
                <ul>${items}</ul>
            </div>
        """.trimIndent()
    }

    private suspend fun buildRationAnalysisHtml(
            animal: AnimalEv?,
            ration: Ration?,
            reference: ReferenceEv?,
            title: String,
            additionalText: String,
            htmlSections: List<HtmlSection> = emptyList(),
            isLandscape: Boolean = false,
            poidsAnimal: Double? = null,
            poidsMetabolique: Double? = null,
            besoinEnergetiqueStandard: Double? = null,
            besoinEnergetiqueTotal: Double? = null,
            energieApportee: Double? = null,
            energieAdditionnelle: Double? = null,
            kCalcule: Double? = null,
            kObserve: Double? = null,
            pourcentageCouverture: Double? = null,
            equationRepository: EquationSource? = null,
            referencesMaladies: List<ReferenceEv> = emptyList(),
            typeExpressionBesoin: TypeExpressionBesoin? = null,
            clinique: CliniqueInfo? = null
    ): String {
        return buildHeader(
                        if (title.isNotBlank()) title else translate("cr.analyseRation"),
                        isLandscape
                ) +
                buildCliniqueHeader(clinique) +
                buildAnimalBlock(animal) +
                buildReferencesBlock(reference) +
                buildBilanEnergetiqueBlock(
                        poidsMetabolique,
                        besoinEnergetiqueStandard,
                        besoinEnergetiqueTotal,
                        energieAdditionnelle,
                        kCalcule,
                        kObserve,
                        energieApportee,
                        pourcentageCouverture
                ) +
                (if (ration != null) buildRationBlock(ration) else "") +
                (
                        if (ration != null) {
                            buildNutrientTableBlock(
                                    ration,
                                    reference,
                                    equationRepository,
                                    poidsAnimal,
                                    poidsMetabolique,
                                    // Les seuils de référence exprimés en g/1000kcal (protéines,
                                    // minéraux, vitamines...) se convertissent toujours avec le BEE
                                    // brut, jamais le BE réel : restreindre les calories (K1-K5) ne
                                    // réduit pas le besoin en nutriments, qui reste lié au poids
                                    // métabolique. Seule la ligne ENERGIE elle-même (son propre
                                    // bandeau ±10 % et son % de couverture) se compare au BE réel.
                                    besoinEnergetiqueStandard,
                                    referencesMaladies,
                                    typeExpressionBesoin,
                                    besoinEnergetiqueTotal
                            )
                        } else ""
                ) +
                buildAdditionalTextBlock(additionalText) +
                buildHtmlSectionsBlock(htmlSections) +
                buildFooter()
    }

    /**
     * Bloc "Bilan énergétique" : mêmes chiffres que MetabolicSummarySection.kt (poids métabolique,
     * BEE, énergie additionnelle, BE total, K calculé/observé, énergie apportée, % de couverture),
     * avec les mêmes seuils de couleur.
     */
    private fun buildBilanEnergetiqueBlock(
            poidsMetabolique: Double?,
            besoinEnergetiqueStandard: Double?,
            besoinEnergetiqueTotal: Double?,
            energieAdditionnelle: Double?,
            kCalcule: Double?,
            kObserve: Double?,
            energieApportee: Double?,
            pourcentageCouverture: Double?
    ): String {
        if (besoinEnergetiqueStandard == null && besoinEnergetiqueTotal == null && energieApportee == null) {
            return ""
        }

        fun kcal(v: Double?): String = v?.let { "${TextUtils.formatDecimal(it, 0)} kcal/j" } ?: "—"

        val couvertureColor = pourcentageCouverture?.let {
            when {
                it in 90.0..110.0 -> "#4CAF50"
                it in 80.0..120.0 -> "#FF9800"
                else -> "#F44336"
            }
        } ?: "#222"

        val kObserveColor = if (kObserve != null && kCalcule != null && kCalcule > 0.0) {
            val ratio = kObserve / kCalcule
            when {
                ratio in 0.9..1.1 -> "#4CAF50"
                ratio in 0.8..1.2 -> "#FF9800"
                else -> "#F44336"
            }
        } else "#222"

        return """
            <div class='section'>
                <h2>${texte("doc.bilanEnergetique")}</h2>
                <table>
                    <tbody>
                        <tr><td>${texte("doc.poidsMetabolique")}</td><td class='right'>${poidsMetabolique?.let { TextUtils.formatDecimal(it, 3) } ?: "—"} kg<sup>p</sup></td></tr>
                        <tr><td>${texte("doc.bee")}</td><td class='right'>${kcal(besoinEnergetiqueStandard)}</td></tr>
                        <tr><td>${texte("doc.energieAdditionnelle")}</td><td class='right'>${kcal(energieAdditionnelle)}</td></tr>
                        <tr><td><b>${texte("doc.besoinTotal")}</b></td><td class='right'><b>${kcal(besoinEnergetiqueTotal)}</b></td></tr>
                        <tr><td>${texte("doc.energieApportee")}</td><td class='right'>${kcal(energieApportee)}</td></tr>
                        <tr><td>${texte("doc.couverture")}</td><td class='right'><span style='color:${couvertureColor}'>${pourcentageCouverture?.let { pourcent(TextUtils.formatDecimal(it, 0)) } ?: "—"}</span></td></tr>
                        <tr><td>${texte("doc.kCalcule")}</td><td class='right'>${kCalcule?.let { TextUtils.formatDecimal(it, 2) } ?: "—"}</td></tr>
                        <tr><td>${texte("doc.kObserve")}</td><td class='right'><span style='color:${kObserveColor}'>${kObserve?.let { TextUtils.formatDecimal(it, 2) } ?: "—"}</span></td></tr>
                    </tbody>
                </table>
            </div>
        """.trimIndent()
    }

    /**
     * Tableau nutriments complet, groupé/ordonné comme l'écran (grouperNutrimentsParCategorie),
     * toujours en mode "tous les nutriments" (un document imprimé doit être complet, quel que soit
     * l'état du filtre à l'écran au moment de l'export).
     */
    private suspend fun buildNutrientTableBlock(
            ration: Ration,
            reference: ReferenceEv?,
            equationRepository: EquationSource?,
            poidsAnimal: Double?,
            poidsMetabolique: Double?,
            besoinEnergetiqueEntretien: Double?,
            referencesMaladies: List<ReferenceEv>,
            typeExpressionBesoinPreference: TypeExpressionBesoin? = null,
            besoinEnergetiqueCible: Double? = besoinEnergetiqueEntretien
    ): String {
        val valeurs: Map<String, ValeurNutritionnelle> =
                if (reference != null && equationRepository != null) {
                    try {
                        analyserValeursNutritionnellesRationAvecEquations(
                                ration = ration,
                                equationRepository = equationRepository,
                                referenceEv = reference
                        )
                    } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        analyserValeursNutritionnellesRation(ration)
                    }
                } else {
                    analyserValeursNutritionnellesRation(ration)
                }

        if (valeurs.isEmpty()) return ""

        val typeExpressionBesoin = typeExpressionBesoinPreference ?: TypeExpressionBesoin.DEFAULT
        val groupes = grouperNutrimentsParCategorie(valeurs)
        val ordreCategories = listOf("BASE", "MACRO", "MIN", "VITAM", "LIPID", "AMA", "ANA", "OTHER", "ENERGY")

        val sectionsHtml = ordreCategories.mapNotNull { categorie ->
            val nutrimentsAvecDonnees = groupes[categorie]?.filter { (_, valeur) ->
                estNutrimentAnalysisRatio(valeur.nutriment) || valeur.valeur > 0.0
            }
            if (nutrimentsAvecDonnees.isNullOrEmpty()) return@mapNotNull null

            val rows = nutrimentsAvecDonnees.map { (nom, valeur) ->
                val nomTraduit = obtenirNomTraduitNutriment(nom, valeur.nutriment)
                val (valeurAffichee, uniteAffichee) = calculerAffichageNutriment(
                        valeurNutritionnelle = valeur,
                        typeExpressionBesoin = typeExpressionBesoin,
                        poidsMetabolique = poidsMetabolique,
                        poidsAnimal = poidsAnimal,
                        besoinEnergetiqueEntretien = besoinEnergetiqueEntretien,
                        referenceUtilisee = reference
                )
                val bulletGraphData = calculerBulletGraphData(
                        valeur, reference, typeExpressionBesoin, poidsAnimal, poidsMetabolique, besoinEnergetiqueEntretien, besoinEnergetiqueCible
                )
                val repereHtml = bulletGraphData?.let { bgData ->
                    val contributions = calculerContributionsIngredients(
                            ration, valeur.nutriment, reference, equationRepository
                    )
                    buildBulletGraphHtml(bgData, contributions)
                } ?: "—"
                val valeurCell = if (uniteAffichee.isNotBlank()) "$valeurAffichee $uniteAffichee" else valeurAffichee
                "<tr><td>${escapeXml(nomTraduit)}</td><td class='right'>${escapeXml(valeurCell)}</td><td>${repereHtml}</td></tr>"
            }.joinToString("\n")

            """
                <h3>${obtenirTitreCategorie(categorie)}</h3>
                <table class='nutrient-table'>
                    <colgroup>
                        <col class='col-nom'/><col class='col-valeur'/><col class='col-repere'/>
                    </colgroup>
                    <thead><tr><th>${texte("doc.nutriment")}</th><th>${texte("doc.valeur")}</th><th>${texte("doc.repere")}</th></tr></thead>
                    <tbody>
                        $rows
                    </tbody>
                </table>
            """.trimIndent()
        }.joinToString("\n")

        return """
            <div class='section'>
                <h2>${texte("doc.analyseNutritionnelle")}</h2>
                $sectionsHtml
                ${buildCompositionEnergyBlock(valeurs)}
                ${buildQuantitativeSectionBlock(ration, valeurs)}
            </div>
        """.trimIndent()
    }

    /**
     * Rendu HTML/CSS pur (pas de SVG, pas d'image bitmap) d'un bullet graph : mêmes zones
     * colorées et mêmes bornes que `DetailNutrimentAnalysis.kt::ReferenceBulletGraph` (rouge hors
     * MIN/MAX, bleu entre MIN/OPTIMIN et OPTIMAX/MAX, vert dans la zone optimale). La barre
     * d'apport est segmentée par ingrédient (même couleur que la ligne correspondante dans la
     * liste des aliments, via `feedColorHex`), ou une barre sombre unie si la contribution par
     * ingrédient n'est pas disponible. Volontairement sans SVG : `UIMarkupTextPrintFormatter`
     * (export PDF iOS) ne le rend pas (page blanche), alors que des <div> avec largeurs en %
     * fonctionnent sur toutes les plateformes (Desktop/openhtmltopdf, Android/WebView, iOS).
     */
    private fun buildBulletGraphHtml(data: BulletGraphData, contributions: List<ContributionIngredient>): String {
        val axisMax = data.maxAxis
        fun fmt(v: Double): String = TextUtils.formatDecimal(v, 2)
        fun pct(v: Double): Double = (v / axisMax).coerceIn(0.0, 1.0) * 100.0
        fun graphCell(widthPct: Double, color: String): String {
            if (widthPct <= 0.0) return ""
            return "<td style='width:${fmt(widthPct)}%;background:$color;'></td>"
        }

        val bornes = buildList {
            add(0.0)
            data.minRef?.let { add(it) }
            data.optiminRef?.let { add(it) }
            data.optimaxRef?.let { add(it) }
            data.maxRef?.let { add(it) }
            add(axisMax)
        }.distinct().sorted()

        val zoneSegments = StringBuilder()
        var cumulPct = 0.0
        for (i in 0 until bornes.size - 1) {
            val start = bornes[i]
            val end = bornes[i + 1]
            if (end <= start) continue
            val color = when {
                data.minRef != null && start == 0.0 && end == data.minRef -> "#B00020"
                data.maxRef != null && start == data.maxRef && end == axisMax -> "#B00020"
                data.minRef != null && data.optiminRef != null &&
                        start == data.minRef && end == data.optiminRef -> "#2196F3"
                data.optimaxRef != null && data.maxRef != null &&
                        start == data.optimaxRef && end == data.maxRef -> "#2196F3"
                data.optimaxRef != null && data.maxRef == null &&
                        start == data.optimaxRef && end == axisMax -> "#2196F3"
                data.minRef == null && data.optiminRef != null &&
                        start == 0.0 && end == data.optiminRef -> "#2196F3"
                else -> "#4CAF50"
            }
            // Le dernier segment prend la largeur restante pour éviter qu'un arrondi décalé
            // ne fasse dépasser 100% et retombe à la ligne suivante.
            val isLast = i == bornes.size - 2
            val widthPct = if (isLast) (100.0 - cumulPct).coerceAtLeast(0.0) else (pct(end) - pct(start))
            cumulPct += widthPct
            if (widthPct <= 0.0) continue
            zoneSegments.append(graphCell(widthPct, color))
        }

        val apportPct = pct(data.apport)
        val totalContribution = contributions.sumOf { it.contribution }

        val apportRow = StringBuilder()
        if (contributions.isEmpty() || totalContribution <= 0.0) {
            // Pas de détail par ingrédient disponible (ex: nutriment-ratio) : barre unie, comme avant.
            apportRow.append(graphCell(apportPct, "#222222"))
        } else {
            var cumulApportPct = 0.0
            contributions.forEachIndexed { i, contrib ->
                val isLast = i == contributions.size - 1
                val segPct = if (isLast) {
                    (apportPct - cumulApportPct).coerceAtLeast(0.0)
                } else {
                    (contrib.contribution / totalContribution) * apportPct
                }
                cumulApportPct += segPct
                if (segPct <= 0.0) return@forEachIndexed
                apportRow.append(graphCell(segPct, feedColorHex(contrib.index)))
            }
        }
        apportRow.append(graphCell(100.0 - apportPct, "transparent"))

        // Les segments sont rendus en tableau plutôt qu'en inline-block : certains moteurs PDF
        // font passer les inline-block à la ligne quand les arrondis de pourcentage dépassent de
        // quelques fractions de pixel. Une ligne de tableau reste indivisible.
        return """
            <table class='bullet-graph'>
                <tbody>
                    <tr class='bullet-graph-zone'>$zoneSegments</tr>
                </tbody>
            </table>
            <table class='bullet-graph' style='margin-top:1px;'>
                <tbody>
                    <tr class='bullet-graph-apport'>$apportRow</tr>
                </tbody>
            </table>
        """.trimIndent()
    }

    /** Composition (matière sèche) et origine énergétique, mêmes calculs que cardNutrient.kt. */
    private fun buildCompositionEnergyBlock(valeurs: Map<String, ValeurNutritionnelle>): String {
        val composition = calculerCompositionPourcentages(valeurs)
        val energie = calculerOrigineEnergetiquePourcentages(valeurs)
        if (composition.isEmpty() && energie.isEmpty()) return ""

        fun table(titre: String, data: List<Pair<String, Double>>): String {
            if (data.isEmpty()) return ""
            val rows = data.joinToString("\n") { (nom, pct) ->
                "<tr><td>${escapeXml(nom)}</td><td class='right'>${pourcent(TextUtils.formatDecimal(pct, 1))}</td></tr>"
            }
            return """
                <h3>${escapeXml(titre)}</h3>
                <table><tbody>$rows</tbody></table>
            """.trimIndent()
        }

        return """
            ${table(translate("doc.composition"), composition)}
            ${table(translate("doc.origineEnergie"), energie)}
        """.trimIndent()
    }

    /**
     * Section quantitative (par 100g de ration / par 100g de matière sèche / par 1000 kcal),
     * mêmes formules que RationQuantitativeSection.kt::facteurConversionQuantite.
     */
    private fun buildQuantitativeSectionBlock(ration: Ration, valeurs: Map<String, ValeurNutritionnelle>): String {
        val quantiteTotaleRation = ration.getQuantiteTotale()
        val humiditeTotale = valeurs["HUMIDITE"]?.valeur ?: 0.0
        val matiereSecheTotale = (quantiteTotaleRation - humiditeTotale).coerceAtLeast(0.0)
        val energieTotaleKcal = valeurs["ENERGIE"]?.valeur ?: 0.0

        data class Mode(val titre: String, val factor: Double?)
        val modes = listOf(
                Mode(translate("doc.par100gRation"), if (quantiteTotaleRation > 0.0) 100.0 / quantiteTotaleRation else null),
                Mode(translate("doc.par100gMatiereSeche"), if (matiereSecheTotale > 0.0) 100.0 / matiereSecheTotale else null),
                Mode(translate("doc.par1000kcal"), if (energieTotaleKcal > 0.0) 1000.0 / energieTotaleKcal else null)
        )

        val tables = modes.mapNotNull { mode ->
            val factor = mode.factor ?: return@mapNotNull null
            val rows = valeurs.entries
                    .filter { (_, valeur) -> estNutrimentAnalysisRatio(valeur.nutriment) || valeur.valeur > 0.0 }
                    .joinToString("\n") { (nom, valeur) ->
                        val isRatio = estNutrimentAnalysisRatio(valeur.nutriment)
                        val valeurAffichee = if (isRatio) valeur.valeur else valeur.valeur * factor
                        val nomTraduit = obtenirNomTraduitNutriment(nom, valeur.nutriment)
                        "<tr><td>${escapeXml(nomTraduit)}</td><td class='right'>${TextUtils.formatDecimal(valeurAffichee, 2)} ${escapeXml(valeur.unite.displayName)}</td></tr>"
                    }
            """
                <h3>${escapeXml(mode.titre)}</h3>
                <table><tbody>$rows</tbody></table>
            """.trimIndent()
        }.joinToString("\n")

        if (tables.isBlank()) return ""

        return """
            <h2>${texte("doc.sectionQuantitative")}</h2>
            $tables
        """.trimIndent()
    }

    private suspend fun buildPrescriptionHtml(
            animal: AnimalEv?,
            conseils: List<String>,
            title: String,
            additionalText: String,
            htmlSections: List<HtmlSection> = emptyList(),
            rations: List<Ration> = emptyList(),
            practitioner: PractitionerInfo? = null,
            reference: ReferenceEv? = null,
            poidsAnimal: Double? = null,
            poidsMetabolique: Double? = null,
            besoinEnergetiqueEntretien: Double? = null,
            bulletGraphImages: Map<String, Map<String, String>> = emptyMap(),
            consultation: ConsultationEv? = null,
            equationRepository: EquationSource? = null,
            isLandscape: Boolean = false,
            clinique: CliniqueInfo? = null
    ): String {
        // Seules les rations principales sélectionnées sont exportées ; celle qui porte un plan
        // évolutif l'est sous forme de tableau ingrédients × étapes (elle-même et ses étapes).
        val principales = rations.filter { !VariablesEtape.estEtape(consultation, it) }
        fun portePlan(ration: Ration): Boolean =
                consultation != null && PlanEvolutif.aUnPlan(consultation, ration)
        val colonnesMax =
                principales.filter { portePlan(it) }.maxOfOrNull {
                    PlanEvolutif.planTrie(consultation!!, it).size
                } ?: 0
        // buildString est inline : l'appel suspendu y est autorisé
        val blocsRations = buildString {
            for (ration in principales) {
                append(
                        if (portePlan(ration))
                                buildPlanEvolutifBlock(consultation!!, ration, reference, equationRepository)
                        else buildRationsBlocks(listOf(ration))
                )
            }
        }
        return buildHeader(
                        if (title.isNotBlank()) title else translate("doc.ordonnance"),
                        isLandscape || colonnesMax > 5
                ) +
                buildPractitionerHeader(practitioner, clinique) +
                buildAnimalBlock(animal) +
                blocsRations +
                buildConseilsBlock(conseils) +
                buildAdditionalTextBlock(additionalText) +
                buildHtmlSectionsBlock(htmlSections) +
                buildFooter()
    }

    /**
     * Plan évolutif : une ligne par ingrédient, une colonne par étape (triées), masses en g/j avec
     * l'équivalent en unités (sachet, cuillère...) quand l'aliment en définit. Pas d'interpolation.
     */
    private suspend fun buildPlanEvolutifBlock(
            consultation: ConsultationEv,
            parent: Ration,
            reference: ReferenceEv?,
            equationRepository: EquationSource?
    ): String {
        val etapes = PlanEvolutif.planTrie(consultation, parent)
        val distinctives = PlanEvolutif.variablesDistinctives(consultation, parent)
        val entetes =
                etapes.joinToString("") { etape ->
                    val libelle = PlanEvolutif.libelleEtape(consultation, etape, distinctives)
                    val entete =
                            if (PlanEvolutif.estRationParente(etape))
                                    translate(Evolutive.STEP_LABEL_REAL, libelle)
                            else libelle
                    "<th class='right'>${escapeXml(entete)}</th>"
                }
        val lignes =
                PlanEvolutif.matriceSynthese(consultation, parent).joinToString("\n") { ligne ->
                    val nom = ligne.aliment?.let { formatAlimentDisplayName(it) } ?: ligne.nom
                    val cellules =
                            ligne.quantites.joinToString("") { quantite ->
                                if (quantite == null) {
                                    "<td class='right muted'>—</td>"
                                } else {
                                    val unites =
                                            calculerQuantiteEnUnites(
                                                    fr.vetbrain.vetnutri_mp.Data.AlimentRation(
                                                            aliment = ligne.aliment,
                                                            quantite = quantite
                                                    )
                                            )
                                    val detail =
                                            unites?.let {
                                                "<br/><small style='color: #666;'>${escapeXml(it)}</small>"
                                            } ?: ""
                                    "<td class='right'>${TextUtils.formatDecimal(quantite, 1)} g$detail</td>"
                                }
                            }
                    "<tr><td>${escapeXml(nom)}</td>$cellules</tr>"
                }
        val totaux =
                etapes.joinToString("") { etape ->
                    "<td class='right'><b>${TextUtils.formatDecimal(etape.getQuantiteTotale(), 1)} g</b></td>"
                }
        // buildString est inline : l'appel suspendu y est autorisé (pas joinToString)
        val energies = buildString {
            for (etape in etapes) {
                val energie =
                        etape.getDensiteEnergetiqueMoyenne(
                                referenceEv = reference,
                                equationRepository = equationRepository
                        ) * etape.getQuantiteTotale()
                append("<td class='right'>${TextUtils.formatDecimal(energie, 0)} kcal</td>")
            }
        }
        return """
            <div class='section'>
                <h2>${escapeXml(translate(Evolutive.PRESCRIPTION_TITLE))}${if (parent.name.isNotBlank()) " — " + escapeXml(parent.name) else ""}</h2>
                <div class='small muted'>${escapeXml(translate(Evolutive.PRESCRIPTION_HINT))}</div>
                <table>
                    <thead><tr><th>${escapeXml(translate(Evolutive.INGREDIENT))}</th>${entetes}</tr></thead>
                    <tbody>
                        ${lignes}
                        <tr><td><b>${escapeXml(translate(Evolutive.TOTAL_ROW))}</b></td>${totaux}</tr>
                        <tr><td>${escapeXml(translate(Evolutive.ENERGY_ROW))}</td>${energies}</tr>
                    </tbody>
                </table>
            </div>
        """.trimIndent()
    }

    private fun buildAdditionalTextBlock(text: String): String {
        if (text.isBlank()) return ""
        val escaped = escapeXml(text).replace("\n", "<br/>")
        return """
            <div class='section'>
                <h2>${texte("doc.notes")}</h2>
                <div class='small'>${escaped}</div>
            </div>
        """.trimIndent()
    }

    private fun buildHtmlSectionsBlock(sections: List<HtmlSection>): String {
        if (sections.isEmpty()) return ""

        val sectionsHtml =
                sections.joinToString("\n") { section ->
                    HtmlSectionParser.parseSectionToHtmlForExport(section)
                }

        return """
            <div class='custom-sections'>
                $sectionsHtml
            </div>
        """.trimIndent()
    }

    // buildNutrientAnalysisBulletGraphs (capture PNG de bullet graphs) a été retiré : remplacé par
    // buildNutrientTableBlock (tableau HTML/CSS, fiable sur toutes les plateformes y compris iOS).
    //
    // 3.3.2 : le module Export/BulletGraphImageCapture.kt (et ses actuals iOS/Android/Desktop) qui
    // permettait de générer ces images a été supprimé. Il n'était plus appelé nulle part depuis ce
    // remplacement HTML/CSS — conservé en dead code jusqu'ici. Ne pas le réintroduire sans revoir
    // le rendu iOS (UIMarkupTextPrintFormatter ne sait pas rendre les images SVG/PNG).

}
