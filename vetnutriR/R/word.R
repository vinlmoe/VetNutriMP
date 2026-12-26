# Documents Word : un modèle (.docx) contient des repères « {{poids}} », remplacés par les valeurs,
# tableaux et figures d'un dossier.

exiger <- function(...) {
  absents <- Filter(function(p) !requireNamespace(p, quietly = TRUE), c(...))
  if (length(absents)) {
    stop("Paquet R \u00e0 installer : install.packages(", paste0("c(", paste0('"', absents, '"', collapse = ", "), ")"), ")", call. = FALSE)
  }
}

#' Tableau pour Word
#'
#' Met un tableau de [vn_tableau()] au format du paquet flextable, pour le modifier ou le placer
#' soi-même dans un document Word ou une page HTML.
#'
#' @param tableau Tableau de [vn_tableau()].
#' @param police Police de caractères ; par défaut celle de flextable.
#' @param taille Taille du texte, en points.
#' @param largeur Largeur du tableau, en centimètres.
#' @return Un objet `flextable`.
#' @examples
#' if (requireNamespace("flextable", quietly = TRUE)) {
#'   vn_exemple()
#'   vn_flextable(vn_tableau("Rex", "energie"))
#' }
#' @export
vn_flextable <- function(tableau, police = NULL, taille = 9, largeur = 16) {
  exiger("flextable", "officer")
  if (!inherits(tableau, "vn_tableau")) stop("`tableau` attend un tableau de vn_tableau().", call. = FALSE)
  t <- tableau$donnees
  colonnes <- paste0("c", seq_along(t))
  names(t) <- colonnes
  gras <- tableau$gras
  groupes <- integer()
  if (!is.null(tableau$groupes)) {
    # Une ligne d'intertitre avant chaque groupe
    debut <- which(!duplicated(tableau$groupes))
    lignes <- lapply(seq_along(debut), function(k) {
      fin <- if (k < length(debut)) debut[k + 1] - 1 else nrow(t)
      titre <- t[1, ]
      titre[] <- ""
      titre[[1]] <- tableau$groupes[debut[k]]
      rbind(titre, t[debut[k]:fin, ])
    })
    groupes <- debut + seq_along(debut) - 1L
    t <- do.call(rbind, lignes)
  }
  trait <- officer::fp_border(color = ENCRE_2, width = 1)
  fin <- officer::fp_border(color = GRILLE, width = 0.5)
  f <- flextable::flextable(t)
  f <- flextable::border_remove(f)
  if (is.null(tableau$entetes)) f <- flextable::delete_part(f, "header")
  else {
    f <- flextable::set_header_labels(f, values = stats::setNames(as.list(tableau$entetes), colonnes))
    f <- flextable::bold(f, part = "header")
    f <- flextable::hline_bottom(f, border = trait, part = "header")
    f <- flextable::hline_top(f, border = trait, part = "header")
  }
  if (nrow(t) > 1) f <- flextable::hline(f, i = seq_len(nrow(t) - 1), border = fin, part = "body")
  if (length(gras)) {
    f <- flextable::bold(f, i = gras)
    f <- flextable::hline(f, i = min(gras) - 1, border = trait)
  }
  if (length(groupes)) {
    f <- flextable::merge_h_range(f, i = groupes, j1 = 1, j2 = length(colonnes))
    f <- flextable::italic(f, i = groupes)
    f <- flextable::color(f, i = groupes, color = ENCRE_2)
  }
  f <- flextable::hline_bottom(f, border = trait, part = "body")
  if (length(tableau$note)) {
    f <- flextable::add_footer_lines(f, tableau$note)
    f <- flextable::color(f, color = ENCRE_2, part = "footer")
  }
  for (a in unique(tableau$alignement)) {
    f <- flextable::align(f, j = which(tableau$alignement == a), align = c(l = "left", r = "right")[[a]], part = "all")
  }
  if (length(tableau$note)) f <- flextable::align(f, align = "left", part = "footer")
  f <- flextable::fontsize(f, size = taille, part = "all")
  if (length(tableau$note)) f <- flextable::fontsize(f, size = taille - 1, part = "footer")
  if (!is.null(police)) f <- flextable::font(f, fontname = police, part = "all")
  f <- flextable::padding(f, padding.top = 2, padding.bottom = 2, padding.left = 3, padding.right = 3, part = "all")
  # Un petit tableau reste sur une page ; dans un grand, un intertitre suit sa première ligne
  ensemble <- if (nrow(t) <= 15) seq_len(nrow(t) - 1) else groupes
  if (!is.null(tableau$entetes)) f <- flextable::keep_with_next(f, part = "header")
  if (length(ensemble)) f <- flextable::keep_with_next(f, i = ensemble, part = "body")
  # Largeurs à la mesure du contenu : la plus longue ligne après coupure, en gardant les nombres entiers
  bornes <- vapply(seq_along(t), function(j) {
    x <- if (length(groupes)) t[-groupes, j] else t[[j]]
    plus_long <- function(x) max(0, etendue(unlist(strsplit(x, " ", fixed = TRUE))))
    entete <- if (is.null(tableau$entetes)) 0 else plus_long(tableau$entetes[j]) * 1.08   # en gras
    # Au moins le plus long mot (le nombre entier pour une colonne de nombres), au mieux tout sur une ligne
    # et pour un texte, assez pour que trois lignes sur quatre ne se coupent pas
    courant <- if (tableau$alignement[j] == "r") max(etendue(x)) else max(plus_long(x), min(stats::quantile(etendue(x), 0.75), 24))
    c(max(entete, courant), max(entete, etendue(x))) + 1.2
  }, c(0, 0))
  minimum <- bornes[1, ]
  reste <- bornes[2, ] - minimum
  # Un caractère fait environ la moitié de la taille de la police ; 28,35 points par centimètre
  libre <- largeur * 28.35 / (taille * 0.5) - sum(minimum)
  parts <- if (sum(reste) > 0) minimum + reste * max(0, min(1, libre / sum(reste))) else minimum
  f <- flextable::width(f, width = parts / sum(parts) * largeur / 2.54)
  flextable::set_table_properties(f, layout = "fixed", opts_word = list(split = FALSE))
}

