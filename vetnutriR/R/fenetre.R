# Fenêtre de choix (paquet shiny) : l'animal, la consultation, puis un graphique, une valeur ou un tableau avec son
# aperçu. Ouverte par les modules Word et PowerPoint, par RStudio ou par vn_choisir(). Rien n'y est modifié dans la base.

TYPES_FIGURES <- c("Suivi du poids" = "poids", "\u00c9volution d'une valeur" = "evolution", "Apports face aux seuils" = "couverture",
                   "\u00c9nergie des rations" = "energie", "Origine de l'\u00e9nergie" = "origine", "Part de chaque aliment" = "contributions")
TYPES_TABLEAUX <- c("Aliments de la ration" = "aliments", "Apports et seuils" = "apports", "Apports hors des seuils" = "ecarts", "\u00c9nergie des rations" = "energie",
                    "Comparaison des rations" = "comparaison", "Fiche de l'animal" = "animal", "Pes\u00e9es" = "pesees", "Consultations" = "consultations")

#' Fenêtre de choix
#'
#' Ouvre une fenêtre pour chercher un animal, choisir une consultation, puis un graphique, une valeur ou
#' un tableau, avec son aperçu, ou répartir des rations en groupes pour les comparer (onglet « Groupes », voir
#' [vn_comparer()]). « Copier » donne au choix la commande LaTeX, l'image ou le texte à coller
#' dans Word ou PowerPoint, le repère d'un modèle, ou l'appel R. La fenêtre reste ouverte à côté du document.
#'
#' Dans RStudio, le menu *Addins*, « Insérer un graphique ou une valeur VetNutri » (`vn_inserer()`), ouvre
#' la même fenêtre et écrit directement à l'endroit du curseur, selon le document : LaTeX, Sweave,
#' R Markdown, Quarto ou script R. Dans Word et PowerPoint, c'est la macro `VetNutri_Inserer` (voir
#' [vn_installer_word()] et [vn_installer_powerpoint()]).
#'
#' La fenêtre demande le paquet `shiny`. Elle s'affiche dans Edge ou Chrome sans barre de navigation, à
#' défaut dans le navigateur, et n'est visible que de cet ordinateur. `options(vetnutriR.fenetre = )`
#' accepte une fonction qui ouvre une adresse autrement.
#'
#' @param animal Animal choisi à l'ouverture (nom, numéro de dossier ou identifiant).
#' @param consultation Consultation choisie à l'ouverture (date ou identifiant).
#' @inheritParams vn_animaux
#' @return `NULL`, invisible, quand la fenêtre se ferme.
#' @examples
#' if (interactive()) {
#'   vn_exemple()
#'   vn_choisir()
#' }
#' @export
vn_choisir <- function(animal = NULL, consultation = NULL, base = NULL) {
  fenetre("libre", animal, consultation, la_base(base))
  invisible(NULL)
}

#' @rdname vn_choisir
#' @export
vn_inserer <- function() {
  exiger("shiny", "rstudioapi")
  document <- rstudioapi::getActiveDocumentContext()
  format <- format_document(document$path, document$contents)
  r <- fenetre("editeur", base = la_base(), ouvrir = shiny::dialogViewer("VetNutri", width = 1060, height = 840))
  if (is.null(r)) return(invisible(NULL))
  if (format == "latex" && !any(grepl("\\{vetnutri\\}", document$contents))) message("Dans le pr\u00e9ambule du document : \\usepackage{vetnutri}")
  # Le texte qui précède le curseur dit de quel animal on parle déjà
  avant <- utils::head(document$contents, document$selection[[1]]$range$start[["row"]])
  rstudioapi::insertText(document$selection[[1]]$range, code_document(r, format, avant), id = document$id)
  invisible(NULL)
}

# « latex », « rmarkdown » ou « r », selon le fichier ouvert dans l'éditeur.
format_document <- function(chemin, contenu) {
  extension <- tolower(sub(".*\\.", "", basename(chemin)))
  if (extension %in% c("rmd", "qmd")) "rmarkdown"
  else if (extension %in% c("r", "rscript")) "r"
  else if (extension %in% c("tex", "rnw", "ltx") || any(grepl("\\documentclass", contenu, fixed = TRUE))) "latex"
  else "rmarkdown"
}

