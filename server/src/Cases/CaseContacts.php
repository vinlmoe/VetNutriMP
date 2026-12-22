<?php

declare(strict_types=1);

namespace VetNutri\Cases;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Contacts proposés au moment d'adresser un cas, en plus de l'annuaire :
 * - les correspondants récents : comptes qui m'ont envoyé un cas (je leur réponds), ou à qui j'en
 *   ai adressé un et qui acceptent toujours des cas (annuaire) ;
 * - les collègues : vétérinaires et responsables des cliniques et écoles dont je suis membre, et
 *   les enseignants (responsables, vétérinaires) des écoles où je suis inscrit comme étudiant.
 *
 * On peut leur adresser un cas sans qu'ils soient inscrits à l'annuaire : ils partagent déjà un
 * espace ou des cas avec l'auteur. Rien n'est révélé au-delà du nom (et de l'espace commun).
 * Un destinataire par adresse électronique n'apparaît qu'après avoir ouvert le cas (comme au suivi).
 */
final class CaseContacts
{
    private const RECENTS_MAX = 10;
    private const COLLEGUES_MAX = 100;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
    ) {
    }

    /**
     * @return array{recent: list<array<string, mixed>>, colleagues: list<array<string, mixed>>}
     */
    public function forUser(string $userId): array
    {
        return ['recent' => $this->recents($userId), 'colleagues' => $this->collegues($userId)];
    }

    /** Vrai si [$destinataire] est un contact de [$userId] (correspondant récent ou collègue). */
    public function isContact(string $userId, string $destinataire): bool
    {
        if ($destinataire === $userId) {
            return false;
        }
        foreach ($this->recents($userId) as $c) {
            if ($c['userId'] === $destinataire) {
                return true;
            }
        }
        foreach ($this->collegues($userId) as $c) {
            if ($c['userId'] === $destinataire) {
                return true;
            }
        }
        return false;
    }

    /** @return list<array<string, mixed>> */
    private function recents(string $userId): array
    {
        $dernier = [];
        // Auteurs des cas que j'ai reçus
        foreach ($this->db->fetchAll(
            'SELECT c.sender_id AS user_id, MAX(c.created_at) AS dernier FROM shared_case_access a
             JOIN shared_cases c ON c.id = a.case_id
             WHERE a.user_id = ? AND c.sender_id <> ? GROUP BY c.sender_id',
            [$userId, $userId]
        ) as $l) {
            $dernier[(string) $l['user_id']] = (string) $l['dernier'];
        }
        // Destinataires de mes cas (une adresse saisie : seulement après ouverture), tant qu'ils
        // acceptent des cas : un référent retiré de l'annuaire n'en reçoit plus de nouveaux
        foreach ($this->db->fetchAll(
            'SELECT a.user_id, MAX(c.created_at) AS dernier FROM shared_cases c
             JOIN shared_case_access a ON a.case_id = c.id
             JOIN directory_entries d ON d.user_id = a.user_id AND d.accepts_cases = 1
             WHERE c.sender_id = ? AND a.user_id <> ? AND (a.via_email = 0 OR a.seen_at IS NOT NULL) GROUP BY a.user_id',
            [$userId, $userId]
        ) as $l) {
            $id = (string) $l['user_id'];
            $dernier[$id] = max($dernier[$id] ?? '', (string) $l['dernier']);
        }
        arsort($dernier);
        $resultats = [];
        foreach ($dernier as $id => $date) {
            $nom = $this->nomActif((string) $id);
            if ($nom === null) {
                continue;
            }
            $resultats[] = ['userId' => (string) $id, 'displayName' => $nom, 'lastAt' => Dates::dbToIso($date)];
            if (count($resultats) >= self::RECENTS_MAX) {
                break;
            }
        }
        return $resultats;
    }

    /** @return list<array<string, mixed>> */
    private function collegues(string $userId): array
    {
        // Espaces partagés (clinique, école) dont je suis membre, et écoles où je suis étudiant
        $espaces = $this->db->fetchAll(
            "SELECT w.id, w.type, w.name_enc FROM workspace_members m JOIN workspaces w ON w.id = m.workspace_id
             JOIN users u ON u.id = m.user_id
             WHERE m.user_id = ? AND w.type IN ('cabinet', 'ecole')
               AND (w.totp_required_from IS NULL OR w.totp_required_from > ? OR u.totp_enabled = 1)
             UNION
             SELECT w.id, w.type, w.name_enc FROM school_students s JOIN workspaces w ON w.id = s.workspace_id
             WHERE s.user_id = ? AND w.type = 'ecole'",
            [$userId, Dates::toDb($this->clock->now()), $userId]
        );
        $resultats = [];
        foreach ($espaces as $w) {
            $espaceId = (string) $w['id'];
            $nomEspace = $this->cipher->decrypt($espaceId, 'workspaces', 'name_enc', $espaceId, (string) $w['name_enc']);
            foreach ($this->db->fetchAll(
                "SELECT m.user_id, m.role FROM workspace_members m JOIN users u ON u.id = m.user_id
                 WHERE m.workspace_id = ? AND m.user_id <> ? AND m.role IN ('responsable', 'veterinaire') AND u.status = 'active'",
                [$espaceId, $userId]
            ) as $m) {
                $id = (string) $m['user_id'];
                if (isset($resultats[$id])) {
                    continue;
                }
                $nom = $this->nomActif($id);
                if ($nom === null) {
                    continue;
                }
                $resultats[$id] = [
                    'userId' => $id,
                    'displayName' => $nom,
                    'workspace' => $nomEspace,
                    'workspaceType' => (string) $w['type'],
                    'role' => (string) $m['role'],
                ];
            }
        }
        $liste = array_values($resultats);
        usort($liste, static fn (array $a, array $b): int => strcmp(Directory::normaliser((string) $a['displayName']), Directory::normaliser((string) $b['displayName'])));
        return array_slice($liste, 0, self::COLLEGUES_MAX);
    }

    private function nomActif(string $id): ?string
    {
        $l = $this->db->fetchOne("SELECT display_name_enc FROM users WHERE id = ? AND status = 'active'", [$id]);
        return $l === null ? null : $this->cipher->decrypt(null, 'users', 'display_name_enc', $id, (string) $l['display_name_enc']);
    }
}