# Largeur approchée d'un texte, en caractères ordinaires : « m » et les capitales sont plus larges.
etendue <- function(x) nchar(x) + 0.7 * nchar(gsub("[^mMwW%]", "", x)) + 0.25 * nchar(gsub("[^A-LN-VX-Z]", "", x))

#' Modèle Word à repères
#'
#' Écrit un document Word qui contient des repères `{{…}}`. L'ouvrir dans Word, le mettre à son goût
#' (texte, logo, en-tête, styles), l'enregistrer, puis le remplir pour chaque animal avec
#' [vn_remplir_word()]. N'importe quel document Word peut servir de modèle : il suffit d'y taper des
#' repères.
#'
#' @param fichier Fichier `.docx` à écrire. Un fichier existant n'est jamais remplacé.
#' @param rations Nombre de rations détaillées (aliments, apports, figure).
#' @return Le chemin du fichier, invisible.
#' @examples
#' if (requireNamespace("officer", quietly = TRUE)) {
#'   vn_modele_word(tempfile(fileext = ".docx"))
#' }
#' @export
vn_modele_word <- function(fichier, rations = 1) {
  exiger("officer", "xml2")
  fichier <- extension(fichier, "docx")
  if (file.exists(fichier)) stop("Ce fichier existe d\u00e9j\u00e0 : ", fichier, call. = FALSE)
  d <- officer::read_docx()
  simplifier_styles(d)
  titre <- function(d, texte, niveau = 1) officer::body_add_par(d, texte, style = paste("heading", niveau))
  texte <- function(d, ...) officer::body_add_par(d, paste0(...), style = "Normal")
  d <- titre(d, "Consultation de nutrition \u2014 {{animal}}")
  d <- texte(d, "{{date}}")
  d <- titre(d, "Consultation", 2)
  d <- texte(d, "{{tableau:animal}}")
  d <- texte(d, "")
  d <- texte(d, "Observation : {{observation}}")
  d <- texte(d, "Compte rendu : {{compte_rendu}}")
  d <- titre(d, "Suivi du poids", 2)
  d <- texte(d, "{{figure:poids}}")
  d <- texte(d, "{{tableau:pesees}}")
  d <- titre(d, "\u00c9nergie", 2)
  d <- texte(d, "Le besoin est calcul\u00e9 pour un poids de {{poids_calcul}}, soit {{besoin_entretien}} par jour \u00e0 l'entretien et ",
             "{{besoin}} avec les coefficients. La ration \u00ab\u00a0{{ration}}\u00a0\u00bb en apporte {{energie}} ({{couverture}} du besoin).")
  d <- texte(d, "{{tableau:energie}}")
  d <- texte(d, "")
  d <- texte(d, "{{figure:energie}}")
  d <- texte(d, "{{figure:origine}}")
  for (i in seq_len(rations)) {
    # Une seule ration : la principale, celle que choisit l'utilisateur
    r <- if (rations == 1) "" else paste0("ration", i, ".")
    d <- titre(d, paste0("Ration \u00ab\u00a0{{", r, "ration}}\u00a0\u00bb"), 2)
    d <- texte(d, "{{tableau:", r, "aliments}}")
    d <- texte(d, "")
    d <- texte(d, "{{tableau:", r, "apports}}")
    d <- texte(d, "")
    d <- texte(d, "{{figure:", r, "couverture}}")
  }
  if (rations > 1 && rations <= 4) {
    d <- titre(d, "Comparaison des rations", 2)
    d <- texte(d, "{{tableau:comparaison}}")
  }
  ecrire_docx(d, fichier)
}

