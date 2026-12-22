<?php

declare(strict_types=1);

namespace VetNutri\Exam;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;
use VetNutri\Workspace\Membership;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceType;

/**
 * Étudiants inscrits dans une école (clé d'invitation de rôle « etudiant »).
 *
 * Une inscription n'est PAS une appartenance à l'espace : l'étudiant n'est pas dans
 * workspace_members, Access::require le refuse (404) sur toutes les routes de l'espace
 * (synchronisation, membres, examens côté enseignant…). Il ne voit que les examens publiés de
 * l'école, sa copie et sa note publiée (routes /student/…).
 *
 * Identité (nom affiché, courriel, numéro d'étudiant) chiffrée avec la clé de l'école : elle
 * est recopiée du compte à l'inscription et rafraîchie à chaque remise.
 */
final class SchoolStudents
{
    public const NUMERO_MAX = 64;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Inscrit un compte actif dans l'école (appelé sous la transaction de la clé). 409
     * already_enrolled s'il y est déjà (la clé n'est alors pas décomptée : l'appelant annule).
     * $groupId : groupe de l'école que la clé donne aussi.
     */
    public function enroll(string $workspaceId, string $userId, ?string $invitationId, ?string $groupId = null): Membership
    {
        return $this->db->transaction(function () use ($workspaceId, $userId, $invitationId, $groupId): Membership {
            $type = $this->db->fetchValue('SELECT type FROM workspaces WHERE id = ? FOR UPDATE', [$workspaceId]);
            if ($type !== WorkspaceType::ECOLE) {
                throw ApiException::forbidden('not_a_school', 'Seule une école inscrit des étudiants.');
            }
            if ($this->db->fetchValue('SELECT status FROM users WHERE id = ?', [$userId]) !== 'active') {
                throw ApiException::forbidden('account_not_active', 'Le compte n\'est pas actif.');
            }
            if ($this->isEnrolled($workspaceId, $userId)) {
                throw ApiException::conflict('already_enrolled', 'Ce compte est déjà inscrit dans cette école.');
            }
            [$nom, $courriel] = $this->identiteCompte($userId);
            $maintenant = Dates::toDb($this->clock->now());
            $ligne = self::idLigne($workspaceId, $userId);
            $this->db->insert('school_students', [
                'workspace_id' => $workspaceId,
                'user_id' => $userId,
                'display_name_enc' => $this->cipher->encrypt($workspaceId, 'school_students', 'display_name_enc', $ligne, $nom),
                'email_enc' => $this->cipher->encrypt($workspaceId, 'school_students', 'email_enc', $ligne, $courriel),
                'student_number_enc' => null,
                'invitation_id' => $invitationId,
                'created_at' => $maintenant,
                'updated_at' => $maintenant,
            ]);
            if ($groupId !== null) {
                $this->db->insert('student_group_members', ['group_id' => $groupId, 'workspace_id' => $workspaceId, 'user_id' => $userId]);
            }
            return new Membership($workspaceId, WorkspaceType::ECOLE, $userId, Role::STUDENT);
        });
    }

    public function isEnrolled(string $workspaceId, string $userId): bool
    {
        if (!Uuid::isValid($workspaceId) || !Uuid::isValid($userId)) {
            return false;
        }
        return $this->db->fetchValue(
            'SELECT 1 FROM school_students WHERE workspace_id = ? AND user_id = ?',
            [$workspaceId, $userId]
        ) !== null;
    }

    /** 404 (comme un espace inconnu) si le compte n'est pas inscrit dans l'école. */
    public function requireEnrolled(string $workspaceId, string $userId): void
    {
        if (!$this->isEnrolled($workspaceId, $userId)) {
            throw ApiException::notFound('school_not_found', 'École introuvable.');
        }
    }

