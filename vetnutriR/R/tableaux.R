# Tableaux d'un document : une seule description, écrite ensuite en LaTeX, en Word ou à l'écran.

TABLEAUX <- c("animal", "energie", "aliments", "apports", "ecarts", "comparaison", "pesees", "consultations")

#' Tableau prêt à placer dans un document
#'
#' | Nom | Contenu |
#' |---|---|
#' | `animal` | identité de l'animal et données de la consultation |
#' | `energie` | besoin, apport et couverture de chaque ration |
#' | `aliments` | aliments d'une ration, quantité et part de l'énergie |
#' | `apports` | apports d'une ration face aux seuils du référentiel |
#' | `ecarts` | seulement les apports hors des seuils |
#' | `comparaison` | apports des rations de la consultation côte à côte |
#' | `pesees` | pesées et variation de poids par semaine |
#' | `consultations` | historique des consultations |
#' | `groupes.…` | rations réparties en groupes (voir [vn_comparer()]) |
#'
#' @inheritParams vn_valeurs
#' @param nom Nom du tableau ; `"ration2.apports"` pour une autre ration que la principale.
#' @param expression Unité des apports (voir [vn_apports()]).
#' @param tous `TRUE` : aussi les nutriments sans seuil.
#' @return Un objet `vn_tableau`. Il s'affiche dans la console, s'écrit en LaTeX ([vn_latex()]) et se
#'   met en forme seul dans un document knitr ; `$donnees` en donne le `data.frame`.
#' @examples
#' vn_exemple()
#' vn_tableau("Rex", "energie")
#' vn_tableau("Mina", "ecarts", expression = "1000kcal")
#' @export
vn_tableau <- function(dossier = NULL, nom, expression = c("jour", "kg", "kg_metabolique", "1000kcal"), tous = FALSE, ...) {
  if (est_groupes(nom)) return(appel_groupes(nom, base_du(dossier, ...), vn_tableau_groupes))
  d <- en_dossier(dossier, ...)
  expression <- match.arg(expression)
  n <- decomposer(nom, TABLEAUX, "Tableau")
  i <- rang_ration(d, n$ration)
  if (n$nom %in% c("aliments", "apports", "ecarts") && is.na(i)) return(NULL)
  switch(n$nom,
    animal = tableau_animal(d), energie = tableau_energie(d), aliments = tableau_aliments(d, i),
    apports = tableau_apports(d, i, expression, tous, FALSE), ecarts = tableau_apports(d, i, expression, FALSE, TRUE),
    comparaison = tableau_comparaison(d, expression, tous), pesees = tableau_pesees(d), consultations = tableau_consultations(d)
  )
}

# « ration2.couverture.CAL+PHOS » : rang de la ration, nom de l'élément et choix (seulement pour les noms de `a_choix`).
decomposer <- function(nom, connus, quoi, a_choix = character()) {
  m <- regmatches(nom, regexec("^(ration([0-9]+)\\.)?([^.]+)(\\.(.+))?$", nom))[[1]]
  if (!length(m) || !m[4] %in% connus || (nzchar(m[6]) && !m[4] %in% a_choix)) {
    stop(quoi, if (quoi == "Figure") " inconnue : " else " inconnu : ", "\u00ab ", nom, " \u00bb. Possibles : ", paste(connus, collapse = ", "), ".", call. = FALSE)
  }
  list(ration = if (nzchar(m[3])) as.integer(m[3]), nom = m[4], choix = if (nzchar(m[6])) m[6])
}

# `entetes` NULL : pas de ligne d'en-tête ; `groupes` : intertitre de chaque ligne ; `gras` : lignes en gras.
nouveau_tableau <- function(donnees, entetes, alignement, titre, groupes = NULL, gras = integer(), note = NULL) {
  donnees[] <- lapply(donnees, function(x) ifelse(is.na(x), "\u2014", as.character(x)))
  rownames(donnees) <- NULL
  structure(list(donnees = donnees, entetes = entetes, alignement = alignement, titre = titre, groupes = groupes,
                 gras = gras, note = note), class = "vn_tableau")
}

tableau_animal <- function(d) {
  v <- vn_valeurs(d)
  cles <- c("dossier", "espece", "race", "sexe", "naissance", "age", "proprietaire", "date", "objet", "poids", "poids_ideal", "nec",
            "referentiel", "referentiels_maladie")
  v <- v[match(cles, v$cle), ]
  v <- v[!is.na(v$texte), ]
  nouveau_tableau(data.frame(donnee = c("Animal", v$description), valeur = c(d$animal$nom, v$texte)), NULL, c("l", "l"),
                  paste0(d$animal$nom, ", consultation du ", date_courte(d$consultation$date)))
}

