# Comparaison de rations réparties en groupes : boîtes à moustaches et tableau. Une comparaison enregistrée s'appelle
# ensuite d'un document (« groupes.<clé>.<valeurs> »). Elle ne contient que des identifiants de rations, dans le dossier
# de R de l'utilisateur : la base reste en lecture seule.

# Valeurs d'une ration qui ne sont pas des nutriments : colonne du bilan, description, unité.
VALEURS_GROUPES <- list(
  energie = c("apport", "\u00c9nergie apport\u00e9e", "kcal/j"), couverture = c("couverture", "Couverture du besoin", "%"),
  densite = c("densite", "Densit\u00e9 \u00e9nerg\u00e9tique", "kcal/kg"), quantite = c("quantite", "Quantit\u00e9 par jour", "g/j"),
  besoin = c("besoin", "Besoin \u00e9nerg\u00e9tique total", "kcal/j"), coefficient = c("coefficient", "Coefficient global (K)", "")
)
# Fin d'une clé de nutriment : `PROTEINE.densite`.
EXPRESSIONS_GROUPES <- c("Pour 1000 kcal de ration" = "densite", "Pour 1000 kcal d'entretien" = "1000kcal", "Par jour" = "jour",
                         "Par kg" = "kg", "Par kg m\u00e9tabolique" = "kg_metabolique")
GROUPES_MAX <- length(PALETTE)
VALEURS_MAX <- 12L
# En dessous, les quartiles n'ont pas de sens : les points seuls.
BOITE_MIN <- 3L

#' Comparer des rations par groupes
#'
#' Répartit des rations en groupes, d'un ou de plusieurs animaux, pour comparer leurs valeurs par des
#' boîtes à moustaches ([vn_graphique_groupes()]) ou un tableau ([vn_tableau_groupes()]). La fenêtre de
#' [vn_choisir()] fait la même chose, onglet « Groupes ».
#'
#' Avec un `nom`, la comparaison est enregistrée et s'appelle ensuite d'un document comme une autre
#' figure ou un autre tableau, sous le nom `groupes.<clé>.<valeurs>` :
#' `\\vnfigure{groupes.croquettes-menagere.PROTEINE.densite+CAL.densite}` en LaTeX,
#' `{{figure:groupes.croquettes-menagere.energie}}` dans un modèle Word. Seuls les identifiants des rations
#' sont gardés, dans le dossier de R (`tools::R_user_dir("vetnutriR")`) : les valeurs sont relues dans la
#' base à chaque fois.
#'
#' @param groupes Liste nommée, un élément par groupe : des lignes de [vn_rations()], des identifiants de
#'   rations, ou des noms d'animaux (la ration principale de leur dernière consultation). Ou bien des
#'   lignes de [vn_rations()] avec une colonne `groupe`.
#' @param nom Nom sous lequel enregistrer la comparaison ; un nom déjà pris est remplacé.
#' @inheritParams vn_animaux
#' @return Un objet `vn_comparaison` : `nom`, `cle` (`NULL` sans nom), `groupes` (identifiants des rations).
#' @examples
#' vn_exemple()
#' r <- vn_rations()
#' c <- vn_comparer(list(
#'   "Avant" = subset(r, date < as.Date("2025-07-01")),
#'   "Apr\u00e8s" = subset(r, date >= as.Date("2025-07-01"))
#' ))
#' vn_graphique_groupes(c, c("energie", "PROTEINE.densite", "CAL.densite"))
#' @export
vn_comparer <- function(groupes, nom = NULL, base = NULL) {
  base <- la_base(base)
  if (is.data.frame(groupes)) {
    if (!all(c("id", "groupe") %in% names(groupes))) stop("Ce tableau n'a pas de colonne `groupe` (ou pas celle des identifiants, `id`).", call. = FALSE)
    groupes <- groupes[!is.na(groupes$groupe), ]
    groupes <- split(groupes$id, factor(groupes$groupe, if (is.factor(groupes$groupe)) levels(groupes$groupe) else unique(groupes$groupe)), drop = TRUE)
  }
  if (!is.list(groupes) || !length(groupes) || is.null(names(groupes)) || any(!nzchar(names(groupes))) || anyDuplicated(names(groupes))) {
    stop("`groupes` attend une liste dont chaque \u00e9l\u00e9ment a un nom diff\u00e9rent, celui du groupe.", call. = FALSE)
  }
  if (length(groupes) > GROUPES_MAX) stop(GROUPES_MAX, " groupes au plus.", call. = FALSE)
  connues <- vn_rations(base = base)$id
  groupes <- lapply(groupes, function(g) {
    if (is.data.frame(g)) g <- g$id
    if (!length(g)) stop("Un groupe n'a aucune ration.", call. = FALSE)
    unique(vapply(as.character(g), function(x) {
      if (x %in% connues) return(x)
      d <- suppressMessages(vn_dossier(x, base = base))
      if (!nrow(d$rations)) stop("Pas de ration \u00e0 la derni\u00e8re consultation de ", d$animal$nom, ".", call. = FALSE)
      d$rations$id[d$principale]
    }, "", USE.NAMES = FALSE))
  })
  c <- nouvelle_comparaison(nom, if (!is.null(nom)) cle_comparaison(nom), groupes, base)
  if (!is.null(nom)) enregistrer_comparaison(c)
  c
}

