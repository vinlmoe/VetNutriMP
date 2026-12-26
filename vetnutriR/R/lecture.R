# Lecture des tables, avec les mêmes conventions que l'application : 0 ou texte vide = non renseigné.

vide_na <- function(x) { x <- as.character(x); x[is.na(x) | !nzchar(trimws(x))] <- NA; x }
zero_na <- function(x) { x <- as.numeric(x); x[!is.na(x) & x == 0] <- NA; x }
en_date <- function(x) as.Date(substr(vide_na(x), 1, 10), format = "%Y-%m-%d")

# Espèce : libellé (« DOG »), nom interne (« CHIEN ») ou numéro selon la table et l'ancienneté de la fiche.
code_espece <- function(x) {
  d <- dictionnaire("especes")
  x <- as.character(x)
  i <- match(toupper(x), toupper(d$etiquette))
  i <- ifelse(is.na(i), match(toupper(x), d$code), i)
  i <- ifelse(is.na(i), match(x, d$id), i)
  d$code[i]
}
nom_de_code <- function(dico, code, cle = "code") {
  d <- dictionnaire(dico)
  d$nom_fr[match(code, d[[cle]])]
}
decouper <- function(x) lapply(strsplit(ifelse(is.na(x), "", x), ","), function(v) { v <- trimws(v); v[nzchar(v)] })
joindre <- function(liste, noms, sep = " ; ") {
  vapply(liste, function(ids) { v <- noms[ids]; v <- v[!is.na(v)]; if (length(v)) paste(v, collapse = sep) else NA_character_ },
         "", USE.NAMES = FALSE)
}

