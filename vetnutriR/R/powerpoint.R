# Présentations PowerPoint : un modèle (.pptx) contient les mêmes repères « {{poids}} » qu'un modèle Word.

#' Modèle PowerPoint à repères
#'
#' Écrit une présentation de quelques diapositives qui contient des repères `{{…}}`. La mettre à son goût
#' dans PowerPoint (thème, logo, ordre des diapositives), l'enregistrer, puis la remplir pour chaque animal
#' avec [vn_remplir_powerpoint()]. N'importe quelle présentation peut servir de modèle : il suffit d'y
#' taper des repères.
#'
#' @param fichier Fichier `.pptx` à écrire. Un fichier existant n'est jamais remplacé.
#' @return Le chemin du fichier, invisible.
#' @examples
#' if (requireNamespace("officer", quietly = TRUE)) {
#'   vn_modele_powerpoint(tempfile(fileext = ".pptx"))
#' }
#' @export
vn_modele_powerpoint <- function(fichier) {
  exiger("officer", "xml2")
  fichier <- extension(fichier, "pptx")
  if (file.exists(fichier)) stop("Ce fichier existe d\u00e9j\u00e0 : ", fichier, call. = FALSE)
  d <- presentation_vierge()
  zone <- function(d, texte, haut = 1.5, hauteur = 5.4, gauche = 0.6, largeur = 12.1) {
    officer::ph_with(d, texte, officer::ph_location(left = gauche, top = haut, width = largeur, height = hauteur))
  }
  page <- function(d, titre) officer::ph_with(officer::add_slide(d, "Title Only", "Office Theme"), titre, officer::ph_location_type("title"))
  d <- officer::add_slide(d, "Title Slide", "Office Theme")
  d <- officer::ph_with(d, "{{animal}}", officer::ph_location_type("ctrTitle"))
  d <- officer::ph_with(d, "Consultation du {{date}}", officer::ph_location_type("subTitle"))
  d <- zone(page(d, "Consultation"), "{{tableau:animal}}")
  d <- zone(page(d, "Suivi du poids"), "{{figure:poids}}")
  d <- page(d, "\u00c9nergie : {{couverture}} du besoin")
  d <- zone(d, "Besoin : {{besoin}} par jour pour un poids de {{poids_calcul}}. Ration \u00ab\u00a0{{ration}}\u00a0\u00bb : {{energie}} par jour.", hauteur = 1)
  d <- zone(d, "{{figure:energie}}", haut = 2.7, hauteur = 4.2)
  d <- zone(page(d, "Ration \u00ab\u00a0{{ration}}\u00a0\u00bb"), "{{tableau:aliments}}")
  d <- zone(page(d, "Apports face aux seuils"), "{{figure:couverture.PROTEINE+LIPIDE+CELLULOSE+CAL+PHOS+MG+NA+K+CU+ZN+O6+O3}}", haut = 1.3, hauteur = 6)
  d <- zone(page(d, "Apports hors des seuils"), "{{tableau:ecarts}}", haut = 1.4, hauteur = 5.7)
  ecrire_pptx(d, fichier)
}

# Modèle vierge d'officer, élargi au format 16:9 (33,87 cm).
presentation_vierge <- function() {
  dossier <- tempfile("vn-pptx-")
  on.exit(unlink(c(dossier, paste0(dossier, ".pptx")), recursive = TRUE))
  utils::unzip(system.file("template", "template.pptx", package = "officer", mustWork = TRUE), exdir = dossier)
  presentation <- file.path(dossier, "ppt", "presentation.xml")
  x <- xml2::read_xml(presentation)
  taille <- xml2::xml_find_first(x, "//p:sldSz")
  rapport <- 12192000 / as.numeric(xml2::xml_attr(taille, "cx"))
  xml2::xml_set_attrs(taille, c(cx = "12192000", cy = "6858000"))
  xml2::write_xml(x, presentation)
  for (f in list.files(file.path(dossier, "ppt", c("slideLayouts", "slideMasters")), "\\.xml$", full.names = TRUE)) {
    x <- xml2::read_xml(f)
    for (n in xml2::xml_find_all(x, "//a:off[@x] | //a:ext[@cx]")) {
      nom <- if (xml2::xml_name(n) == "off") "x" else "cx"
      xml2::xml_set_attr(n, nom, format(round(as.numeric(xml2::xml_attr(n, nom)) * rapport), scientific = FALSE))
    }
    xml2::write_xml(x, f)
  }
  officer::read_pptx(officer::pack_folder(dossier, paste0(dossier, ".pptx")))
}