nouvelle_comparaison <- function(nom, cle, groupes, base) structure(list(nom = nom, cle = cle, groupes = groupes), class = "vn_comparaison", base = base)

#' Comparaisons enregistrées
#'
#' `vn_comparaisons()` en donne la liste, `vn_comparaison()` en relit une, `vn_oublier_comparaison()` la
#' supprime (les documents qui l'appellent ne pourront plus être mis à jour).
#'
#' @param cle Clé ou nom de la comparaison.
#' @inheritParams vn_animaux
#' @return `vn_comparaisons()` : un `data.frame`, `cle`, `nom`, `groupes`, `rations` (nombre). `vn_comparaison()` : un
#'   objet `vn_comparaison` (voir [vn_comparer()]).
#' @examples
#' vn_comparaisons()
#' @export
vn_comparaisons <- function() {
  l <- lire_comparaisons()
  data.frame(cle = vapply(l, `[[`, "", "cle"), nom = vapply(l, `[[`, "", "nom"), groupes = vapply(l, function(c) length(c$groupes), 0L),
             rations = vapply(l, function(c) sum(lengths(c$groupes)), 0L))
}

#' @rdname vn_comparaisons
#' @export
vn_comparaison <- function(cle, base = NULL) {
  l <- lire_comparaisons()
  i <- rang_comparaison(l, cle)
  if (is.na(i)) {
    stop("Comparaison inconnue : \u00ab ", cle, " \u00bb.", if (length(l)) paste0(" Enregistr\u00e9es : ", paste(vapply(l, `[[`, "", "cle"), collapse = ", "), "."), call. = FALSE)
  }
  nouvelle_comparaison(l[[i]]$nom, l[[i]]$cle, l[[i]]$groupes, la_base(base))
}

#' @rdname vn_comparaisons
#' @export
vn_oublier_comparaison <- function(cle) {
  l <- lire_comparaisons()
  i <- rang_comparaison(l, cle)
  if (is.na(i)) stop("Comparaison inconnue : \u00ab ", cle, " \u00bb.", call. = FALSE)
  ecrire_comparaisons(l[-i])
  invisible(NULL)
}

rang_comparaison <- function(l, cle) {
  i <- match(tolower(cle), vapply(l, `[[`, "", "cle"))
  if (is.na(i)) match(normaliser(cle), normaliser(vapply(l, `[[`, "", "nom"))) else i
}

# « Croquettes / ménagère » : croquettes-menagere. Ni espace ni point : la clé s'écrit dans un document.
cle_comparaison <- function(nom) {
  cle <- substr(gsub("^-+|-+$", "", gsub("[^a-z0-9]+", "-", normaliser(nom))), 1, 40)
  if (nzchar(cle)) cle else "comparaison"
}

fichier_comparaisons <- function() file.path(tools::R_user_dir("vetnutriR", "data"), "comparaisons.json")

lire_comparaisons <- function() {
  f <- fichier_comparaisons()
  if (!file.exists(f)) return(list())
  l <- tryCatch(jsonlite::fromJSON(f, simplifyVector = FALSE), error = function(e) stop("Fichier des comparaisons illisible : ", f, call. = FALSE))
  lapply(l, function(c) list(cle = c$cle, nom = c$nom, groupes = stats::setNames(lapply(c$groupes, function(g) as.character(unlist(g$rations))), vapply(c$groupes, `[[`, "", "nom"))))
}

ecrire_comparaisons <- function(l) {
  f <- fichier_comparaisons()
  dir.create(dirname(f), recursive = TRUE, showWarnings = FALSE)
  l <- lapply(unname(l), function(c) list(cle = c$cle, nom = c$nom, groupes = unname(Map(function(nom, r) list(nom = nom, rations = I(r)), names(c$groupes), c$groupes))))
  # À côté puis à sa place : une coupure ne laisse pas un fichier à moitié écrit
  provisoire <- paste0(f, ".nouveau")
  ecrire(jsonlite::toJSON(l, auto_unbox = TRUE, pretty = TRUE), provisoire)
  if (!file.rename(provisoire, f)) stop("Impossible d'\u00e9crire ", f, call. = FALSE)
}

