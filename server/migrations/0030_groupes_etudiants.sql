-- 0030 : groupes d'étudiants d'une école (année, TD…). Écrite à la main.

-- Nom chiffré avec la clé de l'école, comme l'identité des étudiants.
CREATE TABLE student_groups (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    name_enc TEXT NOT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_student_groups_workspace (workspace_id),
    CONSTRAINT fk_student_groups_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Un étudiant est dans autant de groupes que voulu ; sa désinscription l'en retire.
CREATE TABLE student_group_members (
    group_id CHAR(36) CHARACTER SET ascii NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    PRIMARY KEY (group_id, user_id),
    KEY idx_student_group_members_student (workspace_id, user_id),
    CONSTRAINT fk_student_group_members_group FOREIGN KEY (group_id) REFERENCES student_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_student_group_members_student FOREIGN KEY (workspace_id, user_id)
        REFERENCES school_students (workspace_id, user_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Examen réservé à des groupes. Le drapeau vaut même sans groupe restant : supprimer un groupe
-- n'ouvre jamais l'examen à toute l'école.
ALTER TABLE exams
    ADD COLUMN group_restricted TINYINT(1) NOT NULL DEFAULT 0;

CREATE TABLE exam_groups (
    exam_id CHAR(36) CHARACTER SET ascii NOT NULL,
    group_id CHAR(36) CHARACTER SET ascii NOT NULL,
    PRIMARY KEY (exam_id, group_id),
    KEY idx_exam_groups_group (group_id),
    CONSTRAINT fk_exam_groups_exam FOREIGN KEY (exam_id) REFERENCES exams (id) ON DELETE CASCADE,
    CONSTRAINT fk_exam_groups_group FOREIGN KEY (group_id) REFERENCES student_groups (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Clé d'étudiant qui inscrit aussi dans un groupe.
ALTER TABLE invitation_keys
    ADD COLUMN group_id CHAR(36) CHARACTER SET ascii NULL,
    ADD KEY idx_invitation_keys_group (group_id),
    ADD CONSTRAINT fk_invitation_keys_group FOREIGN KEY (group_id) REFERENCES student_groups (id) ON DELETE SET NULL;