CALIBRI <- paste0("<w:rFonts xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" ",
                  "w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\" w:eastAsia=\"Calibri\"/>")

# Modèle vierge d'officer : titres sans numéro ni filet, texte en Calibri, langue française pour la correction.
simplifier_styles <- function(d) {
  f <- file.path(d$package_dir, "word", "styles.xml")
  s <- xml2::read_xml(f)
  xml2::xml_remove(xml2::xml_find_all(s, "//w:style[starts-with(w:name/@w:val, 'heading')]/w:pPr/*[self::w:numPr or self::w:pBdr or self::w:ind]"))
  for (r in xml2::xml_find_all(s, "//w:docDefaults//w:rFonts")) xml2::xml_replace(r, xml2::read_xml(CALIBRI))
  for (z in xml2::xml_find_all(s, "//w:docDefaults//w:sz | //w:docDefaults//w:szCs")) xml2::xml_set_attr(z, "w:val", "22")
  for (l in xml2::xml_find_all(s, "//w:docDefaults//w:lang")) xml2::xml_set_attr(l, "w:val", "fr-FR")
  xml2::write_xml(s, f)
}

#' Remplir un modèle Word
#'
#' Remplace les repères d'un document Word :
#'
#' * `{{poids}}`, `{{besoin}}`, `{{PROTEINE}}`… : une valeur, avec la mise en forme du repère. Toutes
#'   les clés de [vn_valeurs()] conviennent, y compris dans un tableau, un en-tête ou un pied de page ;
#' * `{{tableau:apports}}` : un tableau de [vn_tableau()] ;
#' * `{{figure:couverture}}` : une figure de [vn_figure()], à la largeur de la page ou de la cellule ;
#'   `{{figure:poids 8cm}}` en fixe la largeur (un tableau aussi), `{{figure:couverture.CAL+PHOS}}` choisit
#'   les nutriments.
#'
#' Un repère de tableau ou de figure est seul dans son paragraphe. Un repère inconnu reste dans le
#' document et un avertissement le nomme. Le modèle n'est jamais modifié.
#'
#' @inheritParams vn_exporter_latex
#' @param modele Modèle `.docx` (voir [vn_modele_word()]).
#' @param fichier Document `.docx` à écrire ; un document déjà rempli est remplacé.
#' @param absent Texte écrit quand une valeur n'est pas renseignée.
#' @return Le chemin du document, invisible.
#' @examples
#' if (requireNamespace("flextable", quietly = TRUE) && requireNamespace("xml2", quietly = TRUE)) {
#'   vn_exemple()
#'   modele <- vn_modele_word(tempfile(fileext = ".docx"))
#'   vn_remplir_word(modele, "Rex", tempfile(fileext = ".docx"))
#' }
#' @export
vn_remplir_word <- function(modele, dossier, fichier, absent = "\u2014", expression = c("jour", "kg", "kg_metabolique", "1000kcal"), ...) {
  exiger("officer", "flextable", "xml2")
  expression <- match.arg(expression)
  if (!file.exists(modele)) stop("Mod\u00e8le introuvable : ", modele, call. = FALSE)
  fichier <- extension(fichier, "docx")
  if (file.exists(fichier) && normalizePath(fichier) == normalizePath(modele)) stop("Le document \u00e0 \u00e9crire est le mod\u00e8le lui-m\u00eame : donnez un autre nom.", call. = FALSE)
  d <- en_dossier(dossier, ...)
  doc <- officer::read_docx(modele)
  images <- tempfile("vn-images-")
  dir.create(images)
  on.exit(unlink(images, recursive = TRUE))
  contexte <- nouveau_contexte(d, absent, expression, images)
  contexte$police <- police_du(doc)
  contexte$largeur <- largeur_utile(doc)
  parties <- c(list(doc$doc_obj), doc$headers, doc$footers)
  for (partie in parties) remplir_partie(partie$get(), contexte)
  dire_problemes(contexte)
  ecrire_docx(doc, fichier)
}

