# Modules LaTeX et Word : ce qu'ils demandent, ce que R leur répond.

document <- function(...) {
  dossier <- tempfile("module-")
  dir.create(dossier)
  fichier <- file.path(dossier, "essai.tex")
  writeLines(c("\\documentclass{article}", "\\usepackage[T1]{fontenc}", "\\usepackage[utf8]{inputenc}", "\\usepackage{vetnutri}", "\\begin{document}", ..., "\\end{document}"), fichier, useBytes = TRUE)
  fichier
}
lire <- function(...) readLines(file.path(...), encoding = "UTF-8", warn = FALSE)
lire_utf16 <- function(fichier) {
  o <- readBin(fichier, "raw", file.size(fichier))
  expect_identical(o[1:2], as.raw(c(0xff, 0xfe)))
  strsplit(iconv(list(o[-(1:2)]), "UTF-16LE", "UTF-8"), "\r\n", fixed = TRUE)[[1]]
}
demande_word <- function(...) {
  dossier <- tempfile("word-")
  dir.create(dossier)
  texte <- paste0("module=word\r\n", paste0(c(...), collapse = "\r\n"), "\r\n")
  # Comme le module : UTF-16 avec repère
  writeBin(c(as.raw(c(0xff, 0xfe)), iconv(texte, "UTF-8", "UTF-16LE", toRaw = TRUE)[[1]]), file.path(dossier, "demande.txt"))
  dossier
}

test_that("vn_actualiser lit les animaux du document, sans les commentaires", {
  f <- document("\\vnbase{exemple}", "\\vnanimal[16/06/2025]{Rex} \\vnvaleur{poids}", "% \\vnanimal{Inconnu}", "\\vnanimal{Mina}", "100\\% \\vnanimal {Pixel}")
  d <- vn_actualiser(f)
  expect_equal(basename(d), c("rex-2025-06-16", "mina-2025-05-06", basename(d)[3]))
  index <- lire(dirname(f), "vetnutri", "index.tex")
  expect_equal(index[1:2], c("\\vnassocier{Rex}{16/06/2025}{rex-2025-06-16}", "\\vnassocier{Mina}{}{mina-2025-05-06}"))
  expect_true(all(file.exists(file.path(d, "valeurs.tex")), file.exists(file.path(d[1], "figures", "poids.pdf"))))
  expect_true(any(lire(d[1], "valeurs.tex") == "\\vndefinir{poids}{35,4~kg}{35.4}"))
  # Rien n'a changé dans la base : rien n'est refait
  avant <- file.mtime(file.path(d, "valeurs.tex"))
  Sys.sleep(0.05)
  vn_actualiser(f)
  expect_equal(file.mtime(file.path(d, "valeurs.tex")), avant)
  expect_equal(lire(dirname(f), "vetnutri", "index.tex"), index)
})

test_that("vn_actualiser garde ouverte la base de l'utilisateur et dit ce qui manque", {
  base <- vn_exemple()
  vn_actualiser(document("\\vnbase{exemple}\\vnanimal{Rex}"))
  expect_true(DBI::dbIsValid(base$con))
  expect_equal(nrow(vn_animaux()), 4)
  expect_error(vn_actualiser(document("Bonjour")), "Aucun")
  expect_error(vn_actualiser(document("\\vnbase{exemple}\\vnanimal{Zorro}")), "Zorro")
})

test_that("le module LaTeX s'installe avec le programme R de l'ordinateur", {
  d <- tempfile("texmf-")
  expect_message(vn_installer_latex(d), "usepackage")
  expect_true(file.exists(file.path(d, "vetnutri.sty")))
  expect_match(paste(lire(d, "vetnutri.cfg"), collapse = " "), "Rscript", fixed = TRUE)
})

test_that("une demande LaTeX refusée laisse une erreur lisible dans le document", {
  d <- tempfile("latex-")
  dir.create(d)
  writeLines(c("module=latex", "animal=Zorro", "consultation=", "base=exemple"), file.path(d, "vetnutri-demande.txt"))
  expect_false(vn_demande(file.path(d, "vetnutri-demande.txt")))
  expect_match(lire(d, "vetnutri", "erreur.tex"), "^\\\\vnerreur\\{.*Zorro.*\\}$")
  # Corrigée : l'erreur s'efface
  writeLines(c("module=latex", "animal=Rex", "consultation=", "base=exemple"), file.path(d, "vetnutri-demande.txt"))
  expect_true(vn_demande(file.path(d, "vetnutri-demande.txt")))
  expect_false(file.exists(file.path(d, "vetnutri", "erreur.tex")))
  expect_false(file.exists(file.path(d, "vetnutri-demande.txt")))
})