#' Remplir un modèle PowerPoint
#'
#' Remplace les repères d'une présentation, les mêmes que dans un modèle Word ([vn_remplir_word()]) :
#'
#' * `{{poids}}`, `{{besoin}}`, `{{PROTEINE}}`… dans n'importe quel texte, avec la mise en forme du repère ;
#' * `{{figure:couverture}}`, seul dans sa zone de texte : la figure prend la place de la zone, sans être
#'   déformée ; `{{figure:poids 12cm}}` en fixe la largeur ;
#' * `{{tableau:apports}}`, seul dans sa zone de texte : la taille du texte s'adapte à la diapositive.
#'
#' Un repère inconnu reste dans la présentation et un avertissement le nomme. Le modèle n'est jamais
#' modifié.
#'
#' @inheritParams vn_remplir_word
#' @param modele Modèle `.pptx` (voir [vn_modele_powerpoint()]).
#' @param fichier Présentation `.pptx` à écrire ; une présentation déjà remplie est remplacée.
#' @return Le chemin de la présentation, invisible.
#' @examples
#' if (requireNamespace("flextable", quietly = TRUE) && requireNamespace("xml2", quietly = TRUE)) {
#'   vn_exemple()
#'   modele <- vn_modele_powerpoint(tempfile(fileext = ".pptx"))
#'   vn_remplir_powerpoint(modele, "Rex", tempfile(fileext = ".pptx"))
#' }
#' @export
vn_remplir_powerpoint <- function(modele, dossier, fichier, absent = "\u2014", expression = c("jour", "kg", "kg_metabolique", "1000kcal"), ...) {
  exiger("officer", "flextable", "xml2")
  expression <- match.arg(expression)
  if (!file.exists(modele)) stop("Mod\u00e8le introuvable : ", modele, call. = FALSE)
  fichier <- extension(fichier, "pptx")
  if (file.exists(fichier) && normalizePath(fichier) == normalizePath(modele)) stop("La pr\u00e9sentation \u00e0 \u00e9crire est le mod\u00e8le lui-m\u00eame : donnez un autre nom.", call. = FALSE)
  d <- en_dossier(dossier, ...)
  doc <- officer::read_pptx(modele)
  images <- tempfile("vn-images-")
  dir.create(images)
  on.exit(unlink(images, recursive = TRUE))
  contexte <- nouveau_contexte(d, absent, expression, images)
  contexte$police <- police_presentation(doc)
  for (i in seq_len(length(doc))) doc <- remplir_diapositive(officer::on_slide(doc, i), i, contexte)
  dire_problemes(contexte)
  ecrire_pptx(doc, fichier)
}

remplir_diapositive <- function(doc, i, contexte) {
  xml <- doc$slide$get_slide(i)$get()
  blocs <- list()
  for (p in xml2::xml_find_all(xml, "//a:p[contains(., '{')]")) {
    t <- as.list(xml2::xml_find_all(p, ".//a:t"))
    if (!length(t)) next
    textes <- vapply(t, xml2::xml_text, "")
    entier <- paste(textes, collapse = "")
    m <- gregexpr(REPERE, entier)[[1]]
    if (m[1] < 0) next
    reperes <- regmatches(entier, list(m))[[1]]
    if (length(reperes) == 1 && trimws(entier) == reperes && est_bloc(reperes)) {
      forme <- xml2::xml_find_first(p, "ancestor::p:sp[1][parent::p:spTree]")
      seul <- !inherits(forme, "xml_missing") && trimws(paste(xml2::xml_text(xml2::xml_find_all(forme, ".//a:t")), collapse = "")) == reperes
      if (seul) blocs <- c(blocs, list(list(forme = forme, t = t, repere = reperes)))
      else signaler(contexte, reperes, " : doit \u00eatre seul dans sa zone de texte, hors d'un tableau et d'un groupe")
      next
    }
    textes <- remplacer_textes(textes, m, attr(m, "match.length"), reperes, contexte)
    for (k in seq_along(t)) ecrire_texte_diapositive(t[[k]], textes[k])
  }
  if (!length(blocs)) return(doc)
  # Place de chaque zone, celle de la mise en page si la diapositive ne la redit pas
  places <- officer::slide_summary(doc, i)
  for (b in blocs) {
    id <- xml2::xml_attr(xml2::xml_find_first(b$forme, ".//p:cNvPr"), "id")
    doc <- poser_bloc(doc, b, places[match(id, places$id), ], contexte)
  }
  doc
}