enregistrer_comparaison <- function(c) {
  l <- lire_comparaisons()
  i <- match(c$cle, vapply(l, `[[`, "", "cle"), length(l) + 1L)
  l[[i]] <- c[c("cle", "nom", "groupes")]
  ecrire_comparaisons(l)
}

#' @export
print.vn_comparaison <- function(x, ...) {
  cat("Comparaison de rations", if (!is.null(x$nom)) paste0(" \u00ab ", x$nom, " \u00bb (cl\u00e9 ", x$cle, ")"), "\n", sep = "")
  cat(paste0("  ", names(x$groupes), " : ", lengths(x$groupes), " ration", ifelse(lengths(x$groupes) > 1, "s", "")), sep = "\n")
  invisible(x)
}

#' Graphique, tableau et données d'une comparaison
#'
#' `vn_graphique_groupes()` trace une boîte à moustaches par groupe et par valeur, chaque ration étant aussi
#' montrée par un point ; un groupe de moins de trois rations n'a que ses points. Les moustaches vont
#' jusqu'aux rations situées à moins de 1,5 fois la hauteur de la boîte. `vn_tableau_groupes()` donne
#' l'effectif, la médiane, les quartiles et l'étendue ; `vn_donnees_groupes()`, la valeur de chaque ration,
#' pour vos propres calculs.
#'
#' Les valeurs : `energie`, `couverture`, `densite`, `quantite`, `besoin`, `coefficient`, ou un nutriment
#' (voir [vn_nutriments()]) suivi de la façon de l'exprimer :
#'
#' * `PROTEINE.densite` : pour 1000 kcal apportées par la ration ;
#' * `PROTEINE.1000kcal` : pour 1000 kcal du besoin d'entretien, comme dans l'application ;
#' * `PROTEINE.kg`, `PROTEINE.kg_metabolique` : par kg de poids, de poids métabolique ;
#' * `PROTEINE` : par jour.
#'
#' Une ration dont un aliment n'a pas de teneur connue est montrée par un cercle vide : sa valeur est un
#' minimum. Deux rations d'un même animal ne sont pas indépendantes : en tenir compte dans un test
#' statistique.
#'
#' @param comparaison Comparaison de [vn_comparer()], ou nom d'une comparaison enregistrée.
#' @param valeurs Valeurs à comparer, 12 au plus ; `"energie+PROTEINE.densite"` s'accepte aussi.
#' @inheritParams vn_animaux
#' @return Un objet `ggplot` ; un `vn_tableau` ; un `data.frame` (`groupe`, `ration_id`, `animal`, `date`, `ration`,
#'   `cle`, `description`, `valeur`, `unite`, `complet`).
#' @examples
#' vn_exemple()
#' c <- vn_comparer(list("Chiens" = "Rex", "Chats" = "Mina"))
#' vn_tableau_groupes(c, "PROTEINE.densite+LIPIDE.densite")
#' vn_donnees_groupes(c, "energie")
#' @export
vn_graphique_groupes <- function(comparaison, valeurs, base = NULL) {
  c <- en_comparaison(comparaison, base)
  graphique_groupes(donnees_groupes(c, valeurs), c$nom)
}

#' @rdname vn_graphique_groupes
#' @export
vn_tableau_groupes <- function(comparaison, valeurs, base = NULL) {
  c <- en_comparaison(comparaison, base)
  tableau_groupes(donnees_groupes(c, valeurs), c$nom)
}

#' @rdname vn_graphique_groupes
#' @export
vn_donnees_groupes <- function(comparaison, valeurs, base = NULL) {
  t <- donnees_groupes(en_comparaison(comparaison, base), valeurs)
  if (length(attr(t, "note"))) message(paste(attr(t, "note"), collapse = "\n"))
  attr(t, "note") <- NULL
  t
}

en_comparaison <- function(x, base) if (inherits(x, "vn_comparaison")) x else vn_comparaison(x, base)

# « groupes.croquettes-menagere.PROTEINE.densite+CAL.densite » : figure ou tableau appelé d'un document.
est_groupes <- function(nom) length(nom) == 1 && grepl("^groupes\\.", nom, ignore.case = TRUE)
appel_groupes <- function(nom, base, fonction) {
  m <- regmatches(nom, regexec("^groupes\\.([^.]+)\\.(.+)$", nom, ignore.case = TRUE))[[1]]
  if (!length(m)) stop("Pr\u00e9cisez les valeurs \u00e0 comparer, par exemple \u00ab ", sub("\\.$", "", nom), ".energie \u00bb.", call. = FALSE)
  fonction(vn_comparaison(m[2], base), m[3])
}

