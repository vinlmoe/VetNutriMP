# Accès à la base locale de VetNutri MP (SQLite), toujours en lecture seule.

# Schéma Room pour lequel le paquet est écrit (vérifié par les tests sur la base d'exemple).
VN_SCHEMA <- 44L

# Base ouverte la dernière fois : les fonctions s'en servent quand `base` n'est pas donnée.
.etat <- new.env(parent = emptyenv())

#' Dossier où l'application de bureau garde sa base
#' @noRd
dossier_application <- function() {
  force <- Sys.getenv("VETNUTRI_TEST_DATABASE_DIR")
  if (nzchar(force)) return(force)
  # Sous Windows, « ~ » vaut « Documents » dans R ; l'application utilise le dossier de l'utilisateur.
  maison <- if (.Platform$OS.type == "windows") Sys.getenv("USERPROFILE") else Sys.getenv("HOME")
  if (!nzchar(maison)) maison <- path.expand("~")
  file.path(maison, ".vetnutri_mp", "data")
}

#' Bases de l'application présentes sur cet ordinateur
#'
#' L'application de bureau garde une base par espace de travail. Celle qui était ouverte la
#' dernière fois porte `courante = TRUE` ; c'est elle que [vn_ouvrir()] prend par défaut.
#'
#' @param dossier Dossier des bases ; par défaut celui de l'application
#'   (`.vetnutri_mp/data` dans le dossier de l'utilisateur).
#' @return Un `data.frame` : `nom`, `fichier`, `courante`, `modifiee`, `taille_mo`.
#' @examples
#' vn_bases()
#' @export
vn_bases <- function(dossier = dossier_application()) {
  registre <- list()
  fichier_registre <- file.path(dossier, "bases_espaces.json")
  if (file.exists(fichier_registre)) {
    registre <- tryCatch(jsonlite::fromJSON(fichier_registre, simplifyVector = FALSE), error = function(e) list())
  }
  fichiers <- list.files(dossier, pattern = "^vetnutri.*\\.db$", full.names = TRUE)
  fichiers <- fichiers[order(basename(fichiers) != "vetnutri.db", basename(fichiers))]
  nom_de <- function(f) {
    e <- Filter(function(b) identical(b$fichier, basename(f)), registre$bases)
    if (length(e) && !is.null(e[[1]]$nom)) e[[1]]$nom
    else if (basename(f) == "vetnutri.db") "Base de l'appareil" else basename(f)
  }
  ouverte <- Filter(function(b) identical(b$espaceId, registre$courante), registre$bases)
  ouverte <- if (length(ouverte)) ouverte[[1]]$fichier else "vetnutri.db"
  if (!ouverte %in% basename(fichiers)) ouverte <- "vetnutri.db"
  infos <- file.info(fichiers)
  data.frame(
    nom = vapply(fichiers, nom_de, "", USE.NAMES = FALSE), fichier = fichiers,
    courante = basename(fichiers) == ouverte, modifiee = infos$mtime,
    taille_mo = round(infos$size / 1024^2, 1), row.names = NULL
  )
}

#' Ouvrir la base de l'application
#'
#' Sans argument, ouvre la base que l'application utilisait la dernière fois. L'ouverture est en
#' **lecture seule** : rien n'est jamais écrit dans la base, l'application peut rester ouverte.
#' La base ouverte sert ensuite à toutes les fonctions du paquet ; celles-ci l'ouvrent d'ailleurs
#' elles-mêmes si vous ne l'avez pas fait.
#'
#' @param chemin Fichier de base (`.db`) ou sauvegarde (`.db.bak`), ou nom d'un espace donné par
#'   [vn_bases()]. Par défaut, la base courante de l'application.
#' @return La base, invisible (objet `vn_base`), à passer au paramètre `base` des autres fonctions
#'   si vous travaillez sur plusieurs bases à la fois.
#' @examples
#' base <- vn_exemple()   # base fictive, pour essayer sans l'application
#' vn_animaux()
#' vn_fermer()
#' @export
vn_ouvrir <- function(chemin = NULL) {
  if (is.null(chemin)) {
    bases <- vn_bases()
    if (!nrow(bases)) {
      stop("Aucune base de VetNutri MP dans \u00ab ", dossier_application(), " \u00bb.\n",
           "Donnez son chemin, vn_ouvrir(\"chemin/vetnutri.db\"), ou essayez avec vn_exemple().", call. = FALSE)
    }
    chemin <- bases$fichier[bases$courante][1]
    if (is.na(chemin)) chemin <- bases$fichier[1]
  } else if (!file.exists(chemin)) {
    bases <- vn_bases()
    i <- which(normaliser(bases$nom) == normaliser(chemin))
    if (length(i) != 1) stop("Base introuvable : ", chemin, call. = FALSE)
    chemin <- bases$fichier[i]
  }
  ouvrir_fichier(chemin)
}

