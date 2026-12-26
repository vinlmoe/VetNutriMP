# Modules LaTeX, Word et PowerPoint : ils appellent une valeur ou un graphique depuis le document lui-même. Chacun
# écrit une demande (animal, consultation, figure) dans un petit fichier, lance vn_demande() par Rscript et lit
# la réponse.

#' Installer le module LaTeX
#'
#' Rend `\\usepackage{vetnutri}` disponible dans tous vos documents LaTeX. On y écrit ensuite :
#'
#' \preformatted{
#' \\usepackage{vetnutri}
#' ...
#' \\vnanimal{Rex}               % ou \\vnanimal[2025-06-16]{Rex}
#' Rex pèse \\vnvaleur{poids}.
#' \\vnfigure[width=10cm]{poids}
#' \\vntableau{energie}
#' }
#'
#' Compilé avec l'option `-shell-escape`, le document lit la base à chaque compilation. Sans cette
#' option, lancer [vn_actualiser()] dans R avant de compiler.
#'
#' @param dossier Dossier où copier le module ; par défaut votre dossier LaTeX personnel
#'   (`TEXMFHOME`), que LaTeX consulte toujours. Donner le dossier d'un document pour ne l'installer
#'   que là.
#' @return Le dossier, invisible.
#' @examples
#' vn_installer_latex(tempdir())
#' @export
vn_installer_latex <- function(dossier = NULL) {
  if (is.null(dossier)) {
    racine <- if (nzchar(Sys.which("kpsewhich"))) suppressWarnings(system2("kpsewhich", "-var-value=TEXMFHOME", stdout = TRUE, stderr = FALSE))
    if (!length(racine) || !nzchar(racine[1])) {
      stop("Dossier LaTeX personnel introuvable. Donnez le dossier de votre document : vn_installer_latex(\"chemin/du/document\").", call. = FALSE)
    }
    dossier <- file.path(strsplit(racine[1], .Platform$path.sep, fixed = TRUE)[[1]][1], "tex", "latex", "vetnutri")
  }
  copier_module_latex(dossier)
  message("Module LaTeX install\u00e9 dans ", normalizePath(dossier, winslash = "/"), "\n",
          "Dans un document : \\usepackage{vetnutri}, puis \\vnanimal{Nom}, \\vnvaleur{poids}, \\vnfigure{poids}.")
  invisible(dossier)
}

copier_module_latex <- function(dossier) {
  dir.create(dossier, recursive = TRUE, showWarnings = FALSE)
  file.copy(system.file("modules", "vetnutri.sty", package = "vetnutriR", mustWork = TRUE), dossier, overwrite = TRUE)
  # Rscript n'est pas toujours dans le chemin des programmes (Windows) : son adresse complète. « call » : l'interprète de
  # Windows retire le premier et le dernier guillemet d'une commande qui commence par un guillemet.
  r <- paste0(if (.Platform$OS.type == "windows") "call ", "\"", programme_rscript(), "\"")
  ecrire(c("% \u00c9crit par vn_installer_latex() : programme R de cet ordinateur.",
           paste0("\\renewcommand*{\\vn@rscript}{\\detokenize{", r, "}}")), file.path(dossier, "vetnutri.cfg"))
}

programme_rscript <- function(court = TRUE) {
  f <- file.path(R.home("bin"), if (.Platform$OS.type == "windows") "Rscript.exe" else "Rscript")
  if (.Platform$OS.type == "windows") f <- if (court) gsub("\\", "/", utils::shortPathName(f), fixed = TRUE) else normalizePath(f, winslash = "\\")
  f
}

