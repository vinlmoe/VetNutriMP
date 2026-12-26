# Fenêtre de choix : ce que l'utilisateur choisit devient ce que le document appelle.

skip_if_not_installed("shiny")

serveur <- function(mode = "libre", animal = "Rex", consultation = "2025-06-16", ...) {
  etat <- new.env()
  etat$sessions <- 0L
  etat$vue <- FALSE
  # La session simulée n'a pas de mot de passe dans son adresse
  serveur_choix(mode, animal, consultation, vn_exemple(), jeton = NULL, etat, ...)
}

test_that("le choix d'un graphique donne son nom, l'animal et la consultation", {
  shiny::testServer(serveur(), {
    session$setInputs(cherche = "", animal = "ex-rex", consultation = "ex-rex-c2", genre = "figure", figure = "poids", largeur = 12)
    expect_equal(length(trouves()), 4)
    expect_equal(choix()[c("animal", "consultation", "nom", "largeur")], list(animal = "Rex", consultation = "2025-06-16", nom = "poids", largeur = 12))
    session$setInputs(figure = "couverture", ration_figure = "ration2.", nutriments = c("CAL", "PHOS"))
    expect_equal(choix()$nom, "ration2.couverture.CAL+PHOS")
    session$setInputs(figure = "evolution", suivie = "besoin")
    expect_equal(choix()$nom, "evolution.besoin")
    expect_s3_class(figure(), "ggplot")
    session$setInputs(genre = "valeur", valeur = "poids")
    expect_equal(choix()$texte, "35,4\u00a0kg")
    session$setInputs(genre = "tableau", tableau = "aliments", ration_tableau = "")
    expect_equal(choix()$nom, "aliments")
    session$setInputs(tableau = "pesees", ration_tableau = "ration2.")
    expect_equal(choix()$nom, "pesees")
  })
})

test_that("la recherche porte sur le nom, le dossier, la race et le propriétaire, sans accents", {
  shiny::testServer(serveur(), {
    session$setInputs(cherche = "EX-002")
    expect_equal(animaux()$nom[trouves()], "Mina")
    session$setInputs(cherche = "camille europeen")
    expect_equal(animaux()$nom[trouves()], "Mina")
    session$setInputs(cherche = "zzz")
    expect_length(trouves(), 0)
    expect_match(output$compte, "Aucun")
  })
})

test_that("« toujours la dernière » ne fige pas la date", {
  shiny::testServer(serveur(), {
    session$setInputs(cherche = "", animal = "ex-rex", consultation = "derniere", genre = "figure", figure = "poids", largeur = 14)
    expect_equal(choix()$consultation, "")
    expect_equal(choix()$consultation_id, "")
    expect_equal(code_animal(choix()), "\\vnanimal{Rex}")
  })
})

test_that("sans le mot de passe de la fenêtre, rien n'est montré", {
  etat <- new.env()
  etat$sessions <- 0L
  etat$vue <- FALSE
  shiny::testServer(serveur_choix("libre", NULL, NULL, vn_exemple(), "secret", etat), {
    session$setInputs(cherche = "", animal = "ex-rex", consultation = "ex-rex-c2")
    expect_error(animaux(), class = "shiny.silent.error")
    expect_error(dossier(), class = "shiny.silent.error")
  })
})

test_that("chaque type de graphique et de tableau de la fenêtre existe", {
  d <- vn_dossier("Rex", "2025-06-16", base = vn_exemple())
  expect_setequal(TYPES_FIGURES, c(FIGURES, "evolution"))
  expect_setequal(TYPES_TABLEAUX, TABLEAUX)
  for (mode in c("libre", "editeur", "word", "powerpoint", "animal")) {
    page <- as.character(page_choix(mode, attr(d, "base"), c(Rex = "a", Mina = "b")))
    expect_match(page, "Consultation", fixed = TRUE)
    expect_equal(grepl("data-value=\"tableau\"", page, fixed = TRUE), mode %in% c("libre", "editeur"))
    expect_equal(grepl("data-value=\"groupes\"", page, fixed = TRUE), mode != "animal")
    expect_equal(grepl("id=\"copier\"", page, fixed = TRUE), mode == "libre")
  }
  expect_match(tableau_html(vn_tableau(d, "aliments")), "Poulet")
})

