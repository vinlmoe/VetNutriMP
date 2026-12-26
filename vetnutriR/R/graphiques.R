# Figures d'un document (ggplot2). Couleurs : palette catégorielle vérifiée pour les daltoniens, dans
# cet ordre ; couleurs d'état réservées au respect des seuils, toujours doublées d'une forme.

FIGURES <- c("poids", "couverture", "energie", "origine", "contributions")
# Figures dont le nom porte un choix : « couverture.CAL+PHOS », « evolution.PROTEINE ». Elles se font à la demande.
FIGURES_A_CHOIX <- c("couverture", "contributions", "evolution")
PALETTE <- c("#257de0", "#f47230", "#00b894", "#f2a600", "#ee7fac", "#008a17", "#6a4ce2", "#ec4647")
ENCRE <- "#191919"
ENCRE_2 <- "#666666"
GRILLE <- "#e4e4e4"

theme_vn <- function(grille = "x") {
  ggplot2::theme_minimal(base_size = 10) + ggplot2::theme(
    text = ggplot2::element_text(colour = ENCRE), axis.text = ggplot2::element_text(colour = ENCRE_2),
    axis.title = ggplot2::element_text(colour = ENCRE_2), panel.grid.minor = ggplot2::element_blank(),
    panel.grid.major = ggplot2::element_line(colour = GRILLE, linewidth = 0.3),
    panel.grid.major.x = if (grepl("x", grille)) NULL else ggplot2::element_blank(),
    panel.grid.major.y = if (grepl("y", grille)) NULL else ggplot2::element_blank(),
    plot.title.position = "plot", plot.caption.position = "plot", plot.title = ggplot2::element_text(face = "bold", size = 11),
    plot.subtitle = ggplot2::element_text(colour = ENCRE_2), plot.caption = ggplot2::element_text(colour = ENCRE_2, hjust = 0, size = 8),
    legend.position = "top", legend.justification = "left", legend.title = ggplot2::element_blank(),
    legend.margin = ggplot2::margin(0, 0, 0, 0), plot.background = ggplot2::element_rect(fill = "white", colour = NA),
    strip.text = ggplot2::element_text(hjust = 0, face = "bold"), plot.margin = ggplot2::margin(6, 16, 6, 6)
  )
}

# Taille conseillée en centimètres, reprise à l'export.
taille <- function(p, largeur, hauteur) { attr(p, "vn_taille") <- c(largeur, hauteur); p }

couper <- function(x, n) vapply(x, function(t) paste(strwrap(t, n), collapse = "\n"), "", USE.NAMES = FALSE)

#' Figures
#'
#' `vn_figure()` donne une figure par son nom ; chaque figure a aussi sa fonction.
#'
#' * `poids` : suivi du poids, avec le poids idéal de la consultation ;
#' * `couverture` : apport de chaque nutriment face aux seuils du référentiel ;
#' * `energie` : part du besoin énergétique couverte par chaque ration ;
#' * `origine` : origine de l'énergie de chaque ration (protéines, lipides, glucides) ;
#' * `contributions` : part de chaque aliment dans les principaux apports ;
#' * `evolution.` suivi d'une clé de [vn_valeurs()] : cette valeur à chaque consultation
#'   (`evolution.besoin`, `evolution.PROTEINE.1000kcal`) ;
#' * `groupes.` suivi d'une comparaison enregistrée et de valeurs : boîtes à moustaches de rations réparties
#'   en groupes (voir [vn_comparer()]).
#'
#' `couverture` et `contributions` acceptent un choix de nutriments, `couverture.CAL+PHOS`.
#'
#' Ce sont des objets ggplot2 : on y ajoute ce qu'on veut avec `+`.
#'
#' @inheritParams vn_valeurs
#' @param nom Nom de la figure ; `"ration2.couverture"` pour une autre ration que la principale.
#' @return Un objet `ggplot`, ou `NULL` si les données manquent (aucune pesée, aucune analyse).
#' @examples
#' vn_exemple()
#' vn_figure("Rex", "poids")
#' vn_graphique_couverture("Rex", consultation = "2025-06-16")
#' @export
vn_figure <- function(dossier = NULL, nom, ...) {
  if (est_groupes(nom)) return(appel_groupes(nom, base_du(dossier, ...), vn_graphique_groupes))
  d <- en_dossier(dossier, ...)
  n <- decomposer(nom, c(FIGURES, "evolution"), "Figure", FIGURES_A_CHOIX)
  nutriments <- if (n$nom != "evolution" && !is.null(n$choix)) nutriments_choisis(n$choix, attr(d, "base"))
  switch(n$nom,
    poids = vn_graphique_poids(d), couverture = graphique_couverture(d, n$ration, nutriments), energie = vn_graphique_energie(d),
    origine = vn_graphique_origine(d), contributions = graphique_contributions(d, n$ration, nutriments),
    evolution = {
      if (is.null(n$choix)) stop("Pr\u00e9cisez la valeur \u00e0 suivre, par exemple \u00ab evolution.besoin \u00bb.", call. = FALSE)
      vn_graphique_evolution(d, n$choix)
    }
  )
}

