# Modules LaTeX et Word : ils appellent une valeur ou un graphique depuis le document lui-même. Chacun
# écrit une demande (animal, consultation) dans un petit fichier, lance vn_demande() par Rscript et lit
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
#' * `VetNutri_ChoisirAnimal` : l'animal et la consultation dont parle le document ;
#' * `VetNutri_InsererValeur` : insère une valeur (poids, besoin, protéines…) à l'endroit du curseur ;
#' * `VetNutri_InsererGraphique` : insère une figure ;
#' * `VetNutri_Actualiser` : relit la base et met à jour toutes les valeurs et figures insérées.
#'
#' Pour l'importer : dans Word, Alt+F11, clic droit sur « Normal », *Importer un fichier*, choisir
#' `VetNutri.bas`. Les macros se lancent par Alt+F8, ou par un bouton du ruban.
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
  t <- readLines(system.file("modules", "VetNutri.bas", package = "vetnutriR", mustWork = TRUE), encoding = "UTF-8", warn = FALSE)
  t <- sub("@RSCRIPT@", programme_rscript(FALSE), t, fixed = TRUE)
  dir.create(dossier, recursive = TRUE, showWarnings = FALSE)
  fichier <- file.path(dossier, "VetNutri.bas")
  # L'éditeur de macros lit l'alphabet de Windows, avec ses fins de ligne
  con <- file(fichier, "wb")
  writeLines(iconv(t, "UTF-8", "CP1252"), con, sep = "\r\n", useBytes = TRUE)
  close(con)
  message("Module Word : ", normalizePath(fichier, winslash = "/"), "\n",
          "Dans Word : Alt+F11, clic droit sur \u00ab Normal \u00bb, Importer un fichier, choisir VetNutri.bas ; puis Alt+F8 pour lancer une macro.")
  invisible(fichier)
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
  m <- regmatches(t, gregexpr("\\\\vnbase\\s*\\{[^}]*\\}|\\\\vnanimal\\s*(\\[[^]]*\\])?\\s*\\{[^}]*\\}", t, perl = TRUE))[[1]]
  m <- m[!grepl("#", m, fixed = TRUE)]
  if (!any(startsWith(m, "\\vnanimal"))) stop("Aucun \\vnanimal{\u2026} dans ce document.", call. = FALSE)
  racine <- dirname(fichier[1])
  base <- ""
  dossiers <- character()
  for (appel in m) {
    accolades <- sub(".*\\{([^}]*)\\}$", "\\1", appel)
    if (startsWith(appel, "\\vnbase")) { base <- accolades; next }
    date <- if (grepl("[", appel, fixed = TRUE)) sub("^[^[]*\\[([^]]*)\\].*$", "\\1", appel) else ""
    dossiers <- c(dossiers, lire_pour_latex(list(animal = accolades, consultation = date, base = base), file.path(racine, "vetnutri")))
  }
  if (!nzchar(Sys.which("kpsewhich")) || !length(suppressWarnings(system2("kpsewhich", "vetnutri.sty", stdout = TRUE, stderr = FALSE)))) {
    if (!file.exists(file.path(racine, "vetnutri.sty"))) copier_module_latex(racine)
  }
  if (compiler) compiler_latex(racine, basename(fichier[1]))
  invisible(dossiers)
}

#' Répondre à un module LaTeX ou Word
#'
#' Appelée par les modules eux-mêmes, par `Rscript`. Lit la demande, prépare les valeurs et les figures
#' de l'animal, et écrit la réponse à côté.
#'
#' @param fichier Fichier de demande écrit par le module.
#' @return `TRUE` si l'animal a été lu, invisible.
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
  demande <- as.list(stats::setNames(trimws(sub("^[^=]*=", "", lignes)), sub("=.*$", "", lignes)))
  word <- identical(demande$module, "word")
  repondre <- if (word) lire_pour_word else lire_pour_latex
  dossier <- if (word) dirname(fichier) else file.path(racine, "vetnutri")
  if (!word) unlink(fichier)
  invisible(tryCatch({
    repondre(demande, dossier)
    TRUE
  }, error = function(e) {
    m <- gsub("\\s+", " ", conditionMessage(e))
    if (word) ecrire_utf16(c("ERREUR", m), file.path(dossier, "reponse.txt"))
    else {
      dir.create(dossier, showWarnings = FALSE)
      ecrire(paste0("\\vnerreur{", gsub("[{}%#\\\\]", " ", m), "}"), file.path(dossier, "erreur.tex"))
    }
    FALSE
  }))
}

