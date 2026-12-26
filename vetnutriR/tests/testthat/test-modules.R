# Modules LaTeX, Word et PowerPoint : ce qu'ils demandent, ce que R leur répond.

document <- function(...) {
  dossier <- tempfile("module-")
  dir.create(dossier)
  fichier <- file.path(dossier, "essai.tex")
  writeLines(c("\\documentclass{article}", "\\usepackage[T1]{fontenc}", "\\usepackage[utf8]{inputenc}", "\\usepackage{vetnutri}", "\\begin{document}", ..., "\\end{document}"), fichier, useBytes = TRUE)
  fichier
}
test_that("vn_actualiser lit les animaux du document, sans les commentaires", {
  f <- document("\\vnbase{exemple}", "\\vnanimal[16/06/2025]{Rex} \\vnvaleur{poids}", "% \\vnanimal{Inconnu}", "\\vnanimal{Mina}\\vnfigure[width=5cm]{evolution.poids}", "100\\% \\vnanimal {Pixel}")
  d <- vn_actualiser(f)
  expect_equal(basename(d), c("rex-2025-06-16", "mina-2025-05-06", basename(d)[3]))
  index <- lire(dirname(f), "vetnutri", "index.tex")
  expect_equal(index[1:2], c("\\vnassocier{Rex}{16/06/2025}{rex-2025-06-16}", "\\vnassocier{Mina}{}{mina-2025-05-06}"))
  expect_true(all(file.exists(file.path(d, "valeurs.tex")), file.exists(file.path(d[1], "figures", "poids.pdf"))))
  expect_true(any(lire(d[1], "valeurs.tex") == "\\vndefinir{poids}{35,4~kg}{35.4}"))
  # Une figure avec un choix est faite pour l'animal qui la précède
  expect_true(file.exists(file.path(d[2], "figures", "evolution.poids.pdf")))
  expect_false(file.exists(file.path(d[1], "figures", "evolution.poids.pdf")))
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
  f <- document("\\vnbase{exemple}\\vnanimal[2025-06-16]{Rex} Poids \\vnvaleur{poids}", "\\vnfigure[width=6cm]{poids}", "\\vnanimal{Mina} puis \\vnvaleur{poids}", "\\vnfigure{evolution.besoin}")
  suppressMessages(vn_installer_latex(dirname(f)))
  ancien <- setwd(dirname(f))
  on.exit(setwd(ancien))
  sortie <- suppressWarnings(system2("pdflatex", c("-interaction=nonstopmode", "-halt-on-error", "-shell-escape", "essai.tex"), stdout = TRUE, stderr = TRUE,
                                     env = paste0("R_LIBS=", shQuote(paste(.libPaths(), collapse = .Platform$path.sep)))))
  expect_true(file.exists("essai.pdf"), info = paste(utils::tail(sortie, 20), collapse = "\n"))
  texte <- paste(system2("pdftotext", c("essai.pdf", "-"), stdout = TRUE), collapse = " ")
  expect_match(texte, "Poids 35,4 kg", fixed = TRUE)
  expect_match(texte, "puis 4,3 kg", fixed = TRUE)
  # Figure avec un choix, faite pendant la compilation
  expect_match(texte, "Besoin \u00e9nerg\u00e9tique total, Mina", fixed = TRUE)
  expect_true(file.exists(file.path("vetnutri", "mina-2025-05-06", "figures", "evolution.besoin.pdf")))
})

