# Écriture pour LaTeX.

# Symboles : caractère, puis son écriture LaTeX (un nom d'argument non ASCII serait perdu hors UTF-8).
SYMBOLES <- matrix(c(
  "\u00a0", "~", "\u202f", "\\,", "\u2265", "$\\geq$", "\u2264", "$\\leq$",
  "\u2212", "$-$", "\u2193", "$\\downarrow$", "\u2191", "$\\uparrow$", "\u2192", "$\\rightarrow$",
  "\u2013", "--", "\u2014", "---", "\u2019", "'", "\u2018", "`",
  "\u201c", "``", "\u201d", "''", "\u2026", "\\dots{}", "\u20ac", "\\texteuro{}",
  "\u00b5", "\\textmu{}", "\u03bc", "\\textmu{}", "\u00b0", "\\textdegree{}", "\u00d7", "$\\times$",
  "\u00b1", "$\\pm$", "\u00b7", "$\\cdot$", "\u2022", "\\textbullet{}", "\u2248", "$\\approx$",
  "\u2260", "$\\neq$", "\u00b2", "\\textsuperscript{2}", "\u00b3", "\\textsuperscript{3}", "\u00b9", "\\textsuperscript{1}",
  "\u2070", "\\textsuperscript{0}", "\u2074", "\\textsuperscript{4}", "\u2075", "\\textsuperscript{5}", "\u2076", "\\textsuperscript{6}",
  "\u2077", "\\textsuperscript{7}", "\u2080", "\\textsubscript{0}", "\u2081", "\\textsubscript{1}", "\u2082", "\\textsubscript{2}",
  "\u2083", "\\textsubscript{3}", "\u2084", "\\textsubscript{4}", "\u03b1", "$\\alpha$", "\u03b2", "$\\beta$",
  "\u03b3", "$\\gamma$", "\u03c9", "$\\omega$", "\u0394", "$\\Delta$"
), ncol = 2, byrow = TRUE)

#' Texte échappé pour LaTeX
#'
#' Caractères spéciaux (`%`, `&`, `_`…), espaces insécables, symboles et sauts de ligne. Un caractère
#' que LaTeX ne saurait pas écrire (émoji…) devient `\\vncaractere{…}`, défini par `vetnutri.sty`.
#' @param x Texte.
#' @return Texte.
#' @examples
#' cat(vn_echapper("15 % des calories & 2_3 g"))
#' @export
vn_echapper <- function(x) echapper_latex(x)

# Référence bibliographique : adresses dans \\url{}, le reste échappé.
echapper_reference <- function(x) {
  vapply(x, function(t) {
    if (is.na(t)) return(t)
    m <- gregexpr("https?://[^ ]*[^] .,;)]", t)
    adresses <- regmatches(t, m)[[1]]
    textes <- gsub("\\string:", ":", echapper_latex(regmatches(t, m, invert = TRUE)[[1]]), fixed = TRUE)
    paste0(textes, c(if (length(adresses)) paste0("\\url{", adresses, "}"), ""), collapse = "")
  }, "", USE.NAMES = FALSE)
}

echapper_latex <- function(x) {
  speciaux <- c("\\" = "\\textbackslash{}", "{" = "\\{", "}" = "\\}", "$" = "\\$", "&" = "\\&", "#" = "\\#", "%" = "\\%", "_" = "\\_",
                "^" = "\\textasciicircum{}", "~" = "\\textasciitilde{}", "<" = "\\textless{}", ">" = "\\textgreater{}", "\n" = "\\newline ", "\t" = " ", "\r" = "")
  speciaux <- c(speciaux, stats::setNames(SYMBOLES[, 2], SYMBOLES[, 1]))
  vapply(enc2utf8(as.character(x)), function(t) {
    if (is.na(t) || !nzchar(t)) return(t)
    # « C18:2 » : babel met une espace devant un deux-points ; \\string l'en empêche quand le texte n'en a pas
    colle <- unlist(gregexpr("(?<=[^\\s\u00a0\u202f]):(?=\\S)", t, perl = TRUE))
    car <- strsplit(t, "")[[1]]
    i <- match(car, names(speciaux))
    car[!is.na(i)] <- speciaux[i[!is.na(i)]]
    # Lettres latines accentuées : LaTeX les connaît ; le reste passe par la macro du paquet
    code <- vapply(strsplit(t, "")[[1]], utf8ToInt, 0L)
    autre <- is.na(i) & (code < 32 | (code > 126 & code < 161) | code > 383)
    car[autre] <- sprintf("\\vncaractere{%X}", code[autre])
    if (colle[1] > 0) car[colle] <- "\\string:"
    paste(car, collapse = "")
  }, "", USE.NAMES = FALSE)
}