# Texte à écrire dans un document ; `avant` : lignes déjà écrites, pour ne pas répéter \vnanimal.
code_document <- function(choix, format, avant = NULL) {
  if (format == "latex") {
    animal <- code_animal(choix)
    if (isTRUE(choix$groupes)) return(code_latex(choix))
    deja <- unlist(regmatches(avant, gregexpr("\\\\vnanimal\\s*(\\[[^]]*\\])?\\s*\\{[^}]*\\}", avant)))
    appel <- code_latex(choix)
    return(if (length(deja) && identical(deja[length(deja)], animal)) appel else paste0(animal, if (choix$genre == "valeur") " " else "\n", appel))
  }
  appel <- code_r(choix)
  if (format == "r") return(paste0(appel, "\n"))
  if (choix$genre == "valeur") return(paste0("`r ", appel, "`"))
  if (choix$genre == "tableau") return(paste0("```{r, echo=FALSE}\n", appel, "\n```\n"))
  paste0("```{r, echo=FALSE, fig.width=", format(round(choix$taille[1] / 2.54, 1)), ", fig.height=", format(round(choix$taille[2] / 2.54, 1)),
         ", out.width=\"", format(choix$largeur), "cm\"}\n", appel, "\n```\n")
}

code_animal <- function(choix) {
  paste0("\\vnanimal", if (nzchar(choix$consultation)) paste0("[", choix$consultation, "]"), "{", choix$animal, "}")
}
code_latex <- function(choix) {
  switch(choix$genre, valeur = paste0("\\vnvaleur{", choix$nom, "}"), tableau = paste0("\\vntableau{", choix$nom, "}"),
         figure = paste0("\\vnfigure[width=", format(choix$largeur), "cm]{", choix$nom, "}"))
}
code_r <- function(choix) {
  if (isTRUE(choix$groupes)) {
    parts <- regmatches(choix$nom, regexec("^groupes\\.([^.]+)\\.(.+)$", choix$nom))[[1]]
    return(paste0("vetnutriR::", c(tableau = "vn_tableau_groupes", figure = "vn_graphique_groupes")[[choix$genre]], "(", deparse(parts[2]), ", ", deparse(parts[3]), ")"))
  }
  paste0("vetnutriR::", c(valeur = "vn_valeur", tableau = "vn_tableau", figure = "vn_figure")[[choix$genre]], "(", deparse(enc2utf8(choix$animal)), ", ", deparse(choix$nom),
         if (nzchar(choix$consultation)) paste0(", consultation = ", deparse(choix$consultation)), ")")
}
code_repere <- function(choix) {
  switch(choix$genre, valeur = paste0("{{", choix$nom, "}}"), tableau = paste0("{{tableau:", choix$nom, "}}"),
         figure = paste0("{{figure:", choix$nom, " ", format(choix$largeur, decimal.mark = ","), "cm}}"))
}

# Façon la plus lisible de désigner un animal sans ambiguïté : nom, numéro de dossier, sinon identifiant.
designer_animal <- function(animaux, i) {
  lisible <- function(x) !is.na(x) && nzchar(x) && !grepl("[][{}%#\\\\]", x)
  seul <- function(x, y) sum(normaliser(x) == normaliser(y), na.rm = TRUE) == 1
  nom <- animaux$nom[i]
  dossier <- animaux$dossier[i]
  # vn_dossier() cherche d'abord un numéro de dossier
  if (lisible(nom) && seul(animaux$nom, nom) && !normaliser(nom) %in% normaliser(animaux$dossier)) nom
  else if (lisible(dossier) && seul(animaux$dossier, dossier)) dossier
  else animaux$id[i]
}

# Même chose pour une consultation : sa date, ou son identifiant si deux consultations la partagent.
designer_consultation <- function(consultations, id) {
  if (!nzchar(id)) return("")
  date <- consultations$date[consultations$id == id]
  if (is.na(date) || sum(consultations$date == date, na.rm = TRUE) > 1) id else format(date)
}

