# Analyse d'une ration : mêmes règles que l'application (EquationEvaluator, RationNutrientAnalyzer,
# NutrientDisplayCalculations), vérifiées par les tests sur les résultats qu'elle a écrits
# (inst/extdata/exemple/attendu_*.csv). Une règle changée dans l'application se change ici.

# ---- Référentiels et équations -----------------------------------------------------------------

les_equations <- function(base) {
  en_cache(base, "equations", {
    d <- DBI::dbGetQuery(base$con, "SELECT uuid, equationScript, specie, kind, nutrient, ratio FROM EQUATIONS ORDER BY rowid")
    data.frame(id = d$uuid, script = ifelse(is.na(d$equationScript), "", d$equationScript), espece = code_espece(d$specie),
               nature = d$kind, nutriment = etiquette_officielle(ifelse(is.na(d$nutrient), "", d$nutrient)), rapport = d$ratio == 1)
  })
}

le_referentiel <- function(base, id) {
  if (is.na(id)) return(NULL)
  en_cache(base, paste0("referentiel.", id), {
    r <- DBI::dbGetQuery(base$con, "SELECT * FROM REFERENCE_EV WHERE uuid = ?", list(id))
    if (!nrow(r)) list(absent = TRUE) else {
      liens <- DBI::dbGetQuery(base$con, "SELECT equationId, equationType FROM REFERENCE_EV_EQUATIONS WHERE referenceEvId = ? ORDER BY rowid", list(id))
      toutes <- les_equations(base)
      script <- function(type) {
        i <- match(liens$equationId[liens$equationType == type], toutes$id)
        i <- i[!is.na(i)]
        if (length(i)) toutes$script[utils::tail(i, 1)] else NA_character_
      }
      nutritives <- liens$equationId[!liens$equationType %in% c("BW", "BEE", "DEcom", "DEraw", "ME")]
      i <- match(unique(nutritives), toutes$id)
      s <- DBI::dbGetQuery(base$con, "SELECT nutrientCode, reflevel, quantite, uniteReqId FROM REFERENCE_EV_NUTRIENTS WHERE referenceEvId = ? ORDER BY rowid", list(id))
      s <- s[!duplicated(s[c("nutrientCode", "reflevel")], fromLast = TRUE), ]
      espece <- code_espece(r$espece)
      list(id = id, nom = r$nom, espece = if (is.na(espece)) "CH" else espece, bw = script("BW"), bee = script("BEE"),
           commercial = script("DEcom"), brut = script("DEraw"), equations = toutes[i[!is.na(i)], ], seuils = s)
    }
  })
}

charger_referentiels <- function(base, ids) {
  Filter(function(r) !is.null(r) && is.null(r$absent), lapply(ids, function(i) le_referentiel(base, i)))
}

# ---- Aliments ----------------------------------------------------------------------------------

# Fiches lues en une fois (valeurs brutes et énergie par espèce), gardées pour la base.
fiches_aliments <- function(base, ids) {
  ids <- unique(ids[!is.na(ids)])
  connues <- en_cache(base, "aliments", new.env(parent = emptyenv()))
  a_lire <- ids[!vapply(ids, exists, NA, envir = connues, inherits = FALSE)]
  if (length(a_lire)) {
    f <- requete_ids(base, "SELECT uuid, nameDef, typeAlim, DataB FROM FOOD WHERE uuid IN (%s)", a_lire)
    v <- requete_ids(base, "SELECT refAliment, nutrientLabel, value FROM NUTRIENT_VALUES WHERE refAliment IN (%s) ORDER BY rowid", a_lire)
    e <- requete_ids(base, "SELECT refAliment, espece, value FROM ENERGY_PER_SPECIES WHERE refAliment IN (%s)", a_lire)
    officielle <- etiquette_officielle(v$nutrientLabel)
    v$etiquette <- ifelse(is.na(officielle), v$nutrientLabel, officielle)
    v <- split(v, factor(v$refAliment, f$uuid))
    e <- split(e, factor(e$refAliment, f$uuid))
    for (i in seq_len(nrow(f))) {
      x <- v[[i]][!duplicated(v[[i]]$etiquette, fromLast = TRUE), ]
      assign(f$uuid[i], list(
        id = f$uuid[i], nom = vide_na(f$nameDef[i]), commercial = f$typeAlim[i] %in% c(1, 2), source = f$DataB[i],
        valeurs = stats::setNames(as.numeric(x$value), x$etiquette), energies = stats::setNames(as.numeric(e[[i]]$value), e[[i]]$espece)
      ), envir = connues)
    }
  }
  mget(ids[vapply(ids, exists, NA, envir = connues, inherits = FALSE)], envir = connues)
}

