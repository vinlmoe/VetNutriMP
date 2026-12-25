<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Admin\AdminLog;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;
use VetNutri\User\UserRepository;

/**
 * Demandes de création d'une organisation (cabinet / clinique ou école).
 *
 * Un compte dépose une demande ; un administrateur du site l'accepte (l'espace est créé par
 * WorkspaceService::create, le demandeur en devient responsable) ou la refuse avec un motif.
 * Le journal d'administration ne garde que des identifiants et des statuts (ni nom ni motif).
 */
final class WorkspaceRequests
{
    public const PENDING = 'pending';
    public const ACCEPTED = 'accepted';
    public const REFUSED = 'refused';
    public const CANCELLED = 'cancelled';
    public const STATUTS = [self::PENDING, self::ACCEPTED, self::REFUSED, self::CANCELLED];

    /** Demandes en attente qu'un compte peut avoir en même temps. */
    public const MAX_EN_ATTENTE = 5;
    private const NOM_MAX = 200;
    private const MESSAGE_MAX = 2000;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly WorkspaceService $workspaces,
        private readonly UserRepository $users,
        private readonly AdminLog $adminLog,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Dépose une demande (compte actif et validé par un administrateur).
     *
     * @return array<string, mixed>
     */
    public function create(string $userId, string $type, string $nom, ?string $message): array
    {
        if (!in_array($type, WorkspaceType::SHARED, true)) {
            throw ApiException::validation('Type d\'organisation invalide (clinique ou école).', 'type');
        }
        $nom = trim($nom);
        if ($nom === '') {
            throw ApiException::validation('Le nom de l\'organisation est obligatoire.', 'name');
        }
        if (mb_strlen($nom) > self::NOM_MAX) {
            throw ApiException::validation('Le nom de l\'organisation est trop long.', 'name');
        }
        $message = $message === null ? null : trim($message);
        if ($message === '') {
            $message = null;
        }
        if ($message !== null && mb_strlen($message) > self::MESSAGE_MAX) {
            throw ApiException::validation('Le message est trop long.', 'message');
        }
        return $this->db->transaction(function () use ($userId, $type, $nom, $message): array {
            // Verrou sur le compte : deux dépôts simultanés ne passent pas le plafond ensemble.
            $compte = $this->db->fetchOne('SELECT status, invited_only FROM users WHERE id = ? FOR UPDATE', [$userId]);
            if ($compte === null || $compte['status'] !== 'active') {
                throw ApiException::forbidden('account_not_active', 'Le compte n\'est pas actif.');
            }
            if ((int) $compte['invited_only'] === 1) {
                throw ApiException::forbidden(
                    'account_not_validated',
                    'La création d\'une organisation est réservée aux comptes validés par un administrateur.'
                );
            }
            $enAttente = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM workspace_requests WHERE user_id = ? AND status = 'pending'",
                [$userId]
            );
            if ($enAttente >= self::MAX_EN_ATTENTE) {
                throw ApiException::conflict(
                    'too_many_workspace_requests',
                    sprintf('Vous avez déjà %d demandes en attente.', self::MAX_EN_ATTENTE)
                );
            }
            $id = Uuid::v4();
            $maintenant = Dates::toDb($this->clock->now());
            $this->db->insert('workspace_requests', [
                'id' => $id,
                'user_id' => $userId,
                'type' => $type,
                'name_enc' => $this->cipher->encrypt(null, 'workspace_requests', 'name_enc', $id, $nom),
                'message_enc' => $this->cipher->encryptNullable(null, 'workspace_requests', 'message_enc', $id, $message),
                'status' => self::PENDING,
                'created_at' => $maintenant,
                'updated_at' => $maintenant,
            ]);
            return $this->lire($id);
        });
    }

    /**
     * Demandes d'un compte, les plus récentes d'abord.
     *
     * @return list<array<string, mixed>>
     */
    public function listForUser(string $userId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT * FROM workspace_requests WHERE user_id = ? ORDER BY created_at DESC, id LIMIT 100',
            [$userId]
        );
        return array_map(fn (array $l): array => $this->versTableau($l), $lignes);
    }

    /** Le demandeur retire sa demande tant qu'elle est en attente. */
    public function cancel(string $userId, string $id): void
    {
        $this->db->transaction(function () use ($userId, $id): void {
            $ligne = $this->verrouiller($id);
            if ($ligne['user_id'] !== $userId) {
                throw ApiException::notFound('workspace_request_not_found', 'Demande introuvable.');
            }
            $this->exigerEnAttente($ligne);
            $this->db->execute(
                'UPDATE workspace_requests SET status = ?, updated_at = ? WHERE id = ?',
                [self::CANCELLED, Dates::toDb($this->clock->now()), $id]
            );
        });
    }

    /**
     * Demandes d'un statut pour l'administration, les plus anciennes d'abord, avec le demandeur.
     *
     * @return list<array<string, mixed>>
     */
    public function listByStatus(string $statut, int $limite = 100, int $decalage = 0): array
    {
        if (!in_array($statut, self::STATUTS, true)) {
            throw ApiException::validation('Statut de demande inconnu.', 'status');
        }
        $lignes = $this->db->fetchAll(
            'SELECT * FROM workspace_requests WHERE status = ? ORDER BY created_at, id LIMIT '
            . max(1, min($limite, 500)) . ' OFFSET ' . max(0, $decalage),
            [$statut]
        );
        return array_map(function (array $l): array {
            $demandeur = $this->users->findById((string) $l['user_id']);
            return $this->versTableau($l) + [
                'requester' => $demandeur === null ? null : [
                    'id' => $demandeur->id,
                    'email' => $demandeur->email,
                    'displayName' => $demandeur->displayName,
                    'profession' => $demandeur->profession,
                ],
            ];
        }, $lignes);
    }

    /**
     * Accepte une demande en attente : crée l'espace, dont le demandeur devient responsable.
     *
     * @return array<string, mixed> la demande, avec workspaceId
     */
    public function accept(string $adminId, string $id): array
    {
        return $this->db->transaction(function () use ($adminId, $id): array {
            $ligne = $this->verrouiller($id);
            $this->exigerEnAttente($ligne);
            $nom = $this->cipher->decrypt(null, 'workspace_requests', 'name_enc', $id, (string) $ligne['name_enc']);
            $espace = $this->workspaces->create((string) $ligne['user_id'], (string) $ligne['type'], $nom);
            $maintenant = Dates::toDb($this->clock->now());
            $this->db->execute(
                'UPDATE workspace_requests SET status = ?, workspace_id = ?, decided_by = ?, decided_at = ?, updated_at = ? WHERE id = ?',
                [self::ACCEPTED, $espace['id'], $adminId, $maintenant, $maintenant, $id]
            );
            $this->adminLog->record($adminId, 'workspace_request_accept', 'workspace_request', $id, [
                'type' => (string) $ligne['type'],
                'workspaceId' => (string) $espace['id'],
            ]);
            return $this->lire($id);
        });
    }

    /**
     * Refuse une demande en attente, avec un motif transmis au demandeur.
     *
     * @return array<string, mixed>
     */
    public function refuse(string $adminId, string $id, string $motif): array
    {
        $motif = trim($motif);
        if ($motif === '') {
            throw ApiException::validation('Le motif du refus est obligatoire.', 'reason');
        }
        return $this->db->transaction(function () use ($adminId, $id, $motif): array {
            $ligne = $this->verrouiller($id);
            $this->exigerEnAttente($ligne);
            $maintenant = Dates::toDb($this->clock->now());
            $this->db->execute(
                'UPDATE workspace_requests SET status = ?, reason_enc = ?, decided_by = ?, decided_at = ?, updated_at = ? WHERE id = ?',
                [
                    self::REFUSED,
                    $this->cipher->encrypt(null, 'workspace_requests', 'reason_enc', $id, $motif),
                    $adminId, $maintenant, $maintenant, $id,
                ]
            );
            // Le motif (texte libre) n'est pas journalisé.
            $this->adminLog->record($adminId, 'workspace_request_refuse', 'workspace_request', $id, [
                'type' => (string) $ligne['type'],
            ]);
            return $this->lire($id);
        });
    }

    /** @return array<string, mixed> */
    private function lire(string $id): array
    {
        $ligne = $this->db->fetchOne('SELECT * FROM workspace_requests WHERE id = ?', [$id])
            ?? throw ApiException::notFound('workspace_request_not_found', 'Demande introuvable.');
        return $this->versTableau($ligne);
    }

    /** @return array<string, mixed> */
    private function verrouiller(string $id): array
    {
        if (!Uuid::isValid($id)) {
            throw ApiException::notFound('workspace_request_not_found', 'Demande introuvable.');
        }
        return $this->db->fetchOne('SELECT * FROM workspace_requests WHERE id = ? FOR UPDATE', [$id])
            ?? throw ApiException::notFound('workspace_request_not_found', 'Demande introuvable.');
    }

    /** @param array<string, mixed> $ligne */
    private function exigerEnAttente(array $ligne): void
    {
        if ($ligne['status'] !== self::PENDING) {
            throw ApiException::conflict('workspace_request_decided', 'Cette demande n\'est plus en attente.');
        }
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function versTableau(array $l): array
    {
        $id = (string) $l['id'];
        return [
            'id' => $id,
            'userId' => (string) $l['user_id'],
            'type' => (string) $l['type'],
            'name' => $this->cipher->decrypt(null, 'workspace_requests', 'name_enc', $id, (string) $l['name_enc']),
            'message' => $this->cipher->decryptNullable(null, 'workspace_requests', 'message_enc', $id, $l['message_enc'] === null ? null : (string) $l['message_enc']),
            'status' => (string) $l['status'],
            'reason' => $this->cipher->decryptNullable(null, 'workspace_requests', 'reason_enc', $id, $l['reason_enc'] === null ? null : (string) $l['reason_enc']),
            'workspaceId' => $l['workspace_id'] === null ? null : (string) $l['workspace_id'],
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'decidedAt' => $l['decided_at'] === null ? null : Dates::dbToIso((string) $l['decided_at']),
        ];
    }
}