# Colonne du bilan ou nutriment, et expression, de chaque valeur demandée.
lire_valeurs_groupes <- function(valeurs, base) {
  demandees <- trimws(unlist(strsplit(valeurs, "+", fixed = TRUE)))
  demandees <- demandees[nzchar(demandees)]
  if (!length(demandees)) stop("Aucune valeur \u00e0 comparer.", call. = FALSE)
  n <- les_nutriments(base)
  l <- do.call(rbind, lapply(demandees, function(v) {
    if (tolower(v) %in% names(VALEURS_GROUPES)) return(data.frame(cle = tolower(v), nutriment = NA_character_, expression = NA_character_))
    parts <- strsplit(v, ".", fixed = TRUE)[[1]]
    i <- match(toupper(parts[1]), toupper(n$etiquette))
    e <- if (length(parts) == 1) "jour" else tolower(parts[2])
    if (is.na(i) || length(parts) > 2 || !e %in% EXPRESSIONS_GROUPES) {
      stop("Valeur inconnue : \u00ab ", v, " \u00bb.", suggestion(sub("\\..*", "", v), c(names(VALEURS_GROUPES), n$etiquette)), call. = FALSE)
    }
    # Un rapport (Ca/P) ne s'exprime que d'une façon
    if (n$rapport[i]) e <- "jour"
    data.frame(cle = paste0(n$etiquette[i], if (e != "jour") paste0(".", e)), nutriment = n$etiquette[i], expression = e)
  }))
  l <- l[!duplicated(l$cle), ]
  if (nrow(l) > VALEURS_MAX) stop(VALEURS_MAX, " valeurs au plus dans une comparaison.", call. = FALSE)
  l
}

# Analyses des rations demandées, gardées tant que la base ne change pas.
analyses_gardees <- function(ids, base) {
  base <- la_base(base)
  cle <- function(id) paste0(rep("analyse.", length(id)), id)
  manquantes <- ids[!vapply(cle(ids), exists, NA, envir = base$cache, inherits = FALSE)]
  if (length(manquantes)) {
    r <- vn_rations(base = base)
    r <- r[r$id %in% manquantes, ]
    # Les rations d'un troupeau ne sont pas analysées
    r <- r[!r$animal_id %in% DBI::dbGetQuery(base$con, "SELECT uuid FROM ANIMALS WHERE herdTypesJson IS NOT NULL")$uuid, ]
    a <- if (nrow(r)) analyses_de(unique(r$animal_id), base, r$id)
    for (id in names(a)) assign(cle(id), a[[id]], envir = base$cache)
  }
  presentes <- ids[vapply(cle(ids), exists, NA, envir = base$cache, inherits = FALSE)]
  stats::setNames(lapply(cle(presentes), get, envir = base$cache), presentes)
}

donnees_groupes <- function(comparaison, valeurs) {
  base <- la_base(attr(comparaison, "base"))
  v <- lire_valeurs_groupes(valeurs, base)
  ids <- unique(unlist(comparaison$groupes))
  analyses <- analyses_gardees(ids, base)
  absentes <- setdiff(ids, names(analyses))
  if (!length(analyses)) stop("Aucune ration de cette comparaison n'est analysable dans cette base.", call. = FALSE)
  par_ration <- lapply(analyses, function(a) {
    expressions <- unique(stats::na.omit(v$expression))
    t <- stats::setNames(lapply(expressions, function(e) exprimer(a, e)), expressions)
    do.call(rbind, lapply(seq_len(nrow(v)), function(k) {
      if (is.na(v$nutriment[k])) {
        x <- VALEURS_GROUPES[[v$cle[k]]]
        return(data.frame(cle = v$cle[k], description = x[2], valeur = as.numeric(a$bilan[[x[1]]]), unite = x[3], complet = TRUE))
      }
      n <- t[[v$expression[k]]]
      i <- match(v$nutriment[k], n$etiquette)
      if (is.na(i) || sans_donnee(n[i, ])) return(NULL)
      data.frame(cle = v$cle[k], description = n$nutriment[i], valeur = n$valeur[i], unite = n$unite[i], complet = n$complet[i] | n$rapport[i])
    }))
  })
  t <- do.call(rbind, Map(function(groupe, rations) {
    do.call(rbind, lapply(intersect(rations, names(analyses)), function(id) {
      x <- par_ration[[id]]
      b <- analyses[[id]]$bilan
      if (length(x)) cbind(data.frame(groupe = groupe, ration_id = id, animal = b$animal, date = b$date, ration = b$ration), x)
    }))
  }, names(comparaison$groupes), comparaison$groupes))
  t <- t[is.finite(t$valeur), ]
  t$groupe <- factor(t$groupe, names(comparaison$groupes))
  t$cle <- factor(t$cle, v$cle)
  t <- ranger(t, order(t$cle, t$groupe))
  sans <- setdiff(v$cle, t$cle)
  attr(t, "note") <- c(
    if (length(absentes)) paste0(length(absentes), if (length(absentes) > 1) " rations non compt\u00e9es" else " ration non compt\u00e9e", " (absente de la base, ou ration d'un troupeau)."),
    if (length(sans)) paste0("Sans donn\u00e9e dans les aliments : ", paste(sans, collapse = ", "), ".")
  )
  t
}

