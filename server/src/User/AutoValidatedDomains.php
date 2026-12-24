<?php

declare(strict_types=1);

namespace VetNutri\User;

use VetNutri\Db\Database;
use VetNutri\Exam\SchoolStudents;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceService;
use VetNutri\Workspace\WorkspaceType;

/**
 * Domaines d'adresse validés automatiquement (migration 0022) : une inscription dont l'adresse,
 * une fois confirmée, est de ce domaine ou d'un de ses sous-domaines devient active sans attendre
 * un administrateur (UserRepository::confirmEmail). La confirmation de l'adresse prouve que la
 * personne la lit : la règle ne vaut que pour des domaines dont on maîtrise qui reçoit une adresse
 * (école, organisme), jamais pour une messagerie ouverte à tous.
 *
 * Rattachement (migration 0023) : un domaine peut faire entrer le compte dans un cabinet ou une
 * école ([rattacher]). Dans une école, un compte « étudiant » est inscrit comme étudiant
 * (SchoolStudents, sans accès aux données de l'espace) ; tout autre compte devient membre avec le
 * rôle du domaine (vétérinaire — enseignant dans une école —, assistant ou lecture ; jamais
 * responsable). Rôle absent : personne n'y devient membre (une école n'inscrit alors que ses
 * étudiants).
 */
final class AutoValidatedDomains
{
    public const MAX = 200;

    /** Messageries ouvertes à tous : les valider reviendrait à supprimer la validation. */
    private const OUVERTS = [
        'gmail.com', 'googlemail.com', 'outlook.com', 'outlook.fr', 'hotmail.com', 'hotmail.fr', 'live.com',
        'live.fr', 'msn.com', 'yahoo.com', 'yahoo.fr', 'icloud.com', 'me.com', 'mac.com', 'aol.com',
        'orange.fr', 'wanadoo.fr', 'free.fr', 'sfr.fr', 'neuf.fr', 'laposte.net', 'bbox.fr', 'gmx.fr',
        'gmx.com', 'gmx.de', 'proton.me', 'protonmail.com', 'yandex.com', 'mail.com', 'qq.com', '163.com',
    ];

    /** Rôles qu'un domaine peut donner (jamais responsable). */
    public const ROLES = [Role::VETERINAIRE, Role::ASSISTANT, Role::LECTURE];