positif <- function(x) length(x) == 1 && !is.na(x) && x > 0
ou_zero <- function(x) ifelse(is.finite(x), x, 0)

# Équation complémentaire appliquée aux variables si le nutriment y manque (EquationEvaluator.injecterNutriments…).
completer <- function(v, ref, etiquettes) {
  if (is.null(ref)) return(v)
  e <- ref$equations[ref$equations$nature == "COMPLEMENTARY_NUTRIENT" & nzchar(trimws(ref$equations$script)), ]
  for (n in etiquettes) {
    lot <- e[e$nutriment %in% n, ]
    if (!nrow(lot) || positif(v[n])) next
    total <- cumuler(lot, function(script) { r <- vn_evaluer(script, v); if (is.na(r) && !is.nan(r)) 0 else r })
    if (is.finite(total)) v[n] <- total
  }
  v
}

# Plusieurs équations : somme ; une équation « rapport » remplace ce qui précède.
cumuler <- function(equations, calcul) {
  total <- 0
  for (i in seq_len(nrow(equations))) {
    r <- calcul(equations$script[i])
    total <- if (equations$rapport[i]) r else total + r
  }
  total
}

# Teneurs pour 100 g d'un aliment vues par un référentiel : valeurs directes, puis équations
# complémentaires ; `NA` = inconnue. L'énergie est à part (`energie`, kcal pour 100 g).
profil_aliment <- function(base, f, ref) {
  en_cache(base, paste("profil", f$id, if (is.null(ref)) "" else ref$id), {
    n <- les_nutriments(base)
    direct <- stats::setNames(pmax(f$valeurs[n$etiquette], 0), n$etiquette)
    if (identical(f$source, "VF24")) direct[n$acide_amine] <- NA
    perso <- f$valeurs[names(f$valeurs) %in% n$etiquette[n$personnalise]]
    variables <- n$etiquette[n$variable]
    energie_brute <- f$valeurs["ENERGIE"]
    de_l_espece <- if (is.null(ref)) NA else f$energies[ref$espece]
    equation <- if (is.null(ref)) NA else if (f$commercial) ref$commercial else ref$brut

    # Énergie servant de variable et de teneur directe
    direct["ENERGIE"] <-
      if (positif(de_l_espece)) de_l_espece
      else if (positif(energie_brute) && (is.null(ref) || !length(f$energies))) energie_brute
      else if (!is.null(ref) && !is.na(equation) && nzchar(equation)) { e <- vn_evaluer(equation, f$valeurs); if (is.nan(e)) NaN else max(e, 0) }
      else NA

    # Équations complémentaires : variables sans référentiel, cellulose complétée d'abord
    total <- direct
    if (!is.null(ref)) {
      v <- c(BW = 0, BEE = 0, MW = 0, ou_zero(direct[variables]))
      v["ENERGIE"] <- if (positif(energie_brute)) energie_brute else 0
      v[names(perso)] <- perso
      v <- completer(v, ref, "CELLULOSE")
      e <- ref$equations[ref$equations$nature == "COMPLEMENTARY_NUTRIENT" & nzchar(trimws(ref$equations$script)) &
                           ref$equations$espece %in% c(ref$espece, "CH"), ]
      for (k in intersect(unique(e$nutriment), names(direct)[is.na(direct)])) {
        total[k] <- max(0, cumuler(e[e$nutriment %in% k, ], function(script) ou_zero(vn_evaluer(script, v))))
      }
    }

    # Énergie de l'aliment dans la ration
    energie <-
      if (positif(de_l_espece)) unname(de_l_espece)
      else if (positif(energie_brute) && (is.null(ref) || !length(f$energies))) unname(energie_brute)
      else {
        v <- ou_zero(direct[variables])
        if (positif(total["ENA"]) && !is.null(ref)) v["ENA"] <- total["ENA"]
        v <- completer(v, ref, c("CELLULOSE", "ENA"))
        v[names(perso)] <- perso
        if (is.na(equation)) {
          toutes <- les_equations(base)
          equation <- toutes$script[toutes$nutriment %in% "ENERGIE" & toutes$rapport == f$commercial][1]
        }
        max(0, ou_zero(vn_evaluer(equation, v)))
      }
    list(teneurs = total, proteine = ou_zero(direct["PROTEINE"]), perso = perso, energie = energie)
  })
}

