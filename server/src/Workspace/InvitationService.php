<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use DateTimeImmutable;
use VetNutri\Auth\Base32;
use VetNutri\Db\Database;
use VetNutri\Exam\SchoolStudents;
use VetNutri\Exam\StudentGroups;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Clés d'invitation d'un cabinet ou d'une école.
 *
 * La clé brute (160 bits, base32 par groupes : « VN-XXXX-XXXX-… ») n'est
 * renvoyée qu'à la création ; la base n'en garde que l'empreinte SHA-256 de
 * la forme normalisée. Une clé expirée, révoquée ou épuisée est refusée avec
 * le même message, sans dire laquelle de ces raisons s'applique.
 *
 * L'appelant vérifie AVANT que le créateur est responsable de l'espace
 * (Access::require(..., Role::MANAGERS)).
 */
final class InvitationService
{
    public const MAX_USES_LIMIT = 10000;
    private const PREFIXE = 'VN';

    /** Une ligne par clé, ou par lot (à compléter par GROUP BY COALESCE(batch_id, id)). */
    private const LISTE = 'SELECT COALESCE(batch_id, id) AS id, MIN(workspace_id) AS workspace_id, MIN(role) AS role,
            MAX(expires_at) AS expires_at, SUM(max_uses) AS max_uses, SUM(uses) AS uses,
            CASE WHEN SUM(revoked_at IS NULL) = 0 THEN MAX(revoked_at) END AS revoked_at,
            MIN(created_by) AS created_by, MIN(created_at) AS created_at, MAX(batch_id IS NOT NULL) AS batch
        FROM invitation_keys';

    public function __construct(
        private readonly Database $db,
        private readonly WorkspaceService $workspaces,
        private readonly Clock $clock,
        private readonly WorkspaceLog $log,
        private readonly ?SchoolStudents $students = null,
        private readonly ?StudentGroups $groups = null,
    ) {
    }

    /**
     * Crée une clé. Renvoie ['invitation' => (forme API), 'key' => clé brute].
     *
     * @return array{invitation: array<string, mixed>, key: string}
     */
    public function create(string $workspaceId, string $createurId, string $role, DateTimeImmutable $expiresAt, int $maxUses, bool $parCourriel = false, ?string $groupe = null): array
    {
        if (!in_array($role, Role::INVITATION_ROLES, true)) {
            throw ApiException::validation('Rôle inconnu.', 'role');
        }
        if ($maxUses < 1 || $maxUses > self::MAX_USES_LIMIT) {
            throw ApiException::validation(sprintf('Nombre d\'utilisations entre 1 et %d.', self::MAX_USES_LIMIT), 'maxUses');
        }
        $maintenant = $this->clock->now();
        $this->checkExpiry($expiresAt);
        $espace = $this->workspaces->get($workspaceId);
        if (!in_array($espace['type'], WorkspaceType::SHARED, true)) {
            throw ApiException::forbidden('personal_workspace', 'L\'espace personnel ne se partage pas.');
        }
        if ($role === Role::STUDENT && $espace['type'] !== WorkspaceType::ECOLE) {
            throw ApiException::validation('Le rôle « etudiant » est réservé aux écoles.', 'role');
        }

        // Groupe : seulement pour une clé d'étudiant.
        $groupe = $role === Role::STUDENT ? $this->groups?->check($workspaceId, $groupe) : null;

        $cle = self::genererCle();
        $id = Uuid::v4();
        $this->db->transaction(function () use ($id, $workspaceId, $cle, $role, $expiresAt, $maxUses, $createurId, $maintenant, $parCourriel, $groupe): void {
            $this->db->insert('invitation_keys', [
                'id' => $id,
                'workspace_id' => $workspaceId,
                'key_hash' => self::hash($cle),
                'role' => $role,
                'expires_at' => Dates::toDb($expiresAt),
                'max_uses' => $maxUses,
                'uses' => 0,
                'revoked_at' => null,
                'created_by' => $createurId,
                'created_at' => Dates::toDb($maintenant),
                'group_id' => $groupe,
            ]);
            $this->log->record($workspaceId, $createurId, 'key_create', null,
                ['role' => $role, 'maxUses' => $maxUses] + ($parCourriel ? ['byEmail' => true] : []));
        });
        return ['invitation' => $this->getForWorkspace($workspaceId, $id), 'key' => $cle];
    }