# Ce qu'il faut pour remplacer les repères d'un document Word ou PowerPoint.
nouveau_contexte <- function(d, absent, expression, images) {
  list2env(list(d = d, valeurs = vn_valeurs(d), absent = absent, expression = expression, images = images, problemes = character()), parent = emptyenv())
}
dire_problemes <- function(contexte) {
  if (length(contexte$problemes)) warning("Rep\u00e8res laiss\u00e9s dans le document :\n", paste0("  ", unique(contexte$problemes), collapse = "\n"), call. = FALSE)
}

# Largeur du texte (cm) ; une section sans format de page est lue comme un A4 à marges de 2,5 cm.
largeur_utile <- function(doc) {
  page <- tryCatch(officer::docx_dim(doc), error = function(e) NULL)
  lire <- function(x, nom, defaut) if (nom %in% names(x) && is.finite(x[[nom]])) x[[nom]] * 2.54 else defaut
  lire(page$page, "width", 21) - lire(page$margins, "left", 2.5) - lire(page$margins, "right", 2.5)
}

REPERE <- "\\{\\{[^{}]+\\}\\}"

remplir_partie <- function(xml, contexte) {
  ns <- xml2::xml_ns(xml)
  for (p in xml2::xml_find_all(xml, "//w:p[contains(., '{')]", ns)) {
    # Textes de ce paragraphe seulement : une zone de texte contient ses propres paragraphes
    t <- xml2::xml_find_all(p, ".//w:t", ns)
    ici <- xml2::xml_path(p)
    t <- Filter(function(x) xml2::xml_path(xml2::xml_find_first(x, "ancestor::w:p[1]", ns)) == ici, as.list(t))
    if (!length(t)) next
    textes <- vapply(t, xml2::xml_text, "")
    entier <- paste(textes, collapse = "")
    m <- gregexpr(REPERE, entier)[[1]]
    if (m[1] < 0) next
    reperes <- regmatches(entier, list(m))[[1]]
    longueurs <- attr(m, "match.length")
    if (length(reperes) == 1 && trimws(entier) == reperes && est_bloc(reperes)) {
      remplacer_bloc(p, t, reperes, contexte)
      next
    }
    textes <- remplacer_textes(textes, m, longueurs, reperes, contexte)
    for (i in seq_along(t)) ecrire_texte(t[[i]], textes[i], ns)
  }
}

# Remplace les repères d'un paragraphe, écrit en plusieurs morceaux (`m`, `longueurs` : place de chaque repère dans l'ensemble).
remplacer_textes <- function(textes, m, longueurs, reperes, contexte) {
  # Du dernier au premier, pour garder les positions ; un repère peut courir sur plusieurs morceaux
  debuts <- cumsum(c(0, nchar(textes)))[seq_along(textes)]
  for (k in rev(seq_along(reperes))) {
    nouveau <- if (est_bloc(reperes[k])) signaler(contexte, reperes[k], " : doit \u00eatre seul dans son paragraphe") else texte_repere(reperes[k], contexte)
    if (is.null(nouveau)) next
    a <- m[k] - debuts                          # position du repère dans chaque morceau
    b <- a + longueurs[k] - 1
    touches <- which(b >= 1 & a <= nchar(textes))
    for (i in touches) {
      avant <- substr(textes[i], 1, max(0, a[i] - 1))
      apres <- substr(textes[i], b[i] + 1, nchar(textes[i]))
      textes[i] <- paste0(avant, if (i == touches[1]) nouveau, apres)
    }
  }
  textes
}

