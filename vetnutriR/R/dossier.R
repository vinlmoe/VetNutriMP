# Dossier d'une consultation : tout ce dont les valeurs, tableaux et figures d'un document ont besoin.

#' Dossier d'une consultation
#'
#' Réunit l'animal, la consultation, ses rations et leur analyse. Les graphiques, tableaux et
#' valeurs acceptent ce dossier, ou directement le nom de l'animal (dernière consultation).
#'
#' @param animal Nom, numéro de dossier ou identifiant.
#' @param consultation Date (`"2025-06-16"` ou `"16/06/2025"`) ou identifiant de la consultation ; par défaut la
#'   dernière.
#' @param ration Nom ou identifiant de la ration principale, celle des valeurs et des figures sans
#'   préfixe ; par défaut la première dans l'ordre de l'application (la ration actuelle).
#' @inheritParams vn_animaux
#' @return Un objet `vn_dossier` : `animal`, `consultation`, `consultations` (toutes celles de
#'   l'animal), `pesees`, `rations`, `aliments`, `analyses` (une par ration : `bilan`, `nutriments`,
#'   `contributions`), `principale` (rang de la ration principale).
#' @examples
#' vn_exemple()
#' d <- vn_dossier("Rex", "2025-06-16")
#' d
#' d$analyses[[1]]$bilan
#' @export
vn_dossier <- function(animal, consultation = NULL, ration = NULL, base = NULL) {
  base <- la_base(base)
  a <- trouver_animal(animal, base)
  c <- vn_consultations(a$id, base)
  if (!nrow(c)) stop(a$nom, " n'a aucune consultation.", call. = FALSE)
  if (is.null(consultation)) i <- if (all(is.na(c$date))) nrow(c) else max(which(c$date == max(c$date, na.rm = TRUE)))
  else {
    consultation <- as.character(consultation)
    # « 16/06/2025 » s'accepte aussi
    if (grepl("^[0-9]{1,2}/[0-9]{1,2}/[0-9]{4}$", consultation)) consultation <- as.character(as.Date(consultation, "%d/%m/%Y"))
    i <- which(c$id == consultation)
    if (!length(i)) i <- which(as.character(c$date) == consultation)
    if (length(i) != 1) {
      stop(if (length(i)) "Plusieurs consultations \u00e0 cette date" else paste0("Aucune consultation \u00ab ", consultation, " \u00bb"),
           " ; consultations de ", a$nom, " :\n", paste0("  ", c$date, "  ", c$id, "  ", ifelse(is.na(c$objet), "", c$objet), collapse = "\n"),
           call. = FALSE)
    }
  }
  r <- vn_rations(a$id, base)
  r <- ranger(r, which(r$consultation_id == c$id[i]))
  principale <- 1L
  if (!is.null(ration)) {
    principale <- which(r$id == ration)
    if (!length(principale)) principale <- which(normaliser(r$nom) == normaliser(ration))
    if (length(principale) != 1) {
      stop(if (length(principale)) "Plusieurs rations \u00ab " else "Aucune ration \u00ab ", ration, " \u00bb ; rations de la consultation :\n",
           paste0("  ", r$nom, "  (", r$id, ")", collapse = "\n"), call. = FALSE)
    }
  }
  l <- vn_ration_aliments(a$id, base)
  analyses <- list()
  if (a$troupeau) message("Troupeau : ses rations ne sont pas analys\u00e9es (\u00e0 faire dans l'application, groupe par groupe).")
  else if (nrow(r)) analyses <- unname(analyses_de(a$id, base, r$id))
  structure(list(animal = a, consultation = c[i, ], consultations = c, pesees = vn_pesees(a$id, base), rations = r,
                 aliments = ranger(l, which(l$ration_id %in% r$id)), analyses = analyses, principale = principale),
            class = "vn_dossier", base = base)
}

# Dossier donné, ou construit pour l'animal nommé.
en_dossier <- function(x, ...) if (inherits(x, "vn_dossier")) x else vn_dossier(x, ...)

# Base d'un dossier, ou celle donnée à part : une comparaison de rations ne dépend d'aucun animal.
base_du <- function(x, ..., base = NULL) la_base(if (inherits(x, "vn_dossier")) attr(x, "base") else base)

# Rang d'une ration, à partir de « 2 » ou de NULL (ration principale) ; NA si elle n'existe pas.
rang_ration <- function(d, ration) {
  i <- if (is.null(ration)) d$principale else as.integer(ration)
  if (i >= 1 && i <= nrow(d$rations)) i else NA_integer_
}

# Analyse d'une ration du dossier, ou NULL (troupeau, pas de ration).
analyse_du <- function(d, ration = NULL) {
  i <- rang_ration(d, ration)
  if (is.na(i) || i > length(d$analyses)) NULL else d$analyses[[i]]
}

