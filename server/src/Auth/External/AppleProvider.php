<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * « Se connecter avec Apple » : identifiant de services (Services ID) du compte développeur Apple,
 * domaine et adresse de retour déclarés, clé « Sign in with Apple » (.p8). Le secret du client est
 * un JWT ES256 signé par cette clé, refait à chaque échange (5 minutes de validité).
 * Apple rend la réponse par un formulaire POST (response_mode=form_post, obligatoire dès que
 * l'adresse ou le nom est demandé) et ne donne le nom qu'à la première autorisation (champ « user »).
 * Configuration : external_auth.apple.client_id / team_id / key_id / private_key_file.
 */
final class AppleProvider extends Provider
{
    public const AUTORISATION = 'https://appleid.apple.com/auth/authorize';
    public const ECHANGE = 'https://appleid.apple.com/auth/token';
    public const EMETTEUR = 'https://appleid.apple.com';

    public function __construct(
        string $clientId,
        private readonly string $teamId,
        private readonly string $keyId,
        /** Clé privée EC P-256 au format PEM (contenu du fichier .p8). */
        private readonly string $clePrivee,
        HttpTransport $http,
    ) {
        parent::__construct($clientId, $http);
    }

    public function id(): string
    {
        return 'apple';
    }

    public function authorizationUrl(string $state, string $nonce, string $codeChallenge, string $redirectUri): string
    {
        return self::AUTORISATION . '?' . http_build_query([
            'client_id' => $this->clientId,
            'redirect_uri' => $redirectUri,
            'response_type' => 'code',
            'response_mode' => 'form_post',
            'scope' => 'name email',
            'state' => $state,
            'nonce' => $nonce,
        ], '', '&', PHP_QUERY_RFC3986);
    }

    public function exchange(string $code, string $codeVerifier, string $redirectUri, string $nonce, array $retour, int $maintenant): ExternalIdentity
    {
        $jeton = $this->idToken(self::ECHANGE, [
            'client_id' => $this->clientId,
            'client_secret' => $this->clientSecret($maintenant),
            'code' => $code,
            'grant_type' => 'authorization_code',
            'redirect_uri' => $redirectUri,
        ]);
        $claims = IdToken::verifiedClaims($jeton, [self::EMETTEUR], $this->clientId, $nonce, $maintenant);
        return new ExternalIdentity(
            'apple',
            (string) $claims['sub'],
            self::email($claims['email'] ?? null),
            IdToken::bool($claims['email_verified'] ?? false),
            self::nomDuRetour($retour['user'] ?? null),
        );
    }

    /** Secret du client : JWT ES256 {iss: équipe, sub: client, aud: Apple}. */
    public function clientSecret(int $maintenant): string
    {
        $entete = IdToken::base64UrlEncode((string) json_encode(['alg' => 'ES256', 'kid' => $this->keyId]));
        $contenu = IdToken::base64UrlEncode((string) json_encode([
            'iss' => $this->teamId,
            'iat' => $maintenant,
            'exp' => $maintenant + 300,
            'aud' => self::EMETTEUR,
            'sub' => $this->clientId,
        ]));
        $cle = openssl_pkey_get_private($this->clePrivee);
        if ($cle === false || !openssl_sign($entete . '.' . $contenu, $der, $cle, OPENSSL_ALGO_SHA256)) {
            throw new \RuntimeException('Clé « Sign in with Apple » illisible.');
        }
        return $entete . '.' . $contenu . '.' . IdToken::base64UrlEncode(self::derVersBrut($der));
    }

    /** Signature ECDSA DER (SEQUENCE de deux INTEGER) → r‖s de 32 octets chacun (JWS). */
    public static function derVersBrut(string $der): string
    {
        $pos = 0;
        $lireLongueur = static function () use ($der, &$pos): int {
            $l = ord($der[$pos++]);
            if ($l & 0x80) {
                $n = $l & 0x7f;
                $l = 0;
                for ($i = 0; $i < $n; $i++) {
                    $l = ($l << 8) | ord($der[$pos++]);
                }
            }
            return $l;
        };
        if (ord($der[$pos++]) !== 0x30) {
            throw new \RuntimeException('Signature ECDSA illisible.');
        }
        $lireLongueur();
        $brut = '';
        for ($i = 0; $i < 2; $i++) {
            if (ord($der[$pos++]) !== 0x02) {
                throw new \RuntimeException('Signature ECDSA illisible.');
            }
            $l = $lireLongueur();
            $entier = ltrim(substr($der, $pos, $l), "\x00");
            $pos += $l;
            if (strlen($entier) > 32) {
                throw new \RuntimeException('Signature ECDSA illisible.');
            }
            $brut .= str_pad($entier, 32, "\x00", STR_PAD_LEFT);
        }
        return $brut;
    }

    /** Champ « user » du premier retour : {"name": {"firstName", "lastName"}, …}. */
    private static function nomDuRetour(?string $user): ?string
    {
        $d = $user === null ? null : json_decode($user, true);
        if (!is_array($d) || !is_array($d['name'] ?? null)) {
            return null;
        }
        $prenom = is_string($d['name']['firstName'] ?? null) ? $d['name']['firstName'] : '';
        $nom = is_string($d['name']['lastName'] ?? null) ? $d['name']['lastName'] : '';
        return self::nom(trim($prenom . ' ' . $nom));
    }
}
