<?php

declare(strict_types=1);

namespace VetNutri\Crypto;

use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Trousseau des clés de données.
 *
 * - Une clé « système » (workspace_id NULL) chiffre les données des comptes.
 * - Une clé par espace de travail chiffre les données de l'espace.
 * Chaque clé de 32 octets est stockée enveloppée (crypto_secretbox) par une
 * clé maîtresse, dont la version est notée sur la ligne (rotation possible).
 *
 * Une clé est créée à la première demande (activeKey) ; rotate() en crée une
 * nouvelle et retire l'ancienne, qui reste disponible pour déchiffrer les
 * valeurs existantes (chaque valeur porte l'id de sa clé).
 */
final class KeyRing
{
    private const PORTEE_SYSTEME = 'system';

    /** @var array<int, DataKey> */
    private array $parId = [];

    /** @var array<string, DataKey> */
    private array $actives = [];

    /**
     * @param array<int, string> $clesMaitresses version => 32 octets
     */
    public function __construct(
        private readonly Database $db,
        private readonly array $clesMaitresses,
        private readonly int $versionCourante,
        private readonly Clock $clock,
    ) {
        if (!isset($clesMaitresses[$versionCourante])) {
            throw new CryptoException('Clé maîtresse courante absente (version ' . $versionCourante . ').');
        }
        foreach ($clesMaitresses as $version => $cle) {
            if (strlen($cle) !== MasterKey::LENGTH) {
                throw new CryptoException('Clé maîtresse de longueur invalide (version ' . $version . ').');
            }
        }
    }

    /** Clé maîtresse d'une version (dérivation de l'index aveugle, enveloppement). */
    public function masterKey(?int $version = null): string
    {
        $version ??= $this->versionCourante;
        return $this->clesMaitresses[$version]
            ?? throw new CryptoException('Clé maîtresse absente (version ' . $version . ').');
    }

    /** Clé active d'une portée (null : système), créée si elle n'existe pas. */
    public function activeKey(?string $workspaceId): DataKey
    {
        $portee = $workspaceId ?? self::PORTEE_SYSTEME;
        if (isset($this->actives[$portee])) {
            return $this->actives[$portee];
        }
        $ligne = $this->lireActive($portee, false);
        if ($ligne === null) {
            try {
                return $this->creer($workspaceId);
            } catch (\PDOException $e) {
                if (!Database::isDuplicateKey($e)) {
                    throw $e;
                }
                // Créée au même instant par une autre requête : relire (lecture
                // verrouillante, qui voit la dernière version validée).
                $ligne = $this->lireActive($portee, true)
                    ?? throw new CryptoException('Clé active introuvable après conflit de création.');
            }
        }
        return $this->retenir($this->deballer($ligne));
    }

    /** Clé par identifiant (déchiffrement), active ou retirée. */
    public function keyById(int $id): DataKey
    {
        if (isset($this->parId[$id])) {
            return $this->parId[$id];
        }
        $ligne = $this->db->fetchOne(
            'SELECT id, workspace_id, master_key_version, wrapped_key, active FROM data_keys WHERE id = ?',
            [$id]
        ) ?? throw new CryptoException('Clé de données inconnue : ' . $id);
        return $this->retenir($this->deballer($ligne));
    }

    /**
     * Rotation : crée une nouvelle clé active pour la portée et retire
     * l'ancienne (conservée pour déchiffrer les valeurs existantes).
     */
    public function rotate(?string $workspaceId): DataKey
    {
        return $this->db->transaction(function () use ($workspaceId): DataKey {
            $portee = $workspaceId ?? self::PORTEE_SYSTEME;
            $this->db->execute(
                'UPDATE data_keys SET active = 0, active_scope = NULL WHERE active_scope = ?',
                [$portee]
            );
            unset($this->actives[$portee]);
            foreach ($this->parId as $id => $cle) {
                if (($cle->workspaceId ?? self::PORTEE_SYSTEME) === $portee) {
                    $this->parId[$id] = new DataKey($cle->id, $cle->workspaceId, $cle->key, false);
                }
            }
            return $this->creer($workspaceId);
        });
    }

    /**
     * Réenveloppe toutes les clés de données avec la clé maîtresse courante
     * (après ajout d'une nouvelle version de clé maîtresse). Les anciennes
     * versions doivent rester configurées jusqu'à la fin de l'opération.
     *
     * @return int nombre de clés réenveloppées
     */
    public function rewrapAll(): int
    {
        $lignes = $this->db->fetchAll(
            'SELECT id, workspace_id, master_key_version, wrapped_key, active FROM data_keys WHERE master_key_version <> ?',
            [$this->versionCourante]
        );
        $nombre = 0;
        foreach ($lignes as $ligne) {
            $cle = $this->deballer($ligne);
            $this->db->execute(
                'UPDATE data_keys SET master_key_version = ?, wrapped_key = ? WHERE id = ? AND master_key_version = ?',
                [$this->versionCourante, $this->envelopper($cle->key), $cle->id, (int) $ligne['master_key_version']]
            );
            $nombre++;
        }
        return $nombre;
    }

    private function creer(?string $workspaceId): DataKey
    {
        $brute = sodium_crypto_aead_xchacha20poly1305_ietf_keygen();
        $this->db->insert('data_keys', [
            'workspace_id' => $workspaceId,
            'master_key_version' => $this->versionCourante,
            'wrapped_key' => $this->envelopper($brute),
            'active' => 1,
            'active_scope' => $workspaceId ?? self::PORTEE_SYSTEME,
            'created_at' => Dates::toDb($this->clock->now()),
        ]);
        $cle = new DataKey((int) $this->db->lastInsertId(), $workspaceId, $brute, true);
        // Si la transaction englobante est annulée, la ligne n'existera pas :
        // ne pas garder en cache une clé qui chiffrerait des données perdues.
        $this->db->onRollback(function () use ($cle): void {
            unset($this->parId[$cle->id]);
            $portee = $cle->workspaceId ?? self::PORTEE_SYSTEME;
            if (isset($this->actives[$portee]) && $this->actives[$portee]->id === $cle->id) {
                unset($this->actives[$portee]);
            }
        });
        return $this->retenir($cle);
    }

    /** @return array<string, mixed>|null */
    private function lireActive(string $portee, bool $verrouiller): ?array
    {
        return $this->db->fetchOne(
            'SELECT id, workspace_id, master_key_version, wrapped_key, active FROM data_keys WHERE active_scope = ?'
                . ($verrouiller ? ' LOCK IN SHARE MODE' : ''),
            [$portee]
        );
    }

    private function retenir(DataKey $cle): DataKey
    {
        $this->parId[$cle->id] = $cle;
        if ($cle->active) {
            $this->actives[$cle->workspaceId ?? self::PORTEE_SYSTEME] = $cle;
        }
        return $cle;
    }

    private function envelopper(string $cle): string
    {
        $nonce = random_bytes(SODIUM_CRYPTO_SECRETBOX_NONCEBYTES);
        return base64_encode($nonce . sodium_crypto_secretbox($cle, $nonce, $this->masterKey()));
    }

    /** @param array<string, mixed> $ligne */
    private function deballer(array $ligne): DataKey
    {
        $version = (int) $ligne['master_key_version'];
        $brut = base64_decode((string) $ligne['wrapped_key'], true);
        if ($brut === false || strlen($brut) <= SODIUM_CRYPTO_SECRETBOX_NONCEBYTES) {
            throw new CryptoException('Clé enveloppée malformée : ' . $ligne['id']);
        }
        $nonce = substr($brut, 0, SODIUM_CRYPTO_SECRETBOX_NONCEBYTES);
        $cle = sodium_crypto_secretbox_open(substr($brut, SODIUM_CRYPTO_SECRETBOX_NONCEBYTES), $nonce, $this->masterKey($version));
        if ($cle === false) {
            throw new CryptoException('Impossible de déballer la clé de données ' . $ligne['id'] . ' (mauvaise clé maîtresse ?).');
        }
        return new DataKey(
            (int) $ligne['id'],
            $ligne['workspace_id'] === null ? null : (string) $ligne['workspace_id'],
            $cle,
            (bool) $ligne['active'],
        );
    }
}
