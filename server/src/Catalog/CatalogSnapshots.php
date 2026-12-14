<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Db\Database;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Dates;
use VetNutri\Sync\RowCodec;

/**
 * Instantanés de la base partagée (étude : « Bases partagées », « Catalogue
 * commun ») : à chaque version publiée, un fichier JSON compressé (gzip)
 * produit une fois, hors de public/, puis servi tel quel par
 * GET /api/v1/catalog/snapshot.
 *
 * Contenu (non compressé), une ligne de table par ligne de texte :
 *
 *   {"format": "vetnutri-catalog-snapshot", "version": 3, "publishedAt": "…Z",
 *    "roomVersion": 43, "tables": {"RECETTES": [ {…}, … ], "FOOD": [ … ], …}}
 *
 * Tables du catalogue dans l'ordre topologique (RoomTables::ORDER), lignes
 * partagées non supprimées (fiches dépréciées comprises : les anciennes
 * rations en ont besoin), triées par clé primaire serveur. Chaque ligne a
 * exactement les colonnes Room ; celles des tables versionnées portent en plus
 * « _server » : {"version", "deprecated", "remplacePar"} (colonnes serveur ;
 * pour FOOD, version et deprecated reprennent les colonnes Room du même nom).
 *
 * L'empreinte SHA-256 du JSON NON compressé est enregistrée dans
 * catalog_versions.snapshot_sha256 ; le contenu est déterministe pour un état
 * donné de la base partagée.
 */
final class CatalogSnapshots
{
    public const FORMAT = 'vetnutri-catalog-snapshot';

    /** Clé des colonnes serveur d'une fiche versionnée, dans une ligne. */
    public const SERVER_KEY = '_server';

    private const PREFIXE = 'catalog-';
    private const SUFFIXE = '.json.gz';
    private const TAILLE_BLOC = 262144;

    /** Âge (secondes) au-delà duquel un fichier temporaire est abandonné. */
    private const AGE_TEMPORAIRE = 3600;

    public function __construct(
        private readonly Database $db,
        private readonly RowCodec $codec,
        private readonly string $dossier,
    ) {
    }

    public function directory(): string
    {
        return $this->dossier;
    }

    /** Fichier de l'instantané d'une version. */
    public function path(int $version): string
    {
        return $this->dossier . '/' . self::PREFIXE . $version . self::SUFFIXE;
    }

    /**
     * Dernière version publiée dont l'instantané est en place (empreinte
     * enregistrée), ou null si aucune : une version validée dont l'instantané
     * s'écrit encore (ou n'a pas pu l'être) n'est pas annoncée aux clients.
     *
     * @return array{version: int, publishedAt: string, sha256: string|null}|null
     */
    public function latest(): ?array
    {
        return $this->derniere('WHERE snapshot_sha256 IS NOT NULL');
    }

    /** @return array{version: int, publishedAt: string, sha256: string|null}|null */
    private function derniere(string $condition = ''): ?array
    {
        $ligne = $this->db->fetchOne('SELECT version, published_at, snapshot_sha256 FROM catalog_versions ' . $condition . ' ORDER BY version DESC LIMIT 1');
        if ($ligne === null) {
            return null;
        }
        return [
            'version' => (int) $ligne['version'],
            'publishedAt' => (string) Dates::dbToIso((string) $ligne['published_at']),
            'sha256' => $ligne['snapshot_sha256'] === null ? null : (string) $ligne['snapshot_sha256'],
        ];
    }

