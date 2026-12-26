# Échange entre une macro de Word ou de PowerPoint et R, partagé par plusieurs fichiers de tests.

lire <- function(...) readLines(file.path(...), encoding = "UTF-8", warn = FALSE)
lire_utf16 <- function(fichier) {
  o <- readBin(fichier, "raw", file.size(fichier))
  expect_identical(o[1:2], as.raw(c(0xff, 0xfe)))
  strsplit(iconv(list(o[-(1:2)]), "UTF-16LE", "UTF-8"), "\r\n", fixed = TRUE)[[1]]
}
demande_office <- function(module, ...) {
  dossier <- tempfile("office-")
  dir.create(dossier)
  texte <- paste0("module=", module, "\r\n", paste0(c(...), collapse = "\r\n"), "\r\n")
  # Comme le module : UTF-16 avec repère
  writeBin(c(as.raw(c(0xff, 0xfe)), iconv(texte, "UTF-8", "UTF-16LE", toRaw = TRUE)[[1]]), file.path(dossier, "demande.txt"))
  dossier
}

# Lignes de la réponse, par sorte
reponse_office <- function(dossier) {
  r <- lire_utf16(file.path(dossier, "reponse.txt"))
  l <- strsplit(r[-1], "\t", fixed = TRUE)
  list(etat = r[1], lignes = split(l, vapply(l, `[`, "", 1)))
}
