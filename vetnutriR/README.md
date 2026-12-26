# vetnutriR

Valeurs, tableaux et graphiques de la base locale de VetNutri MP dans un document LaTeX, Word, PowerPoint ou R Markdown,
et comparaison de rations par groupes.
La base est ouverte en lecture seule.

Mode d'emploi complet : [`docs/PAQUET_R_LATEX_WORD.tex`](../docs/PAQUET_R_LATEX_WORD.tex).

## Installation

```r
install.packages(c("DBI", "RSQLite", "ggplot2", "jsonlite", "shiny", "rstudioapi", "officer", "flextable", "xml2", "knitr"))
install.packages("chemin/vers/vetnutriR", repos = NULL, type = "source")

vetnutriR::vn_installer_latex()            # module LaTeX
vetnutriR::vn_installer_word("Documents")  # module Word : VetNutri.bas, à importer dans Word (Alt+F11)
vetnutriR::vn_installer_powerpoint("Documents")  # module PowerPoint, à enregistrer en complément .ppam
```

## Fenêtre de choix

`vetnutriR::vn_choisir()`, le menu *Addins* de RStudio, ou le bouton « VetNutri : insérer » de Word et de PowerPoint : chercher
l'animal, choisir la consultation, puis un graphique, une valeur, un tableau ou une comparaison de rations.

## LaTeX

```latex
\usepackage{vetnutri}
...
\vnanimal{Rex}
Rex pèse \vnvaleur{poids}, pour un besoin de \vnvaleur{besoin}.
\vnfigure[width=10cm]{poids}
\vntableau{apports}
```

Compiler avec `pdflatex -shell-escape`, ou lancer `vn_actualiser("document.tex")` dans R avant de compiler.

## Word et PowerPoint

Macros (Windows) : `VetNutri_Inserer`, `VetNutri_Actualiser`, `VetNutri_ChangerAnimal`. Elles n'ont pas encore été essayées dans
Word ni dans PowerPoint.

Sans macro, avec un modèle qui contient des repères comme `{{poids}}`, `{{figure:poids}}` ou `{{tableau:apports}}` :

```r
vn_remplir_word("modele.docx", "Rex", "rex.docx")
vn_remplir_powerpoint("modele.pptx", "Rex", "rex.pptx")
```

## Rations par groupes

Onglet « Groupes » de la fenêtre, ou :

```r
r <- vn_rations()
c <- vn_comparer(list("Avant" = subset(r, date < as.Date("2025-07-01")), "Après" = subset(r, date >= as.Date("2025-07-01"))))
vn_graphique_groupes(c, c("energie", "PROTEINE.densite"))   # boîtes à moustaches
```

## R

```r
library(vetnutriR)
vn_exemple()                    # base fictive ; sans cette ligne, celle de l'application
vn_valeurs("Rex")               # toutes les valeurs et leurs clés
vn_figure("Rex", "couverture")
vn_rapport("Rex", "rex.docx")   # ou rex.pptx, rex.pdf
```