# « {{ Tableau : apports }} » -> « Tableau:apports » (Word ajoute une espace insécable devant « : »).
nom_repere <- function(repere) {
  x <- gsub("[\u00a0\u202f\\s]+", " ", substr(repere, 3, nchar(repere) - 2), perl = TRUE)
  trimws(gsub(" ?([:+]) ?", "\\1", x))
}
est_bloc <- function(repere) grepl("^(tableau|figure):", nom_repere(repere), ignore.case = TRUE)

signaler <- function(contexte, repere, message) {
  contexte$problemes <- c(contexte$problemes, paste0(repere, message))
  NULL
}

texte_repere <- function(repere, contexte) {
  nom <- nom_repere(repere)
  i <- rang_cle(contexte$valeurs, nom)
  if (!is.na(i)) return(if (is.na(contexte$valeurs$texte[i])) contexte$absent else contexte$valeurs$texte[i])
  # Ration que cette consultation n'a pas : absente, et non une faute de frappe
  if (rations_absentes(nom, contexte)) return(contexte$absent)
  signaler(contexte, repere, paste0(" : inconnu.", suggestion(nom, contexte$valeurs$cle)))
}

rations_absentes <- function(nom, contexte) {
  n <- regmatches(nom, regexec("^ration([0-9]+)\\.(.+)$", nom, ignore.case = TRUE))[[1]]
  length(n) > 0 && as.integer(n[2]) > nrow(contexte$d$rations)
}

# Texte d'un morceau, sauts de ligne compris.
ecrire_texte <- function(noeud, texte, ns) {
  lignes <- strsplit(texte, "\r?\n")[[1]]
  xml2::xml_text(noeud) <- if (length(lignes)) lignes[1] else ""
  xml2::xml_set_attr(noeud, "xml:space", "preserve")
  for (l in rev(lignes[-1])) {
    xml2::xml_add_sibling(noeud, "w:t", l, `xml:space` = "preserve")
    xml2::xml_add_sibling(noeud, "w:br")
  }
}

# « {{figure:poids 8cm}} » : sorte, objet (NULL si rien à montrer), largeur demandée (NA sinon), `connu` faux si le nom ne l'est pas.
lire_bloc <- function(repere, contexte) {
  nom <- strsplit(nom_repere(repere), ":", fixed = TRUE)[[1]]
  sorte <- tolower(nom[1])
  reste <- strsplit(nom[2], " ", fixed = TRUE)[[1]]
  # Largeur demandée : « 8cm », « 8,5 cm »
  largeur <- suppressWarnings(as.numeric(sub(",", ".", sub("cm$", "", paste(reste[-1], collapse = "")))))
  connu <- TRUE
  objet <- tryCatch(
    if (sorte == "tableau") vn_tableau(contexte$d, tolower(reste[1]), expression = contexte$expression) else vn_figure(contexte$d, tolower(reste[1])),
    error = function(e) { connu <<- FALSE; signaler(contexte, repere, paste0(" : ", conditionMessage(e))) }
  )
  list(sorte = sorte, objet = objet, largeur = largeur, connu = connu)
}

# Texte de remplacement d'une figure.
texte_figure <- function(objet, contexte) echapper_xml(if (is.null(objet$data$panneau)) paste(objet$labels$title, "-", contexte$d$animal$nom) else objet$labels$title)

