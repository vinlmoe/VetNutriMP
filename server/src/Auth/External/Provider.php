<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * Fournisseur d'identité OpenID Connect (Google, Apple) : adresses publiques et paramètres de la
 * demande d'autorisation. Le jeton d'identité revient directement à l'adresse de retour
 * (response_mode=form_post) : aucun secret client n'est nécessaire, l'authenticité du jeton
 * tient à sa signature (clés publiques du fournisseur), à son audience (identifiant client du
 * site) et au nonce de la demande.
 */
final class Provider
{
    public const GOOGLE = 'google';
    public const APPLE = 'apple';
    public const ALL = [self::GOOGLE, self::APPLE];

    /**
     * @param list<string> $issuers
     * @param array<string, string> $parametres paramètres propres au fournisseur
     */
    private function __construct(
        public readonly string $name,
        public readonly string $clientId,
        public readonly string $authorizationEndpoint,
        public readonly string $jwksUri,
        public readonly array $issuers,
        private readonly array $parametres,
    ) {
    }

    /** null si le fournisseur n'est pas configuré (pas d'identifiant client). */
    public static function configured(string $nom, ?string $clientId): ?self
    {
        if ($clientId === null || trim($clientId) === '') {
            return null;
        }
        return match ($nom) {
            self::GOOGLE => new self(
                self::GOOGLE,
                trim($clientId),
                'https://accounts.google.com/o/oauth2/v2/auth',
                'https://www.googleapis.com/oauth2/v3/certs',
                ['https://accounts.google.com', 'accounts.google.com'],
                ['response_type' => 'id_token', 'scope' => 'openid email profile', 'prompt' => 'select_account'],
            ),
            // Apple n'envoie l'adresse et le nom qu'avec la portée « name email », qui impose form_post.
            self::APPLE => new self(
                self::APPLE,
                trim($clientId),
                'https://appleid.apple.com/auth/authorize',
                'https://appleid.apple.com/auth/keys',
                ['https://appleid.apple.com'],
                ['response_type' => 'code id_token', 'scope' => 'name email'],
            ),
            default => null,
        };
    }

    /** Adresse de la demande d'autorisation vers laquelle le navigateur est envoyé. */
    public function authorizationUrl(string $redirectUri, string $state, string $nonce): string
    {
        return $this->authorizationEndpoint . '?' . http_build_query($this->parametres + [
            'client_id' => $this->clientId,
            'redirect_uri' => $redirectUri,
            'response_mode' => 'form_post',
            'state' => $state,
            'nonce' => $nonce,
        ], '', '&', PHP_QUERY_RFC3986);
    }
}