# « CAL+PHOS » : étiquettes des nutriments, quelle que soit la casse.
nutriments_choisis <- function(choix, base) {
  demandes <- trimws(strsplit(choix, "+", fixed = TRUE)[[1]])
  connus <- les_nutriments(base)$etiquette
  i <- match(toupper(demandes), toupper(connus))
  if (anyNA(i)) stop("Nutriment inconnu : ", paste(demandes[is.na(i)], collapse = ", "), " (voir vn_nutriments()).", call. = FALSE)
  connus[i]
}

#' @rdname vn_figure
#' @export
vn_graphique_poids <- function(dossier, ...) {
  d <- en_dossier(dossier, ...)
  p <- d$pesees
  if (!nrow(p)) return(NULL)
  courbe(data.frame(date = p$date, valeur = p$poids, texte = paste0(poids_lisible(p$poids), "\u00a0kg"), minimum = FALSE),
         paste("Poids de", d$animal$nom), "Poids (kg)", d$consultation$poids_ideal)
}

#' @rdname vn_figure
#' @param cle Clé de la valeur à suivre (voir [vn_valeurs()]) ; celle de la première ration de chaque consultation.
#' @export
vn_graphique_evolution <- function(dossier, cle, ...) {
  d <- en_dossier(dossier, ...)
  graphique_evolution(d, cle, historique(d))
}

# Valeurs de chaque consultation de l'animal.
historique <- function(d) {
  lapply(d$consultations$id, function(id) {
    vn_valeurs(if (id == d$consultation$id) d else suppressMessages(vn_dossier(d$animal$id, id, base = attr(d, "base"))))
  })
}

graphique_evolution <- function(d, cle, historique) {
  # Une consultation sans ration n'a pas toutes les clés
  rangs <- vapply(historique, rang_cle, 0L, cle)
  if (all(is.na(rangs))) stop("Valeur inconnue : \u00ab ", cle, " \u00bb.", suggestion(cle, unique(unlist(lapply(historique, `[[`, "cle")))), call. = FALSE)
  v <- do.call(rbind, Map(function(v, i) v[i, ], historique, rangs))
  v$description <- stats::na.omit(v$description)[1]
  v$unite <- ou_vide(v$unite)
  p <- data.frame(date = d$consultations$date, valeur = v$valeur, texte = v$texte, minimum = startsWith(ou_vide(v$texte), "\u2265"))
  p <- p[!is.na(p$date) & !is.na(p$valeur), ]
  p <- p[order(p$date), ]
  if (!nrow(p)) return(NULL)
  unite <- v$unite[nzchar(v$unite)][1]
  if (!is.na(unite)) {
    # L'unité est sur l'axe
    p$texte <- trimws(sub(unite, "", p$texte, fixed = TRUE), whitespace = "[\\s\u00a0]")
    unite <- sub("/1000[ \u00a0]kcal$", "", unite)
  }
  courbe(p, paste0(v$description[1], ", ", d$animal$nom), paste0(v$description[1], if (!is.na(unite)) paste0(" (", unite, ")")), NA)
}

ou_vide <- function(x) ifelse(is.na(x), "", x)

