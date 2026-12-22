<?php

declare(strict_types=1);

namespace VetNutri\Exam;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;
use VetNutri\Workspace\WorkspaceType;

/**
 * Groupes d'étudiants d'une école (année, TD…) : un examen peut leur être réservé, une clé
 * d'étudiant peut y inscrire. Un groupe ne donne aucun droit sur l'espace.
 *
 * L'appelant a vérifié l'appartenance et le rôle (Access::require).
 */
final class StudentGroups
{
    /** Groupes par école. */
    public const MAX = 100;
    /** Étudiants ajoutés ou retirés par appel. */
    public const LOT_MAX = 2000;
    private const NOM_MAX = 100;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Groupes de l'école, par nom, avec leur effectif et le nombre d'examens réservés.
     *
     * @return list<array{id: string, name: string, students: int, exams: int}>
     */
    public function list(string $workspaceId): array
    {
        $liste = array_map(fn (array $l): array => [
            'id' => (string) $l['id'],
            'name' => $this->nom($workspaceId, $l),
            'students' => (int) $l['students'],
            'exams' => (int) $l['exams'],
        ], $this->db->fetchAll(
            'SELECT g.id, g.name_enc,
                    (SELECT COUNT(*) FROM student_group_members m WHERE m.group_id = g.id) AS students,
                    (SELECT COUNT(*) FROM exam_groups e WHERE e.group_id = g.id) AS exams
             FROM student_groups g WHERE g.workspace_id = ?',
            [$workspaceId]
        ));
        usort($liste, static fn (array $a, array $b): int => strnatcasecmp($a['name'], $b['name']));
        return $liste;
    }

    /** @return array{id: string, name: string, students: int, exams: int} */
    public function create(string $workspaceId, string $nom): array
    {
        $id = Uuid::v4();
        $this->db->transaction(function () use ($workspaceId, $nom, $id): void {
            $type = $this->db->fetchValue('SELECT type FROM workspaces WHERE id = ? FOR UPDATE', [$workspaceId]);
            if ($type !== WorkspaceType::ECOLE) {
                throw ApiException::forbidden('not_a_school', 'Seule une école a des groupes d\'étudiants.');
            }
            $nom = $this->nomLibre($workspaceId, $nom, null);
            if ((int) $this->db->fetchValue('SELECT COUNT(*) FROM student_groups WHERE workspace_id = ?', [$workspaceId]) >= self::MAX) {
                throw ApiException::conflict('too_many_groups', sprintf('Une école a au plus %d groupes.', self::MAX));
            }
            $this->db->insert('student_groups', [
                'id' => $id,
                'workspace_id' => $workspaceId,
                'name_enc' => $this->cipher->encrypt($workspaceId, 'student_groups', 'name_enc', $id, $nom),
                'created_at' => Dates::toDb($this->clock->now()),
            ]);
        });
        return $this->get($workspaceId, $id);
    }

    /** @return array{id: string, name: string, students: int, exams: int} */
    public function rename(string $workspaceId, string $groupId, string $nom): array
    {
        $this->db->transaction(function () use ($workspaceId, $groupId, $nom): void {
            $this->verrouiller($workspaceId, $groupId);
            $nom = $this->nomLibre($workspaceId, $nom, $groupId);
            $this->db->execute(
                'UPDATE student_groups SET name_enc = ? WHERE id = ?',
                [$this->cipher->encrypt($workspaceId, 'student_groups', 'name_enc', $groupId, $nom), $groupId]
            );
        });
        return $this->get($workspaceId, $groupId);
    }

    /**
     * Supprime un groupe ; ses étudiants restent inscrits. Refusé tant qu'un examen qui n'est pas
     * fini lui est réservé : ses étudiants ne le verraient plus.
     */
    public function delete(string $workspaceId, string $groupId): void
    {
        $this->db->transaction(function () use ($workspaceId, $groupId): void {
            $this->verrouiller($workspaceId, $groupId);
            $enCours = $this->db->fetchValue(
                "SELECT 1 FROM exam_groups eg JOIN exams e ON e.id = eg.exam_id
                 WHERE eg.group_id = ? AND e.status <> 'clos' AND e.closes_at > ? LIMIT 1",
                [$groupId, Dates::toDb($this->clock->now())]
            );
            if ($enCours !== null) {
                throw ApiException::conflict('student_group_in_use',
                    'Un examen en préparation ou en cours est réservé à ce groupe : modifiez-le ou clôturez-le d\'abord.');
            }
            $this->db->execute('DELETE FROM student_groups WHERE id = ?', [$groupId]);
        });
    }

