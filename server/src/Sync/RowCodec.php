<?php

declare(strict_types=1);

namespace VetNutri\Sync;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;

/**
 * Conversion d'une ligne entre le format d'échange de la synchronisation et
 * le stockage serveur.
 *
 * Format d'échange : objet JSON { colonneRoom: valeur } avec exactement les
 * colonnes Room de la table (RoomTables), noms Room casse comprise :
 *  - bool : true/false (0/1 acceptés en entrée) ;
 *  - int (32 bits signés), bigint (64 bits) : entier JSON ;
 *  - double : nombre fini (un entier JSON est accepté) ;
 *  - text : chaîne, au plus 191 caractères pour une clé (VARCHAR(191)),
 *    255 pour VARCHAR(255), 65 535 octets pour TEXT, 16 Mo pour MEDIUMTEXT ;
 *    une colonne de clé (clé primaire, clé d'identité, clé étrangère, index
 *    unique) ne finit pas par une espace : les clés serveur sont en
 *    utf8mb4_bin, classement PAD SPACE (« Fer » et « Fer  » y sont égales,
 *    pas dans Room) ;
 *  - null seulement pour une colonne nullable côté serveur ;
 *  - colonnes ignorées (IGNORED_COLUMNS : ESPECES_ALIMENTS.id, clé
 *    auto-incrémentée de Room propre à chaque appareil) : toujours null en
 *    sortie, toute valeur reçue est remplacée par null.
 *
 * Taille d'une ligne stockée bornée (maxRowBytes, chiffré compris) : une
 * ligne trop grosse est refusée seule (value_too_long) au lieu de dépasser
 * max_allowed_packet et de faire échouer tout l'envoi.
 *
 * Stockage : colonnes chiffrées (DataSchema::ENCRYPTED_COLUMNS) chiffrées avec
 * la clé de l'espace sous <colonne>_enc, index aveugle <colonne>_bidx
 * (EXAM_GRADES.studentId). Les colonnes serveur (workspace_id, created_by,
 * row_version…) ne passent jamais par ici.
 */
final class RowCodec
{
    private const INT_MIN = -2147483648;
    private const INT_MAX = 2147483647;
    private const TEXT_MAX_BYTES = 65535;
    private const MEDIUMTEXT_MAX_BYTES = 16777215;

    /** Taille stockée maximale d'une ligne par défaut (sync.max_row_bytes). */
    public const DEFAULT_MAX_ROW_BYTES = 8 * 1024 * 1024;

    /**
     * Colonnes Room transportées sans valeur : clé auto-incrémentée remplacée
     * côté serveur par une clé naturelle (DataSchema::NATURAL_PRIMARY_KEYS).
     */
    public const IGNORED_COLUMNS = ['ESPECES_ALIMENTS' => ['id']];

    /** @var array<string, list<string>> colonnes de clé par table */
    private static array $colonnesCle = [];

    public function __construct(
        private readonly FieldCipher $cipher,
        private readonly BlindIndex $blindIndex,
        private readonly int $maxRowBytes = self::DEFAULT_MAX_ROW_BYTES,
    ) {
    }

    public static function isSyncTable(string $table): bool
    {
        return isset(RoomTables::TABLES[$table]);
    }

    /**
     * Métadonnées générées d'une table (voir RoomTables).
     *
     * @return array<string, mixed>
     */
    public static function meta(string $table): array
    {
        return RoomTables::TABLES[$table] ?? throw new \InvalidArgumentException('Table non synchronisée : ' . $table);
    }

    /**
     * Valide une ligne reçue et renvoie ses valeurs Room typées (dans l'ordre
     * du schéma). $cleSeulement : seules les colonnes de la clé d'identité
     * sont exigées (suppression) ; les autres, si présentes, sont validées.
     *
     * @return array<string, mixed>
     * @throws ChangeRejected
     */
    public function validate(string $table, mixed $ligne, bool $cleSeulement = false): array
    {
        if (!is_array($ligne) || ($ligne !== [] && array_is_list($ligne))) {
            throw ChangeRejected::rejected('invalid_row', 'La ligne doit être un objet JSON.');
        }
        $meta = self::meta($table);
        $colonnes = $meta['columns'];
        foreach (array_keys($ligne) as $nom) {
            if (!isset($colonnes[(string) $nom])) {
                throw ChangeRejected::rejected('unknown_column', sprintf('Colonne inconnue pour %s : « %s ».', $table, self::extrait((string) $nom)));
            }
        }
        $exigees = $cleSeulement ? $meta['syncKey'] : array_keys($colonnes);
        $resultat = [];
        foreach ($colonnes as $nom => $colonne) {
            if (!array_key_exists($nom, $ligne)) {
                if (in_array($nom, $exigees, true)) {
                    throw ChangeRejected::rejected('missing_column', sprintf('Colonne manquante pour %s : « %s ».', $table, $nom));
                }
                continue;
            }
            $valeur = self::valeur($table, $nom, $colonne, $ligne[$nom]);
            if (is_string($valeur) && str_ends_with($valeur, ' ') && in_array($nom, self::keyColumns($table), true)) {
                throw ChangeRejected::rejected(
                    'invalid_key',
                    sprintf('La valeur de la colonne de clé %s.%s ne doit pas finir par une espace.', $table, $nom)
                );
            }
            $resultat[$nom] = in_array($nom, self::IGNORED_COLUMNS[$table] ?? [], true) ? null : $valeur;
        }
        return $resultat;
    }

