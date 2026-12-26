# Présentations : modèle fourni et modèle personnel remplis de repères.

for (p in c("officer", "flextable", "xml2")) skip_if_not_installed(p)

diapositive <- function(doc, i) doc$slide$get_slide(i)$get()
textes_diapositive <- function(xml) vapply(xml2::xml_find_all(xml, "//a:p"), xml2::xml_text, "")

test_that("le modèle fourni se remplit pour chaque animal, sans repère restant", {
  modele <- tempfile(fileext = ".pptx")
  suppressMessages(vn_modele_powerpoint(modele))
  expect_error(vn_modele_powerpoint(modele), "existe")
  expect_equal(round(unlist(officer::slide_size(officer::read_pptx(modele))), 2), c(width = 13.33, height = 7.5))
  for (a in c("Rex", "Mina", "Meute de la ferme")) {
    f <- tempfile(fileext = ".pptx")
    expect_no_warning(suppressMessages(vn_remplir_powerpoint(modele, a, f, base = vn_exemple())))
    doc <- officer::read_pptx(f)
    tout <- unlist(lapply(seq_len(length(doc)), function(i) textes_diapositive(diapositive(doc, i))))
    expect_false(any(grepl("{{", tout, fixed = TRUE)), info = a)
    expect_true(a %in% tout)
  }
  expect_error(vn_remplir_powerpoint(modele, "Rex", modele), "lui-m\u00eame")
})

test_that("la figure prend la place de sa zone sans être déformée, la valeur garde la mise en forme", {
  zone <- officer::ph_location(left = 1, top = 1.5, width = 4, height = 4)
  d <- officer::add_slide(officer::read_pptx(), "Title Only", "Office Theme")
  gras <- officer::fp_text(bold = TRUE, font.size = 20)
  d <- officer::ph_with(d, officer::fpar(officer::ftext("Poids : "), officer::ftext("{{poi", gras), officer::ftext("ds}}", gras), officer::ftext(" et {{pois}}")), officer::ph_location_type("title"))
  d <- officer::ph_with(d, "{{figure:poids}}", zone)
  d <- officer::ph_with(d, "Texte et {{figure:energie}}", officer::ph_location(left = 6, top = 1.5, width = 3, height = 1))
  modele <- tempfile(fileext = ".pptx")
  print(d, target = modele)
  f <- tempfile(fileext = ".pptx")
  expect_warning(suppressMessages(vn_remplir_powerpoint(modele, vn_dossier("Rex", "2025-06-16", base = vn_exemple()), f)), "pois.*(\n.*)*seul|seul.*(\n.*)*pois")
  xml <- diapositive(officer::read_pptx(f), 1)
  expect_true("Poids : 35,4\u00a0kg et {{pois}}" %in% textes_diapositive(xml))
  expect_equal(xml2::xml_attr(xml2::xml_find_first(xml, "//a:r[a:t[contains(., '35,4')]]/a:rPr"), "b"), "1")
  image <- xml2::xml_find_first(xml, "//p:pic//a:xfrm")
  nombre_de <- function(n, a) as.numeric(xml2::xml_attr(xml2::xml_find_first(image, n), a)) / 914400
  taille <- attr(vn_figure(vn_dossier("Rex", base = vn_exemple()), "poids"), "vn_taille")
  expect_equal(nombre_de("./a:ext", "cx") / nombre_de("./a:ext", "cy"), taille[1] / taille[2], tolerance = 0.01)
  expect_equal(nombre_de("./a:ext", "cx"), 4, tolerance = 0.01)
  # Au milieu de la zone
  expect_equal(nombre_de("./a:off", "y") + nombre_de("./a:ext", "cy") / 2, 3.5, tolerance = 0.01)
})

test_that("vn_rapport écrit aussi une présentation", {
  f <- tempfile(fileext = ".pptx")
  suppressMessages(vn_rapport("Rex", f, base = vn_exemple()))
  expect_gt(length(officer::read_pptx(f)), 5)
  expect_error(vn_rapport("Rex", tempfile(fileext = ".pptx"), modele = "x.docx", base = vn_exemple()), "m\u00eame type")
})
