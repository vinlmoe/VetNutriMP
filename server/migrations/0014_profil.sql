-- 0014 : profil modifiable par son titulaire. Écrite à la main.
--
-- 1. École déclarée par un compte de type enseignant (obligatoire à l'inscription pour ce
--    type, montrée à l'administrateur qui valide le compte). Chiffrée par la clé du site.
-- 2. Changement de type de compte (profession) : le titulaire le demande, un administrateur
--    l'accepte ou le refuse. Une seule demande en attente par compte, gardée sur le compte.
ALTER TABLE users
    ADD COLUMN school_enc TEXT NULL AFTER ordinal_number_enc,
    ADD COLUMN profession_request ENUM('veterinaire', 'etudiant', 'enseignant', 'autre') NULL AFTER profession,
    ADD COLUMN profession_request_school_enc TEXT NULL AFTER profession_request,
    ADD COLUMN profession_request_at DATETIME NULL AFTER profession_request_school_enc,
    ADD KEY idx_users_profession_request (profession_request_at);