# Ouvre la fenêtre et attend. Modes : « libre » (copier), « editeur », « word » et « powerpoint » (un choix, puis la fenêtre se ferme),
# « animal » (changer l'animal d'un document ; `documents` : ceux qu'il contient déjà). `ouverte` est appelée quand
# la page est affichée.
fenetre <- function(mode, animal = NULL, consultation = NULL, base, documents = NULL, ouvrir = getOption("vetnutriR.fenetre", ouvrir_fenetre), ouverte = NULL) {
  exiger("shiny")
  jeton <- mot_au_hasard(32)
  application <- application_choix(mode, animal, consultation, base, documents, jeton, ouverte)
  r <- suppressPackageStartupMessages(
    shiny::runApp(application, host = "127.0.0.1", quiet = TRUE, launch.browser = function(url) ouvrir(paste0(sub("/$", "", url), "/?jeton=", jeton)))
  )
  if (identical(r, "jamais ouverte")) stop("La fen\u00eatre ne s'est pas ouverte. Installez Edge ou Chrome, ou choisissez un navigateur par d\u00e9faut.", call. = FALSE)
  r
}

# La fenêtre montre des données de clients : seule l'adresse qui porte ce mot de passe y donne accès, pas une autre page
# ouverte dans le même navigateur. Le générateur aléatoire de l'utilisateur est laissé dans son état.
mot_au_hasard <- function(longueur) {
  graine <- if (exists(".Random.seed", globalenv(), inherits = FALSE)) get(".Random.seed", globalenv())
  on.exit(if (is.null(graine)) rm(".Random.seed", envir = globalenv()) else assign(".Random.seed", graine, envir = globalenv()))
  set.seed(NULL)
  paste(sample(c(letters, 0:9), longueur, replace = TRUE), collapse = "")
}

# Largeur du texte d'une page A4, ou d'une diapositive 16:9 (cm).
largeur_max <- function(mode) if (mode == "powerpoint") 33 else 17

# Fenêtre sans barre de navigation (Edge ou Chrome), à défaut le navigateur habituel.
ouvrir_fenetre <- function(url) {
  options <- c(paste0("--app=", url), "--window-size=1080,880")
  if (.Platform$OS.type == "windows") {
    dossiers <- Sys.getenv(c("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"))
    programmes <- c(file.path(dossiers, "Microsoft/Edge/Application/msedge.exe"), file.path(dossiers, "Google/Chrome/Application/chrome.exe"))
  } else if (Sys.info()[["sysname"]] == "Darwin") {
    applications <- c("Google Chrome", "Microsoft Edge", "Brave Browser")
    presente <- applications[dir.exists(paste0("/Applications/", applications, ".app"))]
    if (length(presente)) return(invisible(system2("open", c("-na", shQuote(presente[1]), "--args", shQuote(options)), wait = FALSE)))
    programmes <- character()
  } else programmes <- unname(Sys.which(c("microsoft-edge", "google-chrome", "chromium", "chromium-browser", "brave-browser")))
  programmes <- programmes[nzchar(programmes) & file.exists(programmes)]
  if (!length(programmes)) utils::browseURL(url)
  # Sans `invisible = FALSE`, Windows ouvrirait la fenêtre cachée
  else if (.Platform$OS.type == "windows") system2(programmes[1], shQuote(options, "cmd"), wait = FALSE, invisible = FALSE)
  else system2(programmes[1], shQuote(options), wait = FALSE, stdout = FALSE, stderr = FALSE)
  invisible(NULL)
}

application_choix <- function(mode, animal, consultation, base, documents, jeton, ouverte = NULL) {
  etat <- new.env()
  etat$sessions <- 0L
  etat$vue <- FALSE
  shiny::shinyApp(function(requete) {
    if (identical(shiny::parseQueryString(requete$QUERY_STRING)$jeton, jeton)) page_choix(mode, base, documents) else shiny::tags$p("Adresse incompl\u00e8te.")
  }, serveur_choix(mode, animal, consultation, base, jeton, etat, ouverte),
  onStart = function() later::later(function() if (!etat$vue) shiny::stopApp("jamais ouverte"), 60))
}

