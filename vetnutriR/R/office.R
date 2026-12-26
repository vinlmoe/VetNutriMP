# Modules Word et PowerPoint : réponse à une demande d'insertion ou de mise à jour.
#
# La demande (UTF-16) : `action` (« choisir », « animal » ou « actualiser »), les dossiers du document
# (`dossier=code, animal, consultation, libellé`), celui du dernier choix (`courant`) et ce qui y est inséré
# (`element=code, valeur ou figure, nom`), colonnes séparées par des tabulations.
# La réponse : « OK », « ANNULE » ou « ERREUR » suivi du message, puis une ligne par dossier, valeur ou figure à écrire.

repondre_office <- function(demande, dossier) {
  nettoyer_anciens(dossier)
  precedente <- .etat$base
  b <- base_demandee(demande$base)
  on.exit(rendre_base(b, precedente))
  documents <- champs(demande, "dossier", c("code", "animal", "consultation", "libelle"))
  elements <- champs(demande, "element", c("code", "genre", "nom"))
  lignes <- switch(demande$action,
    choisir = office_choisir(demande, documents, b, dossier),
    animal = {
      if (!nrow(documents)) stop("Ce document ne parle encore d'aucun animal.", call. = FALSE)
      i <- match(ou_vide(c(demande$courant, NA)[1]), documents$code, 1L)
      liste <- stats::setNames(documents$code, documents$libelle)
      r <- fenetre("animal", documents$animal[i], documents$consultation[i], b, liste[c(i, seq_along(liste)[-i])], ouverte = temoin_ouverture(dossier))
      if (!is.null(r)) {
        k <- if (length(r$remplace)) match(r$remplace, documents$code) else i
        documents$animal[k] <- r$animal_id
        documents$consultation[k] <- r$consultation_id
        c(ligne_office("courant", documents$code[k]), office_actualiser(documents, elements, b, dossier))
      }
    },
    actualiser = office_actualiser(documents, elements, b, dossier),
    stop("Demande inconnue : refaites vn_installer_", demande$module, "().", call. = FALSE)
  )
  ecrire_utf16(if (is.null(lignes)) "ANNULE" else c("OK", lignes), file.path(dossier, "reponse.txt"))
}

# Tient lieu de code d'animal pour une comparaison de rations par groupes, qui n'en désigne aucun.
GROUPES_OFFICE <- "groupes"

champs <- function(demande, nom, colonnes) {
  t <- lapply(strsplit(as.character(unlist(demande[names(demande) == nom])), "\t", fixed = TRUE), function(x) ou_vide(x[seq_along(colonnes)]))
  as.data.frame(matrix(as.character(unlist(t)), ncol = length(colonnes), byrow = TRUE, dimnames = list(NULL, colonnes)))
}

# Une ligne de la réponse : ni tabulation ni saut de ligne dans un texte (saut de ligne d'Office : \v).
ligne_office <- function(...) paste(vapply(list(...), function(x) gsub("\t", " ", gsub("\r?\n", "\v", ou_vide(as.character(x)))), ""), collapse = "\t")

libelle_dossier <- function(d, derniere) {
  paste0(if (is.na(d$animal$nom)) "Sans nom" else d$animal$nom, ", ", if (derniere) "derni\u00e8re consultation, ", date_courte(d$consultation$date))
}

# Dit au module que la fenêtre est affichée, pour qu'il la mette devant.
temoin_ouverture <- function(dossier) function() ecrire("oui", file.path(dossier, "ouverte.txt"))

