<?php

declare(strict_types=1);

namespace VetNutri\Exam;

use DateTimeImmutable;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Examens d'une école, copies rendues et notes publiées.
 *
 * Contrôle d'accès fait AVANT par l'appelant :
 *  - enseignant : Access::require(école, rôle) (membre de l'espace) ;
 *  - étudiant : routes /student/… ; ce service vérifie lui-même l'inscription
 *    (SchoolStudents), l'état de l'examen et ne renvoie que la copie et la note du compte.
 *
 * Un examen peut être réservé à des groupes d'étudiants (StudentGroups) : les autres ne le voient
 * pas, sauf un étudiant qui y a déjà rendu une copie (il garde sa remise et sa note).
 *
 * Copies et notes chiffrées avec la clé de l'école (FieldCipher, donnée associée = id de la
 * remise). Une remise avant la clôture remplace la précédente (même ligne, attempt + 1).
 */
final class ExamService
{
    public const STATUS_DRAFT = 'brouillon';
    public const STATUS_PUBLISHED = 'publie';
    public const STATUS_CLOSED = 'clos';
    public const STATUSES = [self::STATUS_DRAFT, self::STATUS_PUBLISHED, self::STATUS_CLOSED];

    /** Taille maximale d'une copie (JSON de l'export de l'application). */
    public const MAX_COPY_BYTES = 4 * 1024 * 1024;
    /**
     * Volume de copies renvoyé par page avec withCopies (au moins une copie par page) : la
     * liste ne tient jamais toutes les copies d'un examen en mémoire.
     */
    public const PAGE_COPY_BYTES = 12 * 1024 * 1024;
    private const CODE_MAX = 100;
    private const TITRE_MAX = 200;
    private const CONSIGNES_MAX = 20000;
    private const RESULTATS_MAX = 2000;
    private const DETAIL_MAX = 100;
    private const COMMENTAIRE_MAX = 4000;
    private const LIBELLE_MAX = 200;