#' Installer le module Word
#'
#' Écrit `VetNutri.bas`, un module de macros à importer une fois dans Word (Windows). Il ajoute quatre
#' macros :
#'
#' * `VetNutri_Inserer` : ouvre une fenêtre où choisir l'animal, la consultation, puis un graphique ou une
#'   valeur, et l'insère à l'endroit du curseur ;
#' * `VetNutri_Actualiser` : relit la base et met à jour toutes les valeurs et figures insérées ;
#' * `VetNutri_ChangerAnimal` : reprend le document pour un autre animal ou une autre consultation ;
#' * `VetNutri_Boutons` : à lancer une fois, met ces trois commandes en boutons dans l'onglet « Compléments ».
#'
#' Un document peut parler de plusieurs animaux ou de plusieurs consultations.
#'
#' Pour l'importer : dans Word, Alt+F11, clic droit sur « Normal », *Importer un fichier*, choisir
#' `VetNutri.bas`. Les macros se lancent par Alt+F8. La fenêtre demande le paquet R `shiny`.
#'
#' Sur Mac, Word n'autorise pas une macro à lancer R : employer un modèle à repères
#' ([vn_remplir_word()]).
#'
#' @param dossier Dossier où écrire le module ; par défaut le dossier de travail.
#' @return Le chemin du fichier, invisible.
#' @examples
#' vn_installer_word(tempdir())
#' @export
vn_installer_word <- function(dossier = ".") {
  fichier <- ecrire_macros("word", file.path(dossier, "VetNutri.bas"))
  message("Module Word : ", normalizePath(fichier, winslash = "/"), "\n",
          "Dans Word : Alt+F11, clic droit sur \u00ab Normal \u00bb, Importer un fichier, choisir VetNutri.bas ; puis Alt+F8, VetNutri_Boutons.")
  invisible(fichier)
}

#' Installer le module PowerPoint
#'
#' Écrit `VetNutriPowerPoint.bas`, un module de macros pour PowerPoint (Windows). Ses commandes sont celles
#' du module Word ([vn_installer_word()]) : `VetNutri_Inserer`, `VetNutri_Actualiser` et
#' `VetNutri_ChangerAnimal`. Une valeur s'écrit à l'endroit du curseur, ou dans un nouveau cadre si aucun
#' texte n'est en cours de modification ; une figure se place au milieu de la diapositive.
#'
#' PowerPoint n'a pas de modèle commun à toutes les présentations, comme « Normal » dans Word : le
#' module s'enregistre en complément. Dans une présentation vide, Alt+F11, *Fichier*, *Importer un
#' fichier*, choisir `VetNutriPowerPoint.bas` ; puis *Enregistrer sous*, type « Complément PowerPoint
#' (*.ppam) » ; enfin *Fichier*, *Options*, *Compléments*, *Gérer : Compléments PowerPoint*, *Ajouter*. Les
#' commandes sont alors dans l'onglet « Compléments » de toutes les présentations.
#'
#' Sur Mac, employer un modèle à repères ([vn_remplir_powerpoint()]).
#'
#' @inheritParams vn_installer_word
#' @return Le chemin du fichier, invisible.
#' @examples
#' vn_installer_powerpoint(tempdir())
#' @export
vn_installer_powerpoint <- function(dossier = ".") {
  fichier <- ecrire_macros("powerpoint", file.path(dossier, "VetNutriPowerPoint.bas"))
  message("Module PowerPoint : ", normalizePath(fichier, winslash = "/"), "\n",
          "Dans une pr\u00e9sentation vide : Alt+F11, Fichier, Importer un fichier ; enregistrer en compl\u00e9ment .ppam ;\n",
          "puis Fichier, Options, Compl\u00e9ments, G\u00e9rer : Compl\u00e9ments PowerPoint, Ajouter (d\u00e9tails : ?vn_installer_powerpoint).")
  invisible(fichier)
}

# Module de macros : la partie commune (échange avec R), puis celle du programme.
ecrire_macros <- function(module, fichier) {
  if (!requireNamespace("shiny", quietly = TRUE)) message("La fen\u00eatre de choix demande le paquet shiny : install.packages(\"shiny\")")
  lire <- function(nom) readLines(system.file("modules", paste0(nom, ".bas"), package = "vetnutriR", mustWork = TRUE), encoding = "UTF-8", warn = FALSE)
  propre <- lire(module)
  description <- seq_len(match("", propre) - 1)
  t <- lire("commun")
  t <- append(t, propre[description], match("@DESCRIPTION@", t))
  t <- c(t[t != "@DESCRIPTION@"], propre[-description])
  t <- gsub("@MODULE@", module, sub("@RSCRIPT@", programme_rscript(FALSE), t, fixed = TRUE), fixed = TRUE)
  dir.create(dirname(fichier), recursive = TRUE, showWarnings = FALSE)
  # L'éditeur de macros lit l'alphabet de Windows, avec ses fins de ligne
  con <- file(fichier, "wb")
  on.exit(close(con))
  writeLines(iconv(t, "UTF-8", "CP1252"), con, sep = "\r\n", useBytes = TRUE)
  fichier
}