tableau_energie <- function(d) {
  if (!length(d$analyses)) return(NULL)
  b <- do.call(rbind, lapply(d$analyses, function(a) a$bilan))
  nouveau_tableau(
    data.frame(b$ration, nombre(b$quantite, 0), nombre(b$besoin, 0), nombre(b$apport, 0), avec_unite(nombre(b$couverture, 0), "%")),
    c("Ration", "Quantit\u00e9 (g/j)", "Besoin (kcal/j)", "Apport (kcal/j)", "Couverture"), c("l", "r", "r", "r", "r"),
    "\u00c9nergie des rations"
  )
}

tableau_aliments <- function(d, i) {
  l <- d$aliments[d$aliments$ration_id == d$rations$id[i], ]
  if (!nrow(l)) return(NULL)
  decimales <- if (all(l$quantite == round(l$quantite))) 0 else 1
  colonnes <- list(c(ifelse(is.na(l$aliment), "Aliment absent de la base", l$aliment), "Total"),
                   nombre(c(l$quantite, sum(l$quantite)), decimales))
  entetes <- c("Aliment", "Quantit\u00e9 (g/j)")
  a <- analyse_du(d, i)
  if (!is.null(a) && a$bilan$apport > 0) {
    e <- a$contributions[a$contributions$etiquette == "ENERGIE", ]
    # Un aliment présent sur deux lignes a deux contributions, dans le même ordre
    rang <- function(id) paste(id, stats::ave(seq_along(id), id, FUN = seq_along))
    kcal <- ou_zero(e$apport[match(rang(l$aliment_id), rang(e$aliment_id))])
    kcal <- c(kcal, a$bilan$apport)
    colonnes <- c(colonnes, list(nombre(kcal, 0), avec_unite(nombre(kcal / a$bilan$apport * 100, 0), "%")))
    entetes <- c(entetes, "\u00c9nergie (kcal/j)", "Part de l'\u00e9nergie")
  }
  nouveau_tableau(en_colonnes(colonnes), entetes, c("l", rep("r", length(entetes) - 1)),
                  paste0("Ration \u00ab\u00a0", d$rations$nom[i], "\u00a0\u00bb"), gras = nrow(l) + 1L)
}

en_colonnes <- function(liste) stats::setNames(as.data.frame(liste, col.names = seq_along(liste)), paste0("c", seq_along(liste)))

EXPRESSIONS <- c(jour = "", kg = " par kg", kg_metabolique = " par kg m\u00e9tab.", `1000kcal` = " pour 1000\u00a0kcal")
SEUILS <- c("min", "optimin", "optimax", "max", "maladie_min", "maladie_max")

tableau_apports <- function(d, i, expression, tous, ecarts) {
  a <- analyse_du(d, i)
  if (is.null(a)) return(NULL)
  t <- exprimer(a, expression)
  # L'unité « /1000 kcal » va dans l'en-tête ; l'énergie, elle, reste par jour
  if (expression != "jour") t$unite <- ifelse(t$etiquette == "ENERGIE", "kcal/j", a$nutriments$unite)
  a_seuil <- rowSums(!is.na(t[SEUILS])) > 0
  inconnus <- t$nutriment[a_seuil & sans_donnee(t)]
  t <- t[(if (tous) TRUE else a_seuil) & !sans_donnee(t), ]
  if (ecarts) t <- t[!is.na(t$statut), ]
  titre <- paste0(if (ecarts) "Apports hors des seuils" else "Apports", ", ration \u00ab\u00a0", d$rations$nom[i], "\u00a0\u00bb")
  # Bornes à retenir : la plus exigeante du référentiel et des référentiels de maladie
  colonnes <- list(t$nutriment, avec_unite(texte_apport(t), t$unite), nombre(t$min), nombre(t$optimin), nombre(t$optimax), nombre(t$max))
  entetes <- c("Nutriment", paste0("Apport", EXPRESSIONS[[expression]]), "Minimum", "Optimum min.", "Optimum max.", "Maximum")
  if (any(!is.na(t$maladie_min) | !is.na(t$maladie_max))) {
    borne <- ifelse(!is.na(t$maladie_min), paste0("\u2265\u00a0", nombre(t$maladie_min)), NA)
    haute <- ifelse(!is.na(t$maladie_max), paste0("\u2264\u00a0", nombre(t$maladie_max)), NA)
    colonnes <- c(colonnes, list(ifelse(is.na(borne), haute, ifelse(is.na(haute), borne, paste(borne, haute)))))
    entetes <- c(entetes, "Maladie")
  }
  note <- c(
    if (any(!t$complet & !t$rapport)) "\u2265 : minimum, la teneur d'un aliment au moins est inconnue.",
    if (length(inconnus) && !ecarts) paste0("Sans donn\u00e9e dans les aliments : ", paste(inconnus, collapse = ", "), ".")
  )
  nouveau_tableau(en_colonnes(c(colonnes, list(texte_statut(t)))), c(entetes, "Statut"), c("l", rep("r", length(entetes) - 1), "l"), titre,
                  groupes = nom_de_code("categories", t$categorie), note = note)
}

