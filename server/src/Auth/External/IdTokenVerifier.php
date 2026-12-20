<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

use VetNutri\Support\Clock;
use VetNutri\Support\Log;

/**
 * Vérification d'un jeton d'identité OpenID Connect (JWT signé RS256), sans dépendance :
 *  - signature par une clé publique du fournisseur (JWKS, gardé une heure, relu quand le jeton
 *    cite une clé inconnue) ; tout autre algorithme est refusé (« none », HS256…) ;
 *  - émetteur du fournisseur, audience = identifiant client du site, nonce de la demande ;
 *  - jeton en cours de validité (2 minutes de décalage d'horloge admises).
 */
final class IdTokenVerifier
{
    private const DECALAGE = 120;
    private const DUREE_CACHE = 3600;
    /** Secondes entre deux relectures forcées des clés (kid inconnu). */
    private const DELAI_RELECTURE = 60;

    /** @var array<string, array{at: int, keys: array<string, array<string, mixed>>}> cache en mémoire par adresse JWKS */
    private array $jwks = [];

    public function __construct(
        private readonly HttpFetcher $http,
        private readonly Clock $clock,
        /** Dossier du cache des clés publiques entre requêtes (null : mémoire seulement). */
        private readonly ?string $dossierCache = null,
    ) {
    }

    /**
     * Revendications du jeton s'il est authentique et destiné à ce site ; null sinon (la raison
     * est journalisée, sans le jeton).
     *
     * @return array<string, mixed>|null
     */
    public function verify(Provider $fournisseur, string $jeton, string $nonce): ?array
    {
        $parties = explode('.', $jeton);
        if (count($parties) !== 3) {
            return self::refus('jeton mal formé');
        }
        $entete = self::decoderJson($parties[0]);
        $revendications = self::decoderJson($parties[1]);
        $signature = self::base64Url($parties[2]);
        if ($entete === null || $revendications === null || $signature === null) {
            return self::refus('jeton illisible');
        }
        if (($entete['alg'] ?? null) !== 'RS256' || !is_string($entete['kid'] ?? null)) {
            return self::refus('algorithme refusé');
        }
        $cle = $this->cle($fournisseur, $entete['kid']);
        if ($cle === null) {
            return self::refus('clé inconnue');
        }
        $pem = self::pemRsa($cle);
        if ($pem === null || openssl_verify($parties[0] . '.' . $parties[1], $signature, $pem, OPENSSL_ALGO_SHA256) !== 1) {
            return self::refus('signature invalide');
        }

        $maintenant = $this->clock->now()->getTimestamp();
        if (!in_array($revendications['iss'] ?? null, $fournisseur->issuers, true)) {
            return self::refus('émetteur inattendu');
        }
        $audience = $revendications['aud'] ?? null;
        if (!($audience === $fournisseur->clientId || (is_array($audience) && in_array($fournisseur->clientId, $audience, true)))) {
            return self::refus('audience inattendue');
        }
        if (is_array($audience) && count($audience) > 1 && ($revendications['azp'] ?? null) !== $fournisseur->clientId) {
            return self::refus('destinataire autorisé inattendu');
        }
        $expire = $revendications['exp'] ?? null;
        $emis = $revendications['iat'] ?? null;
        if (!is_int($expire) || $expire + self::DECALAGE < $maintenant || (is_int($emis) && $emis - self::DECALAGE > $maintenant)) {
            return self::refus('jeton expiré');
        }
        if (!is_string($revendications['nonce'] ?? null) || !hash_equals($nonce, $revendications['nonce'])) {
            return self::refus('nonce inattendu');
        }
        if (!is_string($revendications['sub'] ?? null) || $revendications['sub'] === '' || strlen($revendications['sub']) > 255) {
            return self::refus('sujet absent');
        }
        return $revendications;
    }

    /** @return array<string, mixed>|null clé JWK RSA d'identifiant $kid */
    private function cle(Provider $fournisseur, string $kid): ?array
    {
        $cles = $this->cles($fournisseur->jwksUri, false);
        if (!isset($cles[$kid])) {
            // Clé nouvelle (rotation chez le fournisseur) : relecture, une seule fois.
            $cles = $this->cles($fournisseur->jwksUri, true);
        }
        return $cles[$kid] ?? null;
    }