poser_bloc <- function(doc, b, place, contexte) {
  bloc <- lire_bloc(b$repere, contexte)
  if (is.null(bloc$objet)) {
    if (bloc$connu) for (k in seq_along(b$t)) xml2::xml_text(b$t[[k]]) <- if (k == 1) contexte$absent else ""
    return(doc)
  }
  x <- place$offx; y <- place$offy; l <- place$cx; h <- place$cy
  if (bloc$sorte == "figure") {
    dims <- attr(bloc$objet, "vn_taille")
    # Dans la zone, sans déformer ; une largeur demandée l'emporte
    largeur <- if (is.na(bloc$largeur)) min(l, h * dims[1] / dims[2]) else bloc$largeur / 2.54
    hauteur <- largeur * dims[2] / dims[1]
    image <- tempfile("figure-", contexte$images, ".png")
    ecrire_figure(bloc$objet, image)
    doc <- officer::ph_with(doc, officer::external_img(image, width = largeur, height = hauteur, alt = texte_figure(bloc$objet, contexte)),
                            officer::ph_location(left = x + (l - largeur) / 2, top = y + max(0, (h - hauteur) / 2), width = largeur, height = hauteur))
  } else {
    largeur <- if (is.na(bloc$largeur)) l else bloc$largeur / 2.54
    libre <- officer::slide_size(doc)$height - y - 0.3
    t <- bloc$objet
    rangs <- nrow(t$donnees) + (!is.null(t$entetes)) + length(unique(t$groupes)) + length(t$note)
    # Une ligne de texte et ses marges, en pouces ; dans un tableau de beaucoup de colonnes, des cellules prennent deux lignes
    ligne <- function(taille) (taille * 1.22 + 5) / 72 * if (ncol(t$donnees) > 5) 1.1 else 1
    tailles <- 16:8
    taille <- c(tailles[rangs * ligne(tailles) <= libre], 8)[1]
    if (rangs * ligne(taille) > libre) contexte$problemes <- c(contexte$problemes, paste0(b$repere, " : tableau de ", rangs, " lignes, plus haut que la diapositive"))
    doc <- officer::ph_with(doc, vn_flextable(t, contexte$police, taille = taille, largeur = largeur * 2.54), officer::ph_location(left = x, top = y, width = largeur))
  }
  xml2::xml_remove(b$forme)
  doc
}

# Police du texte courant du thème, pour que les tableaux la reprennent.
police_presentation <- function(doc) {
  themes <- list.files(file.path(doc$package_dir, "ppt", "theme"), "^theme[0-9]+\\.xml$", full.names = TRUE)
  if (!length(themes)) return(NULL)
  nom <- xml2::xml_attr(xml2::xml_find_first(xml2::read_xml(sort(themes)[1]), "//a:minorFont/a:latin"), "typeface")
  if (is.na(nom) || !nzchar(nom)) NULL else nom
}

# Texte d'un morceau, sauts de ligne compris (dans PowerPoint, entre deux morceaux).
ecrire_texte_diapositive <- function(noeud, texte) {
  lignes <- strsplit(texte, "\r?\n")[[1]]
  xml2::xml_text(noeud) <- if (length(lignes)) lignes[1] else ""
  morceau <- xml2::xml_parent(noeud)
  for (l in rev(lignes[-1])) {
    xml2::xml_add_sibling(morceau, morceau)
    copie <- xml2::xml_find_first(morceau, "following-sibling::*[1]")
    xml2::xml_text(xml2::xml_find_first(copie, "./a:t")) <- l
    xml2::xml_add_sibling(morceau, "a:br")
  }
}

ecrire_pptx <- function(doc, fichier) {
  dir.create(dirname(fichier), recursive = TRUE, showWarnings = FALSE)
  if (file.exists(fichier) && !suppressWarnings(file.remove(fichier))) stop("Impossible de remplacer ", fichier, " : est-il ouvert dans PowerPoint ?", call. = FALSE)
  print(doc, target = fichier)
  message("Pr\u00e9sentation : ", normalizePath(fichier, winslash = "/"))
  invisible(fichier)
}