    /**
     * Clé personnelle d'un étudiant, dans le lot $lot d'une promotion (école ; l'appelant l'a
     * vérifié). Rien au journal ici : l'envoi entier y tient en une ligne (logBatch).
     *
     * @return array{id: string, key: string}
     */
    public function createInBatch(string $workspaceId, string $createurId, string $lot, DateTimeImmutable $expiresAt, ?string $groupe = null): array
    {
        $cle = self::genererCle();
        $id = Uuid::v4();
        $this->db->insert('invitation_keys', [
            'id' => $id,
            'workspace_id' => $workspaceId,
            'key_hash' => self::hash($cle),
            'role' => Role::STUDENT,
            'expires_at' => Dates::toDb($expiresAt),
            'max_uses' => 1,
            'uses' => 0,
            'revoked_at' => null,
            'created_by' => $createurId,
            'created_at' => Dates::toDb($this->clock->now()),
            'batch_id' => $lot,
            'group_id' => $groupe,
        ]);
        return ['id' => $id, 'key' => $cle];
    }

    /** Retire une clé que personne n'a reçue (courriel non parti). */
    public function discardUnsent(string $invitationId): void
    {
        $this->db->execute('DELETE FROM invitation_keys WHERE id = ? AND uses = 0 AND batch_id IS NOT NULL', [$invitationId]);
    }

    public function logBatch(string $workspaceId, string $createurId, int $nombre): void
    {
        $this->log->record($workspaceId, $createurId, 'class_invite', null, ['role' => Role::STUDENT, 'count' => $nombre]);
    }

    /** Expiration d'un lot encore ouvert de cet espace ; 404 sinon. */
    public function batchExpiry(string $workspaceId, string $lot): DateTimeImmutable
    {
        $expiration = $this->db->fetchValue(
            'SELECT MAX(expires_at) FROM invitation_keys WHERE workspace_id = ? AND batch_id = ? AND revoked_at IS NULL AND expires_at > ?',
            [$workspaceId, $lot, Dates::toDb($this->clock->now())]
        ) ?? throw ApiException::notFound('invitation_not_found', 'Envoi introuvable.');
        return Dates::fromDb((string) $expiration);
    }

    /** Durée de validité d'une clé : dans le futur, un an au plus. */
    public function checkExpiry(DateTimeImmutable $expiresAt): void
    {
        $maintenant = $this->clock->now();
        if ($expiresAt <= $maintenant) {
            throw ApiException::validation('La date d\'expiration doit être dans le futur.', 'expiresAt');
        }
        if ($expiresAt > $maintenant->modify('+1 year')) {
            throw ApiException::validation('Une clé d\'invitation expire au plus tard dans un an.', 'expiresAt');
        }
    }

    /**
     * Clé valide (non expirée, non révoquée, non épuisée) ou null.
     *
     * @return array{id: string, workspaceId: string, role: string}|null
     */
    public function findValid(string $cleBrute): ?array
    {
        $normalisee = self::normaliser($cleBrute);
        if ($normalisee === null) {
            return null;
        }
        $ligne = $this->db->fetchOne(
            'SELECT id, workspace_id, role FROM invitation_keys
             WHERE key_hash = ? AND revoked_at IS NULL AND expires_at > ? AND uses < max_uses',
            [hash('sha256', $normalisee), Dates::toDb($this->clock->now())]
        );
        return $ligne === null ? null : [
            'id' => (string) $ligne['id'],
            'workspaceId' => (string) $ligne['workspace_id'],
            'role' => (string) $ligne['role'],
        ];
    }

    /**
     * Un compte actif existant utilise une clé : il rejoint l'espace.
     * 422 invalid_invitation si la clé n'est pas valide ; 409 already_member
     * s'il est déjà membre (la clé n'est alors pas décomptée).
     */
    public function redeem(string $cleBrute, string $userId): Membership
    {
        $valide = $this->findValid($cleBrute) ?? throw self::invalide();
        return $this->redeemById($valide['id'], $userId);
    }