    /**
     * Écoles où le compte est inscrit (vue de l'étudiant : nom de l'école, son numéro).
     *
     * @return list<array{workspaceId: string, name: string, studentNumber: string|null, enrolledAt: string|null, closingAt: string|null}>
     */
    public function schoolsOf(string $userId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT s.workspace_id, s.student_number_enc, s.created_at, w.name_enc, w.closing_at
             FROM school_students s JOIN workspaces w ON w.id = s.workspace_id
             WHERE s.user_id = ? ORDER BY s.created_at, s.workspace_id',
            [$userId]
        );
        return array_map(function (array $l) use ($userId): array {
            $ecole = (string) $l['workspace_id'];
            return [
                'workspaceId' => $ecole,
                'name' => $this->cipher->decrypt($ecole, 'workspaces', 'name_enc', $ecole, (string) $l['name_enc']),
                'studentNumber' => $this->cipher->decryptNullable($ecole, 'school_students', 'student_number_enc',
                    self::idLigne($ecole, $userId), $l['student_number_enc'] === null ? null : (string) $l['student_number_enc']),
                'enrolledAt' => Dates::dbToIso((string) $l['created_at']),
                // École fermée à cette date : copies et notes effacées avec elle.
                'closingAt' => Dates::dbToIso($l['closing_at'] === null ? null : (string) $l['closing_at']),
            ];
        }, $lignes);
    }

    /**
     * Étudiants d'une école (vue de l'enseignant), identités déchiffrées.
     *
     * @return list<array{userId: string, displayName: string, email: string, studentNumber: string|null, enrolledAt: string|null}>
     */
    public function studentsOf(string $workspaceId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT * FROM school_students WHERE workspace_id = ? ORDER BY created_at, user_id',
            [$workspaceId]
        );
        $liste = array_map(fn (array $l): array => $this->identite($l) + [
            'enrolledAt' => Dates::dbToIso((string) $l['created_at']),
        ], $lignes);
        usort($liste, static fn (array $a, array $b): int => strcasecmp($a['displayName'], $b['displayName']));
        return $liste;
    }

    /**
     * Identité d'un étudiant dans l'école (null s'il n'est pas inscrit).
     *
     * @return array{userId: string, displayName: string, email: string, studentNumber: string|null}|null
     */
    public function identity(string $workspaceId, string $userId): ?array
    {
        $ligne = $this->db->fetchOne(
            'SELECT * FROM school_students WHERE workspace_id = ? AND user_id = ?',
            [$workspaceId, $userId]
        );
        return $ligne === null ? null : $this->identite($ligne);
    }

    /**
     * Met à jour l'identité recopiée du compte (nom, courriel) et, si donné, le numéro
     * d'étudiant (chaîne vide : effacé).
     */
    public function refresh(string $workspaceId, string $userId, ?string $numero = null): void
    {
        $this->requireEnrolled($workspaceId, $userId);
        [$nom, $courriel] = $this->identiteCompte($userId);
        $ligne = self::idLigne($workspaceId, $userId);
        $champs = ['display_name_enc = ?', 'email_enc = ?', 'updated_at = ?'];
        $valeurs = [
            $this->cipher->encrypt($workspaceId, 'school_students', 'display_name_enc', $ligne, $nom),
            $this->cipher->encrypt($workspaceId, 'school_students', 'email_enc', $ligne, $courriel),
            Dates::toDb($this->clock->now()),
        ];
        if ($numero !== null) {
            $numero = self::validerNumero($numero);
            $champs[] = 'student_number_enc = ?';
            $valeurs[] = $numero === '' ? null
                : $this->cipher->encrypt($workspaceId, 'school_students', 'student_number_enc', $ligne, $numero);
        }
        $valeurs[] = $workspaceId;
        $valeurs[] = $userId;
        $this->db->execute(
            'UPDATE school_students SET ' . implode(', ', $champs) . ' WHERE workspace_id = ? AND user_id = ?',
            $valeurs
        );
    }

    /**
     * Retire l'inscription (départ de l'étudiant ou retrait par un responsable). Ses copies
     * déjà rendues restent à l'école (elles appartiennent à l'examen), avec l'identité figée
     * à chaque remise (exam_submissions.student_*_enc) : l'enseignant sait toujours qui les a rendues.
     */
    public function remove(string $workspaceId, string $userId): void
    {
        $n = $this->db->execute('DELETE FROM school_students WHERE workspace_id = ? AND user_id = ?', [$workspaceId, $userId]);
        if ($n === 0) {
            throw ApiException::notFound('student_not_found', 'Cet étudiant n\'est pas inscrit dans cette école.');
        }
    }

    /**
     * Désinscrit une promotion : mêmes effets que remove() pour chaque compte (un compte qui
     * n'est plus inscrit est ignoré).
     *
     * @param mixed $comptes liste d'identifiants reçue
     * @return int inscriptions retirées
     */
    public function removeMany(string $workspaceId, mixed $comptes): int
    {
        $n = 0;
        foreach (array_chunk(StudentGroups::identifiants($comptes, 'userIds'), 500) as $lot) {
            $n += $this->db->execute(
                'DELETE FROM school_students WHERE workspace_id = ? AND user_id IN (' . StudentGroups::marques($lot) . ')',
                [$workspaceId, ...$lot]
            );
        }
        return $n;
    }

    public static function validerNumero(string $numero): string
    {
        $numero = trim($numero);
        // Lettres, chiffres et séparateurs simples, en commençant par une lettre ou un chiffre :
        // le numéro part dans le CSV des notes, qu'un tableur ne doit pas lire comme une formule
        // (=, +, -, @ en tête de cellule).
        if (mb_strlen($numero) > self::NUMERO_MAX
            || ($numero !== '' && preg_match('/^[\p{L}\p{N}][\p{L}\p{N} ._\/-]*$/u', $numero) !== 1)) {
            throw ApiException::validation(
                'Numéro d\'étudiant invalide (64 caractères au plus : lettres, chiffres, espace, point, tiret, barre oblique).',
                'studentNumber'
            );
        }
        return $numero;
    }

    /** Donnée associée du chiffrement : une valeur ne se déchiffre que sur sa ligne. */
    public static function idLigne(string $workspaceId, string $userId): string
    {
        return $workspaceId . '/' . $userId;
    }

    /**
     * @param array<string, mixed> $l
     * @return array{userId: string, displayName: string, email: string, studentNumber: string|null}
     */
    private function identite(array $l): array
    {
        $ecole = (string) $l['workspace_id'];
        $utilisateur = (string) $l['user_id'];
        $ligne = self::idLigne($ecole, $utilisateur);
        return [
            'userId' => $utilisateur,
            'displayName' => $this->cipher->decrypt($ecole, 'school_students', 'display_name_enc', $ligne, (string) $l['display_name_enc']),
            'email' => $this->cipher->decrypt($ecole, 'school_students', 'email_enc', $ligne, (string) $l['email_enc']),
            'studentNumber' => $this->cipher->decryptNullable($ecole, 'school_students', 'student_number_enc', $ligne,
                $l['student_number_enc'] === null ? null : (string) $l['student_number_enc']),
        ];
    }

    /** @return array{0: string, 1: string} nom affiché et courriel du compte (déchiffrés) */
    private function identiteCompte(string $userId): array
    {
        $ligne = $this->db->fetchOne('SELECT email_enc, display_name_enc FROM users WHERE id = ?', [$userId])
            ?? throw ApiException::notFound('user_not_found', 'Compte introuvable.');
        return [
            $this->cipher->decrypt(null, 'users', 'display_name_enc', $userId, (string) $ligne['display_name_enc']),
            $this->cipher->decrypt(null, 'users', 'email_enc', $userId, (string) $ligne['email_enc']),
        ];
    }
}
