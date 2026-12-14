-- 0016 : sessions durables des applications installées. Écrite à la main.
--
-- Une application installée (ordinateur, téléphone) demande à rester connectée (« remember » à
-- la connexion) : sa session expire après 30 jours sans usage et 90 jours au plus, au lieu de
-- 30 min et 12 h. La validation par double authentification d'une session durable ne vaut que
-- le temps d'une session ordinaire : au-delà, l'administration du site redemande une connexion.
-- Une page web n'obtient jamais de session durable : une connexion qui porte l'en-tête Origin
-- (tout navigateur) reste une session ordinaire (voir AuthController::login).
ALTER TABLE sessions
    ADD COLUMN persistent TINYINT(1) NOT NULL DEFAULT 0 AFTER totp_verified;