# ---- Besoins -----------------------------------------------------------------------------------

VARIABLES_PAR_DEFAUT <- c(wG = 0, AW = 0, L = 0, wL = 0, BCS = 5, REI = 1, AF = 1, TE = 1, GE = 1, ME = 1)

besoin_par_equation <- function(script, poids, variables) {
  if (is.na(script) || !nzchar(script) || is.na(poids)) return(NA_real_)
  v <- c(BW = poids)
  saisies <- variables[!names(variables) %in% c("BW", "MW", "BEE", "BE")]
  v[names(saisies)] <- saisies
  absentes <- setdiff(intersect(noms_cites(script), names(VARIABLES_PAR_DEFAUT)), names(v))
  vn_evaluer(script, c(v, VARIABLES_PAR_DEFAUT[absentes]))
}

# Valeur d'un seuil pour l'animal, par jour (« par 1000 kcal » : du besoin d'entretien, avant K).
seuil_absolu <- function(valeur, unite, poids, mw, bee, rapport) {
  ifelse(rapport, valeur, switch(as.character(unite), `1` = valeur * bee / 1000, `2` = valeur * mw,
                                 `4` = valeur * bee * 4.184 / 1000, `5` = NA_real_, `6` = valeur, valeur * poids))
}

# Seuils d'un référentiel : une ligne par nutriment, colonnes MIN, OPTIMIN, OPTIMAX, MAX.
tableau_seuils <- function(ref, n, poids, mw, bee) {
  t <- matrix(NA_real_, nrow(n), 4, dimnames = list(n$etiquette, c("MIN", "OPTIMIN", "OPTIMAX", "MAX")))
  if (is.null(ref)) return(t)
  s <- ref$seuils[ref$seuils$nutrientCode %in% n$etiquette & ref$seuils$reflevel %in% colnames(t), ]
  for (i in seq_len(nrow(s))) {
    rapport <- n$rapport[match(s$nutrientCode[i], n$etiquette)]
    t[s$nutrientCode[i], s$reflevel[i]] <- seuil_absolu(s$quantite[i], s$uniteReqId[i], poids, mw, bee, rapport)
  }
  t
}

# Première borne non respectée (maladie, critique, optimale), sinon la plus proche.
position_seuil <- function(valeur, maladies, critique, optimal, basse) {
  pct <- c(maladies, critique, optimal)
  niveau <- c(rep("MALADIE", length(maladies)), "CRITIQUE", "OPTIMAL")
  garde <- !is.na(pct) & pct > 0
  pct <- valeur / pct[garde] * 100
  niveau <- niveau[garde]
  if (!length(pct)) return(list(NA_real_, NA_character_))
  hors <- if (basse) pct < 100 else pct > 100
  if (any(hors)) { premier <- niveau == niveau[hors][1] & hors; pct <- pct[premier]; niveau <- niveau[premier] }
  i <- if (basse) which.min(pct) else which.max(pct)
  list(pct[i], niveau[i])
}

# ---- Ration ------------------------------------------------------------------------------------

# Contexte de la consultation (ligne brute de CONSULTATIONS) pour une ration, étape de plan comprise.
contexte_ration <- function(base, consultation, ration) {
  etape <- !is.na(ration$ration_parente_id)
  poids <- if (etape) { if (is.na(ration$poids)) consultation$poids else ration$poids }
           else if (is.na(consultation$poids_ideal)) consultation$poids else consultation$poids_ideal
  lire <- function(sql, id) { v <- DBI::dbGetQuery(base$con, sql, list(id)); stats::setNames(as.numeric(v$value), nom_variable(v$variableKind)) }
  variables <- lire("SELECT variableKind, value FROM SUPPLEMENTAL_VARIABLES WHERE idConsult = ? ORDER BY rowid", consultation$id)
  if (etape) {
    propres <- lire("SELECT variableKind, value FROM RATION_SUPPLEMENTAL_VARIABLES WHERE idRation = ? ORDER BY rowid", ration$id)
    variables[names(propres)] <- propres
  }
  maladies <- charger_referentiels(base, decouper(consultation$referentiels_maladie_id)[[1]])
  reference <- charger_referentiels(base, consultation$referentiel_id)
  reference <- if (length(reference)) reference[[1]] else if (length(maladies)) maladies[[1]] else NULL
  k <- unlist(consultation[paste0("k", 1:5)])
  list(poids = poids, variables = variables[!duplicated(names(variables), fromLast = TRUE)], reference = reference, maladies = maladies,
       k = consultation$coefficient_ajustement * prod(k, na.rm = TRUE))
}

