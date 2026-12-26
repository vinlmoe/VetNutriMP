# Valeurs d'un dossier, chacune sous un nom (« clé ») à placer dans un document LaTeX ou Word.

#' Valeurs à placer dans un document
#'
#' Chaque valeur a une clé, la même en LaTeX (`\\vnvaleur{poids}`) et dans un modèle Word
#' (`{{poids}}`). Les valeurs d'une ration (besoin, énergie, nutriments…) sont celles de la ration
#' principale ; `ration1.`, `ration2.`… devant la clé désigne une autre ration, dans l'ordre de
#' l'application (`ration2.energie`).
#'
#' Pour un nutriment, la clé est son étiquette (`PROTEINE`, voir [vn_nutriments()]) : apport par
#' jour. `PROTEINE.1000kcal` le rapporte à 1000 kcal du besoin d'entretien, `PROTEINE.statut` dit
#' s'il respecte les seuils. Un apport précédé de « ≥ » est un minimum : la teneur d'un aliment au moins
#' est inconnue.
#'
#' @param dossier Dossier de [vn_dossier()], ou nom de l'animal.
#' @param ... Paramètres de [vn_dossier()] si `dossier` est un nom (`consultation`, `ration`…).
#' @return Un `data.frame` : `cle`, `description`, `texte` (prêt à lire, avec l'unité), `valeur`
#'   (nombre brut, `NA` pour un texte), `unite`.
#' @examples
#' vn_exemple()
#' v <- vn_valeurs("Rex")
#' head(v[, c("cle", "texte")], 30)
#' @export
vn_valeurs <- function(dossier, ...) {
  d <- en_dossier(dossier, ...)
  a <- d$animal
  c <- d$consultation
  v <- rbind(
    val("animal", "Nom de l'animal", a$nom), val("dossier", "Num\u00e9ro de dossier", a$dossier),
    val("espece", "Esp\u00e8ce", a$espece), val("race", "Race", a$race), val("sexe", "Sexe", a$sexe),
    val("naissance", "Date de naissance", date_longue(a$naissance)), val("age", "\u00c2ge \u00e0 la consultation", age(a$naissance, c$date)),
    val("proprietaire", "Propri\u00e9taire", a$proprietaire), val("resume", "R\u00e9sum\u00e9 de la fiche", a$resume),
    val("date", "Date de la consultation", date_longue(c$date)), val("date_courte", "Date de la consultation", if (!is.na(c$date)) date_courte(c$date)),
    val("objet", "Objet de la consultation", c$objet), val("observation", "Observation", c$observation),
    val("compte_rendu", "Compte rendu", c$compte_rendu), val("anamnese", "Anamn\u00e8se", c$anamnese),
    val("examen_clinique", "Examen clinique", c$examen_clinique), val("facteur_cle", "Facteur nutritionnel cl\u00e9", c$facteur_cle),
    val("notes", "Notes de l'ordonnance", c$notes),
    num("poids", "Poids", c$poids, "kg", 2), num("poids_ideal", "Poids id\u00e9al", c$poids_ideal, "kg", 2),
    num("nec", "Note d'\u00e9tat corporel", c$nec, "", 0, "/9"), num("mcs", "Score musculaire", c$mcs, "", 0),
    num("masse_grasse", "Masse grasse", c$masse_grasse, "%", 1),
    val("variables", "Variables saisies", c$variables), val("referentiel", "R\u00e9f\u00e9rentiel", c$referentiel),
    val("referentiels_maladie", "R\u00e9f\u00e9rentiels de maladie", c$referentiels_maladie), val("mots_cles", "Mots-cl\u00e9s", c$mots_cles),
    num("nombre_rations", "Nombre de rations", nrow(d$rations), "", 0),
    val("aujourdhui", "Date du jour", date_longue(Sys.Date()))
  )
  p <- valeurs_ration(d, d$principale)
  autres <- lapply(seq_len(nrow(d$rations)), function(i) {
    w <- valeurs_ration(d, i)
    w$cle <- paste0("ration", i, ".", w$cle)
    w$description <- paste0(w$description, " (ration ", i, ")")
    w
  })
  v <- do.call(rbind, c(list(v, p), autres))
  rownames(v) <- NULL
  v
}

val <- function(cle, description, texte) {
  data.frame(cle = cle, description = description, texte = if (length(texte)) vide_na(trimws(as.character(texte))) else NA_character_, valeur = NA_real_, unite = "")
}
num <- function(cle, description, x, unite, decimales = NULL, suffixe = "") {
  t <- nombre(x, decimales, zeros = is.null(decimales) || decimales < 2)
  data.frame(cle = cle, description = description, texte = avec_unite(ifelse(is.na(t), NA, paste0(t, suffixe)), unite), valeur = as.numeric(x), unite = unite)
}