    /**
     * Écrit l'instantané de l'état de la base partagée tel que la connexion le
     * voit dans un fichier temporaire du dossier (à installer par install(),
     * ou à supprimer). Voir publishSnapshot() : écriture hors de la transaction
     * de publication, sur une lecture cohérente.
     *
     * @return array{temporary: string, sha256: string, bytes: int, compressedBytes: int, rows: int}
     */
    public function write(int $version, string $publishedAtIso): array
    {
        $this->preparerDossier();
        $this->nettoyerTemporaires();
        $temporaire = sprintf('%s/.%s%d%s.%s.tmp', $this->dossier, self::PREFIXE, $version, self::SUFFIXE, bin2hex(random_bytes(6)));
        $gz = @gzopen($temporaire, 'wb6');
        if ($gz === false) {
            throw new \RuntimeException('Écriture impossible dans le dossier des instantanés : ' . $this->dossier);
        }
        $hash = hash_init('sha256');
        $octets = 0;
        $lignes = 0;
        $bloc = '';
        $ecrire = static function (string $texte, bool $vider = false) use ($gz, $hash, &$octets, &$bloc): void {
            $bloc .= $texte;
            if ($vider || strlen($bloc) >= self::TAILLE_BLOC) {
                hash_update($hash, $bloc);
                $octets += strlen($bloc);
                if ($bloc !== '' && gzwrite($gz, $bloc) === false) {
                    throw new \RuntimeException('Écriture de l\'instantané impossible.');
                }
                $bloc = '';
            }
        };

        try {
            $ecrire(sprintf(
                "{\"format\": %s, \"version\": %d, \"publishedAt\": %s, \"roomVersion\": %d, \"tables\": {",
                self::json(self::FORMAT),
                $version,
                self::json($publishedAtIso),
                RoomTables::ROOM_VERSION
            ));
            $premiereTable = true;
            foreach (self::tables() as $table) {
                $ecrire(($premiereTable ? "\n" : ",\n") . self::json($table) . ': [');
                $premiereTable = false;
                $premiere = true;
                foreach ($this->sharedRows($table) as $ligne) {
                    $ecrire(($premiere ? "\n" : ",\n") . self::json($ligne));
                    $premiere = false;
                    $lignes++;
                }
                $ecrire($premiere ? ']' : "\n]");
            }
            $ecrire("\n}}\n", true);
        } catch (\Throwable $e) {
            gzclose($gz);
            @unlink($temporaire);
            throw $e;
        }
        gzclose($gz);
        clearstatcache(true, $temporaire);
        return [
            'temporary' => $temporaire,
            'sha256' => hash_final($hash),
            'bytes' => $octets,
            'compressedBytes' => (int) filesize($temporaire),
            'rows' => $lignes,
        ];
    }

    /**
     * Met en place l'instantané d'une version (renommage atomique) et supprime
     * ceux des versions antérieures à la précédente (un client peut être en
     * train de télécharger la précédente).
     */
    public function install(string $temporaire, int $version): void
    {
        $final = $this->path($version);
        @chmod($temporaire, 0640);
        if (!@rename($temporaire, $final)) {
            @unlink($temporaire);
            throw new \RuntimeException('Mise en place de l\'instantané impossible : ' . $final);
        }
        foreach (glob($this->dossier . '/' . self::PREFIXE . '*' . self::SUFFIXE) ?: [] as $fichier) {
            if (preg_match('/' . preg_quote(self::PREFIXE, '/') . '(\d+)' . preg_quote(self::SUFFIXE, '/') . '$/', $fichier, $m) === 1
                && (int) $m[1] < $version - 1) {
                @unlink($fichier);
            }
        }
    }

    /**
     * Instantané d'une version déjà VALIDÉE (après le commit de l'import ou de
     * la publication, verrou nommé du catalogue toujours tenu) : écrit dans une
     * transaction de lecture seule (REPEATABLE READ : toutes les tables lues
     * dans le même état, sans verrou de ligne), mis en place, puis son
     * empreinte enregistrée, ce qui rend la version visible (latest()). Les
     * écritures de la version ne gardent donc pas leurs verrous pendant les
     * secondes que prend l'écriture du fichier.
     *
     * @return array{sha256: string, bytes: int, compressedBytes: int, rows: int}
     */
    public function publishSnapshot(int $version, string $publishedAtIso): array
    {
        /** @var array{temporary: string, sha256: string, bytes: int, compressedBytes: int, rows: int} $ecrit */
        $ecrit = $this->db->transaction(fn (): array => $this->write($version, $publishedAtIso), Database::REPEATABLE_READ);
        $this->install($ecrit['temporary'], $version);
        $this->db->execute('UPDATE catalog_versions SET snapshot_sha256 = ? WHERE version = ?', [$ecrit['sha256'], $version]);
        unset($ecrit['temporary']);
        return $ecrit;
    }

