# Rations réparties en groupes : valeurs, boîtes à moustaches, enregistrement, documents.

sans_comparaison <- function() unlink(fichier_comparaisons())
rations <- function() {
  r <- vn_rations(base = vn_exemple())
  r[r$animal != "Meute de la ferme", ]
}

test_that("les groupes se donnent par lignes, identifiants, noms d'animaux ou colonne", {
  sans_comparaison()
  r <- rations()
  rex <- r[r$animal == "Rex", ]
  c <- vn_comparer(list(Rex = rex, Autres = c("Mina", "Pixel")))
  expect_equal(c$groupes$Rex, rex$id)
  expect_equal(c$groupes$Autres, r$id[match(c("Mina", "Pixel"), r$animal)])
  expect_null(c$cle)
  r$groupe <- ifelse(r$animal == "Rex", "A", ifelse(r$animal == "Mina", "B", NA))
  expect_equal(vn_comparer(r)$groupes[c("A", "B")], list(A = rex$id, B = r$id[r$animal == "Mina"]))
  expect_error(vn_comparer(list(rex)), "nom")
  expect_error(vn_comparer(rex), "groupe")
  expect_error(vn_comparer(list(A = character())), "aucune ration")
  expect_error(vn_comparer(stats::setNames(rep(list("Mina"), 9), 1:9)), "8 groupes")
  expect_length(vn_comparaisons()$cle, 0)
})

test_that("chaque valeur est celle de l'analyse de la ration", {
  c <- vn_comparer(list(Rex = "Rex", Mina = "Mina"))
  v <- vn_donnees_groupes(c, "energie+couverture+PROTEINE+PROTEINE.densite+PROTEINE.kg+proteine.1000KCAL+CAP")
  d <- vn_dossier("Rex", base = vn_exemple())
  a <- d$analyses[[d$principale]]
  rex <- stats::setNames(v$valeur, v$cle)[v$groupe == "Rex"]
  p <- a$nutriments$valeur[a$nutriments$etiquette == "PROTEINE"]
  expect_equal(unname(rex["energie"]), a$bilan$apport)
  expect_equal(unname(rex["PROTEINE"]), p)
  expect_equal(unname(rex["PROTEINE.densite"]), p / a$bilan$apport * 1000)
  expect_equal(unname(rex["PROTEINE.kg"]), p / a$bilan$poids)
  expect_true("PROTEINE.1000kcal" %in% v$cle)
  expect_equal(nrow(v), 2 * length(unique(v$cle)))
  expect_error(vn_donnees_groupes(c, "PROTEINES"), "PROTEINE")
  expect_error(vn_donnees_groupes(c, "PROTEINE.zzz"), "inconnue")
  expect_error(vn_donnees_groupes(c, ""), "Aucune valeur")
})

test_that("une boîte demande trois rations, chaque ration garde son point", {
  r <- rations()
  c <- vn_comparer(list(Trois = r$id[1:3], Deux = r$id[4:5]))
  g <- vn_graphique_groupes(c, c("energie", "VITK.densite"))
  couches <- lapply(seq_along(g$layers), function(i) ggplot2::layer_data(g, i))
  boites <- couches[[1]]
  expect_true(all(c("ymin", "lower", "middle", "upper", "ymax") %in% names(boites)))
  # Seul le groupe de trois rations en a une
  expect_equal(unique(boites$x), 1)
  v <- vn_donnees_groupes(c, "energie")$valeur[1:3]
  expect_equal(unlist(boites[boites$PANEL == 1, c("lower", "middle", "upper")], use.names = FALSE), stats::quantile(v, c(.25, .5, .75), names = FALSE))
  # Points pleins et cercles vides (minimums) : une marque par ration et par valeur
  expect_equal(nrow(couches[[2]]) + nrow(couches[[3]]), nrow(suppressMessages(vn_donnees_groupes(c, c("energie", "VITK.densite")))))
  expect_match(g$labels$caption, "Cercle vide", fixed = TRUE)
  t <- vn_tableau_groupes(c, "energie")
  expect_equal(t$donnees$n, c("3", "2"))
  expect_equal(t$donnees$quartiles == "\u2014", c(FALSE, TRUE))
  f <- tempfile(fileext = ".png")
  expect_silent(ecrire_figure(g, f))
  expect_gt(file.size(f), 1000)
})

