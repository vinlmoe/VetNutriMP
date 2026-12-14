<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Catalog\CatalogImporter;
use VetNutri\Catalog\CatalogImportException;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\PdoJournal;
use VetNutri\User\User;

/**
 * Catalogue partagé : import du fichier de lignes Room (bin/import-catalog.php),
 * versions publiées, historique, instantané (GET /catalog/snapshot, /catalog/version).
 */
final class CatalogTest extends IntegrationTestCase
{
    private const FOOD_A = 'aliment-a';
    private const FOOD_B = 'aliment-b';
    private const FOOD_C = 'C1';

    private string $dossier;

    protected function setUp(): void
    {
        parent::setUp();
        $this->dossier = sys_get_temp_dir() . '/vetnutri-catalog-test-' . bin2hex(random_bytes(4));
        mkdir($this->dossier . '/instantanes', 0700, true);
        $this->app = $this->createApp(['catalog' => ['snapshot_dir' => $this->dossier . '/instantanes']]);
    }

    protected function tearDown(): void
    {
        self::supprimerDossier($this->dossier);
        parent::tearDown();
    }

    /**
     * Supprime le dossier temporaire du test et son contenu, sans jamais
     * suivre « . », « .. » ni un lien symbolique (un motif comme « {,.}* »
     * remonterait au dossier parent, c'est-à-dire au dossier temporaire du système).
     */
    private static function supprimerDossier(string $dossier): void
    {
        if (!is_dir($dossier) || is_link($dossier) || !str_contains(basename($dossier), 'vetnutri-catalog-test-')) {
            return;
        }
        $elements = new \RecursiveIteratorIterator(
            new \RecursiveDirectoryIterator($dossier, \FilesystemIterator::SKIP_DOTS),
            \RecursiveIteratorIterator::CHILD_FIRST
        );
        foreach ($elements as $element) {
            /** @var \SplFileInfo $element */
            if ($element->isDir() && !$element->isLink()) {
                @rmdir($element->getPathname());
            } else {
                @unlink($element->getPathname());
            }
        }
        @rmdir($dossier);
    }

    // --- Import ---------------------------------------------------------------

    public function testImportPublieUneVersionAvecHistorique(): void
    {
        $tables = $this->catalogue();
        $fichier = $this->fichier($tables);
        $resultat = $this->importer($fichier, 'Première publication');

        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $resultat['status']);
        self::assertSame(1, $resultat['version']);
        self::assertSame('3.3.19', $resultat['sourceVersion']);
        self::assertSame(3, $resultat['tables']['FOOD']['created']);
        self::assertSame(5, $resultat['tables']['NUTRIENT_VALUES']['created']);

        $version = $this->db()->fetchOne('SELECT * FROM catalog_versions');
        self::assertNotNull($version);
        self::assertSame(1, (int) $version['version']);
        self::assertNull($version['published_by']);
        self::assertSame('Première publication', $version['notes']);
        self::assertSame('2026-12-13 12:00:00', $version['published_at']);
        $instantane = $this->dossier . '/instantanes/catalog-1.json.gz';
        self::assertFileExists($instantane);
        $json = (string) gzdecode((string) file_get_contents($instantane));
        self::assertSame(hash('sha256', $json), $version['snapshot_sha256'], 'empreinte du JSON non compressé');
        self::assertSame($version['snapshot_sha256'], $resultat['snapshot']['sha256']);
        self::assertSame(hash_file('sha256', $fichier), $version['source_sha256'], 'empreinte du fichier importé');
        self::assertSame([], glob($this->dossier . '/instantanes/.*.tmp') ?: [], 'aucun fichier temporaire restant');