# Analyse complète d'une ration (une ligne de vn_rations()) de la consultation (une ligne de vn_consultations()).
analyser_ration <- function(base, consultation, ration, lignes) {
  ctx <- contexte_ration(base, consultation, ration)
  ref <- ctx$reference
  n <- les_nutriments(base)
  fiches <- fiches_aliments(base, lignes$aliment_id)
  q <- lignes$quantite
  profils <- lapply(lignes$aliment_id, function(id) if (is.null(fiches[[id]])) NULL else profil_aliment(base, fiches[[id]], ref))

  # Teneurs pour 100 g : une ligne par aliment, une colonne par nutriment
  teneurs <- matrix(NA_real_, length(q), nrow(n), dimnames = list(NULL, n$etiquette))
  proteine <- energie <- numeric(length(q))
  for (i in seq_along(profils)) if (!is.null(profils[[i]])) {
    teneurs[i, ] <- profils[[i]]$teneurs
    proteine[i] <- profils[[i]]$proteine
    energie[i] <- profils[[i]]$energie
  }
  sommes <- colSums(teneurs * q / 100, na.rm = TRUE)
  apports <- teneurs
  apports[, "ENERGIE"] <- ifelse(q > 0, energie, NA)
  apports[, n$acide_amine] <- apports[, n$acide_amine] * proteine / 100
  apports <- apports * q / 100
  valeur <- colSums(apports, na.rm = TRUE)
  complet <- length(q) > 0 & colSums(is.na(apports)) == 0
  names(complet) <- n$etiquette

  # Rapports : équation du référentiel, sinon quotient des totaux
  equations <- if (is.null(ref)) NULL else ref$equations[ref$equations$rapport & !is.na(ref$equations$nutriment), ]
  rapports <- union(n$etiquette[n$rapport], equations$nutriment)
  perso <- n$etiquette[n$personnalise]
  for (r in rapports) {
    script <- equations$script[match(r, equations$nutriment)]
    valeur[r] <- if (length(script) && !is.na(script)) {
      x <- vn_evaluer(script, c(BW = 0, BEE = 0, MW = 0, sommes[n$etiquette[n$variable]], sommes[perso]))
      if (is.na(x)) 0 else x
    } else {
      duo <- list(KNA = c("K", "NA"), CAP = c("CAL", "PHOS"), O6O3 = c("O6", "O3"), ZNCU = c("ZN", "CU"),
                  PROTP = c("PROTEINE", "PHOS"), nonOsPP = c("nonOsProt", "nonOsPhos"))[[r]]
      if (!is.null(duo) && positif(sommes[duo[2]])) sommes[duo[1]] / sommes[duo[2]] else 0
    }
    complet[r] <- valeur[r] > 0
    apports[, r] <- NA
  }

  # Besoins
  mw <- if (is.null(ref)) NA_real_ else besoin_par_equation(ref$bw, ctx$poids, ctx$variables)
  bee <- if (is.null(ref)) NA_real_ else besoin_par_equation(ref$bee, ctx$poids, ctx$variables)
  apres_k <- bee * ctx$k
  additionnelle <- 0
  if (length(ctx$maladies) && !is.na(apres_k) && !is.na(mw)) {
    v <- c(BW = ctx$poids, BEE = bee, BE = apres_k, MW = mw)
    v[names(ctx$variables)] <- ctx$variables
    v <- c(v, sommes[n$etiquette[n$variable]])
    scripts <- unlist(lapply(ctx$maladies, function(m) m$equations$script[m$equations$nature == "ENERCOMP" & nzchar(trimws(m$equations$script))]))
    additionnelle <- max(0, sum(ou_zero(vapply(scripts, vn_evaluer, 0, variables = v))))
  }
  besoin <- apres_k + additionnelle
  apport <- sum(energie * q / 100)

  # Seuils, conformité et position
  s <- tableau_seuils(ref, n, ctx$poids, mw, bee)
  sm <- lapply(ctx$maladies, tableau_seuils, n = n, poids = ctx$poids, mw = mw, bee = bee)
  if (positif(besoin)) s["ENERGIE", c("MIN", "MAX")] <- c(0.9, 1.1) * besoin
  borne <- function(niveau, f) if (length(sm)) do.call(f, c(lapply(sm, function(m) m[, niveau]), na.rm = TRUE)) else rep(NA_real_, nrow(n))
  t <- data.frame(
    etiquette = n$etiquette, nutriment = n$nutriment, categorie = n$categorie, unite = n$unite, rapport = n$rapport,
    valeur = unname(valeur), complet = unname(complet), min = s[, "MIN"], optimin = s[, "OPTIMIN"], optimax = s[, "OPTIMAX"],
    max = s[, "MAX"], maladie_min = borne("MIN", pmax), maladie_max = borne("MAX", pmin), statut = NA_character_, critique = NA,
    pct_bas = NA_real_, niveau_bas = NA_character_, pct_haut = NA_real_, niveau_haut = NA_character_, row.names = NULL
  )
  for (i in which(rowSums(!is.na(t[c("min", "optimin", "optimax", "max", "maladie_min", "maladie_max")])) > 0)) {
    e <- t$etiquette[i]
    x <- t$valeur[i]
    maladie <- function(niveau) vapply(sm, function(m) m[e, niveau], 0)
    statut <- NULL
    for (m in sm) {
      if (is.null(statut) && isTRUE(x < m[e, "MIN"])) statut <- list("CARENCE_MALADIE", TRUE)
      if (is.null(statut) && isTRUE(x > m[e, "MAX"])) statut <- list("EXCES_MALADIE", TRUE)
    }
    if (is.null(statut)) {
      statut <- if (isTRUE(x < t$min[i])) list("CARENCE", TRUE) else if (isTRUE(x < t$optimin[i])) list("CARENCE", FALSE)
                else if (isTRUE(x > t$max[i])) list("EXCES", TRUE) else if (isTRUE(x > t$optimax[i])) list("EXCES", FALSE)
                else list(NA_character_, NA)
    }
    t[i, c("statut", "critique")] <- statut
    if (e != "ENERGIE") {
      t[i, c("pct_bas", "niveau_bas")] <- position_seuil(x, maladie("MIN"), t$min[i], t$optimin[i], TRUE)
      t[i, c("pct_haut", "niveau_haut")] <- position_seuil(x, maladie("MAX"), t$max[i], t$optimax[i], FALSE)
    }
  }
  a_seuil <- rowSums(!is.na(t[c("min", "optimin", "optimax", "max", "maladie_min", "maladie_max")])) > 0
  t <- ranger(t, which(t$valeur != 0 | t$complet | a_seuil))

  part <- which(!is.na(apports) & apports > 0, arr.ind = TRUE)
  part <- part[order(part[, 2], part[, 1]), , drop = FALSE]
  contributions <- data.frame(
    etiquette = n$etiquette[part[, 2]], aliment_id = lignes$aliment_id[part[, 1]], aliment = lignes$aliment[part[, 1]],
    apport = apports[part], part = apports[part] / valeur[part[, 2]] * 100, row.names = NULL
  )
  structure(list(
    bilan = data.frame(
      ration_id = ration$id, ration = ration$nom, consultation_id = consultation$id, animal = consultation$animal, date = consultation$date,
      actuelle = ration$actuelle, etape = ration$etape, referentiel = if (is.null(ref)) NA_character_ else ref$nom,
      poids = ctx$poids, poids_metabolique = mw, besoin_entretien = bee, coefficient = ctx$k, besoin_apres_k = apres_k,
      energie_additionnelle = additionnelle, besoin = besoin, apport = apport, couverture = apport / besoin * 100,
      quantite = sum(q), densite = if (sum(q) > 0) apport / sum(q) * 1000 else NA_real_
    ),
    nutriments = t, contributions = contributions
  ), class = "vn_analyse")
}

