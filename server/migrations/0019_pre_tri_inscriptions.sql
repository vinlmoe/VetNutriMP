-- 0019 : pré-tri des inscriptions. Écrite à la main.
--
-- Signaux relevés à l'inscription (Auth/SignupScreening) : des codes séparés par des virgules
-- (« hors_navigateur,courriel_jetable »), jamais une donnée de la personne. Chaîne vide :
-- inscription examinée, rien à signaler ; NULL : compte antérieur au pré-tri. Montrés à
-- l'administrateur qui valide le compte ; ils ne décident de rien.
ALTER TABLE users
    ADD COLUMN signup_flags VARCHAR(255) CHARACTER SET ascii NULL AFTER invited_only;