#' Relire la base pour un document LaTeX
#'
#' Lit, pour chaque `\\vnanimal` du document, l'animal dans la base et prépare ses valeurs, tableaux et
#' figures. Inutile si le document est compilé avec `-shell-escape`.
#'
#' @param fichier Document `.tex`, ou plusieurs (chapitres). Le dossier `vetnutri` est écrit à côté du
#'   premier.
#' @param compiler `TRUE` : compile aussi le premier document en PDF.
#' @return Les dossiers préparés, invisibles.
#' @examples
#' f <- file.path(tempdir(), "essai.tex")
#' writeLines(c("\\\\documentclass{article}", "\\\\usepackage{vetnutri}", "\\\\begin{document}",
#'   "\\\\vnbase{exemple}\\\\vnanimal{Rex} Poids : \\\\vnvaleur{poids}", "\\\\end{document}"), f)
#' vn_actualiser(f)
#' @export
vn_actualiser <- function(fichier, compiler = FALSE) {
  t <- unlist(lapply(fichier, readLines, encoding = "UTF-8", warn = FALSE))
  t <- paste(sub("(^|[^\\\\])%.*$", "\\1", t), collapse = "\n")
  # Dans l'ordre du document : une base vaut pour les animaux qui la suivent
  m <- regmatches(t, gregexpr("\\\\vn(base|dossier|animal|figure|tableau)\\s*(\\[[^]]*\\])?\\s*\\{[^}]*\\}", t, perl = TRUE))[[1]]
  m <- m[!grepl("#", m, fixed = TRUE)]
  groupes <- grepl("\\{groupes\\.[^}]*\\}$", m, ignore.case = TRUE)
  if (!any(startsWith(m, "\\vnanimal") | groupes)) stop("Aucun \\vnanimal{\u2026} dans ce document.", call. = FALSE)
  racine <- dirname(fichier[1])
  base <- ""
  dossiers <- character()
  demande <- NULL
  for (appel in m) {
    accolades <- sub(".*\\{([^}]*)\\}$", "\\1", appel)
    if (startsWith(appel, "\\vnbase")) { base <- accolades; next }
    if (startsWith(appel, "\\vndossier")) { demande <- NULL; next }
    if (grepl("^\\\\vn(figure|tableau)", appel) && est_groupes(accolades)) {
      # Comparaison de rations : elle ne dépend pas de l'animal en cours
      groupes_latex(c(list(base = base), stats::setNames(list(accolades), sub("^\\\\vn(figure|tableau).*$", "\\1", appel))), file.path(racine, "vetnutri"))
      next
    }
    if (startsWith(appel, "\\vntableau")) next
    if (startsWith(appel, "\\vnfigure")) {
      # Figure à la demande de l'animal en cours
      if (!is.null(demande)) lire_pour_latex(c(demande, figure = accolades), file.path(racine, "vetnutri"))
      next
    }
    date <- if (grepl("[", appel, fixed = TRUE)) sub("^[^[]*\\[([^]]*)\\].*$", "\\1", appel) else ""
    demande <- list(animal = accolades, consultation = date, base = base)
    dossiers <- c(dossiers, lire_pour_latex(demande, file.path(racine, "vetnutri")))
  }
  if (!nzchar(Sys.which("kpsewhich")) || !length(suppressWarnings(system2("kpsewhich", "vetnutri.sty", stdout = TRUE, stderr = FALSE)))) {
    if (!file.exists(file.path(racine, "vetnutri.sty"))) copier_module_latex(racine)
  }
  if (compiler) compiler_latex(racine, basename(fichier[1]))
  invisible(dossiers)
}

