<?php

declare(strict_types=1);

namespace VetNutri\Crypto;

/**
 * Chiffrement de champ : XChaCha20-Poly1305 IETF, nonce aléatoire par valeur,
 * données associées « table.colonne.idLigne » (une valeur copiée sur une autre
 * ligne ou une autre colonne ne se déchiffre pas).
 *
 * Format stocké : « v1:<idClé>:<base64(nonce || chiffré)> ».
 *
 * La portée ($workspaceId, null pour les comptes) choisit la clé au
 * chiffrement et est vérifiée au déchiffrement : une valeur d'un espace ne se
 * déchiffre pas comme celle d'un autre.
 */
final class FieldCipher
{
    private const VERSION = 'v1';

    public function __construct(private readonly KeyRing $keyRing)
    {
    }

    public function encrypt(?string $workspaceId, string $table, string $colonne, string $idLigne, string $clair): string
    {
        $cle = $this->keyRing->activeKey($workspaceId);
        $nonce = random_bytes(SODIUM_CRYPTO_AEAD_XCHACHA20POLY1305_IETF_NPUBBYTES);
        $chiffre = sodium_crypto_aead_xchacha20poly1305_ietf_encrypt(
            $clair,
            self::donneesAssociees($table, $colonne, $idLigne),
            $nonce,
            $cle->key
        );
        return self::VERSION . ':' . $cle->id . ':' . base64_encode($nonce . $chiffre);
    }

    public function decrypt(?string $workspaceId, string $table, string $colonne, string $idLigne, string $stocke): string
    {
        $parties = explode(':', $stocke, 3);
        if (count($parties) !== 3 || $parties[0] !== self::VERSION || !ctype_digit($parties[1])) {
            throw new CryptoException(sprintf('Valeur chiffrée malformée (%s.%s).', $table, $colonne));
        }
        $cle = $this->keyRing->keyById((int) $parties[1]);
        if ($cle->workspaceId !== $workspaceId) {
            throw new CryptoException(sprintf('Clé d\'une autre portée (%s.%s).', $table, $colonne));
        }
        $brut = base64_decode($parties[2], true);
        $tailleNonce = SODIUM_CRYPTO_AEAD_XCHACHA20POLY1305_IETF_NPUBBYTES;
        if ($brut === false || strlen($brut) < $tailleNonce + SODIUM_CRYPTO_AEAD_XCHACHA20POLY1305_IETF_ABYTES) {
            throw new CryptoException(sprintf('Valeur chiffrée malformée (%s.%s).', $table, $colonne));
        }
        $clair = sodium_crypto_aead_xchacha20poly1305_ietf_decrypt(
            substr($brut, $tailleNonce),
            self::donneesAssociees($table, $colonne, $idLigne),
            substr($brut, 0, $tailleNonce),
            $cle->key
        );
        if ($clair === false) {
            throw new CryptoException(sprintf('Déchiffrement impossible (%s.%s) : valeur altérée ou d\'une autre ligne.', $table, $colonne));
        }
        return $clair;
    }

    public function encryptNullable(?string $workspaceId, string $table, string $colonne, string $idLigne, ?string $clair): ?string
    {
        return $clair === null ? null : $this->encrypt($workspaceId, $table, $colonne, $idLigne, $clair);
    }

    public function decryptNullable(?string $workspaceId, string $table, string $colonne, string $idLigne, ?string $stocke): ?string
    {
        return $stocke === null ? null : $this->decrypt($workspaceId, $table, $colonne, $idLigne, $stocke);
    }

    /** Identifiant de la clé qui a chiffré une valeur (suivi de rotation). */
    public static function keyIdOf(string $stocke): ?int
    {
        $parties = explode(':', $stocke, 3);
        return count($parties) === 3 && ctype_digit($parties[1]) ? (int) $parties[1] : null;
    }

    private static function donneesAssociees(string $table, string $colonne, string $idLigne): string
    {
        return $table . '.' . $colonne . '.' . $idLigne;
    }
}