    /** Organisations proposées au choix (les plus récentes d'abord). */
    private const ORGANISATIONS_MAX = 500;

    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
        private readonly ?WorkspaceService $workspaces = null,
        private readonly ?SchoolStudents $students = null,
    ) {
    }

    /** Domaine normalisé (minuscules, sans « @ » ni point final) ; 422 s'il n'en est pas un. */
    public static function normaliser(string $saisie): string
    {
        $domaine = rtrim(strtolower(trim(ltrim(trim($saisie), '@'))), '.');
        if (
            strlen($domaine) > 253
            || !preg_match('/^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/', $domaine)
        ) {
            throw ApiException::validation('Domaine invalide (exemple : vetagro-sup.fr).', 'domain');
        }
        if (in_array($domaine, self::OUVERTS, true)) {
            throw ApiException::validation('Messagerie ouverte à tous : elle ne peut pas être validée automatiquement.', 'domain');
        }
        return $domaine;
    }

    /** @return list<array<string, mixed>> domaines, avec l'organisation rattachée (nom déchiffré) */
    public function list(): array
    {
        $espaces = [];
        return array_map(function (array $l) use (&$espaces): array {
            $espace = null;
            if ($l['workspace_id'] !== null) {
                $id = (string) $l['workspace_id'];
                $espaces[$id] ??= $this->workspaces?->find($id);
                $espace = $espaces[$id] === null ? null : ['id' => $id, 'type' => $espaces[$id]['type'], 'name' => $espaces[$id]['name']];
            }
            return [
                'domain' => (string) $l['domain'],
                'note' => $l['note'] === null ? null : (string) $l['note'],
                'workspace' => $espace,
                'memberRole' => $l['member_role'] === null ? null : (string) $l['member_role'],
                'createdBy' => $l['created_by'] === null ? null : (string) $l['created_by'],
                'createdAt' => Dates::dbToIso((string) $l['created_at']),
            ];
        }, $this->db->fetchAll(
            'SELECT domain, note, workspace_id, member_role, created_by, created_at FROM auto_validated_domains ORDER BY domain LIMIT ' . self::MAX
        ));
    }

    /**
     * Cabinets et écoles auxquels un domaine peut rattacher (pour l'administrateur qui choisit).
     *
     * @return list<array{id: string, type: string, name: string}>
     */
    public function organisations(): array
    {
        if ($this->workspaces === null) {
            return [];
        }
        $liste = [];
        foreach ($this->db->fetchAll(
            'SELECT id FROM workspaces WHERE type IN (?, ?) ORDER BY created_at DESC LIMIT ' . self::ORGANISATIONS_MAX,
            [WorkspaceType::CABINET, WorkspaceType::ECOLE]
        ) as $l) {
            $espace = $this->workspaces->find((string) $l['id']);
            if ($espace !== null) {
                $liste[] = ['id' => (string) $l['id'], 'type' => (string) $espace['type'], 'name' => (string) $espace['name']];
            }
        }
        usort($liste, static fn (array $a, array $b): int => strcmp(mb_strtolower($a['name']), mb_strtolower($b['name'])));
        return $liste;
    }

    /**
     * Ajoute un domaine, ou change sa note et son rattachement ; rend le domaine normalisé.
     * [espaceId] : cabinet ou école (422 sinon) ; [role] : un de [ROLES], ou null (dans un cabinet,
     * un rattachement sans rôle n'aurait aucun effet : 422).
     */
    public function add(string $saisie, ?string $note, ?string $parId, ?string $espaceId = null, ?string $role = null): string
    {
        $domaine = self::normaliser($saisie);
        $note = $note === null ? null : (trim($note) === '' ? null : mb_substr(trim($note), 0, 200));
        if ($role !== null && !in_array($role, self::ROLES, true)) {
            throw ApiException::validation('Rôle invalide (vétérinaire, assistant ou lecture).', 'memberRole');
        }
        if ($espaceId === null) {
            $role = null;
        } else {
            $type = $this->db->fetchValue('SELECT type FROM workspaces WHERE id = ?', [$espaceId]);
            if ($type !== WorkspaceType::CABINET && $type !== WorkspaceType::ECOLE) {
                throw ApiException::validation('Organisation introuvable (clinique ou école).', 'workspaceId');
            }
            if ($type === WorkspaceType::CABINET && $role === null) {
                throw ApiException::validation('Choisissez le rôle des comptes qui entrent dans la clinique.', 'memberRole');
            }
        }
        $existe = $this->db->fetchOne('SELECT domain FROM auto_validated_domains WHERE domain = ?', [$domaine]) !== null;
        if ($existe) {
            $this->db->execute(
                'UPDATE auto_validated_domains SET note = ?, workspace_id = ?, member_role = ? WHERE domain = ?',
                [$note, $espaceId, $role, $domaine]
            );
            return $domaine;
        }
        $nombre = (int) ($this->db->fetchOne('SELECT COUNT(*) AS n FROM auto_validated_domains')['n'] ?? 0);
        if ($nombre >= self::MAX) {
            throw new ApiException(409, 'too_many_domains', 'Trop de domaines enregistrés.');
        }
        $this->db->insert('auto_validated_domains', [
            'domain' => $domaine,
            'note' => $note,
            'workspace_id' => $espaceId,
            'member_role' => $role,
            'created_by' => $parId,
            'created_at' => Dates::toDb($this->clock->now()),
        ]);
        return $domaine;
    }

    /** Retire un domaine ; faux s'il n'était pas dans la liste. */
    public function remove(string $saisie): bool
    {
        $domaine = rtrim(strtolower(trim(ltrim(trim($saisie), '@'))), '.');
        return $this->db->execute('DELETE FROM auto_validated_domains WHERE domain = ?', [$domaine]) > 0;
    }

    /** Domaine de la liste qui couvre [adresse] (domaine exact ou parent), ou null. */
    public function matching(string $adresse): ?string
    {
        $at = strrpos($adresse, '@');
        if ($at === false) {
            return null;
        }
        $hote = rtrim(strtolower(trim(substr($adresse, $at + 1))), '.');
        $candidats = [];
        $parties = explode('.', $hote);
        for ($i = 0; $i < count($parties) - 1; $i++) {
            $candidats[] = implode('.', array_slice($parties, $i));
        }
        if ($candidats === []) {
            return null;
        }
        $place = implode(',', array_fill(0, count($candidats), '?'));
        $ligne = $this->db->fetchOne(
            'SELECT domain FROM auto_validated_domains WHERE domain IN (' . $place . ') ORDER BY LENGTH(domain) DESC LIMIT 1',
            $candidats
        );
        return $ligne === null ? null : (string) $ligne['domain'];
    }

    /**
     * Vrai si [domaine] ferait entrer ce compte comme MEMBRE d'une école : la profession est
     * déclarée librement à l'inscription, un étudiant du domaine se dirait « enseignant » pour
     * lire les copies. Un tel compte attend la validation d'un administrateur, qui le rattache.
     */
    public function membreDEcole(string $domaine, string $profession): bool
    {
        if ($profession === 'etudiant') {
            return false;
        }
        $ligne = $this->db->fetchOne(
            'SELECT d.member_role, w.type FROM auto_validated_domains d JOIN workspaces w ON w.id = d.workspace_id WHERE d.domain = ?',
            [$domaine]
        );
        return $ligne !== null && $ligne['type'] === WorkspaceType::ECOLE && $ligne['member_role'] !== null;
    }

    /**
     * Fait entrer un compte qui vient d'être validé par [domaine] dans l'organisation du domaine
     * (appelé dans la transaction de la validation, compte déjà actif). Rend ce qui a été fait
     * ({workspaceId, role}, role « etudiant » pour une inscription d'étudiant) ou null. Un refus
     * (déjà membre ou inscrit, organisation supprimée) n'empêche pas la validation : il est noté
     * au journal technique. Les contrôles précèdent toute écriture : rien à défaire.
     *
     * @return array{workspaceId: string, role: string}|null
     */
    public function rattacher(string $domaine, string $userId, string $profession): ?array
    {
        $ligne = $this->db->fetchOne(
            'SELECT d.workspace_id, d.member_role, w.type FROM auto_validated_domains d JOIN workspaces w ON w.id = d.workspace_id WHERE d.domain = ?',
            [$domaine]
        );
        if ($ligne === null || $this->workspaces === null) {
            return null;
        }
        $espaceId = (string) $ligne['workspace_id'];
        $role = $ligne['member_role'] === null ? null : (string) $ligne['member_role'];
        try {
            if ($ligne['type'] === WorkspaceType::ECOLE && $profession === 'etudiant') {
                if ($this->students === null) {
                    return null;
                }
                $this->students->enroll($espaceId, $userId, null);
                return ['workspaceId' => $espaceId, 'role' => Role::STUDENT];
            }
            if ($role === null) {
                return null;
            }
            $this->workspaces->addMember($espaceId, $userId, $role);
            return ['workspaceId' => $espaceId, 'role' => $role];
        } catch (ApiException $e) {
            Log::warning('Rattachement automatique impossible (' . $domaine . ') : ' . $e->getMessage());
            return null;
        }
    }
}
