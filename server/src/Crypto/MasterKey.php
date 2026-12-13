<?php

declare(strict_types=1);

namespace VetNutri\Crypto;

/**
 * Fichier de clé maîtresse : 32 octets aléatoires encodés en base64 sur une
 * ligne. Le fichier vit HORS de la racine web, droits 0600, jamais dans Git ;
 * une copie hors ligne est conservée en lieu sûr (sa perte rend toutes les
 * données chiffrées illisibles).
 */
final class MasterKey
{
    public const LENGTH = SODIUM_CRYPTO_SECRETBOX_KEYBYTES;

    /** Lit une clé maîtresse ; exception si le fichier est absent ou malformé. */
    public static function load(string $chemin): string
    {
        if (!is_file($chemin) || !is_readable($chemin)) {
            throw new CryptoException('Fichier de clé maîtresse introuvable ou illisible : ' . $chemin);
        }
        $contenu = trim((string) file_get_contents($chemin));
        $cle = base64_decode($contenu, true);
        if ($cle === false || strlen($cle) !== self::LENGTH) {
            throw new CryptoException('Fichier de clé maîtresse malformé : ' . $chemin);
        }
        return $cle;
    }

    /**
     * Crée un nouveau fichier de clé (droits 0600). Refuse d'écraser un fichier
     * existant : remplacer une clé en service rendrait les données illisibles.
     */
    public static function generate(string $chemin): void
    {
        if (file_exists($chemin)) {
            throw new CryptoException('Le fichier existe déjà, il n\'est pas écrasé : ' . $chemin);
        }
        $dossier = dirname($chemin);
        if (!is_dir($dossier) && !mkdir($dossier, 0700, true) && !is_dir($dossier)) {
            throw new CryptoException('Impossible de créer le dossier : ' . $dossier);
        }
        $ancienMasque = umask(0077);
        try {
            $cle = sodium_crypto_secretbox_keygen();
            $handle = fopen($chemin, 'x');
            if ($handle === false) {
                throw new CryptoException('Impossible de créer le fichier : ' . $chemin);
            }
            fwrite($handle, base64_encode($cle) . "\n");
            fclose($handle);
            sodium_memzero($cle);
            chmod($chemin, 0600);
        } finally {
            umask($ancienMasque);
        }
    }
}