test_that("un document compilé avec -shell-escape lit la base tout seul", {
  skip_if_not(nzchar(Sys.which("pdflatex")), "pdflatex absent")
  skip_if_not(nzchar(Sys.which("pdftotext")), "pdftotext absent")
  f <- document("\\vnbase{exemple}\\vnanimal[2025-06-16]{Rex} Poids \\vnvaleur{poids}", "\\vnfigure[width=6cm]{poids}", "\\vnanimal{Mina} puis \\vnvaleur{poids}")
  suppressMessages(vn_installer_latex(dirname(f)))
  ancien <- setwd(dirname(f))
  on.exit(setwd(ancien))
  sortie <- suppressWarnings(system2("pdflatex", c("-interaction=nonstopmode", "-halt-on-error", "-shell-escape", "essai.tex"), stdout = TRUE, stderr = TRUE,
                                     env = paste0("R_LIBS=", shQuote(paste(.libPaths(), collapse = .Platform$path.sep)))))
  expect_true(file.exists("essai.pdf"), info = paste(utils::tail(sortie, 20), collapse = "\n"))
  texte <- paste(system2("pdftotext", c("essai.pdf", "-"), stdout = TRUE), collapse = " ")
  expect_match(texte, "Poids 35,4 kg", fixed = TRUE)
  expect_match(texte, "puis 4,3 kg", fixed = TRUE)
})

test_that("le module Word reçoit les valeurs, les figures et les erreurs", {
  d <- demande_word("animal=Rex", "consultation=16/06/2025", "base=exemple")
  expect_true(vn_demande(file.path(d, "demande.txt")))
  expect_equal(lire_utf16(file.path(d, "reponse.txt")), c("OK", "Rex, consultation du 16/06/2025"))
  v <- strsplit(lire_utf16(file.path(d, "valeurs.txt")), "\t", fixed = TRUE)
  expect_true(all(lengths(v) == 4))
  attendu <- vn_valeurs({ vn_exemple(); "Rex" }, consultation = "2025-06-16")
  expect_equal(vapply(v, `[`, "", 1), attendu$cle)
  expect_equal(v[[which(attendu$cle == "poids")]][3], "35,4\u00a0kg")
  expect_match(v[[which(attendu$cle == "PROTEINE")]][4], "proteines")
  f <- strsplit(lire_utf16(file.path(d, "figures.txt")), "\t", fixed = TRUE)
  expect_true(all(lengths(f) == 4))
  expect_true(all(file.exists(file.path(d, "figures", paste0(c(vapply(f, `[`, "", 1), "absente"), ".png")))))
  d <- demande_word("animal=Zorro", "consultation=", "base=exemple")
  expect_false(vn_demande(file.path(d, "demande.txt")))
  r <- lire_utf16(file.path(d, "reponse.txt"))
  expect_equal(r[1], "ERREUR")
  expect_match(r[2], "Zorro")
})

test_that("le module Word s'écrit dans l'alphabet que lit l'éditeur de macros", {
  d <- tempfile("bas-")
  f <- suppressMessages(vn_installer_word(d))
  o <- readBin(f, "raw", file.size(f))
  expect_equal(sum(o == as.raw(0x0a)), sum(o == as.raw(0x0d)))
  t <- iconv(rawToChar(o), "CP1252", "UTF-8")
  expect_false(is.na(t))
  expect_match(t, "^Attribute VB_Name = \"VetNutri\"")
  expect_match(t, "à l'endroit du curseur", fixed = TRUE)
  expect_match(t, "Rscript", fixed = TRUE)
  expect_false(grepl("@RSCRIPT@", t, fixed = TRUE))
  # VBA refuse une ligne de plus de 1023 caractères
  expect_lt(max(nchar(strsplit(t, "\r\n", fixed = TRUE)[[1]])), 1023)
})
