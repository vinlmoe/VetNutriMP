<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use DateTimeImmutable;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Annonces du site : un bandeau montré à tous pendant une période (maintenance prévue, nouveauté),
 * avant même la connexion dans la version web. Texte brut, public : jamais de lien ni de mise en
 * forme interprétée par les clients.
 */
final class SiteNotices
{
    public const KINDS = ['info', 'maintenance'];
    public const TEXTE_MAX = 500;
    /** Annonces en cours ou à venir : au-delà, le bandeau ne se lit plus. */
    public const MAX_OUVERTES = 5;
    private const DUREE_MAX_JOURS = 90;

    public function __construct(
        private readonly Database $db,
        private readonly AdminLog $adminLog,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Annonces à montrer maintenant, une maintenance d'abord.
     *
     * @return list<array<string, mixed>>
     */
    public function current(): array
    {
        if (!$this->db->tableExists('site_notices')) {
            return []; // migration 0032 pas encore appliquée
        }
        $maintenant = Dates::toDb($this->clock->now());
        return array_map(self::versTableau(...), $this->db->fetchAll(
            "SELECT * FROM site_notices WHERE starts_at <= ? AND ends_at > ? ORDER BY kind = 'maintenance' DESC, starts_at DESC, id LIMIT " . self::MAX_OUVERTES,
            [$maintenant, $maintenant]
        ));
    }

    /** @return list<array<string, mixed>> toutes les annonces, les plus récentes d'abord */
    public function list(): array
    {
        return array_map(self::versTableau(...), $this->db->fetchAll('SELECT * FROM site_notices ORDER BY starts_at DESC, id LIMIT 100'));
    }

    /** @return array<string, mixed> */
    public function create(
        string $adminId, string $nature, string $fr, ?string $en, ?string $zh, DateTimeImmutable $debut, DateTimeImmutable $fin
    ): array {
        if (!in_array($nature, self::KINDS, true)) {
            throw ApiException::validation('Nature d\'annonce inconnue.', 'kind');
        }
        $maintenant = $this->clock->now();
        if ($fin <= $debut || $fin <= $maintenant) {
            throw ApiException::validation('La fin doit suivre le début et être dans le futur.', 'endsAt');
        }
        if ($fin > $debut->modify('+' . self::DUREE_MAX_JOURS . ' days')) {
            throw ApiException::validation(sprintf('Une annonce dure au plus %d jours.', self::DUREE_MAX_JOURS), 'endsAt');
        }
        $textes = ['text_fr' => self::texte($fr, 'fr'), 'text_en' => self::texte($en, 'en'), 'text_zh' => self::texte($zh, 'zh')];
        if ($textes['text_fr'] === null) {
            throw ApiException::validation('Le texte français est obligatoire.', 'fr');
        }
        $id = Uuid::v4();
        $this->db->transaction(function () use ($id, $adminId, $nature, $textes, $debut, $fin, $maintenant): void {
            if ((int) $this->db->fetchValue('SELECT COUNT(*) FROM site_notices WHERE ends_at > ? FOR UPDATE', [Dates::toDb($maintenant)]) >= self::MAX_OUVERTES) {
                throw ApiException::conflict('too_many_notices', sprintf('%d annonces au plus en cours ou à venir : retirez-en une.', self::MAX_OUVERTES));
            }
            $this->db->insert('site_notices', $textes + [
                'id' => $id,
                'kind' => $nature,
                'starts_at' => Dates::toDb($debut),
                'ends_at' => Dates::toDb($fin),
                'created_by' => $adminId,
                'created_at' => Dates::toDb($maintenant),
            ]);
            $this->adminLog->record($adminId, 'notice_create', 'notice', $id, ['kind' => $nature]);
        });
        return self::versTableau($this->db->fetchOne('SELECT * FROM site_notices WHERE id = ?', [$id]) ?? []);
    }

    public function delete(string $adminId, string $id): void
    {
        $this->db->transaction(function () use ($adminId, $id): void {
            if (!Uuid::isValid($id) || $this->db->execute('DELETE FROM site_notices WHERE id = ?', [$id]) === 0) {
                throw ApiException::notFound('notice_not_found', 'Annonce introuvable.');
            }
            $this->adminLog->record($adminId, 'notice_delete', 'notice', $id);
        });
    }

    private static function texte(?string $texte, string $champ): ?string
    {
        $texte = trim((string) preg_replace('/\s+/u', ' ', (string) $texte));
        if ($texte === '') {
            return null;
        }
        if (mb_strlen($texte) > self::TEXTE_MAX || preg_match('/[\x00-\x1F\x7F]/u', $texte)) {
            throw ApiException::validation(sprintf('Texte trop long (%d caractères au plus).', self::TEXTE_MAX), $champ);
        }
        return $texte;
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private static function versTableau(array $l): array
    {
        return [
            'id' => (string) $l['id'],
            'kind' => (string) $l['kind'],
            'fr' => (string) $l['text_fr'],
            'en' => $l['text_en'] === null ? null : (string) $l['text_en'],
            'zh' => $l['text_zh'] === null ? null : (string) $l['text_zh'],
            'startsAt' => Dates::dbToIso((string) $l['starts_at']),
            'endsAt' => Dates::dbToIso((string) $l['ends_at']),
        ];
    }
}