remplacer_bloc <- function(p, t, repere, contexte) {
  bloc <- lire_bloc(repere, contexte)
  sorte <- bloc$sorte
  objet <- bloc$objet
  largeur <- bloc$largeur
  if (is.null(objet)) {
    if (bloc$connu) {
      # Nom connu, rien à montrer (aucune pesée, pas d'analyse…)
      xml2::xml_text(t[[1]]) <- contexte$absent
      for (x in t[-1]) xml2::xml_text(x) <- ""
    }
    return(invisible())
  }
  # Dans une cellule de tableau, sa largeur remplace celle de la page
  cellule <- xml2::xml_find_first(p, "ancestor::w:tc[1]/w:tcPr/w:tcW[@w:type='dxa']")
  place <- if (inherits(cellule, "xml_missing")) contexte$largeur else max(1, as.numeric(xml2::xml_attr(cellule, "w")) / 1440 * 2.54 - 0.4)
  if (sorte == "figure") {
    dims <- attr(objet, "vn_taille")
    l <- if (is.na(largeur)) min(dims[1], place) else largeur
    image <- tempfile("figure-", contexte$images, ".png")
    ecrire_figure(objet, image)
    dessin <- officer::external_img(image, width = l / 2.54, height = l / 2.54 * dims[2] / dims[1], alt = texte_figure(objet, contexte))
    run <- xml2::read_xml(officer::to_wml(dessin, add_ns = TRUE))
    xml2::xml_add_sibling(xml2::xml_parent(t[[1]]), run)
    for (x in t) xml2::xml_remove(x)
    # Un interligne fixe couperait l'image
    interligne <- xml2::xml_find_first(p, "./w:pPr/w:spacing[@w:lineRule='exact']")
    if (!inherits(interligne, "xml_missing")) xml2::xml_set_attr(interligne, "w:lineRule", "auto")
  } else {
    f <- vn_flextable(objet, contexte$police, largeur = if (is.na(largeur)) place else largeur)
    xml2::xml_add_sibling(p, xml2::read_xml(officer::to_wml(f, add_ns = TRUE)), .where = "before")
    # Le paragraphe du repère reste, vide, là où Word en exige un : fin de cellule, entre deux tableaux
    suivant <- xml2::xml_find_first(p, "following-sibling::*[1]")
    precedent <- xml2::xml_find_first(p, "preceding-sibling::*[2]")
    tableau <- function(x) !inherits(x, "xml_missing") && xml2::xml_name(x) == "tbl"
    if (tableau(precedent)) xml2::xml_add_sibling(xml2::xml_find_first(p, "preceding-sibling::*[1]"), xml2::read_xml(VIDE), .where = "before")
    if (inherits(suivant, "xml_missing") || tableau(suivant) || xml2::xml_name(suivant) == "sectPr" || length(xml2::xml_find_all(p, "./w:pPr/w:sectPr"))) {
      for (x in t) xml2::xml_text(x) <- ""
    } else xml2::xml_remove(p)
  }
  invisible()
}

VIDE <- "<w:p xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"/>"

echapper_xml <- function(x) gsub("\"", "&quot;", gsub("<", "&lt;", gsub("&", "&amp;", x, fixed = TRUE), fixed = TRUE), fixed = TRUE)

# Police du texte courant du document, pour que les tableaux la reprennent.
police_du <- function(doc) {
  lire <- function(f) if (file.exists(f)) xml2::read_xml(f)
  s <- lire(file.path(doc$package_dir, "word", "styles.xml"))
  if (is.null(s)) return(NULL)
  polices <- c("//w:style[@w:type='paragraph' and @w:default='1']/w:rPr/w:rFonts", "//w:docDefaults//w:rFonts")
  for (chemin in polices) {
    r <- xml2::xml_find_first(s, chemin)
    if (inherits(r, "xml_missing")) next
    nom <- xml2::xml_attr(r, "ascii")
    theme <- xml2::xml_attr(r, "asciiTheme")
    if (!is.na(theme)) {
      th <- lire(file.path(doc$package_dir, "word", "theme", "theme1.xml"))
      if (!is.null(th)) {
        latin <- xml2::xml_find_first(th, if (grepl("^major", theme)) "//a:majorFont/a:latin" else "//a:minorFont/a:latin")
        if (!inherits(latin, "xml_missing")) nom <- xml2::xml_attr(latin, "typeface")
      }
    }
    if (!is.na(nom) && nzchar(nom)) return(nom)
  }
  NULL
}

extension <- function(fichier, ext) if (grepl(paste0("\\.", ext, "$"), fichier, ignore.case = TRUE)) fichier else paste0(fichier, ".", ext)

ecrire_docx <- function(doc, fichier) {
  dir.create(dirname(fichier), recursive = TRUE, showWarnings = FALSE)
  # Word verrouille un document ouvert : le dire, plutôt qu'une erreur de fichier
  if (file.exists(fichier) && !suppressWarnings(file.remove(fichier))) stop("Impossible de remplacer ", fichier, " : est-il ouvert dans Word ?", call. = FALSE)
  print(doc, target = fichier)
  message("Document Word : ", normalizePath(fichier, winslash = "/"))
  invisible(fichier)
}