    /** @return array<string, array<string, mixed>> */
    private function cles(string $uri, bool $relire): array
    {
        $maintenant = $this->clock->now()->getTimestamp();
        $enMemoire = $this->jwks[$uri] ?? null;
        if (!$relire && $enMemoire !== null && $maintenant - $enMemoire['at'] < self::DUREE_CACHE) {
            return $enMemoire['keys'];
        }
        $fichier = $this->dossierCache === null ? null : rtrim($this->dossierCache, '/') . '/jwks-' . hash('sha256', $uri) . '.json';
        $age = $fichier !== null && self::fichierSur($fichier) ? $maintenant - (int) @filemtime($fichier) : null;
        // Relecture forcée (kid inconnu) : une par minute au plus, sinon un jeton au kid
        // inventé ferait partir une requête vers le fournisseur à chaque essai.
        if ($age !== null && $age >= 0 && $age < ($relire ? self::DELAI_RELECTURE : self::DUREE_CACHE)) {
            $cles = self::lireJwks((string) @file_get_contents((string) $fichier));
            if ($cles !== []) {
                $this->jwks[$uri] = ['at' => $maintenant, 'keys' => $cles];
                return $cles;
            }
        }
        try {
            $corps = $this->http->get($uri);
        } catch (\RuntimeException $e) {
            Log::warning('Connexion externe : clés publiques illisibles (' . $e->getMessage() . ')');
            return $enMemoire['keys'] ?? [];
        }
        $cles = self::lireJwks($corps);
        if ($cles === []) {
            return $enMemoire['keys'] ?? [];
        }
        $this->jwks[$uri] = ['at' => $maintenant, 'keys' => $cles];
        if ($fichier !== null && (is_dir(dirname($fichier)) || @mkdir(dirname($fichier), 0700, true))) {
            // Écriture atomique, fichier lisible par ce seul compte
            $temporaire = $fichier . '.' . bin2hex(random_bytes(6)) . '.tmp';
            if (@file_put_contents($temporaire, $corps, LOCK_EX) !== false) {
                @chmod($temporaire, 0600);
                if (!@rename($temporaire, $fichier)) {
                    @unlink($temporaire);
                }
            }
        }
        return $cles;
    }

    /**
     * Le cache n'est cru que s'il appartient au compte du serveur et que personne d'autre ne
     * peut l'écrire : des clés déposées par un tiers lui permettraient de signer un jeton pour
     * n'importe quelle adresse.
     */
    private static function fichierSur(string $fichier): bool
    {
        if (!is_file($fichier) || is_link($fichier)) {
            return false;
        }
        $droits = @fileperms($fichier);
        if ($droits === false || ($droits & 0022) !== 0) {
            return false;
        }
        if (function_exists('posix_geteuid')) {
            $proprietaire = @fileowner($fichier);
            if ($proprietaire === false || $proprietaire !== posix_geteuid()) {
                return false;
            }
        }
        return true;
    }

    /** @return array<string, array<string, mixed>> clés RSA de signature, par kid */
    private static function lireJwks(string $corps): array
    {
        $donnees = json_decode($corps, true);
        $cles = [];
        foreach ((is_array($donnees) && is_array($donnees['keys'] ?? null)) ? $donnees['keys'] : [] as $cle) {
            if (is_array($cle) && ($cle['kty'] ?? null) === 'RSA' && is_string($cle['kid'] ?? null)
                && is_string($cle['n'] ?? null) && is_string($cle['e'] ?? null) && ($cle['use'] ?? 'sig') === 'sig') {
                $cles[$cle['kid']] = $cle;
            }
        }
        return $cles;
    }

    /**
     * Clé publique RSA au format PEM (SubjectPublicKeyInfo) à partir du module et de l'exposant
     * de la JWK.
     *
     * @param array<string, mixed> $cle
     */
    public static function pemRsa(array $cle): ?string
    {
        $n = self::base64Url((string) ($cle['n'] ?? ''));
        $e = self::base64Url((string) ($cle['e'] ?? ''));
        if ($n === null || $e === null || strlen($n) < 256 || $e === '') {
            return null; // RSA de moins de 2048 bits refusé
        }
        $cleRsa = self::der(0x30, self::entier($n) . self::entier($e));
        $algorithme = self::der(0x30, self::der(0x06, "\x2a\x86\x48\x86\xf7\x0d\x01\x01\x01") . "\x05\x00");
        $info = self::der(0x30, $algorithme . self::der(0x03, "\x00" . $cleRsa));
        return "-----BEGIN PUBLIC KEY-----\n" . chunk_split(base64_encode($info), 64, "\n") . "-----END PUBLIC KEY-----\n";
    }

    private static function entier(string $octets): string
    {
        $octets = ltrim($octets, "\x00");
        if ($octets === '' || ord($octets[0]) > 0x7f) {
            $octets = "\x00" . $octets;
        }
        return self::der(0x02, $octets);
    }

    private static function der(int $type, string $contenu): string
    {
        $longueur = strlen($contenu);
        if ($longueur < 0x80) {
            return chr($type) . chr($longueur) . $contenu;
        }
        $octets = ltrim(pack('N', $longueur), "\x00");
        return chr($type) . chr(0x80 | strlen($octets)) . $octets . $contenu;
    }

    public static function base64Url(string $valeur): ?string
    {
        if ($valeur === '' || !preg_match('/^[A-Za-z0-9_-]+$/', $valeur)) {
            return $valeur === '' ? '' : null;
        }
        $decode = base64_decode(strtr($valeur, '-_', '+/') . str_repeat('=', (4 - strlen($valeur) % 4) % 4), true);
        return $decode === false ? null : $decode;
    }

    /** @return array<string, mixed>|null */
    private static function decoderJson(string $partie): ?array
    {
        $texte = self::base64Url($partie);
        if ($texte === null || $texte === '') {
            return null;
        }
        $valeur = json_decode($texte, true);
        return is_array($valeur) && !array_is_list($valeur) ? $valeur : null;
    }

    private static function refus(string $raison): null
    {
        Log::warning('Connexion externe : jeton d\'identité refusé (' . $raison . ')');
        return null;
    }
}