test_that("Actualiser rend à Word ce que le document contient, et rien d'autre", {
  d <- demande_office("word", "action=actualiser", "base=exemple", "dossier=aaaa\tex-rex\tex-rex-c2\tRex", "dossier=bbbb\tex-mina\t\tMina", "dossier=cccc\tparti\t\tDisparu",
                    "element=aaaa\tvaleur\tpoids", "element=aaaa\tvaleur\tpoids", "element=aaaa\tfigure\tcouverture.CAL+PHOS", "element=bbbb\tvaleur\tpoids",
                    "element=bbbb\tvaleur\tration2.energie", "element=bbbb\tfigure\tzzz", "element=cccc\tvaleur\tpoids", "element=dddd\tvaleur\tpoids")
  expect_true(vn_demande(file.path(d, "demande.txt")))
  r <- reponse_office(d)
  expect_equal(r$etat, "OK")
  expect_equal(vapply(r$lignes$dossier, `[`, "", 5), c("Rex, 16/06/2025", "Mina, derni\u00e8re consultation, 06/05/2025"))
  expect_equal(lapply(r$lignes$valeur, `[`, c(2, 3, 5)), list(c("aaaa", "poids", "35,4\u00a0kg"), c("bbbb", "poids", "4,3\u00a0kg"), c("bbbb", "ration2.energie", "\u2014")))
  images <- vapply(r$lignes$figure, `[`, "", 5)
  expect_equal(length(unique(images)), 2)
  expect_true(all(file.exists(file.path(d, images))))
  # Ce qui manque est dit : une valeur d'un autre animal ne reste jamais sous ce nom
  expect_equal(vapply(r$lignes$absent, `[`, "", 3), c("ration2.energie", "zzz, Mina"))
  expect_equal(r$lignes$perdu[[1]][3], "Disparu")
  expect_equal(r$lignes$inconnu[[1]][2], "dddd")
})

test_that("Insérer rend à Word le choix fait dans la fenêtre", {
  recu <- NULL
  local_mocked_bindings(fenetre = function(mode, animal, consultation, ...) {
    recu <<- list(mode, animal, consultation)
    list(genre = "figure", nom = "evolution.poids", description = "Poids, Rex", largeur = 12.5, animal_id = "ex-rex", consultation_id = "")
  })
  d <- demande_office("word", "action=choisir", "base=exemple", "courant=aaaa", "dossier=aaaa\tex-mina\t\tMina")
  expect_true(vn_demande(file.path(d, "demande.txt")))
  expect_equal(recu, list("word", "ex-mina", ""))
  r <- reponse_office(d)
  code <- r$lignes$courant[[1]][2]
  expect_match(code, "^[a-z0-9]{4}$")
  expect_equal(r$lignes$dossier[[1]], c("dossier", code, "ex-rex", "", "Rex, derni\u00e8re consultation, 22/09/2025"))
  expect_equal(r$lignes$figure[[1]][c(2, 3, 6)], c(code, "evolution.poids", "12.5"))
  expect_true(file.exists(file.path(d, r$lignes$figure[[1]][5])))
  # Animal et consultation déjà dans le document : même code
  d <- demande_office("word", "action=choisir", "base=exemple", "dossier=aaaa\tex-rex\t\tRex")
  vn_demande(file.path(d, "demande.txt"))
  expect_equal(reponse_office(d)$lignes$courant[[1]][2], "aaaa")
  local_mocked_bindings(fenetre = function(...) NULL)
  vn_demande(file.path(d, "demande.txt"))
  expect_equal(reponse_office(d)$etat, "ANNULE")
})

test_that("Changer d'animal remplace celui choisi et relit tout le document", {
  proposes <- NULL
  local_mocked_bindings(fenetre = function(mode, animal, consultation, base, documents, ...) {
    proposes <<- documents
    list(animal_id = "ex-mina", consultation_id = "", remplace = "bbbb")
  })
  d <- demande_office("word", "action=animal", "base=exemple", "courant=bbbb", "dossier=aaaa\tex-pixel\t\tPixel", "dossier=bbbb\tex-rex\t\tRex", "element=aaaa\tvaleur\tespece", "element=bbbb\tvaleur\tpoids")
  expect_true(vn_demande(file.path(d, "demande.txt")))
  expect_equal(proposes, c(Rex = "bbbb", Pixel = "aaaa"))
  r <- reponse_office(d)
  expect_equal(r$lignes$dossier[[2]][2:4], c("bbbb", "ex-mina", ""))
  expect_equal(r$lignes$valeur[[2]][5], "4,3\u00a0kg")
})

