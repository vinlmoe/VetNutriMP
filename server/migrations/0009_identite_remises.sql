-- 0009 : identité de l'étudiant figée à chaque remise (exam_submissions).
-- Écrite à la main. Conception : docs/NOTATION_EXAMEN_EN_LIGNE.tex.
--
-- L'identité d'un étudiant n'était lue que dans school_students : après son départ de l'école
-- (ou son retrait par un responsable), ses copies restaient sans auteur. Nom affiché, courriel
-- du compte et numéro d'étudiant déclarés au moment de la remise sont recopiés sur la remise,
-- chiffrés avec la clé de l'école (donnée associée : id de la remise). NULL pour les remises
-- antérieures à cette migration (l'identité vient alors de l'inscription, si elle existe).
ALTER TABLE exam_submissions
    ADD COLUMN student_name_enc TEXT NULL AFTER student_user_id,
    ADD COLUMN student_email_enc TEXT NULL AFTER student_name_enc,
    ADD COLUMN student_number_enc TEXT NULL AFTER student_email_enc;
