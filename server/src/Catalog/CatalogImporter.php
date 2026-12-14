<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Admin\AdminLog;
use VetNutri\Db\Database;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Sync\ChangeRejected;
use VetNutri\Sync\RowCodec;

/**
 * Import du catalogue partagé depuis le fichier de lignes Room produit par la
 * tâche Gradle exportCatalogRows (format « vetnutri-room-rows ») et
 * publication d'une nouvelle version de la base partagée.
 *
 *  - lignes validées par le codec de la synchronisation (colonnes exactement
 *    Room, types, longueurs), clés étrangères Room vérifiées ;
 *  - base PARTAGÉE : workspace_id NULL, workspace_scope '' ;
 *  - une version (catalog_versions) par import qui change quelque chose :
 *    server_revision des lignes écrites = numéro de la version ; historique
 *    (catalog_history) PAR FICHE : une ligne par fiche créée, modifiée,
 *    dépréciée ou supprimée, et une ligne par fiche et par table enfant pour
 *    ses lignes enfants (valeurs nutritionnelles…) ; seules les colonnes
 *    changées sont gardées (ligne complète pour une suppression, rien pour
 *    une création : la base et l'instantané la contiennent) ;
 *  - idempotent : un fichier identique à la base ne crée aucune version ; le
 *    même fichier que la dernière version (empreinte SHA-256) s'arrête avant
 *    toute lecture de la base ;
 *  - identifiants des fiches racines du fichier réservés (ReservedIds) dans
 *    une transaction validée AVANT l'import : la synchronisation ne peut plus
 *    créer de fiche personnelle sous l'un d'eux ;
 *  - identifiant déjà pris par une fiche PERSONNELLE (créée avant sa
 *    réservation, supprimée ou non) : la fiche est reprise dans la base
 *    partagée (avec ses lignes enfants), écrasée par le contenu du fichier et
 *    l'opération notée dans admin_log (catalog_import_takeover) ; l'import
 *    n'échoue pas ;
 *  - ligne partagée absente du fichier : jamais supprimée physiquement ;
 *    deprecated = 1 pour une fiche versionnée (VERSIONED_TABLES), sinon
 *    deleted = 1, sauf si elle appartient (lien d'appartenance) à une fiche
 *    versionnée elle aussi absente : elle reste alors telle quelle avec sa
 *    fiche dépréciée (valeurs nutritionnelles d'un aliment retiré…) ; un
 *    aliment SANS CONTENU absent du fichier (aucune valeur nutritionnelle,
 *    ni remplaçant, cité nulle part) est supprimé logiquement, pas déprécié,
 *    même s'il avait été déprécié par un import précédent ;
 *  - décisions des administrateurs (publications) respectées : une fiche
 *    remplacée (remplacePar) ou retirée du marché (catalog_history « retire »)
 *    reste dépréciée même si le fichier la contient encore ; une fiche créée
 *    par une publication (création, nouvelle version, fiche personnelle
 *    acceptée) absente du fichier est gardée, pas dépréciée ;
 *  - règle des versions : une fiche existante remplacée, ou citée par une
 *    donnée d'un espace (ration, recette, consultation, fiche personnelle),
 *    dont le fichier changerait le contenu (ligne principale ou lignes
 *    enfants) fait refuser tout l'import, avec la liste de ces fiches ; à
 *    publier par une nouvelle version (POST /admin/catalog/fiches/…/
 *    new-version), ou option $miseAJourEnPlacePermise
 *    (--allow-in-place-update) pour l'accepter en connaissance de cause ;
 *  - une seule transaction (READ COMMITTED, relancée sur interblocage) ;
 *    lectures sans verrou : seules les lignes écrites sont verrouillées
 *    (la synchronisation n'écrit jamais une ligne partagée, et GET_LOCK
 *    sérialise les imports) ; instantané écrit après validation, hors de la
 *    transaction (CatalogSnapshots::publishSnapshot, verrou nommé tenu).
 *
 * Mémoire bornée : le fichier est lu en flux (JsonStreamReader), une table à
 * la fois dans l'ordre des clés étrangères, par lots ; seules les empreintes
 * des clés vues restent en mémoire (~70 octets par ligne).
 */
final class CatalogImporter
{
    public const FORMAT = 'vetnutri-room-rows';

    public const STATUS_PUBLISHED = 'published';
    public const STATUS_UNCHANGED = 'unchanged';

    /**
     * Préfixe du verrou nommé MySQL (un seul import à la fois). Le verrou porte
     * sur toute l'instance SQL : son nom comprend la base (lockName()).
     */
    public const LOCK_PREFIX = 'vetnutri_catalog_import:';

    /** Retrait massif (fichier tronqué ?) : au-delà de ce ratio et de ce nombre, refus sauf option. */
    public const MASS_REMOVAL_RATIO = 0.2;
    public const MASS_REMOVAL_MIN_ROWS = 10;

    private const LOT_MAX = 500;
    private const PARAMETRES_MAX = 30000;
    private const LONGUEUR_ID_HISTORIQUE = 191;
    private const COLONNES_HISTORIQUE = 7;

    /** @var array<string, array<string, true>> empreintes des clés vues, par table */
    private array $vues = [];

    /** @var array<string, array<string, string>> sort des lignes absentes (deprecate, delete, keep) par table */
    private array $sorts = [];

    /** @var array<string, bool> cache des fiches partagées citées hors du fichier */
    private array $partagees = [];

    /** @var list<list<mixed>> lignes d'historique en attente */
    private array $historique = [];

    /** @var array<string, array<string, array{avant: array<string, mixed>, apres: array<string, mixed>}>> historique des lignes enfants, par table et par fiche */
    private array $groupes = [];

    /** @var array<string, array<string, true>> fiches créées par cet import, par table */
    private array $fichesCreees = [];

    /** @var array<string, string|null> protection d'une fiche existante (« table\0id » => replaced, cited ou null) */
    private array $protections = [];

    /** @var array<string, string> fiches protégées que le fichier modifierait en place (« table\0id » => raison) */
    private array $enPlace = [];

    private bool $enPlacePermis = false;

    /** @var array<string, string> table enfant => table de sa fiche (lien d'appartenance) */
    private static array $fichesParente = [];

    private ?string $nomVerrou = null;

    /** @var array<string, array<string, int>> compteurs par table */
    private array $stats = [];

    private int $version = 0;
    private string $maintenant = '';
    private string $maintenantSecondes = '';
    private int $ecritures = 0;
    private string $tableCourante = '';

    public function __construct(
        private readonly Database $db,
        private readonly RowCodec $codec,
        private readonly CatalogSnapshots $snapshots,
        private readonly AdminLog $log,
        private readonly Clock $clock,
        private readonly ReservedIds $reservedIds,
        private readonly Citations $citations,
    ) {
    }

    /** Nom du verrou d'import, propre à la base courante (64 caractères au plus). */
    public function lockName(): string
    {
        return $this->nomVerrou ??= self::LOCK_PREFIX . sha1((string) $this->db->fetchValue('SELECT DATABASE()'));
    }