    /**
     * Utilise une clé connue par son identifiant (inscription : la clé fournie
     * a été notée sur le compte, elle est consommée à la confirmation de
     * l'adresse). Revérifie la validité sous verrou.
     */
    public function redeemById(string $invitationId, string $userId): Membership
    {
        return $this->db->transaction(function () use ($invitationId, $userId): Membership {
            $ligne = $this->db->fetchOne(
                'SELECT id, workspace_id, role, group_id, expires_at, max_uses, uses, revoked_at
                 FROM invitation_keys WHERE id = ? FOR UPDATE',
                [$invitationId]
            );
            if ($ligne === null || !$this->estValide($ligne)) {
                throw self::invalide();
            }
            // Clé « etudiant » : inscription dans l'école, jamais une appartenance à l'espace.
            $appartenance = (string) $ligne['role'] === Role::STUDENT
                ? ($this->students ?? throw new \LogicException('Inscription des étudiants non configurée.'))
                    ->enroll((string) $ligne['workspace_id'], $userId, $invitationId, $ligne['group_id'] === null ? null : (string) $ligne['group_id'])
                : $this->workspaces->addMember((string) $ligne['workspace_id'], $userId, (string) $ligne['role']);
            // Une clé sert une fois par compte : un membre retiré de l'espace ne revient
            // pas avec la clé qui l'y avait fait entrer (refus net, et non une erreur 500 ;
            // la transaction annule l'ajout ci-dessus). Déjà membre : already_member, plus haut.
            if ($this->db->fetchValue('SELECT 1 FROM invitation_key_uses WHERE invitation_id = ? AND user_id = ?', [$invitationId, $userId]) !== null) {
                throw self::invalide();
            }
            $this->db->execute('UPDATE invitation_keys SET uses = uses + 1 WHERE id = ?', [$invitationId]);
            $this->db->insert('invitation_key_uses', [
                'invitation_id' => $invitationId,
                'user_id' => $userId,
                'used_at' => Dates::toDb($this->clock->now()),
            ]);
            return $appartenance;
        });
    }

    /**
     * Vrai si la clé d'identifiant donné est encore utilisable. Avec
     * $verrouiller (dans une transaction), la ligne reste verrouillée jusqu'à
     * la fin : la décision ne peut pas être contredite par une autre requête.
     */
    public function isValidId(string $invitationId, bool $verrouiller = false): bool
    {
        $ligne = $this->db->fetchOne(
            'SELECT expires_at, max_uses, uses, revoked_at FROM invitation_keys WHERE id = ?'
                . ($verrouiller ? ' FOR UPDATE' : ''),
            [$invitationId]
        );
        return $ligne !== null && $this->estValide($ligne);
    }

    /**
     * Révoque une clé de l'espace, ou toutes celles d'un lot (404 si l'identifiant n'est pas de cet
     * espace).
     */
    public function revoke(string $workspaceId, string $invitationId, ?string $acteurId = null, bool $parLeSite = false): void
    {
        $this->db->transaction(function () use ($workspaceId, $invitationId, $acteurId, $parLeSite): void {
            $ligne = $this->db->fetchOne(
                'SELECT MIN(role) AS role, SUM(revoked_at IS NULL) AS ouvertes, MAX(batch_id IS NOT NULL) AS lot
                 FROM invitation_keys WHERE (id = ? OR batch_id = ?) AND workspace_id = ? HAVING COUNT(*) > 0 FOR UPDATE',
                [$invitationId, $invitationId, $workspaceId]
            ) ?? throw ApiException::notFound('invitation_not_found', 'Clé d\'invitation introuvable.');
            if ((int) $ligne['ouvertes'] === 0) {
                return; // déjà révoquée : la première date reste
            }
            $this->db->execute(
                'UPDATE invitation_keys SET revoked_at = ? WHERE (id = ? OR batch_id = ?) AND workspace_id = ? AND revoked_at IS NULL',
                [Dates::toDb($this->clock->now()), $invitationId, $invitationId, $workspaceId]
            );
            $this->log->record($workspaceId, $acteurId, (int) $ligne['lot'] === 1 ? 'class_revoke' : 'key_revoke', null,
                ['role' => (string) $ligne['role']] + ($parLeSite ? ['bySite' => true] : []));
        });
    }

    /** Révoque une clé de n'importe quelle organisation (administration du site) ; rend son espace. */
    public function revokeBySite(string $invitationId, string $adminId): string
    {
        $espace = $this->db->fetchValue('SELECT workspace_id FROM invitation_keys WHERE id = ? OR batch_id = ? LIMIT 1', [$invitationId, $invitationId])
            ?? throw ApiException::notFound('invitation_not_found', 'Clé d\'invitation introuvable.');
        $this->revoke((string) $espace, $invitationId, $adminId, true);
        return (string) $espace;
    }