page_choix <- function(mode, base, documents) {
  t <- shiny::tags
  liste <- function(id, titre, n) shiny::selectInput(id, titre, NULL, selectize = FALSE, size = n, width = "100%")
  ressource <- function(f) shiny::HTML(paste(readLines(system.file("fenetre", f, package = "vetnutriR", mustWork = TRUE), encoding = "UTF-8", warn = FALSE), collapse = "\n"))
  largeur <- function(id, w) shiny::sliderInput(id, if (mode == "powerpoint") "Largeur sur la page" else "Largeur", 6, largeur_max(mode), if (mode == "powerpoint") 22 else 14, 0.5, post = "\u00a0cm", ticks = FALSE, width = w)
  choix <- mode != "animal"
  principal <- switch(mode, word = , powerpoint = , editeur = "Ins\u00e9rer", animal = "Remplacer", NULL)
  colonne <- t$aside(
    if (length(documents) > 1) shiny::selectInput("remplace", "Dans ce document, remplacer", documents, selectize = FALSE, width = "100%"),
    shiny::textInput("cherche", "Animal", placeholder = "Nom, dossier, race ou propri\u00e9taire", width = "100%"),
    liste("animal", NULL, 9), t$p(class = "note", shiny::textOutput("compte", inline = TRUE)),
    liste("consultation", "Consultation", 8)
  )
  figure <- shiny::tabPanel("Graphique", value = "figure",
    t$div(class = "reglages",
      shiny::selectInput("figure", "Graphique", TYPES_FIGURES, selectize = FALSE, width = "230px"),
      shiny::conditionalPanel("input.figure == 'evolution'", shiny::selectizeInput("suivie", "Valeur \u00e0 suivre", NULL, width = "300px")),
      shiny::conditionalPanel("input.figure == 'couverture' || input.figure == 'contributions'",
                              shiny::selectizeInput("nutriments", "Nutriments", NULL, multiple = TRUE, width = "300px", options = list(placeholder = "Les principaux", plugins = list("remove_button")))),
      shiny::conditionalPanel("output.plusieurs && (input.figure == 'couverture' || input.figure == 'contributions')",
                              shiny::selectInput("ration_figure", "Ration", NULL, selectize = FALSE, width = "200px")),
      largeur("largeur", "190px")
    ),
    t$div(class = "apercu", shiny::imageOutput("apercu", width = "100%", height = "auto"))
  )
  valeur <- shiny::tabPanel("Valeur", value = "valeur",
    t$div(class = "reglages",
      shiny::textInput("cherche_valeur", "Valeur", placeholder = "Poids, besoin, prot\u00e9ines\u2026", width = "300px"),
      shiny::conditionalPanel("output.plusieurs", shiny::selectInput("ration_valeur", "Ration", NULL, selectize = FALSE, width = "200px"))
    ),
    liste("valeur", NULL, 18)
  )
  tableau <- shiny::tabPanel("Tableau", value = "tableau",
    t$div(class = "reglages",
      shiny::selectInput("tableau", "Tableau", TYPES_TABLEAUX, selectize = FALSE, width = "230px"),
      shiny::conditionalPanel("output.plusieurs && ['aliments', 'apports', 'ecarts'].includes(input.tableau)", shiny::selectInput("ration_tableau", "Ration", NULL, selectize = FALSE, width = "200px"))
    ),
    t$div(class = "apercu", shiny::uiOutput("apercu_tableau"))
  )
  # Un tableau inséré par une macro ne se mettrait pas à jour : il se colle, ou se place par un repère
  office <- mode %in% c("word", "powerpoint")
  groupes <- shiny::tabPanel("Groupes", value = "groupes",
    t$div(class = "reglages",
      shiny::selectInput("comparaison", "Comparaison", c("Nouvelle comparaison" = ""), selectize = FALSE, width = "185px"),
      shiny::textInput("titre_groupes", "Titre", placeholder = "Comparaison de rations", width = "200px"),
      largeur("largeur_groupes", "150px"),
      shiny::conditionalPanel("input.comparaison", t$button(id = "oublier", type = "button", class = "btn btn-link", "Supprimer"))
    ),
    t$div(class = "repartition",
      t$div(class = "rations",
        t$div(class = "reglages",
          shiny::selectInput("portee", NULL, c("Rations de l'animal" = "animal", "Rations des animaux trouv\u00e9s" = "trouves"), selectize = FALSE, width = "100%"),
          shiny::textInput("cherche_ration", NULL, placeholder = "Ration ou aliment", width = "100%")),
        shiny::selectInput("rations", NULL, NULL, selectize = FALSE, multiple = TRUE, size = 5, width = "100%"),
        t$div(class = "ajout", shiny::selectInput("groupe", NULL, NULL, selectize = FALSE, width = "100%"),
              shiny::actionButton("ajouter", "Ajouter"), t$span(class = "note", shiny::textOutput("compte_rations", inline = TRUE)))
      ),
      shiny::uiOutput("groupes", class = "groupes")
    ),
    t$div(class = "reglages",
      shiny::selectizeInput("valeurs_groupes", "Valeurs", NULL, multiple = TRUE, width = "310px", options = list(maxItems = VALEURS_MAX, plugins = list("remove_button"))),
      shiny::selectInput("expression", "Nutriments exprim\u00e9s", EXPRESSIONS_GROUPES, selectize = FALSE, width = "205px"),
      if (!office) shiny::selectInput("presentation", "Pr\u00e9sentation", c("Graphique" = "figure", "Tableau" = "tableau"), selectize = FALSE, width = "115px")
    ),
    t$div(class = "apercu", shiny::uiOutput("apercu_groupes_vide"),
          shiny::conditionalPanel("output.groupes_remplis && input.presentation != 'tableau'", shiny::imageOutput("apercu_groupes", width = "100%", height = "auto")),
          shiny::conditionalPanel("output.groupes_remplis && input.presentation == 'tableau'", shiny::uiOutput("apercu_groupes_tableau")))
  )
  onglets <- c(list(figure, valeur), if (!office) list(tableau), list(groupes))
  shiny::bootstrapPage(
    title = "VetNutri : choisir", lang = "fr", t$head(t$link(rel = "icon", href = "data:,"), t$style(ressource("fenetre.css")), t$script(ressource("fenetre.js"))),
    t$div(class = paste("fenetre", mode), colonne, if (choix) t$main(do.call(shiny::tabsetPanel, c(list(id = "genre", type = "tabs"), onglets))),
      t$footer(
        t$div(class = "code", if (mode == "libre") list(
          t$label(`for` = "format", "Copier pour"),
          t$select(id = "format", class = "form-control", t$option(value = "latex", "LaTeX"), t$option(value = "direct", "Word, PowerPoint\u2026 (image ou texte)"),
                   t$option(value = "repere", "Mod\u00e8le Word ou PowerPoint (rep\u00e8re)"), t$option(value = "r", "R")),
          t$button(id = "copier", type = "button", class = "btn btn-default", "Copier"),
          t$span(class = "enregistrer", shiny::downloadLink("png", "PNG"), shiny::downloadLink("pdf", "PDF"))
        )),
        t$div(class = "actions", t$button(id = "fermer", type = "button", class = "btn btn-link action-button", if (is.null(principal)) "Fermer" else "Annuler"),
              if (!is.null(principal)) shiny::actionButton("valider", principal, class = "btn-primary")),
        if (mode == "libre") shiny::uiOutput("codes", class = "codes")
      ),
      t$p(class = "base", paste0("Lecture seule : ", base$nom))
    )
  )
}

