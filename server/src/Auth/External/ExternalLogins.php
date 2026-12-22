<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Connexions par un fournisseur d'identité (tables external_logins et user_identities, migration
 * 0026). Étapes d'une connexion :
 *
 *  1. start : la demande (state, nonce) est notée, liée à celui qui la fait — cookie du
 *     navigateur (web) ou empreinte du secret de l'application installée (app) ;
 *  2. callback : le fournisseur renvoie le jeton d'identité, vérifié (IdTokenVerifier) ; l'identité
 *     est gardée chiffrée. Web : un ticket à usage unique est rendu à la page. Application : la
 *     page du navigateur montre le code affiché par l'application et demande une confirmation
 *     (sans elle, quiconque ferait ouvrir son lien de connexion à un tiers recevrait la session
 *     de ce tiers) ;
 *  3. complete (ExternalLoginController) : la page ou l'application présente son ticket ou son
 *     secret et reçoit la session.
 */
final class ExternalLogins
{
    /** Durée d'une connexion en cours. */
    public const DUREE = 600;

    public const COOKIE_NAME = '__Host-vn_external';

    /**
     * « Fournisseur » du site lui-même : l'application se connecte avec la session ouverte dans le
     * navigateur (page /connecter-application), sans Google ni Apple. Jamais lié à un compte.
     */
    public const SITE = 'vetnutri';

    /** @var array<string, Provider> */
    private array $fournisseurs = [];

