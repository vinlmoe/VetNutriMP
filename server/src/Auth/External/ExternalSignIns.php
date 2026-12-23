<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Tokens;

/**
 * Connexions externes en cours (table external_sign_ins), 10 minutes au plus :
 *  1. start() au départ vers le fournisseur : état, nonce et vérificateur PKCE, liés au navigateur
 *     (empreinte du cookie __Host-vn_oauth) ;
 *  2. forCallback() puis recordIdentity() au retour : l'identité vérifiée est notée (chiffrée) et
 *     un ticket est remis à la page ;
 *  3. byTicket() puis complete() quand la page termine la connexion (une seule fois).
 */
final class ExternalSignIns
{
    public const DUREE = 600;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
    ) {
    }

    /** @return array{state: string, nonce: string, verifier: string} */
    public function start(string $provider, string $intent, string $jetonNavigateur): array
    {
        $state = Tokens::random(32);
        $nonce = Tokens::random(24);
        $verifier = Tokens::random(48);
        $maintenant = $this->clock->now();
        $this->db->insert('external_sign_ins', [
            'state_hash' => Tokens::hash($state),
            'browser_hash' => Tokens::hash($jetonNavigateur),
            'provider' => $provider,
            'intent' => $intent,
            'nonce' => $nonce,
            'code_verifier' => $verifier,
            'created_at' => Dates::toDb($maintenant),
            'expires_at' => Dates::toDb($maintenant->modify('+' . self::DUREE . ' seconds')),
        ]);
        return ['state' => $state, 'nonce' => $nonce, 'verifier' => $verifier];
    }

    /**
     * Connexion qui attend le retour du fournisseur pour cet état ET ce navigateur.
     *
     * @return array<string, mixed>|null
     */
    public function forCallback(string $provider, ?string $state, ?string $jetonNavigateur): ?array
    {
        if ($state === null || $jetonNavigateur === null || $state === '' || $jetonNavigateur === '' || strlen($state) > 128) {
            return null;
        }
        $ligne = $this->db->fetchOne(
            'SELECT * FROM external_sign_ins WHERE state_hash = ? AND provider = ? AND ticket_hash IS NULL AND completed_at IS NULL AND expires_at > ?',
            [Tokens::hash($state), $provider, Dates::toDb($this->clock->now())]
        );
        if ($ligne === null || !hash_equals((string) $ligne['browser_hash'], Tokens::hash($jetonNavigateur))) {
            return null;
        }
        return $ligne;
    }

    /** Identité vérifiée notée ; renvoie le ticket remis à la page. */
    public function recordIdentity(string $stateHash, ExternalIdentity $identite): string
    {
        $ticket = Tokens::random(32);
        $this->db->execute(
            'UPDATE external_sign_ins SET ticket_hash = ?, identity_enc = ? WHERE state_hash = ? AND ticket_hash IS NULL',
            [
                Tokens::hash($ticket),
                $this->cipher->encrypt(null, 'external_sign_ins', 'identity_enc', $stateHash, (string) json_encode($identite->toArray(), JSON_UNESCAPED_UNICODE)),
                $stateHash,
            ]
        );
        return $ticket;
    }

    /** Fin d'une connexion sans identité (annulée chez le fournisseur, échange refusé). */
    public function abandon(string $stateHash): void
    {
        $this->db->execute('UPDATE external_sign_ins SET completed_at = ? WHERE state_hash = ?', [Dates::toDb($this->clock->now()), $stateHash]);
    }

    /**
     * Connexion au ticket valide pour ce navigateur, avec son identité.
     *
     * @return array{stateHash: string, intent: string, identity: ExternalIdentity}|null
     */
    public function byTicket(?string $ticket, ?string $jetonNavigateur): ?array
    {
        if ($ticket === null || $jetonNavigateur === null || $ticket === '' || $jetonNavigateur === '' || strlen($ticket) > 128) {
            return null;
        }
        $ligne = $this->db->fetchOne(
            'SELECT * FROM external_sign_ins WHERE ticket_hash = ? AND completed_at IS NULL AND expires_at > ?',
            [Tokens::hash($ticket), Dates::toDb($this->clock->now())]
        );
        if ($ligne === null || $ligne['identity_enc'] === null || !hash_equals((string) $ligne['browser_hash'], Tokens::hash($jetonNavigateur))) {
            return null;
        }
        $json = $this->cipher->decrypt(null, 'external_sign_ins', 'identity_enc', (string) $ligne['state_hash'], (string) $ligne['identity_enc']);
        $donnees = json_decode($json, true);
        return [
            'stateHash' => (string) $ligne['state_hash'],
            'intent' => (string) $ligne['intent'],
            'identity' => ExternalIdentity::fromArray(is_array($donnees) ? $donnees : []),
        ];
    }

    /** Ticket consommé : vrai si c'est cet appel qui l'a consommé (requêtes simultanées). */
    public function complete(string $stateHash): bool
    {
        return $this->db->execute(
            'UPDATE external_sign_ins SET completed_at = ?, identity_enc = NULL WHERE state_hash = ? AND completed_at IS NULL',
            [Dates::toDb($this->clock->now()), $stateHash]
        ) > 0;
    }

    /** Purge des connexions échues ou terminées (tâche planifiée). */
    public function purge(): int
    {
        return $this->db->execute(
            'DELETE FROM external_sign_ins WHERE expires_at <= ? OR completed_at IS NOT NULL',
            [Dates::toDb($this->clock->now())]
        );
    }
}