#' Bilan énergétique des rations
#'
#' Refait l'analyse de l'application pour chaque ration : poids retenu (idéal s'il est renseigné),
#' besoin d'entretien par l'équation du référentiel, coefficients, énergie complémentaire des
#' référentiels de maladie, énergie apportée. Les rations d'un troupeau ne sont pas analysées.
#'
#' @inheritParams vn_pesees
#' @return Un `data.frame`, une ligne par ration : `poids` (kg), `poids_metabolique`,
#'   `besoin_entretien`, `coefficient`, `besoin_apres_k`, `energie_additionnelle`, `besoin` et
#'   `apport` (kcal par jour), `couverture` (%), `quantite` (g), `densite` (kcal/kg).
#' @examples
#' vn_exemple()
#' vn_bilans("Rex")[, c("date", "ration", "besoin", "apport", "couverture")]
#' @export
vn_bilans <- function(animal = NULL, base = NULL) {
  do.call(rbind, unname(lapply(analyses_de(animal, base), function(a) a$bilan)))
}

#' Apports nutritionnels des rations
#'
#' Apport de chaque nutriment par ration, avec les seuils du référentiel et leur respect.
#'
#' @inheritParams vn_pesees
#' @param expression Unité des apports et des seuils : par `"jour"`, par `"kg"` de poids, par
#'   `"kg_metabolique"` ou pour `"1000kcal"` du besoin d'entretien (comme dans l'application).
#' @return Un `data.frame` : `ration_id`, `animal`, `date`, `ration`, `etiquette`, `nutriment`,
#'   `categorie`, `unite`, `valeur`, `complet` (faux si la teneur d'un aliment est inconnue :
#'   l'apport est alors un minimum), `min`, `optimin`, `optimax`, `max`, `maladie_min`,
#'   `maladie_max`, `statut` (`CARENCE`, `EXCES`, `CARENCE_MALADIE`, `EXCES_MALADIE`, ou `NA` si les
#'   seuils sont respectés), `critique` (minimum ou maximum dépassé, et non un optimum).
#' @examples
#' vn_exemple()
#' a <- vn_apports("Mina", expression = "1000kcal")
#' subset(a, !is.na(statut), c(nutriment, valeur, unite, statut))
#' @export
vn_apports <- function(animal = NULL, expression = c("jour", "kg", "kg_metabolique", "1000kcal"), base = NULL) {
  expression <- match.arg(expression)
  base <- la_base(base)
  d <- do.call(rbind, unname(lapply(analyses_de(animal, base), function(a) {
    t <- exprimer(a, expression)
    if (nrow(t)) cbind(a$bilan[rep(1, nrow(t)), c("ration_id", "animal", "date", "ration")], t[names(t) != "rapport"], row.names = NULL)
  })))
  if (is.null(d)) return(NULL)
  d$categorie <- nom_de_code("categories", d$categorie)
  d
}

