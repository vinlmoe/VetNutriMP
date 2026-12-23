<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * Fournisseur d'identité OpenID Connect (flux « code » mené par le serveur).
 */
abstract class Provider
{
    public function __construct(
        protected readonly string $clientId,
        protected readonly HttpTransport $http,
    ) {
    }

    /** Identifiant : « google » ou « apple ». */
    abstract public function id(): string;

    /** Adresse de la page du fournisseur où la personne se connecte. */
    abstract public function authorizationUrl(string $state, string $nonce, string $codeChallenge, string $redirectUri): string;

    /**
     * Échange le code reçu au retour contre le jeton d'identité, vérifié.
     *
     * @param array<string, string> $retour autres champs du retour (Apple : « user », nom donné une seule fois)
     * @throws \RuntimeException échange refusé, fournisseur injoignable ou jeton refusé
     */
    abstract public function exchange(string $code, string $codeVerifier, string $redirectUri, string $nonce, array $retour, int $maintenant): ExternalIdentity;

    /**
     * Appelle le point d'échange et rend le jeton d'identité.
     *
     * @param array<string, string> $formulaire
     */
    protected function idToken(string $url, array $formulaire): string
    {
        $reponse = $this->http->postForm($url, $formulaire);
        $corps = json_decode($reponse['body'], true);
        if ($reponse['status'] !== 200 || !is_array($corps) || !is_string($corps['id_token'] ?? null)) {
            $erreur = is_array($corps) && is_string($corps['error'] ?? null) ? $corps['error'] : 'réponse inattendue';
            throw new \RuntimeException(sprintf('Échange du code refusé par %s (%d, %s).', $this->id(), $reponse['status'], substr($erreur, 0, 60)));
        }
        return $corps['id_token'];
    }

    /** Nom proposé : une ligne de 200 caractères au plus, sinon null. */
    protected static function nom(mixed $valeur): ?string
    {
        if (!is_string($valeur)) {
            return null;
        }
        $nom = trim((string) preg_replace('/[\p{Cc}\p{Zl}\p{Zp}\x{202A}-\x{202E}\x{2066}-\x{2069}]/u', ' ', $valeur));
        return $nom === '' ? null : mb_substr($nom, 0, 200);
    }

    protected static function email(mixed $valeur): ?string
    {
        return is_string($valeur) && strlen($valeur) <= 254 && filter_var($valeur, FILTER_VALIDATE_EMAIL) !== false ? $valeur : null;
    }
}