serveur_choix <- function(mode, animal, consultation, base, jeton, etat, ouverte = NULL) {
  force(consultation)
  function(input, output, session) {
    etat$sessions <- etat$sessions + 1L
    session$onFlushed(function() {
      if (!etat$vue && !is.null(ouverte)) ouverte()
      etat$vue <- TRUE
    })
    session$onSessionEnded(function() {
      etat$sessions <- etat$sessions - 1L
      # Page rechargée : une nouvelle session arrive aussitôt ; sinon la fenêtre est fermée
      later::later(function() if (etat$sessions < 1L) shiny::stopApp(NULL), 1.5)
    })
    permis <- shiny::reactive(shiny::req(identical(shiny::parseQueryString(session$clientData$url_search)$jeton, jeton)))
    afficher <- function(x, absent = "\u2014") ifelse(is.na(x), absent, x)

    # --- Animal et consultation ---
    animaux <- shiny::reactive({
      permis()
      a <- vn_animaux(base)
      ranger(a, which(a$consultations > 0))
    })
    depart <- shiny::reactiveVal(if (!is.null(animal) && nzchar(animal)) tryCatch(trouver_animal(animal, base)$id, error = function(e) NULL))
    trouves <- shiny::reactive({
      a <- animaux()
      texte <- normaliser(paste(ou_vide(a$nom), ou_vide(a$dossier), ou_vide(a$race), ou_vide(a$espece), ou_vide(a$proprietaire)))
      garde <- correspond(input$cherche, texte)
      # Les plus récents d'abord ; les copies d'étudiants à la fin
      i <- which(garde)
      i[order(a$examen[i], -xtfrm(a$derniere_consultation[i]), na.last = TRUE)]
    })
    shiny::observe({
      a <- animaux()
      i <- utils::head(trouves(), 300)
      details <- vapply(i, function(k) paste(c(if (a$troupeau[k]) "troupeau", stats::na.omit(c(a$race[k], a$proprietaire[k], a$dossier[k]))), collapse = ", "), "")
      choix <- stats::setNames(a$id[i], paste0(afficher(a$nom[i], "Sans nom"), ifelse(nzchar(details), paste0(" \u2014 ", details), "")))
      garde <- shiny::isolate(if (is.null(input$animal)) depart() else input$animal)
      if (!length(choix)) shiny::updateSelectInput(session, "consultation", choices = character())
      shiny::updateSelectInput(session, "animal", choices = choix, selected = if (!is.null(garde) && garde %in% choix) garde else if (length(choix)) choix[[1]])
    })
    output$compte <- shiny::renderText({
      n <- length(trouves())
      if (!n) "Aucun animal avec une consultation" else if (n > 300) paste0("300 premiers sur ", n, " : pr\u00e9cisez") else paste(n, if (n > 1) "animaux" else "animal")
    })
    consultations <- shiny::reactive({
      permis()
      vn_consultations(shiny::req(input$animal), base)
    })
    shiny::observe({
      c <- consultations()
      c <- ranger(c, order(c$date, seq_len(nrow(c)), decreasing = TRUE, na.last = TRUE))
      details <- vapply(seq_len(nrow(c)), function(k) paste(stats::na.omit(c(c$objet[k], if (!is.na(c$poids[k])) paste0(poids_lisible(c$poids[k]), " kg"))), collapse = ", "), "")
      dates <- ifelse(is.na(c$date), "Sans date", date_courte(c$date))
      choix <- c(stats::setNames(c$id, paste0(dates, ifelse(nzchar(details), paste0(" \u2014 ", details), ""))), "Toujours la derni\u00e8re consultation" = "derniere")
      choisie <- if (identical(shiny::isolate(input$consultation), "derniere")) "derniere" else c$id[1]
      if (!is.null(consultation) && identical(input$animal, depart())) {
        demandee <- if (nzchar(consultation)) which(c$id == consultation | format(c$date) == consultation)
        choisie <- if (!nzchar(consultation)) "derniere" else if (length(demandee) == 1) c$id[demandee] else choisie
        consultation <<- NULL
      }
      shiny::updateSelectInput(session, "consultation", choices = choix, selected = choisie)
    })
    dossier <- shiny::reactive({
      c <- consultations()
      id <- shiny::req(input$consultation)
      # La liste des consultations change juste après celle de l'animal
      shiny::req(id == "derniere" || id %in% c$id)
      suppressMessages(vn_dossier(input$animal, if (id != "derniere") id, base = base))
    })
    if (mode == "animal") {
      shiny::observeEvent(input$valider, {
        dossier()
        terminer(session, list(animal_id = input$animal, consultation_id = sub("^derniere$", "", input$consultation), remplace = input$remplace))
      })
    }
    shiny::observeEvent(input$fermer, { permis(); terminer(session, NULL) })
    if (mode == "animal") return(invisible(NULL))

    # --- Graphique, valeur ou tableau ---
    valeurs <- shiny::reactive({
      v <- vn_valeurs(dossier())
      v[!is.na(v$texte) & v$texte != "non renseign\u00e9", ]
    })
    proposee <- NULL
    output$plusieurs <- shiny::reactive(nrow(dossier()$rations) > 1)
    shiny::outputOptions(output, "plusieurs", suspendWhenHidden = FALSE)
    shiny::observe({
      r <- dossier()$rations
      # La première ration est la principale : son élément se nomme sans préfixe
      choix <- if (nrow(r)) stats::setNames(c("", paste0("ration", seq_len(nrow(r))[-1], ".")[nrow(r) > 1]), afficher(r$nom, "Sans nom"))
      for (n in c("ration_figure", "ration_valeur", "ration_tableau")) shiny::updateSelectInput(session, n, choices = choix)
    })
    shiny::observe({
      v <- valeurs()
      v <- v[!grepl("^ration[0-9]+\\.", v$cle), ]
      suivies <- v[!is.na(v$valeur) & !v$cle %in% c("nombre_rations", "poids_calcul"), ]
      # Une valeur choisie est gardée d'un animal à l'autre, celle proposée d'office ne l'est pas
      garde <- shiny::isolate(input$suivie)
      choisie <- !is.null(garde) && garde %in% suivies$cle && !identical(garde, proposee)
      proposee <<- if ("energie" %in% suivies$cle) "energie" else suivies$cle[1]
      shiny::updateSelectizeInput(session, "suivie", choices = stats::setNames(suivies$cle, suivies$description), selected = if (choisie) garde else proposee)
      n <- les_nutriments(base)
      n <- n[n$etiquette %in% v$cle, ]
      garde <- shiny::isolate(input$nutriments)
      shiny::updateSelectizeInput(session, "nutriments", choices = stats::setNames(n$etiquette, n$nutriment), selected = garde[garde %in% n$etiquette])
    })
    shiny::observe({
      v <- valeurs()
      prefixe <- ou_vide(c(input$ration_valeur, NA)[1])
      v <- if (nzchar(prefixe)) v[startsWith(v$cle, prefixe), ] else v[!grepl("^ration[0-9]+\\.", v$cle), ]
      v <- v[correspond(input$cherche_valeur, normaliser(paste(v$cle, v$description))), ]
      court <- gsub("\\s+", " ", v$texte)
      court <- ifelse(nchar(court) > 80, paste0(substr(court, 1, 79), "\u2026"), court)
      choix <- stats::setNames(v$cle, paste0(sub(" \\(ration [0-9]+\\)$", "", v$description), " : ", court))
      garde <- shiny::isolate(input$valeur)
      shiny::updateSelectInput(session, "valeur", choices = choix, selected = if (!is.null(garde) && garde %in% v$cle) garde else if (nrow(v)) v$cle[1])
    })

    nom_figure <- shiny::reactive({
      type <- shiny::req(input$figure)
      nutriments <- input$nutriments
      switch(type,
        evolution = paste0("evolution.", shiny::req(input$suivie)),
        couverture = , contributions = paste0(ou_vide(c(input$ration_figure, NA)[1]), type, if (length(nutriments)) paste0(".", paste(nutriments, collapse = "+"))),
        type
      )
    })
    # Gardé tant que l'animal ne change pas : changer de valeur à suivre est alors immédiat
    passe <- shiny::reactive({
      c <- consultations()
      historique(suppressMessages(vn_dossier(c$animal_id[1], c$id[1], base = base)))
    })
    figure <- shiny::reactive(if (input$figure == "evolution") graphique_evolution(dossier(), shiny::req(input$suivie), passe()) else vn_figure(dossier(), nom_figure()))
    output$apercu <- shiny::renderImage({
      g <- figure()
      if (is.null(g)) g <- figure_vide()
      f <- tempfile(fileext = ".png")
      ecrire_figure(g, f)
      list(src = f, contentType = "image/png", alt = names(TYPES_FIGURES)[TYPES_FIGURES == input$figure], id = "image", style = paste0("width:", input$largeur / largeur_max(mode) * 100, "%"))
    }, deleteFile = TRUE)
    nom_tableau <- shiny::reactive(paste0(if (shiny::req(input$tableau) %in% c("aliments", "apports", "ecarts")) ou_vide(c(input$ration_tableau, NA)[1]), input$tableau))
    output$apercu_tableau <- shiny::renderUI({
      t <- vn_tableau(dossier(), nom_tableau())
      if (is.null(t)) shiny::tags$p(class = "note", "Pas de donn\u00e9es pour ce tableau.") else shiny::HTML(tableau_html(t))
    })

    comparaison <- groupes_serveur(input, output, session, permis, base, consultations, shiny::reactive(animaux()$id[trouves()]), mode)

    choix <- shiny::reactive({
      genre <- shiny::req(input$genre)
      if (genre == "groupes") {
        c <- comparaison$choix()
        return(c(c, list(largeur = input$largeur_groupes, taille = attr(c$objet, "vn_taille"), animal = c$cle, consultation = "")))
      }
      a <- animaux()
      d <- dossier()
      c <- list(genre = genre, animal_id = d$animal$id, consultation_id = sub("^derniere$", "", input$consultation), animal = designer_animal(a, match(d$animal$id, a$id)),
                largeur = input$largeur)
      c$consultation <- designer_consultation(d$consultations, c$consultation_id)
      if (genre == "figure") {
        c$nom <- nom_figure()
        g <- figure()
        c$taille <- if (is.null(g)) c(16, 3) else attr(g, "vn_taille")
        c$description <- description_figure(c$nom, d, g)
      } else if (genre == "tableau") c$nom <- nom_tableau()
      else {
        v <- valeurs()
        i <- match(shiny::req(input$valeur), v$cle)
        shiny::req(!is.na(i))
        c$nom <- v$cle[i]
        c$description <- v$description[i]
        c$texte <- v$texte[i]
      }
      c
    })
    # Ce que « Copier » met dans le presse-papiers : écrit dans la page, car un navigateur n'autorise la copie qu'au moment du clic
    output$codes <- shiny::renderUI({
      c <- choix()
      code <- function(format, texte) shiny::tags$pre(`data-format` = format, texte)
      list(code("latex", paste0(if (!isTRUE(c$groupes)) paste0(code_animal(c), if (c$genre == "valeur") " " else "\n"), code_latex(c))), code("repere", code_repere(c)), code("r", code_r(c)),
           code("direct", if (c$genre == "valeur") c$texte else ""))
    })
    shiny::observeEvent(input$valider, terminer(session, choix()))
    telecharger <- function(ext) shiny::downloadHandler(
      function() paste0(paste(c(gsub("[^A-Za-z0-9]+", "-", normaliser(choix()$animal)), gsub("[^A-Za-z0-9]+", "-", sub("^groupes\\.[^.]*\\.", "", choix()$nom))), collapse = "-"), ".", ext),
      function(fichier) {
        f <- tempfile(fileext = paste0(".", ext))
        ecrire_figure(shiny::req(if (input$genre == "groupes") comparaison$figure() else figure()), f)
        file.copy(f, fichier)
        unlink(f)
      }
    )
    output$png <- telecharger("png")
    output$pdf <- telecharger("pdf")
  }
}