# Une valeur (`date`, `valeur`, `texte`, `minimum`) au fil du temps, avec un repère horizontal facultatif.
courbe <- function(p, titre, axe, ideal) {
  # Premier poids au-dessus ou au-dessous du point, à l'opposé de la courbe ; dernier poids à droite
  bouts <- p[unique(c(1, nrow(p))), ]
  bouts$texte <- paste0("\u00a0", bouts$texte)
  bouts$h <- c(0.5, -0.12)[seq_len(nrow(bouts))]
  bouts$v <- c(if (nrow(p) > 1 && p$valeur[2] > p$valeur[1]) 2 else -1.1, 0.4)[seq_len(nrow(bouts))]
  g <- ggplot2::ggplot(p, ggplot2::aes(.data$date, .data$valeur))
  if (!is.na(ideal)) {
    g <- g + ggplot2::geom_hline(yintercept = ideal, colour = ENCRE_2, linetype = "dashed", linewidth = 0.5) +
      ggplot2::annotate("label", x = min(p$date), y = ideal, label.size = 0, label.padding = ggplot2::unit(1, "pt"), fill = "white", label = paste0("Poids id\u00e9al : ", nombre(ideal, 2, FALSE), "\u00a0kg"), hjust = 0,
                        vjust = -0.35, size = 3, colour = ENCRE_2)
  }
  # Une seule valeur, ou des valeurs presque égales : l'axe ne grossit pas un écart sans portée
  if (diff(range(p$valeur)) < 0.05 * max(abs(p$valeur))) g <- g + ggplot2::expand_limits(y = mean(p$valeur) * c(0.9, 1.1))
  if (nrow(p) > 1) g <- g + ggplot2::geom_line(colour = PALETTE[1], linewidth = 0.8)
  g <- g + ggplot2::geom_point(data = p[!p$minimum, ], shape = 21, size = 2.8, fill = PALETTE[1], colour = "white", stroke = 0.8) +
    ggplot2::geom_point(data = p[p$minimum, ], shape = 21, size = 2.4, fill = "white", colour = PALETTE[1], stroke = 0.9) +
    ggplot2::geom_text(data = bouts, ggplot2::aes(label = .data$texte, hjust = .data$h, vjust = .data$v), size = 3, colour = ENCRE) +
    ggplot2::scale_y_continuous(labels = function(x) nombre(x, if (max(abs(p$valeur)) < 1) 3 else 2, FALSE), expand = ggplot2::expansion(mult = c(0.08, 0.15))) +
    ggplot2::scale_x_date(labels = etiquettes_dates, expand = ggplot2::expansion(mult = c(max(0.06, 0.008 * nchar(p$texte[1])), if (nrow(p) > 1) 0.03 + 0.016 * nchar(p$texte[nrow(p)]) else 0.06))) +
    ggplot2::labs(title = titre, x = NULL, y = axe,
                  caption = if (any(p$minimum)) "Cercle vide : minimum, la teneur d'un aliment au moins est inconnue.") + theme_vn("y")
  taille(g, 16, 8)
}

etiquettes_dates <- function(x) {
  p <- as.POSIXlt(x)
  court <- c("janv.", "f\u00e9vr.", "mars", "avr.", "mai", "juin", "juil.", "ao\u00fbt", "sept.", "oct.", "nov.", "d\u00e9c.")
  ifelse(is.na(x), NA, paste(court[p$mon + 1], p$year + 1900))
}

#' @rdname vn_figure
#' @export
vn_graphique_couverture <- function(dossier, nutriments = NULL, ...) graphique_couverture(en_dossier(dossier, ...), NULL, nutriments)