    /**
     * Colonnes Room qui servent de clé : clé primaire Room, clé d'identité,
     * clé primaire serveur, clés étrangères, index uniques.
     *
     * @return list<string>
     */
    public static function keyColumns(string $table): array
    {
        if (!isset(self::$colonnesCle[$table])) {
            $meta = self::meta($table);
            $colonnes = [...$meta['primaryKey'], ...$meta['syncKey'], ...$meta['serverPrimaryKey']];
            foreach ($meta['foreignKeys'] as $fk) {
                array_push($colonnes, ...$fk['columns']);
            }
            foreach ($meta['uniqueIndices'] as $index) {
                array_push($colonnes, ...$index);
            }
            self::$colonnesCle[$table] = array_values(array_unique(array_filter(
                $colonnes,
                static fn (string $c): bool => isset($meta['columns'][$c]) && !in_array($c, self::IGNORED_COLUMNS[$table] ?? [], true)
            )));
        }
        return self::$colonnesCle[$table];
    }

    /**
     * Valeurs de la clé primaire SERVEUR d'une ligne Room de l'espace
     * (portée, index aveugle compris) : colonne stockée => valeur.
     *
     * @param array<string, mixed> $room valeurs Room validées (clé d'identité au moins)
     * @return array<string, mixed>
     */
    public function serverKey(string $table, string $workspaceId, array $room): array
    {
        $cle = [];
        foreach (self::meta($table)['serverPrimaryKey'] as $colonne) {
            $cle[$colonne] = match (true) {
                $colonne === DataSchema::scopeColumn($table) && !array_key_exists($colonne, $room) => $workspaceId,
                str_ends_with($colonne, DataSchema::BLIND_INDEX_SUFFIX) => $this->blindIndexOf(
                    $table,
                    substr($colonne, 0, -strlen(DataSchema::BLIND_INDEX_SUFFIX)),
                    $workspaceId,
                    (string) $room[substr($colonne, 0, -strlen(DataSchema::BLIND_INDEX_SUFFIX))]
                ),
                default => $room[$colonne],
            };
        }
        return $cle;
    }

    /**
     * Valeurs stockées des colonnes Room (chiffrées s'il y a lieu, index
     * aveugles compris) d'une ligne complète de l'espace.
     *
     * @param array<string, mixed> $room
     * @return array<string, mixed> colonne stockée => valeur
     * @throws ChangeRejected valeur chiffrée trop longue pour sa colonne
     */
    public function toStored(string $table, string $workspaceId, array $room): array
    {
        $meta = self::meta($table);
        $stocke = [];
        foreach ($meta['columns'] as $nom => $colonne) {
            $valeur = $room[$nom];
            $stocke[$colonne['stored']] = is_bool($valeur) ? (int) $valeur : $valeur;
        }
        foreach (DataSchema::BLIND_INDEXED_COLUMNS[$table] ?? [] as $nom) {
            $stocke[$nom . DataSchema::BLIND_INDEX_SUFFIX] = $this->blindIndexOf($table, $nom, $workspaceId, (string) $room[$nom]);
        }
        $idLigne = null;
        foreach ($meta['columns'] as $nom => $colonne) {
            if (!DataSchema::isEncrypted($table, $nom) || $room[$nom] === null) {
                continue;
            }
            $idLigne ??= DataSchema::cipherRowId($table, $stocke);
            $chiffre = $this->cipher->encrypt($workspaceId, $table, $nom, $idLigne, (string) $room[$nom]);
            if (strlen($chiffre) > self::maxOctets($colonne['sql'])) {
                throw ChangeRejected::rejected('value_too_long', sprintf('Valeur trop longue pour %s.%s.', $table, $nom));
            }
            $stocke[$colonne['stored']] = $chiffre;
        }
        $taille = 0;
        foreach ($stocke as $valeur) {
            $taille += is_string($valeur) ? strlen($valeur) : 8;
        }
        if ($taille > $this->maxRowBytes) {
            throw ChangeRejected::rejected(
                'value_too_long',
                sprintf('Ligne trop grosse pour %s : %d octets au plus une fois stockée.', $table, $this->maxRowBytes)
            );
        }
        return $stocke;
    }