    /**
     * Clés d'un espace (sans la clé brute, jamais conservée). Les clés d'une promotion font une
     * seule entrée, d'identifiant le lot : utilisations faites et possibles additionnées.
     *
     * @return list<array<string, mixed>>
     */
    public function listForWorkspace(string $workspaceId): array
    {
        $lignes = $this->db->fetchAll(
            self::LISTE . ' WHERE workspace_id = ? GROUP BY COALESCE(batch_id, id) ORDER BY created_at DESC, id',
            [$workspaceId]
        );
        return array_map(fn (array $l): array => $this->versTableau($l), $lignes);
    }

    /** @return array<string, mixed> */
    public function getForWorkspace(string $workspaceId, string $invitationId): array
    {
        $ligne = $this->db->fetchOne(
            'SELECT * FROM invitation_keys WHERE id = ? AND workspace_id = ?',
            [$invitationId, $workspaceId]
        ) ?? throw ApiException::notFound('invitation_not_found', 'Clé d\'invitation introuvable.');
        return $this->versTableau($ligne);
    }

    /**
     * Toutes les clés, avec leurs utilisations (administration).
     *
     * @return list<array<string, mixed>>
     */
    public function listAll(int $limite = 200, int $decalage = 0): array
    {
        $lignes = $this->db->fetchAll(
            self::LISTE . ' GROUP BY COALESCE(batch_id, id) ORDER BY created_at DESC, id LIMIT ? OFFSET ?',
            [max(1, min($limite, 1000)), max(0, $decalage)]
        );
        if ($lignes === []) {
            return [];
        }
        $ids = array_column($lignes, 'id');
        $usages = $this->db->fetchAll(
            'SELECT COALESCE(k.batch_id, k.id) AS invitation_id, u.user_id, u.used_at
             FROM invitation_key_uses u JOIN invitation_keys k ON k.id = u.invitation_id
             WHERE COALESCE(k.batch_id, k.id) IN ('
                . implode(',', array_fill(0, count($ids), '?')) . ') ORDER BY u.used_at',
            $ids
        );
        $parCle = [];
        foreach ($usages as $u) {
            $parCle[(string) $u['invitation_id']][] = [
                'userId' => (string) $u['user_id'],
                'usedAt' => Dates::dbToIso((string) $u['used_at']),
            ];
        }
        return array_map(
            fn (array $l): array => $this->versTableau($l) + ['usedBy' => $parCle[(string) $l['id']] ?? []],
            $lignes
        );
    }

    /** Empreinte stockée d'une clé brute (forme normalisée). */
    public static function hash(string $cleBrute): string
    {
        return hash('sha256', self::normaliser($cleBrute) ?? '');
    }

    /**
     * Forme canonique : majuscules, sans espaces ni tirets, sans le préfixe VN.
     * Null si la clé contient des caractères étrangers au base32.
     */
    public static function normaliser(string $cleBrute): ?string
    {
        $texte = strtoupper((string) preg_replace('/[\s-]/', '', $cleBrute));
        if (str_starts_with($texte, self::PREFIXE)) {
            $texte = substr($texte, strlen(self::PREFIXE));
        }
        return preg_match('/^[A-Z2-7]{32}$/', $texte) ? $texte : null;
    }

    private static function genererCle(): string
    {
        return self::PREFIXE . '-' . implode('-', str_split(Base32::encode(random_bytes(20)), 4));
    }

    /** @param array<string, mixed> $ligne */
    private function estValide(array $ligne): bool
    {
        return $ligne['revoked_at'] === null
            && Dates::fromDb((string) $ligne['expires_at']) > $this->clock->now()
            && (int) $ligne['uses'] < (int) $ligne['max_uses'];
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function versTableau(array $l): array
    {
        return [
            'id' => (string) $l['id'],
            'workspaceId' => (string) $l['workspace_id'],
            'role' => (string) $l['role'],
            'expiresAt' => Dates::dbToIso((string) $l['expires_at']),
            'maxUses' => (int) $l['max_uses'],
            'uses' => (int) $l['uses'],
            'revokedAt' => Dates::dbToIso($l['revoked_at'] === null ? null : (string) $l['revoked_at']),
            'createdBy' => $l['created_by'] === null ? null : (string) $l['created_by'],
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'valid' => $this->estValide($l),
            // Clés personnelles envoyées à une promotion.
            'batch' => (int) ($l['batch'] ?? 0) === 1,
        ];
    }

    private static function invalide(): ApiException
    {
        return new ApiException(422, 'invalid_invitation', 'Clé d\'invitation invalide ou expirée.');
    }
}