        // Lignes de la base partagée, révision = numéro de version, rendues à l'identique.
        $total = 0;
        foreach ($tables as $table => $lignes) {
            $total += count($lignes);
            foreach ($this->db()->fetchAll('SELECT * FROM `' . $table . '`') as $stocke) {
                self::assertNull($stocke['workspace_id']);
                self::assertSame('', $stocke['workspace_scope']);
                self::assertSame(1, (int) $stocke['server_revision']);
                self::assertSame(1, (int) $stocke['row_version']);
                self::assertSame(0, (int) $stocke['deleted']);
                self::assertNull($stocke['created_by']);
            }
            self::assertSame(count($lignes), (int) $this->db()->fetchValue('SELECT COUNT(*) FROM `' . $table . '`'), $table);
        }
        $aliment = $this->app->rowCodec()->fromStored('FOOD', (array) $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', [self::FOOD_A]));
        self::assertSame($tables['FOOD'][0], $aliment);
        self::assertSame(104.60000000000001, $this->db()->fetchValue('SELECT quantity FROM ALIMENTS_RECETTES'), 'nombre à virgule exact');

        // Historique PAR FICHE : une ligne par fiche créée, sans contenu (la base et
        // l'instantané le portent) ; rien pour les lignes enfants d'une fiche créée.
        $fiches = count($tables['FOOD']) + count($tables['BIBLIO_REFS']) + count($tables['RECETTES']) + count($tables['REFERENCE_EV']) + count($tables['CONSULTATION_KEYWORDS']);
        self::assertSame($fiches, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_history WHERE catalog_version = 1 AND action = ?', ['import']));
        self::assertSame($fiches, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_history'));
        $h = $this->db()->fetchOne("SELECT * FROM catalog_history WHERE table_name = 'FOOD' AND row_id = ?", [self::FOOD_A]);
        self::assertNotNull($h);
        self::assertNull($h['before_json']);
        self::assertSame('{}', $h['after_json']);
        self::assertSame(0, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM catalog_history WHERE table_name = 'NUTRIENT_VALUES'"));

        // Journal d'administration.
        $journal = $this->app->adminLog()->list();
        self::assertSame('catalog_import', $journal[0]['action']);
        self::assertNull($journal[0]['adminId']);
        self::assertSame('1', $journal[0]['targetId']);
        self::assertSame('cli', $journal[0]['details']['source']);
        self::assertSame($total, $journal[0]['details']['created']);
    }

    public function testReimportIdentiqueNePublieRien(): void
    {
        $fichier = $this->fichier($this->catalogue());
        $this->importer($fichier);
        $historique = (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_history');

        $this->clock->advance(3600);
        $resultat = $this->importer($fichier);
        self::assertSame(CatalogImporter::STATUS_UNCHANGED, $resultat['status']);
        self::assertSame(1, $resultat['version'], 'la dernière version reste la 1');
        self::assertNull($resultat['snapshot']);
        self::assertTrue($resultat['sameFile'], 'même fichier : arrêt avant toute lecture de la base');
        self::assertSame([], $resultat['tables']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_versions'));
        self::assertSame($historique, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_history'));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT MAX(row_version) FROM NUTRIENT_VALUES'));
        self::assertCount(2, glob($this->dossier . '/instantanes/*') ?: [], 'instantané complet et allégé');

        // Même contenu, autre présentation (indentation, ordre des tables) : toujours rien,
        // après une comparaison complète qui ne verrouille aucune ligne.
        $journal = new PdoJournal(...array_values(self::parametresConnexion()), options: self::OPTIONS_PDO);
        $app = $this->createApp(['catalog' => ['snapshot_dir' => $this->dossier . '/instantanes']], $this->nouvelleConnexion($journal));
        $resultat = $app->catalogImporter()->import($this->fichier(array_reverse($this->catalogue(), true), [], JSON_PRETTY_PRINT));
        self::assertSame(CatalogImporter::STATUS_UNCHANGED, $resultat['status']);
        self::assertArrayNotHasKey('sameFile', $resultat);
        self::assertSame(3, $resultat['tables']['FOOD']['unchanged']);
        self::assertSame([], array_values(array_filter($journal->requetes, static fn (string $q): bool => (bool) preg_match('/FOR UPDATE|LOCK IN SHARE MODE/i', $q) && !str_contains($q, 'catalog_versions'))), 'lignes du catalogue lues sans verrou');
    }

    public function testModificationRetraitEtRetour(): void
    {
        $v1 = $this->catalogue();
        $this->importer($this->fichier($v1));
        $this->clock->advance(86400);

        $v2 = $v1;
        $v2['FOOD'][1]['nameDef'] = 'Aliment B (nouvelle formule)';      // modifié
        unset($v2['FOOD'][2]);                                           // aliment C retiré
        $v2['NUTRIENT_VALUES'] = array_values(array_filter(
            $v2['NUTRIENT_VALUES'],
            static fn (array $l): bool => $l['refAliment'] !== self::FOOD_C && !($l['refAliment'] === self::FOOD_A && $l['nutrientLabel'] === 'Phosphore')
        ));                                                              // une valeur de A retirée, celles de C absentes avec lui
        $v2['ALIMENTS_RECETTES'] = [];
        $v2['RECETTES'] = [];                                            // recette retirée (non versionnée)
        $v2['REFERENCE_EV'] = [];
        $v2['REFERENCE_EV_NUTRIENTS'] = [];                              // référentiel retiré avec ses besoins
        $v2['CONSULTATION_KEYWORDS'] = [];
        foreach ($v2 as $table => $lignes) {
            $v2[$table] = array_values($lignes);
        }

        $resultat = $this->importer($this->fichier($v2));
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $resultat['status']);
        self::assertSame(2, $resultat['version']);
        self::assertSame(['updated' => 1, 'deprecated' => 1], array_intersect_key($resultat['tables']['FOOD'], ['updated' => 0, 'deprecated' => 0]));

        // Modification : before_json et after_json.
        $h = $this->db()->fetchOne("SELECT * FROM catalog_history WHERE catalog_version = 2 AND table_name = 'FOOD' AND row_id = ?", [self::FOOD_B]);
        self::assertSame('import', $h['action']);
        self::assertSame('Aliment B', json_decode((string) $h['before_json'], true)['nameDef']);
        self::assertSame('Aliment B (nouvelle formule)', json_decode((string) $h['after_json'], true)['nameDef']);
        $b = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', [self::FOOD_B]);
        self::assertSame(2, (int) $b['server_revision']);
        self::assertSame(2, (int) $b['row_version']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT server_revision FROM FOOD WHERE uuid = ?', [self::FOOD_A]), 'ligne inchangée : révision gardée');

        // Aliment retiré : déprécié (colonne Room de FOOD), jamais supprimé ; ses valeurs restent.
        $c = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', [self::FOOD_C]);
        self::assertSame(1, (int) $c['deprecated']);
        self::assertSame(0, (int) $c['deleted']);
        self::assertSame(2, (int) $c['server_revision']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT SUM(deleted) FROM NUTRIENT_VALUES WHERE refAliment = ?', [self::FOOD_C]));
        self::assertSame(1, $resultat['tables']['NUTRIENT_VALUES']['kept']);
        $h = $this->db()->fetchOne("SELECT * FROM catalog_history WHERE catalog_version = 2 AND table_name = 'FOOD' AND row_id = ?", [self::FOOD_C]);
        self::assertSame('deprecate', $h['action']);
        self::assertSame(0, json_decode((string) $h['before_json'], true)['deprecated']);
        self::assertSame(['version' => 1, 'deprecated' => true, 'remplacePar' => null], json_decode((string) $h['after_json'], true)['_server']);

        // Valeur retirée d'un aliment toujours présent : supprimée logiquement.
        $p = $this->db()->fetchOne("SELECT * FROM NUTRIENT_VALUES WHERE refAliment = ? AND nutrientLabel = 'Phosphore'", [self::FOOD_A]);
        self::assertSame(1, (int) $p['deleted']);
        // Historique regroupé par fiche : une ligne pour les valeurs de A, sous leur clé propre.
        $h = $this->db()->fetchOne("SELECT * FROM catalog_history WHERE catalog_version = 2 AND table_name = 'NUTRIENT_VALUES' AND row_id = ?", [self::FOOD_A]);
        self::assertSame(['Phosphore' => null], json_decode((string) $h['after_json'], true));
        self::assertSame(0.9, json_decode((string) $h['before_json'], true)['Phosphore']['value'], 'ligne supprimée : contenu complet');
        $h = $this->db()->fetchOne("SELECT * FROM catalog_history WHERE catalog_version = 2 AND table_name = 'FOOD' AND row_id = ?", [self::FOOD_B]);
        self::assertSame(['nameDef' => 'Aliment B'], json_decode((string) $h['before_json'], true), 'modification : colonnes changées seulement');

        // Recette (non versionnée) : supprimée avec ses lignes ; référentiel (versionné) : déprécié, ses besoins gardés.
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deleted FROM RECETTES'));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT MIN(deleted) FROM ALIMENTS_RECETTES'));
        $ref = $this->db()->fetchOne('SELECT * FROM REFERENCE_EV');
        self::assertSame([1, 0], [(int) $ref['deprecated'], (int) $ref['deleted']]);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM REFERENCE_EV_NUTRIENTS'));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deleted FROM CONSULTATION_KEYWORDS'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM BIBLIO_REFS WHERE deleted = 1 OR deprecated = 1'));

        // Instantané v2 : fiches dépréciées comprises (anciennes rations), lignes supprimées exclues.
        $instantane = $this->instantane(2);
        self::assertSame(2, $instantane['version']);
        $parUuid = array_column($instantane['tables']['FOOD'], null, 'uuid');
        self::assertSame(1, $parUuid[self::FOOD_C]['deprecated']);
        self::assertTrue($parUuid[self::FOOD_C]['_server']['deprecated']);
        self::assertTrue($instantane['tables']['REFERENCE_EV'][0]['_server']['deprecated']);
        self::assertCount(1, $instantane['tables']['REFERENCE_EV_NUTRIENTS']);
        self::assertSame([], $instantane['tables']['RECETTES']);
        self::assertSame([], $instantane['tables']['CONSULTATION_KEYWORDS']);
        self::assertCount(4, $instantane['tables']['NUTRIENT_VALUES']);
        self::assertFileExists($this->dossier . '/instantanes/catalog-1.json.gz', 'la version précédente reste téléchargeable');

        // Retour de la v1 : fiches rétablies (deprecated 0, deleted 0).
        $this->clock->advance(86400);
        $resultat = $this->importer($this->fichier($v1));
        self::assertSame(3, $resultat['version']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT SUM(deleted) FROM NUTRIENT_VALUES'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deprecated FROM FOOD WHERE uuid = ?', [self::FOOD_C]));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deprecated FROM REFERENCE_EV'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM RECETTES'));
        $this->importer($this->fichier($v1));
        self::assertSame(3, (int) $this->db()->fetchValue('SELECT MAX(version) FROM catalog_versions'));
        self::assertFileDoesNotExist($this->dossier . '/instantanes/catalog-1.json.gz', 'instantanés antérieurs à la version précédente supprimés');
    }

