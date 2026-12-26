# vetnutriR

Valeurs, tableaux et graphiques de la base locale de VetNutri MP dans un document LaTeX, Word ou R Markdown.
La base est ouverte en lecture seule.

Mode d'emploi complet : [`docs/PAQUET_R_LATEX_WORD.tex`](../docs/PAQUET_R_LATEX_WORD.tex).

## Installation

```r
install.packages(c("DBI", "RSQLite", "ggplot2", "jsonlite", "officer", "flextable", "xml2", "knitr"))
install.packages("chemin/vers/vetnutriR", repos = NULL, type = "source")

vetnutriR::vn_installer_latex()            # module LaTeX
vetnutriR::vn_installer_word("Documents")  # module Word : VetNutri.bas, à importer dans Word (Alt+F11)
```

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

## Word

Macros (Alt+F8) : `VetNutri_ChoisirAnimal`, `VetNutri_InsererValeur`, `VetNutri_InsererGraphique`, `VetNutri_Actualiser`.

Sans macro, avec un modèle qui contient des repères comme `{{poids}}`, `{{figure:poids}}` ou `{{tableau:apports}}` :

```r
vn_remplir_word("modele.docx", "Rex", "rex.docx")
```

## R

```r
library(vetnutriR)
vn_exemple()                    # base fictive ; sans cette ligne, celle de l'application
vn_valeurs("Rex")               # toutes les valeurs et leurs clés
vn_figure("Rex", "couverture")
vn_rapport("Rex", "rex.docx")   # ou rex.pdf
```
