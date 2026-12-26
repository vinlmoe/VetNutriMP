# Calcul des équations de l'application (mêmes règles que Utils/MathParser.kt et ExpressionMathematique) :
# espaces retirés, variable inconnue = 0, « ^ » associatif à gauche, « -2^2 » = 4, comparaisons 1 ou 0.
# L'expression est analysée une fois en un arbre, gardé en mémoire, puis évaluée autant de fois que voulu.

LONGUEUR_MAX <- 2000L
PROFONDEUR_MAX <- 64L

.expressions <- new.env(parent = emptyenv())

#' Calculer une équation
#'
#' Calcule une expression comme le fait l'application (fonctions `if`, `min`, `max`, `ln`, `log`,
#' `exp`, `sqrt`, `pow`…). Une variable absente vaut 0.
#'
#' @param expression Texte de l'équation, par exemple `"130*BW^0.75"`.
#' @param variables Valeurs nommées : `c(BW = 25)`.
#' @return Un nombre ; `NA` si l'expression est incorrecte ou n'a pas de résultat.
#' @examples
#' vn_evaluer("130*BW^0.75", c(BW = 25))
#' @export
vn_evaluer <- function(expression, variables = numeric()) {
  v <- as.numeric(variables)
  v[!is.finite(v)] <- 0
  names(v) <- names(variables)
  arbre <- arbre_de(expression)
  if (is.null(arbre)) return(NA_real_)
  tryCatch(arbre(v), erreur_calcul = function(e) NA_real_)
}

erreur_calcul <- function() stop(structure(class = c("erreur_calcul", "error", "condition"), list(message = "", call = NULL)))

arbre_de <- function(expression) {
  if (length(expression) != 1 || is.na(expression)) return(NULL)
  cle <- paste0("e", expression)
  if (!exists(cle, envir = .expressions, inherits = FALSE)) {
    assign(cle, tryCatch(list(analyser_expression(expression)), erreur_calcul = function(e) list(NULL)), envir = .expressions)
  }
  get(cle, envir = .expressions, inherits = FALSE)[[1]]
}

# Fonctions reconnues : nombre d'arguments (NA = un ou plus) et calcul.
FONCTIONS <- list(
  `if` = list(3, function(a) if (a[1] != 0) a[2] else a[3]),
  sin = list(1, function(a) sin(a)), cos = list(1, function(a) cos(a)), tan = list(1, function(a) tan(a)),
  asin = list(1, function(a) suppressWarnings(asin(a))), acos = list(1, function(a) suppressWarnings(acos(a))),
  atan = list(1, function(a) atan(a)),
  sqrt = list(1, function(a) if (!is.nan(a) && a < 0) erreur_calcul() else sqrt(a)),
  abs = list(1, function(a) abs(a)),
  ln = list(1, function(a) if (!is.nan(a) && a <= 0) erreur_calcul() else log(a)),
  log = list(1, function(a) if (!is.nan(a) && a <= 0) erreur_calcul() else log10(a)),
  exp = list(1, function(a) exp(a)), pow = list(2, function(a) a[1]^a[2]),
  min = list(NA, function(a) min(a)), max = list(NA, function(a) max(a)),
  floor = list(1, function(a) floor(a)), ceil = list(1, function(a) ceiling(a)), round = list(1, function(a) round(a))
)