    /** @param array<string, string|null> $clientIds fournisseur => identifiant client (null : désactivé) */
    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly BlindIndex $blindIndex,
        private readonly IdTokenVerifier $verifier,
        private readonly Clock $clock,
        array $clientIds,
    ) {
        foreach (Provider::ALL as $nom) {
            $fournisseur = Provider::configured($nom, $clientIds[$nom] ?? null);
            if ($fournisseur !== null) {
                $this->fournisseurs[$nom] = $fournisseur;
            }
        }
    }

    /** @return list<string> fournisseurs configurés */
    public function providers(): array
    {
        return array_keys($this->fournisseurs);
    }

    public function provider(string $nom): Provider
    {
        return $this->fournisseurs[$nom] ?? throw ApiException::notFound('external_provider_unavailable', 'Ce mode de connexion n\'est pas proposé par ce serveur.');
    }

    /**
     * Note une demande et renvoie l'adresse du fournisseur. Web : $lien = jeton du cookie à poser
     * (créé ici) ; application : $lien = empreinte SHA-256 (hex) de son secret.
     *
     * @return array{url: string, cookie: string|null}
     */
    public function start(string $nom, string $mode, ?string $empreinteSecret, string $redirectUri): array
    {
        $fournisseur = $nom === self::SITE && $mode === 'app' ? null : $this->provider($nom);
        $cookie = null;
        if ($mode === 'web') {
            $cookie = self::aleatoire();
            $lien = hash('sha256', $cookie);
        } else {
            if ($empreinteSecret === null || !preg_match('/^[0-9a-f]{64}$/', $empreinteSecret)) {
                throw ApiException::validation('Empreinte du secret de l\'application invalide.', 'handoff');
            }
            $lien = $empreinteSecret;
        }
        $state = self::aleatoire();
        $nonce = self::aleatoire();
        $maintenant = $this->clock->now();
        try {
            $this->db->insert('external_logins', [
                'id' => hash('sha256', $state),
                'provider' => $nom,
                'mode' => $mode,
                'nonce' => $nonce,
                'binding_hash' => $lien,
                'status' => 'started',
                'created_at' => Dates::toDb($maintenant),
                'expires_at' => Dates::toDb($maintenant->modify('+' . self::DUREE . ' seconds')),
            ]);
        } catch (\PDOException $e) {
            if (Database::isDuplicateKey($e)) {
                throw ApiException::conflict('external_login_exists', 'Cette connexion est déjà commencée : relancez-la depuis l\'application.');
            }
            throw $e;
        }
        // Page du site : l'empreinte du secret est dans l'ancre (jamais dans les journaux)
        return ['url' => $fournisseur === null ? $redirectUri . '#h=' . $lien : $fournisseur->authorizationUrl($redirectUri, $state, $nonce), 'cookie' => $cookie];
    }

    /**
     * Retour du fournisseur : vérifie le jeton et garde l'identité. Renvoie le mode de la demande
     * et le jeton à remettre (ticket de la page web, ou jeton du bouton de confirmation de la page
     * de l'application, avec le code de contrôle).
     *
     * @param string|null $nomFourni nom transmis par Apple à la première autorisation (non signé)
     * @return array{mode: string, token: string, code: string|null}
     */
    public function callback(string $nom, string $state, string $jeton, ?string $nomFourni): array
    {
        $fournisseur = $this->provider($nom);
        $id = hash('sha256', $state);
        $ligne = $this->db->fetchOne('SELECT * FROM external_logins WHERE id = ?', [$id]);
        if ($ligne === null || $ligne['provider'] !== $nom || $ligne['status'] !== 'started' || $this->expiree($ligne)) {
            throw ApiException::gone('external_login_expired', 'Cette connexion a expiré : recommencez.');
        }
        $revendications = $this->verifier->verify($fournisseur, $jeton, (string) $ligne['nonce']);
        if ($revendications === null) {
            throw ApiException::unauthorized('external_login_invalid', 'Le fournisseur d\'identité n\'a pas confirmé votre identité.');
        }
        $email = is_string($revendications['email'] ?? null) ? trim($revendications['email']) : null;
        $verifiee = in_array($revendications['email_verified'] ?? false, [true, 'true'], true)
            && self::adresseGarantie($nom, $email, $revendications);
        $nomPropose = is_string($revendications['name'] ?? null) ? $revendications['name'] : $nomFourni;
        $identite = json_encode([
            'email' => $email !== null && filter_var($email, FILTER_VALIDATE_EMAIL) !== false ? $email : null,
            'emailVerified' => $verifiee,
            'name' => $nomPropose !== null ? mb_substr(trim($nomPropose), 0, 200) : null,
        ], JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR);
        $remis = self::aleatoire();
        $modifiees = $this->db->execute(
            'UPDATE external_logins SET status = ?, subject_bidx = ?, identity_enc = ?, ticket_hash = ? WHERE id = ? AND status = ?',
            [
                $ligne['mode'] === 'web' ? 'authenticated' : 'unconfirmed',
                $this->sujet($nom, (string) $revendications['sub']),
                $this->cipher->encrypt(null, 'external_logins', 'identity_enc', $id, $identite),
                hash('sha256', $remis),
                $id,
                'started',
            ]
        );
        if ($modifiees !== 1) {
            throw ApiException::gone('external_login_expired', 'Cette connexion a expiré : recommencez.');
        }
        return [
            'mode' => (string) $ligne['mode'],
            'token' => $remis,
            'code' => $ligne['mode'] === 'app' ? self::codeDeControle((string) $ligne['binding_hash']) : null,
        ];
    }

    /**
     * Google ne garantit l'adresse que pour ses propres boîtes (gmail.com) ou pour un domaine
     * qu'il administre (revendication hd). Un compte Google créé sur une adresse tierce garde
     * « email_verified » après que l'adresse a été retirée ou réattribuée : elle ne vaut alors
     * ni liaison à un compte, ni adresse confirmée.
     *
     * @param array<string, mixed> $revendications
     */
    private static function adresseGarantie(string $fournisseur, ?string $email, array $revendications): bool
    {
        if ($fournisseur !== Provider::GOOGLE) {
            return true;
        }
        if ($email === null) {
            return false;
        }
        $domaine = strtolower((string) substr($email, (int) strrpos($email, '@') + 1));
        if (in_array($domaine, ['gmail.com', 'googlemail.com'], true)) {
            return true;
        }
        $hd = $revendications['hd'] ?? null;
        return is_string($hd) && $hd !== '' && strtolower($hd) === $domaine;
    }

    /** Essais de code au plus sur la page de confirmation, après quoi la demande est close. */
    public const ESSAIS_CODE = 5;

    /**
     * Confirmation, sur la page du navigateur, de la connexion de l'application : la personne
     * SAISIT le code que son application affiche. Un lien de connexion reçu d'un tiers ne se
     * confirme donc pas d'un clic : sans l'application devant soi, on n'a pas le code.
     *
     * @return string 'ok', 'code' (code faux, on peut réessayer) ou 'expire'
     */
    public function confirmApp(string $jeton, string $code): string
    {
        $maintenant = Dates::toDb($this->clock->now());
        $empreinte = hash('sha256', $jeton);
        $ligne = $this->db->fetchOne(
            "SELECT id, binding_hash, code_attempts FROM external_logins WHERE ticket_hash = ? AND mode = 'app' AND status = 'unconfirmed' AND expires_at > ?",
            [$empreinte, $maintenant]
        );
        if ($ligne === null) {
            return 'expire';
        }
        $refus = $this->codeRefuse($ligne, $code);
        if ($refus !== null) {
            return $refus;
        }
        return $this->db->execute(
            "UPDATE external_logins SET status = 'authenticated' WHERE id = ? AND status = 'unconfirmed' AND expires_at > ?",
            [(string) $ligne['id'], $maintenant]
        ) === 1 ? 'ok' : 'expire';
    }

    /**
     * Connexion de l'application par la session ouverte dans le navigateur : le titulaire du
     * compte SAISIT le code affiché par son application, comme pour confirmApp.
     *
     * @param bool $totpVerifie la session du navigateur a passé la double authentification
     * @return string 'ok', 'code' (code faux, on peut réessayer) ou 'expire'
     */
    public function approveApp(string $empreinteSecret, string $code, string $userId, bool $totpVerifie): string
    {
        $maintenant = Dates::toDb($this->clock->now());
        $ligne = $this->db->fetchOne(
            "SELECT id, binding_hash, code_attempts FROM external_logins
             WHERE binding_hash = ? AND provider = ? AND mode = 'app' AND status = 'started' AND expires_at > ?",
            [$empreinteSecret, self::SITE, $maintenant]
        );
        if ($ligne === null) {
            return 'expire';
        }
        $refus = $this->codeRefuse($ligne, $code);
        if ($refus !== null) {
            return $refus;
        }
        $id = (string) $ligne['id'];
        $identite = json_encode(['userId' => $userId, 'totpVerified' => $totpVerifie], JSON_THROW_ON_ERROR);
        return $this->db->execute(
            "UPDATE external_logins SET status = 'authenticated', subject_bidx = ?, identity_enc = ? WHERE id = ? AND status = 'started' AND expires_at > ?",
            [$this->sujet(self::SITE, $userId), $this->cipher->encrypt(null, 'external_logins', 'identity_enc', $id, $identite), $id, $maintenant]
        ) === 1 ? 'ok' : 'expire';
    }

    /**
     * Null si le code saisi est celui de l'application ; sinon 'code', ou 'expire' après
     * ESSAIS_CODE essais (la demande est alors close).
     *
     * @param array<string, mixed> $ligne
     */
    private function codeRefuse(array $ligne, string $code): ?string
    {
        $saisi = strtoupper((string) preg_replace('/[^0-9A-Za-z]/', '', $code));
        $attendu = str_replace('-', '', self::codeDeControle((string) $ligne['binding_hash']));
        if (hash_equals($attendu, $saisi)) {
            return null;
        }
        $this->db->execute('UPDATE external_logins SET code_attempts = code_attempts + 1 WHERE id = ?', [(string) $ligne['id']]);
        if ((int) $ligne['code_attempts'] + 1 >= self::ESSAIS_CODE) {
            $this->db->execute("UPDATE external_logins SET status = 'used' WHERE id = ? AND status IN ('started', 'unconfirmed')", [(string) $ligne['id']]);
            return 'expire';
        }
        return 'code';
    }

    /**
     * Identités liées à un compte.
     *
     * @return list<array{provider: string, linkedAt: string, lastUsedAt: string|null}>
     */
    public function identitiesOf(string $userId): array
    {
        return array_map(static fn (array $l): array => [
            'provider' => (string) $l['provider'],
            'linkedAt' => Dates::dbToIso((string) $l['created_at']),
            'lastUsedAt' => $l['last_used_at'] === null ? null : Dates::dbToIso((string) $l['last_used_at']),
        ], $this->db->fetchAll('SELECT provider, created_at, last_used_at FROM user_identities WHERE user_id = ? ORDER BY created_at', [$userId]));
    }

    /** Retire les identités liées à un compte (une seule si $provider est donné) ; leur nombre. */
    public function unlink(string $userId, ?string $provider = null): int
    {
        if ($provider === null) {
            // Mot de passe réinitialisé : une application approuvée mais pas encore connectée ne l'est plus
            $this->db->execute('DELETE FROM external_logins WHERE provider = ? AND subject_bidx = ?', [self::SITE, $this->sujet(self::SITE, $userId)]);
        }
        return $provider === null
            ? $this->db->execute('DELETE FROM user_identities WHERE user_id = ?', [$userId])
            : $this->db->execute('DELETE FROM user_identities WHERE user_id = ? AND provider = ?', [$userId, $provider]);
    }

    /**
     * Connexion authentifiée présentée par la page (ticket + cookie du navigateur) ou par
     * l'application (secret). 409 external_login_pending tant que l'application attend le retour
     * du fournisseur ou la confirmation ; 410 si elle a expiré ou déjà servi.
     *
     * @return array{id: string, provider: string, mode: string, subject: string, email: string|null, emailVerified: bool, name: string|null, userId: string|null, totpVerified: bool}
     */
    public function authenticated(?string $ticket, ?string $cookie, ?string $secret): array
    {
        if ($secret !== null) {
            $ligne = $this->db->fetchOne("SELECT * FROM external_logins WHERE binding_hash = ? AND mode = 'app'", [hash('sha256', $secret)]);
        } elseif ($ticket !== null) {
            $ligne = $this->db->fetchOne("SELECT * FROM external_logins WHERE ticket_hash = ? AND mode = 'web'", [hash('sha256', $ticket)]);
            // Le ticket ne vaut que dans le navigateur qui a commencé la connexion : un lien de
            // retour transmis à un tiers ne le connecte pas au compte de son auteur.
            if ($ligne !== null && ($cookie === null || !hash_equals((string) $ligne['binding_hash'], hash('sha256', $cookie)))) {
                $ligne = null;
            }
        } else {
            throw ApiException::validation('Ticket de connexion absent.', 'ticket');
        }
        if ($ligne === null || $ligne['status'] === 'used' || $this->expiree($ligne)) {
            throw ApiException::gone('external_login_expired', 'Cette connexion a expiré : recommencez.');
        }
        if ($ligne['status'] !== 'authenticated') {
            throw ApiException::conflict('external_login_pending', 'Terminez la connexion dans le navigateur.');
        }
        $identite = json_decode($this->cipher->decrypt(null, 'external_logins', 'identity_enc', (string) $ligne['id'], (string) $ligne['identity_enc']), true);
        return [
            'id' => (string) $ligne['id'],
            'provider' => (string) $ligne['provider'],
            'mode' => (string) $ligne['mode'],
            'subject' => (string) $ligne['subject_bidx'],
            'email' => is_array($identite) && is_string($identite['email'] ?? null) ? $identite['email'] : null,
            'emailVerified' => is_array($identite) && ($identite['emailVerified'] ?? false) === true,
            'name' => is_array($identite) && is_string($identite['name'] ?? null) ? $identite['name'] : null,
            // Seulement une connexion par le site (approveApp)
            'userId' => $ligne['provider'] === self::SITE && is_array($identite) && is_string($identite['userId'] ?? null) ? $identite['userId'] : null,
            'totpVerified' => $ligne['provider'] === self::SITE && is_array($identite) && ($identite['totpVerified'] ?? false) === true,
        ];
    }

    /** Marque la connexion comme utilisée ; faux si une autre requête l'a déjà prise. */
    public function consume(string $id): bool
    {
        return $this->db->execute("UPDATE external_logins SET status = 'used' WHERE id = ? AND status = 'authenticated'", [$id]) === 1;
    }

    /** Compte lié à l'identité, s'il y en a un. */
    public function userIdFor(string $provider, string $sujet): ?string
    {
        $id = $this->db->fetchValue('SELECT user_id FROM user_identities WHERE provider = ? AND subject_bidx = ?', [$provider, $sujet]);
        return is_string($id) ? $id : null;
    }

    /** Lie l'identité au compte (sans effet si elle l'est déjà). */
    public function link(string $userId, string $provider, string $sujet, ?string $email): void
    {
        $id = Uuid::v4();
        $maintenant = Dates::toDb($this->clock->now());
        $this->db->execute(
            'INSERT INTO user_identities (id, user_id, provider, subject_bidx, email_enc, created_at, last_used_at)
             VALUES (?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE last_used_at = VALUES(last_used_at)',
            [$id, $userId, $provider, $sujet, $this->cipher->encryptNullable(null, 'user_identities', 'email_enc', $id, $email), $maintenant, $maintenant]
        );
    }

    public function touch(string $provider, string $sujet): void
    {
        $this->db->execute(
            'UPDATE user_identities SET last_used_at = ? WHERE provider = ? AND subject_bidx = ?',
            [Dates::toDb($this->clock->now()), $provider, $sujet]
        );
    }

    /**
     * Identités liées au compte (export du compte).
     *
     * @return list<array{provider: string, email: string|null, createdAt: string|null, lastUsedAt: string|null}>
     */
    public function identities(string $userId): array
    {
        return array_map(fn (array $l): array => [
            'provider' => (string) $l['provider'],
            'email' => $this->cipher->decryptNullable(null, 'user_identities', 'email_enc', (string) $l['id'], $l['email_enc'] === null ? null : (string) $l['email_enc']),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'lastUsedAt' => Dates::dbToIso($l['last_used_at'] === null ? null : (string) $l['last_used_at']),
        ], $this->db->fetchAll('SELECT * FROM user_identities WHERE user_id = ? ORDER BY created_at', [$userId]));
    }

    /** Retire les connexions échues ou terminées. */
    public function purge(): int
    {
        return $this->db->execute('DELETE FROM external_logins WHERE expires_at <= ?', [Dates::toDb($this->clock->now())]);
    }

    /**
     * Code de contrôle montré par l'application et par la page du navigateur : « A1B2-C3D4 »,
     * dérivé de l'empreinte du secret de l'application (même calcul côté client).
     */
    public static function codeDeControle(string $empreinteSecret): string
    {
        $h = strtoupper(substr(hash('sha256', 'vetnutri-code:' . $empreinteSecret), 0, 8));
        return substr($h, 0, 4) . '-' . substr($h, 4, 4);
    }

    public function cookieHeader(string $jeton): string
    {
        return sprintf('%s=%s; Path=/; Max-Age=%d; Secure; HttpOnly; SameSite=Lax', self::COOKIE_NAME, $jeton, self::DUREE);
    }

    public function clearCookieHeader(): string
    {
        return self::COOKIE_NAME . '=; Path=/; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Secure; HttpOnly; SameSite=Lax';
    }

    private function sujet(string $provider, string $sub): string
    {
        return $this->blindIndex->compute('external_subject', $provider . ':' . $sub);
    }

    /** @param array<string, mixed> $ligne */
    private function expiree(array $ligne): bool
    {
        return Dates::fromDb((string) $ligne['expires_at']) <= $this->clock->now();
    }

    private static function aleatoire(): string
    {
        return rtrim(strtr(base64_encode(random_bytes(32)), '+/', '-_'), '=');
    }
}