    public function testAlimentVideAbsentDuFichierEstSupprime(): void
    {
        $v1 = $this->catalogue();
        // Ligne vide d'un ancien tableur : ni nom, ni valeur nutritionnelle.
        $v1['FOOD'][] = $this->ligne('FOOD', ['uuid' => 'vide-1', 'version' => 1]);
        // Nommé mais sans aucune valeur (essai) : sans contenu lui aussi.
        $v1['FOOD'][] = $this->ligne('FOOD', ['uuid' => 'essai-1', 'nameDef' => 'new alim', 'name' => 'new alim', 'version' => 1]);
        // Sans nom mais avec une valeur : ce n'est pas une fiche vide.
        $v1['FOOD'][] = $this->ligne('FOOD', ['uuid' => 'sans-nom-1', 'version' => 1]);
        $v1['NUTRIENT_VALUES'][] = $this->ligne('NUTRIENT_VALUES', ['refAliment' => 'sans-nom-1', 'nutrientLabel' => 'Calcium', 'value' => 1.0]);
        $this->importer($this->fichier($v1));
        $this->clock->advance(86400);

        $v2 = $this->catalogue();
        $fichierV2 = $this->fichier($v2);
        $resultat = $this->importer($fichierV2);
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $resultat['status']);
        self::assertSame(['deprecated' => 1, 'deleted' => 2], array_intersect_key($resultat['tables']['FOOD'], ['deprecated' => 0, 'deleted' => 0]));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deleted FROM FOOD WHERE uuid = ?', ['essai-1']), 'aliment nommé sans valeur : supprimé');

        $vide = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', ['vide-1']);
        self::assertSame(1, (int) $vide['deleted'], 'aliment vide : supprimé');
        self::assertSame(2, (int) $vide['server_revision'], 'la suppression part vers les appareils');
        $sansNom = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', ['sans-nom-1']);
        self::assertSame(0, (int) $sansNom['deleted'], 'aliment avec des valeurs : gardé, déprécié');
        self::assertSame(1, (int) $sansNom['deprecated']);

        // Réimport du même contenu : rien à publier, l'aliment vide ne revient pas.
        $this->clock->advance(86400);
        self::assertSame(CatalogImporter::STATUS_UNCHANGED, $this->importer($this->fichier($v2, ['sourceVersion' => '3.3.20']))['status']);