#' Répondre à un module LaTeX, Word ou PowerPoint
#'
#' Appelée par les modules eux-mêmes, par `Rscript`. Lit la demande, prépare les valeurs et les figures
#' de l'animal, et écrit la réponse à côté.
#'
#' @param fichier Fichier de demande écrit par le module.
#' @return `TRUE` si la demande a reçu sa réponse, invisible.
#' @keywords internal
#' @export
vn_demande <- function(fichier = "vetnutri-demande.txt") {
  racine <- dirname(fichier)
  # Compilation avec -output-directory : LaTeX écrit la demande dans ce dossier-là (que seuls les LaTeX récents nomment)
  if (!file.exists(fichier)) fichier <- c(Sys.glob(file.path(c(Sys.getenv("TEXMF_OUTPUT_DIRECTORY"), file.path(racine, "*")), basename(fichier))), fichier)[1]
  octets <- readBin(fichier, "raw", file.size(fichier))
  # Word écrit en UTF-16 (deux octets de repère en tête), LaTeX en UTF-8
  t <- if (length(octets) > 1 && octets[1] == as.raw(0xff) && octets[2] == as.raw(0xfe)) iconv(list(octets[-(1:2)]), "UTF-16LE", "UTF-8")
       else { x <- rawToChar(octets); Encoding(x) <- "UTF-8"; x }
  lignes <- grep("=", strsplit(t, "\r?\n")[[1]], fixed = TRUE, value = TRUE)
  demande <- as.list(stats::setNames(gsub("^ +| +$", "", sub("^[^=]*=", "", lignes)), sub("=.*$", "", lignes)))
  office <- isTRUE(demande$module %in% c("word", "powerpoint"))
  repondre <- if (office) repondre_office else lire_pour_latex
  dossier <- if (office) dirname(fichier) else file.path(racine, "vetnutri")
  if (!office) unlink(fichier)
  invisible(tryCatch({
    repondre(demande, dossier)
    TRUE
  }, error = function(e) {
    m <- gsub("\\s+", " ", conditionMessage(e))
    if (office) ecrire_utf16(c("ERREUR", m), file.path(dossier, "reponse.txt"))
    else {
      dir.create(dossier, showWarnings = FALSE)
      ecrire(paste0("\\vnerreur{", gsub("[{}%#\\\\]", " ", m), "}"), file.path(dossier, "erreur.tex"))
    }
    FALSE
  }))
}

# Ferme la base d'une demande et rend à l'utilisateur celle qu'il avait ouverte.
rendre_base <- function(base, precedente) {
  vn_fermer(base)
  .etat$base <- precedente
}

base_demandee <- function(nom) {
  if (is.null(nom) || !nzchar(nom)) vn_ouvrir() else if (nom == "exemple") vn_exemple() else vn_ouvrir(nom)
}

dossier_demande <- function(demande, base) {
  vn_dossier(demande$animal, if (!is.null(demande$consultation) && nzchar(demande$consultation)) demande$consultation, base = base)
}

lire_pour_latex <- function(demande, dossier) {
  if (est_groupes(demande$figure) || est_groupes(demande$tableau)) return(groupes_latex(demande, dossier))
  sortie <- lire_animal(demande, dossier)
  figure <- demande$figure
  if (length(figure) && nzchar(figure) && !file.exists(file.path(sortie, "figures", paste0(figure, ".pdf")))) {
    precedente <- .etat$base
    b <- base_demandee(demande$base)
    on.exit(rendre_base(b, precedente))
    figures_latex(dossier_demande(demande, b), sortie, figure)
  }
  invisible(sortie)
}