#' Base d'exemple
#'
#' Base fictive livrée avec le paquet, écrite par l'application elle-même : trois animaux, un
#' troupeau, sept consultations et leurs rations. Elle permet d'essayer le paquet et de préparer un
#' document sans toucher à de vraies données.
#'
#' @return La base ouverte, invisible, comme [vn_ouvrir()].
#' @examples
#' vn_exemple()
#' vn_consultations("Rex")
#' @export
vn_exemple <- function() {
  fichier <- tempfile("vetnutri-exemple-", fileext = ".db")
  con <- DBI::dbConnect(RSQLite::SQLite(), fichier)
  tryCatch({
    script <- readLines(extdata("exemple", "base.sql"), encoding = "UTF-8", warn = FALSE)
    DBI::dbWithTransaction(con, for (i in script) DBI::dbExecute(con, i, immediate = TRUE))
  }, finally = DBI::dbDisconnect(con))
  ouvrir_fichier(fichier, nom = "base d'exemple", temporaire = TRUE)
}

#' Fermer la base
#' @param base Base à fermer ; par défaut la dernière ouverte.
#' @return `NULL`, invisible.
#' @export
vn_fermer <- function(base = NULL) {
  if (is.null(base)) base <- .etat$base
  if (is.null(base)) return(invisible(NULL))
  if (DBI::dbIsValid(base$con)) DBI::dbDisconnect(base$con)
  if (base$temporaire) unlink(paste0(base$chemin, c("", "-wal", "-shm")))
  if (identical(base, .etat$base)) .etat$base <- NULL
  invisible(NULL)
}

#' Interroger la base en SQL
#'
#' Pour ce que les autres fonctions ne donnent pas. La base est ouverte en lecture seule : une
#' requête qui écrirait est refusée.
#'
#' @param sql Requête ; `?` pour chaque valeur de `parametres`.
#' @param parametres Liste des valeurs.
#' @param base Base ; par défaut la dernière ouverte.
#' @return Un `data.frame`.
#' @examples
#' vn_exemple()
#' vn_requete("SELECT nom, race FROM ANIMALS WHERE specieId = ?", list("DOG"))
#' @export
vn_requete <- function(sql, parametres = NULL, base = NULL) {
  DBI::dbGetQuery(la_base(base)$con, sql, params = parametres)
}

