<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * « Continuer avec Google » : client OAuth « Application Web » de la console Google Cloud,
 * avec PKCE (S256). Configuration : external_auth.google.client_id / client_secret.
 */
final class GoogleProvider extends Provider
{
    public const AUTORISATION = 'https://accounts.google.com/o/oauth2/v2/auth';
    public const ECHANGE = 'https://oauth2.googleapis.com/token';
    public const EMETTEURS = ['https://accounts.google.com', 'accounts.google.com'];

    public function __construct(string $clientId, private readonly string $clientSecret, HttpTransport $http)
    {
        parent::__construct($clientId, $http);
    }

    public function id(): string
    {
        return 'google';
    }

    public function authorizationUrl(string $state, string $nonce, string $codeChallenge, string $redirectUri): string
    {
        return self::AUTORISATION . '?' . http_build_query([
            'client_id' => $this->clientId,
            'redirect_uri' => $redirectUri,
            'response_type' => 'code',
            'scope' => 'openid email profile',
            'state' => $state,
            'nonce' => $nonce,
            'code_challenge' => $codeChallenge,
            'code_challenge_method' => 'S256',
            'prompt' => 'select_account',
        ], '', '&', PHP_QUERY_RFC3986);
    }

    public function exchange(string $code, string $codeVerifier, string $redirectUri, string $nonce, array $retour, int $maintenant): ExternalIdentity
    {
        $jeton = $this->idToken(self::ECHANGE, [
            'code' => $code,
            'client_id' => $this->clientId,
            'client_secret' => $this->clientSecret,
            'redirect_uri' => $redirectUri,
            'grant_type' => 'authorization_code',
            'code_verifier' => $codeVerifier,
        ]);
        $claims = IdToken::verifiedClaims($jeton, self::EMETTEURS, $this->clientId, $nonce, $maintenant);
        return new ExternalIdentity(
            'google',
            (string) $claims['sub'],
            self::email($claims['email'] ?? null),
            IdToken::bool($claims['email_verified'] ?? false),
            self::nom($claims['name'] ?? null),
        );
    }
}
