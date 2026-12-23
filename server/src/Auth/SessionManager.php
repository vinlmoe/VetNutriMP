<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Tokens;

/**
 * Sessions côté serveur.
 *
 * Le cookie « __Host-vn_session » (HttpOnly, Secure, SameSite=Strict, Path=/)
 * porte un jeton aléatoire de 32 octets ; la table ne garde que son empreinte
 * SHA-256. Expiration après 30 min d'inactivité et 12 h au plus après la
 * création. Session durable (application installée qui demande à rester
 * connectée) : 30 jours d'inactivité, 90 jours au plus ; sa validation par
 * double authentification ne vaut que la durée d'une session ordinaire, après
 * quoi les routes d'administration redemandent une connexion. Chaque session a son jeton CSRF (en-tête X-CSRF-Token des requêtes
 * d'écriture) et un drapeau totp_verified (double authentification faite).
 *
 * Connexion : start() avec l'ancien jeton éventuel, qui est détruit
 * (régénération : un jeton fixé avant la connexion ne sert à rien).
 */
final class SessionManager
{
    public const COOKIE_NAME = '__Host-vn_session';

    /** Secondes pendant lesquelles la double authentification d'une session durable vaut (12 h). */
    public const TOTP_DURABLE = 43200;
    /** Secondes entre deux écritures de la dernière activité d'une session. */
    private const PAS_ACTIVITE = 60;

    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
        private readonly int $inactiviteMax = 1800,
        private readonly int $dureeMax = 43200,
        private readonly int $inactiviteMaxDurable = 2592000,
        private readonly int $dureeMaxDurable = 7776000,
    ) {
    }

    /**
     * Ouvre une session pour un utilisateur.
     *
     * @param string|null $ancienJeton jeton du cookie présent avant la connexion (détruit)
     * @param bool $durable session durable d'une application installée
     * @return array{0: Session, 1: string} la session et le jeton brut à poser en cookie
     */
    public function start(string $userId, bool $totpVerified = false, ?string $ancienJeton = null, bool $durable = false): array
    {
        if ($ancienJeton !== null && $ancienJeton !== '') {
            $this->destroy($ancienJeton);
        }
        $jeton = Tokens::random(32);
        $maintenant = $this->clock->now();
        $session = new Session(
            Tokens::hash($jeton),
            $userId,
            bin2hex(random_bytes(32)),
            $totpVerified,
            $maintenant,
            $maintenant,
            $maintenant->modify('+' . ($durable ? $this->dureeMaxDurable : $this->dureeMax) . ' seconds'),
            $durable,
        );
        $this->db->insert('sessions', [
            'id' => $session->id,
            'user_id' => $userId,
            'csrf_token' => $session->csrfToken,
            'totp_verified' => $totpVerified ? 1 : 0,
            'persistent' => $durable ? 1 : 0,
            'created_at' => Dates::toDb($maintenant),
            'last_seen_at' => Dates::toDb($maintenant),
            'expires_at' => Dates::toDb($session->expiresAt),
        ]);
        return [$session, $jeton];
    }

    /**
     * Reprend la session d'un jeton de cookie. Null si inconnue ou expirée
     * (une session expirée est supprimée). Prolonge l'inactivité.
     */
    public function resume(?string $jeton): ?Session
    {
        if ($jeton === null || $jeton === '' || strlen($jeton) > 128) {
            return null;
        }
        $id = Tokens::hash($jeton);
        $ligne = $this->db->fetchOne('SELECT * FROM sessions WHERE id = ?', [$id]);
        if ($ligne === null) {
            return null;
        }
        $session = self::versSession($ligne);
        $maintenant = $this->clock->now();
        if ($this->estExpiree($session, $maintenant)) {
            $this->db->execute('DELETE FROM sessions WHERE id = ?', [$id]);
            return null;
        }
        // La dernière activité se note au plus une fois par minute : une écriture (et son
        // verrou de ligne) de moins sur presque toutes les requêtes, sans effet sur les délais
        // d'inactivité, comptés en dizaines de minutes au moins.
        if ($maintenant->getTimestamp() - $session->lastSeenAt->getTimestamp() >= self::PAS_ACTIVITE) {
            $this->db->execute('UPDATE sessions SET last_seen_at = ? WHERE id = ?', [Dates::toDb($maintenant), $id]);
        }
        return new Session(
            $session->id,
            $session->userId,
            $session->csrfToken,
            $this->totpEncoreValable($session, $maintenant),
            $session->createdAt,
            $maintenant,
            $session->expiresAt,
            $session->persistent,
        );
    }

    /**
     * La double authentification d'une session durable ne vaut que la durée d'une session
     * ordinaire : passé ce délai, la session sert encore (synchronisation) mais plus aux
     * routes qui exigent le second facteur.
     */
    private function totpEncoreValable(Session $session, \DateTimeImmutable $maintenant): bool
    {
        if (!$session->totpVerified || !$session->persistent) {
            return $session->totpVerified;
        }
        // Durée propre, indépendante de session.absolute_timeout : une configuration qui
        // allonge les sessions web n'allonge pas la validité du second facteur.
        return $maintenant->getTimestamp() - $session->createdAt->getTimestamp() < min($this->dureeMax, self::TOTP_DURABLE);
    }

    /** Vérifie le jeton CSRF envoyé (comparaison à temps constant). */
    public function verifyCsrf(Session $session, ?string $jetonEnvoye): bool
    {
        return $jetonEnvoye !== null && $jetonEnvoye !== '' && hash_equals($session->csrfToken, $jetonEnvoye);
    }

    /** Marque la session comme validée par la double authentification. */
    public function markTotpVerified(Session $session): Session
    {
        $this->db->execute('UPDATE sessions SET totp_verified = 1 WHERE id = ?', [$session->id]);
        return new Session(
            $session->id,
            $session->userId,
            $session->csrfToken,
            true,
            $session->createdAt,
            $session->lastSeenAt,
            $session->expiresAt,
            $session->persistent,
        );
    }

    /** Déconnexion : supprime la session d'un jeton de cookie. */
    public function destroy(string $jeton): void
    {
        $this->db->execute('DELETE FROM sessions WHERE id = ?', [Tokens::hash($jeton)]);
    }

    public function destroyById(string $sessionId): void
    {
        $this->db->execute('DELETE FROM sessions WHERE id = ?', [$sessionId]);
    }

    /**
     * Supprime toutes les sessions d'un utilisateur (changement de mot de
     * passe, compte désactivé…), sauf éventuellement la session courante.
     *
     * @return int nombre de sessions supprimées
     */
    public function destroyAllForUser(string $userId, ?string $saufSessionId = null): int
    {
        if ($saufSessionId !== null) {
            return $this->db->execute('DELETE FROM sessions WHERE user_id = ? AND id <> ?', [$userId, $saufSessionId]);
        }
        return $this->db->execute('DELETE FROM sessions WHERE user_id = ?', [$userId]);
    }

    /**
     * Sessions encore ouvertes d'un compte, la plus récente d'abord : dates seulement (ni jeton, ni
     * empreinte, ni adresse réseau).
     *
     * @return list<array{createdAt: string|null, lastSeenAt: string|null, persistent: bool}>
     */
    public function openForUser(string $userId): array
    {
        $maintenant = $this->clock->now();
        return array_map(static fn (array $l): array => [
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'lastSeenAt' => Dates::dbToIso((string) $l['last_seen_at']),
            'persistent' => (bool) $l['persistent'],
        ], $this->db->fetchAll(
            'SELECT created_at, last_seen_at, persistent FROM sessions WHERE user_id = ? AND expires_at > ?
                AND last_seen_at > IF(persistent = 1, ?, ?) ORDER BY last_seen_at DESC LIMIT 50',
            [
                $userId,
                Dates::toDb($maintenant),
                Dates::toDb($maintenant->modify('-' . $this->inactiviteMaxDurable . ' seconds')),
                Dates::toDb($maintenant->modify('-' . $this->inactiviteMax . ' seconds')),
            ]
        ));
    }

    /** Purge des sessions expirées (tâche planifiée). */
    public function purgeExpired(): int
    {
        $maintenant = $this->clock->now();
        return $this->db->execute(
            'DELETE FROM sessions WHERE expires_at <= ?
                OR (persistent = 0 AND last_seen_at <= ?) OR (persistent = 1 AND last_seen_at <= ?)',
            [
                Dates::toDb($maintenant),
                Dates::toDb($maintenant->modify('-' . $this->inactiviteMax . ' seconds')),
                Dates::toDb($maintenant->modify('-' . $this->inactiviteMaxDurable . ' seconds')),
            ]
        );
    }

    /** Valeur d'en-tête Set-Cookie qui pose le jeton de session. */
    public function cookieHeader(string $jeton, bool $durable = false): string
    {
        $duree = $durable ? $this->dureeMaxDurable : $this->dureeMax;
        return sprintf(
            '%s=%s; Path=/; Max-Age=%d; Secure; HttpOnly; SameSite=Strict',
            self::COOKIE_NAME,
            $jeton,
            $duree
        );
    }

    /** Valeur d'en-tête Set-Cookie qui efface le cookie de session. */
    public function clearCookieHeader(): string
    {
        return self::COOKIE_NAME . '=; Path=/; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Secure; HttpOnly; SameSite=Strict';
    }

    private function estExpiree(Session $session, \DateTimeImmutable $maintenant): bool
    {
        return $maintenant >= $session->expiresAt
            || $maintenant->getTimestamp() - $session->lastSeenAt->getTimestamp()
                >= ($session->persistent ? $this->inactiviteMaxDurable : $this->inactiviteMax);
    }

    /** @param array<string, mixed> $ligne */
    private static function versSession(array $ligne): Session
    {
        return new Session(
            (string) $ligne['id'],
            (string) $ligne['user_id'],
            (string) $ligne['csrf_token'],
            (bool) $ligne['totp_verified'],
            Dates::fromDb((string) $ligne['created_at']),
            Dates::fromDb((string) $ligne['last_seen_at']),
            Dates::fromDb((string) $ligne['expires_at']),
            (bool) ($ligne['persistent'] ?? false),
        );
    }
}