# Unité de la valeur, en tête de son graphique ou de son tableau.
intitule_valeur <- function(description, unite) ifelse(nzchar(unite), paste0(description, " (", unite, ")"), description)

graphique_groupes <- function(t, nom) {
  if (!nrow(t)) return(NULL)
  t$panneau <- intitule_valeur(t$description, t$unite)
  t$panneau <- factor(t$panneau, unique(t$panneau))
  t$x <- as.integer(t$groupe) + decalages(t)
  n <- stats::aggregate(valeur ~ groupe + panneau, t, length)
  assez <- paste(t$groupe, t$panneau) %in% paste(n$groupe, n$panneau)[n$valeur >= BOITE_MIN]
  groupes <- levels(t$groupe)
  panneaux <- nlevels(t$panneau)
  colonnes <- max(1, min(panneaux, floor(16 / (1.2 + 1.7 * length(groupes)))))
  couleurs <- PALETTE[seq_along(groupes)]
  # Largeur d'un nom de groupe sous l'axe, en caractères
  place <- max(8, floor((16 / colonnes - 1.2) / length(groupes) / 0.19))
  notes <- c(
    paste0("Un point par ration.", if (any(assez)) " Bo\u00eete : quartiles et m\u00e9diane ; moustaches : 1,5 hauteur de bo\u00eete au plus."),
    if (any(!t$complet)) "Cercle vide : minimum, la teneur d'un aliment au moins est inconnue.",
    attr(t, "note")
  )
  g <- ggplot2::ggplot(t, ggplot2::aes(.data$groupe, .data$valeur, colour = .data$groupe))
  if (any(assez)) {
    g <- g + ggplot2::geom_boxplot(data = t[assez, ], ggplot2::aes(fill = .data$groupe), width = 0.62, linewidth = 0.45, outlier.shape = NA, alpha = 0.18, show.legend = FALSE)
  }
  g <- g + ggplot2::geom_point(data = t[t$complet, ], ggplot2::aes(x = .data$x, fill = .data$groupe), shape = 21, size = 2.1, colour = "white", stroke = 0.4) +
    ggplot2::geom_point(data = t[!t$complet, ], ggplot2::aes(x = .data$x), shape = 21, size = 1.8, fill = "white", stroke = 0.8) +
    # Fond blanc : une ligne de la grille ne barre pas l'effectif
    ggplot2::geom_label(data = n, ggplot2::aes(y = -Inf, label = paste0("n = ", .data$valeur)), vjust = -0.15, size = 2.6, colour = ENCRE_2, fill = "white", label.size = 0,
                        label.padding = ggplot2::unit(1.5, "pt")) +
    ggplot2::scale_x_discrete(limits = groupes, labels = function(x) couper(x, place)) +
    ggplot2::scale_y_continuous(labels = graduations_lisibles, expand = ggplot2::expansion(mult = c(0.17, 0.06))) +
    ggplot2::scale_colour_manual(values = couleurs, limits = groupes) + ggplot2::scale_fill_manual(values = couleurs, limits = groupes) +
    ggplot2::facet_wrap(ggplot2::vars(.data$panneau), scales = "free_y", ncol = colonnes, labeller = ggplot2::as_labeller(function(x) couper(x, max(20, floor(76 / colonnes))))) +
    ggplot2::labs(title = if (is.null(nom)) "Comparaison de rations" else nom, x = NULL, y = NULL, caption = paste(couper(notes, 115), collapse = "\n")) +
    theme_vn("y") + ggplot2::theme(legend.position = "none", axis.text.x = ggplot2::element_text(colour = ENCRE), panel.spacing = ggplot2::unit(12, "pt"))
  rangees <- ceiling(panneaux / colonnes)
  taille(g, 16, 2.6 + rangees * min(5.6, max(3.6, 21.5 / rangees)))
}

# Points de même hauteur écartés côte à côte ; toujours pareil, pour qu'une figure relue ne change que si les valeurs changent.
decalages <- function(t) {
  etendues <- tapply(t$valeur, t$panneau, function(x) diff(range(x)))[as.character(t$panneau)]
  tranche <- ifelse(etendues > 0, floor(t$valeur / (etendues / 22)), 0)
  rang <- function(x) seq_along(x) - (length(x) + 1) / 2
  effectif <- stats::ave(t$valeur, t$panneau, t$groupe, tranche, FUN = length)
  stats::ave(t$valeur, t$panneau, t$groupe, tranche, FUN = rang) * pmin(0.11, 0.56 / pmax(1, effectif - 1))
}