#' Tableau en LaTeX
#'
#' Tableau `booktabs` à la largeur du texte, sans légende ni flottant : à placer où l'on veut. Le
#' préambule doit charger `vetnutri.sty`, ou `booktabs`, `tabularx`, `longtable` et `array`.
#'
#' @param tableau Tableau de [vn_tableau()].
#' @param fichier Fichier `.tex` à écrire ; `NULL` : le texte est seulement rendu.
#' @return Le code LaTeX (une ligne par élément), invisible si `fichier` est donné.
#' @examples
#' vn_exemple()
#' cat(vn_latex(vn_tableau("Rex", "energie")), sep = "\n")
#' @export
vn_latex <- function(tableau, fichier = NULL) {
  if (!inherits(tableau, "vn_tableau")) stop("`tableau` attend un tableau de vn_tableau().", call. = FALSE)
  t <- tableau$donnees
  n <- ncol(t)
  lignes <- as.matrix(as.data.frame(lapply(t, echapper_latex)))
  lignes[tableau$gras, ] <- paste0("\\textbf{", lignes[tableau$gras, ], "}")
  corps <- paste0(apply(lignes, 1, paste, collapse = " & "), " \\\\")
  if (!is.null(tableau$groupes)) {
    debut <- which(!duplicated(tableau$groupes))
    corps[debut] <- paste0(ifelse(debut > 1, "\\addlinespace\n", ""), "\\multicolumn{", n, "}{@{}l}{\\textit{", echapper_latex(tableau$groupes[debut]), "}} \\\\*\n", corps[debut])
  }
  if (length(tableau$gras)) corps[min(tableau$gras)] <- paste0("\\midrule\n", corps[min(tableau$gras)])
  entete <- if (!is.null(tableau$entetes)) c(paste0(paste(cellules_entete(tableau$entetes, tableau$alignement), collapse = " & "), " \\\\"), "\\midrule")
  corps_texte <- if (n > 6) "{\\footnotesize\\setlength{\\tabcolsep}{3pt}" else "{\\small"
  texte_large <- function(part) paste0(">{\\raggedright\\arraybackslash}p{", part, "\\linewidth}")
  if (nrow(t) > 25) {
    # Long tableau : coupé entre les pages, en-tête répété
    colonnes <- c(texte_large(if (n > 6) 0.21 else if (n > 4) 0.3 else 0.45), tableau$alignement[-1])
    if (n > 6 && tableau$alignement[n] == "l") colonnes[n] <- texte_large(0.15)
    code <- c(paste0(corps_texte, "\\setlength{\\LTleft}{0pt}\\setlength{\\LTright}{\\fill}"), paste0("\\begin{longtable}{@{}", paste(colonnes, collapse = ""), "@{}}"),
              "\\toprule", entete, "\\endhead", "\\bottomrule", "\\endfoot", corps, "\\end{longtable}}")
  } else {
    colonnes <- c(if (n == 2 && is.null(tableau$entetes)) c("l", "X") else c("X", tableau$alignement[-1]))
    # Un texte long en dernière ou deuxième colonne se partage la largeur avec la première
    longues <- which(tableau$alignement == "l" & vapply(t, function(x) max(nchar(x)), 0L) > 35)
    if (n > 2) colonnes[setdiff(longues, 1)] <- "X"
    if (n > 6 && tableau$alignement[n] == "l") colonnes[n] <- texte_large(0.15)
    colonnes[colonnes == "X"] <- ">{\\raggedright\\arraybackslash}X"
    code <- c("\\noindent", corps_texte, paste0("\\begin{tabularx}{\\linewidth}{@{}", paste(colonnes, collapse = ""), "@{}}"), "\\toprule", entete, corps, "\\bottomrule", "\\end{tabularx}}")
  }
  if (length(tableau$note)) code <- c(code, if (nrow(t) > 25) "" else "\\par\\smallskip", paste0("{\\footnotesize\\noindent ", echapper_latex(tableau$note), "\\par}"))
  code <- unlist(strsplit(code, "\n", fixed = TRUE))
  if (is.null(fichier)) return(code)
  ecrire(code, fichier)
  invisible(code)
}

