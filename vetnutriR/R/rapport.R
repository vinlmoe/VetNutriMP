#' Rapport complet en une commande
#'
#' Écrit le compte rendu d'une consultation : identité, suivi du poids, énergie, aliments et apports
#' de chaque ration, figures. Le format suit l'extension du fichier.
#'
#' * `.docx` : document Word, à partir du modèle du paquet ou du vôtre (`modele`) ;
#' * `.pptx` : présentation PowerPoint, à partir du modèle du paquet ou du vôtre ;
#' * `.pdf` : document LaTeX compilé. LaTeX doit être installé (`tinytex::install_tinytex()` suffit).
#'   Pour garder et modifier la source, voir [vn_exporter_latex()].
#'
#' @inheritParams vn_exporter_latex
#' @param fichier Fichier à écrire, en `.docx`, `.pptx` ou `.pdf`.
#' @param modele Modèle Word ou PowerPoint à repères (voir [vn_remplir_word()], [vn_remplir_powerpoint()]).
#' @return Le chemin du fichier, invisible.
#' @examples
#' \dontrun{
#' vn_ouvrir()                        # base de l'application, sur cet ordinateur
#' vn_rapport("Rex", "rex.docx")
#' vn_rapport("Rex", "rex.pdf", consultation = "2025-06-16")
#' }
#' @export
vn_rapport <- function(dossier, fichier, modele = NULL, expression = c("jour", "kg", "kg_metabolique", "1000kcal"), ...) {
  expression <- match.arg(expression)
  type <- tolower(sub(".*\\.", "", basename(fichier)))
  if (!type %in% c("docx", "pptx", "pdf")) stop("`fichier` finit par .docx (Word), .pptx (PowerPoint) ou .pdf.", call. = FALSE)
  if (!is.null(modele) && type != tolower(sub(".*\\.", "", basename(modele)))) stop("Le mod\u00e8le et le fichier \u00e0 \u00e9crire sont du m\u00eame type, .docx ou .pptx.", call. = FALSE)
  d <- en_dossier(dossier, ...)
  if (type != "pdf") {
    if (is.null(modele)) {
      modele <- tempfile(fileext = paste0(".", type))
      on.exit(unlink(modele))
      suppressMessages(if (type == "docx") vn_modele_word(modele, max(1, nrow(d$rations))) else vn_modele_powerpoint(modele))
    }
    remplir <- if (type == "docx") vn_remplir_word else vn_remplir_powerpoint
    return(invisible(remplir(modele, d, fichier, expression = expression)))
  }
  dossier_tex <- tempfile("vetnutri-")
  on.exit(unlink(dossier_tex, recursive = TRUE))
  suppressMessages(vn_exporter_latex(d, dossier_tex, expression))
  compiler_latex(dossier_tex)
  dir.create(dirname(fichier), recursive = TRUE, showWarnings = FALSE)
  if (!file.copy(file.path(dossier_tex, "document.pdf"), fichier, overwrite = TRUE)) stop("Impossible d'\u00e9crire ", fichier, " : est-il ouvert ?", call. = FALSE)
  message("Rapport : ", normalizePath(fichier, winslash = "/"))
  invisible(fichier)
}

compiler_latex <- function(dossier, fichier = "document.tex") {
  avant <- setwd(dossier)
  on.exit(setwd(avant))
  if (requireNamespace("tinytex", quietly = TRUE)) tinytex::pdflatex(fichier)
  else if (nzchar(Sys.which("latexmk"))) system2("latexmk", c("-pdf", "-interaction=nonstopmode", "-halt-on-error", fichier), stdout = FALSE, stderr = FALSE)
  else if (nzchar(Sys.which("pdflatex"))) for (i in 1:2) system2("pdflatex", c("-interaction=nonstopmode", "-halt-on-error", fichier), stdout = FALSE, stderr = FALSE)
  else stop("LaTeX n'est pas install\u00e9. Pour l'installer depuis R : install.packages(\"tinytex\") puis tinytex::install_tinytex().", call. = FALSE)
  journal <- sub("tex$", "log", fichier)
  if (!file.exists(sub("tex$", "pdf", fichier))) {
    erreurs <- if (file.exists(journal)) grep("^!", readLines(journal, warn = FALSE), value = TRUE)
    stop("La compilation LaTeX a \u00e9chou\u00e9.", if (length(erreurs)) paste0("\n", paste(utils::head(erreurs, 3), collapse = "\n")), call. = FALSE)
  }
}