test_that("un animal est désigné par son nom, sinon son dossier, sinon son identifiant", {
  a <- data.frame(id = c("i1", "i2", "i3", "i4"), dossier = c("D1", "D2", NA, "Lola"), nom = c("Rex", "R\u00e9x", "R\u00e9x", "Lola"))
  expect_equal(vapply(1:4, designer_animal, "", animaux = a), c("D1", "D2", "i3", "Lola"))
  a <- data.frame(id = c("i1", "i2", "i3"), dossier = c("D1", "Lola", NA), nom = c("Lola", "Mina", "50%"))
  expect_equal(vapply(1:3, designer_animal, "", animaux = a), c("D1", "Mina", "i3"))
  c <- data.frame(id = c("c1", "c2", "c3"), date = as.Date(c("2025-01-01", "2025-01-01", "2025-02-01")))
  expect_equal(vapply(c("", "c1", "c3"), designer_consultation, "", consultations = c, USE.NAMES = FALSE), c("", "c1", "2025-02-01"))
})

choix_rex <- list(genre = "figure", nom = "couverture.CAL+PHOS", animal = "Rex", consultation = "2025-06-16", largeur = 12.5, taille = c(16, 8))

test_that("le texte inséré suit le document ouvert", {
  expect_equal(format_document("a/note.Rmd", ""), "rmarkdown")
  expect_equal(format_document("cours.Rnw", ""), "latex")
  expect_equal(format_document("calcul.R", ""), "r")
  expect_equal(format_document("", c("\\documentclass{article}")), "latex")
  latex <- code_document(choix_rex, "latex")
  expect_equal(latex, "\\vnanimal[2025-06-16]{Rex}\n\\vnfigure[width=12.5cm]{couverture.CAL+PHOS}")
  # L'animal en cours n'est pas répété ; un autre l'est
  expect_equal(code_document(choix_rex, "latex", c("a", "\\vnanimal[2025-06-16]{Rex} x")), "\\vnfigure[width=12.5cm]{couverture.CAL+PHOS}")
  expect_equal(code_document(choix_rex, "latex", c("\\vnanimal[2025-06-16]{Rex}", "\\vnanimal{Mina}")), latex)
  expect_match(code_document(choix_rex, "rmarkdown"), "^```\\{r, echo=FALSE, fig.width=6.3")
  valeur <- utils::modifyList(choix_rex, list(genre = "valeur", nom = "poids", consultation = ""))
  expect_equal(code_document(valeur, "rmarkdown"), "`r vetnutriR::vn_valeur(\"Rex\", \"poids\")`")
  expect_equal(code_repere(choix_rex), "{{figure:couverture.CAL+PHOS 12,5cm}}")
  # L'appel R écrit fonctionne
  vn_exemple()
  expect_s3_class(eval(parse(text = code_document(choix_rex, "r"))), "ggplot")
  expect_equal(eval(parse(text = code_r(utils::modifyList(valeur, list(animal = "Mina"))))), "4,3\u00a0kg")
})

test_that("dans RStudio, le choix s'écrit à l'endroit du curseur", {
  skip_if_not_installed("rstudioapi")
  ecrit <- NULL
  curseur <- list(list(range = list(start = c(row = 3, column = 1), end = c(row = 3, column = 1)), text = ""))
  local_mocked_bindings(
    getActiveDocumentContext = function() list(id = "x", path = "note.tex", contents = c("\\usepackage{vetnutri}", "\\vnanimal[2025-06-16]{Rex}", ""), selection = curseur),
    insertText = function(location, text, id) ecrit <<- text, .package = "rstudioapi"
  )
  local_mocked_bindings(fenetre = function(...) choix_rex)
  vn_exemple()
  vn_inserer()
  expect_equal(ecrit, "\\vnfigure[width=12.5cm]{couverture.CAL+PHOS}")
  ecrit <- NULL
  local_mocked_bindings(fenetre = function(...) NULL)
  vn_inserer()
  expect_null(ecrit)
})