    /** Examen « e » visible de l'étudiant « st » : ouvert à l'école, à un de ses groupes, ou déjà rendu. */
    private const VISIBLE = '(e.group_restricted = 0
        OR EXISTS (SELECT 1 FROM exam_groups eg JOIN student_group_members gm ON gm.group_id = eg.group_id
                   WHERE eg.exam_id = e.id AND gm.user_id = st.user_id)
        OR EXISTS (SELECT 1 FROM exam_submissions xs WHERE xs.exam_id = e.id AND xs.student_user_id = st.user_id))';

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly SchoolStudents $students,
        private readonly Clock $clock,
        private readonly StudentGroups $groups,
    ) {
    }

    // --- Enseignant -------------------------------------------------------------------------

    /**
     * Crée un examen dans l'école.
     *
     * @param array<string, mixed> $saisie examCode, exerciseCode, title, instructions?, opensAt, closesAt, status?, groupIds? (vide : toute l'école)
     * @return array<string, mixed>
     */
    public function create(string $workspaceId, string $userId, array $saisie): array
    {
        $valeurs = $this->validerSaisie($saisie, null);
        $id = Uuid::v4();
        $maintenant = Dates::toDb($this->clock->now());
        $this->db->transaction(function () use ($workspaceId, $userId, $saisie, $valeurs, $id, $maintenant): void {
            $this->exigerCodesLibres($workspaceId, $valeurs['exam_code'], $valeurs['exercise_code'], null);
            $this->db->insert('exams', $valeurs + [
                'id' => $id,
                'workspace_id' => $workspaceId,
                'grades_published_at' => null,
                'row_version' => 1,
                'created_by' => $userId,
                'updated_by' => $userId,
                'created_at' => $maintenant,
                'updated_at' => $maintenant,
            ]);
            $this->reserver($workspaceId, $id, $saisie);
        });
        return $this->get($workspaceId, $id);
    }

    /**
     * Modifie un examen (champs donnés seulement). $rowVersion : version lue par l'enseignant
     * (409 exam_version_mismatch si l'examen a changé entre-temps), null : pas de contrôle.
     *
     * @param array<string, mixed> $saisie
     * @return array<string, mixed>
     */
    public function update(string $workspaceId, string $examId, string $userId, array $saisie, ?int $rowVersion): array
    {
        $this->db->transaction(function () use ($workspaceId, $examId, $userId, $saisie, $rowVersion): void {
            $actuel = $this->verrouiller($workspaceId, $examId);
            if ($rowVersion !== null && $rowVersion !== (int) $actuel['row_version']) {
                throw new ApiException(409, 'exam_version_mismatch', 'Cet examen a été modifié entre-temps : rechargez-le.',
                    ['rowVersion' => (int) $actuel['row_version']]);
            }
            $valeurs = $this->validerSaisie($saisie, $actuel);
            $this->exigerCodesLibres($workspaceId, $valeurs['exam_code'], $valeurs['exercise_code'], $examId);
            $champs = [];
            $params = [];
            foreach ($valeurs as $colonne => $valeur) {
                $champs[] = $colonne . ' = ?';
                $params[] = $valeur;
            }
            $params[] = $userId;
            $params[] = Dates::toDb($this->clock->now());
            $params[] = $examId;
            $this->db->execute(
                'UPDATE exams SET ' . implode(', ', $champs) . ', updated_by = ?, updated_at = ?, row_version = row_version + 1 WHERE id = ?',
                $params
            );
            $this->reserver($workspaceId, $examId, $saisie);
        });
        return $this->get($workspaceId, $examId);
    }

    /**
     * Supprime un examen sans copie rendue (sinon 409 exam_has_submissions : le clore).
     */
    public function delete(string $workspaceId, string $examId): void
    {
        $this->db->transaction(function () use ($workspaceId, $examId): void {
            $this->verrouiller($workspaceId, $examId);
            if ($this->db->fetchValue('SELECT 1 FROM exam_submissions WHERE exam_id = ? LIMIT 1', [$examId]) !== null) {
                throw ApiException::conflict('exam_has_submissions', 'Des copies ont été rendues : clôturez l\'examen plutôt que de le supprimer.');
            }
            $this->db->execute('DELETE FROM exams WHERE id = ?', [$examId]);
        });
    }

    /** @return list<array<string, mixed>> examens de l'école, les plus récents d'abord */
    public function listForWorkspace(string $workspaceId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT e.*,
                    (SELECT COUNT(*) FROM exam_submissions s WHERE s.exam_id = e.id) AS nb_copies,
                    (SELECT COUNT(*) FROM exam_results r WHERE r.exam_id = e.id) AS nb_notes
             FROM exams e WHERE e.workspace_id = ? ORDER BY e.opens_at DESC, e.created_at DESC, e.id',
            [$workspaceId]
        );
        $groupes = [];
        foreach ($this->db->fetchAll(
            'SELECT eg.exam_id, eg.group_id FROM exam_groups eg JOIN exams e ON e.id = eg.exam_id WHERE e.workspace_id = ? ORDER BY eg.group_id',
            [$workspaceId]
        ) as $g) {
            $groupes[(string) $g['exam_id']][] = (string) $g['group_id'];
        }
        return array_map(fn (array $l): array => $this->versTableau($l, $groupes[(string) $l['id']] ?? []), $lignes);
    }

    /** @return array<string, mixed> */
    public function get(string $workspaceId, string $examId): array
    {
        $ligne = Uuid::isValid($examId) ? $this->db->fetchOne(
            'SELECT e.*,
                    (SELECT COUNT(*) FROM exam_submissions s WHERE s.exam_id = e.id) AS nb_copies,
                    (SELECT COUNT(*) FROM exam_results r WHERE r.exam_id = e.id) AS nb_notes
             FROM exams e WHERE e.id = ? AND e.workspace_id = ?',
            [$examId, $workspaceId]
        ) : null;
        $groupes = $this->db->fetchAll('SELECT group_id FROM exam_groups WHERE exam_id = ? ORDER BY group_id', [$examId]);
        return $this->versTableau($ligne ?? throw self::introuvable(), array_map('strval', array_column($groupes, 'group_id')));
    }

    /**
     * Copies rendues pour l'examen, avec l'identité de l'étudiant (déchiffrée) et, avec
     * $avecCopies, le texte JSON de chaque copie.
     *
     * Sans $avecCopies : toutes les remises, sans lire le contenu des copies. Avec : une page
     * à partir de $offset, arrêtée quand le volume des copies atteint PAGE_COPY_BYTES ;
     * « nextOffset » donne la suite (null : fin). Une copie ne se lit que par sa propre requête.
     *
     * @return array{submissions: list<array<string, mixed>>, nextOffset: int|null}
     */
    public function submissions(string $workspaceId, string $examId, bool $avecCopies, int $offset = 0, int $volumePage = self::PAGE_COPY_BYTES): array
    {
        $this->get($workspaceId, $examId);
        // Tout sauf copy_enc (jusqu'à 4 Mo par remise).
        $lignes = $this->db->fetchAll(
            'SELECT s.id, s.student_user_id, s.student_name_enc, s.student_email_enc, s.student_number_enc,
                    s.attempt, s.first_submitted_at, s.submitted_at, s.copy_bytes, s.copy_sha256, s.animal_name_enc,
                    r.result_enc, r.graded_attempt, r.updated_at AS result_updated_at
             FROM exam_submissions s LEFT JOIN exam_results r ON r.submission_id = s.id
             WHERE s.exam_id = ? ORDER BY s.first_submitted_at, s.id',
            [$examId]
        );
        $suite = null;
        if ($avecCopies) {
            $offset = max(0, $offset);
            $page = [];
            $volume = 0;
            foreach (array_slice($lignes, $offset) as $i => $l) {
                if ($page !== [] && $volume + (int) $l['copy_bytes'] > $volumePage) {
                    $suite = $offset + $i;
                    break;
                }
                $volume += (int) $l['copy_bytes'];
                $page[] = $l;
            }
            $lignes = $page;
        }
        $liste = [];
        foreach ($lignes as $l) {
            $id = (string) $l['id'];
            $inscription = $this->students->identity($workspaceId, (string) $l['student_user_id']);
            // Identité figée à la remise (gardée si l'étudiant a quitté l'école) ; à défaut
            // (remise antérieure à la migration 0009), celle de l'inscription.
            $figee = fn (string $colonne): ?string => $this->cipher->decryptNullable($workspaceId, 'exam_submissions', $colonne, $id,
                $l[$colonne] === null ? null : (string) $l[$colonne]);
            $email = $figee('student_email_enc');
            $identite = $email !== null
                ? ['displayName' => $figee('student_name_enc'), 'email' => $email, 'studentNumber' => $figee('student_number_enc')]
                : $inscription;
            $copie = [
                'id' => $id,
                'studentUserId' => (string) $l['student_user_id'],
                'displayName' => $identite['displayName'] ?? null,
                'email' => $identite['email'] ?? null,
                'studentNumber' => $identite['studentNumber'] ?? null,
                'enrolled' => $inscription !== null,
                'attempt' => (int) $l['attempt'],
                'firstSubmittedAt' => Dates::dbToIso((string) $l['first_submitted_at']),
                'submittedAt' => Dates::dbToIso((string) $l['submitted_at']),
                'bytes' => (int) $l['copy_bytes'],
                'sha256' => (string) $l['copy_sha256'],
                'animalName' => $this->cipher->decrypt($workspaceId, 'exam_submissions', 'animal_name_enc', $id, (string) $l['animal_name_enc']),
                'result' => $l['result_enc'] === null ? null : $this->resultat($workspaceId, $id, $l),
            ];
            if ($avecCopies) {
                $chiffre = (string) $this->db->fetchValue('SELECT copy_enc FROM exam_submissions WHERE id = ?', [$id]);
                $copie['copy'] = $this->cipher->decrypt($workspaceId, 'exam_submissions', 'copy_enc', $id, $chiffre);
            }
            $liste[] = $copie;
        }
        return ['submissions' => $liste, 'nextOffset' => $suite];
    }

    /**
     * Enregistre (ou remplace) les notes des copies données. Chaque note vise une copie de cet
     * examen (sinon 422) et porte la remise réellement notée (attempt, celle de la copie chargée
     * par l'enseignant) : une note d'une remise précédente reste signalée « outdated » ; une
     * remise que le serveur n'a pas encore reçue est refusée (422).
     *
     * @param mixed $resultats liste de {submissionId, attempt, score, maxScore, detail?, comment?}
     * @return array{saved: int, outdated: int} notes enregistrées, dont celles d'une remise précédente
     */
    public function saveResults(string $workspaceId, string $examId, string $userId, mixed $resultats): array
    {
        if (!is_array($resultats) || !array_is_list($resultats)) {
            throw ApiException::validation('« results » doit être une liste.', 'results');
        }
        if (count($resultats) > self::RESULTATS_MAX) {
            throw ApiException::validation('Trop de notes dans un envoi.', 'results');
        }
        return $this->db->transaction(function () use ($workspaceId, $examId, $userId, $resultats): array {
            $this->verrouiller($workspaceId, $examId);
            $remises = [];
            foreach ($this->db->fetchAll('SELECT id, attempt FROM exam_submissions WHERE exam_id = ?', [$examId]) as $s) {
                $remises[(string) $s['id']] = (int) $s['attempt'];
            }
            $maintenant = Dates::toDb($this->clock->now());
            $perimees = 0;
            foreach ($resultats as $i => $r) {
                $valide = self::validerResultat($r, $i);
                $id = $valide['submissionId'];
                if (!isset($remises[$id])) {
                    throw ApiException::validation(sprintf('Note %d : copie inconnue pour cet examen.', $i), 'results');
                }
                $tentative = $valide['attempt'];
                if ($tentative > $remises[$id]) {
                    throw ApiException::validation(sprintf('Note %d : remise inconnue pour cette copie.', $i), 'results');
                }
                if ($tentative < $remises[$id]) {
                    $perimees++;
                }
                unset($valide['submissionId'], $valide['attempt']);
                $chiffre = $this->cipher->encrypt($workspaceId, 'exam_results', 'result_enc', $id,
                    json_encode($valide, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR));
                $this->db->execute(
                    'INSERT INTO exam_results (submission_id, exam_id, graded_attempt, result_enc, updated_by, updated_at)
                     VALUES (?, ?, ?, ?, ?, ?)
                     ON DUPLICATE KEY UPDATE graded_attempt = VALUES(graded_attempt), result_enc = VALUES(result_enc),
                         updated_by = VALUES(updated_by), updated_at = VALUES(updated_at)',
                    [$id, $examId, $tentative, $chiffre, $userId, $maintenant]
                );
            }
            return ['saved' => count($resultats), 'outdated' => $perimees];
        });
    }

    /**
     * Publie (date de publication) ou dépublie (null) les notes de l'examen. La publication
     * attend la clôture (409 exam_still_open tant que les remises sont acceptées) : un étudiant
     * ne lit ni sa note ni le détail du barème alors qu'il peut encore rendre une copie, ou que
     * ses camarades composent encore.
     */
    public function publishResults(string $workspaceId, string $examId, string $userId, bool $publier): array
    {
        $this->db->transaction(function () use ($workspaceId, $examId, $userId, $publier): void {
            $actuel = $this->verrouiller($workspaceId, $examId);
            if ($publier && $this->accepteRemise($actuel)) {
                throw ApiException::conflict('exam_still_open',
                    'L\'examen accepte encore des copies : clôturez-le (ou attendez sa clôture) avant de publier les notes.');
            }
            $maintenant = Dates::toDb($this->clock->now());
            $date = $publier ? ($actuel['grades_published_at'] ?? $maintenant) : null;
            $this->db->execute(
                'UPDATE exams SET grades_published_at = ?, updated_by = ?, updated_at = ?, row_version = row_version + 1 WHERE id = ?',
                [$date, $userId, $maintenant, $examId]
            );
        });
        return $this->get($workspaceId, $examId);
    }

    // --- Étudiant ---------------------------------------------------------------------------

    /**
     * Examens visibles par l'étudiant (publiés ou clos, des écoles où il est inscrit), avec sa
     * remise et, après publication seulement, sa note.
     *
     * @return list<array<string, mixed>>
     */
    public function listForStudent(string $userId): array
    {
        $lignes = $this->db->fetchAll(
            "SELECT e.*, w.name_enc
             FROM school_students st
             JOIN exams e ON e.workspace_id = st.workspace_id
             JOIN workspaces w ON w.id = e.workspace_id
             WHERE st.user_id = ? AND e.status <> 'brouillon' AND " . self::VISIBLE . "
             ORDER BY e.closes_at DESC, e.id",
            [$userId]
        );
        return array_map(fn (array $l): array => $this->vueEtudiant($l, $userId), $lignes);
    }

    /** @return array<string, mixed> */
    public function getForStudent(string $userId, string $examId): array
    {
        return $this->vueEtudiant($this->examenEtudiant($userId, $examId), $userId);
    }

    /**
     * Rend la copie (ou remplace la précédente) : examen publié, ouvert et pas encore clos.
     *
     * @return array<string, mixed> l'examen vu de l'étudiant, avec sa remise
     */
    public function submit(string $userId, string $examId, string $copie, ?string $numero): array
    {
        $taille = strlen($copie);
        if ($taille > self::MAX_COPY_BYTES) {
            throw new ApiException(413, 'copy_too_large', 'Copie trop volumineuse (4 Mo au plus).');
        }
        $nomAnimal = self::validerCopie($copie);
        $this->db->transaction(function () use ($userId, $examId, $copie, $numero, $taille, $nomAnimal): void {
            $examen = $this->examenEtudiant($userId, $examId, true);
            $ecole = (string) $examen['workspace_id'];
            $this->exigerOuvert($examen);
            $this->exigerDansUnGroupe($examen, $userId);
            $this->students->refresh($ecole, $userId, $numero);
            $maintenant = Dates::toDb($this->clock->now());
            $existante = $this->db->fetchOne(
                'SELECT id, attempt FROM exam_submissions WHERE exam_id = ? AND student_user_id = ? FOR UPDATE',
                [$examId, $userId]
            );
            $id = $existante === null ? Uuid::v4() : (string) $existante['id'];
            // Identité figée sur la remise : la copie garde son auteur si l'étudiant quitte l'école.
            $identite = $this->students->identity($ecole, $userId);
            $chiffres = [
                'student_name_enc' => $this->cipher->encryptNullable($ecole, 'exam_submissions', 'student_name_enc', $id, $identite['displayName'] ?? null),
                'student_email_enc' => $this->cipher->encryptNullable($ecole, 'exam_submissions', 'student_email_enc', $id, $identite['email'] ?? null),
                'student_number_enc' => $this->cipher->encryptNullable($ecole, 'exam_submissions', 'student_number_enc', $id, $identite['studentNumber'] ?? null),
                'copy_enc' => $this->cipher->encrypt($ecole, 'exam_submissions', 'copy_enc', $id, $copie),
                'copy_bytes' => $taille,
                'copy_sha256' => hash('sha256', $copie),
                'animal_name_enc' => $this->cipher->encrypt($ecole, 'exam_submissions', 'animal_name_enc', $id, $nomAnimal),
                'submitted_at' => $maintenant,
            ];
            if ($existante === null) {
                $this->db->insert('exam_submissions', $chiffres + [
                    'id' => $id,
                    'exam_id' => $examId,
                    'workspace_id' => $ecole,
                    'student_user_id' => $userId,
                    'attempt' => 1,
                    'first_submitted_at' => $maintenant,
                ]);
            } else {
                $this->db->execute(
                    'UPDATE exam_submissions SET student_name_enc = ?, student_email_enc = ?, student_number_enc = ?,
                         copy_enc = ?, copy_bytes = ?, copy_sha256 = ?, animal_name_enc = ?,
                         submitted_at = ?, attempt = attempt + 1 WHERE id = ?',
                    [...array_values($chiffres), $id]
                );
            }
        });
        return $this->getForStudent($userId, $examId);
    }

    // --- Interne ----------------------------------------------------------------------------

    /** Champ groupIds de la saisie (absent : réservation inchangée ; vide : ouvert à toute l'école). */
    private function reserver(string $workspaceId, string $examId, array $saisie): void
    {
        if (!array_key_exists('groupIds', $saisie)) {
            return;
        }
        $groupes = $this->groups->checkAll($workspaceId, $saisie['groupIds']);
        $this->db->execute('UPDATE exams SET group_restricted = ? WHERE id = ?', [$groupes === [] ? 0 : 1, $examId]);
        $this->db->execute('DELETE FROM exam_groups WHERE exam_id = ?', [$examId]);
        foreach ($groupes as $groupe) {
            $this->db->insert('exam_groups', ['exam_id' => $examId, 'group_id' => $groupe]);
        }
    }

    /**
     * Examen réservé : un étudiant sorti des groupes garde la vue de sa remise, sans pouvoir la
     * remplacer.
     *
     * @param array<string, mixed> $examen
     */
    private function exigerDansUnGroupe(array $examen, string $userId): void
    {
        if ((int) $examen['group_restricted'] === 0) {
            return;
        }
        if ($this->db->fetchValue(
            'SELECT 1 FROM exam_groups eg JOIN student_group_members gm ON gm.group_id = eg.group_id WHERE eg.exam_id = ? AND gm.user_id = ? LIMIT 1',
            [(string) $examen['id'], $userId]
        ) === null) {
            throw ApiException::forbidden('exam_group_restricted', 'Cet examen est réservé à un groupe dont vous ne faites plus partie : votre copie déjà rendue est gardée.');
        }
    }

    /**
     * Examen visible de l'étudiant (inscrit dans l'école, examen non brouillon), sinon 404 :
     * l'étudiant n'apprend rien des examens qu'il ne doit pas voir.
     *
     * @return array<string, mixed>
     */
    private function examenEtudiant(string $userId, string $examId, bool $verrouiller = false): array
    {
        if (!Uuid::isValid($examId)) {
            throw self::introuvable();
        }
        $ligne = $this->db->fetchOne(
            "SELECT e.*, w.name_enc FROM exams e
             JOIN school_students st ON st.workspace_id = e.workspace_id AND st.user_id = ?
             JOIN workspaces w ON w.id = e.workspace_id
             WHERE e.id = ? AND e.status <> 'brouillon' AND " . self::VISIBLE . ($verrouiller ? ' FOR UPDATE' : ''),
            [$userId, $examId]
        );
        return $ligne ?? throw self::introuvable();
    }

    /**
     * @param array<string, mixed> $l ligne exams (+ name_enc de l'école)
     * @return array<string, mixed>
     */
    private function vueEtudiant(array $l, string $userId): array
    {
        $ecole = (string) $l['workspace_id'];
        $examId = (string) $l['id'];
        $remise = $this->db->fetchOne(
            'SELECT s.*, r.result_enc, r.graded_attempt, r.updated_at AS result_updated_at
             FROM exam_submissions s LEFT JOIN exam_results r ON r.submission_id = s.id
             WHERE s.exam_id = ? AND s.student_user_id = ?',
            [$examId, $userId]
        );
        $ouvert = $this->accepteRemise($l);
        $publie = self::notesVisiblesDeLEtudiant($l, $this->clock->now());
        $vue = [
            'id' => $examId,
            'schoolId' => $ecole,
            'schoolName' => $this->cipher->decrypt($ecole, 'workspaces', 'name_enc', $ecole, (string) $l['name_enc']),
            'examCode' => (string) $l['exam_code'],
            'exerciseCode' => (string) $l['exercise_code'],
            'title' => (string) $l['title'],
            'instructions' => (string) $l['instructions'],
            'opensAt' => Dates::dbToIso((string) $l['opens_at']),
            'closesAt' => Dates::dbToIso((string) $l['closes_at']),
            'status' => (string) $l['status'],
            'open' => $ouvert,
            'gradesPublished' => $publie,
            'submission' => null,
            'result' => null,
        ];
        if ($remise !== null) {
            $id = (string) $remise['id'];
            $vue['submission'] = [
                'attempt' => (int) $remise['attempt'],
                'firstSubmittedAt' => Dates::dbToIso((string) $remise['first_submitted_at']),
                'submittedAt' => Dates::dbToIso((string) $remise['submitted_at']),
                'bytes' => (int) $remise['copy_bytes'],
                'sha256' => (string) $remise['copy_sha256'],
                'animalName' => $this->cipher->decrypt($ecole, 'exam_submissions', 'animal_name_enc', $id, (string) $remise['animal_name_enc']),
            ];
            // La note n'existe pour l'étudiant qu'une fois publiée, et jamais tant que l'examen
            // accepte des copies (examen rouvert après la publication).
            if ($publie && $remise['result_enc'] !== null) {
                $vue['result'] = $this->resultat($ecole, $id, $remise) + [
                    'publishedAt' => Dates::dbToIso((string) $l['grades_published_at']),
                ];
            }
        }
        return $vue;
    }

    /**
     * @param array<string, mixed> $l ligne exam_submissions + result_enc, graded_attempt, result_updated_at
     * @return array<string, mixed>
     */
    private function resultat(string $ecole, string $submissionId, array $l): array
    {
        $json = $this->cipher->decrypt($ecole, 'exam_results', 'result_enc', $submissionId, (string) $l['result_enc']);
        $valeur = json_decode($json, true, 16, JSON_THROW_ON_ERROR);
        return [
            'score' => $valeur['score'],
            'maxScore' => $valeur['maxScore'],
            'detail' => $valeur['detail'] ?? [],
            'comment' => $valeur['comment'] ?? null,
            'gradedAttempt' => (int) $l['graded_attempt'],
            'outdated' => (int) $l['graded_attempt'] < (int) $l['attempt'],
            'gradedAt' => Dates::dbToIso((string) $l['result_updated_at']),
        ];
    }

    /** @param array<string, mixed> $examen */
    private function accepteRemise(array $examen): bool
    {
        return self::ouvertAuxRemises($examen, $this->clock->now());
    }

    /** @param array<string, mixed> $examen ligne de exams (status, opens_at, closes_at) */
    private static function ouvertAuxRemises(array $examen, \DateTimeImmutable $maintenant): bool
    {
        return $examen['status'] === self::STATUS_PUBLISHED
            && Dates::fromDb((string) $examen['opens_at']) <= $maintenant
            && $maintenant < Dates::fromDb((string) $examen['closes_at']);
    }

    /**
     * Notes visibles de l'étudiant : publiées, et l'examen n'accepte plus de
     * copies. Règle unique de la vue étudiant et de l'export du compte
     * (AccountService) : un examen rouvert après la publication ne montre
     * plus ni note ni barème, par aucun des deux chemins.
     *
     * @param array<string, mixed> $examen ligne de exams (grades_published_at, status, opens_at, closes_at)
     */
    public static function notesVisiblesDeLEtudiant(array $examen, \DateTimeImmutable $maintenant): bool
    {
        return $examen['grades_published_at'] !== null && !self::ouvertAuxRemises($examen, $maintenant);
    }

    /** @param array<string, mixed> $examen */
    private function exigerOuvert(array $examen): void
    {
        if ($this->accepteRemise($examen)) {
            return;
        }
        if ($examen['status'] === self::STATUS_PUBLISHED && $this->clock->now() < Dates::fromDb((string) $examen['opens_at'])) {
            throw ApiException::conflict('exam_not_open', 'Cet examen n\'est pas encore ouvert.');
        }
        throw ApiException::conflict('exam_closed', 'Cet examen est clos : la copie ne peut plus être rendue.');
    }

    /** @return array<string, mixed> */
    private function verrouiller(string $workspaceId, string $examId): array
    {
        if (!Uuid::isValid($examId)) {
            throw self::introuvable();
        }
        return $this->db->fetchOne('SELECT * FROM exams WHERE id = ? AND workspace_id = ? FOR UPDATE', [$examId, $workspaceId])
            ?? throw self::introuvable();
    }

    private function exigerCodesLibres(string $workspaceId, string $examen, string $exercice, ?string $sauf): void
    {
        $autre = $this->db->fetchValue(
            'SELECT id FROM exams WHERE workspace_id = ? AND exam_code = ? AND exercise_code = ?' . ($sauf === null ? '' : ' AND id <> ?'),
            $sauf === null ? [$workspaceId, $examen, $exercice] : [$workspaceId, $examen, $exercice, $sauf]
        );
        if ($autre !== null) {
            throw ApiException::conflict('exam_code_taken', 'Un examen de l\'école porte déjà ces identifiants d\'examen et d\'exercice.');
        }
    }

    /**
     * Valide la saisie ; $actuel (modification) fournit les valeurs des champs absents.
     *
     * @param array<string, mixed> $saisie
     * @param array<string, mixed>|null $actuel
     * @return array<string, mixed> colonnes de exams
     */
    private function validerSaisie(array $saisie, ?array $actuel): array
    {
        $texte = static function (string $champ, int $max, bool $obligatoire, bool $uneLigne) use ($saisie, $actuel): string {
            $colonnes = ['examCode' => 'exam_code', 'exerciseCode' => 'exercise_code', 'title' => 'title', 'instructions' => 'instructions'];
            if (!array_key_exists($champ, $saisie)) {
                if ($actuel !== null) {
                    return (string) $actuel[$colonnes[$champ]];
                }
                if ($obligatoire) {
                    throw ApiException::validation(sprintf('Le champ « %s » est obligatoire.', $champ), $champ);
                }
                return '';
            }
            $valeur = $saisie[$champ] ?? '';
            if (!is_string($valeur)) {
                throw ApiException::validation(sprintf('Le champ « %s » doit être un texte.', $champ), $champ);
            }
            $valeur = trim($valeur);
            if (($obligatoire && $valeur === '') || mb_strlen($valeur) > $max
                || ($uneLigne && preg_match('/[\x00-\x1F\x7F]/u', $valeur))
                || (!$uneLigne && preg_match('/[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]/u', $valeur))) {
                throw ApiException::validation(sprintf('Le champ « %s » est invalide (%d caractères au plus).', $champ, $max), $champ);
            }
            return $valeur;
        };
        $date = static function (string $champ) use ($saisie, $actuel): DateTimeImmutable {
            $colonnes = ['opensAt' => 'opens_at', 'closesAt' => 'closes_at'];
            if (!array_key_exists($champ, $saisie) && $actuel !== null) {
                return Dates::fromDb((string) $actuel[$colonnes[$champ]]);
            }
            $valeur = $saisie[$champ] ?? null;
            $date = is_string($valeur) ? Dates::parseIso($valeur) : null;
            return $date ?? throw ApiException::validation(sprintf('Date invalide pour « %s » (ISO 8601 attendu).', $champ), $champ);
        };
        $statut = $saisie['status'] ?? ($actuel['status'] ?? self::STATUS_DRAFT);
        if (!is_string($statut) || !in_array($statut, self::STATUSES, true)) {
            throw ApiException::validation('État invalide (brouillon, publie ou clos).', 'status');
        }
        $ouverture = $date('opensAt');
        $cloture = $date('closesAt');
        if ($cloture <= $ouverture) {
            throw ApiException::validation('La clôture doit suivre l\'ouverture.', 'closesAt');
        }
        return [
            'exam_code' => $texte('examCode', self::CODE_MAX, true, true),
            'exercise_code' => $texte('exerciseCode', self::CODE_MAX, true, true),
            'title' => $texte('title', self::TITRE_MAX, true, true),
            'instructions' => $texte('instructions', self::CONSIGNES_MAX, false, false),
            'opens_at' => Dates::toDb($ouverture),
            'closes_at' => Dates::toDb($cloture),
            'status' => $statut,
        ];
    }

    /**
     * Copie : JSON de l'export de l'application, un animal avec au moins une consultation.
     * Renvoie le nom de l'animal (liste des copies).
     */
    private static function validerCopie(string $copie): string
    {
        try {
            $valeur = json_decode($copie, true, 64, JSON_THROW_ON_ERROR);
        } catch (\JsonException) {
            throw ApiException::validation('La copie n\'est pas un JSON valide.', 'copy');
        }
        $animaux = is_array($valeur) ? ($valeur['animals'] ?? null) : null;
        if (!is_array($animaux) || !array_is_list($animaux) || count($animaux) !== 1 || !is_array($animaux[0])) {
            throw ApiException::validation('La copie doit contenir exactement un animal.', 'copy');
        }
        $animal = $animaux[0];
        $consultations = $animal['consultations'] ?? null;
        if (!is_string($animal['uuid'] ?? null) || !is_array($consultations) || !array_is_list($consultations) || $consultations === []) {
            throw ApiException::validation('La copie doit contenir l\'animal et au moins une consultation.', 'copy');
        }
        $nom = is_string($animal['name'] ?? null) ? trim($animal['name']) : '';
        return mb_substr($nom, 0, 200);
    }

    /**
     * @return array{submissionId: string, attempt: int, score: float, maxScore: float, detail: list<array<string, mixed>>, comment: string|null}
     */
    private static function validerResultat(mixed $r, int $i): array
    {
        $erreur = static fn (string $quoi): ApiException => ApiException::validation(sprintf('Note %d : %s.', $i, $quoi), 'results');
        if (!is_array($r) || array_is_list($r)) {
            throw $erreur('objet attendu');
        }
        $id = $r['submissionId'] ?? null;
        if (!is_string($id) || !Uuid::isValid($id)) {
            throw $erreur('submissionId invalide');
        }
        $tentative = $r['attempt'] ?? null;
        if (!is_int($tentative) || $tentative < 1) {
            throw $erreur('attempt invalide (remise notée)');
        }
        $nombre = static function (mixed $v) use ($erreur, $i): float {
            if ((!is_int($v) && !is_float($v)) || !is_finite((float) $v) || $v < 0 || $v > 100000) {
                throw $erreur('nombre invalide');
            }
            return (float) $v;
        };
        $detail = [];
        $brut = $r['detail'] ?? [];
        if (!is_array($brut) || !array_is_list($brut) || count($brut) > self::DETAIL_MAX) {
            throw $erreur('détail invalide');
        }
        foreach ($brut as $d) {
            if (!is_array($d) || !is_string($d['label'] ?? null) || mb_strlen($d['label']) > self::LIBELLE_MAX) {
                throw $erreur('critère invalide');
            }
            $detail[] = [
                'label' => trim($d['label']),
                'points' => $nombre($d['points'] ?? null),
                'maxPoints' => $nombre($d['maxPoints'] ?? null),
                'ok' => (bool) ($d['ok'] ?? false),
            ];
        }
        $commentaire = $r['comment'] ?? null;
        if ($commentaire !== null && (!is_string($commentaire) || mb_strlen($commentaire) > self::COMMENTAIRE_MAX)) {
            throw $erreur('commentaire invalide');
        }
        return [
            'submissionId' => $id,
            'attempt' => $tentative,
            'score' => $nombre($r['score'] ?? null),
            'maxScore' => $nombre($r['maxScore'] ?? null),
            'detail' => $detail,
            'comment' => $commentaire === null || trim($commentaire) === '' ? null : trim($commentaire),
        ];
    }

    /**
     * @param array<string, mixed> $l
     * @param list<string> $groupes groupes auxquels l'examen est réservé
     * @return array<string, mixed>
     */
    private function versTableau(array $l, array $groupes): array
    {
        return [
            'id' => (string) $l['id'],
            'workspaceId' => (string) $l['workspace_id'],
            'examCode' => (string) $l['exam_code'],
            'exerciseCode' => (string) $l['exercise_code'],
            'title' => (string) $l['title'],
            'instructions' => (string) $l['instructions'],
            'opensAt' => Dates::dbToIso((string) $l['opens_at']),
            'closesAt' => Dates::dbToIso((string) $l['closes_at']),
            'status' => (string) $l['status'],
            'open' => $this->accepteRemise($l),
            'gradesPublished' => $l['grades_published_at'] !== null,
            'gradesPublishedAt' => Dates::dbToIso($l['grades_published_at'] === null ? null : (string) $l['grades_published_at']),
            'submissions' => (int) ($l['nb_copies'] ?? 0),
            'results' => (int) ($l['nb_notes'] ?? 0),
            // Réservé sans groupe : ses groupes ont été supprimés, plus aucun étudiant ne le découvre.
            'groupRestricted' => (int) $l['group_restricted'] === 1,
            'groupIds' => $groupes,
            'rowVersion' => (int) $l['row_version'],
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'updatedAt' => Dates::dbToIso((string) $l['updated_at']),
        ];
    }

    private static function introuvable(): ApiException
    {
        return ApiException::notFound('exam_not_found', 'Examen introuvable.');
    }
}