# En-tête coupé en deux lignes s'il est long, pour ne pas élargir la colonne.
cellules_entete <- function(entetes, alignement) {
  vapply(seq_along(entetes), function(j) {
    t <- echapper_latex(strwrap(entetes[j], if (nchar(entetes[j]) > 11 && j > 1) 12 else 100))
    if (length(t) < 2) paste0("\\textbf{", t, "}") else paste0("\\textbf{\\shortstack[", if (alignement[j] == "l") "l" else "r", "]{", paste(t, collapse = "\\\\"), "}}")
  }, "")
}

#' Exporter un dossier pour LaTeX
#'
#' Écrit, dans un dossier, tout ce qu'un document LaTeX peut appeler :
#'
#' * `valeurs.tex` : les valeurs, appelées par `\\vnvaleur{poids}` (texte avec unité) ou
#'   `\\vnnombre{poids}` (nombre brut, point décimal) ;
#' * `tableaux/` : les tableaux, appelés par `\\vntableau{apports}` ;
#' * `figures/` : les graphiques en PDF vectoriel, appelés par `\\vnfigure{poids}` ;
#' * `vetnutri.sty` : les commandes ci-dessus ;
#' * `valeurs.csv` : la liste des clés avec leur sens ;
#' * `bibliographie.bib` : les références de la base ;
#' * `document.tex` : un compte rendu prêt à compiler, à modifier librement.
#'
#' Un nouvel export met à jour les valeurs, tableaux et figures ; il **ne remplace jamais**
#' `document.tex`. Pour utiliser l'export depuis un autre document : copier `vetnutri.sty` à côté,
#' `\\usepackage{vetnutri}`, puis `\\vndossier{chemin/du/dossier}`. Un long tableau se coupe entre les
#' pages (`longtable`) : l'appeler hors d'un environnement `table`.
#'
#' @inheritParams vn_valeurs
#' @param sortie Dossier à écrire, créé au besoin.
#' @param expression Unité des apports dans les tableaux (voir [vn_apports()]).
#' @param figures Figures à ajouter, avec leur choix : `"couverture.CAL+PHOS"`, `"evolution.besoin"` (voir
#'   [vn_figure()]).
#' @return Le chemin du dossier, invisible.
#' @examples
#' vn_exemple()
#' sortie <- vn_exporter_latex("Rex", tempfile("rex-"))
#' list.files(sortie, recursive = TRUE)
#' @export
vn_exporter_latex <- function(dossier, sortie, expression = c("jour", "kg", "kg_metabolique", "1000kcal"), figures = NULL, ...) {
  d <- en_dossier(dossier, ...)
  expression <- match.arg(expression)
  preparer_latex(d, sortie, expression)
  figures_latex(d, sortie, figures)
  copier_module_latex(sortie)
  document <- file.path(sortie, "document.tex")
  if (!file.exists(document)) ecrire(document_latex(d), document)
  message("Export LaTeX : ", normalizePath(sortie, winslash = "/"))
  invisible(sortie)
}