        // Aliment déjà déprécié qui n'a plus aucune valeur : supprimé par une recomparaison du
        // même fichier (--recheck), que l'import ordinaire ne relit pas.
        $this->db()->execute("UPDATE NUTRIENT_VALUES SET deleted = 1 WHERE refAliment = 'sans-nom-1'");
        self::assertTrue($this->importer($fichierV2)['sameFile'] ?? false);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM FOOD WHERE uuid = ?', ['sans-nom-1']));
        $this->clock->advance(86400);
        $resultat = $this->app->catalogImporter()->import($fichierV2, null, false, false, true);
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $resultat['status']);
        self::assertSame(1, $resultat['tables']['FOOD']['deleted']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deleted FROM FOOD WHERE uuid = ?', ['sans-nom-1']));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT SUM(deleted) FROM FOOD WHERE uuid IN (?, ?, ?)', [self::FOOD_A, self::FOOD_B, self::FOOD_C]));
        // Rien d'autre à retirer : une nouvelle recomparaison ne publie rien.
        self::assertSame(CatalogImporter::STATUS_UNCHANGED, $this->app->catalogImporter()->import($fichierV2, null, false, false, true)['status']);
    }

    public function testRetraitMassifRefuseSaufOption(): void
    {
        $v1 = $this->catalogue();
        for ($i = 0; $i < 20; $i++) {
            $v1['CONSULTATION_KEYWORDS'][] = $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => 'mot-' . $i, 'label' => 'Mot ' . $i]);
        }
        $this->importer($this->fichier($v1));
        $v2 = $v1;
        $v2['CONSULTATION_KEYWORDS'] = array_slice($v1['CONSULTATION_KEYWORDS'], 0, 3);

        $message = $this->importRefuse($this->fichier($v2));
        self::assertStringContainsString('CONSULTATION_KEYWORDS : 18 sur 21', $message);
        self::assertStringContainsString('--allow-mass-removal', $message);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_versions'));

        $resultat = $this->app->catalogImporter()->import($this->fichier($v2), null, true);
        self::assertSame(18, $resultat['tables']['CONSULTATION_KEYWORDS']['deleted']);
    }

    public function testFichiersRefusesSansRienEcrire(): void
    {
        $base = $this->catalogue();
        $cas = [
            'version Room' => [$this->fichier($base, ['roomVersion' => 42]), 'Schéma Room 42'],
            'format' => [$this->fichier($base, ['format' => 'autre']), 'Format inattendu'],
            'champ inconnu' => [$this->fichier($base, ['extra' => 1]), 'Champ inconnu'],
            'colonne inconnue' => [$this->fichier(['FOOD' => [$base['FOOD'][0] + ['colonneInconnue' => 1]]] + $base), 'Colonne inconnue pour FOOD'],
            'colonne manquante' => [$this->fichier(['NUTRIENT_VALUES' => [['refAliment' => self::FOOD_A, 'nutrientLabel' => 'Zinc']]] + $base), 'Colonne manquante pour NUTRIENT_VALUES'],
            'type' => [$this->fichier(['FOOD' => [['groupAlim' => '3'] + $base['FOOD'][0]]] + $base), 'FOOD, ligne 1 : Valeur invalide pour FOOD.groupAlim'],
            'parent absent' => [$this->fichier(['NUTRIENT_VALUES' => [$this->ligne('NUTRIENT_VALUES', ['refAliment' => 'inconnu', 'nutrientLabel' => 'Zinc', 'value' => 1.0])]] + $base), 'fiche parente absente du fichier (FOOD)'],
            'référence absente' => [$this->fichier(['ALIMENT_BIBLIO_REFS' => [['alimentUuid' => self::FOOD_A, 'biblioRefUuid' => 'inconnue']]] + $base), 'fiche citée introuvable'],
            'donnée d\'espace citée' => [$this->fichier(['FOOD' => [['RefRation' => Uuid::v4()] + $base['FOOD'][0]]] + $base), 'ne peut pas citer une donnée d\'espace'],
            'doublon' => [$this->fichier(['FOOD' => [$base['FOOD'][0], $base['FOOD'][0]]] + $base), 'FOOD, ligne 2 : clé en double'],
            'index unique' => [$this->fichier(['CONSULTATION_KEYWORDS' => [$this->ligne('CONSULTATION_KEYWORDS', ['uuid' => 'k1', 'label' => 'Même']), $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => 'k2', 'label' => 'Même'])]] + $base), 'index unique (CONSULTATION_KEYWORDS)'],
            'table d\'espace' => [$this->fichier(['ANIMALS' => []] + $base), 'n\'appartient pas au catalogue'],
            'table absente' => [$this->fichierBrut(['format' => CatalogImporter::FORMAT, 'roomVersion' => DataSchema::ROOM_VERSION, 'tables' => ['FOOD' => []]]), 'Tables absentes du fichier'],
            'JSON tronqué' => [$this->fichierTexte(substr((string) file_get_contents($this->fichier($base)), 0, 500)), 'JSON invalide'],
            'ligne non objet' => [$this->fichier(['FOOD' => [[1, 2]]] + $base), 'La ligne doit être un objet JSON'],
        ];
        foreach ($cas as $nom => [$fichier, $attendu]) {
            self::assertStringContainsString($attendu, $this->importRefuse($fichier), $nom);
        }
        foreach (['catalog_versions', 'catalog_history', 'FOOD', 'NUTRIENT_VALUES', 'admin_log'] as $table) {
            self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM `' . $table . '`'), $table);
        }
        self::assertSame([], glob($this->dossier . '/instantanes/{,.}*.gz*', GLOB_BRACE) ?: []);
        $verrou = $this->app->catalogImporter()->lockName();
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]), 'verrou libéré');
        $this->db()->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
    }

    /**
     * Une fiche personnelle créée sous un identifiant du catalogue avant sa
     * réservation ne bloque pas l'import : elle est reprise dans la base
     * partagée (avec ses lignes enfants), écrasée par le fichier, et
     * l'opération est journalisée.
     */
    public function testIdentifiantDejaPrisParUneFichePersonnelle(): void
    {
        $user = $this->createUser();
        $ws = (string) $this->app->workspaces()->personalWorkspaceId($user->id);
        $client = $this->client()->actingAs($user);
        $aliment = ['nameDef' => 'Copie personnelle'] + $this->catalogue()['FOOD'][0];
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'FOOD', 'row' => $aliment, 'baseRowVersion' => null],
            ['table' => 'NUTRIENT_VALUES', 'row' => $this->ligne('NUTRIENT_VALUES', ['refAliment' => self::FOOD_A, 'nutrientLabel' => 'Calcium', 'value' => 9.0]), 'baseRowVersion' => null],
            ['table' => 'NUTRIENT_VALUES', 'row' => $this->ligne('NUTRIENT_VALUES', ['refAliment' => self::FOOD_A, 'nutrientLabel' => 'Inventé', 'value' => 1.0]), 'baseRowVersion' => null],
            ['table' => 'FOOD', 'row' => ['uuid' => self::FOOD_B, 'nameDef' => 'Autre copie'] + $this->catalogue()['FOOD'][1], 'baseRowVersion' => null],
        ]])->json();
        self::assertSame(['applied', 'applied', 'applied', 'applied'], array_column($r['results'], 'status'));
        // Même supprimée, une fiche personnelle occupe l'identifiant.
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'FOOD', 'row' => ['uuid' => self::FOOD_B], 'baseRowVersion' => 1, 'deleted' => true],
        ]])->json();
        self::assertSame('applied', $r['results'][0]['status']);

        $resultat = $this->importer($this->fichier($this->catalogue()));
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $resultat['status']);
        self::assertSame(2, $resultat['tables']['FOOD']['takenOver']);
        $a = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', [self::FOOD_A]);
        self::assertSame([null, '', 'Aliment A', 0], [$a['workspace_id'], $a['workspace_scope'], $a['nameDef'], (int) $a['deleted']]);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM FOOD WHERE uuid = ?', [self::FOOD_B]));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM FOOD WHERE workspace_id IS NOT NULL'));
        $valeurs = $this->db()->fetchAll('SELECT nutrientLabel, value, deleted, workspace_id, workspace_scope FROM NUTRIENT_VALUES WHERE refAliment = ? ORDER BY nutrientLabel', [self::FOOD_A]);
        self::assertSame([
            ['nutrientLabel' => 'Calcium', 'value' => 1.25, 'deleted' => 0, 'workspace_id' => null, 'workspace_scope' => ''],
            ['nutrientLabel' => 'Inventé', 'value' => 1.0, 'deleted' => 1, 'workspace_id' => null, 'workspace_scope' => ''],
            ['nutrientLabel' => 'Phosphore', 'value' => 0.9, 'deleted' => 0, 'workspace_id' => null, 'workspace_scope' => ''],
        ], array_map(static fn (array $l): array => array_merge($l, ['value' => (float) $l['value'], 'deleted' => (int) $l['deleted']]), $valeurs));
        $journal = array_values(array_filter($this->app->adminLog()->list(), static fn (array $e): bool => $e['action'] === 'catalog_import_takeover'));
        self::assertCount(2, $journal);
        self::assertSame(['workspace', $ws], [$journal[0]['targetType'], $journal[0]['targetId']]);
        self::assertSame(['FOOD'], array_values(array_unique(array_column(array_column($journal, 'details'), 'table'))));
        $instantane = $this->instantane(1);
        self::assertSame('Aliment A', array_column($instantane['tables']['FOOD'], null, 'uuid')[self::FOOD_A]['nameDef']);

        // Après l'import : identifiants réservés, plus aucune fiche personnelle sous l'un d'eux.
        self::assertTrue($this->app->reservedIds()->isReserved('FOOD', self::FOOD_C));
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'FOOD', 'row' => $this->catalogue()['FOOD'][2], 'baseRowVersion' => null],
        ]])->json();
        self::assertSame('read_only', $r['results'][0]['status'], 'fiche publiée : partagée');
    }

    /**
     * Réservation avant publication : les identifiants du prochain fichier ne
     * peuvent plus servir à une fiche personnelle, même avant l'import.
     */
    public function testReservationAvantPublication(): void
    {
        $user = $this->createUser();
        $ws = (string) $this->app->workspaces()->personalWorkspaceId($user->id);
        $client = $this->client()->actingAs($user);
        $catalogue = $this->catalogue();
        $client->post("/workspaces/$ws/sync", ['changes' => [['table' => 'BIBLIO_REFS', 'row' => $catalogue['BIBLIO_REFS'][0], 'baseRowVersion' => null]]]);

        $r = $this->app->catalogImporter()->reserve($this->fichier($catalogue));
        self::assertSame(['reserved' => 9, 'alreadyReserved' => 0, 'personal' => 1], $r);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_versions'), 'rien de publié');
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM FOOD WHERE workspace_id IS NULL'));
        self::assertTrue($this->app->reservedIds()->isReserved('CONSULTATION_KEYWORDS', 'mot-cle-1'));
        self::assertFalse($this->app->reservedIds()->isReserved('NUTRIENT_VALUES', self::FOOD_A), 'lignes enfants : protégées par leur fiche');

        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'FOOD', 'row' => $catalogue['FOOD'][0], 'baseRowVersion' => null],
            ['table' => 'REFERENCE_EV_NUTRIENTS', 'row' => $catalogue['REFERENCE_EV_NUTRIENTS'][0], 'baseRowVersion' => null],
            ['table' => 'FOOD', 'row' => ['uuid' => Uuid::v4()] + $catalogue['FOOD'][0], 'baseRowVersion' => null],
        ]])->json();
        self::assertSame(['rejected', 'rejected', 'applied'], array_column($r['results'], 'status'));
        self::assertSame(['id_unavailable', 'id_unavailable'], [$r['results'][0]['error']['code'], $r['results'][1]['error']['code']]);
        self::assertSame(['reserved' => 0, 'alreadyReserved' => 9, 'personal' => 1], $this->app->catalogImporter()->reserve($this->fichier($catalogue)));

        // La fiche personnelle antérieure à la réservation reste modifiable jusqu'à l'import.
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'BIBLIO_REFS', 'row' => ['year' => 2021] + $catalogue['BIBLIO_REFS'][0], 'baseRowVersion' => 1],
        ]])->json();
        self::assertSame('applied', $r['results'][0]['status']);
    }

    public function testImportConcurrentRefuse(): void
    {
        $verrou = $this->app->catalogImporter()->lockName();
        self::assertStringStartsWith(CatalogImporter::LOCK_PREFIX, $verrou);
        self::assertLessThanOrEqual(64, strlen($verrou), 'limite MySQL des noms de verrou');
        $autre = $this->nouvelleConnexion();
        self::assertSame(1, (int) $autre->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]));
        try {
            self::assertStringContainsString('Un autre import', $this->importRefuse($this->fichier($this->catalogue())));
        } finally {
            $autre->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
        }
    }

    /**
     * Le verrou porte sur toute l'instance SQL : son nom comprend la base. Un
     * import sur une autre base du même serveur (préproduction, démonstration)
     * ne bloque pas celui-ci.
     */
    public function testVerrouPropreALaBase(): void
    {
        $autre = $this->nouvelleConnexion();
        $nomAutreBase = 'vetnutri_autre_base_inexistante';
        $verrouAutreBase = CatalogImporter::LOCK_PREFIX . sha1($nomAutreBase);
        self::assertNotSame($verrouAutreBase, $this->app->catalogImporter()->lockName());
        self::assertSame(1, (int) $autre->fetchValue('SELECT GET_LOCK(?, 0)', [$verrouAutreBase]));
        try {
            self::assertSame(CatalogImporter::STATUS_PUBLISHED, $this->importer($this->fichier($this->catalogue()))['status']);
        } finally {
            $autre->fetchValue('SELECT RELEASE_LOCK(?)', [$verrouAutreBase]);
        }
    }

    // --- Instantané (HTTP) ----------------------------------------------------

    public function testInstantaneEtVersionParHttp(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        self::assertSame('catalog_not_published', $client->get('/catalog/version')->error());
        self::assertSame(404, $client->get('/catalog/snapshot')->status());

        $tables = $this->catalogue();
        $this->importer($this->fichier($tables));
        $sha = (string) $this->db()->fetchValue('SELECT snapshot_sha256 FROM catalog_versions');

        $v = $client->get('/catalog/version');
        self::assertSame(200, $v->status());
        self::assertSame(['version' => 1, 'publishedAt' => '2026-12-13T12:00:00Z', 'sha256' => $sha], $v->json());

        // Client qui accepte gzip : le fichier tel quel.
        $r = $client->get('/catalog/snapshot', ['Accept-Encoding' => 'br, gzip;q=0.8']);
        self::assertSame(200, $r->status());
        self::assertSame('gzip', $r->header('Content-Encoding'));
        self::assertSame('application/json; charset=utf-8', $r->header('Content-Type'));
        self::assertSame('Accept-Encoding', $r->header('Vary'));
        self::assertSame('private, no-cache', $r->header('Cache-Control'));
        $etag = (string) $r->header('ETag');
        self::assertSame('W/"1-' . $sha . '"', $etag);
        $compresse = $r->body();
        self::assertSame((string) strlen($compresse), $r->header('Content-Length'));
        self::assertSame((string) file_get_contents($this->dossier . '/instantanes/catalog-1.json.gz'), $compresse);
        $json = (string) gzdecode($compresse);
        self::assertSame($sha, hash('sha256', $json));

        // Sans gzip (ou gzip refusé) : décompressé à la volée, même contenu.
        foreach ([[], ['Accept-Encoding' => 'identity'], ['Accept-Encoding' => 'gzip;q=0, deflate']] as $entetes) {
            $r = $client->get('/catalog/snapshot', $entetes);
            self::assertSame(200, $r->status());
            self::assertNull($r->header('Content-Encoding'));
            self::assertSame($json, $r->body());
        }

        // Contenu : en-tête, tables du catalogue dans l'ordre topologique, lignes Room (+ _server).
        $instantane = $r->json();
        self::assertSame('vetnutri-catalog-snapshot', $instantane['format']);
        self::assertSame(1, $instantane['version']);
        self::assertSame('2026-12-13T12:00:00Z', $instantane['publishedAt']);
        self::assertSame(RoomTables::ROOM_VERSION, $instantane['roomVersion']);
        self::assertSame(
            array_values(array_filter(RoomTables::ORDER, static fn (string $t): bool => DataSchema::isCatalog($t))),
            array_keys($instantane['tables'])
        );
        foreach ($tables as $table => $lignes) {
            $recues = $instantane['tables'][$table];
            foreach ($recues as $i => $ligne) {
                if (in_array($table, DataSchema::VERSIONED_TABLES, true)) {
                    self::assertSame(['version' => 1, 'deprecated' => false, 'remplacePar' => null], $ligne['_server'], $table);
                    unset($recues[$i]['_server']);
                }
            }
            self::assertSame(self::trier($lignes), self::trier($recues), $table);
        }
        self::assertSame(104.60000000000001, $instantane['tables']['ALIMENTS_RECETTES'][0]['quantity']);
        self::assertStringContainsString('"price":2.0', $json, 'nombre à virgule gardé (2.0 et non 2)');

        // Revalidation : 304 sans corps si l'ETag correspond.
        foreach ([$etag, '"1-' . $sha . '"', 'W/"0-x", ' . $etag, '*'] as $ifNoneMatch) {
            $r = $client->get('/catalog/snapshot', ['If-None-Match' => $ifNoneMatch, 'Accept-Encoding' => 'gzip']);
            self::assertSame(304, $r->status(), $ifNoneMatch);
            self::assertSame('', $r->body());
            self::assertSame($etag, $r->header('ETag'));
        }
        self::assertSame(200, $client->get('/catalog/snapshot', ['If-None-Match' => 'W/"0-' . $sha . '"'])->status());

        // Compte requis et actif.
        self::assertSame(401, $this->client()->get('/catalog/snapshot')->status());
        self::assertSame(401, $this->client()->get('/catalog/version')->status());
        $attente = $this->createUser('attente@example.org', User::STATUS_PENDING_ADMIN);
        self::assertSame(403, $this->client()->actingAs($attente)->get('/catalog/snapshot')->status());

        // Fichier perdu : 503, puis régénération à l'identique.
        unlink($this->dossier . '/instantanes/catalog-1.json.gz');
        self::assertSame('snapshot_unavailable', $client->get('/catalog/snapshot')->error());
        // Publication en cours (verrou du catalogue tenu ailleurs) : régénération refusée.
        $autre = $this->nouvelleConnexion();
        $verrou = $this->app->catalogImporter()->lockName();
        self::assertSame(1, (int) $autre->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]));
        try {
            $this->app->catalogImporter()->rebuildSnapshot();
            self::fail('régénération pendant une publication');
        } catch (CatalogImportException $e) {
            self::assertStringContainsString('publication du catalogue est en cours', $e->getMessage());
        }
        $autre->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
        $regenere = $this->app->catalogImporter()->rebuildSnapshot();
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT IS_FREE_LOCK(?)', [$verrou]), 'verrou rendu');
        self::assertSame($sha, $regenere['sha256']);
        self::assertFalse($regenere['sha256Changed']);
        self::assertSame($json, $client->get('/catalog/snapshot')->body());
    }

    public function testInstantaneAllegeEtValeursNutritionnellesALaDemande(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        $tables = $this->catalogue();
        $this->importer($this->fichier($tables));
        $sha = (string) $this->db()->fetchValue('SELECT snapshot_sha256 FROM catalog_versions');

        // Allégé : tout sauf NUTRIENT_VALUES, plus les libellés ; ETag distinct du complet.
        $r = $client->get('/catalog/snapshot?light=1', ['Accept-Encoding' => 'gzip']);
        self::assertSame(200, $r->status());
        self::assertSame('W/"1-' . $sha . '-light"', $r->header('ETag'));
        self::assertSame((string) file_get_contents($this->dossier . '/instantanes/catalog-1-light.json.gz'), $r->body());
        $allege = json_decode((string) gzdecode($r->body()), true, 512, JSON_THROW_ON_ERROR);
        $complet = $client->get('/catalog/snapshot')->json();
        self::assertArrayNotHasKey('NUTRIENT_VALUES', $allege['tables']);
        $attendu = $complet['tables'];
        unset($attendu['NUTRIENT_VALUES']);
        self::assertSame($attendu, $allege['tables']);
        $libelles = array_values(array_unique(array_column($tables['NUTRIENT_VALUES'], 'nutrientLabel')));
        sort($libelles);
        self::assertSame($libelles, $allege['nutrientLabels']);
        self::assertSame(304, $client->get('/catalog/snapshot?light=1', ['If-None-Match' => 'W/"1-' . $sha . '-light"'])->status());
        self::assertSame(200, $client->get('/catalog/snapshot?light=1', ['If-None-Match' => 'W/"1-' . $sha . '"'])->status());

        // Valeurs d'une liste d'aliments (inconnus ignorés).
        $r = $client->post('/catalog/nutrient-values', ['foods' => [self::FOOD_A, self::FOOD_C, 'inconnu', self::FOOD_A]]);
        self::assertSame(200, $r->status());
        $recu = [];
        foreach ($r->json()['values'] as $aliment => $paires) {
            foreach ($paires as [$indice, $valeur]) {
                $recu[] = [$aliment, $r->json()['labels'][$indice], $valeur];
            }
        }
        $attendues = [];
        foreach ($tables['NUTRIENT_VALUES'] as $l) {
            if (in_array($l['refAliment'], [self::FOOD_A, self::FOOD_C], true)) {
                $attendues[] = [$l['refAliment'], $l['nutrientLabel'], (float) $l['value']];
            }
        }
        sort($recu);
        sort($attendues);
        self::assertNotEmpty($attendues);
        self::assertSame($attendues, $recu);
        self::assertStringContainsString('"values":{}', $client->post('/catalog/nutrient-values', ['foods' => ['inconnu']])->body());
        self::assertSame(422, $client->post('/catalog/nutrient-values', ['foods' => 'x'])->status());
        self::assertSame(422, $client->post('/catalog/nutrient-values', ['foods' => array_map('strval', range(1, 1001))])->status());

        // Un nutriment pour tous les aliments partagés.
        $libelle = $tables['NUTRIENT_VALUES'][0]['nutrientLabel'];
        $r = $client->get('/catalog/nutrient-values?label=' . rawurlencode($libelle));
        self::assertSame(200, $r->status());
        $attendues = [];
        foreach ($tables['NUTRIENT_VALUES'] as $l) {
            if ($l['nutrientLabel'] === $libelle) {
                $attendues[$l['refAliment']] = (float) $l['value'];
            }
        }
        $recues = $r->json()['values'];
        ksort($attendues);
        ksort($recues);
        self::assertSame($attendues, $recues);
        self::assertSame(422, $client->get('/catalog/nutrient-values')->status());

        // Les valeurs personnelles d'un espace ne sortent jamais par ces routes.
        self::assertSame(401, $this->client()->post('/catalog/nutrient-values', ['foods' => [self::FOOD_A]])->status());
        self::assertSame(401, $this->client()->get('/catalog/nutrient-values?label=x')->status());

        // Version publiée avant l'instantané allégé : 404 dédié, régénération.
        unlink($this->dossier . '/instantanes/catalog-1-light.json.gz');
        self::assertSame('light_snapshot_unavailable', $client->get('/catalog/snapshot?light=1')->error());
        $this->app->catalogImporter()->rebuildSnapshot();
        self::assertSame(200, $client->get('/catalog/snapshot?light=1')->status());
    }

    // --- Synchronisation ------------------------------------------------------

    public function testSynchronisationDUneRationCitantUnAlimentImporte(): void
    {
        $user = $this->createUser();
        $ws = (string) $this->app->workspaces()->personalWorkspaceId($user->id);
        $client = $this->client()->actingAs($user);
        $animal = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Rex', 'sexId' => 1, 'specieId' => 'CHIEN']);
        $consultation = $this->ligne('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal['uuid'], 'date' => '2026-12-13', 'weight' => 12.0]);
        $ration = $this->ligne('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $consultation['uuid'], 'name' => 'Ration', 'coef' => 1.0, 'poids' => 12.0]);
        $ligneRation = $this->ligne('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => self::FOOD_A, 'refRation' => $ration['uuid'], 'quantity' => 150.0, 'refTarget' => 1]);
        $creer = static fn (string $table, array $ligne): array => ['table' => $table, 'row' => $ligne, 'baseRowVersion' => null];

        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            $creer('ANIMALS', $animal), $creer('CONSULTATIONS', $consultation), $creer('RATIONS', $ration), $creer('ALIMENTS', $ligneRation),
        ]])->json();
        self::assertSame(['applied', 'applied', 'applied', 'rejected'], array_column($r['results'], 'status'));
        self::assertSame('reference_missing', $r['results'][3]['error']['code']);

        $this->importer($this->fichier($this->catalogue()));
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [$creer('ALIMENTS', $ligneRation)]])->json();
        self::assertSame('applied', $r['results'][0]['status'], json_encode($r, JSON_THROW_ON_ERROR));

        // Aliment ensuite retiré du catalogue : déprécié, la ligne de ration reste valable et modifiable.
        $sansA = $this->catalogue();
        $sansA['FOOD'] = array_values(array_filter($sansA['FOOD'], static fn (array $l): bool => $l['uuid'] !== self::FOOD_A));
        $sansA['NUTRIENT_VALUES'] = array_values(array_filter($sansA['NUTRIENT_VALUES'], static fn (array $l): bool => $l['refAliment'] !== self::FOOD_A));
        $sansA['ALIMENT_BIBLIO_REFS'] = [];
        $this->importer($this->fichier($sansA));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deprecated FROM FOOD WHERE uuid = ?', [self::FOOD_A]));
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'ALIMENTS', 'row' => ['quantity' => 180.0] + $ligneRation, 'baseRowVersion' => 1],
        ]])->json();
        self::assertSame('applied', $r['results'][0]['status']);
    }

    /**
     * Retrait de plus de 9 362 lignes (limite de 65 535 marqueurs d'une
     * requête préparée pour 7 colonnes d'historique) : l'import passe.
     */
    public function testRetraitDeNombreuxMotsCles(): void
    {
        $v1 = $this->catalogue();
        for ($i = 0; $i < 9500; $i++) {
            $v1['CONSULTATION_KEYWORDS'][] = $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => 'mot-' . $i, 'label' => 'Mot ' . $i]);
        }
        $this->importer($this->fichier($v1));
        $v2 = $this->catalogue();
        $resultat = $this->app->catalogImporter()->import($this->fichier($v2), null, true);
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $resultat['status']);
        self::assertSame(9500, $resultat['tables']['CONSULTATION_KEYWORDS']['deleted']);
        self::assertSame(9500, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM catalog_history WHERE catalog_version = 2 AND table_name = 'CONSULTATION_KEYWORDS'"));
    }

    /** Historique gardé pour les N dernières versions (bin/cron.php). */
    public function testRetentionDeLHistorique(): void
    {
        $app = $this->createApp(['catalog' => ['snapshot_dir' => $this->dossier . '/instantanes', 'history_versions' => 1]]);
        $v1 = $this->catalogue();
        $app->catalogImporter()->import($this->fichier($v1));
        $v2 = $v1;
        $v2['FOOD'][1]['nameDef'] = 'Nouvelle formule';
        $app->catalogImporter()->import($this->fichier($v2));
        self::assertSame(8, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_history'));
        self::assertSame(7, $app->purger()->run()['catalogHistory'], 'version 1 au-delà de la dernière version gardée');
        self::assertSame(0, $app->purger()->purgeCatalogHistory());
        self::assertSame([2], array_map('intval', array_column($this->db()->fetchAll('SELECT DISTINCT catalog_version AS v FROM catalog_history'), 'v')));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_history'));
    }

    // --- Outils ---------------------------------------------------------------

    /** @return array{status: string, version: int, sourceVersion: string|null, tables: array<string, array<string, int>>, snapshot: array<string, mixed>|null} */
    private function importer(string $fichier, ?string $notes = null): array
    {
        return $this->app->catalogImporter()->import($fichier, $notes);
    }

    private function importRefuse(string $fichier): string
    {
        try {
            $this->app->catalogImporter()->import($fichier);
        } catch (CatalogImportException $e) {
            return $e->getMessage();
        }
        self::fail('Import accepté à tort : ' . basename($fichier));
    }

    /**
     * Petit catalogue : trois aliments (dont un à identifiant court, comme
     * « C1 »), leurs valeurs, une référence bibliographique, une recette, un
     * référentiel et un mot-clé.
     *
     * @return array<string, list<array<string, mixed>>>
     */
    private function catalogue(): array
    {
        $aliment = fn (string $uuid, string $nom): array => $this->ligne('FOOD', [
            'uuid' => $uuid, 'nameDef' => $nom, 'name' => $nom, 'brand' => 'Marque « test »', 'version' => 1,
            'price' => 2.0, 'quantite' => 1.0, 'DataB' => '1', 'ingredients' => "Poulet \"fermier\", riz\\blanc", 'indicationsJson' => 'PHYS',
        ]);
        $valeur = fn (string $aliment, string $nutriment, float $v): array => $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment, 'nutrientLabel' => $nutriment, 'value' => $v]);
        $tables = array_fill_keys(DataSchema::CATALOG_TABLES, []);
        $tables['FOOD'] = [$aliment(self::FOOD_A, 'Aliment A'), $aliment(self::FOOD_B, 'Aliment B'), $aliment(self::FOOD_C, 'Œuf entier')];
        $tables['NUTRIENT_VALUES'] = [
            $valeur(self::FOOD_A, 'Calcium', 1.25), $valeur(self::FOOD_A, 'Phosphore', 0.9),
            $valeur(self::FOOD_B, 'Calcium', 0.0), $valeur(self::FOOD_B, 'Energie', 3800.0),
            $valeur(self::FOOD_C, 'Calcium', 0.05),
        ];
        $tables['ALIMENT_BIBLIO_REFS'] = [['alimentUuid' => self::FOOD_A, 'biblioRefUuid' => 'biblio-1']];
        $tables['BIBLIO_REFS'] = [$this->ligne('BIBLIO_REFS', ['uuid' => 'biblio-1', 'firstAuthor' => 'Dupont', 'year' => 2020, 'completeRef' => 'Dupont 2020'])];
        $tables['RECETTES'] = [$this->ligne('RECETTES', ['uuid' => 'recette-1', 'name' => 'Ration ménagère', 'number' => 1])];
        $tables['ALIMENTS_RECETTES'] = [$this->ligne('ALIMENTS_RECETTES', ['uuid' => 'ar-1', 'refAlimUnif' => self::FOOD_C, 'refRecipe' => 'recette-1', 'quantity' => 104.60000000000001])];
        $tables['REFERENCE_EV'] = [$this->ligne('REFERENCE_EV', ['uuid' => 'ref-1', 'nom' => 'Chien adulte', 'espece' => 'CHIEN'])];
        $tables['REFERENCE_EV_NUTRIENTS'] = [$this->ligne('REFERENCE_EV_NUTRIENTS', ['uuid' => 'besoin-1', 'referenceEvId' => 'ref-1', 'nutrientCode' => 'CA', 'quantite' => 1.5, 'biblioRefId' => 'biblio-1'])];
        $tables['CONSULTATION_KEYWORDS'] = [$this->ligne('CONSULTATION_KEYWORDS', ['uuid' => 'mot-cle-1', 'label' => 'Obésité'])];
        return $tables;
    }

    /**
     * Fichier de lignes au format de exportCatalogRows (tables dans l'ordre donné).
     *
     * @param array<string, list<mixed>> $tables
     * @param array<string, mixed> $entete champs remplacés ou ajoutés
     */
    private function fichier(array $tables, array $entete = [], int $options = 0): string
    {
        return $this->fichierBrut(array_merge(
            ['format' => CatalogImporter::FORMAT, 'roomVersion' => DataSchema::ROOM_VERSION, 'sourceVersion' => '3.3.19'],
            $entete,
            ['tables' => $tables]
        ), $options);
    }

    /** @param array<string, mixed> $contenu */
    private function fichierBrut(array $contenu, int $options = 0): string
    {
        return $this->fichierTexte(json_encode($contenu, JSON_UNESCAPED_UNICODE | JSON_PRESERVE_ZERO_FRACTION | JSON_THROW_ON_ERROR | $options));
    }

    private function fichierTexte(string $texte): string
    {
        $chemin = $this->dossier . '/lignes-' . bin2hex(random_bytes(4)) . '.json';
        file_put_contents($chemin, $texte);
        return $chemin;
    }

    /**
     * Ligne Room complète : valeurs par défaut selon le type, puis $valeurs.
     *
     * @param array<string, mixed> $valeurs
     * @return array<string, mixed>
     */
    private function ligne(string $table, array $valeurs): array
    {
        $ligne = [];
        foreach (RoomTables::TABLES[$table]['columns'] as $nom => $colonne) {
            $ligne[$nom] = array_key_exists($nom, $valeurs) ? $valeurs[$nom] : ($colonne['nullable'] ? null : match ($colonne['type']) {
                'bool' => false,
                'int', 'bigint' => 0,
                'double' => 0.0,
                default => '',
            });
        }
        return $ligne;
    }

    /**
     * @param array<int, array<string, mixed>> $lignes
     * @return list<array<string, mixed>>
     */
    private static function trier(array $lignes): array
    {
        $lignes = array_values($lignes);
        usort($lignes, static fn (array $a, array $b): int => strcmp(json_encode($a, JSON_THROW_ON_ERROR), json_encode($b, JSON_THROW_ON_ERROR)));
        return $lignes;
    }

    /** @return array<string, mixed> */
    private function instantane(int $version): array
    {
        $json = gzdecode((string) file_get_contents($this->dossier . '/instantanes/catalog-' . $version . '.json.gz'));
        return json_decode((string) $json, true, 512, JSON_THROW_ON_ERROR);
    }
}
