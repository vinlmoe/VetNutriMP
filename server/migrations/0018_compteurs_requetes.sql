-- 0018 : plafond du nombre de requêtes. Écrite à la main.
--
-- Un compteur par sujet (compte connecté, ou adresse réseau sans session) et par fenêtre de
-- temps : une seule ligne mise à jour par requête, au lieu d'une ligne par requête comme
-- login_attempts (réservée aux essais rares : connexion, inscription). Le sujet est une
-- empreinte HMAC ; les fenêtres passées sont effacées par la tâche planifiée.
CREATE TABLE request_counters (
    subject_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    window_start DATETIME NOT NULL,
    hits INT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (subject_hash, window_start),
    KEY idx_request_counters_window (window_start)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
