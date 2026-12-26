textes <- function(xml) vapply(xml2::xml_find_all(xml, "//w:p"), xml2::xml_text, "")

# Modèle personnel : repères coupés par Word, dans une cellule, un en-tête, avec une faute de frappe
modele_personnel <- function() {
  w <- "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
  run <- function(t, gras = FALSE) paste0("<w:r>", if (gras) "<w:rPr><w:b/></w:rPr>", "<w:t xml:space=\"preserve\">", t, "</w:t></w:r>")
  p <- function(...) paste0("<w:p ", w, ">", ..., "</w:p>")
  d <- officer::read_docx()
  ajouter <- function(d, xml) officer::body_add_xml(d, xml)
  d <- ajouter(d, p(run("Patient : "), run("{{ani", TRUE), run("mal}"), run("} pèse {{poids}} et {{Poids_ideal}} id.")))
  d <- ajouter(d, p(run("{{observation}}")))
  d <- ajouter(d, p(run("Protéines : {{PROTEINE}}, {{proteine.statut}} ; ration 5 : {{ration5.energie}}")))
  d <- ajouter(d, p(run("Faute : {{pois}}")))
  d <- ajouter(d, p(run("Texte et {{tableau:apports}} dans la phrase")))
  d <- ajouter(d, p(run("{{tableau\u00a0: energie}}")))
  d <- ajouter(d, p(run("{{tableau:aliments}}")))
  d <- ajouter(d, p(run("{{figure:"), run("poids 8,5 cm}}")))
  d <- ajouter(d, paste0("<w:tbl ", w, "><w:tblPr/><w:tblGrid><w:gridCol w:w=\"4000\"/></w:tblGrid><w:tr><w:tc><w:tcPr><w:tcW w:w=\"4000\" w:type=\"dxa\"/></w:tcPr>",
                         "<w:p>", run("{{date}}"), "</w:p></w:tc></w:tr><w:tr><w:tc><w:tcPr><w:tcW w:w=\"4000\" w:type=\"dxa\"/></w:tcPr><w:p>",
                         run("{{figure:energie}}"), "</w:p></w:tc></w:tr></w:tbl>"))
  entete <- officer::block_list(officer::fpar("Dossier {{dossier}}"))
  d <- officer::body_set_default_section(d, officer::prop_section(header_default = entete, type = "continuous"))
  f <- tempfile(fileext = ".docx")
  print(d, target = f)
  f
}

test_that("un modèle personnel se remplit, repères coupés, cellule et en-tête compris", {
  for (p in c("officer", "flextable", "xml2")) skip_if_not_installed(p)
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  modele <- modele_personnel()
  empreinte <- tools::md5sum(modele)
  f <- tempfile(fileext = ".docx")
  expect_warning(suppressMessages(vn_remplir_word(modele, "Rex", f, consultation = "2025-03-10", base = base)), "pois.*seul dans son paragraphe|seul dans son paragraphe.*pois")
  expect_identical(tools::md5sum(modele), empreinte)

  d <- officer::read_docx(f)
  xml <- officer::docx_body_xml(d)
  t <- textes(xml)
  expect_true("Patient : Rex p\u00e8se 38,6\u00a0kg et 32\u00a0kg id." %in% t)
  # Mise en forme gardée, saut de ligne de la saisie rendu
  gras <- xml2::xml_find_first(xml, "//w:r[w:t='Rex']/w:rPr/w:b")
  expect_false(inherits(gras, "xml_missing"))
  expect_gt(length(xml2::xml_find_all(xml, "//w:p[contains(., 'Appétit conservé.')]//w:br")), 0)
  expect_true(any(grepl("Faute : {{pois}}", t, fixed = TRUE)))
  expect_true(any(grepl("ration 5 : \u2014", t, fixed = TRUE)))
  expect_true("10\u00a0mars\u00a02025" %in% t)
  expect_equal(length(xml2::xml_find_all(xml, "//w:drawing")), 2)
  largeurs <- as.numeric(xml2::xml_attr(xml2::xml_find_all(xml, "//w:drawing/wp:inline/wp:extent"), "cx")) / 360000
  expect_equal(largeurs[1], 8.5, tolerance = 0.01)
  expect_lt(largeurs[2], 7.1)
  # Deux tableaux qui se suivent ne se touchent pas : Word n'en ferait qu'un
  expect_equal(length(xml2::xml_find_all(xml, "//w:tbl/following-sibling::*[1][self::w:tbl]")), 0)
  expect_true(any(vapply(d$headers, function(h) any(grepl("Dossier EX-001", textes(h$get()))), NA)))
})

test_that("le modèle fourni se remplit pour tous les animaux, sans repère restant", {
  for (p in c("officer", "flextable", "xml2")) skip_if_not_installed(p)
  base <- vn_exemple()
  on.exit(vn_fermer(base))
  modele <- suppressMessages(vn_modele_word(tempfile(fileext = ".docx"), rations = 2))
  expect_error(vn_modele_word(modele), "existe")
  for (a in c("Rex", "Meute de la ferme")) {
    f <- tempfile(fileext = ".docx")
    expect_no_warning(suppressMessages(vn_remplir_word(modele, a, f, base = base)))
    expect_false(any(grepl("{{", textes(officer::docx_body_xml(officer::read_docx(f))), fixed = TRUE)))
  }
  expect_error(vn_remplir_word(modele, "Rex", modele, base = base), "autre nom")
})