# Figure ou tableau d'une comparaison enregistrée, refait si la base ou la comparaison a changé.
groupes_latex <- function(demande, dossier) {
  genre <- if (est_groupes(demande$figure)) "figure" else "tableau"
  nom <- demande[[genre]]
  sortie <- file.path(dossier, if (genre == "figure") "figures" else "tableaux", paste0(nom, if (genre == "figure") ".pdf" else ".tex"))
  dir.create(dirname(sortie), recursive = TRUE, showWarnings = FALSE)
  unlink(file.path(dossier, "erreur.tex"))
  base <- if (length(demande$base)) demande$base else ""
  empreinte <- c(empreinte_base(base), format(file.mtime(fichier_comparaisons()), "%Y-%m-%d %H:%M:%OS3"))
  temoin <- paste0(sortie, ".txt")
  if (file.exists(sortie) && file.exists(temoin) && identical(readLines(temoin, encoding = "UTF-8", warn = FALSE), empreinte)) return(invisible(dossier))
  precedente <- .etat$base
  b <- base_demandee(base)
  on.exit(rendre_base(b, precedente))
  if (genre == "figure") figures_latex(NULL, dossier, nom, b) else {
    t <- vn_tableau(NULL, nom, base = b)
    ecrire(if (is.null(t)) "---" else vn_latex(t), sortie)
  }
  ecrire(empreinte, temoin)
  invisible(dossier)
}

# Prépare un sous-dossier par consultation et l'associe aux mots du document dans index.tex.
lire_animal <- function(demande, dossier) {
  dir.create(dossier, recursive = TRUE, showWarnings = FALSE)
  unlink(file.path(dossier, "erreur.tex"))
  base <- if (length(demande$base)) demande$base else ""
  index <- file.path(dossier, "index.tex")
  lignes <- if (file.exists(index)) readLines(index, encoding = "UTF-8", warn = FALSE) else character()
  cle <- paste0("\\vnassocier{", demande$animal, "}{", demande$consultation, "}{")
  connu <- lignes[startsWith(lignes, cle)]
  # Rien n'a changé dans la base depuis la dernière lecture : ne rien refaire (latexmk compile plusieurs fois)
  empreinte <- empreinte_base(base)
  if (length(connu)) {
    nom <- sub("\\}$", "", substring(connu[1], nchar(cle) + 1))
    temoin <- file.path(dossier, nom, "empreinte.txt")
    if (file.exists(temoin) && identical(readLines(temoin, encoding = "UTF-8", warn = FALSE), empreinte)) return(invisible(file.path(dossier, nom)))
  }
  precedente <- .etat$base
  b <- base_demandee(base)
  on.exit(rendre_base(b, precedente))
  d <- dossier_demande(demande, b)
  nom <- paste(c(gsub("^-+|-+$", "", gsub("[^a-z0-9]+", "-", normaliser(d$animal$nom))), if (!is.na(d$consultation$date)) format(d$consultation$date)), collapse = "-")
  # Deux animaux du même nom vus le même jour : dossiers séparés par l'identifiant
  temoin <- file.path(dossier, nom, "consultation.txt")
  if (file.exists(temoin) && !identical(readLines(temoin, warn = FALSE), d$consultation$id)) nom <- paste0(nom, "-", substr(gsub("[^A-Za-z0-9]", "", d$consultation$id), 1, 8))
  sortie <- file.path(dossier, nom)
  preparer_latex(d, sortie, "jour")
  ecrire(d$consultation$id, file.path(sortie, "consultation.txt"))
  ecrire(empreinte, file.path(sortie, "empreinte.txt"))
  ecrire(c(lignes[!startsWith(lignes, cle)], paste0(cle, nom, "}")), index)
  invisible(sortie)
}

# Ce qui, en changeant, oblige à relire : la base, le paquet, le jour (valeur « aujourdhui »).
empreinte_base <- function(base) {
  chemin <- if (base == "exemple") extdata("exemple", "base.sql") else if (nzchar(base) && file.exists(base)) base else {
    b <- vn_bases()
    i <- if (nzchar(base)) which(normaliser(b$nom) == normaliser(base)) else which(b$courante)
    if (length(i)) b$fichier[i[1]] else ""
  }
  infos <- file.info(paste0(chemin, c("", "-wal")))
  infos <- infos[!is.na(infos$size) & infos$size > 0, ]
  c(chemin, paste(infos$size, format(infos$mtime, "%Y-%m-%d %H:%M:%OS3")), as.character(utils::packageVersion("vetnutriR")), format(Sys.Date()))
}

figure_vide <- function() {
  taille(ggplot2::ggplot() + ggplot2::annotate("text", x = 0, y = 0, label = "Pas de donn\u00e9es pour cette figure", colour = ENCRE_2, size = 4) + ggplot2::theme_void(), 16, 3)
}