test_that("une erreur arrive jusqu'à Word, et les échanges abandonnés sont retirés", {
  d <- demande_office("word", "action=zzz", "base=exemple")
  expect_false(vn_demande(file.path(d, "demande.txt")))
  expect_equal(lire_utf16(file.path(d, "reponse.txt"))[1], "ERREUR")
  racine <- tempfile("temp-")
  noms <- file.path(racine, c("vetnutri-20200101000000", "vetnutri-20200101000001", "vetnutri-autre", "vetnutri-20200101000002"))
  for (n in noms) dir.create(n, recursive = TRUE)
  Sys.setFileTime(noms[1:3], Sys.time() - 86400)
  nettoyer_anciens(noms[2])
  expect_equal(file.exists(noms), c(FALSE, TRUE, TRUE, TRUE))
})

test_that("le module Word s'écrit dans l'alphabet que lit l'éditeur de macros", {
  d <- tempfile("bas-")
  f <- suppressMessages(vn_installer_word(d))
  o <- readBin(f, "raw", file.size(f))
  expect_equal(sum(o == as.raw(0x0a)), sum(o == as.raw(0x0d)))
  t <- iconv(rawToChar(o), "CP1252", "UTF-8")
  expect_false(is.na(t))
  expect_match(t, "^Attribute VB_Name = \"VetNutri\"")
  expect_match(t, "à jour ce qui a été inséré", fixed = TRUE)
  expect_match(t, "Rscript", fixed = TRUE)
  expect_false(grepl("@RSCRIPT@", t, fixed = TRUE))
  # VBA refuse une ligne de plus de 1023 caractères
  expect_lt(max(nchar(strsplit(t, "\r\n", fixed = TRUE)[[1]])), 1023)
})

test_that("le module PowerPoint s'écrit avec la partie commune, et la même demande lui répond", {
  d <- tempfile("bas-")
  f <- suppressMessages(vn_installer_powerpoint(d))
  t <- iconv(rawToChar(readBin(f, "raw", file.size(f))), "CP1252", "UTF-8")
  lignes <- strsplit(t, "\r\n", fixed = TRUE)[[1]]
  expect_lt(max(nchar(lignes)), 1023)
  expect_match(t, "module=powerpoint", fixed = TRUE)
  expect_no_match(t, "@[A-Z]+@")
  # Une procédure n'est écrite qu'une fois, dans les deux modules
  w <- suppressMessages(vn_installer_word(d))
  for (x in list(lignes, strsplit(iconv(rawToChar(readBin(w, "raw", file.size(w))), "CP1252", "UTF-8"), "\r\n", fixed = TRUE)[[1]])) {
    noms <- sub("^(Private|Public) (Sub|Function) ([A-Za-z_]+).*", "\\3", grep("^(Private|Public) (Sub|Function) ", x, value = TRUE))
    expect_equal(anyDuplicated(noms), 0)
    expect_true(all(c("VetNutri_Inserer", "VetNutri_Actualiser", "VetNutri_ChangerAnimal") %in% noms))
  }
  recu <- NULL
  local_mocked_bindings(fenetre = function(mode, ...) {
    recu <<- mode
    list(genre = "valeur", nom = "poids", description = "Poids", texte = "35,4\u00a0kg", animal_id = "ex-rex", consultation_id = "ex-rex-c2")
  })
  e <- demande_office("powerpoint", "action=choisir", "base=exemple")
  expect_true(vn_demande(file.path(e, "demande.txt")))
  expect_equal(recu, "powerpoint")
  expect_equal(reponse_office(e)$lignes$valeur[[1]][3:5], c("poids", "Poids", "35,4\u00a0kg"))
})

test_that("Insérer une comparaison ne retient aucun animal", {
  local_mocked_bindings(fenetre = function(...) list(genre = "figure", groupes = TRUE, nom = "groupes.essai.energie", description = "Essai : \u00e9nergie", largeur = 14))
  suppressMessages(vn_comparer(list(A = "Rex", B = "Mina"), nom = "essai", base = vn_exemple()))
  d <- demande_office("word", "action=choisir", "base=exemple", "courant=aaaa", "dossier=aaaa\tex-mina\t\tMina")
  expect_true(vn_demande(file.path(d, "demande.txt")))
  r <- reponse_office(d)
  expect_equal(r$lignes$figure[[1]][c(2, 3, 4, 6)], c("groupes", "groupes.essai.energie", "Essai : \u00e9nergie", "14"))
  expect_null(r$lignes$dossier)
  expect_null(r$lignes$courant)
})