#' @export
print.vn_base <- function(x, ...) {
  n <- DBI::dbGetQuery(x$con, "SELECT (SELECT COUNT(*) FROM ANIMALS) a, (SELECT COUNT(*) FROM CONSULTATIONS) c,
                                      (SELECT COUNT(*) FROM RATIONS) r, (SELECT COUNT(*) FROM FOOD) f")
  cat("Base VetNutri MP (lecture seule) : ", x$nom, "\n",
      n$a, " animaux, ", n$c, " consultations, ", n$r, " rations, ", n$f, " aliments\n", sep = "")
  invisible(x)
}

# ---- Interne ---------------------------------------------------------------------------------

ouvrir_fichier <- function(chemin, nom = basename(chemin), temporaire = FALSE) {
  chemin <- normalizePath(chemin, winslash = "/", mustWork = TRUE)
  # Une sauvegarde est lue sur une copie : son journal (« -wal.bak ») n'a pas le nom que SQLite attend.
  if (grepl("\\.bak$", chemin)) {
    chemin <- copier_base(sub("\\.bak$", "", chemin), ".bak")
    temporaire <- TRUE
  }
  con <- connexion_lecture(chemin)
  if (is.null(con)) {
    # Dossier sans droit d'écriture : SQLite n'y pose pas ses fichiers de travail
    chemin <- copier_base(chemin)
    temporaire <- TRUE
    con <- connexion_lecture(chemin)
  }
  if (is.null(con)) stop("Ce fichier n'est pas une base lisible : ", nom, call. = FALSE)
  base <- structure(
    list(con = con, chemin = chemin, nom = nom, temporaire = temporaire, cache = new.env(parent = emptyenv())),
    class = "vn_base"
  )
  manquantes <- setdiff(c("ANIMALS", "CONSULTATIONS", "RATIONS", "FOOD", "REFERENCE_EV"), DBI::dbListTables(con))
  version <- DBI::dbGetQuery(con, "PRAGMA user_version")[[1]]
  if (length(manquantes) || version < VN_SCHEMA) {
    DBI::dbDisconnect(con)
    stop(if (length(manquantes)) "Ce fichier n'est pas une base de VetNutri MP : "
         else "Base d'une version ancienne de VetNutri MP ; ouvrez-la une fois avec l'application \u00e0 jour : ",
         nom, call. = FALSE)
  }
  if (version > VN_SCHEMA) {
    warning("Cette base vient d'une version de VetNutri MP plus r\u00e9cente que le paquet : mettez vetnutriR \u00e0 jour.",
            call. = FALSE)
  }
  .etat$base <- base
  invisible(base)
}

# NULL si le fichier ne s'ouvre pas ou ne se lit pas (la connexion seule ne lit rien).
connexion_lecture <- function(chemin) {
  con <- tryCatch(
    suppressWarnings(DBI::dbConnect(RSQLite::SQLite(), chemin, flags = RSQLite::SQLITE_RO, synchronous = NULL)),
    error = function(e) NULL
  )
  if (is.null(con)) return(NULL)
  lisible <- tryCatch({
    # L'application peut écrire au même moment : attendre plutôt qu'échouer
    DBI::dbGetQuery(con, "PRAGMA busy_timeout = 5000")
    DBI::dbGetQuery(con, "SELECT COUNT(*) FROM sqlite_master")
    TRUE
  }, error = function(e) FALSE)
  if (lisible) return(con)
  DBI::dbDisconnect(con)
  NULL
}

# Copie de la base et de son journal dans un fichier temporaire.
copier_base <- function(chemin, suffixe = "") {
  copie <- tempfile("vetnutri-", fileext = ".db")
  for (partie in c("", "-wal")) {
    source <- paste0(chemin, partie, suffixe)
    if (file.exists(source)) file.copy(source, paste0(copie, partie))
  }
  copie
}

# Base à utiliser : celle donnée, la dernière ouverte, sinon celle de l'application.
la_base <- function(base = NULL) {
  if (is.null(base)) base <- .etat$base
  if (is.null(base) || !DBI::dbIsValid(base$con)) {
    base <- vn_ouvrir()
    message("Base ouverte (lecture seule) : ", base$chemin)
  }
  if (!inherits(base, "vn_base")) stop("`base` attend une base ouverte par vn_ouvrir().", call. = FALSE)
  # L'application a écrit depuis la dernière lecture (aliment ou référentiel modifié) : tout relire
  version <- DBI::dbGetQuery(base$con, "PRAGMA data_version")[[1]]
  if (!identical(base$cache$version, version)) {
    rm(list = ls(base$cache), envir = base$cache)
    base$cache$version <- version
  }
  base
}

extdata <- function(...) system.file("extdata", ..., package = "vetnutriR", mustWork = TRUE)

# Valeur calculée une fois par base (équations, référentiels, aliments).
en_cache <- function(base, cle, calcul) {
  if (is.null(base$cache[[cle]])) assign(cle, calcul, envir = base$cache)
  base$cache[[cle]]
}

# Requête sur une liste d'identifiants, par lots (SQLite limite le nombre de paramètres).
requete_ids <- function(base, sql, ids) {
  ids <- unique(ids[!is.na(ids)])
  if (!length(ids)) return(DBI::dbGetQuery(base$con, sprintf(sql, "NULL")))
  lots <- split(ids, ceiling(seq_along(ids) / 500))
  do.call(rbind, lapply(unname(lots), function(l) {
    DBI::dbGetQuery(base$con, sprintf(sql, paste(rep("?", length(l)), collapse = ",")), params = as.list(l))
  }))
}

# Dictionnaire écrit par l'application (nutriments, espèces, sexes…).
dictionnaire <- function(nom) {
  cle <- paste0("dictionnaire.", nom)
  if (is.null(.etat[[cle]])) {
    .etat[[cle]] <- utils::read.csv(extdata("dictionnaires", paste0(nom, ".csv")), encoding = "UTF-8",
                                    na.strings = character(), stringsAsFactors = FALSE)
  }
  .etat[[cle]]
}

# Minuscules sans accents, pour comparer des noms saisis.
normaliser <- function(x) {
  x <- tolower(trimws(enc2utf8(as.character(x))))
  x <- chartr("\u00e0\u00e2\u00e4\u00e1\u00e3\u00e7\u00e8\u00e9\u00ea\u00eb\u00ec\u00ed\u00ee\u00ef\u00f1\u00f2\u00f3\u00f4\u00f6\u00f5\u00f9\u00fa\u00fb\u00fc\u00ff",
              "aaaaaceeeeiiiinooooouuuuy", x)
  gsub("\u00e6", "ae", gsub("\u0153", "oe", x))
}