    /**
     * Ligne Room (déchiffrée, typée) d'une ligne serveur d'un espace.
     *
     * @param array<string, mixed> $stocke ligne lue en base (SELECT *)
     * @return array<string, mixed>
     */
    public function fromStored(string $table, array $stocke): array
    {
        $meta = self::meta($table);
        $espace = $stocke['workspace_id'] === null ? null : (string) $stocke['workspace_id'];
        $idLigne = null;
        $room = [];
        foreach ($meta['columns'] as $nom => $colonne) {
            $valeur = $stocke[$colonne['stored']];
            if ($valeur !== null && DataSchema::isEncrypted($table, $nom)) {
                $idLigne ??= DataSchema::cipherRowId($table, $stocke);
                $valeur = $this->cipher->decrypt($espace, $table, $nom, $idLigne, (string) $valeur);
            }
            if (in_array($nom, self::IGNORED_COLUMNS[$table] ?? [], true)) {
                $valeur = null;
            }
            $room[$nom] = $valeur === null ? null : match ($colonne['type']) {
                'bool' => (bool) $valeur,
                'int', 'bigint' => (int) $valeur,
                'double' => (float) $valeur,
                default => (string) $valeur,
            };
        }
        return $room;
    }

    private function blindIndexOf(string $table, string $colonne, string $workspaceId, string $valeur): string
    {
        return $this->blindIndex->compute(
            DataSchema::blindIndexUsage($table, $colonne),
            DataSchema::blindIndexInput($workspaceId, $valeur)
        );
    }

    /**
     * @param array{type: string, nullable: bool, sql: string, stored: string} $colonne
     * @throws ChangeRejected
     */
    private static function valeur(string $table, string $nom, array $colonne, mixed $valeur): mixed
    {
        $champ = $table . '.' . $nom;
        if ($valeur === null) {
            if (!$colonne['nullable']) {
                throw ChangeRejected::rejected('null_not_allowed', sprintf('La colonne %s ne peut pas être nulle.', $champ));
            }
            return null;
        }
        $invalide = static fn (string $attendu): ChangeRejected => ChangeRejected::rejected(
            'invalid_type',
            sprintf('Valeur invalide pour %s : %s attendu.', $champ, $attendu)
        );
        switch ($colonne['type']) {
            case 'bool':
                if (is_bool($valeur)) {
                    return $valeur;
                }
                if ($valeur === 0 || $valeur === 1) {
                    return $valeur === 1;
                }
                throw $invalide('booléen');
            case 'int':
                if (!is_int($valeur) || $valeur < self::INT_MIN || $valeur > self::INT_MAX) {
                    throw $invalide('entier sur 32 bits');
                }
                return $valeur;
            case 'bigint':
                if (!is_int($valeur)) {
                    throw $invalide('entier sur 64 bits');
                }
                return $valeur;
            case 'double':
                if (is_int($valeur)) {
                    return (float) $valeur;
                }
                if (!is_float($valeur) || !is_finite($valeur)) {
                    throw $invalide('nombre fini');
                }
                return $valeur;
            default:
                if (!is_string($valeur)) {
                    throw $invalide('texte');
                }
                $sql = $colonne['sql'];
                $trop = preg_match('/^VARCHAR\((\d+)\)$/', $sql, $m) === 1
                    ? mb_strlen($valeur, 'UTF-8') > (int) $m[1]
                    : strlen($valeur) > self::maxOctets($sql);
                if ($trop) {
                    throw ChangeRejected::rejected('value_too_long', sprintf('Valeur trop longue pour %s.', $champ));
                }
                return $valeur;
        }
    }

    private static function maxOctets(string $sql): int
    {
        return match ($sql) {
            'TEXT' => self::TEXT_MAX_BYTES,
            'MEDIUMTEXT' => self::MEDIUMTEXT_MAX_BYTES,
            default => throw new \LogicException('Type texte inattendu : ' . $sql),
        };
    }

    /** Nom de colonne reçu, tronqué pour un message d'erreur. */
    private static function extrait(string $nom): string
    {
        $nom = preg_replace('/[\x00-\x1F\x7F]/u', '?', $nom) ?? '?';
        return mb_strlen($nom) > 64 ? mb_substr($nom, 0, 64) . '…' : $nom;
    }
}