test_that("ouvrir la fenêtre ne change pas le tirage au hasard de l'utilisateur", {
  set.seed(1)
  attendu <- stats::runif(2)
  set.seed(1)
  premier <- stats::runif(1)
  expect_equal(nchar(mot_au_hasard(32)), 32)
  expect_false(mot_au_hasard(32) == mot_au_hasard(32))
  expect_equal(c(premier, stats::runif(1)), attendu)
})

test_that("l'onglet Groupes répartit les rations et enregistre la comparaison à mesure", {
  unlink(fichier_comparaisons())
  r <- vn_rations(base = vn_exemple())
  r <- r[r$animal == "Rex", "id"]
  shiny::testServer(serveur(), {
    session$setInputs(cherche = "", animal = "ex-rex", consultation = "ex-rex-c2", genre = "groupes", portee = "trouves", cherche_ration = "", comparaison = "", titre_groupes = "Mon essai",
                      valeurs_groupes = c("energie", "PROTEINE", "CAP"), expression = "densite", presentation = "figure", largeur_groupes = 15)
    expect_error(choix(), class = "shiny.silent.error")
    session$setInputs(rations = r[1:3], groupe = "\u00a0nouveau", ajouter = 1)
    expect_equal(vn_comparaisons()$cle, "mon-essai")
    session$setInputs(rations = r[4:5], groupe = "\u00a0nouveau", ajouter = 2)
    # Les rations d'un troupeau, qui ne s'analysent pas, ne sont pas proposées
    expect_equal(output$compte_rations, "8 rations")
    session$setInputs(cherche_ration = "croquettes mina")
    expect_equal(output$compte_rations, "1 ration")
    # Un rapport ne s'exprime que d'une façon
    expect_equal(choix()[c("genre", "groupes", "nom", "largeur")], list(genre = "figure", groupes = TRUE, nom = "groupes.mon-essai.energie+PROTEINE.densite+CAP", largeur = 15))
    expect_equal(code_latex(choix()), "\\vnfigure[width=15cm]{groupes.mon-essai.energie+PROTEINE.densite+CAP}")
    # Ajouter ailleurs déplace
    session$setInputs(rations = r[3], groupe = "Groupe 2", ajouter = 3)
    expect_equal(vn_comparaison("mon-essai", vn_exemple())$groupes, list("Groupe 1" = r[1:2], "Groupe 2" = r[c(4, 5, 3)]))
    # Renommer garde la clé ; un nom déjà pris est refusé
    session$setInputs(renommer = list(groupe = 1, nom = "Avant"))
    session$setInputs(renommer = list(groupe = 2, nom = "Avant"))
    session$setInputs(retirer = list(groupe = 2, ration = r[3]))
    session$setInputs(titre_groupes = "Autre titre")
    session$elapse(1000)
    expect_equal(vn_comparaisons()[c("cle", "nom", "rations")], data.frame(cle = "mon-essai", nom = "Autre titre", rations = 4L))
    expect_named(vn_comparaison("mon-essai", vn_exemple())$groupes, c("Avant", "Groupe 2"))
    session$setInputs(presentation = "tableau")
    expect_equal(code_r(choix()), "vetnutriR::vn_tableau_groupes(\"mon-essai\", \"energie+PROTEINE.densite+CAP\")")
    # Une nouvelle comparaison du même nom ne remplace pas la première
    session$setInputs(comparaison = "mon-essai")
    session$setInputs(comparaison = "", titre_groupes = "Mon essai")
    session$setInputs(rations = r[1], groupe = "\u00a0nouveau", ajouter = 4)
    expect_equal(vn_comparaisons()$cle, c("mon-essai", "mon-essai-2"))
    session$setInputs(oublier = 1)
    expect_equal(vn_comparaisons()$cle, "mon-essai")
  })
})