office_choisir <- function(demande, documents, base, dossier) {
  i <- match(ou_vide(c(demande$courant, NA)[1]), documents$code)
  c <- fenetre(demande$module, if (!is.na(i)) documents$animal[i], if (!is.na(i)) documents$consultation[i], base, ouverte = temoin_ouverture(dossier))
  if (is.null(c)) return(NULL)
  if (isTRUE(c$groupes)) return(ligne_office("figure", GROUPES_OFFICE, c$nom, c$description, image_office(vn_figure(NULL, c$nom, base = base), dossier, 1), format(c$largeur)))
  d <- suppressMessages(vn_dossier(c$animal_id, if (nzchar(c$consultation_id)) c$consultation_id, base = base))
  # Un code par animal et consultation du document, tiré au hasard : une valeur copiée dans un autre document n'y est pas reconnue
  k <- which(documents$animal == c$animal_id & documents$consultation == c$consultation_id)
  code <- if (length(k)) documents$code[k[1]] else { repeat { code <- mot_au_hasard(4); if (!code %in% documents$code) break }; code }
  c(ligne_office("courant", code), ligne_office("dossier", code, c$animal_id, c$consultation_id, libelle_dossier(d, !nzchar(c$consultation_id))),
    if (c$genre == "valeur") ligne_office("valeur", code, c$nom, c$description, c$texte)
    else ligne_office("figure", code, c$nom, c$description, image_office(vn_figure(d, c$nom), dossier, 1), format(c$largeur)))
}

# Valeurs et figures du document, relues dans la base.
office_actualiser <- function(documents, elements, base, dossier) {
  lignes <- character()
  elements <- unique(elements)
  images <- 0
  for (code in unique(elements$code)) {
    e <- elements[elements$code == code, ]
    if (code == GROUPES_OFFICE) {
      for (nom in e$nom) {
        g <- tryCatch(list(vn_figure(NULL, nom, base = base)), error = function(e) NULL)
        if (is.null(g)) { lignes <- c(lignes, ligne_office("perdu", code, paste0("comparaison \u00ab ", sub("^groupes\\.([^.]*).*$", "\\1", nom), " \u00bb"))); next }
        images <- images + 1
        lignes <- c(lignes, ligne_office("figure", code, nom, description_figure(nom, NULL, g[[1]]), image_office(g[[1]], dossier, images), ""))
      }
      next
    }
    k <- match(code, documents$code)
    if (is.na(k)) { lignes <- c(lignes, vapply(e$nom, function(n) ligne_office("inconnu", code, n), "")); next }
    derniere <- !nzchar(documents$consultation[k])
    d <- tryCatch(suppressMessages(vn_dossier(documents$animal[k], if (!derniere) documents$consultation[k], base = base)), error = function(e) NULL)
    if (is.null(d)) { lignes <- c(lignes, ligne_office("perdu", code, documents$libelle[k])); next }
    lignes <- c(lignes, ligne_office("dossier", code, documents$animal[k], documents$consultation[k], libelle_dossier(d, derniere)))
    v <- vn_valeurs(d)
    for (j in seq_len(nrow(e))) {
      if (e$genre[j] == "valeur") {
        i <- rang_cle(v, e$nom[j])
        texte <- if (is.na(i)) NA else v$texte[i]
        lignes <- c(lignes, ligne_office("valeur", code, e$nom[j], if (!is.na(i)) v$description[i] else e$nom[j], if (is.na(texte)) "\u2014" else texte))
        if (is.na(texte)) lignes <- c(lignes, ligne_office("absent", code, if (is.na(i)) e$nom[j] else v$description[i]))
      } else {
        g <- tryCatch(vn_figure(d, e$nom[j]), error = function(e) NULL)
        images <- images + 1
        description <- description_figure(e$nom[j], d, g)
        lignes <- c(lignes, ligne_office("figure", code, e$nom[j], description, image_office(g, dossier, images), ""))
        if (is.null(g)) lignes <- c(lignes, ligne_office("absent", code, description))
      }
    }
  }
  unname(lignes)
}

image_office <- function(g, dossier, n) {
  nom <- paste0("figure", n, ".png")
  ecrire_figure(if (is.null(g)) figure_vide() else g, file.path(dossier, nom))
  nom
}

# « Énergie apportée, Rex », « Apports face aux seuils, Rex » : texte de remplacement de l'image.
description_figure <- function(nom, d, g) {
  if (est_groupes(nom)) return(if (is.null(g)) "Comparaison de rations" else paste0(g$labels$title, " : ", paste(levels(g$data$panneau), collapse = ", ")))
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

ecrire_utf16 <- function(lignes, fichier) {
  con <- file(fichier, "wb")
  on.exit(close(con))
  writeBin(c(as.raw(c(0xff, 0xfe)), iconv(paste0(paste(enc2utf8(lignes), collapse = "\r\n"), "\r\n"), "UTF-8", "UTF-16LE", toRaw = TRUE)[[1]]), con)
}