    /**
     * Régénère l'instantané de la dernière version publiée (fichier perdu,
     * nouveau dossier, publication interrompue avant son instantané). Si le
     * contenu diffère de l'empreinte enregistrée, l'empreinte est mise à jour.
     * Verrou nommé du catalogue tenu par l'appelant (CatalogImporter::rebuildSnapshot()).
     *
     * @return array{version: int, sha256: string, bytes: int, compressedBytes: int, rows: int, sha256Changed: bool}
     */
    public function rebuildLatest(): array
    {
        $derniere = $this->derniere() ?? throw new CatalogImportException('Aucune version publiée : rien à régénérer.');
        $resultat = $this->publishSnapshot($derniere['version'], $derniere['publishedAt']);
        return [
            'version' => $derniere['version'],
            'sha256' => $resultat['sha256'],
            'bytes' => $resultat['bytes'],
            'compressedBytes' => $resultat['compressedBytes'],
            'rows' => $resultat['rows'],
            'sha256Changed' => $resultat['sha256'] !== $derniere['sha256'],
        ];
    }

    /**
     * Lignes partagées non supprimées d'une table, au format de l'instantané,
     * en flux (requête non tamponnée).
     *
     * @return \Generator<int, array<string, mixed>>
     */
    public function sharedRows(string $table): \Generator
    {
        $ordre = implode(', ', array_map(static fn (string $c): string => '`' . $c . '`', RoomTables::TABLES[$table]['serverPrimaryKey']));
        $versionnee = in_array($table, DataSchema::VERSIONED_TABLES, true);
        foreach ($this->db->stream('SELECT * FROM `' . $table . '` WHERE `workspace_id` IS NULL AND `deleted` = 0 ORDER BY ' . $ordre) as $stocke) {
            yield self::withServerColumns($table, $this->codec->fromStored($table, $stocke), $stocke, $versionnee);
        }
    }

    /**
     * Ligne Room complétée des colonnes serveur d'une fiche versionnée.
     *
     * @param array<string, mixed> $room
     * @param array<string, mixed> $stocke
     * @return array<string, mixed>
     */
    public static function withServerColumns(string $table, array $room, array $stocke, ?bool $versionnee = null): array
    {
        if ($versionnee ?? in_array($table, DataSchema::VERSIONED_TABLES, true)) {
            $room[self::SERVER_KEY] = [
                'version' => (int) $stocke['version'],
                'deprecated' => (int) $stocke['deprecated'] !== 0,
                'remplacePar' => $stocke['remplacePar'] === null ? null : (string) $stocke['remplacePar'],
            ];
        }
        return $room;
    }

    /** Tables du catalogue dans l'ordre topologique. @return list<string> */
    public static function tables(): array
    {
        return array_values(array_filter(RoomTables::ORDER, static fn (string $t): bool => DataSchema::isCatalog($t)));
    }

    public static function json(mixed $valeur): string
    {
        return json_encode($valeur, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRESERVE_ZERO_FRACTION | JSON_THROW_ON_ERROR);
    }

    /**
     * Fichiers temporaires abandonnés (processus arrêté pendant l'écriture,
     * max_execution_time…) de plus d'une heure : supprimés. Seuls les noms
     * produits par write() sont visés (« .catalog-<n>.json.gz.<hex>.tmp »).
     */
    private function nettoyerTemporaires(): void
    {
        $limite = time() - self::AGE_TEMPORAIRE;
        foreach (scandir($this->dossier) ?: [] as $nom) {
            if (!preg_match('/^\.' . preg_quote(self::PREFIXE, '/') . '\d+' . preg_quote(self::SUFFIXE, '/') . '\.[0-9a-f]+\.tmp$/D', $nom)) {
                continue;
            }
            $chemin = $this->dossier . '/' . $nom;
            $date = @filemtime($chemin);
            if (is_file($chemin) && !is_link($chemin) && $date !== false && $date < $limite) {
                @unlink($chemin);
            }
        }
    }

    private function preparerDossier(): void
    {
        if (!is_dir($this->dossier) && !@mkdir($this->dossier, 0750, true) && !is_dir($this->dossier)) {
            throw new \RuntimeException('Dossier des instantanés impossible à créer : ' . $this->dossier);
        }
    }
}