graphique_couverture <- function(d, ration, nutriments = NULL) {
  a <- analyse_du(d, ration)
  if (is.null(a)) return(NULL)
  t <- a$nutriments
  t <- t[t$etiquette != "ENERGIE" & (!is.na(t$pct_bas) | !is.na(t$pct_haut)), ]
  if (!is.null(nutriments)) t <- t[t$etiquette %in% nutriments, ]
  vides <- t$nutriment[sans_donnee(t) | t$valeur <= 0]
  t <- t[!sans_donnee(t) & t$valeur > 0, ]
  if (!nrow(t)) return(NULL)
  # Bande conseillée : du seuil bas au seuil haut les plus exigeants. 100 % = seuil bas, ou seuil haut s'il est seul.
  bas <- pmax(t$min, t$optimin, t$maladie_min, na.rm = TRUE)
  haut <- pmin(t$max, t$optimax, t$maladie_max, na.rm = TRUE)
  base <- ifelse(is.na(bas) | bas <= 0, haut, bas)
  t$pct <- t$valeur / base * 100
  t$debut <- ifelse(is.na(bas) | bas <= 0, 0, 100)
  t$fin <- ifelse(is.na(haut), Inf, haut / base * 100)
  incompatible <- t$fin < t$debut   # maximum d'une maladie sous l'optimum du référentiel général
  etat <- texte_statut(t)
  t$etat <- factor(ifelse(etat == "conforme", "conforme", ifelse(t$critique %in% TRUE, "hors min. ou max.", "hors optimum")),
                   c("conforme", "hors optimum", "hors min. ou max."))
  t$etat[etat == "donn\u00e9es incompl\u00e8tes"] <- NA
  t$categorie <- factor(nom_de_code("categories", t$categorie), unique(nom_de_code("categories", t$categorie)))
  t$nom <- paste0(t$nutriment, ifelse(is.na(bas) & !is.na(haut), " *", ""))
  t$nom <- factor(t$nom, rev(unique(t$nom)))
  limites <- c(max(10, min(50, t$pct) / 1.3), min(3000, max(200, t$pct) * 1.3))
  graduations <- c(10, 25, 50, 100, 200, 400, 800, 1600, 3000)
  graduations <- graduations[graduations >= limites[1] & graduations <= limites[2]]
  borner <- function(x) pmin(pmax(x, limites[1]), limites[2])
  incomplets <- t[is.na(t$etat), ]
  complets <- t[!is.na(t$etat), ]
  notes <- c(
    "100 % = seuil bas le plus exigeant (* seuil haut, seul fix\u00e9). Bande : intervalle conseill\u00e9.",
    if (nrow(incomplets)) "Cercle vide : apport au moins \u00e9gal \u00e0 cette valeur, la teneur d'un aliment est inconnue.",
    if (any(t$pct < limites[1] | t$pct > limites[2])) "Point sur le bord : valeur hors de l'\u00e9chelle.",
    if (any(incompatible)) paste0("Maximum de la maladie inf\u00e9rieur au seuil bas g\u00e9n\u00e9ral : ", paste(t$nutriment[incompatible], collapse = ", "), "."),
    if (length(vides)) paste0("Sans donn\u00e9e dans les aliments : ", paste(vides, collapse = ", "), ".")
  )
  r <- d$rations$nom[rang_ration(d, ration)]
  g <- ggplot2::ggplot(t, ggplot2::aes(y = .data$nom)) +
    ggplot2::geom_linerange(ggplot2::aes(xmin = borner(pmin(.data$debut, .data$fin)), xmax = borner(pmax(.data$debut, .data$fin))),
                            colour = "#cce3fd", linewidth = 2.6) +
    ggplot2::geom_vline(xintercept = 100, colour = ENCRE_2, linetype = "dashed", linewidth = 0.4) +
    ggplot2::geom_point(data = complets, ggplot2::aes(x = borner(.data$pct), fill = .data$etat, shape = .data$etat), size = 2.6,
                        colour = "white", stroke = 0.5, show.legend = TRUE) +
    ggplot2::geom_point(data = incomplets, ggplot2::aes(x = borner(.data$pct)), shape = 1, size = 2.2, colour = ENCRE_2, stroke = 0.8) +
    ggplot2::scale_x_log10(breaks = graduations, labels = function(x) paste0(nombre(x, 0), "\u00a0%"), limits = limites, expand = ggplot2::expansion(mult = 0.02),
                           guide = ggplot2::guide_axis(check.overlap = TRUE)) +
    ggplot2::scale_fill_manual(values = c("#0aac23", "#f18a59", "#dc3c3d"), drop = FALSE) +
    ggplot2::scale_shape_manual(values = c(21, 24, 22), drop = FALSE) +
    ggplot2::facet_grid(rows = ggplot2::vars(.data$categorie), scales = "free_y", space = "free_y", switch = "y") +
    ggplot2::labs(title = "Apports face aux seuils du r\u00e9f\u00e9rentiel", subtitle = paste0("Ration \u00ab\u00a0", r, "\u00a0\u00bb, ", a$bilan$referentiel),
                  x = "Apport, en % du seuil bas (\u00e9chelle logarithmique)", y = NULL, caption = paste(couper(notes, 115), collapse = "\n")) +
    theme_vn("x") + ggplot2::theme(strip.placement = "outside", strip.text.y.left = ggplot2::element_text(angle = 0, hjust = 0, vjust = 1, size = 8),
                                   panel.spacing.y = ggplot2::unit(4, "pt"))
  taille(g, 16, min(24, 5.5 + 0.42 * nrow(t)))
}