valeurs_ration <- function(d, i) {
  if (i > nrow(d$rations)) return(NULL)
  r <- d$rations[i, ]
  v <- rbind(val("ration", "Nom de la ration", r$nom), num("quantite", "Quantit\u00e9 par jour", r$quantite, "g", 0))
  a <- analyse_complete(d, i)
  b <- a$bilan
  t <- a$nutriments
  par <- exprimer(a, "1000kcal")
  inconnu <- sans_donnee(t)
  apport <- function(t) ifelse(inconnu, "non renseign\u00e9", avec_unite(texte_apport(t), t$unite))
  rbind(
    v, num("poids_calcul", "Poids retenu pour le besoin", b$poids, "kg", 2),
    num("poids_metabolique", "Poids m\u00e9tabolique", b$poids_metabolique, "", 1),
    num("besoin_entretien", "Besoin d'entretien (avant coefficients)", b$besoin_entretien, "kcal", 0),
    num("coefficient", "Coefficient global (K)", b$coefficient, "", 2),
    num("besoin_apres_k", "Besoin apr\u00e8s coefficients", b$besoin_apres_k, "kcal", 0),
    num("energie_additionnelle", "\u00c9nergie compl\u00e9mentaire", b$energie_additionnelle, "kcal", 0),
    num("besoin", "Besoin \u00e9nerg\u00e9tique total", b$besoin, "kcal", 0), num("energie", "\u00c9nergie apport\u00e9e", b$apport, "kcal", 0),
    num("couverture", "Couverture du besoin", b$couverture, "%", 0), num("densite", "Densit\u00e9 \u00e9nerg\u00e9tique", b$densite, "kcal/kg", 0),
    data.frame(cle = t$etiquette, description = t$nutriment, texte = apport(t), valeur = ifelse(inconnu, NA, t$valeur), unite = t$unite),
    data.frame(cle = paste0(t$etiquette, ".1000kcal"), description = paste(t$nutriment, "pour 1000 kcal"), texte = apport(par),
               valeur = ifelse(inconnu, NA, par$valeur), unite = par$unite),
    data.frame(cle = paste0(t$etiquette, ".statut"), description = paste("Statut :", t$nutriment), texte = texte_statut(t),
               valeur = NA_real_, unite = "")
  )
}

# Analyse avec tous les nutriments, même inconnus de cette ration : un modèle de document sert à
# plusieurs animaux, ses clés doivent toujours exister. Sans analyse (troupeau), tout est absent.
analyse_complete <- function(d, i) {
  a <- analyse_du(d, i)
  n <- les_nutriments(attr(d, "base"))
  t <- data.frame(etiquette = n$etiquette, nutriment = n$nutriment, categorie = n$categorie, unite = n$unite, rapport = n$rapport, valeur = 0, complet = FALSE)
  t[SEUILS] <- NA_real_
  t$statut <- NA_character_
  t$critique <- NA
  bilan <- c("poids", "poids_metabolique", "besoin_entretien", "coefficient", "besoin_apres_k", "energie_additionnelle", "besoin", "apport", "couverture", "densite")
  b <- as.list(stats::setNames(rep(NA_real_, length(bilan)), bilan))
  if (!is.null(a)) {
    b <- a$bilan
    k <- match(a$nutriments$etiquette, t$etiquette)
    t[k, ] <- a$nutriments[names(t)]
  }
  list(bilan = b, nutriments = t[t$etiquette != "ENERGIE", ])
}

# Ligne de `valeurs` pour une clé, sans tenir compte de la casse ; NA si elle n'existe pas.
rang_cle <- function(valeurs, cle) {
  i <- match(cle, valeurs$cle)
  if (is.na(i)) match(tolower(cle), tolower(valeurs$cle)) else i
}

#' Une valeur dans le texte
#'
#' À employer dans un document R Markdown ou Sweave/knitr. Dans un document LaTeX compilé par
#' knitr, le texte est échappé.
#'
#' @inheritParams vn_valeurs
#' @param cle Clé (voir [vn_valeurs()]).
#' @param absent Texte écrit si la valeur n'est pas renseignée.
#' @return Un texte.
#' @examples
#' vn_exemple()
#' d <- vn_dossier("Rex")
#' vn_valeur(d, "poids")
#' @export
vn_valeur <- function(dossier, cle, absent = "\u2014", ...) {
  v <- vn_valeurs(dossier, ...)
  i <- rang_cle(v, cle)
  if (is.na(i)) stop("Valeur inconnue : \u00ab ", cle, " \u00bb.", suggestion(cle, v$cle), call. = FALSE)
  t <- if (is.na(v$texte[i])) absent else v$texte[i]
  if (dans_latex()) echapper_latex(t) else t
}

suggestion <- function(cle, cles) {
  # La distance porte sur la dernière partie : « ration2.poid » doit proposer « ration2.poids… »
  e <- utils::adist(tolower(cle), tolower(cles))[1, ]
  proches <- cles[order(e)][sort(e) <= max(2, nchar(cle) %/% 4)]
  if (length(proches)) paste0(" Vouliez-vous dire : ", paste(utils::head(proches, 3), collapse = ", "), " ?") else ""
}

# Vrai dans un document LaTeX compilé par knitr (et non R Markdown, qui échappe lui-même).
dans_latex <- function() {
  requireNamespace("knitr", quietly = TRUE) && isTRUE(getOption("knitr.in.progress")) &&
    identical(knitr::opts_knit$get("out.format"), "latex")
}