# Valeurs, tableaux, figures et bibliographie d'un dossier, pour \vndossier et \vnanimal.
preparer_latex <- function(d, sortie, expression) {
  for (s in c("tableaux", "figures")) dir.create(file.path(sortie, s), recursive = TRUE, showWarnings = FALSE)
  # Restes d'un export précédent (une ration de moins, une autre consultation) : retirés
  ecrits <- function(noms, ext) paste0("^(ration[0-9]+\\.)?(", paste(noms, collapse = "|"), ")(\\..+)?\\.", ext, "$")
  unlink(list.files(file.path(sortie, "tableaux"), ecrits(TABLEAUX, "tex"), full.names = TRUE))
  unlink(list.files(file.path(sortie, "figures"), ecrits(c(FIGURES, "evolution"), "pdf"), full.names = TRUE))
  v <- vn_valeurs(d)
  brut <- ifelse(is.na(v$valeur), "", vapply(v$valeur, format, "", digits = 10, scientific = FALSE))
  ecrire(c(
    "% Fichier \u00e9crit par vetnutriR : ne pas modifier, il est remplac\u00e9 \u00e0 chaque export.",
    paste0("\\vndefinir{", v$cle, "}{", ifelse(is.na(v$texte), "", echapper_latex(v$texte)), "}{", brut, "}")
  ), file.path(sortie, "valeurs.tex"))
  utils::write.csv(v, file.path(sortie, "valeurs.csv"), row.names = FALSE, na = "", fileEncoding = "UTF-8")
  par_ration <- function(noms, propres) c(noms, unlist(lapply(seq_len(nrow(d$rations)), function(i) paste0("ration", i, ".", propres))))
  for (n in par_ration(TABLEAUX, c("aliments", "apports", "ecarts"))) {
    t <- vn_tableau(d, n, expression = expression)
    if (!is.null(t)) vn_latex(t, file.path(sortie, "tableaux", paste0(n, ".tex")))
  }
  for (n in par_ration(FIGURES, c("couverture", "contributions"))) {
    g <- vn_figure(d, n)
    if (!is.null(g)) ecrire_figure(g, file.path(sortie, "figures", paste0(n, ".pdf")))
  }
  vn_bibliographie(file.path(sortie, "bibliographie.bib"), attr(d, "base"))
}

# Figures à la demande : celles qui portent un choix, ou que le dossier n'a pas pu remplir (elles le disent).
figures_latex <- function(d, sortie, noms, base = NULL) {
  for (n in noms) {
    g <- vn_figure(d, n, base = base)
    ecrire_figure(if (is.null(g)) figure_vide() else g, file.path(sortie, "figures", paste0(n, ".pdf")))
  }
}

# Compte rendu type : seulement les parties que ce dossier peut remplir.
document_latex <- function(d) {
  t <- readLines(system.file("modules", "document.tex", package = "vetnutriR", mustWork = TRUE), encoding = "UTF-8", warn = FALSE)
  rations <- unlist(lapply(seq_len(nrow(d$rations)), function(i) {
    r <- paste0("ration", i)
    analyse <- !is.null(analyse_du(d, i))
    c(paste0("\\subsection{\\vnvaleur{", r, ".ration}}"), "", if (any(d$aliments$ration_id == d$rations$id[i])) c(paste0("\\vntableau{", r, ".aliments}"), ""),
      if (analyse) c(paste0("\\vntableau{", r, ".apports}"), "",
                     if (!is.null(graphique_couverture(d, i))) c("\\begin{center}", paste0("  \\vnfigure{", r, ".couverture}"), "\\end{center}", "")))
  }))
  blocs <- list(rations = rations)
  presents <- list(energie = length(d$analyses) > 0 && !is.null(vn_graphique_energie(d)), poids = nrow(d$pesees) > 1, rations = nrow(d$rations) > 0,
                   comparaison = length(d$analyses) > 1 && length(d$analyses) <= 4)
  for (n in names(presents)) {
    debut <- which(t == paste0("%<", n, ">")); fin <- which(t == paste0("%</", n, ">"))
    t <- if (presents[[n]]) t[-c(debut, fin)] else t[-(debut:fin)]
  }
  i <- which(t == "%RATIONS%")
  if (length(i)) t <- append(t[-i], blocs$rations, i - 1)
  t
}