# Chaque mot cherché figure dans le texte (déjà normalisé).
correspond <- function(requete, texte) {
  mots <- unlist(strsplit(normaliser(ou_vide(requete)), "\\s+"))
  Reduce(`&`, lapply(mots[nzchar(mots)], function(m) grepl(m, texte, fixed = TRUE)), rep(TRUE, length(texte)))
}

# Rend le choix et ferme la page.
terminer <- function(session, choix) {
  session$sendCustomMessage("fermer", list(fait = !is.null(choix)))
  later::later(function() shiny::stopApp(choix), 0.2)
}

# Tableau simple, pour l'aperçu et pour coller dans Word (les bordures y suivent).
tableau_html <- function(tableau) {
  h <- function(x) gsub("\u00a0", "&nbsp;", htmltools::htmlEscape(x), fixed = TRUE)
  t <- tableau$donnees
  aligner <- ifelse(tableau$alignement == "r", "right", "left")
  trait <- "border-top:1px solid #191919;"
  cellules <- function(x, balise, style = "") paste0("<", balise, " style=\"text-align:", aligner, ";padding:2px 8px;", style, "\">", x, "</", balise, ">", collapse = "")
  lignes <- vapply(seq_len(nrow(t)), function(i) {
    gras <- i %in% tableau$gras
    titre <- if (!is.null(tableau$groupes) && (i == 1 || tableau$groupes[i] != tableau$groupes[i - 1]))
      paste0("<tr><td colspan=\"", ncol(t), "\" style=\"padding:6px 8px 2px;font-style:italic\">", h(tableau$groupes[i]), "</td></tr>")
    x <- h(unlist(t[i, ]))
    paste0(titre, "<tr>", cellules(if (gras) paste0("<b>", x, "</b>") else x, "td", if (gras && !(i - 1) %in% tableau$gras) trait else ""), "</tr>")
  }, "")
  paste0("<table style=\"border-collapse:collapse;border-top:1px solid #191919;border-bottom:1px solid #191919;font-size:10pt\">",
         if (!is.null(tableau$entetes)) paste0("<tr>", cellules(h(tableau$entetes), "th", "border-bottom:1px solid #191919;"), "</tr>"),
         paste(lignes, collapse = ""), "</table>", if (length(tableau$note)) paste0("<p class=\"note\">", paste(h(tableau$note), collapse = "<br>"), "</p>"))
}