#' @export
print.vn_dossier <- function(x, ...) {
  c <- x$consultation
  cat(x$animal$nom, " \u2014 consultation du ", date_courte(c$date), if (!is.na(c$objet)) paste0(" : ", c$objet), "\n", sep = "")
  for (i in seq_len(nrow(x$rations))) {
    b <- if (i <= length(x$analyses)) x$analyses[[i]]$bilan
    cat(if (i == x$principale) " * " else "   ", i, ". ", x$rations$nom[i],
        if (!is.null(b) && !is.na(b$besoin)) paste0(" : ", nombre(b$apport, 0), " kcal pour un besoin de ", nombre(b$besoin, 0),
                                                    " (", nombre(b$couverture, 0), " %)"), "\n", sep = "")
  }
  invisible(x)
}

# ---- Mise en forme ---------------------------------------------------------------------------

INSECABLE <- "\u00a0"

# Nombre à la française. Sans `decimales`, la précision suit la grandeur, comme dans l'application.
nombre <- function(x, decimales = NULL, zeros = TRUE) {
  vapply(x, function(v) {
    if (is.na(v)) return(NA_character_)
    a <- abs(v)
    d <- if (!is.null(decimales)) decimales else if (a == 0 || a >= 100) 0 else if (a >= 10) 1 else if (a >= 0.1) 2 else if (a >= 0.01) 3 else 4
    # Une somme de décimaux tombe à un cheveu de sa valeur : 0,765 s'écrit 0,77, comme dans l'application
    t <- formatC(v * (1 + 1e-12), format = "f", digits = d, big.mark = if (a >= 10000) INSECABLE else "", decimal.mark = ",")
    if (!zeros && grepl(",", t)) t <- sub(",?0+$", "", t)
    sub("^-", "\u2212", t)
  }, "", USE.NAMES = FALSE)
}

# Poids au dixième de kilo, au centième pour un petit animal.
poids_lisible <- function(x) nombre(x, if (isTRUE(max(x, na.rm = TRUE) < 10)) 2 else 1)

avec_unite <- function(texte, unite) {
  unite <- rep_len(unite, length(texte))
  sans <- is.na(texte) | is.na(unite) | !nzchar(unite)
  texte[!sans] <- paste0(texte[!sans], INSECABLE, unite[!sans])
  texte
}

MOIS <- c("janvier", "f\u00e9vrier", "mars", "avril", "mai", "juin", "juillet", "ao\u00fbt", "septembre", "octobre", "novembre", "d\u00e9cembre")
date_courte <- function(d) ifelse(is.na(d), "\u2014", format(d, "%d/%m/%Y"))
date_longue <- function(d) {
  p <- as.POSIXlt(d)
  ifelse(is.na(d), NA, paste(ifelse(p$mday == 1, "1er", p$mday), MOIS[p$mon + 1], p$year + 1900, sep = INSECABLE))
}

age <- function(naissance, le) {
  if (is.na(naissance) || is.na(le) || le < naissance) return(NA_character_)
  a <- as.POSIXlt(naissance); b <- as.POSIXlt(le)
  mois <- 12 * (b$year - a$year) + b$mon - a$mon - (b$mday < a$mday)
  if (mois >= 24) paste0(mois %/% 12, INSECABLE, "ans")
  else if (mois >= 1) paste0(mois, INSECABLE, "mois")
  else paste0(as.integer(le - naissance), INSECABLE, "jours")
}

STATUTS <- c(
  conforme = "conforme", CARENCE.FALSE = "sous l'optimum", CARENCE.TRUE = "sous le minimum",
  EXCES.FALSE = "au-dessus de l'optimum", EXCES.TRUE = "au-dessus du maximum",
  CARENCE_MALADIE.TRUE = "sous le minimum (maladie)", EXCES_MALADIE.TRUE = "au-dessus du maximum (maladie)"
)

# Statut en toutes lettres. Une teneur inconnue n'est pas une carence : l'application la compte pour
# zéro, le document le dit.
texte_statut <- function(t) {
  a_seuil <- rowSums(!is.na(t[c("min", "optimin", "optimax", "max", "maladie_min", "maladie_max")])) > 0
  s <- STATUTS[ifelse(is.na(t$statut), "conforme", paste(t$statut, t$critique, sep = "."))]
  bas <- !is.na(t$statut) & startsWith(t$statut, "CARENCE")
  s[!t$complet & bas & t$valeur > 0] <- "donn\u00e9es incompl\u00e8tes"
  s[!a_seuil] <- "sans seuil"
  s[sans_donnee(t)] <- "non renseign\u00e9"
  unname(s)
}
sans_donnee <- function(t) !t$complet & t$valeur == 0
# Un apport dont un aliment n'a pas de teneur connue est un minimum.
texte_apport <- function(t) ifelse(sans_donnee(t), "\u2014", paste0(ifelse(t$complet | t$rapport, "", "\u2265\u00a0"), nombre(t$valeur)))
