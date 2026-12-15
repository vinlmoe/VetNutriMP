<?php

declare(strict_types=1);

namespace VetNutri\User;

use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Domaines d'adresse validés automatiquement (migration 0022) : une inscription dont l'adresse,
 * une fois confirmée, est de ce domaine ou d'un de ses sous-domaines devient active sans attendre
 * un administrateur (UserRepository::confirmEmail). La confirmation de l'adresse prouve que la
 * personne la lit : la règle ne vaut que pour des domaines dont on maîtrise qui reçoit une adresse
 * (école, organisme), jamais pour une messagerie ouverte à tous.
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

    public function __construct(private readonly Database $db, private readonly Clock $clock)
    {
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

    /** @return list<array{domain: string, note: ?string, createdBy: ?string, createdAt: ?string}> */
    public function list(): array
    {
        return array_map(static fn (array $l): array => [
            'domain' => (string) $l['domain'],
            'note' => $l['note'] === null ? null : (string) $l['note'],
            'createdBy' => $l['created_by'] === null ? null : (string) $l['created_by'],
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ], $this->db->fetchAll('SELECT domain, note, created_by, created_at FROM auto_validated_domains ORDER BY domain LIMIT ' . self::MAX));
    }

    /** Ajoute (ou renomme la note d') un domaine ; rend le domaine normalisé. */
    public function add(string $saisie, ?string $note, ?string $parId): string
    {
        $domaine = self::normaliser($saisie);
        $note = $note === null ? null : (trim($note) === '' ? null : mb_substr(trim($note), 0, 200));
        $existe = $this->db->fetchOne('SELECT domain FROM auto_validated_domains WHERE domain = ?', [$domaine]) !== null;
        if ($existe) {
            $this->db->execute('UPDATE auto_validated_domains SET note = ? WHERE domain = ?', [$note, $domaine]);
            return $domaine;
        }
        $nombre = (int) ($this->db->fetchOne('SELECT COUNT(*) AS n FROM auto_validated_domains')['n'] ?? 0);
        if ($nombre >= self::MAX) {
            throw new ApiException(409, 'too_many_domains', 'Trop de domaines enregistrés.');
        }
        $this->db->insert('auto_validated_domains', [
            'domain' => $domaine,
            'note' => $note,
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
}
