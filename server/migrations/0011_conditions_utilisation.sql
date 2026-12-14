-- 0011 : acceptation des conditions générales d'utilisation (jalon 8, sortie 3.4.0).
-- Écrite à la main. Textes : docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex, publiés dans
-- public/cgu.html et public/confidentialite.html (version : VetNutri\Legal\Terms::VERSION).
--
-- Version des conditions acceptée par le compte (à l'inscription, puis à chaque nouvelle
-- version par POST /api/v1/account/terms) et date de l'acceptation. NULL : comptes créés
-- avant cette migration, invités à accepter à la connexion suivante.
ALTER TABLE users
    ADD COLUMN terms_version VARCHAR(32) CHARACTER SET ascii NULL AFTER totp_last_step,
    ADD COLUMN terms_accepted_at DATETIME NULL AFTER terms_version;
