# Modules LaTeX et Word : ils appellent une valeur ou un graphique depuis le document lui-même. Chacun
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
  if (!requireNamespace("shiny", quietly = TRUE)) message("La fen\u00eatre de choix demande le paquet shiny : install.packages(\"shiny\")")
  t <- readLines(system.file("modules", "VetNutri.bas", package = "vetnutriR", mustWork = TRUE), encoding = "UTF-8", warn = FALSE)
  t <- sub("@RSCRIPT@", programme_rscript(FALSE), t, fixed = TRUE)
  dir.create(dossier, recursive = TRUE, showWarnings = FALSE)
  fichier <- file.path(dossier, "VetNutri.bas")
  # L'éditeur de macros lit l'alphabet de Windows, avec ses fins de ligne
  con <- file(fichier, "wb")
  writeLines(iconv(t, "UTF-8", "CP1252"), con, sep = "\r\n", useBytes = TRUE)
  close(con)
  message("Module Word : ", normalizePath(fichier, winslash = "/"), "\n",
          "Dans Word : Alt+F11, clic droit sur \u00ab Normal \u00bb, Importer un fichier, choisir VetNutri.bas ; puis Alt+F8, VetNutri_Boutons.")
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
  m <- regmatches(t, gregexpr("\\\\vn(base|dossier|animal|figure)\\s*(\\[[^]]*\\])?\\s*\\{[^}]*\\}", t, perl = TRUE))[[1]]
  m <- m[!grepl("#", m, fixed = TRUE)]
  if (!any(startsWith(m, "\\vnanimal"))) stop("Aucun \\vnanimal{\u2026} dans ce document.", call. = FALSE)
  racine <- dirname(fichier[1])
  base <- ""
  dossiers <- character()
  demande <- NULL
  for (appel in m) {
    accolades <- sub(".*\\{([^}]*)\\}$", "\\1", appel)
    if (startsWith(appel, "\\vnbase")) { base <- accolades; next }
    if (startsWith(appel, "\\vndossier")) { demande <- NULL; next }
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

#' Répondre à un module LaTeX ou Word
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
  word <- identical(demande$module, "word")
  repondre <- if (word) repondre_word else lire_pour_latex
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

# --- Word ---
# La demande (UTF-16) : `action` (« choisir », « animal » ou « actualiser »), les dossiers du document
# (`dossier=code, animal, consultation, libellé`), celui du dernier choix (`courant`) et ce qui y est inséré
# (`element=code, valeur ou figure, nom`), colonnes séparées par des tabulations.
# La réponse : « OK », « ANNULE » ou « ERREUR » suivi du message, puis une ligne par dossier, valeur ou figure à écrire.

repondre_word <- function(demande, dossier) {
  nettoyer_anciens(dossier)
  precedente <- .etat$base
  b <- base_demandee(demande$base)
  on.exit(rendre_base(b, precedente))
  documents <- champs(demande, "dossier", c("code", "animal", "consultation", "libelle"))
  elements <- champs(demande, "element", c("code", "genre", "nom"))
  lignes <- switch(demande$action,
    choisir = word_choisir(demande, documents, b, dossier),
    animal = {
      if (!nrow(documents)) stop("Ce document ne contient encore rien de VetNutri.", call. = FALSE)
      i <- match(ou_vide(c(demande$courant, NA)[1]), documents$code, 1L)
      liste <- stats::setNames(documents$code, documents$libelle)
      r <- fenetre("animal", documents$animal[i], documents$consultation[i], b, liste[c(i, seq_along(liste)[-i])], ouverte = temoin_ouverture(dossier))
      if (!is.null(r)) {
        k <- if (length(r$remplace)) match(r$remplace, documents$code) else i
        documents$animal[k] <- r$animal_id
        documents$consultation[k] <- r$consultation_id
        c(ligne_word("courant", documents$code[k]), word_actualiser(documents, elements, b, dossier))
      }
    },
    actualiser = word_actualiser(documents, elements, b, dossier),
    stop("Demande inconnue : refaites vn_installer_word().", call. = FALSE)
  )
  ecrire_utf16(if (is.null(lignes)) "ANNULE" else c("OK", lignes), file.path(dossier, "reponse.txt"))
}

champs <- function(demande, nom, colonnes) {
  t <- lapply(strsplit(as.character(unlist(demande[names(demande) == nom])), "\t", fixed = TRUE), function(x) ou_vide(x[seq_along(colonnes)]))
  as.data.frame(matrix(as.character(unlist(t)), ncol = length(colonnes), byrow = TRUE, dimnames = list(NULL, colonnes)))
}

# Une ligne de la réponse : ni tabulation ni saut de ligne dans un texte (saut de ligne de Word : \v).
ligne_word <- function(...) paste(vapply(list(...), function(x) gsub("\t", " ", gsub("\r?\n", "\v", ou_vide(as.character(x)))), ""), collapse = "\t")

libelle_dossier <- function(d, derniere) {
  paste0(if (is.na(d$animal$nom)) "Sans nom" else d$animal$nom, ", ", if (derniere) "derni\u00e8re consultation, ", date_courte(d$consultation$date))
}

# Module Word : dit au module que la fenêtre est affichée, pour qu'il la mette devant.
temoin_ouverture <- function(dossier) function() ecrire("oui", file.path(dossier, "ouverte.txt"))

word_choisir <- function(demande, documents, base, dossier) {
  i <- match(ou_vide(c(demande$courant, NA)[1]), documents$code)
  c <- fenetre("word", if (!is.na(i)) documents$animal[i], if (!is.na(i)) documents$consultation[i], base, ouverte = temoin_ouverture(dossier))
  if (is.null(c)) return(NULL)
  d <- suppressMessages(vn_dossier(c$animal_id, if (nzchar(c$consultation_id)) c$consultation_id, base = base))
  # Un code par animal et consultation du document, tiré au hasard : une valeur copiée dans un autre document n'y est pas reconnue
  k <- which(documents$animal == c$animal_id & documents$consultation == c$consultation_id)
  code <- if (length(k)) documents$code[k[1]] else { repeat { code <- mot_au_hasard(4); if (!code %in% documents$code) break }; code }
  c(ligne_word("courant", code), ligne_word("dossier", code, c$animal_id, c$consultation_id, libelle_dossier(d, !nzchar(c$consultation_id))),
    if (c$genre == "valeur") ligne_word("valeur", code, c$nom, c$description, c$texte)
    else ligne_word("figure", code, c$nom, c$description, image_word(vn_figure(d, c$nom), dossier, 1), format(c$largeur)))
}

# Valeurs et figures du document, relues dans la base.
word_actualiser <- function(documents, elements, base, dossier) {
  lignes <- character()
  elements <- unique(elements)
  images <- 0
  for (code in unique(elements$code)) {
    e <- elements[elements$code == code, ]
    k <- match(code, documents$code)
    if (is.na(k)) { lignes <- c(lignes, vapply(e$nom, function(n) ligne_word("inconnu", code, n), "")); next }
    derniere <- !nzchar(documents$consultation[k])
    d <- tryCatch(suppressMessages(vn_dossier(documents$animal[k], if (!derniere) documents$consultation[k], base = base)), error = function(e) NULL)
    if (is.null(d)) { lignes <- c(lignes, ligne_word("perdu", code, documents$libelle[k])); next }
    lignes <- c(lignes, ligne_word("dossier", code, documents$animal[k], documents$consultation[k], libelle_dossier(d, derniere)))
    v <- vn_valeurs(d)
    for (j in seq_len(nrow(e))) {
      if (e$genre[j] == "valeur") {
        i <- rang_cle(v, e$nom[j])
        texte <- if (is.na(i)) NA else v$texte[i]
        lignes <- c(lignes, ligne_word("valeur", code, e$nom[j], if (!is.na(i)) v$description[i] else e$nom[j], if (is.na(texte)) "\u2014" else texte))
        if (is.na(texte)) lignes <- c(lignes, ligne_word("absent", code, if (is.na(i)) e$nom[j] else v$description[i]))
      } else {
        g <- tryCatch(vn_figure(d, e$nom[j]), error = function(e) NULL)
        images <- images + 1
        description <- description_figure(e$nom[j], d, g)
        lignes <- c(lignes, ligne_word("figure", code, e$nom[j], description, image_word(g, dossier, images), ""))
        if (is.null(g)) lignes <- c(lignes, ligne_word("absent", code, description))
      }
    }
  }
  unname(lignes)
}

image_word <- function(g, dossier, n) {
  nom <- paste0("figure", n, ".png")
  ecrire_figure(if (is.null(g)) figure_vide() else g, file.path(dossier, nom))
  nom
}

# « Énergie apportée, Rex », « Apports face aux seuils, Rex » : texte de remplacement de l'image.
description_figure <- function(nom, d, g) {
  type <- sub("\\..*$", "", sub("^ration[0-9]+\\.", "", nom))
  if (type == "evolution" && !is.null(g)) return(g$labels$title)
  paste0(c(names(TYPES_FIGURES)[TYPES_FIGURES == type], nom)[1], ", ", d$animal$nom)
}

# Un dossier d'échange par action, retiré par le module ; ceux qu'une action abandonnée a laissés contiennent des données.
nettoyer_anciens <- function(dossier) {
  voisins <- list.files(dirname(normalizePath(dossier)), "^vetnutri-[0-9]{14}$", full.names = TRUE)
  voisins <- voisins[normalizePath(voisins) != normalizePath(dossier) & difftime(Sys.time(), file.mtime(voisins), units = "hours") > 12]
  unlink(voisins, recursive = TRUE)
}

figure_vide <- function() {
  taille(ggplot2::ggplot() + ggplot2::annotate("text", x = 0, y = 0, label = "Pas de donn\u00e9es pour cette figure", colour = ENCRE_2, size = 4) + ggplot2::theme_void(), 16, 3)
}

ecrire_utf16 <- function(lignes, fichier) {
  con <- file(fichier, "wb")
  on.exit(close(con))
  writeBin(c(as.raw(c(0xff, 0xfe)), iconv(paste0(paste(enc2utf8(lignes), collapse = "\r\n"), "\r\n"), "UTF-8", "UTF-16LE", toRaw = TRUE)[[1]]), con)
}