    /**
     * Ajoute et retire des étudiants inscrits (un compte qui ne l'est pas est ignoré).
     *
     * @return array{id: string, name: string, students: int, exams: int}
     */
    public function change(string $workspaceId, string $groupId, mixed $ajouts, mixed $retraits): array
    {
        $ajouts = self::identifiants($ajouts ?? [], 'add');
        $retraits = self::identifiants($retraits ?? [], 'remove');
        $this->db->transaction(function () use ($workspaceId, $groupId, $ajouts, $retraits): void {
            $this->verrouiller($workspaceId, $groupId);
            foreach (array_chunk($ajouts, 500) as $lot) {
                $this->db->execute(
                    'INSERT IGNORE INTO student_group_members (group_id, workspace_id, user_id)
                     SELECT ?, workspace_id, user_id FROM school_students WHERE workspace_id = ? AND user_id IN (' . self::marques($lot) . ')',
                    [$groupId, $workspaceId, ...$lot]
                );
            }
            foreach (array_chunk($retraits, 500) as $lot) {
                $this->db->execute(
                    'DELETE FROM student_group_members WHERE group_id = ? AND user_id IN (' . self::marques($lot) . ')',
                    [$groupId, ...$lot]
                );
            }
        });
        return $this->get($workspaceId, $groupId);
    }

    /**
     * Groupes de chaque étudiant de l'école.
     *
     * @return array<string, list<string>> compte => identifiants de groupes
     */
    public function byStudent(string $workspaceId): array
    {
        $groupes = [];
        foreach ($this->db->fetchAll('SELECT user_id, group_id FROM student_group_members WHERE workspace_id = ? ORDER BY group_id', [$workspaceId]) as $l) {
            $groupes[(string) $l['user_id']][] = (string) $l['group_id'];
        }
        return $groupes;
    }

    /** 422 si l'identifiant n'est pas un groupe de cette école ; null reste null. */
    public function check(string $workspaceId, ?string $groupId): ?string
    {
        if ($groupId === null || $groupId === '') {
            return null;
        }
        return $this->checkAll($workspaceId, [$groupId])[0];
    }

    /**
     * @return list<string> identifiants, tous des groupes de cette école (sinon 422)
     */
    public function checkAll(string $workspaceId, mixed $ids): array
    {
        $ids = self::identifiants($ids, 'groupIds', self::MAX);
        if ($ids === []) {
            return [];
        }
        $connus = (int) $this->db->fetchValue(
            'SELECT COUNT(*) FROM student_groups WHERE workspace_id = ? AND id IN (' . self::marques($ids) . ')',
            [$workspaceId, ...$ids]
        );
        if ($connus !== count($ids)) {
            throw ApiException::validation('Groupe d\'étudiants inconnu : rechargez la page.', 'groupIds');
        }
        return $ids;
    }

    /** @return list<string> identifiants valides et distincts */
    public static function identifiants(mixed $ids, string $champ, int $max = self::LOT_MAX): array
    {
        if (!is_array($ids) || !array_is_list($ids) || count($ids) > $max) {
            throw ApiException::validation(sprintf('Le champ « %s » doit être une liste d\'identifiants (%d au plus).', $champ, $max), $champ);
        }
        foreach ($ids as $id) {
            if (!is_string($id) || !Uuid::isValid($id)) {
                throw ApiException::validation(sprintf('Identifiant invalide dans « %s ».', $champ), $champ);
            }
        }
        return array_values(array_unique($ids));
    }

    /** @param list<string> $valeurs */
    public static function marques(array $valeurs): string
    {
        return implode(', ', array_fill(0, count($valeurs), '?'));
    }

    /** @return array{id: string, name: string, students: int, exams: int} */
    private function get(string $workspaceId, string $groupId): array
    {
        foreach ($this->list($workspaceId) as $groupe) {
            if ($groupe['id'] === $groupId) {
                return $groupe;
            }
        }
        throw self::introuvable();
    }

    private function verrouiller(string $workspaceId, string $groupId): void
    {
        if (!Uuid::isValid($groupId)
            || $this->db->fetchValue('SELECT id FROM student_groups WHERE id = ? AND workspace_id = ? FOR UPDATE', [$groupId, $workspaceId]) === null) {
            throw self::introuvable();
        }
    }

    private function nomLibre(string $workspaceId, string $nom, ?string $sauf): string
    {
        $nom = trim($nom);
        if ($nom === '' || mb_strlen($nom) > self::NOM_MAX || preg_match('/[\x00-\x1F\x7F]/u', $nom)) {
            throw ApiException::validation(sprintf('Nom de groupe : 1 à %d caractères.', self::NOM_MAX), 'name');
        }
        // Noms chiffrés : comparés une fois relus (100 groupes au plus).
        foreach ($this->db->fetchAll('SELECT id, name_enc FROM student_groups WHERE workspace_id = ?', [$workspaceId]) as $l) {
            if ($l['id'] !== $sauf && mb_strtolower($this->nom($workspaceId, $l)) === mb_strtolower($nom)) {
                throw ApiException::conflict('student_group_exists', 'Un groupe porte déjà ce nom.');
            }
        }
        return $nom;
    }

    /** @param array<string, mixed> $l */
    private function nom(string $workspaceId, array $l): string
    {
        return $this->cipher->decrypt($workspaceId, 'student_groups', 'name_enc', (string) $l['id'], (string) $l['name_enc']);
    }

    private static function introuvable(): ApiException
    {
        return ApiException::notFound('student_group_not_found', 'Groupe d\'étudiants introuvable.');
    }
}
