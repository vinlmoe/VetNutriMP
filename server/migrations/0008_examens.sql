-- 0008 : notation d'examen en ligne (espaces de type ecole).
-- Écrite à la main. Conception : docs/NOTATION_EXAMEN_EN_LIGNE.tex ; routes : src/Routes/exams.php.

-- Clé d'invitation « etudiant » (école seulement) : inscrit le compte comme étudiant de l'école
-- (school_students), sans en faire un membre de l'espace (aucun accès à ses données).
ALTER TABLE invitation_keys
    MODIFY role ENUM('responsable', 'veterinaire', 'assistant', 'lecture', 'etudiant') NOT NULL;

-- Étudiants inscrits dans une école. Identité recopiée à l'inscription et à chaque remise,
-- chiffrée avec la clé de l'école (nom, courriel, numéro d'étudiant saisi par l'étudiant).
CREATE TABLE school_students (
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    display_name_enc TEXT NOT NULL,
    email_enc TEXT NOT NULL,
    student_number_enc TEXT NULL,
    invitation_id CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (workspace_id, user_id),
    KEY idx_school_students_user (user_id),
    CONSTRAINT fk_school_students_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_school_students_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_school_students_invitation FOREIGN KEY (invitation_id) REFERENCES invitation_keys (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Examens publiés par les enseignants d'une école. exam_code / exercise_code : identifiants de
-- la notation (ANIMALS.examStudentNumber / examExerciseId, EXAM_GRADES.examId / exerciseId),
-- comparés sans tenir compte de la casse comme dans l'application.
CREATE TABLE exams (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    exam_code VARCHAR(100) NOT NULL,
    exercise_code VARCHAR(100) NOT NULL,
    title VARCHAR(200) NOT NULL,
    instructions TEXT NOT NULL,
    opens_at DATETIME NOT NULL,
    closes_at DATETIME NOT NULL,
    -- brouillon : invisible des étudiants ; publie : visible, remise possible entre
    -- opens_at et closes_at ; clos : visible, plus aucune remise.
    status ENUM('brouillon', 'publie', 'clos') NOT NULL DEFAULT 'brouillon',
    grades_published_at DATETIME NULL,
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    updated_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_exams_codes (workspace_id, exam_code, exercise_code),
    CONSTRAINT fk_exams_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_exams_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_exams_updated_by FOREIGN KEY (updated_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Copie rendue : dernière remise d'un étudiant pour un examen (une remise avant la clôture
-- remplace la précédente, attempt compte les remises). Copie figée = export JSON de
-- l'application (animal, consultation, rations), chiffrée avec la clé de l'école.
CREATE TABLE exam_submissions (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    exam_id CHAR(36) CHARACTER SET ascii NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    student_user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    attempt INT UNSIGNED NOT NULL,
    copy_enc MEDIUMTEXT NOT NULL,
    copy_bytes INT UNSIGNED NOT NULL,
    copy_sha256 CHAR(64) CHARACTER SET ascii NOT NULL,
    animal_name_enc TEXT NOT NULL,
    first_submitted_at DATETIME NOT NULL,
    submitted_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_exam_submissions_student (exam_id, student_user_id),
    KEY idx_exam_submissions_student (student_user_id),
    CONSTRAINT fk_exam_submissions_exam FOREIGN KEY (exam_id) REFERENCES exams (id) ON DELETE CASCADE,
    CONSTRAINT fk_exam_submissions_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_exam_submissions_student FOREIGN KEY (student_user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Note d'une copie (envoyée par l'enseignant depuis la notation), visible de l'étudiant
-- seulement quand exams.grades_published_at n'est pas NULL. Note et détail chiffrés (JSON).
CREATE TABLE exam_results (
    submission_id CHAR(36) CHARACTER SET ascii NOT NULL,
    exam_id CHAR(36) CHARACTER SET ascii NOT NULL,
    graded_attempt INT UNSIGNED NOT NULL,
    result_enc TEXT NOT NULL,
    updated_by CHAR(36) CHARACTER SET ascii NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (submission_id),
    KEY idx_exam_results_exam (exam_id),
    CONSTRAINT fk_exam_results_submission FOREIGN KEY (submission_id) REFERENCES exam_submissions (id) ON DELETE CASCADE,
    CONSTRAINT fk_exam_results_exam FOREIGN KEY (exam_id) REFERENCES exams (id) ON DELETE CASCADE,
    CONSTRAINT fk_exam_results_updated_by FOREIGN KEY (updated_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
