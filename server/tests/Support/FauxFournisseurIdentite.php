<?php

declare(strict_types=1);

namespace VetNutri\Tests\Support;

use VetNutri\Auth\External\HttpFetcher;

/**
 * Faux fournisseur d'identité (Google, Apple) : une clé RSA de test, publiée comme JWKS à
 * l'adresse de chaque fournisseur, et des jetons d'identité signés avec elle.
 */
final class FauxFournisseurIdentite implements HttpFetcher
{
    public const KID = 'cle-de-test';

    private \OpenSSLAsymmetricKey $cle;

    /** @var list<string> adresses lues */
    public array $lues = [];

    public function __construct()
    {
        $cle = openssl_pkey_new(['private_key_bits' => 2048, 'private_key_type' => OPENSSL_KEYTYPE_RSA]);
        if ($cle === false) {
            throw new \RuntimeException('Clé RSA de test impossible à créer.');
        }
        $this->cle = $cle;
    }

    public function get(string $url): string
    {
        $this->lues[] = $url;
        $details = openssl_pkey_get_details($this->cle);
        return (string) json_encode(['keys' => [[
            'kty' => 'RSA',
            'kid' => self::KID,
            'use' => 'sig',
            'alg' => 'RS256',
            'n' => self::b64($details['rsa']['n']),
            'e' => self::b64($details['rsa']['e']),
        ]]]);
    }

    /**
     * Jeton d'identité signé.
     *
     * @param array<string, mixed> $revendications
     * @param array<string, mixed> $entete
     */
    public function jeton(array $revendications, array $entete = [], ?\OpenSSLAsymmetricKey $autreCle = null): string
    {
        $tete = self::b64((string) json_encode($entete + ['alg' => 'RS256', 'kid' => self::KID, 'typ' => 'JWT']));
        $corps = self::b64((string) json_encode($revendications));
        openssl_sign($tete . '.' . $corps, $signature, $autreCle ?? $this->cle, OPENSSL_ALGO_SHA256);
        return $tete . '.' . $corps . '.' . self::b64($signature);
    }

    public static function b64(string $octets): string
    {
        return rtrim(strtr(base64_encode($octets), '+/', '-_'), '=');
    }
}