# Même nombre de décimales sur tout l'axe.
graduations_lisibles <- function(x) {
  pas <- diff(sort(unique(x[!is.na(x)])))
  nombre(x, if (length(pas)) max(0, ceiling(-log10(min(pas)) - 1e-9)) else NULL)
}

tableau_groupes <- function(t, nom) {
  if (!nrow(t)) return(NULL)
  l <- do.call(rbind, lapply(split(t, list(t$groupe, t$cle), drop = TRUE), function(x) {
    q <- stats::quantile(x$valeur, c(0, 0.25, 0.5, 0.75, 1), names = FALSE)
    entre <- function(a, b) paste(nombre(q[a]), "\u00e0", nombre(q[b]))
    data.frame(groupe = as.character(x$groupe[1]), n = nrow(x), mediane = paste0(nombre(q[3]), if (any(!x$complet)) "\u00a0*"), quartiles = if (nrow(x) >= BOITE_MIN) entre(2, 4) else NA,
               etendue = if (nrow(x) > 1) entre(1, 5) else NA, intitule = intitule_valeur(x$description[1], x$unite[1]))
  }))
  nouveau_tableau(l[c("groupe", "n", "mediane", "quartiles", "etendue")], c("Groupe", "Rations", "M\u00e9diane", "Quartiles", "\u00c9tendue"), c("l", "r", "r", "r", "r"),
                  if (is.null(nom)) "Comparaison de rations" else nom, groupes = l$intitule,
                  note = c(if (any(!t$complet)) "* Des rations n'ont qu'une valeur minimale : la teneur d'un aliment au moins est inconnue.", attr(t, "note")))
}

# --- Onglet « Groupes » de la fenêtre ---