base_demandee <- function(nom) {
  if (is.null(nom) || !nzchar(nom)) vn_ouvrir() else if (nom == "exemple") vn_exemple() else vn_ouvrir(nom)
}

dossier_demande <- function(demande, base) {
  vn_dossier(demande$animal, if (!is.null(demande$consultation) && nzchar(demande$consultation)) demande$consultation, base = base)
}

# Prépare un sous-dossier par consultation et l'associe aux mots du document dans index.tex.
lire_pour_latex <- function(demande, dossier) {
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
  on.exit({ vn_fermer(b); .etat$base <- precedente })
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

lire_pour_word <- function(demande, dossier) {
  precedente <- .etat$base
  b <- base_demandee(demande$base)
  on.exit({ vn_fermer(b); .etat$base <- precedente })
  d <- dossier_demande(demande, b)
  v <- vn_valeurs(d)
  # Une ligne par valeur : tabulations et sauts de ligne de la saisie deviennent des sauts de ligne de Word
  propre <- function(x) gsub("\t", " ", gsub("\r?\n", "\v", x))
  texte <- ifelse(is.na(v$texte), "\u2014", v$texte)
  ecrire_utf16(paste(v$cle, v$description, propre(texte), normaliser(paste(v$cle, v$description)), sep = "\t"), file.path(dossier, "valeurs.txt"))
  images <- file.path(dossier, "figures")
  unlink(images, recursive = TRUE)
  dir.create(images)
  noms <- c(FIGURES, if (nrow(d$rations) > 1) unlist(lapply(seq_len(nrow(d$rations)), function(i) paste0("ration", i, c(".couverture", ".contributions")))))
  titres <- vapply(noms, function(n) {
    g <- vn_figure(d, n)
    if (is.null(g)) g <- figure_vide()
    ecrire_figure(g, file.path(images, paste0(n, ".png")))
    paste(c(TITRES_FIGURES[[sub("^.*\\.", "", n)]], if (grepl("^ration", n)) paste0("(", d$rations$nom[as.integer(sub("^ration([0-9]+).*", "\\1", n))], ")")), collapse = " ")
  }, "")
  ecrire_figure(figure_vide(), file.path(images, "absente.png"))
  ecrire_utf16(paste(noms, titres, "", normaliser(paste(noms, titres)), sep = "\t"), file.path(dossier, "figures.txt"))
  ecrire_utf16(c("OK", paste0(d$animal$nom, ", consultation du ", date_courte(d$consultation$date))), file.path(dossier, "reponse.txt"))
}

TITRES_FIGURES <- list(poids = "Suivi du poids", couverture = "Apports face aux seuils", energie = "\u00c9nergie des rations",
                       origine = "Origine de l'\u00e9nergie", contributions = "Part de chaque aliment")

figure_vide <- function() {
  taille(ggplot2::ggplot() + ggplot2::annotate("text", x = 0, y = 0, label = "Pas de donn\u00e9es pour cette figure", colour = ENCRE_2, size = 4) + ggplot2::theme_void(), 16, 3)
}

ecrire_utf16 <- function(lignes, fichier) {
  con <- file(fichier, "wb")
  on.exit(close(con))
  writeBin(c(as.raw(c(0xff, 0xfe)), iconv(paste0(paste(enc2utf8(lignes), collapse = "\r\n"), "\r\n"), "UTF-8", "UTF-16LE", toRaw = TRUE)[[1]]), con)
}