test_that("une comparaison enregistrée se relit, se remplace et s'oublie", {
  sans_comparaison()
  base <- vn_exemple()
  vn_comparer(list("Été" = "Rex", "Hiver" = "Mina"), nom = "Croquettes / ménagère", base = base)
  expect_equal(vn_comparaisons(), data.frame(cle = "croquettes-menagere", nom = "Croquettes / ménagère", groupes = 2L, rations = 2L))
  # Une seule ration par groupe reste une liste dans le fichier
  expect_equal(vn_comparaison("Croquettes / Ménagère", base)$groupes, vn_comparer(list("Été" = "Rex", "Hiver" = "Mina"))$groupes)
  # Ni valeur ni nom d'animal dans le fichier
  expect_false(any(grepl("Rex|kcal", readLines(fichier_comparaisons(), encoding = "UTF-8"))))
  vn_comparer(list(Tous = c("Rex", "Mina", "Pixel")), nom = "croquettes ménagère")
  expect_equal(vn_comparaisons()$rations, 3)
  expect_s3_class(vn_figure(nom = "groupes.croquettes-menagere.energie", base = base), "ggplot")
  expect_s3_class(vn_tableau(nom = "groupes.croquettes-menagere.energie", base = base), "vn_tableau")
  expect_error(vn_figure(nom = "groupes.croquettes-menagere", base = base), "valeurs")
  expect_error(vn_figure(nom = "groupes.zzz.energie", base = base), "croquettes-menagere")
  vn_oublier_comparaison("croquettes-menagere")
  expect_equal(nrow(vn_comparaisons()), 0)
  expect_error(vn_comparaison("croquettes-menagere", base), "inconnue")
})

test_that("une ration absente ou d'un troupeau est dite, jamais comptée", {
  base <- vn_exemple()
  tout <- vn_rations(base = base)
  c <- nouvelle_comparaison("Essai", "essai", list(A = c(rations()$id[1:2], "disparue", tout$id[tout$animal == "Meute de la ferme"])), base)
  expect_message(v <- vn_donnees_groupes(c, "energie"), "2 rations non comptées", fixed = TRUE)
  expect_equal(nrow(v), 2)
  expect_match(vn_graphique_groupes(c, "energie")$labels$caption, "2 rations non comptées", fixed = TRUE)
  expect_error(vn_donnees_groupes(nouvelle_comparaison("Essai", "essai", list(A = "disparue"), base), "energie"), "analysable")
})

test_that("LaTeX, Word et PowerPoint appellent une comparaison sans désigner d'animal", {
  sans_comparaison()
  r <- rations()
  vn_comparer(list(A = r$id[1:3], B = r$id[4:7]), nom = "essai", base = vn_exemple())
  # LaTeX
  d <- tempfile("latex-")
  dir.create(d)
  f <- file.path(d, "essai.tex")
  writeLines(c("\\documentclass{article}\\usepackage{vetnutri}\\begin{document}", "\\vnbase{exemple}", "\\vnfigure{groupes.essai.energie+CAL.densite}", "\\vntableau{groupes.essai.energie}", "\\end{document}"), f)
  suppressMessages(vn_actualiser(f))
  expect_true(file.exists(file.path(d, "vetnutri", "figures", "groupes.essai.energie+CAL.densite.pdf")))
  expect_true(file.exists(file.path(d, "vetnutri", "tableaux", "groupes.essai.energie.tex")))
  # Word et PowerPoint : macros
  for (module in c("word", "powerpoint")) {
    e <- demande_office(module, "action=actualiser", "base=exemple", "element=groupes\tfigure\tgroupes.essai.energie", "element=groupes\tfigure\tgroupes.oubliee.energie")
    expect_true(vn_demande(file.path(e, "demande.txt")))
    l <- reponse_office(e)$lignes
    expect_equal(l$figure[[1]][2:3], c("groupes", "groupes.essai.energie"))
    expect_true(file.exists(file.path(e, l$figure[[1]][5])))
    expect_match(l$perdu[[1]][3], "oubliee")
    expect_null(l$dossier)
  }
  # Modèle Word à repères
  for (p in c("officer", "flextable", "xml2")) skip_if_not_installed(p)
  m <- officer::body_add_par(officer::body_add_par(officer::read_docx(), "{{figure:groupes.essai.PROTEINE.densite 12cm}}"), "{{tableau:groupes.essai.energie}}")
  modele <- tempfile(fileext = ".docx")
  print(m, target = modele)
  s <- tempfile(fileext = ".docx")
  expect_no_warning(suppressMessages(vn_remplir_word(modele, "Rex", s, base = vn_exemple())))
  xml <- officer::docx_body_xml(officer::read_docx(s))
  expect_length(xml2::xml_find_all(xml, "//w:drawing"), 1)
  expect_length(xml2::xml_find_all(xml, "//w:tbl"), 1)
  expect_no_match(xml2::xml_text(xml), "{{", fixed = TRUE)
})
