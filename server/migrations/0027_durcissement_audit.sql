-- 0027 : corrections de l'audit du 20 décembre 2026. Écrite à la main.
--
-- external_logins.code_attempts : essais du code de contrôle saisi sur la page de confirmation
-- d'une application (la demande est close après quelques codes faux).
ALTER TABLE external_logins ADD COLUMN code_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0;

-- shared_case_access.advice_notified_at : le courriel « avis rendu » ne part qu'une fois par
-- destinataire et par cas, même si l'état repasse plusieurs fois à « rendu ».
ALTER TABLE shared_case_access ADD COLUMN advice_notified_at DATETIME NULL;
