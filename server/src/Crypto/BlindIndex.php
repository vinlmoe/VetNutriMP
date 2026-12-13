<?php

declare(strict_types=1);

namespace VetNutri\Crypto;

/**
 * Index aveugle : HMAC-SHA256 (hex, 64 caractères) d'une valeur normalisée,
 * avec une sous-clé dérivée de la clé maîtresse (crypto_kdf). Permet de
 * retrouver une ligne par une valeur chiffrée (adresse de connexion) sans
 * stocker la valeur en clair.
 *
 * L'usage ($usage) sépare les domaines : l'empreinte d'une adresse pour
 * « email » diffère de celle de la même chaîne pour « ratelimit ».
 *
 * La sous-clé dépend de la clé maîtresse choisie par crypto.blind_index_version :
 * changer de version oblige à recalculer tous les index (garder cette version
 * configurée lors d'une rotation de la clé maîtresse).
 */
final class BlindIndex
{
    private const CONTEXTE_KDF = 'VNbidx01';
    private const ID_SOUS_CLE = 1;

    private readonly string $sousCle;

    public function __construct(string $cleMaitresse)
    {
        if (strlen($cleMaitresse) !== SODIUM_CRYPTO_KDF_KEYBYTES) {
            throw new CryptoException('Clé maîtresse de longueur invalide pour l\'index aveugle.');
        }
        $this->sousCle = sodium_crypto_kdf_derive_from_key(32, self::ID_SOUS_CLE, self::CONTEXTE_KDF, $cleMaitresse);
    }

    public function compute(string $usage, string $valeur): string
    {
        return hash_hmac('sha256', $usage . "\0" . $valeur, $this->sousCle);
    }

    /** Index aveugle d'une adresse de courriel (normalisée trim + minuscules). */
    public function email(string $adresse): string
    {
        return $this->compute('email', self::normalizeEmail($adresse));
    }

    public static function normalizeEmail(string $adresse): string
    {
        return mb_strtolower(trim($adresse), 'UTF-8');
    }
}