tableau_comparaison <- function(d, expression, tous) {
  if (!length(d$analyses)) return(NULL)
  t <- lapply(d$analyses, exprimer, expression = expression)
  toutes <- do.call(rbind, t)
  garde <- if (tous) toutes$etiquette else toutes$etiquette[rowSums(!is.na(toutes[SEUILS])) > 0]
  n <- toutes[!duplicated(toutes$etiquette) & toutes$etiquette %in% garde, ]
  n <- n[order(match(n$etiquette, toutes$etiquette)), ]
  # Ordre des nutriments de l'application, même si la première ration ne les a pas tous
  n <- n[order(match(n$categorie, unique(toutes$categorie))), ]
  connue <- vapply(n$etiquette, function(e) any(vapply(t, function(x) { k <- match(e, x$etiquette); !is.na(k) && !sans_donnee(x[k, ]) }, NA)), NA)
  n <- n[connue, ]
  colonnes <- lapply(t, function(x) {
    x <- x[match(n$etiquette, x$etiquette), ]
    fleche <- ifelse(is.na(x$statut) | sans_donnee(x), "", ifelse(startsWith(x$statut, "CARENCE"), "\u00a0\u2193", "\u00a0\u2191"))
    ifelse(is.na(x$valeur), NA, paste0(texte_apport(x), fleche))
  })
  nouveau_tableau(
    en_colonnes(c(list(ifelse(nzchar(n$unite), paste0(n$nutriment, " (", n$unite, ")"), n$nutriment)), colonnes)),
    c("Nutriment", d$rations$nom[seq_along(t)]), c("l", rep("r", length(t))), "Comparaison des rations",
    groupes = nom_de_code("categories", n$categorie),
    note = "\u2193 sous un seuil du r\u00e9f\u00e9rentiel ; \u2191 au-dessus ; \u2265 : minimum, une teneur au moins est inconnue."
  )
}

tableau_pesees <- function(d) {
  p <- d$pesees
  if (!nrow(p)) return(NULL)
  avant <- c(NA, utils::head(p$poids, -1))
  semaines <- c(NA, as.numeric(diff(p$date)) / 7)
  signe <- function(x) ifelse(is.na(x), NA, paste0(ifelse(round(x, 1) > 0, "+", ""), nombre(x, 1), "\u00a0%"))
  nouveau_tableau(
    data.frame(date_courte(p$date), poids_lisible(p$poids), signe((p$poids / avant - 1) * 100), signe((p$poids / avant - 1) * 100 / semaines)),
    c("Date", "Poids (kg)", "Variation", "Par semaine"), c("l", "r", "r", "r"), "Suivi du poids"
  )
}

tableau_consultations <- function(d) {
  c <- d$consultations
  nouveau_tableau(data.frame(date_courte(c$date), c$objet, poids_lisible(c$poids), nombre(c$nec, 0)),
                  c("Date", "Objet", "Poids (kg)", "NEC (/9)"), c("l", "l", "r", "r"), "Consultations")
}

rle_rang <- function(x) cumsum(c(TRUE, x[-1] != x[-length(x)]))

#' @export
print.vn_tableau <- function(x, ...) {
  cat(x$titre, "\n\n", sep = "")
  t <- as.matrix(x$donnees)
  if (!is.null(x$entetes)) t <- rbind(x$entetes, t)
  for (j in seq_len(ncol(t))) t[, j] <- formatC(t[, j], width = max(nchar(t[, j])) * if (x$alignement[j] == "l") -1 else 1)
  lignes <- apply(t, 1, function(l) sub(" +$", "", paste(l, collapse = "  ")))
  if (!is.null(x$groupes)) {
    # Un intertitre avant chaque groupe de lignes
    debut <- which(!duplicated(rle_rang(x$groupes)))
    k <- debut + length(lignes) - length(x$groupes)
    lignes[k] <- paste0("\n", x$groupes[debut], "\n", lignes[k])
  }
  cat(lignes, sep = "\n")
  if (length(x$note)) cat("\n", paste(x$note, collapse = "\n"), "\n", sep = "")
  invisible(x)
}

#' @exportS3Method knitr::knit_print
knit_print.vn_tableau <- function(x, ...) {
  if (dans_latex()) return(knitr::asis_output(paste0("\n\n{\\normalcolor\n", paste(vn_latex(x), collapse = "\n"), "\n}\n\n")))
  if (requireNamespace("flextable", quietly = TRUE)) return(knitr::knit_print(vn_flextable(x), ...))
  knitr::asis_output(paste(knitr::kable(x$donnees, col.names = if (is.null(x$entetes)) rep("", ncol(x$donnees)) else x$entetes,
                                        align = x$alignement, format = "pipe"), collapse = "\n"))
}
