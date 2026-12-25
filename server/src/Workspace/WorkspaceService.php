<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Crypto\KeyRing;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Espaces de travail et leurs membres.
 *
 * Règles tenues ici (et non dans les contrôleurs) :
 *  - l'espace personnel n'a que son titulaire (responsable) : pas d'ajout,
 *    pas de retrait, pas de changement de rôle ;
 *  - un espace partagé a toujours au moins un responsable ;
 *  - seul un compte actif crée un cabinet ou une école, ou y est ajouté.
 *
 * Le contrôle d'accès (qui a le droit d'appeler quoi) se fait AVANT, par
 * Access::require() dans le contrôleur.
 */
final class WorkspaceService
{
    /** Cabinets et écoles qu'un compte peut avoir créés. */
    public const MAX_ESPACES_PAR_COMPTE = 20;

    public const PERSONAL_NAME = 'Espace personnel';
    private const NOM_MAX = 200;
    private const COORDONNEES_MAX = 4000;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly KeyRing $keyRing,
        private readonly Revisions $revisions,
        private readonly Clock $clock,
        private readonly WorkspaceLog $log,
    ) {
    }

    /**
     * Espace personnel d'un compte, créé s'il n'existe pas (idempotent).
     * Appelé à l'activation du compte (UserRepository::activate).
     */
    public function createPersonal(string $userId): string
    {
        return $this->db->transaction(function () use ($userId): string {
            $existant = $this->personalWorkspaceId($userId);
            if ($existant !== null) {
                return $existant;
            }
            $id = $this->inserer(WorkspaceType::PERSONAL, self::PERSONAL_NAME, null, $userId, $userId);
            $this->insererMembre($id, $userId, Role::RESPONSABLE);
            return $id;
        });
    }

    /**
     * Crée un cabinet ou une école ; son créateur en devient responsable.
     *
     * @param array<string, mixed>|null $coordonnees (adresse, téléphone…), stockées chiffrées en JSON
     * @return array<string, mixed> l'espace (voir toArray), avec role
     */
    public function create(string $createurId, string $type, string $nom, ?array $coordonnees = null): array
    {
        if (!in_array($type, WorkspaceType::SHARED, true)) {
            throw ApiException::validation('Type d\'espace invalide (clinique ou école).', 'type');
        }
        $nom = self::validerNom($nom);
        return $this->db->transaction(function () use ($createurId, $type, $nom, $coordonnees): array {
            $this->exigerCompteActif($createurId);
            $this->exigerCompteValide($createurId);
            // Verrou sur le compte : deux créations simultanées ne passent pas le plafond ensemble.
            $this->db->fetchValue('SELECT id FROM users WHERE id = ? FOR UPDATE', [$createurId]);
            $crees = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM workspaces WHERE created_by = ? AND type <> 'personal'",
                [$createurId]
            );
            if ($crees >= self::MAX_ESPACES_PAR_COMPTE) {
                throw ApiException::conflict('too_many_workspaces', sprintf('Vous avez déjà créé %d cliniques ou écoles.', self::MAX_ESPACES_PAR_COMPTE));
            }
            $id = $this->inserer($type, $nom, $coordonnees, null, $createurId);
            $this->insererMembre($id, $createurId, Role::RESPONSABLE);
            return $this->get($id) + ['role' => Role::RESPONSABLE];
        });
    }

    /**
     * Espace déchiffré, ou null.
     *
     * @return array<string, mixed>|null
     */
    public function find(string $workspaceId): ?array
    {
        if (!Uuid::isValid($workspaceId)) {
            return null;
        }
        $ligne = $this->db->fetchOne('SELECT * FROM workspaces WHERE id = ?', [$workspaceId]);
        return $ligne === null ? null : $this->versTableau($ligne);
    }

    /** @return array<string, mixed> */
    public function get(string $workspaceId): array
    {
        return $this->find($workspaceId) ?? throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
    }

    /**
     * Espaces dont l'utilisateur est membre, avec son rôle (personnel en premier).
     *
     * @return list<array<string, mixed>>
     */
    public function listForUser(string $userId): array
    {
        $lignes = $this->db->fetchAll(
            "SELECT w.*, m.role AS member_role FROM workspace_members m
             JOIN workspaces w ON w.id = m.workspace_id
             WHERE m.user_id = ?
             ORDER BY (w.type = 'personal') DESC, w.created_at, w.id",
            [$userId]
        );
        return array_map(fn (array $l): array => $this->versTableau($l) + ['role' => (string) $l['member_role']], $lignes);
    }

    /**
     * Modifie le nom et/ou les coordonnées (null : inchangé). Le nom de
     * l'espace personnel est modifiable aussi.
     *
     * @param array<string, mixed>|null $coordonnees
     * @return array<string, mixed>
     */
    public function update(string $workspaceId, ?string $nom = null, ?array $coordonnees = null): array
    {
        $this->get($workspaceId);
        $champs = ['updated_at = ?'];
        $valeurs = [Dates::toDb($this->clock->now())];
        if ($nom !== null) {
            $champs[] = 'name_enc = ?';
            $valeurs[] = $this->cipher->encrypt($workspaceId, 'workspaces', 'name_enc', $workspaceId, self::validerNom($nom));
        }
        if ($coordonnees !== null) {
            $champs[] = 'coordonnees_enc = ?';
            $valeurs[] = $this->chiffrerCoordonnees($workspaceId, $coordonnees);
        }
        $valeurs[] = $workspaceId;
        $this->db->execute('UPDATE workspaces SET ' . implode(', ', $champs) . ' WHERE id = ?', $valeurs);
        return $this->get($workspaceId);
    }

    /** Octets au plus d'un logo d'espace (image décodée). */
    public const LOGO_MAX = 300_000;

    /**
     * Logo de l'espace (en tête des comptes rendus et ordonnances), ou null.
     *
     * @return array{mime: string, data: string, updatedAt: string}|null
     */
    public function logo(string $workspaceId): ?array
    {
        $l = $this->db->fetchOne('SELECT mime, data_enc, updated_at FROM workspace_logos WHERE workspace_id = ?', [$workspaceId]);
        if ($l === null) {
            return null;
        }
        return [
            'mime' => (string) $l['mime'],
            'data' => $this->cipher->decrypt($workspaceId, 'workspace_logos', 'data_enc', $workspaceId, (string) $l['data_enc']),
            'updatedAt' => Dates::dbToIso((string) $l['updated_at']),
        ];
    }

    /**
     * Pose le logo : PNG ou JPEG (reconnu à ses premiers octets, pas au type annoncé ; jamais de SVG,
     * qui peut porter du script), [LOGO_MAX] octets au plus.
     *
     * @return array{mime: string, data: string, updatedAt: string}
     */
    public function setLogo(string $workspaceId, string $base64): array
    {
        $this->get($workspaceId);
        $octets = base64_decode(preg_replace('/\s+/', '', $base64) ?? '', true);
        if ($octets === false || $octets === '') {
            throw ApiException::validation('Image illisible.', 'data');
        }
        if (strlen($octets) > self::LOGO_MAX) {
            throw ApiException::validation('Image trop lourde (300 Ko au plus).', 'data');
        }
        $mime = match (true) {
            str_starts_with($octets, "\x89PNG\r\n\x1a\n") => 'image/png',
            str_starts_with($octets, "\xFF\xD8\xFF") => 'image/jpeg',
            default => throw ApiException::validation('Image PNG ou JPEG attendue.', 'data'),
        };
        $propre = base64_encode($octets);
        $maintenant = Dates::toDb($this->clock->now());
        $this->db->execute(
            'INSERT INTO workspace_logos (workspace_id, mime, data_enc, updated_at) VALUES (?, ?, ?, ?)
             ON DUPLICATE KEY UPDATE mime = VALUES(mime), data_enc = VALUES(data_enc), updated_at = VALUES(updated_at)',
            [$workspaceId, $mime, $this->cipher->encrypt($workspaceId, 'workspace_logos', 'data_enc', $workspaceId, $propre), $maintenant]
        );
        return ['mime' => $mime, 'data' => $propre, 'updatedAt' => Dates::dbToIso($maintenant)];
    }

    public function deleteLogo(string $workspaceId): void
    {
        $this->db->execute('DELETE FROM workspace_logos WHERE workspace_id = ?', [$workspaceId]);
    }

    public function personalWorkspaceId(string $userId): ?string
    {
        $id = $this->db->fetchValue('SELECT id FROM workspaces WHERE personal_owner_id = ?', [$userId]);
        return $id === null ? null : (string) $id;
    }

    public function membership(string $workspaceId, string $userId): ?Membership
    {
        if (!Uuid::isValid($workspaceId) || !Uuid::isValid($userId)) {
            return null;
        }
        $ligne = $this->db->fetchOne(
            'SELECT w.*, m.role, u.totp_enabled FROM workspace_members m JOIN workspaces w ON w.id = m.workspace_id
             JOIN users u ON u.id = m.user_id
             WHERE m.workspace_id = ? AND m.user_id = ?',
            [$workspaceId, $userId]
        );
        if ($ligne === null) {
            return null;
        }
        // « ?? null » : colonne absente entre la mise en ligne et l'application de la migration 0031.
        $exigee = $ligne['totp_required_from'] ?? null;
        $manque = $exigee !== null && (int) $ligne['totp_enabled'] === 0 && Dates::fromDb((string) $exigee) <= $this->clock->now();
        return new Membership($workspaceId, (string) $ligne['type'], $userId, (string) $ligne['role'], $manque);
    }

    /**
     * Membres d'un espace avec leur nom affiché (déchiffré).
     *
     * @param bool $avecSecurite joint totpEnabled (responsables seulement)
     * @return list<array{userId: string, displayName: string, profession: string, role: string, joinedAt: string|null, totpEnabled?: bool}>
     */
    public function members(string $workspaceId, bool $avecSecurite = false): array
    {
        $lignes = $this->db->fetchAll(
            "SELECT m.user_id, m.role, m.created_at, u.display_name_enc, u.profession, u.totp_enabled
             FROM workspace_members m JOIN users u ON u.id = m.user_id
             WHERE m.workspace_id = ?
             ORDER BY FIELD(m.role, 'responsable', 'veterinaire', 'assistant', 'lecture'), m.created_at, m.user_id",
            [$workspaceId]
        );
        return array_map(fn (array $l): array => [
            'userId' => (string) $l['user_id'],
            'displayName' => $this->cipher->decrypt(null, 'users', 'display_name_enc', (string) $l['user_id'], (string) $l['display_name_enc']),
            'profession' => (string) $l['profession'],
            'role' => (string) $l['role'],
            'joinedAt' => Dates::dbToIso((string) $l['created_at']),
        ] + ($avecSecurite ? ['totpEnabled' => (int) $l['totp_enabled'] === 1] : []), $lignes);
    }

    /** Jours laissés aux membres pour activer la double authentification quand un responsable l'exige. */
    public const DELAI_TOTP_JOURS = 7;

    /**
     * Exige (ou n'exige plus) la double authentification des membres d'un espace partagé. Passé
     * le délai, un membre qui ne l'a pas activée est refusé par Access. Les étudiants d'une école
     * ne sont pas membres : rien ne change pour eux.
     *
     * @return bool vrai si le réglage a changé
     */
    public function requireTotp(string $workspaceId, string $acteurId, bool $exiger): bool
    {
        return $this->db->transaction(function () use ($workspaceId, $acteurId, $exiger): bool {
            $espace = $this->db->fetchOne('SELECT type, totp_required_from FROM workspaces WHERE id = ? FOR UPDATE', [$workspaceId])
                ?? throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
            if ($espace['type'] === WorkspaceType::PERSONAL) {
                throw ApiException::forbidden('personal_workspace', 'Ce réglage est réservé aux cliniques et aux écoles.');
            }
            if (($espace['totp_required_from'] !== null) === $exiger) {
                return false;
            }
            if ($exiger && (int) $this->db->fetchValue('SELECT totp_enabled FROM users WHERE id = ?', [$acteurId]) !== 1) {
                throw ApiException::conflict('totp_own_required', 'Activez d\'abord la double authentification de votre propre compte.');
            }
            $this->db->execute('UPDATE workspaces SET totp_required_from = ? WHERE id = ?', [
                $exiger ? Dates::toDb($this->clock->now()->modify('+' . self::DELAI_TOTP_JOURS . ' days')) : null,
                $workspaceId,
            ]);
            $this->log->record($workspaceId, $acteurId, $exiger ? 'workspace_totp_on' : 'workspace_totp_off');
            return true;
        });
    }

    /** @return list<string> membres actifs sans double authentification */
    public function membersWithoutTotp(string $workspaceId): array
    {
        return array_map('strval', array_column($this->db->fetchAll(
            "SELECT m.user_id FROM workspace_members m JOIN users u ON u.id = m.user_id
             WHERE m.workspace_id = ? AND u.status = 'active' AND u.totp_enabled = 0",
            [$workspaceId]
        ), 'user_id'));
    }

    /**
     * Auteur et dernier modificateur de chaque consultation d'un animal de l'espace (colonnes
     * created_by / updated_by posées par la synchronisation). Le nom est celui du compte, même
     * s'il a quitté l'espace ; null si le compte n'existe plus.
     *
     * @return list<array<string, mixed>>
     */
    public function consultationAuthors(string $workspaceId, string $animalId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT `uuid`, `created_by`, `updated_by`, `created_at`, `updated_at` FROM `CONSULTATIONS`
             WHERE `workspace_id` = ? AND `idAnim` = ? AND `deleted` = 0 ORDER BY `created_at`, `uuid` LIMIT 2000',
            [$workspaceId, $animalId]
        );
        $ids = [];
        foreach ($lignes as $l) {
            foreach (['created_by', 'updated_by'] as $colonne) {
                if ($l[$colonne] !== null) {
                    $ids[(string) $l[$colonne]] = true;
                }
            }
        }
        $noms = [];
        if ($ids !== []) {
            $comptes = $this->db->fetchAll(
                'SELECT id, display_name_enc FROM users WHERE id IN (' . implode(', ', array_fill(0, count($ids), '?')) . ')',
                array_keys($ids)
            );
            foreach ($comptes as $c) {
                $noms[(string) $c['id']] = $this->cipher->decrypt(null, 'users', 'display_name_enc', (string) $c['id'], (string) $c['display_name_enc']);
            }
        }
        $personne = static fn (mixed $id): ?array => $id === null
            ? null
            : ['userId' => (string) $id, 'displayName' => $noms[(string) $id] ?? null];
        $date = static fn (mixed $v): ?string => Dates::dbToIso(substr((string) $v, 0, 19));
        return array_map(static fn (array $l): array => [
            'consultationId' => (string) $l['uuid'],
            'createdBy' => $personne($l['created_by']),
            'createdAt' => $date($l['created_at']),
            'updatedBy' => $personne($l['updated_by']),
            'updatedAt' => $date($l['updated_at']),
        ], $lignes);
    }

    /**
     * Ajoute un membre à un cabinet ou une école (invitation acceptée).
     * 409 already_member s'il en fait déjà partie. $acteurId : qui l'ajoute (null : le compte
     * lui-même, par une clé ou un domaine) ; $parLeSite : administrateur du site.
     */
    public function addMember(string $workspaceId, string $userId, string $role, ?string $acteurId = null, bool $parLeSite = false): Membership
    {
        self::validerRole($role);
        return $this->db->transaction(function () use ($workspaceId, $userId, $role, $acteurId, $parLeSite): Membership {
            $espace = $this->verrouillerEspace($workspaceId);
            if ($espace['type'] === WorkspaceType::PERSONAL) {
                throw ApiException::forbidden('personal_workspace', 'L\'espace personnel ne se partage pas.');
            }
            $this->exigerCompteActif($userId);
            if ($this->membership($workspaceId, $userId) !== null) {
                throw ApiException::conflict('already_member', 'Ce compte est déjà membre de cet espace.');
            }
            $this->insererMembre($workspaceId, $userId, $role);
            $this->log->record($workspaceId, $acteurId ?? $userId, 'member_join', $userId, ['role' => $role] + self::origine($parLeSite));
            return new Membership($workspaceId, (string) $espace['type'], $userId, $role);
        });
    }

    /** Change le rôle d'un membre ; refuse de supprimer le dernier responsable. */
    public function changeRole(string $workspaceId, string $userId, string $role, ?string $acteurId = null, bool $parLeSite = false): Membership
    {
        self::validerRole($role);
        return $this->db->transaction(function () use ($workspaceId, $userId, $role, $acteurId, $parLeSite): Membership {
            $espace = $this->verrouillerEspace($workspaceId);
            if ($espace['type'] === WorkspaceType::PERSONAL) {
                throw ApiException::forbidden('personal_workspace', 'Le rôle dans l\'espace personnel ne change pas.');
            }
            $actuel = $this->membership($workspaceId, $userId)
                ?? throw ApiException::notFound('member_not_found', 'Ce compte n\'est pas membre de cet espace.');
            if ($actuel->role === Role::RESPONSABLE && $role !== Role::RESPONSABLE) {
                $this->exigerAutreResponsable($workspaceId, $userId);
                $this->revoquerClesDe($workspaceId, $userId);
            }
            $this->db->execute(
                'UPDATE workspace_members SET role = ?, updated_at = ? WHERE workspace_id = ? AND user_id = ?',
                [$role, Dates::toDb($this->clock->now()), $workspaceId, $userId]
            );
            if ($role === Role::LECTURE) {
                $this->oublierEspaceDesCas($workspaceId, $userId);
            }
            if ($actuel->role !== $role) {
                $this->log->record($workspaceId, $acteurId, 'member_role', $userId, ['from' => $actuel->role, 'to' => $role] + self::origine($parLeSite));
            }
            return new Membership($workspaceId, $actuel->workspaceType, $userId, $role);
        });
    }

    /**
     * Retire un membre (ou départ volontaire). Ses données restent à l'espace ;
     * les clés d'invitation qu'il a créées sont révoquées.
     * Refuse de retirer le dernier responsable et de vider l'espace personnel.
     */
    public function removeMember(string $workspaceId, string $userId, ?string $acteurId = null, bool $parLeSite = false): void
    {
        $this->db->transaction(function () use ($workspaceId, $userId, $acteurId, $parLeSite): void {
            $espace = $this->verrouillerEspace($workspaceId);
            if ($espace['type'] === WorkspaceType::PERSONAL) {
                throw ApiException::forbidden('personal_workspace', 'On ne quitte pas son espace personnel.');
            }
            $actuel = $this->membership($workspaceId, $userId)
                ?? throw ApiException::notFound('member_not_found', 'Ce compte n\'est pas membre de cet espace.');
            if ($actuel->role === Role::RESPONSABLE) {
                $this->exigerAutreResponsable($workspaceId, $userId);
            }
            $this->db->execute('DELETE FROM workspace_members WHERE workspace_id = ? AND user_id = ?', [$workspaceId, $userId]);
            $this->revoquerClesDe($workspaceId, $userId);
            $this->oublierEspaceDesCas($workspaceId, $userId);
            $this->log->record(
                $workspaceId,
                $acteurId,
                $acteurId === $userId ? 'member_leave' : 'member_remove',
                $userId,
                ['role' => $actuel->role] + self::origine($parLeSite)
            );
        });
    }

    /**
     * Transmet la responsabilité à un membre : il devient responsable, puis $deId prend $monRole
     * (null : il quitte l'espace), d'un seul tenant. L'espace n'est jamais sans responsable.
     *
     * @return list<string> autres responsables actifs, à prévenir
     */
    public function transfer(string $workspaceId, string $deId, string $aId, ?string $monRole): array
    {
        if ($deId === $aId) {
            throw ApiException::validation('Choisissez un autre membre.', 'userId');
        }
        return $this->db->transaction(function () use ($workspaceId, $deId, $aId, $monRole): array {
            $espace = $this->verrouillerEspace($workspaceId);
            if ($espace['type'] === WorkspaceType::PERSONAL) {
                throw ApiException::forbidden('personal_workspace', 'L\'espace personnel ne se transmet pas.');
            }
            // Relu sous verrou : le rôle a pu changer depuis la vérification de l'accès.
            if ($this->membership($workspaceId, $deId)?->role !== Role::RESPONSABLE) {
                throw ApiException::forbidden('insufficient_role', 'Seul un responsable transmet l\'organisation.');
            }
            if ($this->membership($workspaceId, $aId) === null) {
                throw ApiException::notFound('member_not_found', 'Ce compte n\'est pas membre de cet espace.');
            }
            $this->exigerCompteActif($aId);
            // Sans double authentification quand l'espace l'exige, il ne pourrait pas le gérer.
            if (($espace['totp_required_from'] ?? null) !== null
                && (int) $this->db->fetchValue('SELECT totp_enabled FROM users WHERE id = ?', [$aId]) !== 1) {
                throw ApiException::conflict('transfer_totp_missing', 'Ce membre doit d\'abord activer sa double authentification, exigée par l\'organisation.');
            }
            $this->changeRole($workspaceId, $aId, Role::RESPONSABLE, $deId);
            if ($monRole === null) {
                $this->removeMember($workspaceId, $deId, $deId);
            } else {
                $this->changeRole($workspaceId, $deId, $monRole, $deId);
            }
            $this->log->record($workspaceId, $deId, 'workspace_transfer', $aId);
            return array_map('strval', array_column($this->db->fetchAll(
                "SELECT m.user_id FROM workspace_members m JOIN users u ON u.id = m.user_id
                 WHERE m.workspace_id = ? AND m.role = 'responsable' AND u.status = 'active' AND m.user_id NOT IN (?, ?)",
                [$workspaceId, $deId, $aId]
            ), 'user_id'));
        });
    }

    /**
     * L'espace choisi pour ouvrir les cas reçus ne reste pas désigné quand le compte le quitte
     * ou n'y écrit plus : le réglage revient à « l'espace ouvert ».
     */
    private function oublierEspaceDesCas(string $workspaceId, string $userId): void
    {
        $this->db->execute(
            'UPDATE users SET case_workspace_id = NULL WHERE id = ? AND case_workspace_id = ?',
            [$userId, $workspaceId]
        );
    }

    /**
     * Révoque les clés d'invitation de l'espace créées par ce compte : qui
     * quitte l'espace, en est retiré ou n'en est plus responsable ne doit pas
     * pouvoir y revenir (ni y faire entrer quelqu'un) avec une clé qu'il a gardée.
     */
    private function revoquerClesDe(string $workspaceId, string $userId): void
    {
        $this->db->execute(
            'UPDATE invitation_keys SET revoked_at = ? WHERE workspace_id = ? AND created_by = ? AND revoked_at IS NULL',
            [Dates::toDb($this->clock->now()), $workspaceId, $userId]
        );
    }

    /**
     * Forme API d'un espace.
     *
     * @param array<string, mixed> $ligne
     * @return array<string, mixed>
     */
    private function versTableau(array $ligne): array
    {
        $id = (string) $ligne['id'];
        $coordonnees = $this->cipher->decryptNullable($id, 'workspaces', 'coordonnees_enc', $id, $ligne['coordonnees_enc'] === null ? null : (string) $ligne['coordonnees_enc']);
        return [
            'id' => $id,
            'type' => (string) $ligne['type'],
            'name' => $this->cipher->decrypt($id, 'workspaces', 'name_enc', $id, (string) $ligne['name_enc']),
            'coordonnees' => $coordonnees === null ? null : self::lireCoordonnees($coordonnees),
            'createdAt' => Dates::dbToIso((string) $ligne['created_at']),
            'updatedAt' => Dates::dbToIso((string) $ligne['updated_at']),
            // Effacement programmé, et double authentification exigée à partir de cette date (null : non).
            'closingAt' => Dates::dbToIso(isset($ligne['closing_at']) ? (string) $ligne['closing_at'] : null),
            'totpRequiredFrom' => Dates::dbToIso(isset($ligne['totp_required_from']) ? (string) $ligne['totp_required_from'] : null),
        ];
    }

    /** @param array<string, mixed>|null $coordonnees */
    private function inserer(string $type, string $nom, ?array $coordonnees, ?string $titulaire, string $createurId): string
    {
        $id = Uuid::v4();
        $maintenant = Dates::toDb($this->clock->now());
        // La ligne doit exister avant la clé (clé étrangère data_keys.workspace_id) :
        // insérée avec un nom provisoire, puis chiffrée.
        $this->db->insert('workspaces', [
            'id' => $id,
            'type' => $type,
            'name_enc' => '',
            'coordonnees_enc' => null,
            'personal_owner_id' => $titulaire,
            'created_by' => $createurId,
            'created_at' => $maintenant,
            'updated_at' => $maintenant,
        ]);
        $this->keyRing->activeKey($id);
        $this->db->execute(
            'UPDATE workspaces SET name_enc = ?, coordonnees_enc = ? WHERE id = ?',
            [
                $this->cipher->encrypt($id, 'workspaces', 'name_enc', $id, $nom),
                $coordonnees === null ? null : $this->chiffrerCoordonnees($id, $coordonnees),
                $id,
            ]
        );
        $this->revisions->init($id);
        return $id;
    }

    private function insererMembre(string $workspaceId, string $userId, string $role): void
    {
        $maintenant = Dates::toDb($this->clock->now());
        $this->db->insert('workspace_members', [
            'workspace_id' => $workspaceId,
            'user_id' => $userId,
            'role' => $role,
            'created_at' => $maintenant,
            'updated_at' => $maintenant,
        ]);
    }

    /**
     * Coordonnées enregistrées ; null si elles ne se relisent pas (un espace illisible ne doit
     * jamais faire échouer la liste des espaces de ses membres).
     *
     * @return array<string, mixed>|null
     */
    private static function lireCoordonnees(string $json): ?array
    {
        try {
            $valeur = json_decode($json, true, 16, JSON_THROW_ON_ERROR);
        } catch (\JsonException) {
            return null;
        }
        return is_array($valeur) ? $valeur : null;
    }

    /** @param array<string, mixed> $coordonnees */
    private function chiffrerCoordonnees(string $workspaceId, array $coordonnees): string
    {
        // Un seul niveau de valeurs simples : des coordonnées imbriquées s'enregistraient puis
        // faisaient échouer la relecture, donc la liste des espaces de CHAQUE membre.
        if (count($coordonnees) > 30) {
            throw ApiException::validation('Coordonnées invalides.', 'coordonnees');
        }
        foreach ($coordonnees as $cle => $valeur) {
            if (!is_string($cle) || $cle === '' || strlen($cle) > 60 || !($valeur === null || is_scalar($valeur))) {
                throw ApiException::validation('Coordonnées invalides : des champs simples sont attendus.', 'coordonnees');
            }
        }
        $json = json_encode($coordonnees, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR);
        if (strlen($json) > self::COORDONNEES_MAX) {
            throw ApiException::validation('Coordonnées trop longues.', 'coordonnees');
        }
        return $this->cipher->encrypt($workspaceId, 'workspaces', 'coordonnees_enc', $workspaceId, $json);
    }

    /** @return array<string, mixed> */
    private function verrouillerEspace(string $workspaceId): array
    {
        if (!Uuid::isValid($workspaceId)) {
            throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
        }
        return $this->db->fetchOne('SELECT * FROM workspaces WHERE id = ? FOR UPDATE', [$workspaceId])
            ?? throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
    }

    /**
     * Refuse qu'un responsable quitte ce rôle (ou l'espace) s'il ne reste
     * aucun AUTRE responsable dont le compte est actif : un responsable
     * désactivé ne peut plus gérer les membres, les rôles ni les invitations.
     * Les lignes sont verrouillées (les responsables de l'espace et leurs
     * comptes) : deux départs simultanés ne peuvent pas vider l'espace.
     */
    private function exigerAutreResponsable(string $workspaceId, string $userId): void
    {
        $nombre = (int) $this->db->fetchValue(
            "SELECT COUNT(*) FROM workspace_members m JOIN users u ON u.id = m.user_id
             WHERE m.workspace_id = ? AND m.role = 'responsable' AND m.user_id <> ? AND u.status = 'active'
             FOR UPDATE",
            [$workspaceId, $userId]
        );
        if ($nombre < 1) {
            throw ApiException::conflict('last_responsable', 'Un espace doit garder au moins un responsable dont le compte est actif.');
        }
    }

    private function exigerCompteActif(string $userId): void
    {
        $statut = $this->db->fetchValue('SELECT status FROM users WHERE id = ?', [$userId]);
        if ($statut !== 'active') {
            throw ApiException::forbidden('account_not_active', 'Le compte n\'est pas actif.');
        }
    }

    /**
     * Créer un cabinet ou une école est réservé aux comptes validés par un
     * administrateur : un compte entré par une clé d'invitation (une clé
     * d'étudiant sert à toute une promotion) ne peut pas ouvrir d'espace ni,
     * de là, émettre ses propres clés.
     */
    private function exigerCompteValide(string $userId): void
    {
        if ((int) $this->db->fetchValue('SELECT invited_only FROM users WHERE id = ?', [$userId]) === 1) {
            throw ApiException::forbidden(
                'account_not_validated',
                'La création d\'un espace est réservée aux comptes validés par un administrateur.'
            );
        }
    }

    /** @return array<string, bool> détail du journal d'une action du site */
    private static function origine(bool $parLeSite): array
    {
        return $parLeSite ? ['bySite' => true] : [];
    }

    private static function validerNom(string $nom): string
    {
        $nom = trim($nom);
        if ($nom === '') {
            throw ApiException::validation('Le nom de l\'espace est obligatoire.', 'name');
        }
        if (mb_strlen($nom) > self::NOM_MAX) {
            throw ApiException::validation('Le nom de l\'espace est trop long.', 'name');
        }
        // Le nom est cité dans des courriels du site : ni paragraphe ajouté, ni lien.
        if (preg_match('/[\x00-\x1F\x7F\x{2028}\x{2029}]|:\/\/|\bwww\./iu', $nom) !== 0) {
            throw ApiException::validation('Le nom de l\'espace ne peut contenir ni retour à la ligne ni adresse web.', 'name');
        }
        return $nom;
    }

    private static function validerRole(string $role): void
    {
        if (!Role::isValid($role)) {
            throw ApiException::validation('Rôle inconnu.', 'role');
        }
    }
}