#' Animaux
#'
#' @param base Base ; par défaut la dernière ouverte.
#' @return Un `data.frame`, une ligne par animal : `id` (identifiant interne), `dossier` (numéro de
#'   dossier), `nom`, `espece`, `race`, `sexe`, `naissance`, `proprietaire`, `decede`, `troupeau`,
#'   `examen` (copie d'étudiant), `consultations` (nombre), `derniere_consultation`, `resume`.
#' @examples
#' vn_exemple()
#' vn_animaux()
#' @export
vn_animaux <- function(base = NULL) {
  base <- la_base(base)
  d <- DBI::dbGetQuery(base$con, "
    SELECT a.*, COUNT(c.uuid) AS nb, MAX(NULLIF(c.date, '')) AS derniere
    FROM ANIMALS a LEFT JOIN CONSULTATIONS c ON c.idAnim = a.uuid GROUP BY a.uuid ORDER BY a.rowid")
  troupeau <- !is.na(d$herdTypesJson)
  a <- data.frame(
    id = d$uuid, dossier = vide_na(d$id), nom = vide_na(d$nom),
    espece = ifelse(troupeau, NA, nom_de_code("especes", code_espece(d$specieId))),
    race = vide_na(d$race), sexe = ifelse(troupeau, NA, nom_de_code("sexes", d$sexId, "id")),
    naissance = en_date(d$birthdate), proprietaire = vide_na(d$ownerName), decede = d$dead == 1,
    troupeau = troupeau, examen = d$exam == 1, consultations = d$nb,
    derniere_consultation = en_date(d$derniere), resume = vide_na(d$summary)
  )
  ranger(a, order(normaliser(a$nom)))
}

ranger <- function(d, i) { d <- d[i, , drop = FALSE]; rownames(d) <- NULL; d }

# Animal désigné par son identifiant, son numéro de dossier ou son nom ; erreur s'il y a doute.
trouver_animal <- function(animal, base) {
  a <- vn_animaux(base)
  if (length(animal) != 1 || is.na(animal)) stop("Donnez un seul animal (nom, num\u00e9ro de dossier ou identifiant).", call. = FALSE)
  animal <- as.character(animal)
  i <- which(a$id == animal)
  if (!length(i)) i <- which(normaliser(a$dossier) == normaliser(animal))
  if (!length(i)) i <- which(normaliser(a$nom) == normaliser(animal))
  if (length(i) == 1) return(a[i, ])
  if (length(i) > 1) {
    stop("Plusieurs animaux r\u00e9pondent \u00e0 \u00ab ", animal, " \u00bb ; donnez l'identifiant :\n",
         paste0("  ", a$id[i], "  ", a$nom[i], ", dossier ", ifelse(is.na(a$dossier[i]), "\u2014", a$dossier[i]), ", ",
                ifelse(is.na(a$proprietaire[i]), "\u2014", a$proprietaire[i]), collapse = "\n"), call. = FALSE)
  }
  proches <- a$nom[grepl(normaliser(animal), normaliser(a$nom), fixed = TRUE)]
  stop("Aucun animal \u00ab ", animal, " \u00bb dans la base.",
       if (length(proches)) paste0(" Noms proches : ", paste(utils::head(unique(proches), 5), collapse = ", "), "."), call. = FALSE)
}

# Identifiants des animaux demandés (NULL = tous) : clause SQL et paramètres.
filtre_animaux <- function(animal, base) {
  if (is.null(animal)) return(NULL)
  vapply(animal, function(x) trouver_animal(x, base)$id, "", USE.NAMES = FALSE)
}

#' Pesées
#'
#' Pesées de la fiche et poids notés en consultation (un seul poids par jour : celui de la fiche
#' l'emporte).
#'
#' @param animal Nom, numéro de dossier ou identifiant d'un ou plusieurs animaux ; `NULL` = tous.
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `animal_id`, `animal`, `date`, `poids` (kg), `origine`.
#' @examples
#' vn_exemple()
#' vn_pesees("Rex")
#' @export
vn_pesees <- function(animal = NULL, base = NULL) {
  base <- la_base(base)
  ids <- filtre_animaux(animal, base)
  d <- DBI::dbGetQuery(base$con, "
    SELECT refAnimal AS animal_id, date, value AS poids, 'pes\u00e9e' AS origine FROM WEIGHT WHERE value > 0
    UNION ALL
    SELECT idAnim, date, weight, 'consultation' FROM CONSULTATIONS WHERE weight > 0")
  d$date <- en_date(d$date)
  d <- d[!is.na(d$date), ]
  if (!is.null(ids)) d <- d[d$animal_id %in% ids, ]
  d <- d[!duplicated(d[c("animal_id", "date")]), ]
  a <- DBI::dbGetQuery(base$con, "SELECT uuid, nom FROM ANIMALS")
  d <- d[d$animal_id %in% a$uuid, ]
  d <- data.frame(animal_id = d$animal_id, animal = vide_na(a$nom[match(d$animal_id, a$uuid)]), date = d$date,
                  poids = d$poids, origine = d$origine)
  ranger(d, order(normaliser(d$animal), d$animal_id, d$date))
}

#' Consultations
#'
#' @inheritParams vn_pesees
#' @return Un `data.frame`, une ligne par consultation, la plus ancienne d'abord : date, objet,
#'   observation, compte rendu, anamnèse, examen clinique, facteur nutritionnel clé et notes de
#'   l'ordonnance, poids et poids idéal (kg), note d'état corporel (`nec`), score
#'   musculaire (`mcs`), masse grasse (%), coefficients `k1` à `k5` et `coefficient_ajustement`,
#'   référentiels, mots-clés. `variables` réunit les variables saisies (« Distance parcourue = 12 ; Poids porté (kg) = 2 »).
#' @examples
#' vn_exemple()
#' vn_consultations("Rex")[, c("date", "objet", "poids", "nec")]
#' @export
vn_consultations <- function(animal = NULL, base = NULL) {
  base <- la_base(base)
  ids <- filtre_animaux(animal, base)
  d <- DBI::dbGetQuery(base$con, "
    SELECT c.*, a.nom AS nomAnimal, (SELECT COUNT(*) FROM RATIONS r WHERE r.idConsult = c.uuid) AS nbRations
    FROM CONSULTATIONS c JOIN ANIMALS a ON a.uuid = c.idAnim ORDER BY c.rowid")
  if (!is.null(ids)) d <- d[d$idAnim %in% ids, ]
  r <- DBI::dbGetQuery(base$con, "SELECT uuid, nom FROM REFERENCE_EV")
  mots <- DBI::dbGetQuery(base$con, "SELECT uuid, label FROM CONSULTATION_KEYWORDS")
  noms_ref <- stats::setNames(r$nom, r$uuid)
  v <- DBI::dbGetQuery(base$con, "SELECT idConsult, variableKind, value FROM SUPPLEMENTAL_VARIABLES ORDER BY rowid")
  v$texte <- paste(nom_variable(v$variableKind, "nom_fr"), "=", nombre(v$value, 4, zeros = FALSE))
  v <- v[order(normaliser(v$texte)), ]
  v <- tapply(v$texte, factor(v$idConsult, unique(v$idConsult)), paste, collapse = " ; ")
  c <- data.frame(
    id = d$uuid, animal_id = d$idAnim, animal = vide_na(d$nomAnimal), date = en_date(d$date),
    objet = vide_na(d$objectConsult), observation = vide_na(d$observation), compte_rendu = vide_na(d$cRendu),
    anamnese = vide_na(d$prescriptionAnamnese), examen_clinique = vide_na(d$prescriptionExamenClinique),
    facteur_cle = vide_na(d$prescriptionFacteurNutritionnelClef), notes = vide_na(d$prescriptionAdditionalText),
    poids = zero_na(d$weight), poids_ideal = zero_na(d$idealWeight), nec = zero_na(d$BCS), mcs = zero_na(d$MCS),
    masse_grasse = zero_na(d$bodyFat), eau = zero_na(d$water),
    k1 = zero_na(d$k1Value), k2 = zero_na(d$k2Value), k3 = zero_na(d$k3Value), k4 = zero_na(d$k4Value),
    k5 = zero_na(d$k5Value), coefficient_ajustement = as.numeric(d$coefficientAjustement),
    variables = as.character(v[d$uuid]),
    referentiel = unname(noms_ref[vide_na(d$referenceGeneraleId)]),
    referentiels_maladie = joindre(decouper(d$referencesMaladiesJson), noms_ref),
    mots_cles = joindre(decouper(d$keywordsJson), stats::setNames(mots$label, mots$uuid)),
    rations = d$nbRations,
    referentiel_id = vide_na(d$referenceGeneraleId), referentiels_maladie_id = vide_na(d$referencesMaladiesJson)
  )
  ranger(c, order(normaliser(c$animal), c$animal_id, c$date, na.last = TRUE))
}

# Nom court d'une variable dans les équations (D, CW…) ; un numéro inconnu est lu « AW », comme dans l'application.
nom_variable <- function(id, colonne = "variable") {
  d <- dictionnaire("variables")
  d[[colonne]][match(id, d$id, match("AW", d$variable))]
}

#' Rations
#'
#' Rations dans l'ordre de l'application : ration actuelle, rations proposées, par ordre
#' alphabétique ; l'étape d'un plan suit la ration dont elle part.
#'
#' @inheritParams vn_pesees
#' @return Un `data.frame` : `id`, `consultation_id`, `animal`, `date`, `nom`, `actuelle`, `etape`
#'   (étape d'un plan évolutif), `poids` propre à l'étape (kg), `quantite` totale (g), `aliments`
#'   (nombre).
#' @examples
#' vn_exemple()
#' vn_rations("Rex")
#' @export
vn_rations <- function(animal = NULL, base = NULL) {
  base <- la_base(base)
  ids <- filtre_animaux(animal, base)
  d <- DBI::dbGetQuery(base$con, "
    SELECT r.*, c.idAnim, c.date, a.nom AS nomAnimal, COUNT(l.uuid) AS nb, COALESCE(SUM(l.quantity), 0) AS total
    FROM RATIONS r JOIN CONSULTATIONS c ON c.uuid = r.idConsult JOIN ANIMALS a ON a.uuid = c.idAnim
         LEFT JOIN ALIMENTS l ON l.refRation = r.uuid
    GROUP BY r.uuid ORDER BY r.rowid")
  if (!is.null(ids)) d <- d[d$idAnim %in% ids, ]
  parent <- vide_na(d$refRationParente)
  d$rang_nom <- paste(d$actual != 1, normaliser(d$name))
  chef <- match(parent, d$uuid)
  groupe <- ifelse(is.na(chef), d$rang_nom, d$rang_nom[chef])
  r <- data.frame(
    id = d$uuid, consultation_id = d$idConsult, animal_id = d$idAnim, animal = vide_na(d$nomAnimal),
    date = en_date(d$date), nom = vide_na(d$name), actuelle = d$actual == 1, etape = !is.na(parent),
    poids = as.numeric(d$poids), quantite = d$total, aliments = d$nb, ration_parente_id = parent
  )
  ranger(r, order(normaliser(r$animal), r$animal_id, r$date, r$consultation_id, groupe, r$etape, d$number, d$rang_nom))
}

#' Aliments des rations
#' @inheritParams vn_pesees
#' @return Un `data.frame` : `ration_id`, `ration`, `aliment_id`, `aliment`, `marque`, `quantite` (g).
#' @examples
#' vn_exemple()
#' vn_ration_aliments("Rex")
#' @export
vn_ration_aliments <- function(animal = NULL, base = NULL) {
  base <- la_base(base)
  r <- vn_rations(animal, base)
  l <- requete_ids(base, "SELECT l.refRation, l.refAlimUnif, l.quantity, l.rowid AS rang, f.nameDef, f.brand
    FROM ALIMENTS l LEFT JOIN FOOD f ON f.uuid = l.refAlimUnif WHERE l.refRation IN (%s)", r$id)
  l <- l[order(match(l$refRation, r$id), l$rang), ]
  data.frame(ration_id = l$refRation, ration = r$nom[match(l$refRation, r$id)], aliment_id = l$refAlimUnif,
             aliment = vide_na(l$nameDef), marque = vide_na(l$brand), quantite = as.numeric(l$quantity), row.names = NULL)
}

#' Aliments de la base
#' @param recherche Mots cherchés dans le nom, la marque et la gamme, sans tenir compte des accents ;
#'   `NULL` = tous les aliments.
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `id`, `nom`, `marque`, `gamme`, `type`, `source` (base d'origine),
#'   `retire` (ancienne version), `maj`.
#' @examples
#' vn_exemple()
#' vn_aliments("poulet")
#' @export
vn_aliments <- function(recherche = NULL, base = NULL) {
  base <- la_base(base)
  d <- DBI::dbGetQuery(base$con, "SELECT uuid, nameDef, brand, gamme, typeAlim, DataB, deprecated, lastUpdateDate FROM FOOD")
  a <- data.frame(id = d$uuid, nom = vide_na(d$nameDef), marque = vide_na(d$brand), gamme = vide_na(d$gamme),
                  type = nom_de_code("types_aliment", d$typeAlim, "rang"), source = vide_na(d$DataB),
                  retire = d$deprecated == 1, maj = en_date(d$lastUpdateDate))
  if (!is.null(recherche)) {
    texte <- normaliser(paste(a$nom, a$marque, a$gamme))
    garde <- rep(TRUE, nrow(a))
    for (mot in strsplit(normaliser(recherche), "[[:space:]]+")[[1]]) garde <- garde & grepl(mot, texte, fixed = TRUE)
    a <- a[garde, ]
  }
  ranger(a, order(normaliser(a$nom)))
}

#' Composition d'un ou plusieurs aliments
#' @param aliment Identifiants d'aliments (colonne `id` de [vn_aliments()]).
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `aliment_id`, `aliment`, `etiquette`, `nutriment`, `categorie`,
#'   `valeur` pour 100 g (acides aminés : pour 100 g de protéines), `unite`.
#' @examples
#' vn_exemple()
#' vn_composition(vn_aliments("poulet")$id)
#' @export
vn_composition <- function(aliment, base = NULL) {
  base <- la_base(base)
  n <- vn_nutriments(base)
  fiches <- fiches_aliments(base, aliment)
  absents <- setdiff(aliment, names(fiches))
  if (length(absents)) stop("Aliment inconnu : ", paste(absents, collapse = ", "), call. = FALSE)
  do.call(rbind, lapply(unname(fiches[aliment]), function(f) {
    i <- sort(match(names(f$valeurs), n$etiquette))
    data.frame(aliment_id = rep(f$id, length(i)), aliment = rep(f$nom, length(i)), n[i, c("etiquette", "nutriment", "categorie")],
               valeur = unname(f$valeurs[n$etiquette[i]]), unite = n$unite[i], row.names = NULL)
  }))
}

#' Nutriments
#'
#' Nutriments de l'application, puis nutriments personnalisés de la base. La colonne `etiquette`
#' est le nom à employer dans les documents (`PROTEINE`, `CAL`, `PHOS`…).
#'
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `etiquette`, `nutriment` (nom français), `nom_en`, `unite`, `categorie`.
#' @examples
#' vn_exemple()
#' head(vn_nutriments())
#' @export
vn_nutriments <- function(base = NULL) {
  n <- les_nutriments(la_base(base))
  n$categorie <- nom_de_code("categories", n$categorie)
  n[c("etiquette", "nutriment", "nom_en", "unite", "categorie")]
}

# Dictionnaire complété des nutriments personnalisés ; `categorie` y est le code de l'application.
les_nutriments <- function(base) {
  en_cache(base, "nutriments", {
    n <- dictionnaire("nutriments")
    names(n)[names(n) == "nom_fr"] <- "nutriment"
    n$personnalise <- FALSE
    p <- DBI::dbGetQuery(base$con, "SELECT label, displayName, unite FROM CUSTOM_NUTRIENTS ORDER BY rowid")
    # Une étiquette que ni l'application ni la base ne définissent est lue comme un nutriment
    # personnalisé en grammes, comme dans l'application.
    lues <- DBI::dbGetQuery(base$con, "SELECT DISTINCT nutrientLabel AS label FROM NUTRIENT_VALUES")$label
    inconnues <- setdiff(unique(lues[is.na(etiquette_officielle(lues))]), p$label)
    if (length(inconnues)) {
      message("Nutriments lus tels quels, sans nom ni unit\u00e9 connus : ", paste(inconnues, collapse = ", "))
      p <- rbind(p, data.frame(label = inconnues, displayName = inconnues, unite = "g"))
    }
    p <- p[!p$label %in% n$etiquette, ]
    if (nrow(p)) {
      n <- rbind(n, data.frame(
        etiquette = p$label, alias = "", nutriment = p$displayName, nom_en = p$displayName,
        unite = ifelse(is.na(p$unite), "g", p$unite), categorie = "OTHER", rapport = FALSE, acide_amine = FALSE,
        variable = FALSE, personnalise = TRUE
      ))
    }
    n
  })
}

# Étiquette de l'application pour une étiquette enregistrée ; NA si elle n'en est pas une.
etiquette_officielle <- function(x) {
  n <- dictionnaire("nutriments")
  propre <- toupper(trimws(gsub("[][\"]", "", x)))
  alias <- strsplit(n$alias, " ")
  toutes <- c(toupper(n$etiquette), toupper(unlist(alias)))
  vers <- c(n$etiquette, rep(n$etiquette, lengths(alias)))
  vers[match(propre, toutes)]
}

#' Référentiels nutritionnels
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `id`, `nom`, `espece`, `stade`, `maladie` (référentiel de maladie),
#'   `description`.
#' @examples
#' vn_exemple()
#' vn_referentiels()
#' @export
vn_referentiels <- function(base = NULL) {
  d <- DBI::dbGetQuery(la_base(base)$con, "SELECT * FROM REFERENCE_EV")
  r <- data.frame(id = d$uuid, nom = vide_na(d$nom), espece = nom_de_code("especes", code_espece(d$espece)),
                  stade = nom_de_code("stades", d$stadePhysio), maladie = d$maladie == 1, description = vide_na(d$description))
  ranger(r, order(r$maladie, normaliser(r$espece), normaliser(r$nom)))
}

#' Seuils d'un référentiel
#' @param referentiel Nom ou identifiant (voir [vn_referentiels()]) ; `NULL` = tous.
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `referentiel`, `espece`, `etiquette`, `nutriment`, `niveau` (minimum, optimum…),
#'   `valeur`, `unite` du nutriment, `rapporte_a` (par kg, par 1000 kcal…), `source` (référence
#'   bibliographique).
#' @examples
#' vn_exemple()
#' head(vn_seuils("CKD"))
#' @export
vn_seuils <- function(referentiel = NULL, base = NULL) {
  base <- la_base(base)
  r <- vn_referentiels(base)
  if (!is.null(referentiel)) {
    i <- which(r$id %in% referentiel)
    if (!length(i)) i <- which(normaliser(r$nom) %in% normaliser(referentiel))
    if (!length(i)) i <- which(grepl(normaliser(referentiel)[1], normaliser(r$nom), fixed = TRUE))
    if (!length(i)) stop("Aucun r\u00e9f\u00e9rentiel \u00ab ", referentiel[1], " \u00bb : voir vn_referentiels().", call. = FALSE)
    r <- r[i, ]
  }
  s <- requete_ids(base, "SELECT s.*, b.completeRef FROM REFERENCE_EV_NUTRIENTS s
    LEFT JOIN BIBLIO_REFS b ON b.uuid = s.biblioRefId WHERE s.referenceEvId IN (%s)", r$id)
  n <- les_nutriments(base)
  i <- match(s$nutrientCode, n$etiquette)
  k <- match(s$referenceEvId, r$id)
  d <- data.frame(referentiel = r$nom[k], espece = r$espece[k], etiquette = s$nutrientCode, nutriment = n$nutriment[i],
                  niveau = nom_de_code("niveaux", s$reflevel), valeur = as.numeric(s$quantite), unite = n$unite[i],
                  rapporte_a = nom_de_code("unites_besoin", s$uniteReqId, "id"), source = vide_na(s$completeRef))
  ordre <- match(s$reflevel, c("MIN", "OPTIMIN", "OPTIMAX", "MAX"))
  ranger(d[!is.na(i), ], order(k[!is.na(i)], i[!is.na(i)], ordre[!is.na(i)]))
}

#' Équations
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `id`, `nom`, `calcul`, `espece`, `nutriment`, `description`, `source`.
#'   [vn_evaluer()] calcule une expression.
#' @examples
#' vn_exemple()
#' vn_equations()[, c("nom", "calcul")]
#' @export
vn_equations <- function(base = NULL) {
  d <- DBI::dbGetQuery(la_base(base)$con, "SELECT e.*, b.completeRef FROM EQUATIONS e
    LEFT JOIN BIBLIO_REFS b ON b.uuid = e.bibRef ORDER BY e.rowid")
  data.frame(id = d$uuid, nom = vide_na(d$name), calcul = d$equationScript,
             espece = nom_de_code("especes", code_espece(d$specie)), nutriment = vide_na(d$nutrient),
             description = vide_na(d$description), source = vide_na(d$completeRef))
}

#' Bibliographie
#'
#' Références de la base, et fichier `.bib` à citer dans un document LaTeX. Une référence sans fiche
#' BibTeX est écrite comme `@misc`, avec les seules données de la base (auteur, année, référence
#' complète dans `note`) : rien n'est deviné.
#'
#' @param fichier Fichier `.bib` à écrire ; `NULL` = aucun.
#' @inheritParams vn_animaux
#' @return Un `data.frame` : `cle` (à citer), `auteur`, `annee`, `reference` ; invisible si `fichier`
#'   est donné.
#' @examples
#' vn_exemple()
#' vn_bibliographie(tempfile(fileext = ".bib"))
#' @export
vn_bibliographie <- function(fichier = NULL, base = NULL) {
  d <- DBI::dbGetQuery(la_base(base)$con, "SELECT * FROM BIBLIO_REFS ORDER BY firstAuthor, year, uuid")
  bib <- trimws(ifelse(is.na(d$bibtex), "", d$bibtex))
  propre <- gsub("[^a-z0-9]", "", normaliser(d$firstAuthor))
  annee <- suppressWarnings(as.integer(d$year))
  annee[!is.na(annee) & annee <= 0] <- NA
  cle <- make.unique(paste0(ifelse(nzchar(propre), substr(propre, 1, 20), "ref"), ifelse(is.na(annee), "", annee)), sep = "-")
  # Une fiche BibTeX garde sa propre clé
  motif <- "^@[A-Za-z]+[[:space:]]*\\{[[:space:]]*([^,[:space:]]+)[[:space:]]*,"
  fiche <- grepl(motif, bib)
  cle[fiche] <- sub(paste0(motif, ".*"), "\\1", bib[fiche])
  r <- data.frame(cle = cle, auteur = vide_na(d$firstAuthor), annee = annee, reference = vide_na(d$completeRef))
  if (is.null(fichier)) return(r)
  champ <- function(nom, valeur, ouvre = "{", ferme = "}") {
    ifelse(is.na(valeur), "", paste0("  ", nom, " = ", ouvre, echapper_latex(valeur), ferme, ",\n"))
  }
  # Auteur entre doubles accolades : un nom d'organisme ne doit pas être découpé en prénom et nom
  ecrites <- paste0("@misc{", cle, ",\n", champ("author", r$auteur, "{{", "}}"), champ("year", as.character(annee)),
                    paste0("  note = {", echapper_reference(r$reference), "},\n"), "}")
  ecrire(ifelse(fiche, bib, ecrites), fichier, sep = "\n\n")
  invisible(r)
}

ecrire <- function(texte, fichier, sep = "\n") {
  con <- file(fichier, open = "wb")
  on.exit(close(con))
  writeBin(charToRaw(enc2utf8(paste0(paste(texte, collapse = sep), "\n"))), con)
  invisible(fichier)
}
