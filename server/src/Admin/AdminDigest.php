<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use DateTimeImmutable;
use DateTimeZone;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\MailTemplates;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\User\UserRepository;

/**
 * Résumé quotidien des administrateurs du site : ce qui attend une décision et les alertes du
 * serveur, par courriel. Des nombres et des anciennetés seulement : ni nom, ni adresse, ni
 * organisation (un courriel n'est pas chiffré).
 *
 * Envoyé par la tâche planifiée, une fois par jour et par administrateur, au premier passage après
 * HEURE ; rien ne part quand il n'y a rien à faire. Chacun le coupe pour lui-même
 * (users.admin_digest = none).
 */
final class AdminDigest
{
    public const PREFERENCES = ['daily', 'none'];

    private const FUSEAU = 'Europe/Paris';
    private const HEURE = 7;

    /** Files qui attendent une décision ; les changements à publier s'y ajoutent sans déclencher l'envoi. */
    private const DECISIONS = ['accounts', 'professionRequests', 'workspaceRequests', 'proposals'];

    /** Simple précaution, sans rien à faire aujourd'hui : ne justifie pas un courriel par jour. */
    private const ALERTES_TUES = ['single_admin'];

    /** Citées dans un résumé qui part, sans le déclencher : rien ne presse, et elles durent. */
    private const ALERTES_JOINTES = ['closure_requested', 'restore_test_due'];

    public function __construct(
        private readonly Database $db,
        private readonly SiteStatistics $statistics,
        private readonly ServerStatus $status,
        private readonly UserRepository $users,
        private readonly Mailer $mailer,
        private readonly MailTemplates $templates,
        private readonly Clock $clock,
    ) {
    }

    /** @return array{mail: string, lastSentAt: string|null}|null null : migration 0029 pas encore appliquée */
    public function preference(string $userId): ?array
    {
        if (!$this->disponible()) {
            return null;
        }
        $l = $this->db->fetchOne('SELECT admin_digest, admin_digest_at FROM users WHERE id = ?', [$userId]) ?? [];
        return [
            'mail' => (string) ($l['admin_digest'] ?? 'daily'),
            'lastSentAt' => Dates::dbToIso(isset($l['admin_digest_at']) ? (string) $l['admin_digest_at'] : null),
        ];
    }

    /** @return array{mail: string, lastSentAt: string|null}|null */
    public function setPreference(string $userId, string $preference): ?array
    {
        if (!in_array($preference, self::PREFERENCES, true)) {
            throw ApiException::validation('Choix inconnu.', 'mail');
        }
        if ($this->disponible()) {
            $this->db->execute('UPDATE users SET admin_digest = ? WHERE id = ?', [$preference, $userId]);
        }
        return $this->preference($userId);
    }

    /** Envoie le résumé du jour à qui ne l'a pas encore reçu ; rend le nombre de courriels partis. */
    public function send(): int
    {
        $maintenant = $this->clock->now();
        $local = $maintenant->setTimezone(new DateTimeZone(self::FUSEAU));
        if ((int) $local->format('G') < self::HEURE || !$this->disponible()) {
            return 0;
        }
        $debutDuJour = Dates::toDb($local->setTime(0, 0)->setTimezone(new DateTimeZone('UTC')));
        $destinataires = $this->db->fetchAll(
            "SELECT id, admin_digest_at FROM users
             WHERE role = 'admin' AND status = 'active' AND admin_digest = 'daily'
               AND (admin_digest_at IS NULL OR admin_digest_at < ?)",
            [$debutDuJour]
        );
        if ($destinataires === []) {
            return 0;
        }
        $files = $this->statistics->pending();
        $alertes = array_values(array_filter(
            $this->status->alerts(),
            static fn (array $a): bool => !in_array($a['code'], self::ALERTES_TUES, true)
        ));
        $decisions = array_sum(array_map(static fn (string $f): int => $files[$f]['count'], self::DECISIONS));
        $declenchent = array_filter($alertes, static fn (array $a): bool => !in_array($a['code'], self::ALERTES_JOINTES, true));
        if ($decisions === 0 && $declenchent === []) {
            return 0;
        }
        $lignes = $this->lignes($files, $maintenant);
        $envoyes = 0;
        foreach ($destinataires as $l) {
            $id = (string) $l['id'];
            // Noté avant l'envoi : deux passages simultanés n'envoient pas deux fois.
            if ($this->db->execute(
                'UPDATE users SET admin_digest_at = ? WHERE id = ? AND (admin_digest_at IS NULL OR admin_digest_at < ?)',
                [Dates::toDb($maintenant), $id, $debutDuJour]
            ) !== 1) {
                continue;
            }
            try {
                $compte = $this->users->requireById($id);
                $this->mailer->send($this->templates->adminDigest($compte->email, $compte->displayName, $lignes, $alertes));
                $envoyes++;
            } catch (\RuntimeException $e) {
                Log::warning('résumé quotidien : courriel non envoyé (' . $e::class . ')');
                // Réessayé au prochain passage.
                $this->db->execute('UPDATE users SET admin_digest_at = ? WHERE id = ?', [$l['admin_digest_at'], $id]);
            }
        }
        return $envoyes;
    }

    /**
     * @param array<string, array{count: int, oldestAt: string|null}> $files
     * @return list<array{code: string, count: int, days: int}>
     */
    private function lignes(array $files, DateTimeImmutable $maintenant): array
    {
        $lignes = [];
        foreach ([...self::DECISIONS, 'catalogChanges'] as $code) {
            if ($files[$code]['count'] === 0) {
                continue;
            }
            $ancien = $files[$code]['oldestAt'];
            $lignes[] = [
                'code' => $code,
                'count' => $files[$code]['count'],
                'days' => $ancien === null ? 0
                    : max(0, intdiv($maintenant->getTimestamp() - (new DateTimeImmutable($ancien))->getTimestamp(), 86400)),
            ];
        }
        return $lignes;
    }

    private function disponible(): bool
    {
        return $this->db->fetchAll("SHOW COLUMNS FROM users LIKE 'admin_digest'") !== [];
    }
}