analyser_expression <- function(expression) {
  texte <- gsub(" ", "", expression, fixed = TRUE)
  if (!nzchar(texte) || nchar(texte) > LONGUEUR_MAX) erreur_calcul()
  s <- strsplit(texte, "")[[1]]
  n <- length(s)
  i <- 1L
  profondeur <- 0L
  lettre <- grepl("[[:alpha:]]", s)
  chiffre <- grepl("[0-9]", s)
  est <- function(car) i <= n && s[i] == car

  # Suite « a op b op c » calculée de gauche à droite : une boucle, sans empilement, car une somme
  # peut avoir des centaines de termes. `lire_operateur` donne l'opérateur suivant et l'avance, ou NULL.
  suite <- function(operande, lire_operateur, calculer) {
    operandes <- list(operande())
    operateurs <- character()
    while (!is.null(op <- lire_operateur())) {
      operateurs <- c(operateurs, op)
      operandes[[length(operandes) + 1L]] <- operande()
    }
    if (!length(operateurs)) return(operandes[[1]])
    function(v) {
      x <- operandes[[1]](v)
      for (k in seq_along(operateurs)) x <- calculer(operateurs[k], x, operandes[[k + 1L]](v))
      x
    }
  }
  parmi <- function(signes) function() {
    if (i > n || !s[i] %in% signes) return(NULL)
    i <<- i + 1L
    s[i - 1L]
  }
  comparateur <- function() {
    if (i > n || !s[i] %in% c("<", ">", "=", "!")) return(NULL)
    double <- i < n && s[i + 1L] == "="
    if (s[i] %in% c("=", "!") && !double) return(NULL)
    op <- if (double) paste0(s[i], "=") else s[i]
    i <<- i + if (double) 2L else 1L
    op
  }
  comparaison <- function() suite(somme, comparateur, function(op, x, y) {
    if (is.nan(x) || is.nan(y)) as.numeric(op == "!=") else as.numeric(do.call(op, list(x, y)))
  })
  somme <- function() suite(terme, parmi(c("+", "-")), function(op, x, y) if (op == "+") x + y else x - y)
  terme <- function() suite(facteur, parmi(c("*", "/")), function(op, x, y) {
    if (op == "*") x * y else if (!is.nan(y) && y == 0) erreur_calcul() else x / y
  })
  facteur <- function() suite(element, parmi("^"), function(op, x, y) x^y)
  element <- function() {
    profondeur <<- profondeur + 1L
    if (profondeur > PROFONDEUR_MAX) erreur_calcul()
    on.exit(profondeur <<- profondeur - 1L)
    if (i > n) erreur_calcul()
    if (s[i] == "-") { i <<- i + 1L; a <- element(); return(function(v) -a(v)) }
    if (s[i] == "+") { i <<- i + 1L; return(element()) }
    if (s[i] == "(") {
      i <<- i + 1L
      a <- comparaison()
      if (!est(")")) erreur_calcul()
      i <<- i + 1L
      return(a)
    }
    if (chiffre[i] || s[i] == ".") {
      debut <- i
      while (i <= n && (chiffre[i] || s[i] == ".")) i <<- i + 1L
      nombre <- suppressWarnings(as.numeric(paste(s[debut:(i - 1L)], collapse = "")))
      if (is.na(nombre)) erreur_calcul()
      return(function(v) nombre)
    }
    if (!lettre[i]) erreur_calcul()
    debut <- i
    while (i <= n && (lettre[i] || chiffre[i] || s[i] == "_")) i <<- i + 1L
    nom <- paste(s[debut:(i - 1L)], collapse = "")
    if (est("(")) appel(nom)
    else function(v) { x <- v[nom]; if (is.na(x) && !is.nan(x)) 0 else unname(x) }
  }
  appel <- function(nom) {
    f <- FONCTIONS[[tolower(nom)]]
    if (is.null(f)) erreur_calcul()
    i <<- i + 1L
    args <- list()
    separateur <- NULL
    if (est(")")) i <<- i + 1L
    else repeat {
      args[[length(args) + 1L]] <- comparaison()
      if (est(")")) { i <<- i + 1L; break }
      # « ; » n'est admis que pour IF, et pas mêlé à « , »
      if (is.null(separateur)) separateur <- if (tolower(nom) == "if" && est(";")) ";" else ","
      if (!est(separateur)) erreur_calcul()
      i <<- i + 1L
    }
    if (!length(args) || (!is.na(f[[1]]) && length(args) != f[[1]])) erreur_calcul()
    calcul <- f[[2]]
    function(v) calcul(vapply(args, function(a) a(v), 0))
  }

  resultat <- comparaison()
  if (i <= n) erreur_calcul()
  resultat
}

# Noms cités par une expression (variables et fonctions).
noms_cites <- function(expression) {
  unique(regmatches(expression, gregexpr("[[:alpha:]][[:alnum:]_]*", expression))[[1]])
}