# La comparaison en cours s'enregistre à chaque changement : ce qui est inséré peut toujours être relu.
groupes_serveur <- function(input, output, session, permis, base, consultations, trouves, mode) {
  # `cle` vide : pas encore enregistrée
  etat <- shiny::reactiveValues(cle = "", nom = "", groupes = list(), liste = 0L)
  courant <- NULL
  # Celles d'un troupeau ne sont pas analysées
  toutes <- shiny::reactive({
    permis()
    a <- vn_animaux(base = base)
    r <- vn_rations(base = base)
    r[!r$animal_id %in% a$id[a$troupeau], ]
  })
  aliments <- shiny::reactive({
    a <- vn_ration_aliments(base = base)
    tapply(ou_vide(a$aliment), a$ration_id, paste, collapse = " ")
  })

  # Comparaisons enregistrées qui ont au moins une ration dans cette base
  enregistrees <- shiny::reactive({
    etat$liste
    Filter(function(c) any(unlist(c$groupes) %in% toutes()$id), lire_comparaisons())
  })
  shiny::observe({
    l <- enregistrees()
    choix <- c("Nouvelle comparaison" = "", stats::setNames(vapply(l, `[[`, "", "cle"), vapply(l, `[[`, "", "nom")))
    shiny::updateSelectInput(session, "comparaison", choices = choix, selected = shiny::isolate(etat$cle))
  })
  shiny::observeEvent(input$comparaison, {
    permis()
    if (identical(input$comparaison, etat$cle)) return()
    c <- Filter(function(c) c$cle == input$comparaison, enregistrees())
    c <- if (length(c)) c[[1]] else list(cle = "", nom = "", groupes = list())
    etat$cle <- c$cle
    etat$nom <- c$nom
    etat$groupes <- c$groupes
    shiny::updateTextInput(session, "titre_groupes", value = c$nom)
  }, ignoreInit = TRUE)
  titre <- shiny::debounce(shiny::reactive(trimws(ou_vide(c(input$titre_groupes, NA)[1]))), 600)
  shiny::observeEvent(titre(), {
    if (!nzchar(etat$cle) || !nzchar(titre()) || titre() == etat$nom) return()
    etat$nom <- titre()
    garder()
  })
  garder <- function() {
    permis()
    if (!length(etat$groupes)) return()
    if (!nzchar(etat$cle)) {
      # Clé donnée une fois pour toutes, même si le titre change ensuite : des documents l'appellent
      nom <- trimws(ou_vide(c(input$titre_groupes, NA)[1]))
      if (!nzchar(nom)) nom <- "Comparaison de rations"
      prises <- vapply(lire_comparaisons(), `[[`, "", "cle")
      base_cle <- cle_comparaison(nom)
      k <- 1
      while ((cle <- if (k == 1) base_cle else paste0(base_cle, "-", k)) %in% prises) k <- k + 1
      etat$cle <- cle
      etat$nom <- if (k == 1) nom else paste(nom, k)
      shiny::updateTextInput(session, "titre_groupes", value = etat$nom)
    }
    enregistrer_comparaison(list(cle = etat$cle, nom = etat$nom, groupes = etat$groupes))
    etat$liste <- etat$liste + 1L
  }
  shiny::observeEvent(input$oublier, {
    permis()
    if (nzchar(etat$cle)) try(vn_oublier_comparaison(etat$cle), silent = TRUE)
    etat$cle <- ""
    etat$nom <- ""
    etat$groupes <- list()
    shiny::updateTextInput(session, "titre_groupes", value = "")
    etat$liste <- etat$liste + 1L
  })

  # Rations proposées : celles de l'animal, ou de tous les animaux de la liste
  proposees <- shiny::reactive({
    r <- toutes()
    r <- r[if (identical(input$portee, "trouves")) r$animal_id %in% trouves() else r$animal_id %in% consultations()$animal_id, ]
    r[correspond(input$cherche_ration, normaliser(paste(ou_vide(r$nom), ou_vide(r$animal), ou_vide(aliments()[r$id])))), ]
  })
  nommer <- function(r) paste0(if (identical(input$portee, "trouves")) paste0(ou_vide(r$animal), ", "), date_courte(r$date), " \u2014 ", ifelse(is.na(r$nom), "Sans nom", r$nom))
  shiny::observe({
    r <- utils::head(proposees(), 500)
    ou <- groupe_de(etat$groupes, r$id)
    shiny::updateSelectInput(session, "rations", choices = stats::setNames(r$id, paste0(ifelse(is.na(ou), "", "\u2713 "), nommer(r), ifelse(is.na(ou), "", paste0(" (", ou, ")")))))
  })
  output$compte_rations <- shiny::renderText({
    n <- nrow(proposees())
    if (!n) "Aucune ration" else if (n > 500) paste0("500 premi\u00e8res sur ", n) else paste0(n, " ration", if (n > 1) "s")
  })
  shiny::observe({
    noms <- names(etat$groupes)
    k <- length(noms) + 1
    while (paste("Groupe", k) %in% noms) k <- k + 1
    choix <- c(stats::setNames(noms, noms), if (length(noms) < GROUPES_MAX) c("Nouveau groupe" = "\u00a0nouveau"))
    # Le groupe que l'on remplit reste choisi
    shiny::updateSelectInput(session, "groupe", choices = choix, selected = if (!is.null(courant) && courant %in% noms) courant else "\u00a0nouveau")
  })
  shiny::observeEvent(input$ajouter, {
    ids <- input$rations
    if (!length(ids)) return()
    g <- etat$groupes
    nom <- input$groupe
    if (is.null(nom) || !nom %in% names(g)) {
      if (length(g) >= GROUPES_MAX) return()
      k <- length(g) + 1
      while (paste("Groupe", k) %in% names(g)) k <- k + 1
      nom <- paste("Groupe", k)
      g[[nom]] <- character()
    }
    # Une ration n'est que dans un groupe : l'ajouter ailleurs la déplace
    g[] <- lapply(g, setdiff, ids)
    g[[nom]] <- c(g[[nom]], ids)
    courant <<- nom
    etat$groupes <- g[lengths(g) > 0]
    garder()
  })
  shiny::observeEvent(input$retirer, {
    g <- etat$groupes
    i <- as.integer(input$retirer$groupe)
    if (is.na(i) || i < 1 || i > length(g)) return()
    if (is.null(input$retirer$ration)) g <- g[-i] else g[[i]] <- setdiff(g[[i]], input$retirer$ration)
    etat$groupes <- g[lengths(g) > 0]
    if (length(etat$groupes)) garder()
  })
  shiny::observeEvent(input$renommer, {
    g <- etat$groupes
    i <- as.integer(input$renommer$groupe)
    nom <- trimws(input$renommer$nom)
    if (is.na(i) || i < 1 || i > length(g) || !nzchar(nom) || nom %in% names(g)[-i]) { etat$liste <- etat$liste + 1L; return() }
    if (identical(courant, names(g)[i])) courant <<- nom
    names(g)[i] <- nom
    etat$groupes <- g
    garder()
  })
  output$groupes <- shiny::renderUI({
    etat$liste
    g <- etat$groupes
    t <- shiny::tags
    if (!length(g)) return(t$p(class = "note", "Choisissez des rations dans la liste, puis \u00ab Ajouter \u00bb. Recommencez avec \u00ab Nouveau groupe \u00bb."))
    r <- toutes()
    lapply(seq_along(g), function(i) {
      k <- match(g[[i]], r$id)
      t$div(class = "groupe",
        t$div(class = "entete", t$span(class = "pastille", style = paste0("background:", PALETTE[i])),
              t$input(class = "nom-groupe", value = names(g)[i], `data-groupe` = i, `aria-label` = "Nom du groupe", title = "Renommer"),
              t$span(class = "note", length(k)),
              t$button(type = "button", class = "retirer", `data-groupe` = i, title = "Retirer le groupe", `aria-label` = paste("Retirer le groupe", names(g)[i]), "\u00d7")),
        lapply(seq_along(k), function(j) {
          texte <- if (is.na(k[j])) "Ration absente de la base" else paste0(ou_vide(r$animal[k[j]]), ", ", date_courte(r$date[k[j]]), " \u2014 ", ifelse(is.na(r$nom[k[j]]), "Sans nom", r$nom[k[j]]))
          t$div(class = "ration", t$span(texte, title = texte), t$button(type = "button", class = "retirer", `data-groupe` = i, `data-ration` = g[[i]][j], title = "Retirer", `aria-label` = paste("Retirer", texte), "\u00d7"))
        }))
    })
  })

  # Valeurs proposées : celles de la ration, puis les nutriments par catégorie
  shiny::observe({
    permis()
    n <- les_nutriments(base)
    n <- n[n$etiquette != "ENERGIE", ]
    par_categorie <- lapply(split(seq_len(nrow(n)), factor(nom_de_code("categories", n$categorie), unique(nom_de_code("categories", n$categorie)))),
                            function(i) as.list(stats::setNames(n$etiquette[i], n$nutriment[i])))
    ration <- as.list(stats::setNames(names(VALEURS_GROUPES), vapply(VALEURS_GROUPES, `[`, "", 2)))
    shiny::updateSelectizeInput(session, "valeurs_groupes", choices = c(list(Ration = ration), par_categorie), selected = c("PROTEINE", "LIPIDE", "CAL"))
  })
  valeurs <- shiny::reactive({
    v <- shiny::req(input$valeurs_groupes)
    n <- les_nutriments(base)
    e <- shiny::req(input$expression)
    simple <- v %in% names(VALEURS_GROUPES) | e == "jour" | n$rapport[match(v, n$etiquette)] %in% TRUE
    paste0(v, ifelse(simple, "", paste0(".", e)))
  })
  donnees <- shiny::reactive({
    shiny::req(length(etat$groupes) > 0)
    tryCatch(donnees_groupes(nouvelle_comparaison(etat$nom, etat$cle, etat$groupes, base), valeurs()), error = function(e) NULL)
  })
  figure <- shiny::reactive(if (!is.null(donnees())) graphique_groupes(donnees(), etat$nom))
  tableau <- shiny::reactive(if (!is.null(donnees())) tableau_groupes(donnees(), etat$nom))
  output$groupes_remplis <- shiny::reactive(length(etat$groupes) > 0 && length(input$valeurs_groupes) > 0 && !is.null(donnees()) && nrow(donnees()) > 0)
  shiny::outputOptions(output, "groupes_remplis", suspendWhenHidden = FALSE)
  output$apercu_groupes_vide <- shiny::renderUI({
    if (!length(etat$groupes)) return(shiny::tags$p(class = "note", "Le graphique appara\u00eet d\u00e8s qu'un groupe contient une ration."))
    if (!length(input$valeurs_groupes)) return(shiny::tags$p(class = "note", "Choisissez au moins une valeur."))
    if (is.null(donnees()) || !nrow(donnees())) shiny::tags$p(class = "note", "Pas de donn\u00e9es : rations d'un troupeau, ou teneurs inconnues.")
  })
  output$apercu_groupes <- shiny::renderImage({
    f <- tempfile(fileext = ".png")
    ecrire_figure(shiny::req(figure()), f)
    list(src = f, contentType = "image/png", alt = description_figure("groupes.", NULL, figure()), style = paste0("width:", input$largeur_groupes / largeur_max(mode) * 100, "%"))
  }, deleteFile = TRUE)
  output$apercu_groupes_tableau <- shiny::renderUI(shiny::HTML(tableau_html(shiny::req(tableau()))))

  list(figure = figure, choix = shiny::reactive({
    genre <- if (identical(input$presentation, "tableau")) "tableau" else "figure"
    objet <- shiny::req(if (genre == "figure") figure() else tableau())
    nom <- paste0("groupes.", etat$cle, ".", paste(valeurs(), collapse = "+"))
    list(genre = genre, groupes = TRUE, cle = etat$cle, nom = nom, objet = objet, description = if (genre == "figure") description_figure(nom, NULL, objet))
  }))
}

# Nom du groupe où se trouve chaque ration, NA si elle n'est dans aucun.
groupe_de <- function(groupes, ids) {
  if (!length(groupes)) return(rep(NA_character_, length(ids)))
  rep(names(groupes), lengths(groupes))[match(ids, unlist(groupes))]
}
