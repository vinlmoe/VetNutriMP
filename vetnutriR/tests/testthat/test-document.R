test_that("les clés sont uniques, sans tenir compte de la casse, et les mêmes pour tous les animaux", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  rex <- vn_valeurs("Rex", consultation = "2025-06-16", base = base)
  expect_false(anyDuplicated(tolower(rex$cle)) > 0)
  communes <- function(v) v$cle[!grepl("^ration[0-9]+\\.", v$cle)]
  expect_identical(communes(vn_valeurs("Mina", base = base)), communes(rex))
  expect_identical(communes(suppressMessages(vn_valeurs("Meute de la ferme", base = base))), communes(rex))
})

test_that("les valeurs se lisent en français", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  d <- vn_dossier("Rex", "2025-06-16", base = base)
  expect_equal(vn_valeur(d, "poids"), "35,4\u00a0kg")
  expect_equal(vn_valeur(d, "date"), "16\u00a0juin\u00a02025")
  expect_equal(vn_valeur(d, "ration2.ration"), "\u00c9tape \u00e0 33 kg")
  expect_equal(vn_valeur(d, "proteine.statut"), "sous l'optimum")
  expect_equal(vn_valeur(d, "CHL"), "non renseign\u00e9")
  expect_error(vn_valeur(d, "poid"), "poids")
  expect_equal(nombre(c(0, 0.0123, 1.5, 12.34, 1234.5, 12345, -2)), c("0", "0,012", "1,50", "12,3", "1234", "12\u00a0345", "\u22122,00"))
})

test_that("la ration et la consultation se choisissent", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  d <- vn_dossier("Rex", "2025-03-10", "ration menagere", base)
  expect_equal(vn_valeur(d, "ration"), "Ration m\u00e9nag\u00e8re")
  expect_equal(d$principale, 2L)
  expect_error(vn_dossier("Rex", "2020-01-01", base = base), "2025-06-16")
  expect_error(vn_dossier("Rex", ration = "autre", base = base), "Croquettes et compl")
})

test_that("tous les tableaux et figures se construisent, un nom inconnu est refusé", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  d <- vn_dossier("Rex", base = base)
  for (n in TABLEAUX) expect_s3_class(vn_tableau(d, n), "vn_tableau")
  for (n in FIGURES) expect_s3_class(vn_figure(d, n), "ggplot")
  expect_error(vn_tableau(d, "apport"), "apports")
  expect_null(vn_tableau(d, "ration9.apports"))
  part <- vn_tableau(d, "aliments")$donnees
  expect_equal(part[nrow(part), 4], "100\u00a0%")
  parts <- as.numeric(sub("\u00a0%", "", part[-nrow(part), 4]))
  expect_equal(sum(parts), 100, tolerance = 0.02)
})

test_that("le texte est échappé pour LaTeX", {
  expect_equal(vn_echapper("15 % de A&B_c #1 {x} ~ ^ \\"),
               "15 \\% de A\\&B\\_c \\#1 \\{x\\} \\textasciitilde{} \\textasciicircum{} \\textbackslash{}")
  expect_equal(vn_echapper("C18:2-n6 : 2 g"), "C18\\string:2-n6 : 2 g")
  expect_equal(vn_echapper("\u00e9t\u00e9 \u0153uf 5\u00a0\u00b5g \U1F415"), "\u00e9t\u00e9 \u0153uf 5~\\textmu{}g \\vncaractere{1F415}")
  expect_equal(vn_echapper(NA), NA_character_)
  expect_equal(echapper_reference("Voir https://ex.org/a_b. & co"), "Voir \\url{https://ex.org/a_b}. \\& co")
})

test_that("l'export LaTeX se compile et garde le document de l'utilisateur", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  sortie <- tempfile("tex-")
  suppressMessages(vn_exporter_latex("Rex", sortie, base = base))
  expect_true(all(c("valeurs.tex", "valeurs.csv", "vetnutri.sty", "bibliographie.bib", "document.tex") %in% list.files(sortie)))
  writeLines("% mon document", file.path(sortie, "document.tex"))
  suppressMessages(vn_exporter_latex("Rex", sortie, base = base))
  expect_equal(readLines(file.path(sortie, "document.tex")), "% mon document")

  skip_if(!nzchar(Sys.which("pdflatex")), "LaTeX absent")
  # Emploi depuis un document à soi, avec des clés inconnues et des accents
  writeLines(enc2utf8(c(
    "\\documentclass{article}", "\\usepackage[utf8]{inputenc}", "\\usepackage[T1]{fontenc}", "\\usepackage[french]{babel}",
    paste0("\\usepackage{", "vetnutri}"), "\\vndossier{.}", "\\begin{document}",
    "Poids \\vnvaleur{poids}, nombre \\vnnombre{poids}, absent \\vnvaleur{poids_ideal}, inconnu \\vnvaleur{rien}.",
    "\\vnsi{ration9.ration}{ERREUR}{pas de ration 9}", "\\vntableau{ecarts}", "\\vnfigure[width=8cm]{poids}", "\\vntableau{rien}", "\\end{document}"
  )), file.path(sortie, "essai.tex"), useBytes = TRUE)
  avant <- setwd(sortie)
  statut <- system2("pdflatex", c("-interaction=nonstopmode", "-halt-on-error", "essai.tex"), stdout = FALSE, stderr = FALSE)
  setwd(avant)
  expect_equal(statut, 0L)
  journal <- paste(readLines(file.path(sortie, "essai.log"), warn = FALSE), collapse = "\n")
  expect_match(journal, "Valeur inconnue : rien", useBytes = TRUE)
  unlink(sortie, recursive = TRUE)
})

test_that("le rapport PDF s'écrit", {
  skip_if(!nzchar(Sys.which("pdflatex")), "LaTeX absent")
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  f <- tempfile(fileext = ".pdf")
  suppressMessages(vn_rapport("Mina", f, base = base))
  expect_gt(file.size(f), 20000)
  expect_error(vn_rapport("Mina", "mina.odt", base = base), "docx")
})
