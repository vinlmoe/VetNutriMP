# Les comparaisons enregistrées par les tests ne vont pas dans le dossier de l'utilisateur.
ancien_dossier <- Sys.getenv("R_USER_DATA_DIR", NA)
Sys.setenv(R_USER_DATA_DIR = tempfile("donnees-"))
withr::defer(if (is.na(ancien_dossier)) Sys.unsetenv("R_USER_DATA_DIR") else Sys.setenv(R_USER_DATA_DIR = ancien_dossier), teardown_env())
