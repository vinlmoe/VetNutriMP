test_that("la base d'exemple a le schéma connu du paquet", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  expect_equal(vn_requete("PRAGMA user_version", base = base)[[1]], VN_SCHEMA)
})

test_that("la base n'est jamais modifiée", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  expect_error(DBI::dbExecute(base$con, "DELETE FROM ANIMALS"), "readonly")
  expect_equal(nrow(vn_animaux(base)), 4)
})

test_that("une vraie base s'ouvre par son fichier, une base absente est expliquée", {
  dossier <- tempfile("vetnutri-")
  dir.create(dossier)
  fichier <- file.path(dossier, "vetnutri.db")
  con <- DBI::dbConnect(RSQLite::SQLite(), fichier)
  for (i in strsplit(paste(readLines(extdata("exemple", "base.sql"), encoding = "UTF-8"), collapse = "\n"), ";\n", fixed = TRUE)[[1]]) {
    if (nzchar(trimws(i))) DBI::dbExecute(con, i)
  }
  DBI::dbExecute(con, paste("PRAGMA user_version =", VN_SCHEMA))
  DBI::dbDisconnect(con)
  avant <- tools::md5sum(fichier)
  base <- vn_ouvrir(fichier)
  expect_setequal(vn_animaux(base)$nom, c("Rex", "Mina", "Pixel", "Meute de la ferme"))
  vn_fermer(base)
  expect_identical(tools::md5sum(fichier), avant)
  expect_error(vn_ouvrir(file.path(dossier, "absente.db")), "absente.db")
  unlink(dossier, recursive = TRUE)
})

test_that("animaux, consultations, rations et pesées se lisent", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  a <- vn_animaux(base)
  expect_equal(a$espece[a$nom == "Rex"], "Chien")
  expect_true(is.na(a$sexe[a$nom == "Pixel"]))
  expect_true(a$troupeau[a$nom == "Meute de la ferme"])
  c <- vn_consultations("rex", base)
  expect_equal(c$date, as.Date(c("2025-03-10", "2025-06-16", "2025-09-22")))
  expect_true(is.na(c$poids_ideal[3]))
  expect_equal(nrow(vn_rations("EX-001", base)), 6)
  p <- vn_pesees("Rex", base)
  expect_false(is.unsorted(p$date))
  expect_error(vn_pesees("Personne", base), "Personne")
})

test_that("la composition et les seuils se lisent", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  aliments <- vn_aliments(base = base)
  expect_true("Huile de colza" %in% aliments$aliment | "Huile de colza" %in% aliments$nom)
  expect_gt(nrow(vn_seuils("CKD", base)), 0)
  expect_true(all(c("PROTEINE", "CAL") %in% vn_nutriments(base)$etiquette))
})

test_that("la bibliographie s'écrit en BibTeX", {
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  f <- tempfile(fileext = ".bib")
  vn_bibliographie(f, base)
  t <- readLines(f, encoding = "UTF-8")
  expect_equal(sum(grepl("^@", t)), nrow(vn_bibliographie(base = base)))
  expect_equal(sum(lengths(regmatches(t, gregexpr("{", t, fixed = TRUE)))), sum(lengths(regmatches(t, gregexpr("}", t, fixed = TRUE)))))
})