#' @rdname vn_figure
#' @export
vn_graphique_energie <- function(dossier, ...) {
  d <- en_dossier(dossier, ...)
  b <- do.call(rbind, lapply(d$analyses, function(a) a$bilan))
  b <- b[!is.na(b$couverture), ]
  if (is.null(b) || !nrow(b)) return(NULL)
  b$nom <- factor(couper(b$ration, 28), rev(unique(couper(b$ration, 28))))
  b$texte <- paste0(nombre(b$couverture, 0), "\u00a0%")
  b$detail <- paste0(nombre(b$apport, 0), " kcal pour ", nombre(b$besoin, 0))
  g <- ggplot2::ggplot(b, ggplot2::aes(.data$couverture, .data$nom)) +
    ggplot2::geom_col(fill = PALETTE[1], width = 0.45) +
    ggplot2::geom_vline(xintercept = 100, colour = ENCRE_2, linetype = "dashed", linewidth = 0.5) +
    ggplot2::geom_text(ggplot2::aes(label = .data$texte), hjust = ifelse(b$couverture > 20, 1.2, -0.3), size = 3.2, colour = ifelse(b$couverture > 20, "white", ENCRE)) +
    ggplot2::scale_x_continuous(labels = function(x) paste0(nombre(x, 0), "\u00a0%"), limits = c(0, max(125, b$couverture * 1.15)),
                                breaks = seq(0, 1000, if (max(b$couverture) > 200) 50 else 25), expand = ggplot2::expansion(mult = c(0, 0))) +
    ggplot2::scale_y_discrete(labels = function(x) paste0(x, "\n", b$detail[match(x, b$nom)])) +
    ggplot2::labs(title = "\u00c9nergie apport\u00e9e par la ration", subtitle = "Trait : besoin \u00e9nerg\u00e9tique total (100 %)", x = "Part du besoin", y = NULL) + theme_vn("x")
  taille(g, 16, 3.2 + 1.3 * nrow(b))
}

#' @rdname vn_figure
#' @export
vn_graphique_origine <- function(dossier, ...) {
  d <- en_dossier(dossier, ...)
  # Coefficients de l'application : 3,5 kcal/g de protéines et de glucides, 8,5 kcal/g de lipides
  coefs <- c(PROTEINE = 3.5, LIPIDE = 8.5, ENA = 3.5)
  t <- do.call(rbind, lapply(seq_along(d$analyses), function(i) {
    x <- d$analyses[[i]]$nutriments
    x <- ou_zero(x$valeur[match(names(coefs), x$etiquette)]) * coefs
    if (sum(x) > 0) data.frame(ration = d$rations$nom[i], part = x / sum(x) * 100, origine = c("Prot\u00e9ines", "Lipides", "Glucides (ENA)"))
  }))
  if (is.null(t)) return(NULL)
  taille(barres_empilees(t, "ration", "origine", PALETTE[1:3], "Origine de l'\u00e9nergie", "Part de l'\u00e9nergie"), 16, 3.6 + 1.1 * length(unique(t$ration)))
}

#' @rdname vn_figure
#' @param nutriments Étiquettes des nutriments à montrer (voir [vn_nutriments()]).
#' @export
vn_graphique_contributions <- function(dossier, nutriments = NULL, ...) graphique_contributions(en_dossier(dossier, ...), NULL, nutriments)