    /**
     * Régénère l'instantané de la dernière version publiée (bin/import-catalog.php
     * --rebuild-snapshot), sous le verrou nommé du catalogue : une publication
     * (import, proposition acceptée) ne peut pas valider une version N+1 entre
     * la lecture de la dernière version et la lecture de ses lignes (l'instantané
     * de N contiendrait N+1), et deux régénérations ne s'écrasent pas.
     *
     * @return array{version: int, sha256: string, bytes: int, compressedBytes: int, rows: int, sha256Changed: bool}
     * @throws CatalogImportException publication en cours, ou aucune version publiée
     */
    public function rebuildSnapshot(): array
    {
        $verrou = $this->lockName();
        if ((int) $this->db->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]) !== 1) {
            throw new CatalogImportException('Une publication du catalogue est en cours sur cette base : réessayez plus tard.');
        }
        try {
            return $this->snapshots->rebuildLatest();
        } finally {
            $this->db->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
        }
    }

    /**
     * Importe le fichier et publie une version s'il change la base partagée.
     *
     * @return array{
     *     status: string,
     *     version: int,
     *     sourceVersion: string|null,
     *     tables: array<string, array<string, int>>,
     *     snapshot: array{sha256: string, bytes: int, compressedBytes: int, rows: int, path: string}|null
     * }
     *   status published (version = nouvelle version) ou unchanged (version =
     *   dernière version publiée, 0 si aucune)
     * @throws CatalogImportException fichier refusé ; rien n'est écrit
     */
    public function import(string $chemin, ?string $notes = null, bool $retraitMassifPermis = false, bool $miseAJourEnPlacePermise = false, bool $recomparer = false): array
    {
        $this->reinitialiser();
        $this->enPlacePermis = $miseAJourEnPlacePermise;
        $lecteur = new JsonStreamReader($chemin);
        $entete = $this->indexer($lecteur);
        $empreinte = (string) hash_file('sha256', $chemin);

        $verrou = $this->lockName();
        if ((int) $this->db->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]) !== 1) {
            throw new CatalogImportException('Un autre import du catalogue est en cours sur cette base : réessayez plus tard.');
        }
        try {
            $derniere = $this->db->fetchOne('SELECT version, source_sha256 FROM catalog_versions ORDER BY version DESC LIMIT 1');
            // $recomparer (--recheck) : compare quand même le fichier à la base (règle d'import
            // changée depuis la dernière version, base retouchée).
            if (!$recomparer && $derniere !== null && $derniere['source_sha256'] === $empreinte) {
                // Même fichier que la dernière version publiée : rien à lire ni à verrouiller.
                return [
                    'status' => self::STATUS_UNCHANGED,
                    'version' => (int) $derniere['version'],
                    'sourceVersion' => $entete['sourceVersion'],
                    'tables' => [],
                    'snapshot' => null,
                    'sameFile' => true,
                ];
            }
            $this->reserverFichier($lecteur, $entete);
            for ($essai = 1; ; $essai++) {
                try {
                    return $this->importerVerrouille($lecteur, $entete, $notes, $retraitMassifPermis, $empreinte);
                } catch (\PDOException $e) {
                    if (!Database::isDeadlock($e) || $essai >= 2) {
                        throw $e;
                    }
                    $this->reinitialiser();
                }
            }
        } finally {
            $this->db->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
        }
    }

    /**
     * Réserve les identifiants des fiches racines d'un fichier sans rien
     * publier (bin/import-catalog.php --reserve) : à faire dès que le fichier
     * de la prochaine version est connu, pour qu'aucune fiche personnelle ne
     * soit créée d'ici là sous l'un de ses identifiants.
     *
     * @return array{reserved: int, alreadyReserved: int, personal: int}
     *   personal : identifiants déjà pris par une fiche personnelle (elle sera
     *   reprise dans la base partagée à l'import)
     * @throws CatalogImportException fichier refusé
     */
    public function reserve(string $chemin): array
    {
        $this->reinitialiser();
        $lecteur = new JsonStreamReader($chemin);
        return $this->reserverFichier($lecteur, $this->indexer($lecteur));
    }

    /**
     * @param array{format: string, roomVersion: int, sourceVersion: string|null, positions: array<string, int>, rows: array<string, int>} $entete
     * @return array{reserved: int, alreadyReserved: int, personal: int}
     */
    private function reserverFichier(JsonStreamReader $lecteur, array $entete): array
    {
        $maintenant = Dates::toDb($this->clock->now());
        $total = ['reserved' => 0, 'alreadyReserved' => 0, 'personal' => 0];
        foreach (ReservedIds::reservableTables() as $table) {
            $lecteur->seek($entete['positions'][$table]);
            if (!$lecteur->open('[')) {
                continue;
            }
            $index = 0;
            $lot = [];
            do {
                $ligne = $lecteur->readValue(1);
                $index++;
                try {
                    $room = $this->codec->validate($table, $ligne);
                } catch (ChangeRejected $e) {
                    throw new CatalogImportException(sprintf('%s, ligne %d : %s', $table, $index, $e->getMessage()));
                }
                $lot[] = [$table, (string) ReservedIds::rowId($table, $room)];
                if (count($lot) >= self::LOT_MAX) {
                    $this->reserverLot($lot, $maintenant, $total);
                    $lot = [];
                }
            } while ($lecteur->nextOrClose(']'));
            if ($lot !== []) {
                $this->reserverLot($lot, $maintenant, $total);
            }
        }
        return $total;
    }

    /**
     * @param list<array{0: string, 1: string}> $lot
     * @param array{reserved: int, alreadyReserved: int, personal: int} $total
     */
    private function reserverLot(array $lot, string $maintenant, array &$total): void
    {
        $this->db->transaction(function () use ($lot, $maintenant, &$total): void {
            $nouvelles = $this->reservedIds->reserve($lot, $maintenant);
            $total['reserved'] += $nouvelles;
            $total['alreadyReserved'] += count($lot) - $nouvelles;
        });
        $table = $lot[0][0];
        $ids = array_column($lot, 1);
        $total['personal'] += (int) $this->db->fetchValue(
            'SELECT COUNT(*) FROM ' . self::q($table) . ' WHERE `workspace_id` IS NOT NULL AND '
            . self::q(RowCodec::meta($table)['syncKey'][0]) . ' IN (' . implode(', ', array_fill(0, count($ids), '?')) . ')',
            $ids
        );
    }

    /**
     * @param array{format: string, roomVersion: int, sourceVersion: string|null, positions: array<string, int>, rows: array<string, int>} $entete
     * @return array<string, mixed>
     */
    private function importerVerrouille(JsonStreamReader $lecteur, array $entete, ?string $notes, bool $retraitMassifPermis, string $empreinte): array
    {
        try {
            $resultat = $this->db->transaction(function () use ($lecteur, $entete, $notes, $retraitMassifPermis, $empreinte): array {
                $maintenant = $this->clock->now()->setTimezone(new \DateTimeZone('UTC'));
                $this->maintenant = $maintenant->format('Y-m-d H:i:s.v');
                $this->maintenantSecondes = Dates::toDb($maintenant);
                $this->version = (int) $this->db->fetchValue('SELECT COALESCE(MAX(version), 0) + 1 FROM catalog_versions FOR UPDATE');
                $this->db->insert('catalog_versions', [
                    'version' => $this->version,
                    'published_at' => $this->maintenantSecondes,
                    'published_by' => null,
                    'notes' => $notes ?? self::notesParDefaut($entete['sourceVersion']),
                    'snapshot_sha256' => null,
                    'source_sha256' => $empreinte,
                ]);

                foreach (CatalogSnapshots::tables() as $table) {
                    $this->tableCourante = $table;
                    $this->stats[$table] = [
                        'rows' => 0, 'created' => 0, 'updated' => 0, 'unchanged' => 0, 'deprecated' => 0, 'deleted' => 0, 'kept' => 0,
                        'duplicates' => 0, 'takenOver' => 0, 'keptRetired' => 0, 'keptPublished' => 0, 'inPlace' => 0,
                    ];
                    $this->importerTable($lecteur, $table, $entete['positions'][$table]);
                    $this->viderHistorique(true);
                }
                $this->tableCourante = '';
                $this->traiterAbsentes($retraitMassifPermis);
                $this->viderHistorique(true);
                $this->refuserModificationsEnPlace();

                if ($this->ecritures === 0) {
                    throw new NothingChanged();
                }

                $this->log->record(null, 'catalog_import', 'catalog_version', (string) $this->version, [
                    'source' => 'cli',
                    'sourceVersion' => $entete['sourceVersion'],
                    'created' => array_sum(array_column($this->stats, 'created')),
                    'updated' => array_sum(array_column($this->stats, 'updated')),
                    'deprecated' => array_sum(array_column($this->stats, 'deprecated')),
                    'deleted' => array_sum(array_column($this->stats, 'deleted')),
                    'takenOver' => array_sum(array_column($this->stats, 'takenOver')),
                    'sourceSha256' => $empreinte,
                ]);
                return [
                    'status' => self::STATUS_PUBLISHED,
                    'version' => $this->version,
                    'sourceVersion' => $entete['sourceVersion'],
                    'tables' => $this->stats,
                ];
            }, Database::READ_COMMITTED);
        } catch (NothingChanged) {
            return [
                'status' => self::STATUS_UNCHANGED,
                'version' => $this->snapshots->latest()['version'] ?? 0,
                'sourceVersion' => $entete['sourceVersion'],
                'tables' => $this->stats,
                'snapshot' => null,
            ];
        } catch (\PDOException $e) {
            if (Database::isDuplicateKey($e)) {
                throw new CatalogImportException(sprintf(
                    'Valeurs en double dans un index unique%s : import refusé.',
                    $this->tableCourante === '' ? '' : ' (' . $this->tableCourante . ')'
                ), 0, $e);
            }
            throw $e;
        }

        // Après validation, hors de la transaction (verrou nommé toujours tenu) :
        // instantané écrit sur une lecture cohérente, mis en place, puis annoncé.
        $instantane = $this->snapshots->publishSnapshot($this->version, (string) Dates::dbToIso($this->maintenantSecondes));
        $resultat['snapshot'] = [
            'sha256' => $instantane['sha256'],
            'bytes' => $instantane['bytes'],
            'compressedBytes' => $instantane['compressedBytes'],
            'rows' => $instantane['rows'],
            'path' => $this->snapshots->path($this->version),
        ];
        return $resultat;
    }

    // --- Lecture du fichier -------------------------------------------------

    /**
     * Premier passage : en-tête vérifié, position du tableau de chaque table
     * (le fichier n'est pas dans l'ordre des clés étrangères), lignes comptées.
     *
     * @return array{format: string, roomVersion: int, sourceVersion: string|null, positions: array<string, int>, rows: array<string, int>}
     */
    private function indexer(JsonStreamReader $lecteur): array
    {
        $vus = [];
        $positions = [];
        $lignes = [];
        $entete = ['format' => null, 'roomVersion' => null, 'sourceVersion' => null];
        if (!$lecteur->open('{')) {
            throw new CatalogImportException('Fichier vide : objet { "format", "roomVersion", "tables" } attendu.');
        }
        do {
            $cle = $lecteur->readKey();
            if (isset($vus[$cle])) {
                throw new CatalogImportException(sprintf('Champ « %s » en double.', self::extrait($cle)));
            }
            $vus[$cle] = true;
            switch ($cle) {
                case 'format':
                case 'roomVersion':
                case 'sourceVersion':
                    $entete[$cle] = $lecteur->readValue(0);
                    break;
                case 'tables':
                    if ($lecteur->peek() !== '{') {
                        throw new CatalogImportException('« tables » doit être un objet.');
                    }
                    if ($lecteur->open('{')) {
                        do {
                            $table = $lecteur->readKey();
                            if (isset($positions[$table])) {
                                throw new CatalogImportException(sprintf('Table %s en double.', self::extrait($table)));
                            }
                            if (!DataSchema::isCatalog($table)) {
                                throw new CatalogImportException(DataSchema::isKnown($table)
                                    ? sprintf('La table %s n\'appartient pas au catalogue : elle ne peut pas entrer dans la base partagée.', $table)
                                    : sprintf('Table inconnue : %s.', self::extrait($table)));
                            }
                            if ($lecteur->peek() !== '[') {
                                throw new CatalogImportException(sprintf('La table %s doit être un tableau de lignes.', $table));
                            }
                            $positions[$table] = $lecteur->tell();
                            $lignes[$table] = 0;
                            if ($lecteur->open('[')) {
                                do {
                                    $lecteur->skipValue();
                                    $lignes[$table]++;
                                } while ($lecteur->nextOrClose(']'));
                            }
                        } while ($lecteur->nextOrClose('}'));
                    }
                    break;
                default:
                    throw new CatalogImportException(sprintf('Champ inconnu : « %s ».', self::extrait($cle)));
            }
        } while ($lecteur->nextOrClose('}'));
        if ($lecteur->peek() !== '') {
            throw new CatalogImportException('Contenu inattendu après l\'objet JSON.');
        }

        if ($entete['format'] !== self::FORMAT) {
            throw new CatalogImportException(sprintf('Format inattendu : « %s » attendu.', self::FORMAT));
        }
        $versionRoom = $entete['roomVersion'];
        if (!is_int($versionRoom) || $versionRoom !== DataSchema::ROOM_VERSION || $versionRoom !== RoomTables::ROOM_VERSION) {
            throw new CatalogImportException(sprintf(
                'Schéma Room %s : ce serveur attend la version %d. Mettez à jour le serveur (migration) ou exportez avec la bonne version de l\'application.',
                is_scalar($versionRoom) ? (string) $versionRoom : 'absent',
                DataSchema::ROOM_VERSION
            ));
        }
        $source = $entete['sourceVersion'];
        if ($source !== null && (!is_string($source) || mb_strlen($source) > 64 || preg_match('/[\x00-\x1F\x7F]/', $source))) {
            throw new CatalogImportException('« sourceVersion » doit être une courte chaîne.');
        }
        $manquantes = array_diff(DataSchema::CATALOG_TABLES, array_keys($positions));
        if ($manquantes !== []) {
            throw new CatalogImportException('Tables absentes du fichier : ' . implode(', ', $manquantes) . ' (une table vide s\'écrit []).');
        }
        return ['format' => self::FORMAT, 'roomVersion' => $versionRoom, 'sourceVersion' => $source, 'positions' => $positions, 'rows' => $lignes];
    }

    private function importerTable(JsonStreamReader $lecteur, string $table, int $position): void
    {
        $this->vues[$table] = [];
        $lecteur->seek($position);
        if (!$lecteur->open('[')) {
            return;
        }
        $meta = RowCodec::meta($table);
        $taille = max(1, min(self::LOT_MAX, intdiv(self::PARAMETRES_MAX, count($meta['columns']) + 10)));
        $lot = [];
        $index = 0;
        do {
            $ligne = $lecteur->readValue(1);
            $room = $this->validerLigne($table, $index, $ligne);
            if ($room !== null) {
                $lot[] = $room;
                if (count($lot) >= $taille) {
                    $this->ecrireLot($table, $lot);
                    $lot = [];
                }
            }
            $index++;
        } while ($lecteur->nextOrClose(']'));
        if ($lot !== []) {
            $this->ecrireLot($table, $lot);
        }
    }

    /**
     * Ligne validée (null : doublon ignoré de ESPECES_ALIMENTS).
     *
     * @return array<string, mixed>|null
     */
    private function validerLigne(string $table, int $index, mixed $ligne): ?array
    {
        $this->stats[$table]['rows']++;
        $ou = sprintf('%s, ligne %d', $table, $index + 1);
        try {
            $room = $this->codec->validate($table, $ligne);
        } catch (ChangeRejected $e) {
            throw new CatalogImportException($ou . ' : ' . $e->getMessage());
        }
        $meta = RowCodec::meta($table);
        $empreinte = self::empreinte(array_map(static fn (string $c): mixed => $room[$c], $meta['syncKey']));
        if (isset($this->vues[$table][$empreinte])) {
            if (isset(DataSchema::NATURAL_PRIMARY_KEYS[$table])) {
                // Room n'interdit pas ces doublons : la première ligne est gardée.
                $this->stats[$table]['duplicates']++;
                return null;
            }
            throw new CatalogImportException($ou . ' : clé en double (' . implode(', ', $meta['syncKey']) . ').');
        }

        foreach ($meta['foreignKeys'] as $fk) {
            $valeurs = array_map(static fn (string $c): mixed => $room[$c], $fk['columns']);
            if (in_array(null, $valeurs, true)) {
                continue;
            }
            $parent = $fk['table'];
            if (!DataSchema::isCatalog($parent)) {
                throw new CatalogImportException(sprintf('%s : une fiche partagée ne peut pas citer une donnée d\'espace (%s → %s).', $ou, implode(', ', $fk['columns']), $parent));
            }
            if ($fk['referencedColumns'] === RowCodec::meta($parent)['syncKey']
                && isset($this->vues[$parent][self::empreinte($valeurs)])) {
                continue;
            }
            if ($fk['ownership']) {
                throw new CatalogImportException(sprintf('%s : fiche parente absente du fichier (%s).', $ou, $parent));
            }
            if (!$this->partageeExiste($parent, $fk['referencedColumns'], $valeurs)) {
                throw new CatalogImportException(sprintf('%s : fiche citée introuvable dans le fichier et dans la base partagée (%s).', $ou, $parent));
            }
        }
        $this->vues[$table][$empreinte] = true;
        return $room;
    }

    /**
     * Fiche de la base partagée déjà en base (dépréciée comprise) citée par
     * une ligne du fichier sans y figurer.
     *
     * @param list<string> $colonnes
     * @param list<mixed> $valeurs
     */
    private function partageeExiste(string $table, array $colonnes, array $valeurs): bool
    {
        $cle = $table . "\0" . self::empreinte($valeurs);
        return $this->partagees[$cle] ??= $this->db->fetchValue(
            'SELECT 1 FROM ' . self::q($table) . ' WHERE `workspace_id` IS NULL AND ' . self::condition($colonnes) . ' LIMIT 1',
            $valeurs
        ) !== null;
    }

    // --- Écriture -----------------------------------------------------------

    /** @param list<array<string, mixed>> $lot lignes Room validées */
    private function ecrireLot(string $table, array $lot): void
    {
        $versionneeServeur = self::versionneeServeur($table);
        $cles = [];
        $conditions = [];
        $params = [];
        foreach ($lot as $i => $room) {
            $cle = $this->codec->serverKey($table, '', $room);
            $cles[$i] = $cle;
            $conditions[] = '(' . self::condition(array_keys($cle)) . ')';
            array_push($params, ...array_values($cle));
        }
        // Lecture sans verrou : seules les lignes écrites seront verrouillées
        // (par leur UPDATE ou INSERT), un réimport sans changement n'en prend aucun.
        $existantes = [];
        foreach ($this->db->fetchAll('SELECT * FROM ' . self::q($table) . ' WHERE ' . implode(' OR ', $conditions), $params) as $ligne) {
            $existantes[self::cleTexte($table, $ligne)] = $ligne;
        }

        $nouvelles = [];
        foreach ($lot as $i => $room) {
            $texte = implode("\0", array_map('strval', $cles[$i]));
            $existante = $existantes[$texte] ?? null;
            $stocke = $this->codec->toStored($table, '', $room);
            $fiche = Fiches::ficheOf($table, $room);
            $estRacine = $fiche !== null && $fiche[0] === $table;
            if ($existante === null) {
                if ($fiche !== null && !$estRacine && !isset($this->fichesCreees[$fiche[0]][$fiche[1]])) {
                    $this->noterEnPlace($fiche[0], $fiche[1]); // nouvelle ligne enfant d'une fiche existante
                }
                $nouvelles[] = $stocke;
                $this->noterHistorique($table, $cles[$i], $room, 'import', null, []);
                $this->stats[$table]['created']++;
                continue;
            }
            if ($existante['workspace_id'] !== null) {
                $existante = $this->reprendre($table, $cles[$i], $existante);
            }
            // Décisions publiées : fiche remplacée (remplacePar) ou retirée du marché par
            // un administrateur. Elle reste dépréciée quoi que dise le fichier (exporté
            // de l'application, qui ignore ces décisions).
            $retiree = $estRacine && $this->retireeParDecision($table, $existante);
            $figee = $estRacine && (($existante['remplacePar'] ?? null) !== null || $retiree);
            if ($retiree) {
                $this->stats[$table]['keptRetired']++;
            }
            if ($figee && !$versionneeServeur) {
                // FOOD : colonne Room deprecated maintenue à 1.
                $room['deprecated'] = 1;
                $stocke = $this->codec->toStored($table, '', $room);
            }
            $avant = $this->codec->fromStored($table, $existante);
            $deprecieeVoulue = $versionneeServeur && !$figee ? 0 : (int) ($existante['deprecated'] ?? 0);
            $identique = $avant === $room
                && (int) $existante['deleted'] === 0
                && (!$versionneeServeur || (int) $existante['deprecated'] === $deprecieeVoulue);
            if ($identique) {
                $this->stats[$table]['unchanged']++;
                continue;
            }
            if ($fiche !== null && !isset($this->fichesCreees[$fiche[0]][$fiche[1]])
                && ((int) $existante['deleted'] === 1 || self::sansDepreciation($avant) !== self::sansDepreciation($room))) {
                // Contenu d'une fiche existante changé en place (une fiche dépréciée
                // par un import précédent qui revient telle quelle ne l'est pas).
                $this->noterEnPlace($fiche[0], $fiche[1]);
            }
            $valeurs = $stocke;
            foreach (array_keys($cles[$i]) as $colonne) {
                unset($valeurs[$colonne]);
            }
            $valeurs['deleted'] = 0;
            if ($versionneeServeur) {
                $valeurs['deprecated'] = $deprecieeVoulue;
            }
            $this->mettreAJour($table, $cles[$i], $valeurs);
            $this->noterHistorique(
                $table,
                $cles[$i],
                $room,
                'import',
                self::formeHistorique($table, $avant, $existante),
                CatalogSnapshots::withServerColumns($table, $room, array_merge($existante, $valeurs))
            );
            $this->stats[$table]['updated']++;
        }
        if ($nouvelles !== []) {
            $this->insererLignes($table, $nouvelles);
        }
        $this->viderHistorique();
    }

    /**
     * Reprise dans la base partagée d'une fiche personnelle qui occupe un
     * identifiant du catalogue (créée par la synchronisation avant sa
     * réservation ; supprimée logiquement ou non). Ses lignes enfants suivent
     * (clé étrangère d'appartenance ON UPDATE CASCADE sur la portée, puis
     * workspace_id remis à NULL) ; elles sont ensuite écrasées par le fichier
     * ou retirées comme toute ligne partagée absente. Les lignes de l'espace
     * qui la citent (rations) citent désormais la fiche partagée, de même
     * identifiant. Journal : admin_log, action catalog_import_takeover.
     *
     * @param array<string, mixed> $cle clé serveur
     * @param array<string, mixed> $existante ligne personnelle
     * @return array<string, mixed> la ligne, désormais partagée
     */
    private function reprendre(string $table, array $cle, array $existante): array
    {
        $espace = (string) $existante['workspace_id'];
        $valeurs = ['workspace_id' => null, DataSchema::CATALOG_SCOPE_COLUMN => ''];
        if (in_array($table, DataSchema::VERSIONED_TABLES, true)) {
            $valeurs['remplacePar'] = null; // une fiche personnelle ne remplace pas une fiche partagée
        }
        $this->mettreAJour($table, $cle, $valeurs);
        foreach (DataSchema::CATALOG_TABLES as $enfant) {
            $this->db->execute(
                'UPDATE ' . self::q($enfant) . ' SET `workspace_id` = NULL WHERE `workspace_id` = ? AND ' . self::q(DataSchema::CATALOG_SCOPE_COLUMN) . " = ''",
                [$espace]
            );
        }
        $this->log->record(null, 'catalog_import_takeover', 'workspace', $espace, [
            'source' => 'cli',
            'table' => $table,
            'rowId' => self::identifiantHistorique($cle),
            'deleted' => (int) $existante['deleted'] === 1,
            'catalogVersion' => $this->version,
        ]);
        $this->stats[$table]['takenOver']++;
        return $this->db->fetchOne('SELECT * FROM ' . self::q($table) . ' WHERE ' . self::condition(array_keys($cle)), array_values($cle))
            ?? throw new \LogicException('Fiche reprise introuvable.');
    }

    /** @param list<array<string, mixed>> $lignes valeurs stockées des colonnes Room */
    private function insererLignes(string $table, array $lignes): void
    {
        $serveur = [
            'workspace_id' => null,
            DataSchema::CATALOG_SCOPE_COLUMN => '',
            'created_by' => null,
            'updated_by' => null,
            'created_at' => $this->maintenant,
            'updated_at' => $this->maintenant,
            'row_version' => 1,
            'deleted' => 0,
            'server_revision' => $this->version,
        ];
        $colonnes = [...array_keys($lignes[0]), ...array_keys($serveur)];
        $marques = '(' . implode(', ', array_fill(0, count($colonnes), '?')) . ')';
        $params = [];
        foreach ($lignes as $ligne) {
            array_push($params, ...array_values($ligne), ...array_values($serveur));
        }
        $this->db->execute(
            'INSERT INTO ' . self::q($table) . ' (' . implode(', ', array_map(static fn (string $c): string => self::q($c), $colonnes)) . ') VALUES '
            . implode(', ', array_fill(0, count($lignes), $marques)),
            $params
        );
        $this->ecritures += count($lignes);
    }

    /**
     * @param array<string, mixed> $cle clé serveur
     * @param array<string, mixed> $valeurs colonnes stockées à écrire
     */
    private function mettreAJour(string $table, array $cle, array $valeurs): void
    {
        $valeurs += ['updated_by' => null, 'updated_at' => $this->maintenant, 'server_revision' => $this->version];
        $affectations = array_map(static fn (string $c): string => self::q($c) . ' = ?', array_keys($valeurs));
        $affectations[] = '`row_version` = `row_version` + 1';
        $this->db->execute(
            'UPDATE ' . self::q($table) . ' SET ' . implode(', ', $affectations) . ' WHERE ' . self::condition(array_keys($cle)),
            [...array_values($valeurs), ...array_values($cle)]
        );
        $this->ecritures++;
    }

    // --- Lignes absentes du fichier -----------------------------------------

    /**
     * Lignes partagées vivantes absentes du fichier : fiche versionnée
     * dépréciée, autre ligne supprimée logiquement, ou gardée si elle
     * appartient à une fiche versionnée absente elle aussi.
     */
    private function traiterAbsentes(bool $retraitMassifPermis): void
    {
        $refus = [];
        $aTraiter = [];
        foreach (CatalogSnapshots::tables() as $table) {
            $this->tableCourante = $table;
            $meta = RowCodec::meta($table);
            $versionnee = in_array($table, DataSchema::VERSIONED_TABLES, true);
            $proprietaire = null;
            foreach ($meta['foreignKeys'] as $fk) {
                if ($fk['ownership']) {
                    $proprietaire = $fk;
                    break;
                }
            }
            $colonnes = array_values(array_unique([...$meta['serverPrimaryKey'], ...$meta['syncKey'], ...($proprietaire['columns'] ?? [])]));
            $condition = '`workspace_id` IS NULL AND `deleted` = 0' . ($versionnee ? ' AND `deprecated` = 0' : '');
            $vivantes = 0;
            $absentes = [];
            foreach ($this->db->stream('SELECT ' . implode(', ', array_map(static fn (string $c): string => self::q($c), $colonnes)) . ' FROM ' . self::q($table) . ' WHERE ' . $condition) as $ligne) {
                $vivantes++;
                $empreinte = self::empreinte(array_map(static fn (string $c): mixed => $ligne[$c], $meta['syncKey']));
                if (!isset($this->vues[$table][$empreinte])) {
                    $absentes[$empreinte] = $ligne;
                }
            }
            $retirees = 0;
            foreach ($absentes as $empreinte => $ligne) {
                $sort = $this->sortAbsente($table, $versionnee, $proprietaire, $ligne);
                if ($sort === 'keep_published') {
                    // Fiche publiée par un administrateur, que le fichier de l'application
                    // ne connaît pas : seule une décision (retrait) la retire.
                    $this->sorts[$table][$empreinte] = 'keep';
                    $this->stats[$table]['keptPublished']++;
                    continue;
                }
                $this->sorts[$table][$empreinte] = $sort;
                if ($sort === 'keep') {
                    $this->stats[$table]['kept']++;
                    continue;
                }
                $retirees++;
                $aTraiter[] = [$table, $sort, $ligne];
            }
            if ($retirees > self::MASS_REMOVAL_MIN_ROWS && $retirees > self::MASS_REMOVAL_RATIO * $vivantes) {
                $refus[] = sprintf('%s : %d sur %d', $table, $retirees, $vivantes);
            }
        }
        $this->tableCourante = '';
        if ($refus !== [] && !$retraitMassifPermis) {
            throw new CatalogImportException(
                'Le fichier retirerait une grande part de la base partagée (' . implode(' ; ', $refus)
                . '). Fichier incomplet ? Relancez avec --allow-mass-removal si c\'est voulu.'
            );
        }
        foreach ($aTraiter as [$table, $sort, $ligne]) {
            $this->retirer($table, $sort, $ligne);
        }
        $this->retirerAlimentsDepreciesSansContenu();
    }

    /**
     * Aliments partagés déjà dépréciés (absents d'un import précédent), toujours absents du
     * fichier et sans contenu (alimentVide) : supprimés logiquement avec leurs lignes
     * rattachées. Une fiche retirée ou publiée par un administrateur n'est pas touchée.
     */
    private function retirerAlimentsDepreciesSansContenu(): void
    {
        $meta = RowCodec::meta('FOOD');
        $candidats = $this->db->fetchAll(
            "SELECT * FROM `FOOD` f WHERE f.`workspace_id` IS NULL AND f.`deleted` = 0 AND f.`deprecated` = 1 AND f.`remplacePar` IS NULL
             AND NOT EXISTS (SELECT 1 FROM `NUTRIENT_VALUES` v WHERE v.`refAliment` = f.`uuid` AND v.`workspace_scope` = '' AND v.`deleted` = 0)"
        );
        foreach ($candidats as $ligne) {
            $id = (string) $ligne['uuid'];
            $empreinte = self::empreinte(array_map(static fn (string $c): mixed => $ligne[$c], $meta['syncKey']));
            if (isset($this->vues['FOOD'][$empreinte])
                || $this->retireeParDecision('FOOD', $ligne)
                || $this->publieeParDecision('FOOD', $id)
                || !$this->alimentVide($id)) {
                continue;
            }
            // Lignes rattachées d'abord (espèces, indications, énergie…), puis la fiche.
            foreach (Fiches::childTables('FOOD') as $enfant) {
                $metaEnfant = RowCodec::meta($enfant);
                $lien = null;
                foreach ($metaEnfant['foreignKeys'] as $fk) {
                    if ($fk['ownership'] && $fk['table'] === 'FOOD') {
                        $lien = $fk;
                        break;
                    }
                }
                if ($lien === null || count($lien['columns']) !== 1) {
                    continue;
                }
                $this->tableCourante = $enfant;
                $lignes = $this->db->fetchAll(
                    'SELECT ' . implode(', ', array_map(static fn (string $c): string => self::q($c), $metaEnfant['serverPrimaryKey']))
                    . ' FROM ' . self::q($enfant) . ' WHERE ' . self::q($lien['columns'][0]) . ' = ? AND `workspace_id` IS NULL AND `deleted` = 0',
                    [$id]
                );
                foreach ($lignes as $l) {
                    $this->retirer($enfant, 'delete', $l);
                }
            }
            $this->tableCourante = 'FOOD';
            $this->retirer('FOOD', 'delete', $ligne);
        }
        $this->tableCourante = '';
    }

    /**
     * @param array<string, mixed>|null $proprietaire clé étrangère d'appartenance
     * @param array<string, mixed> $ligne
     */
    private function sortAbsente(string $table, bool $versionnee, ?array $proprietaire, array $ligne): string
    {
        if ($versionnee) {
            $id = (string) $ligne[Fiches::idColumn($table)];
            if ($this->publieeParDecision($table, $id)) {
                return 'keep_published';
            }
            // Aliment vide (ligne vide d'un ancien tableur) : rien à garder, il est supprimé.
            return $table === 'FOOD' && $this->alimentVide($id) ? 'delete' : 'deprecate';
        }
        if ($proprietaire === null) {
            return 'delete';
        }
        $parent = $proprietaire['table'];
        $valeurs = array_map(static fn (string $c): mixed => $ligne[$c], $proprietaire['columns']);
        if ($proprietaire['referencedColumns'] === RowCodec::meta($parent)['syncKey']) {
            $empreinte = self::empreinte($valeurs);
            if (isset($this->vues[$parent][$empreinte])) {
                return 'delete'; // la fiche reste, cette ligne n'en fait plus partie
            }
            if (isset($this->sorts[$parent][$empreinte])) {
                return $this->sorts[$parent][$empreinte] === 'delete' ? 'delete' : 'keep';
            }
        }
        // Propriétaire déjà déprécié (import précédent) ou supprimé.
        return in_array($parent, DataSchema::VERSIONED_TABLES, true) ? 'keep' : 'delete';
    }

    /**
     * Aliment partagé sans contenu : aucune valeur nutritionnelle, jamais remplacé, remplaçant
     * d'aucun autre, cité par aucune ration ni recette. Absent du fichier, il est supprimé
     * logiquement au lieu d'être déprécié : le garder « retiré du marché » laisserait une
     * fiche inutilisable (ligne vide d'un tableur, essai) dans la base de tous.
     */
    private function alimentVide(string $id): bool
    {
        $ligne = $this->db->fetchOne(
            "SELECT `nameDef`, `name`, `remplacePar` FROM `FOOD` WHERE `uuid` = ? AND `workspace_scope` = ''",
            [$id]
        );
        if ($ligne === null || $ligne['remplacePar'] !== null) {
            return false;
        }
        foreach (["SELECT 1 FROM `FOOD` WHERE `remplacePar` = ? AND `deleted` = 0 LIMIT 1",
                  "SELECT 1 FROM `ALIMENTS_RECETTES` WHERE `refAlimUnif` = ? AND `deleted` = 0 LIMIT 1",
                  "SELECT 1 FROM `ALIMENTS` WHERE `refAlimUnif` = ? AND `deleted` = 0 LIMIT 1"] as $citation) {
            if ($this->db->fetchOne($citation, [$id]) !== null) {
                return false;
            }
        }
        $valeurs = $this->db->fetchOne(
            "SELECT 1 FROM `NUTRIENT_VALUES` WHERE `refAliment` = ? AND `workspace_scope` = '' AND `deleted` = 0 LIMIT 1",
            [$id]
        );
        return $valeurs === null && $this->citations->countFromWorkspaces('FOOD', $id) === 0;
    }

    /** @param array<string, mixed> $ligne colonnes de clé de la ligne absente */
    private function retirer(string $table, string $sort, array $ligne): void
    {
        $cle = [];
        foreach (RowCodec::meta($table)['serverPrimaryKey'] as $colonne) {
            $cle[$colonne] = $ligne[$colonne];
        }
        $existante = $this->db->fetchOne('SELECT * FROM ' . self::q($table) . ' WHERE ' . self::condition(array_keys($cle)), array_values($cle));
        if ($existante === null) {
            return;
        }
        $avant = $this->codec->fromStored($table, $existante);
        $formeAvant = self::formeHistorique($table, $avant, $existante);
        $fiche = Fiches::ficheOf($table, $avant);
        if ($sort === 'delete' && $fiche !== null && $fiche[0] !== $table && !isset($this->fichesCreees[$fiche[0]][$fiche[1]])) {
            $this->noterEnPlace($fiche[0], $fiche[1]); // ligne enfant retirée d'une fiche existante
        }
        if ($sort === 'deprecate') {
            // FOOD : colonne Room deprecated ; autres fiches versionnées : colonne serveur.
            $this->mettreAJour($table, $cle, ['deprecated' => 1]);
            $apres = array_merge($existante, ['deprecated' => 1]);
            $this->noterHistorique($table, $cle, $avant, 'deprecate', $formeAvant, self::formeHistorique($table, $this->codec->fromStored($table, $apres), $apres));
            $this->stats[$table]['deprecated']++;
        } else {
            $this->mettreAJour($table, $cle, ['deleted' => 1]);
            $this->noterHistorique($table, $cle, $avant, 'import', $formeAvant, null);
            $this->stats[$table]['deleted']++;
        }
        $this->viderHistorique();
    }

    // --- Décisions publiées et règle des versions -----------------------------

    /**
     * Fiche partagée retirée du marché par une publication (dépréciée sans
     * remplaçant, avec une ligne « retire » dans catalog_history).
     *
     * @param array<string, mixed> $existante ligne principale stockée
     */
    private function retireeParDecision(string $table, array $existante): bool
    {
        if ((int) ($existante['deprecated'] ?? 0) !== 1 || ($existante['remplacePar'] ?? null) !== null) {
            return false;
        }
        return $this->db->fetchValue(
            "SELECT 1 FROM catalog_history WHERE table_name = ? AND row_id = ? AND action = 'retire' LIMIT 1",
            [$table, (string) $existante[Fiches::idColumn($table)]]
        ) !== null;
    }

    /**
     * Fiche partagée née d'une publication : création, fiche personnelle
     * acceptée (catalog_history), ou nouvelle version (elle remplace une
     * fiche partagée).
     */
    private function publieeParDecision(string $table, string $id): bool
    {
        if ($this->db->fetchValue(
            "SELECT 1 FROM catalog_history WHERE table_name = ? AND row_id = ? AND action IN ('create', 'accept_personal') LIMIT 1",
            [$table, $id]
        ) !== null) {
            return true;
        }
        return $this->db->fetchValue(
            'SELECT 1 FROM ' . self::q($table) . " WHERE `remplacePar` = ? AND `workspace_scope` = '' LIMIT 1",
            [$id]
        ) !== null;
    }

    /**
     * Le fichier change en place le contenu d'une fiche partagée existante :
     * refusé à la fin de l'import (refuserModificationsEnPlace) si elle est
     * remplacée ou citée par une donnée d'un espace, sauf option.
     */
    private function noterEnPlace(string $table, string $id): void
    {
        $cle = $table . "\0" . $id;
        if (!array_key_exists($cle, $this->protections)) {
            $remplacePar = $this->db->fetchValue(
                'SELECT `remplacePar` FROM ' . self::q($table) . ' WHERE ' . self::q(Fiches::idColumn($table)) . " = ? AND `workspace_scope` = ''",
                [$id]
            );
            $this->protections[$cle] = match (true) {
                $remplacePar !== null => 'remplacée',
                $this->citations->countFromWorkspaces($table, $id) > 0 => 'citée',
                default => null,
            };
            if ($this->protections[$cle] !== null && $this->enPlacePermis) {
                $this->stats[$table]['inPlace']++;
            }
        }
        if ($this->protections[$cle] !== null && !$this->enPlacePermis) {
            $this->enPlace[$cle] = $this->protections[$cle];
        }
    }

    /** @throws CatalogImportException fiches protégées modifiées en place (rien n'est écrit) */
    private function refuserModificationsEnPlace(): void
    {
        if ($this->enPlace === []) {
            return;
        }
        $exemples = [];
        foreach (array_slice($this->enPlace, 0, 10, true) as $cle => $raison) {
            [$table, $id] = explode("\0", $cle, 2);
            $exemples[] = sprintf('%s %s (%s)', $table, self::extrait($id), $raison);
        }
        throw new CatalogImportException(sprintf(
            'Le fichier modifierait en place %d fiche(s) déjà remplacée(s) ou utilisée(s) par des espaces (rations, consultations, fiches personnelles) : %s%s. '
            . 'Une fiche existante ne se modifie pas en place : publiez-en une nouvelle version (POST /admin/catalog/fiches/{table}/{rowId}/new-version), '
            . 'ou relancez avec --allow-in-place-update pour l\'accepter en connaissance de cause.',
            count($this->enPlace),
            implode(', ', $exemples),
            count($this->enPlace) > count($exemples) ? '…' : ''
        ));
    }

    /**
     * @param array<string, mixed> $room
     * @return array<string, mixed>
     */
    private static function sansDepreciation(array $room): array
    {
        unset($room['deprecated']);
        return $room;
    }

    // --- Historique ---------------------------------------------------------

    /**
     * Note une ligne créée ($avant null), modifiée ou supprimée ($apres null).
     * Fiche racine : une ligne d'historique. Ligne enfant (lien
     * d'appartenance) : regroupée avec les autres lignes de la même table de
     * sa fiche (une ligne d'historique par fiche et par table), sous sa clé
     * propre (« PROT » pour une valeur nutritionnelle). Contenu :
     *  - création : avant null, après {} (le contenu est en base et dans
     *    l'instantané de la version) ; ligne enfant d'une fiche créée par le
     *    même import : rien (la création de la fiche suffit) ;
     *  - modification : colonnes changées seulement, avant et après ;
     *  - suppression : ligne complète avant, après null.
     *
     * @param array<string, mixed> $cle clé serveur
     * @param array<string, mixed> $room ligne Room (clés)
     * @param array<string, mixed>|null $avant forme complète avant (formeHistorique)
     * @param array<string, mixed>|null $apres forme complète après ; [] pour une création
     */
    private function noterHistorique(string $table, array $cle, array $room, string $action, ?array $avant, ?array $apres): void
    {
        if ($avant === null) {
            $apres = [];
        } elseif ($apres !== null) {
            [$avant, $apres] = self::difference($avant, $apres);
        }
        $parente = self::fichesParente()[$table] ?? null;
        if ($parente === null) {
            $id = self::identifiantHistorique($cle);
            if ($avant === null) {
                $this->fichesCreees[$table][$id] = true;
            }
            $this->historique[] = [
                $this->version,
                $table,
                $id,
                $action,
                $avant === null ? null : CatalogSnapshots::json($avant),
                $apres === null ? null : CatalogSnapshots::json($apres === [] ? new \stdClass() : $apres),
                $this->maintenantSecondes,
            ];
            return;
        }
        [$fiche, $cleEnfant] = self::clesEnfant($table, $room);
        if ($avant === null && isset($this->fichesCreees[$parente][$fiche])) {
            return;
        }
        $this->groupes[$table][$fiche]['avant'][$cleEnfant] = $avant;
        $this->groupes[$table][$fiche]['apres'][$cleEnfant] = $apres === [] ? new \stdClass() : $apres;
    }

    /**
     * Écrit l'historique en attente : dès LOT_MAX lignes ou fiches en attente,
     * ou toujours si $tout (fin d'une table). Requêtes multi-lignes découpées
     * sous la limite des marqueurs d'une requête préparée (65 535).
     */
    private function viderHistorique(bool $tout = false): void
    {
        $fiches = array_sum(array_map('count', $this->groupes));
        if (!$tout && count($this->historique) < self::LOT_MAX && $fiches < self::LOT_MAX) {
            return;
        }
        foreach ($this->groupes as $table => $parFiche) {
            foreach ($parFiche as $fiche => $groupe) {
                $this->historique[] = [
                    $this->version,
                    $table,
                    $fiche,
                    'import',
                    CatalogSnapshots::json($groupe['avant']),
                    CatalogSnapshots::json($groupe['apres']),
                    $this->maintenantSecondes,
                ];
            }
        }
        $this->groupes = [];
        $parRequete = max(1, min(self::LOT_MAX, intdiv(self::PARAMETRES_MAX, self::COLONNES_HISTORIQUE)));
        foreach (array_chunk($this->historique, $parRequete) as $lot) {
            $params = [];
            foreach ($lot as $ligne) {
                array_push($params, ...$ligne);
            }
            $this->db->execute(
                'INSERT INTO catalog_history (catalog_version, table_name, row_id, action, before_json, after_json, changed_at) VALUES '
                . implode(', ', array_fill(0, count($lot), '(?, ?, ?, ?, ?, ?, ?)')),
                $params
            );
        }
        $this->historique = [];
    }

    /**
     * Colonnes qui diffèrent entre deux formes d'une ligne : [avant, après].
     *
     * @param array<string, mixed> $avant
     * @param array<string, mixed> $apres
     * @return array{0: array<string, mixed>, 1: array<string, mixed>}
     */
    private static function difference(array $avant, array $apres): array
    {
        $a = [];
        $b = [];
        foreach (array_keys($avant + $apres) as $colonne) {
            $va = $avant[$colonne] ?? null;
            $vb = $apres[$colonne] ?? null;
            if ($va !== $vb) {
                $a[$colonne] = $va;
                $b[$colonne] = $vb;
            }
        }
        return [$a, $b];
    }

    /**
     * Fiche d'une ligne enfant (identifiant de sa fiche) et clé propre de la
     * ligne dans sa fiche (clé d'identité sans les colonnes du lien d'appartenance).
     *
     * @param array<string, mixed> $room
     * @return array{0: string, 1: string}
     */
    private static function clesEnfant(string $table, array $room): array
    {
        $meta = RowCodec::meta($table);
        $lien = [];
        foreach ($meta['foreignKeys'] as $fk) {
            if ($fk['ownership']) {
                $lien = $fk['columns'];
                break;
            }
        }
        $valeursFiche = array_map(static fn (string $c): mixed => $room[$c], $lien);
        $propres = array_values(array_diff($meta['syncKey'], $lien));
        $valeursPropres = array_map(static fn (string $c): mixed => $room[$c], $propres === [] ? $meta['syncKey'] : $propres);
        $texte = static fn (array $v): string => count($v) === 1 ? (string) $v[0] : CatalogSnapshots::json($v);
        $fiche = $texte($valeursFiche);
        return [
            mb_strlen($fiche) <= self::LONGUEUR_ID_HISTORIQUE ? $fiche : 'sha256:' . hash('sha256', $fiche),
            $texte($valeursPropres),
        ];
    }

    /** @return array<string, string> table enfant => table de sa fiche */
    private static function fichesParente(): array
    {
        if (self::$fichesParente === []) {
            foreach (DataSchema::CATALOG_TABLES as $table) {
                foreach (RowCodec::meta($table)['foreignKeys'] as $fk) {
                    if ($fk['ownership']) {
                        self::$fichesParente[$table] = $fk['table'];
                        break;
                    }
                }
            }
        }
        return self::$fichesParente;
    }

    /**
     * Ligne au format de l'historique : celui de l'instantané, plus
     * « _deleted » pour une ligne supprimée logiquement.
     *
     * @param array<string, mixed> $room
     * @param array<string, mixed> $stocke
     * @return array<string, mixed>
     */
    private static function formeHistorique(string $table, array $room, array $stocke): array
    {
        $forme = CatalogSnapshots::withServerColumns($table, $room, $stocke);
        if ((int) $stocke['deleted'] !== 0) {
            $forme['_deleted'] = true;
        }
        return $forme;
    }

    /**
     * row_id de catalog_history : la valeur de la clé, ou le JSON de ses
     * valeurs pour une clé composée (portée vide de la base partagée omise).
     *
     * @param array<string, mixed> $cle clé serveur
     */
    private static function identifiantHistorique(array $cle): string
    {
        unset($cle[DataSchema::CATALOG_SCOPE_COLUMN]);
        $valeurs = array_values($cle);
        $texte = count($valeurs) === 1 ? (string) $valeurs[0] : CatalogSnapshots::json($valeurs);
        return mb_strlen($texte) <= self::LONGUEUR_ID_HISTORIQUE ? $texte : 'sha256:' . hash('sha256', $texte);
    }

    // --- Outils -------------------------------------------------------------

    private function reinitialiser(): void
    {
        $this->vues = [];
        $this->sorts = [];
        $this->partagees = [];
        $this->historique = [];
        $this->groupes = [];
        $this->fichesCreees = [];
        $this->protections = [];
        $this->enPlace = [];
        $this->stats = [];
        $this->version = 0;
        $this->ecritures = 0;
        $this->tableCourante = '';
    }

    /** Table versionnée dont deprecated est une colonne serveur (FOOD : colonne Room). */
    private static function versionneeServeur(string $table): bool
    {
        return in_array($table, DataSchema::VERSIONED_TABLES, true) && !isset(RowCodec::meta($table)['columns']['deprecated']);
    }

    private static function notesParDefaut(?string $source): string
    {
        return $source === null ? 'Import du catalogue.' : 'Import du catalogue (source ' . $source . ').';
    }

    /** @param list<mixed> $valeurs */
    private static function empreinte(array $valeurs): string
    {
        return md5(implode("\0", array_map('strval', $valeurs)), true);
    }

    /** @param array<string, mixed> $ligne */
    private static function cleTexte(string $table, array $ligne): string
    {
        $valeurs = [];
        foreach (RowCodec::meta($table)['serverPrimaryKey'] as $colonne) {
            $valeurs[] = (string) $ligne[$colonne];
        }
        return implode("\0", $valeurs);
    }

    /** @param list<string> $colonnes */
    private static function condition(array $colonnes): string
    {
        return implode(' AND ', array_map(static fn (string $c): string => self::q($c) . ' = ?', $colonnes));
    }

    private static function q(string $nom): string
    {
        return '`' . str_replace('`', '``', $nom) . '`';
    }

    private static function extrait(string $texte): string
    {
        $texte = preg_replace('/[\x00-\x1F\x7F]/u', '?', $texte) ?? '?';
        return mb_strlen($texte) > 64 ? mb_substr($texte, 0, 64) . '…' : $texte;
    }
}