# Apports et seuils rapportés au poids, au besoin d'entretien ou à l'énergie de la ration (« densite ») ; rapports et énergie inchangés.
exprimer <- function(analyse, expression) {
  t <- analyse$nutriments
  if (expression == "jour") return(t)
  b <- analyse$bilan
  par <- switch(expression, kg = b$poids, kg_metabolique = b$poids_metabolique, `1000kcal` = b$besoin_entretien / 1000, densite = b$apport / 1000)
  suffixe <- switch(expression, kg = "/kg", kg_metabolique = "/kg de poids m\u00e9tabolique", `1000kcal` = "/1000 kcal", densite = "/1000 kcal de ration")
  i <- !t$rapport & t$etiquette != "ENERGIE"
  colonnes <- c("valeur", "min", "optimin", "optimax", "max", "maladie_min", "maladie_max")
  t[i, colonnes] <- t[i, colonnes] / par
  t$unite[i] <- paste0(t$unite[i], suffixe)
  t
}

# Analyses de toutes les rations demandées ; `rations` limite à certaines rations.
analyses_de <- function(animal, base, rations = NULL) {
  base <- la_base(base)
  r <- vn_rations(animal, base)
  if (!is.null(rations)) r <- r[r$id %in% rations, ]
  troupeaux <- DBI::dbGetQuery(base$con, "SELECT uuid, nom FROM ANIMALS WHERE herdTypesJson IS NOT NULL")
  ecartes <- unique(r$animal_id[r$animal_id %in% troupeaux$uuid])
  if (length(ecartes)) {
    texte <- paste0("Troupeau non analys\u00e9 (\u00e0 faire dans l'application, groupe par groupe) : ",
                    paste(troupeaux$nom[match(ecartes, troupeaux$uuid)], collapse = ", "))
    if (!is.null(animal) && all(r$animal_id %in% ecartes)) stop(texte, call. = FALSE)
    message(texte)
  }
  r <- r[!r$animal_id %in% ecartes, ]
  if (!nrow(r)) return(list())
  c <- vn_consultations(if (is.null(animal)) NULL else unique(r$animal_id), base)
  l <- vn_ration_aliments(if (is.null(animal)) NULL else unique(r$animal_id), base)
  l <- split(l, factor(l$ration_id, r$id))
  fiches_aliments(base, unlist(lapply(l, function(x) x$aliment_id)))
  lapply(stats::setNames(seq_len(nrow(r)), r$id), function(i) {
    analyser_ration(base, c[match(r$consultation_id[i], c$id), ], r[i, ], l[[i]])
  })
}