graphique_contributions <- function(d, ration, nutriments) {
  a <- analyse_du(d, ration)
  if (is.null(a)) return(NULL)
  if (is.null(nutriments)) nutriments <- c("ENERGIE", "PROTEINE", "LIPIDE", "ENA", "CELLULOSE", "CAL", "PHOS", "NA", "K", "ZN", "O6", "O3")
  c <- a$contributions[a$contributions$etiquette %in% nutriments, ]
  if (!nrow(c)) return(NULL)
  c$aliment[is.na(c$aliment)] <- "Aliment sans nom"
  # Couleur d'un aliment : sa place dans la ration. Au-delà de huit, les moins énergétiques sont réunis.
  aliments <- unique(d$aliments$aliment[d$aliments$ration_id == d$rations$id[rang_ration(d, ration)]])
  aliments <- aliments[aliments %in% c$aliment]
  if (length(aliments) > 8) {
    e <- a$contributions[a$contributions$etiquette == "ENERGIE", ]
    poids <- vapply(aliments, function(x) sum(e$part[e$aliment %in% x]), 0)
    gardes <- aliments[aliments %in% aliments[order(-poids)][1:7]]
    c$aliment[!c$aliment %in% gardes] <- "Autres aliments"
    aliments <- c(gardes, "Autres aliments")
  }
  n <- a$nutriments
  c$nom <- n$nutriment[match(c$etiquette, n$etiquette)]
  t <- stats::aggregate(part ~ nom + aliment, c, sum)
  t$nom <- factor(t$nom, unique(n$nutriment[match(nutriments, n$etiquette)]))
  t$aliment <- factor(t$aliment, aliments)
  t <- t[order(t$nom, t$aliment), ]
  r <- d$rations$nom[rang_ration(d, ration)]
  couleurs <- PALETTE[seq_along(aliments)]
  if ("Autres aliments" %in% aliments) couleurs[length(aliments)] <- "#9c9c9c"
  g <- barres_empilees(t, "nom", "aliment", couleurs, "Part de chaque aliment dans les apports", "Part de l'apport",
                       paste0("Ration \u00ab\u00a0", r, "\u00a0\u00bb"))
  taille(g, 16, 4 + 0.7 * length(unique(t$nom)) + 0.5 * ceiling(length(aliments) / 2))
}

# Barres horizontales de 100 %, une couleur par série, part écrite dans les segments assez larges.
barres_empilees <- function(t, ligne, serie, couleurs, titre, axe, sous_titre = NULL) {
  t$ligne <- factor(t[[ligne]], rev(unique(as.character(t[[ligne]]))))
  t$serie <- factor(t[[serie]], if (is.factor(t[[serie]])) levels(t[[serie]]) else unique(t[[serie]]))
  # Texte blanc ou noir selon la clarté du fond
  rgb <- grDevices::col2rgb(couleurs) / 255
  clair <- colSums(rgb * c(0.299, 0.587, 0.114)) > 0.45
  t$encre <- ifelse(clair[as.integer(t$serie)], ENCRE, "white")
  t$texte <- ifelse(t$part >= 7, paste0(nombre(t$part, 0), "\u00a0%"), "")
  ggplot2::ggplot(t, ggplot2::aes(.data$part, .data$ligne, fill = .data$serie)) +
    ggplot2::geom_col(width = 0.62, colour = "white", linewidth = 0.6, position = ggplot2::position_stack(reverse = TRUE)) +
    ggplot2::geom_text(ggplot2::aes(label = .data$texte, group = .data$serie), colour = t$encre, size = 2.9,
                       position = ggplot2::position_stack(vjust = 0.5, reverse = TRUE)) +
    ggplot2::scale_fill_manual(values = couleurs, labels = function(x) couper(x, 45), drop = FALSE) +
    ggplot2::scale_x_continuous(labels = function(x) paste0(nombre(x, 0), "\u00a0%"), expand = ggplot2::expansion(mult = c(0, 0.02))) +
    ggplot2::guides(fill = ggplot2::guide_legend(ncol = min(3, if (max(nchar(levels(t$serie))) > 28) 2 else 3), byrow = TRUE)) +
    ggplot2::labs(title = titre, subtitle = sous_titre, x = axe, y = NULL) + theme_vn("x") +
    ggplot2::theme(legend.key.size = ggplot2::unit(9, "pt"))
}

#' @importFrom ggplot2 .data
NULL

# Écrit une figure à sa taille conseillée ; PDF vectoriel ou image selon l'extension.
ecrire_figure <- function(g, fichier, echelle = 1) {
  t <- attr(g, "vn_taille")
  if (is.null(t)) t <- c(16, 9)
  # « cairo » garde les accents et les symboles ; sans lui (certains Mac), le PDF ordinaire suffit au français
  appareil <- if (grepl("\\.pdf$", fichier) && capabilities("cairo")) grDevices::cairo_pdf else NULL
  suppressWarnings(ggplot2::ggsave(fichier, g, device = appareil, width = t[1] * echelle, height = t[2] * echelle, units = "cm", dpi = 300, bg = "white"))
  invisible(fichier)
}
