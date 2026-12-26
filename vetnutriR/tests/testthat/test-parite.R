# Les résultats doivent être ceux de l'application (fichiers écrits par la tâche Gradle exportPaquetR).

attendu <- function(nom) {
  utils::read.csv(extdata("exemple", paste0("attendu_", nom, ".csv")), encoding = "UTF-8", na.strings = "", stringsAsFactors = FALSE)
}

test_that("les équations donnent les résultats de l'application", {
  brut <- utils::read.csv(extdata("exemple", "attendu_equations.csv"), encoding = "UTF-8", na.strings = character(),
                          colClasses = "character")
  for (i in seq_len(nrow(brut))) {
    paires <- strsplit(strsplit(brut$variables[i], " ")[[1]], "=")
    v <- stats::setNames(as.numeric(vapply(paires, `[`, "", 2)), vapply(paires, `[`, "", 1))
    r <- vn_evaluer(brut$expression[i], v)
    nom <- substr(brut$expression[i], 1, 40)
    if (brut$resultat[i] == "") expect_true(is.na(r) && !is.nan(r), info = nom)
    else if (brut$resultat[i] == "NaN") expect_true(is.nan(r), info = nom)
    else expect_equal(r, as.numeric(brut$resultat[i]), tolerance = 1e-12, info = nom)
  }
})

test_that("les bilans énergétiques sont ceux de l'application", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  a <- attendu("bilans")
  b <- suppressMessages(vn_bilans(base = base))
  expect_setequal(b$ration_id, a$ration)
  b <- b[match(a$ration, b$ration_id), ]
  colonnes <- c(poids = "poids", poids_metabolique = "poids_metabolique", bee = "besoin_entretien", k = "coefficient",
                besoin_apres_k = "besoin_apres_k", energie_additionnelle = "energie_additionnelle", besoin_total = "besoin",
                apport = "apport", couverture = "couverture")
  for (n in names(colonnes)) expect_equal(b[[colonnes[n]]], a[[n]], tolerance = 1e-10, info = n)
})

test_that("les apports, seuils et statuts sont ceux de l'application", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  a <- attendu("nutriments")
  t <- suppressMessages(vn_apports(base = base))
  cle <- function(ration, etiquette) paste(ration, etiquette)
  expect_setequal(cle(t$ration_id, t$etiquette), cle(a$ration, a$etiquette))
  t <- t[match(cle(a$ration, a$etiquette), cle(t$ration_id, t$etiquette)), ]
  for (n in c("complet", "statut", "critique", "niveau_bas", "niveau_haut")) {
    expect_identical(as.character(t[[n]]), as.character(a[[n]]), info = n)
  }
  # L'énergie est jugée à ±10 % du besoin total : bande propre au calcul, absente du référentiel
  hors_energie <- a$etiquette != "ENERGIE"
  for (n in c("valeur", "min", "optimin", "optimax", "max", "maladie_min", "maladie_max", "pct_bas", "pct_haut")) {
    expect_equal(as.numeric(t[[n]])[hors_energie | n == "valeur"], as.numeric(a[[n]])[hors_energie | n == "valeur"],
                 tolerance = 1e-10, info = n)
  }
})

test_that("la part de chaque aliment est celle de l'application", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  a <- attendu("contributions")
  obtenu <- do.call(rbind, lapply(unique(a$ration), function(r) {
    x <- suppressMessages(analyses_de(NULL, base, r))[[1]]$contributions
    cbind(ration = r, x[x$etiquette %in% a$etiquette, ])
  }))
  cle <- function(d, aliment) paste(d$ration, d$etiquette, d[[aliment]])
  expect_setequal(cle(obtenu, "aliment_id"), cle(a, "aliment"))
  expect_equal(obtenu$apport[match(cle(a, "aliment"), cle(obtenu, "aliment_id"))], a$contribution, tolerance = 1e-10)
})

test_that("les valeurs d'un document sont écrites comme par l'application", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  a <- attendu("valeurs")
  obtenu <- do.call(rbind, lapply(unique(a$consultation), function(c) {
    animal <- DBI::dbGetQuery(base$con, "SELECT idAnim FROM CONSULTATIONS WHERE uuid = ?", list(c))$idAnim
    cbind(consultation = c, suppressMessages(vn_valeurs(animal, consultation = c, base = base))[c("cle", "texte")])
  }))
  t <- obtenu$texte[match(paste(a$consultation, a$cle), paste(obtenu$consultation, obtenu$cle))]
  expect_identical(t, a$texte)
})
