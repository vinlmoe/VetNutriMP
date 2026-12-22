<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Catalog\CatalogImporter;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\PdoJournal;
use VetNutri\Tests\Support\TestResponse;
use VetNutri\User\User;
use VetNutri\Workspace\Role;

/**
 * Propositions pour la base partagée, décisions, changements en attente,
 * publication versionnée, règle des versions (partagé et personnel).
 */
final class ProposalsTest extends IntegrationTestCase
{
    private const FOOD_A = 'aliment-a';
    private const FOOD_B = 'aliment-b';
    private const REF = 'ref-1';

    private string $dossier;
    private User $veto;
    private HttpClient $client;
    private User $admin;
    private HttpClient $adminClient;

    protected function setUp(): void
    {
        parent::setUp();
        $this->dossier = sys_get_temp_dir() . '/vetnutri-proposals-test-' . bin2hex(random_bytes(4));
        mkdir($this->dossier . '/instantanes', 0700, true);
        $this->app = $this->createApp(['catalog' => ['snapshot_dir' => $this->dossier . '/instantanes']]);
        $this->veto = $this->createUser('veto@example.org');
        $this->client = $this->client()->actingAs($this->veto);
        [$this->admin] = $this->createAdmin();
        $this->adminClient = $this->client()->actingAs($this->admin, true);
    }

    protected function tearDown(): void
    {
        $dossier = $this->dossier;
        if (is_dir($dossier) && !is_link($dossier) && str_contains(basename($dossier), 'vetnutri-proposals-test-')) {
            $elements = new \RecursiveIteratorIterator(
                new \RecursiveDirectoryIterator($dossier, \FilesystemIterator::SKIP_DOTS),
                \RecursiveIteratorIterator::CHILD_FIRST
            );
            foreach ($elements as $element) {
                /** @var \SplFileInfo $element */
                $element->isDir() && !$element->isLink() ? @rmdir($element->getPathname()) : @unlink($element->getPathname());
            }
            @rmdir($dossier);
        }
        parent::tearDown();
    }

    // --- Auteur ---------------------------------------------------------------

    public function testCycleDUnePropositionDeRevisionParSonAuteur(): void
    {
        $this->publierCatalogue();
        $contenu = $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5]);

        // Validation : justification obligatoire, identifiant gardé, fiche visée existante.
        self::assertSame(422, $this->proposer('revision', 'FOOD', self::FOOD_A, $contenu, ['justification' => '  '])->status());
        $autreId = $contenu;
        $autreId['rowId'] = 'autre';
        self::assertSame(422, $this->proposer('revision', 'FOOD', self::FOOD_A, $autreId)->status());
        $inconnu = ['table' => 'FOOD', 'rowId' => 'inconnu', 'rows' => ['FOOD' => [['uuid' => 'inconnu'] + $contenu['rows']['FOOD'][0]]]];
        self::assertSame('fiche_not_found', $this->proposer('revision', 'FOOD', 'inconnu', $inconnu)->error());
        $colonneInconnue = $contenu;
        $colonneInconnue['rows']['NUTRIENT_VALUES'][0]['pirate'] = 1;
        self::assertSame(422, $this->proposer('revision', 'FOOD', self::FOOD_A, $colonneInconnue)->status());

        $r = $this->proposer('revision', 'FOOD', self::FOOD_A, $contenu, ['source' => 'Fiche fabricant 2026']);
        self::assertSame(201, $r->status(), $r->body());
        $p = $r->json()['proposal'];
        self::assertSame('pending', $p['status']);
        self::assertSame('Calcium corrigé (étiquette 2026)', $p['justification']);
        self::assertSame('Fiche fabricant 2026', $p['source']);
        self::assertSame(1, $p['rowVersion']);
        self::assertSame($contenu, $p['content']);
        self::assertSame('aliment « Aliment A »', $p['label']);
        // Justification, source : chiffrées (clé système) ; contenu en clair.
        $stocke = $this->db()->fetchOne('SELECT * FROM catalog_proposals WHERE id = ?', [$p['id']]);
        self::assertStringStartsWith('v1:', (string) $stocke['justification_enc']);
        self::assertStringNotContainsString('Calcium corrigé', (string) $stocke['justification_enc']);

        $mine = $this->client->get('/catalog/proposals?mine=1')->json()['proposals'];
        self::assertSame([$p['id']], array_column($mine, 'id'));
        self::assertArrayNotHasKey('content', $mine[0]);
        self::assertSame(200, $this->client->get('/catalog/proposals/' . $p['id'])->status());

        // Un autre compte, un administrateur sans double authentification validée : 404.
        $autre = $this->client()->actingAs($this->createUser('autre@example.org'));
        self::assertSame(404, $autre->get('/catalog/proposals/' . $p['id'])->status());
        self::assertSame([], $autre->get('/catalog/proposals?mine=1')->json()['proposals']);
        self::assertSame(404, $autre->patch('/catalog/proposals/' . $p['id'], ['rowVersion' => 1, 'justification' => 'x'])->status());
        self::assertSame(404, $autre->post('/catalog/proposals/' . $p['id'] . '/withdraw')->status());
        self::assertSame(404, $this->client()->actingAs($this->admin, false)->get('/catalog/proposals/' . $p['id'])->status());
        $vueAdmin = $this->adminClient->get('/catalog/proposals/' . $p['id'])->json()['proposal'];
        self::assertSame('Dr Camille Martin', $vueAdmin['author']['displayName']);

        // Modification : verrou optimiste, contenu revalidé.
        $r = $this->client->patch('/catalog/proposals/' . $p['id'], ['rowVersion' => 3, 'justification' => 'Nouvelle']);
        self::assertSame(409, $r->status());
        self::assertSame('row_version_mismatch', $r->error());
        self::assertSame(1, $r->json()['rowVersion']);
        $contenu2 = $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.6]);
        $r = $this->client->patch('/catalog/proposals/' . $p['id'], ['rowVersion' => 1, 'content' => $contenu2, 'source' => null]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(2, $r->json()['proposal']['rowVersion']);
        self::assertNull($r->json()['proposal']['source']);
        self::assertSame(1.6, $r->json()['proposal']['content']['rows']['NUTRIENT_VALUES'][0]['value']);

        // Retrait, puis plus rien n'est possible.
        $r = $this->client->post('/catalog/proposals/' . $p['id'] . '/withdraw');
        self::assertSame('withdrawn', $r->json()['proposal']['status']);
        self::assertSame('invalid_status', $this->client->post('/catalog/proposals/' . $p['id'] . '/withdraw')->error());
        self::assertSame('invalid_status', $this->client->patch('/catalog/proposals/' . $p['id'], ['rowVersion' => 3, 'justification' => 'x'])->error());
        self::assertSame('invalid_status', $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])])->error());
        self::assertSame([], $this->mailer->sentTo('veto@example.org'), 'aucun courriel pour ses propres actions');
    }

    public function testCreationLibreEtReferencesHorsBasePartagee(): void
    {
        $this->publierCatalogue();
        $equation = $this->ligne('EQUATIONS', ['uuid' => 'eq-libre', 'name' => 'BEE chat', 'bibRef' => 'biblio-1']);
        $fiche = ['table' => 'EQUATIONS', 'rowId' => 'eq-libre', 'rows' => ['EQUATIONS' => [$equation]]];
        $r = $this->proposer('creation', 'EQUATIONS', null, $fiche);
        self::assertSame(201, $r->status(), $r->body());

        // Fiche citée hors de la base partagée : refusée.
        $fiche['rows']['EQUATIONS'][0]['bibRef'] = 'biblio-personnelle';
        $r = $this->proposer('creation', 'EQUATIONS', null, $fiche);
        self::assertSame(422, $r->status());
        self::assertSame('reference_not_shared', $r->error());
        // Table inconnue, création libre avec targetId, révision sans contenu.
        self::assertSame(422, $this->proposer('creation', 'ANIMALS', null, $fiche)->status());
        self::assertSame(422, $this->proposer('creation', 'EQUATIONS', 'eq-libre', $fiche)->status());
        self::assertSame(422, $this->client->post('/catalog/proposals', ['kind' => 'revision', 'targetTable' => 'FOOD', 'targetId' => self::FOOD_A, 'justification' => 'x'])->status());
    }

    // --- Droits ---------------------------------------------------------------

    public function testRoutesDAdministrationReserveesAuxAdministrateursValides(): void
    {
        $this->publierCatalogue();
        $id = $this->proposer('revision', 'FOOD', self::FOOD_A, $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5]))->json()['proposal']['id'];
        $routes = [
            ['GET', '/admin/catalog/proposals'],
            ['GET', "/admin/catalog/proposals/$id/diff"],
            ['POST', "/admin/catalog/proposals/$id/accept"],
            ['POST', "/admin/catalog/proposals/$id/refuse"],
            ['POST', "/admin/catalog/proposals/$id/request-info"],
            ['GET', '/admin/catalog/fiches?table=FOOD'],
            ['GET', '/admin/catalog/fiches/FOOD/' . self::FOOD_A],
            ['POST', '/admin/catalog/fiches'],
            ['POST', '/admin/catalog/fiches/FOOD/' . self::FOOD_A . '/new-version'],
            ['POST', '/admin/catalog/fiches/FOOD/' . self::FOOD_A . '/deprecate'],
            ['GET', '/admin/catalog/pending'],
            ['DELETE', '/admin/catalog/pending/1'],
            ['POST', '/admin/catalog/publish'],
        ];
        $sansTotp = $this->client()->actingAs($this->admin, false);
        foreach ($routes as [$methode, $chemin]) {
            $json = $methode === 'POST' ? ['response' => 'x', 'notes' => 'x'] : null;
            self::assertSame(403, $this->client->request($methode, $chemin, $json)->status(), "non-admin $chemin");
            self::assertSame(403, $sansTotp->request($methode, $chemin, $json)->status(), "admin sans TOTP $chemin");
            self::assertSame(401, $this->client()->request($methode, $chemin, $json)->status(), "anonyme $chemin");
        }
        self::assertSame(200, $this->adminClient->get('/admin/catalog/proposals')->status());
        self::assertSame('pending', $this->db()->fetchValue('SELECT status FROM catalog_proposals'));
    }

    public function testUnAdministrateurChercheModifieEtRetireUneFichePartagee(): void
    {
        $this->publierCatalogue();
        $r = $this->adminClient->get('/admin/catalog/fiches?table=FOOD&limit=1');
        self::assertSame(200, $r->status(), $r->body());
        self::assertCount(1, $r->json()['fiches']);
        self::assertTrue($r->json()['more']);
        self::assertSame(422, $this->adminClient->get('/admin/catalog/fiches?table=ANIMALS')->status());
        self::assertSame([], $this->adminClient->get('/admin/catalog/fiches?table=FOOD&q=%25%25')->json()['fiches'], 'le joker est un texte');

        $lue = $this->adminClient->get('/admin/catalog/fiches/FOOD/' . self::FOOD_A)->json();
        self::assertFalse($lue['pending']);
        $nom = (string) ($lue['content']['rows']['FOOD'][0]['nameDef'] ?: $lue['content']['rows']['FOOD'][0]['name']);
        $trouvees = $this->adminClient->get('/admin/catalog/fiches?table=FOOD&q=' . rawurlencode(mb_strtoupper($nom)))->json()['fiches'];
        self::assertContains(self::FOOD_A, array_column($trouvees, 'rowId'));

        // La fiche relue, retouchée, repart telle quelle comme nouvelle version
        $contenu = $lue['content'];
        $contenu['rows']['FOOD'][0]['gamme'] = 'Gamme corrigée';
        $r = $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_A . '/new-version', ['content' => $contenu]);
        self::assertSame(201, $r->status(), $r->body());
        self::assertTrue($this->adminClient->get('/admin/catalog/fiches/FOOD/' . self::FOOD_A)->json()['pending']);
        self::assertSame(409, $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_A . '/deprecate', [])->status());
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Correction'])->status());
        self::assertSame(409, $this->adminClient->get('/admin/catalog/fiches/FOOD/' . self::FOOD_A)->status(), 'remplacée');
        $trouvees = $this->adminClient->get('/admin/catalog/fiches?table=FOOD&q=corrigee')->json()['fiches'];
        self::assertCount(1, $trouvees);
        self::assertNotSame(self::FOOD_A, $trouvees[0]['rowId']);
        self::assertSame(404, $this->adminClient->get('/admin/catalog/fiches/FOOD/inconnue')->status());
    }

    // --- Comparaison et décisions -----------------------------------------------

    public function testComparaisonValeurParValeur(): void
    {
        $this->publierCatalogue();
        $contenu = $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5, 'Energie' => 3500.0], ['Phosphore'], ['nameDef' => 'Aliment A (2026)']);
        $id = $this->proposer('revision', 'FOOD', self::FOOD_A, $contenu)->json()['proposal']['id'];

        $diff = $this->adminClient->get("/admin/catalog/proposals/$id/diff")->json();
        self::assertSame('shared', $diff['base']);
        self::assertSame($id, $diff['proposal']['id']);
        $parTable = array_column($diff['tables'], null, 'table');
        self::assertSame([['column' => 'nameDef', 'before' => 'Aliment A', 'after' => 'Aliment A (2026)', 'deltaPercent' => null]], $parTable['FOOD']['rows'][0]['columns']);
        $valeurs = [];
        foreach ($parTable['NUTRIENT_VALUES']['rows'] as $ligne) {
            $valeurs[$ligne['key']['nutrientLabel']] = $ligne;
        }
        self::assertSame('changed', $valeurs['Calcium']['status']);
        self::assertSame(['column' => 'value', 'before' => 1.25, 'after' => 1.5, 'deltaPercent' => 20.0], $valeurs['Calcium']['columns'][0]);
        self::assertSame('added', $valeurs['Energie']['status']);
        self::assertSame(3500.0, $valeurs['Energie']['row']['value']);
        self::assertSame('removed', $valeurs['Phosphore']['status']);
        self::assertSame(['added' => 1, 'removed' => 1, 'changed' => 2, 'unchanged' => 2], $diff['summary']);
        self::assertSame(404, $this->adminClient->get('/admin/catalog/proposals/' . Uuid::v4() . '/diff')->status());

        // Création : tout est ajouté.
        $equation = ['table' => 'EQUATIONS', 'rowId' => 'eq-x', 'rows' => ['EQUATIONS' => [$this->ligne('EQUATIONS', ['uuid' => 'eq-x', 'name' => 'BEE'])]]];
        $id = $this->proposer('creation', 'EQUATIONS', null, $equation)->json()['proposal']['id'];
        $diff = $this->adminClient->get("/admin/catalog/proposals/$id/diff")->json();
        self::assertNull($diff['base']);
        self::assertSame(['added' => 1, 'removed' => 0, 'changed' => 0, 'unchanged' => 0], $diff['summary']);
    }

    public function testDemandeDeComplementPuisRefus(): void
    {
        $this->publierCatalogue();
        $id = $this->proposer('revision', 'FOOD', self::FOOD_A, $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5]))->json()['proposal']['id'];

        self::assertSame(422, $this->adminClient->post("/admin/catalog/proposals/$id/request-info", ['rowVersion' => $this->versionDe($id)] + ['response' => ' '])->status());
        $r = $this->adminClient->post("/admin/catalog/proposals/$id/request-info", ['rowVersion' => $this->versionDe($id)] + ['response' => 'Quelle est la source ?']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('needs_info', $r->json()['proposal']['status']);
        $courriel = $this->mailer->last();
        self::assertSame('veto@example.org', $courriel?->to);
        self::assertStringContainsString('Complément demandé', (string) $courriel?->subject);
        self::assertStringContainsString('Quelle est la source ?', (string) $courriel?->body);

        $vue = $this->client->get("/catalog/proposals/$id")->json()['proposal'];
        self::assertSame('Quelle est la source ?', $vue['response']);
        $r = $this->client->patch("/catalog/proposals/$id", ['rowVersion' => $vue['rowVersion'], 'source' => 'Étiquette du sac']);
        self::assertSame('pending', $r->json()['proposal']['status']);

        self::assertSame(422, $this->adminClient->post("/admin/catalog/proposals/$id/refuse", ['rowVersion' => $this->versionDe($id)])->status());
        $r = $this->adminClient->post("/admin/catalog/proposals/$id/refuse", ['rowVersion' => $this->versionDe($id)] + ['response' => 'Valeur non confirmée par l\'analyse']);
        self::assertSame('refused', $r->json()['proposal']['status']);
        self::assertStringContainsString('Proposition refusée', (string) $this->mailer->last()?->subject);
        self::assertStringContainsString('non confirmée', (string) $this->mailer->last()?->body);
        self::assertSame('invalid_status', $this->adminClient->post("/admin/catalog/proposals/$id/accept", ['rowVersion' => $this->versionDe($id)])->error());
        self::assertSame('invalid_status', $this->adminClient->post("/admin/catalog/proposals/$id/refuse", ['rowVersion' => $this->versionDe($id)] + ['response' => 'x'])->error());

        // Journal : décisions tracées, sans la réponse (texte libre).
        $actions = array_column($this->app->adminLog()->list(), 'action');
        self::assertContains('catalog_proposal_request_info', $actions);
        self::assertContains('catalog_proposal_refuse', $actions);
        self::assertStringNotContainsString('confirmée', (string) json_encode($this->app->adminLog()->list(), JSON_UNESCAPED_UNICODE));
    }

    // --- Publication ------------------------------------------------------------

    public function testPublicationGroupeeEtRegleDesVersions(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        $ration = $this->rationCitant($ws, self::FOOD_A, self::REF);
        $avant = $this->app->fiches()->read('FOOD', self::FOOD_A, '')['fiche'];
        $etagAvant = (string) $this->client->get('/catalog/snapshot')->header('ETag');

        // Deux propositions acceptées (aliment, référentiel), une création et un retrait directs.
        $pAliment = $this->proposer('revision', 'FOOD', self::FOOD_A, $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5]))->json()['proposal']['id'];
        $referentiel = $this->app->fiches()->read('REFERENCE_EV', self::REF, '')['fiche'];
        $referentiel['rows']['REFERENCE_EV_NUTRIENTS'][0]['quantite'] = 2.0;
        $pRef = $this->proposer('revision', 'REFERENCE_EV', self::REF, $referentiel)->json()['proposal']['id'];

        $r = $this->adminClient->post("/admin/catalog/proposals/$pAliment/accept", ['rowVersion' => $this->versionDe($pAliment)] + ['response' => 'Merci']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('accepted', $r->json()['proposal']['status']);
        self::assertFalse($r->json()['proposal']['published']);
        self::assertFalse($r->json()['retouched']);
        $nouvelAliment = (string) $r->json()['pendingChange']['newId'];
        self::assertSame('new_version', $r->json()['pendingChange']['action']);
        self::assertSame($nouvelAliment, $r->json()['proposal']['resultId']);
        self::assertTrue(Uuid::isValid($nouvelAliment));
        self::assertStringContainsString('Proposition acceptée', (string) $this->mailer->last()?->subject);
        // Accepter ne publie rien.
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_versions'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deprecated FROM FOOD WHERE uuid = ?', [self::FOOD_A]));
        self::assertNotNull($this->db()->fetchValue('SELECT 1 FROM catalog_reserved_ids WHERE row_id = ?', [$nouvelAliment]));

        // Une seule décision en attente par fiche.
        $pDouble = $this->proposer('revision', 'FOOD', self::FOOD_A, $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.7]))->json()['proposal']['id'];
        self::assertSame('pending_change_exists', $this->adminClient->post("/admin/catalog/proposals/$pDouble/accept", ['rowVersion' => $this->versionDe($pDouble)])->error());
        self::assertSame('pending', $this->db()->fetchValue('SELECT status FROM catalog_proposals WHERE id = ?', [$pDouble]));

        $nouveauRef = (string) $this->adminClient->post("/admin/catalog/proposals/$pRef/accept", ['rowVersion' => $this->versionDe($pRef)])->json()['pendingChange']['newId'];
        $biblio = ['table' => 'BIBLIO_REFS', 'rowId' => 'x', 'rows' => ['BIBLIO_REFS' => [$this->ligne('BIBLIO_REFS', ['uuid' => 'x', 'firstAuthor' => 'Durand', 'year' => 2026])]]];
        $r = $this->adminClient->post('/admin/catalog/fiches', ['table' => 'BIBLIO_REFS', 'content' => $biblio]);
        self::assertSame(201, $r->status(), $r->body());
        $nouvelleBiblio = (string) $r->json()['pendingChange']['newId'];
        self::assertNotSame('x', $nouvelleBiblio, 'identifiant généré par le serveur');
        $r = $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_B . '/deprecate', ['reason' => 'Retiré du marché']);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame('pending_change_exists', $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_B . '/deprecate')->error());
        self::assertSame('fiche_not_found', $this->adminClient->post('/admin/catalog/fiches/FOOD/inconnu/deprecate')->error());

        $attente = $this->adminClient->get('/admin/catalog/pending')->json()['changes'];
        self::assertSame(['new_version', 'new_version', 'create', 'retire'], array_column($attente, 'action'));
        self::assertSame('Retiré du marché', $attente[3]['reason']);

        // Publication : UNE version pour tout.
        self::assertSame(422, $this->adminClient->post('/admin/catalog/publish', [])->status());
        $r = $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Corrections de décembre']);
        self::assertSame(201, $r->status(), $r->body());
        $publication = $r->json();
        self::assertSame(2, $publication['version']);
        self::assertSame(4, $publication['changes']);
        self::assertEqualsCanonicalizing([$pAliment, $pRef], $publication['proposals']);
        $version = $this->db()->fetchOne('SELECT * FROM catalog_versions WHERE version = 2');
        self::assertSame($this->admin->id, $version['published_by']);
        self::assertSame('Corrections de décembre', $version['notes']);
        self::assertSame($publication['sha256'], $version['snapshot_sha256']);
        self::assertSame(
            $this->db()->fetchValue('SELECT source_sha256 FROM catalog_versions WHERE version = 1'),
            $version['source_sha256'],
            'empreinte du fichier reprise : l\'import planifié du même fichier reste sans effet'
        );
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_pending_changes'));
        self::assertSame('nothing_to_publish', $this->adminClient->post('/admin/catalog/publish', ['notes' => 'x'])->error());

        // Règle des versions : l'ancienne fiche est dépréciée et pointe vers la nouvelle.
        $ancien = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', [self::FOOD_A]);
        self::assertSame(1, (int) $ancien['deprecated']);
        self::assertSame($nouvelAliment, $ancien['remplacePar']);
        self::assertSame(2, (int) $ancien['server_revision']);
        $nouveau = $this->app->fiches()->read('FOOD', $nouvelAliment, '');
        self::assertSame(2, (int) $nouveau['root']['version']);
        self::assertSame(0, (int) $nouveau['root']['deprecated']);
        self::assertSame($this->admin->id, $nouveau['root']['created_by']);
        self::assertSame(2, $nouveau['fiche']['rows']['FOOD'][0]['version'], 'colonne Room version');
        self::assertSame([1.5, 0.9], array_column($nouveau['fiche']['rows']['NUTRIENT_VALUES'], 'value'));
        self::assertSame([$nouvelAliment], array_values(array_unique(array_column($nouveau['fiche']['rows']['NUTRIENT_VALUES'], 'refAliment'))));
        self::assertSame('biblio-1', $nouveau['fiche']['rows']['ALIMENT_BIBLIO_REFS'][0]['biblioRefUuid']);
        // Les anciennes rations gardent l'ancienne fiche et ses valeurs.
        self::assertSame(self::FOOD_A, $this->db()->fetchValue('SELECT refAlimUnif FROM ALIMENTS WHERE uuid = ?', [$ration['ligne']]));
        $ancienneFiche = $this->app->fiches()->read('FOOD', self::FOOD_A, '')['fiche'];
        $ancienneFiche['rows']['FOOD'][0]['deprecated'] = 0;
        self::assertSame($avant, $ancienneFiche, 'valeurs de l\'ancienne fiche inchangées');
        // Référentiel : lignes enfants copiées sous le nouvel identifiant, avec de nouveaux uuid.
        $ref = $this->app->fiches()->read('REFERENCE_EV', $nouveauRef, '')['fiche'];
        self::assertSame(2.0, $ref['rows']['REFERENCE_EV_NUTRIENTS'][0]['quantite']);
        self::assertNotSame('besoin-1', $ref['rows']['REFERENCE_EV_NUTRIENTS'][0]['uuid']);
        self::assertSame($nouveauRef, $ref['rows']['REFERENCE_EV_EQUATIONS'][0]['referenceEvId']);
        self::assertSame('eq-1', $ref['rows']['REFERENCE_EV_EQUATIONS'][0]['equationId']);
        self::assertSame(['deprecated' => 1, 'remplacePar' => $nouveauRef], $this->db()->fetchOne('SELECT deprecated, remplacePar FROM REFERENCE_EV WHERE uuid = ?', [self::REF]));
        self::assertSame(self::REF, $this->db()->fetchValue('SELECT referenceGeneraleId FROM CONSULTATIONS'));
        self::assertSame(1.5, (float) $this->db()->fetchValue('SELECT quantite FROM REFERENCE_EV_NUTRIENTS WHERE uuid = ?', ['besoin-1']));
        // Retrait du marché : déprécié sans remplaçant ; création : nouvelle fiche version 1.
        self::assertSame(['deprecated' => 1, 'remplacePar' => null], $this->db()->fetchOne('SELECT deprecated, remplacePar FROM FOOD WHERE uuid = ?', [self::FOOD_B]));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT version FROM BIBLIO_REFS WHERE uuid = ?', [$nouvelleBiblio]));

        // Historique, propositions, journal, courriels.
        $historique = $this->db()->fetchAll('SELECT * FROM catalog_history WHERE catalog_version = 2 ORDER BY id');
        self::assertSame(['new_version', 'new_version', 'create', 'retire'], array_column($historique, 'action'));
        self::assertSame([self::FOOD_A, self::REF, $nouvelleBiblio, self::FOOD_B], array_column($historique, 'row_id'));
        self::assertSame($pAliment, $historique[0]['proposal_id']);
        self::assertSame($nouvelAliment, json_decode((string) $historique[0]['after_json'], true)['rowId']);
        self::assertSame(1.25, json_decode((string) $historique[0]['before_json'], true)['rows']['NUTRIENT_VALUES'][0]['value']);
        $proposition = $this->client->get("/catalog/proposals/$pAliment")->json()['proposal'];
        self::assertSame(['accepted', 2, true], [$proposition['status'], $proposition['catalogVersion'], $proposition['published']]);
        self::assertSame('catalog_publish', $this->app->adminLog()->list()[0]['action']);
        $publies = array_filter($this->mailer->sentTo('veto@example.org'), static fn ($m): bool => str_contains($m->subject, 'publiée'));
        self::assertCount(2, $publies);
        self::assertStringContainsString('version 2', array_values($publies)[0]->body);

        // Instantané régénéré : nouvelle version, ETag changé, anciennes fiches gardées.
        $r = $this->client->get('/catalog/snapshot');
        self::assertNotSame($etagAvant, $r->header('ETag'));
        self::assertSame('W/"2-' . $publication['sha256'] . '"', $r->header('ETag'));
        $instantane = $r->json();
        $aliments = array_column($instantane['tables']['FOOD'], null, 'uuid');
        self::assertSame(['version' => 1, 'deprecated' => true, 'remplacePar' => $nouvelAliment], $aliments[self::FOOD_A]['_server']);
        self::assertSame(['version' => 2, 'deprecated' => false, 'remplacePar' => null], $aliments[$nouvelAliment]['_server']);
        self::assertSame(['version' => 2, 'publishedAt' => '2026-12-13T12:00:00Z', 'sha256' => $publication['sha256']], $this->client->get('/catalog/version')->json());

        // L'import planifié du même fichier ne défait rien.
        self::assertSame(CatalogImporter::STATUS_UNCHANGED, $this->app->catalogImporter()->import($this->fichierCatalogue)['status']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deprecated FROM FOOD WHERE uuid = ?', [self::FOOD_A]));
    }

    public function testAnnulationDUnChangementEnAttente(): void
    {
        $this->publierCatalogue();
        $id = $this->proposer('revision', 'FOOD', self::FOOD_A, $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5]))->json()['proposal']['id'];
        $attente = $this->adminClient->post("/admin/catalog/proposals/$id/accept", ['rowVersion' => $this->versionDe($id)])->json()['pendingChange'];

        self::assertSame(404, $this->adminClient->delete('/admin/catalog/pending/999999')->status());
        self::assertSame(404, $this->adminClient->delete('/admin/catalog/pending/abc')->status());
        self::assertSame(204, $this->adminClient->delete('/admin/catalog/pending/' . $attente['id'])->status());
        $proposition = $this->client->get("/catalog/proposals/$id")->json()['proposal'];
        self::assertSame('pending', $proposition['status']);
        self::assertNull($proposition['resultId']);
        self::assertStringContainsString('remise en attente', (string) $this->mailer->last()?->subject);
        self::assertSame('catalog_pending_cancel', $this->app->adminLog()->list()[0]['action']);
        self::assertSame([], $this->adminClient->get('/admin/catalog/pending')->json()['changes']);
        // De nouveau décidable, et l'auteur peut la modifier.
        self::assertSame(200, $this->client->patch("/catalog/proposals/$id", ['rowVersion' => $proposition['rowVersion'], 'justification' => 'Précisée'])->status());
    }

    public function testPublicationImpossibleAnnuleTout(): void
    {
        $this->publierCatalogue();
        $id = $this->proposer('revision', 'FOOD', self::FOOD_A, $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5]))->json()['proposal']['id'];
        $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_B . '/deprecate');
        $attente = $this->adminClient->post("/admin/catalog/proposals/$id/accept", ['rowVersion' => $this->versionDe($id)])->json()['pendingChange'];
        // La fiche visée est retirée entre la décision et la publication (import).
        $this->db()->execute('UPDATE FOOD SET deprecated = 1 WHERE uuid = ?', [self::FOOD_A]);

        $r = $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Essai']);
        self::assertSame(409, $r->status());
        self::assertSame('pending_change_invalid', $r->error());
        self::assertSame($attente['id'], $r->json()['pendingChangeId']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_versions'), 'rien n\'est publié');
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deprecated FROM FOOD WHERE uuid = ?', [self::FOOD_B]));
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_pending_changes'));
        self::assertSame([], glob($this->dossier . '/instantanes/.*.tmp') ?: [], 'instantané temporaire supprimé');

        $this->adminClient->delete('/admin/catalog/pending/' . $attente['id']);
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Retrait seul'])->status());
    }

    public function testPublicationsConcurrentesEtImport(): void
    {
        $this->publierCatalogue();
        $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_B . '/deprecate');
        // Un import (ou une autre publication) tient le verrou : refus immédiat, rien d'écrit.
        $verrou = $this->app->catalogImporter()->lockName();
        $autre = $this->nouvelleConnexion();
        self::assertSame(1, (int) $autre->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]));
        try {
            $r = $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Concurrente']);
            self::assertSame(409, $r->status());
            self::assertSame('catalog_busy', $r->error());
            self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_versions'));
        } finally {
            $autre->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
        }
        // La publication a libéré le verrou : un import peut le prendre ensuite.
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Seule'])->status());
        self::assertSame(1, (int) $autre->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]));
        $autre->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT IS_FREE_LOCK(?)', [$verrou]));
    }

    // --- Fiches personnelles ----------------------------------------------------

    public function testFichePersonnelleAccepteeSansRetouche(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        [$aliment, $valeurs] = $this->alimentPersonnel($ws);
        $ration = $this->rationCitant($ws, $aliment['uuid'], self::REF);

        // Le contenu est lu sur le serveur ; rôle vétérinaire ou responsable dans l'espace.
        $fiche = ['table' => 'FOOD', 'rowId' => $aliment['uuid'], 'rows' => ['FOOD' => [$aliment]]];
        self::assertSame(422, $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid'], $fiche) + ['workspaceId' => $ws])->status());
        $etranger = $this->client()->actingAs($this->createUser('etranger@example.org'));
        self::assertSame(404, $etranger->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $ws])->status());
        $r = $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $ws]);
        self::assertSame(201, $r->status(), $r->body());
        $p = $r->json()['proposal'];
        self::assertSame($ws, $p['workspaceId']);
        self::assertSame([6.0, 9.5], array_column($p['content']['rows']['NUTRIENT_VALUES'], 'value'));
        self::assertSame('proposal_exists', $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $ws])->error());

        $r = $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('accept_personal', $r->json()['pendingChange']['action']);
        self::assertSame($aliment['uuid'], $r->json()['proposal']['resultId']);
        $revisionAvant = $this->app->revisions()->current($ws);

        // En attente de publication : la fiche ne se modifie plus par la synchronisation.
        $r = $this->sync($ws, [['table' => 'FOOD', 'row' => ['nameDef' => 'Autre'] + $aliment, 'baseRowVersion' => 1]]);
        self::assertSame('pending_publication', $r['results'][0]['error']['code']);
        self::assertSame('pending_publication', $this->client->post("/workspaces/$ws/catalog/FOOD/{$aliment['uuid']}/new-version", ['content' => $fiche])->error());

        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Aliment de la communauté'])->status());

        // Même identifiant, nouveau propriétaire : la base partagée (lignes enfants comprises).
        $ligne = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', [$aliment['uuid']]);
        self::assertNull($ligne['workspace_id']);
        self::assertSame('', $ligne['workspace_scope']);
        self::assertSame(2, (int) $ligne['server_revision']);
        self::assertSame([[null, ''], [null, '']], array_map(
            static fn (array $l): array => [$l['workspace_id'], $l['workspace_scope']],
            $this->db()->fetchAll('SELECT workspace_id, workspace_scope FROM NUTRIENT_VALUES WHERE refAliment = ?', [$aliment['uuid']])
        ));
        self::assertNotNull($this->db()->fetchValue('SELECT 1 FROM catalog_reserved_ids WHERE table_name = ? AND row_id = ?', ['FOOD', $aliment['uuid']]));
        self::assertSame($aliment['uuid'], $this->db()->fetchValue('SELECT refAlimUnif FROM ALIMENTS WHERE uuid = ?', [$ration['ligne']]), 'la ration la trouve toujours');
        $h = $this->db()->fetchOne("SELECT * FROM catalog_history WHERE action = 'accept_personal'");
        self::assertSame(['workspaceId' => $ws], json_decode((string) $h['before_json'], true));

        // Pull de l'espace d'origine : les lignes reviennent, marquées « movedToShared ».
        $pull = $this->client->get("/workspaces/$ws/sync?since=$revisionAvant")->json();
        self::assertSame(['FOOD', 'NUTRIENT_VALUES', 'NUTRIENT_VALUES'], array_column($pull['changes'], 'table'));
        self::assertSame([2, 2, 2], array_column($pull['changes'], 'movedToShared'));
        self::assertSame([false, false, false], array_column($pull['changes'], 'deleted'));
        self::assertSame([$revisionAvant + 1], array_values(array_unique(array_column($pull['changes'], 'revision'))));
        self::assertSame($revisionAvant + 1, $pull['revision']);
        self::assertSame($aliment, $pull['changes'][0]['row']);
        self::assertSame(['version' => 1, 'deprecated' => false, 'remplacePar' => null], $pull['changes'][0]['server']);

        // Désormais en lecture seule pour son auteur ; présente dans l'instantané.
        $r = $this->sync($ws, [
            ['table' => 'FOOD', 'row' => ['nameDef' => 'Autre'] + $aliment, 'baseRowVersion' => 2],
            ['table' => 'NUTRIENT_VALUES', 'row' => ['value' => 1.0] + $valeurs[0], 'baseRowVersion' => 2],
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'CA', 'value' => 1.0])),
        ]);
        self::assertSame(['read_only', 'read_only', 'read_only'], array_column($r['results'], 'status'));
        $instantane = $this->client->get('/catalog/snapshot')->json();
        self::assertContains($aliment['uuid'], array_column($instantane['tables']['FOOD'], 'uuid'));
        self::assertStringContainsString('publiée dans la base partagée', (string) $this->mailer->last()?->subject);
    }

    public function testPublicationVerrouilleLaRevisionAvantLesLignesEtEcritLInstantaneApresValidation(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        [$aliment] = $this->alimentPersonnel($ws);
        $r = $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $ws]);
        $p = $r->json()['proposal'];
        self::assertSame(200, $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])])->status());

        $journal = new PdoJournal(...array_values(self::parametresConnexion()), options: self::OPTIONS_PDO);
        $app = $this->createApp(['catalog' => ['snapshot_dir' => $this->dossier . '/instantanes']], $this->nouvelleConnexion($journal));
        $publication = $app->catalogPublisher()->publish($this->admin->id, 'Transfert');
        self::assertSame(2, $publication['version']);
        self::assertNotNull($publication['sha256']);

        $q = $journal->requetes;
        $premier = static function (string $motif, int $depuis = 0) use ($q): int {
            foreach ($q as $i => $requete) {
                if ($i >= $depuis && preg_match($motif, $requete) === 1) {
                    return $i;
                }
            }
            self::fail('Requête absente : ' . $motif);
        };
        // Même ordre que la synchronisation : révision de l'espace d'origine, puis lignes de sa fiche.
        $revision = $premier('/UPDATE workspace_revisions/');
        $lignes = $premier('/FROM `FOOD` .*FOR UPDATE/s');
        self::assertLessThan($lignes, $revision);
        // Instantané lu après la validation de la publication, son empreinte enregistrée ensuite.
        $validation = $premier('/^COMMIT$/', $lignes);
        $instantane = $premier('/FROM `FOOD` WHERE `workspace_id` IS NULL AND `deleted` = 0 ORDER BY/');
        self::assertLessThan($instantane, $validation);
        self::assertLessThan($premier('/UPDATE catalog_versions SET snapshot_sha256/'), $instantane);
        self::assertSame($publication['sha256'], $this->db()->fetchValue('SELECT snapshot_sha256 FROM catalog_versions WHERE version = 2'));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT IS_FREE_LOCK(?)', [$this->app->catalogImporter()->lockName()]));
    }

    public function testVersionAnnonceeSeulementAvecSonInstantane(): void
    {
        $this->publierCatalogue();
        $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_B . '/deprecate');
        // Dossier des instantanés inutilisable : la publication est faite, sans instantané.
        $fichier = $this->dossier . '/pas-un-dossier';
        file_put_contents($fichier, 'x');
        $app = $this->createApp(['catalog' => ['snapshot_dir' => $fichier]]);
        $publication = $app->catalogPublisher()->publish($this->admin->id, 'Sans instantané');
        self::assertSame(2, $publication['version']);
        self::assertNull($publication['sha256']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deprecated FROM FOOD WHERE uuid = ?', [self::FOOD_B]));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT IS_FREE_LOCK(?)', [$this->app->catalogImporter()->lockName()]));
        // Les clients restent sur la version 1, dont l'instantané est servi.
        self::assertSame(1, $this->client->get('/catalog/version')->json()['version']);
        self::assertSame(200, $this->client->get('/catalog/snapshot')->status());

        // Régénération : la version 2 est annoncée avec son instantané.
        $refait = $this->app->catalogSnapshots()->rebuildLatest();
        self::assertSame(2, $refait['version']);
        self::assertTrue($refait['sha256Changed']);
        self::assertSame(['version' => 2, 'sha256' => $refait['sha256']], array_intersect_key($this->client->get('/catalog/version')->json(), ['version' => 1, 'sha256' => 1]));
        self::assertSame(2, $this->client->get('/catalog/snapshot')->json()['version']);
    }

    public function testFichePersonnelleAccepteeAvecRetouche(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        [$aliment] = $this->alimentPersonnel($ws);
        $id = $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $ws])->json()['proposal']['id'];
        $retouche = $this->client->get("/catalog/proposals/$id")->json()['proposal']['content'];
        $retouche['rows']['NUTRIENT_VALUES'][0]['value'] = 10.0;

        $r = $this->adminClient->post("/admin/catalog/proposals/$id/accept", ['rowVersion' => $this->versionDe($id)] + ['content' => $retouche, 'response' => 'Protéines arrondies']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertTrue($r->json()['retouched']);
        self::assertSame('create', $r->json()['pendingChange']['action']);
        $nouvelId = (string) $r->json()['proposal']['resultId'];
        self::assertNotSame($aliment['uuid'], $nouvelId);
        self::assertStringContainsString('nouvelle fiche', (string) $this->mailer->last()?->body);

        $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Retouche']);
        $partagee = $this->app->fiches()->read('FOOD', $nouvelId, '');
        self::assertNotNull($partagee);
        self::assertSame(1, (int) $partagee['root']['version']);
        self::assertSame([10.0, 9.5], array_column($partagee['fiche']['rows']['NUTRIENT_VALUES'], 'value'));
        // La fiche personnelle reste à l'auteur, intacte et modifiable.
        $personnelle = $this->db()->fetchOne('SELECT * FROM FOOD WHERE uuid = ?', [$aliment['uuid']]);
        self::assertSame($ws, $personnelle['workspace_id']);
        self::assertSame(0, (int) $personnelle['deprecated']);
        self::assertSame(6.0, (float) $this->db()->fetchValue('SELECT value FROM NUTRIENT_VALUES WHERE refAliment = ? AND nutrientLabel = ?', [$aliment['uuid'], 'FAT']));
        $r = $this->sync($ws, [['table' => 'FOOD', 'row' => ['nameDef' => 'Pâtée maison v2'] + $aliment, 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status']);
    }

    public function testFichePersonnelleModifieeApresLaProposition(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        [$aliment] = $this->alimentPersonnel($ws);
        $p = $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $ws])->json()['proposal'];
        $this->sync($ws, [['table' => 'FOOD', 'row' => ['nameDef' => 'Pâtée maison (recette 2)'] + $aliment, 'baseRowVersion' => 1]]);

        self::assertSame('personal_fiche_changed', $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])])->error());
        // L'auteur met sa proposition à jour : le contenu est relu sur le serveur.
        $r = $this->client->patch('/catalog/proposals/' . $p['id'], ['rowVersion' => 1]);
        self::assertSame('Pâtée maison (recette 2)', $r->json()['proposal']['content']['rows']['FOOD'][0]['nameDef']);
        self::assertSame(422, $this->client->patch('/catalog/proposals/' . $p['id'], ['rowVersion' => 2, 'content' => $r->json()['proposal']['content']])->status());
        self::assertSame(200, $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])])->status());
    }

    public function testFicheVersionneeCiteeNeSeModifiePlusEnPlace(): void
    {
        $ws = $this->personnel($this->veto);
        [$aliment, $valeurs] = $this->alimentPersonnel($ws);

        // Jamais citée : modifiable en place.
        $r = $this->sync($ws, [['table' => 'NUTRIENT_VALUES', 'row' => ['value' => 9.0] + $valeurs[0], 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status']);

        // Citée par une ration (de cet espace) : plus de mise à jour en place.
        $citation = $this->rationCitant($ws, $aliment['uuid'], null);
        $r = $this->sync($ws, [
            ['table' => 'FOOD', 'row' => ['nameDef' => 'Modifié'] + $aliment, 'baseRowVersion' => 1],
            ['table' => 'NUTRIENT_VALUES', 'row' => ['value' => 8.0] + $valeurs[0], 'baseRowVersion' => 2],
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'CA', 'value' => 1.0])),
            ['table' => 'NUTRIENT_VALUES', 'row' => $valeurs[1], 'baseRowVersion' => 1, 'deleted' => true],
        ]);
        self::assertSame(['rejected', 'rejected', 'rejected', 'rejected'], array_column($r['results'], 'status'));
        self::assertSame(['versioned_row_in_use'], array_values(array_unique(array_column(array_column($r['results'], 'error'), 'code'))));
        self::assertSame('Pâtée maison', $this->db()->fetchValue('SELECT nameDef FROM FOOD'));

        // Une fiche créée dans le même envoi que la ration qui la cite reste écrite en entier.
        $nouvel = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Nouvelle pâtée', 'brand' => 'Maison', 'version' => 1]);
        $animal = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Félix', 'sexId' => 1, 'specieId' => 'CHAT']);
        $consultation = $this->ligne('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal['uuid'], 'date' => '2026-12-13', 'weight' => 4.0]);
        $rationNeuve = $this->ligne('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $consultation['uuid'], 'name' => 'R', 'coef' => 1.0]);
        $r = $this->sync($ws, [
            $this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation), $this->creation('RATIONS', $rationNeuve),
            $this->creation('ALIMENTS', $this->ligne('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $nouvel['uuid'], 'refRation' => $rationNeuve['uuid'], 'quantity' => 50.0])),
            $this->creation('FOOD', $nouvel),
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $nouvel['uuid'], 'nutrientLabel' => 'PROT', 'value' => 8.0])),
        ]);
        self::assertSame(['applied'], array_values(array_unique(array_column($r['results'], 'status'))), json_encode($r, JSON_THROW_ON_ERROR));

        // Quand plus rien ne la cite (ligne de ration supprimée dans le même envoi), la fiche
        // redevient modifiable et supprimable.
        $r = $this->sync($ws, [
            ['table' => 'ALIMENTS', 'row' => $citation['row'], 'baseRowVersion' => 1, 'deleted' => true],
            ['table' => 'NUTRIENT_VALUES', 'row' => $valeurs[1], 'baseRowVersion' => 1, 'deleted' => true],
            ['table' => 'NUTRIENT_VALUES', 'row' => ['value' => 9.0] + $valeurs[0], 'baseRowVersion' => 2, 'deleted' => true],
            ['table' => 'FOOD', 'row' => $aliment, 'baseRowVersion' => 1, 'deleted' => true],
        ]);
        self::assertSame(['applied', 'applied', 'applied', 'applied'], array_column($r['results'], 'status'), json_encode($r, JSON_THROW_ON_ERROR));

        // Référentiel personnel cité par une consultation (liste des référentiels de maladie).
        $ref = $this->ligne('REFERENCE_EV', ['uuid' => Uuid::v4(), 'nom' => 'Rénal', 'espece' => 'CHAT', 'maladie' => true]);
        $this->sync($ws, [$this->creation('REFERENCE_EV', $ref)]);
        $this->sync($ws, [$this->creation('CONSULTATIONS', $this->ligne('CONSULTATIONS', [
            'uuid' => Uuid::v4(), 'idAnim' => $animal['uuid'], 'date' => '2026-12-14', 'weight' => 4.0, 'referencesMaladiesJson' => 'autre,' . $ref['uuid'],
        ]))]);
        $r = $this->sync($ws, [['table' => 'REFERENCE_EV', 'row' => ['nom' => 'Rénal (IRIS 2)'] + $ref, 'baseRowVersion' => 1]]);
        self::assertSame('versioned_row_in_use', $r['results'][0]['error']['code']);
    }

    public function testNouvelleVersionDUneFichePersonnelle(): void
    {
        $responsable = $this->createUser('resp@example.org');
        $lecteur = $this->createUser('lecteur@example.org');
        $ws = (string) $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique')['id'];
        $this->app->workspaces()->addMember($ws, $lecteur->id, Role::LECTURE);
        $this->app->workspaces()->addMember($ws, $this->veto->id, Role::VETERINAIRE);
        [$aliment, $valeurs] = $this->alimentPersonnel($ws);
        $ration = $this->rationCitant($ws, $aliment['uuid'], null);
        $revision = $this->app->revisions()->current($ws);

        $fiche = ['table' => 'FOOD', 'rowId' => $aliment['uuid'], 'rows' => [
            'FOOD' => [['nameDef' => 'Pâtée maison (2026)'] + $aliment],
            'NUTRIENT_VALUES' => [['value' => 10.0] + $valeurs[0], $valeurs[1]],
        ]];
        $chemin = "/workspaces/$ws/catalog/FOOD/{$aliment['uuid']}/new-version";
        self::assertSame(403, $this->client()->actingAs($lecteur)->post($chemin, ['content' => $fiche])->status());
        self::assertSame(404, $this->client()->actingAs($this->createUser('x@example.org'))->post($chemin, ['content' => $fiche])->status());
        self::assertSame(422, $this->client->post("/workspaces/$ws/catalog/ANIMALS/{$aliment['uuid']}/new-version", ['content' => $fiche])->status());
        self::assertSame(422, $this->client->post($chemin, ['content' => ['rowId' => 'autre'] + $fiche])->status());
        $inconnu = ['table' => 'FOOD', 'rowId' => 'inconnu', 'rows' => ['FOOD' => [['uuid' => 'inconnu'] + $aliment]]];
        self::assertSame(404, $this->client->post("/workspaces/$ws/catalog/FOOD/inconnu/new-version", ['content' => $inconnu])->status());

        $r = $this->client->post($chemin, ['content' => $fiche]);
        self::assertSame(201, $r->status(), $r->body());
        $nouvel = (string) $r->json()['id'];
        self::assertSame(['id' => $nouvel, 'replaces' => $aliment['uuid'], 'version' => 2, 'revision' => $revision + 1], $r->json());

        // Une révision de l'espace : nouvelles lignes et ancienne fiche dépréciée.
        $pull = $this->client->get("/workspaces/$ws/sync?since=$revision")->json();
        self::assertSame(['FOOD', 'FOOD', 'NUTRIENT_VALUES', 'NUTRIENT_VALUES'], array_column($pull['changes'], 'table'));
        $parId = [];
        foreach ($pull['changes'] as $change) {
            if ($change['table'] === 'FOOD') {
                $parId[$change['row']['uuid']] = $change;
            }
        }
        self::assertSame(1, $parId[$aliment['uuid']]['row']['deprecated'], 'colonne Room deprecated de FOOD');
        self::assertSame(['version' => 1, 'deprecated' => true, 'remplacePar' => $nouvel], $parId[$aliment['uuid']]['server']);
        self::assertSame(2, $parId[$nouvel]['row']['version']);
        self::assertSame('Pâtée maison (2026)', $parId[$nouvel]['row']['nameDef']);
        self::assertSame(['version' => 2, 'deprecated' => false, 'remplacePar' => null], $parId[$nouvel]['server']);
        self::assertSame($this->veto->id, $this->db()->fetchValue('SELECT created_by FROM FOOD WHERE uuid = ?', [$nouvel]));
        // L'ancienne ration garde l'ancienne fiche et ses valeurs.
        self::assertSame($aliment['uuid'], $this->db()->fetchValue('SELECT refAlimUnif FROM ALIMENTS WHERE uuid = ?', [$ration['ligne']]));
        self::assertSame(9.5, (float) $this->db()->fetchValue('SELECT value FROM NUTRIENT_VALUES WHERE refAliment = ? AND nutrientLabel = ?', [$aliment['uuid'], 'PROT']));
        self::assertSame('fiche_replaced', $this->client->post($chemin, ['content' => $fiche])->error());

        // Nutriment personnalisé : nouvelle étiquette « _V2 ».
        $nutriment = $this->ligne('CUSTOM_NUTRIENTS', ['label' => 'OMEGA_9', 'displayName' => 'Oméga 9', 'unite' => 'g']);
        $this->sync($ws, [$this->creation('CUSTOM_NUTRIENTS', $nutriment)]);
        $r = $this->client->post("/workspaces/$ws/catalog/CUSTOM_NUTRIENTS/OMEGA_9/new-version", ['content' => [
            'table' => 'CUSTOM_NUTRIENTS', 'rowId' => 'OMEGA_9', 'rows' => ['CUSTOM_NUTRIENTS' => [['unite' => 'mg'] + $nutriment]],
        ]]);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame('OMEGA_9_V2', $r->json()['id']);
        self::assertSame('mg', $this->db()->fetchValue('SELECT unite FROM CUSTOM_NUTRIENTS WHERE label = ?', ['OMEGA_9_V2']));
        self::assertSame(['deprecated' => 1, 'remplacePar' => 'OMEGA_9_V2'], $this->db()->fetchOne('SELECT deprecated, remplacePar FROM CUSTOM_NUTRIENTS WHERE label = ?', ['OMEGA_9']));
    }

    // --- Correctifs : décisions et import ---------------------------------------

    public function testDecisionRefuseeSiLAuteurAModifieLaPropositionDepuisLaRelecture(): void
    {
        $this->publierCatalogue();
        $id = $this->proposer('revision', 'FOOD', self::FOOD_A, $this->ficheAvec(self::FOOD_A, ['Calcium' => 1.5]))->json()['proposal']['id'];
        $relue = $this->adminClient->get("/admin/catalog/proposals/$id/diff")->json()['proposal'];
        self::assertSame(1, $relue['rowVersion']);

        // L'auteur change le contenu entre la relecture et la décision.
        $r = $this->client->patch("/catalog/proposals/$id", ['rowVersion' => 1, 'content' => $this->ficheAvec(self::FOOD_A, ['Calcium' => 15.0])]);
        self::assertSame(200, $r->status(), $r->body());

        self::assertSame(422, $this->adminClient->post("/admin/catalog/proposals/$id/accept", [])->status(), 'rowVersion obligatoire');
        $r = $this->adminClient->post("/admin/catalog/proposals/$id/accept", ['rowVersion' => $relue['rowVersion']]);
        self::assertSame(409, $r->status(), $r->body());
        self::assertSame('row_version_mismatch', $r->error());
        self::assertSame(2, $r->json()['rowVersion']);
        foreach (['refuse', 'request-info'] as $decision) {
            $r = $this->adminClient->post("/admin/catalog/proposals/$id/$decision", ['rowVersion' => 1, 'response' => 'Non']);
            self::assertSame('row_version_mismatch', $r->error(), $decision);
        }
        self::assertSame('pending', $this->db()->fetchValue('SELECT status FROM catalog_proposals WHERE id = ?', [$id]));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_pending_changes'));
        // Après relecture de la nouvelle version : accepté, avec le contenu relu.
        self::assertSame(200, $this->adminClient->post("/admin/catalog/proposals/$id/accept", ['rowVersion' => 2])->status());
    }

    public function testFicheDUnCabinetQuitteParSonAuteurNePassePasDansLaBasePartagee(): void
    {
        $this->publierCatalogue();
        $responsable = $this->createUser('responsable@example.org');
        $cabinet = (string) $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique des Lilas')['id'];
        $this->app->workspaces()->addMember($cabinet, $this->veto->id, Role::VETERINAIRE);
        [$aliment] = $this->alimentPersonnel($cabinet);
        $p = $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $cabinet])->json()['proposal'];
        $p2 = $this->client->post('/catalog/proposals', $this->corps('creation', 'FOOD', $aliment['uuid']) + ['workspaceId' => $cabinet]);
        self::assertSame('proposal_exists', $p2->error());

        // Accepté sans retouche pendant que l'auteur est membre, puis il quitte le cabinet : la
        // publication refuse le transfert (aucune version publiée, la fiche reste au cabinet).
        self::assertSame(200, $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])])->status());
        $this->app->workspaces()->removeMember($cabinet, $this->veto->id);
        $r = $this->adminClient->post('/admin/catalog/publish', ['notes' => 'x']);
        self::assertSame('pending_change_invalid', $r->error());
        self::assertStringContainsString('plus vétérinaire', (string) $r->json()['message']);
        self::assertSame($cabinet, $this->db()->fetchValue('SELECT workspace_id FROM FOOD WHERE uuid = ?', [$aliment['uuid']]));

        // Décision annulée, nouvelle acceptation sans retouche : refusée ; avec retouche : nouvelle fiche.
        $attente = $this->adminClient->get('/admin/catalog/pending')->json()['changes'][0];
        self::assertSame(204, $this->adminClient->delete('/admin/catalog/pending/' . $attente['id'])->status());
        $r = $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])]);
        self::assertSame('author_no_longer_member', $r->error());
        // L'ancien membre ne relit plus le contenu de la fiche du cabinet.
        $vue = $this->client->get('/catalog/proposals/' . $p['id'])->json()['proposal'];
        self::assertNull($vue['content']);
        // Ni par l'export de son compte.
        $exportees = $this->client->get('/account/export')->json()['proposals'];
        self::assertCount(1, $exportees);
        self::assertNull($exportees[0]['content']);
        $retouche = $p['content'];
        $retouche['rows']['FOOD'][0]['nameDef'] = 'Pâtée maison (revue)';
        $r = $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id']), 'content' => $retouche]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('create', $r->json()['pendingChange']['action']);
    }

    public function testNutrimentPersonnelAccepteSansRetoucheEstEnLectureSeule(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        $nutriment = $this->ligne('CUSTOM_NUTRIENTS', ['label' => 'MON_NUT', 'displayName' => 'Mon nutriment', 'unite' => 'mg']);
        self::assertSame('applied', $this->sync($ws, [$this->creation('CUSTOM_NUTRIENTS', $nutriment)])['results'][0]['status']);
        $p = $this->client->post('/catalog/proposals', $this->corps('creation', 'CUSTOM_NUTRIENTS', 'MON_NUT') + ['workspaceId' => $ws])->json()['proposal'];
        $r = $this->adminClient->post('/admin/catalog/proposals/' . $p['id'] . '/accept', ['rowVersion' => $this->versionDe($p['id'])]);
        self::assertSame('accept_personal', $r->json()['pendingChange']['action'], $r->body());
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Nutriment'])->status());

        // Clé à portée : la ligne a quitté la portée de l'espace ; l'auteur reçoit read_only.
        foreach ([2, null] as $base) {
            $r = $this->sync($ws, [['table' => 'CUSTOM_NUTRIENTS', 'row' => ['displayName' => 'Modifié'] + $nutriment, 'baseRowVersion' => $base]]);
            self::assertSame(['read_only', 'shared_row'], [$r['results'][0]['status'], $r['results'][0]['error']['code']], json_encode($r, JSON_THROW_ON_ERROR));
        }
    }

    public function testEtiquetteDeNutrimentChoisieSansConsulterLesAutresBases(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        $autre = $this->createUser('autre@example.org');
        $wsAutre = $this->personnel($autre);
        $nutriment = fn (string $label): array => $this->ligne('CUSTOM_NUTRIENTS', ['label' => $label, 'displayName' => $label, 'unite' => 'mg']);
        $r = $this->client()->actingAs($autre)->post("/workspaces/$wsAutre/sync", ['changes' => [$this->creation('CUSTOM_NUTRIENTS', $nutriment('OMEGA_ZZ_V2'))]]);
        self::assertSame('applied', $r->json()['results'][0]['status']);
        $this->sync($ws, [$this->creation('CUSTOM_NUTRIENTS', $nutriment('OMEGA_ZZ'))]);
        $fiche = $this->app->fiches()->read('CUSTOM_NUTRIENTS', 'OMEGA_ZZ', $ws)['fiche'];
        $r = $this->client->post("/workspaces/$ws/catalog/CUSTOM_NUTRIENTS/OMEGA_ZZ/new-version", ['content' => $fiche]);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame('OMEGA_ZZ_V2', $r->json()['id'], 'la base de l\'autre espace n\'influe pas sur la réponse');
        // Sa propre base, elle, compte : V3 pour la suivante.
        $fiche = $this->app->fiches()->read('CUSTOM_NUTRIENTS', 'OMEGA_ZZ_V2', $ws)['fiche'];
        self::assertSame('OMEGA_ZZ_V3', $this->client->post("/workspaces/$ws/catalog/CUSTOM_NUTRIENTS/OMEGA_ZZ_V2/new-version", ['content' => $fiche])->json()['id']);
        // Proposition de création : l'étiquette d'un autre espace ne compte pas non plus.
        $creation = ['table' => 'CUSTOM_NUTRIENTS', 'rowId' => 'OMEGA_ZZ_V2', 'rows' => ['CUSTOM_NUTRIENTS' => [$nutriment('OMEGA_ZZ_V2')]]];
        $id = $this->proposer('creation', 'CUSTOM_NUTRIENTS', null, $creation)->json()['proposal']['id'];
        $r = $this->adminClient->post("/admin/catalog/proposals/$id/accept", ['rowVersion' => $this->versionDe($id)]);
        self::assertSame('OMEGA_ZZ_V2', $r->json()['proposal']['resultId'], $r->body());
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Nutriment'])->status());
    }

    public function testImportApresPublicationRespecteLesDecisions(): void
    {
        $this->publierCatalogue();
        $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_B . '/deprecate', ['reason' => 'Retiré du marché']);
        $this->adminClient->post('/admin/catalog/fiches/REFERENCE_EV/' . self::REF . '/deprecate');
        $biblio = ['table' => 'BIBLIO_REFS', 'rowId' => 'x', 'rows' => ['BIBLIO_REFS' => [$this->ligne('BIBLIO_REFS', ['uuid' => 'x', 'firstAuthor' => 'Durand', 'year' => 2026])]]];
        $nouvelle = (string) $this->adminClient->post('/admin/catalog/fiches', ['table' => 'BIBLIO_REFS', 'content' => $biblio])->json()['pendingChange']['newId'];
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Retraits'])->status());

        // Nouveau fichier de l'application : il contient toujours les fiches retirées (actives)
        // et ignore la fiche créée par l'administrateur ; une valeur d'un autre aliment change.
        $fichier = $this->nouveauFichier(static function (array $tables): array {
            $tables['NUTRIENT_VALUES'][2]['value'] = 0.75; // aliment-b, retiré : non cité, modifiable
            return $tables;
        });
        $r = $this->app->catalogImporter()->import($fichier);
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $r['status']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deprecated FROM FOOD WHERE uuid = ?', [self::FOOD_B]), 'retrait gardé (colonne Room)');
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deprecated FROM REFERENCE_EV WHERE uuid = ?', [self::REF]), 'retrait gardé (colonne serveur)');
        self::assertSame(1, $r['tables']['FOOD']['keptRetired']);
        self::assertSame(1, $r['tables']['REFERENCE_EV']['keptRetired']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deprecated FROM BIBLIO_REFS WHERE uuid = ?', [$nouvelle]), 'fiche publiée gardée');
        self::assertSame(1, $r['tables']['BIBLIO_REFS']['keptPublished']);
        self::assertSame(0, $r['tables']['BIBLIO_REFS']['deprecated']);
    }

    public function testImportNeModifiePasEnPlaceUneFicheCiteeOuRemplacee(): void
    {
        $this->publierCatalogue();
        $ws = $this->personnel($this->veto);
        $this->rationCitant($ws, self::FOOD_A, null);
        $r = $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_A . '/new-version', ['content' => $this->ficheAvec(self::FOOD_A, ['Calcium' => 2.0])]);
        $nouvelle = (string) $r->json()['pendingChange']['newId'];
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'Calcium'])->status());
        $avant = $this->app->fiches()->read('FOOD', self::FOOD_A, '')['fiche'];

        // Le fichier change une valeur de l'ancienne fiche (citée et remplacée) : refusé, rien n'est écrit.
        $fichier = $this->nouveauFichier(static function (array $tables): array {
            $tables['NUTRIENT_VALUES'][0]['value'] = 9.99; // aliment-a, Calcium
            return $tables;
        });
        try {
            $this->app->catalogImporter()->import($fichier);
            self::fail('import accepté');
        } catch (\VetNutri\Catalog\CatalogImportException $e) {
            self::assertStringContainsString('FOOD aliment-a (remplacée)', $e->getMessage());
            self::assertStringContainsString('--allow-in-place-update', $e->getMessage());
        }
        self::assertSame($avant, $this->app->fiches()->read('FOOD', self::FOOD_A, '')['fiche']);
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT MAX(version) FROM catalog_versions'));

        // Une valeur enfant ajoutée ou retirée compte aussi ; fiche seulement citée : « citée ».
        $fichier = $this->nouveauFichier(static function (array $tables): array {
            $tables['NUTRIENT_VALUES'][] = ['refAliment' => 'aliment-b', 'nutrientLabel' => 'Sodium', 'value' => 0.1] + $tables['NUTRIENT_VALUES'][2];
            return $tables;
        });
        $this->rationCitant($ws, self::FOOD_B, null);
        try {
            $this->app->catalogImporter()->import($fichier);
            self::fail('import accepté');
        } catch (\VetNutri\Catalog\CatalogImportException $e) {
            self::assertStringContainsString('FOOD aliment-b (citée)', $e->getMessage());
        }

        // Option explicite : accepté ; la version publiée absente du fichier reste vivante.
        $r = $this->app->catalogImporter()->import($fichier, null, false, true);
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $r['status']);
        self::assertSame(1, $r['tables']['FOOD']['inPlace']);
        self::assertSame(['deprecated' => 0, 'remplacePar' => null], $this->db()->fetchOne('SELECT deprecated, remplacePar FROM FOOD WHERE uuid = ?', [$nouvelle]));
        self::assertSame(['deprecated' => 1, 'remplacePar' => $nouvelle], $this->db()->fetchOne('SELECT deprecated, remplacePar FROM FOOD WHERE uuid = ?', [self::FOOD_A]));
    }

    public function testPublicationSupprimeLesTemporairesAbandonnes(): void
    {
        $this->publierCatalogue();
        $dossier = $this->dossier . '/instantanes';
        $ancien = $dossier . '/.catalog-7.json.gz.0a1b2c.tmp';
        $recent = $dossier . '/.catalog-8.json.gz.3d4e5f.tmp';
        $autre = $dossier . '/.catalog-notes.tmp';
        foreach ([$ancien, $recent, $autre] as $f) {
            file_put_contents($f, 'x');
        }
        touch($ancien, time() - 7200);
        touch($autre, time() - 7200);
        $this->adminClient->post('/admin/catalog/fiches/FOOD/' . self::FOOD_B . '/deprecate');
        self::assertSame(201, $this->adminClient->post('/admin/catalog/publish', ['notes' => 'x'])->status());
        self::assertFileDoesNotExist($ancien);
        self::assertFileExists($recent, 'peut-être en cours d\'écriture');
        self::assertFileExists($autre, 'nom non produit par l\'écriture d\'un instantané');
    }

    // --- Outils -----------------------------------------------------------------

    private string $fichierCatalogue = '';

    /** rowVersion actuelle d'une proposition (relue par l'administrateur avant sa décision). */
    private function versionDe(string $id): int
    {
        return (int) $this->db()->fetchValue('SELECT row_version FROM catalog_proposals WHERE id = ?', [$id]);
    }

    /**
     * Nouveau fichier du catalogue : celui de publierCatalogue() modifié par
     * $modifier (tables Room), sourceVersion changée (nouvelle empreinte).
     *
     * @param callable(array<string, list<array<string, mixed>>>): array<string, list<array<string, mixed>>> $modifier
     */
    private function nouveauFichier(callable $modifier): string
    {
        $contenu = json_decode((string) file_get_contents($this->fichierCatalogue), true, 512, JSON_THROW_ON_ERROR);
        $contenu['tables'] = $modifier($contenu['tables']);
        $contenu['sourceVersion'] = '3.3.20';
        $fichier = $this->dossier . '/lignes-' . bin2hex(random_bytes(3)) . '.json';
        file_put_contents($fichier, json_encode($contenu, JSON_UNESCAPED_UNICODE | JSON_PRESERVE_ZERO_FRACTION | JSON_THROW_ON_ERROR));
        return $fichier;
    }

    /** Publie la version 1 de la base partagée par l'import (comme bin/import-catalog.php). */
    private function publierCatalogue(): void
    {
        $ligne = $this->ligne(...);
        $tables = array_fill_keys(DataSchema::CATALOG_TABLES, []);
        $tables['FOOD'] = [
            $ligne('FOOD', ['uuid' => self::FOOD_A, 'nameDef' => 'Aliment A', 'brand' => 'Marque', 'version' => 1, 'DataB' => '1']),
            $ligne('FOOD', ['uuid' => self::FOOD_B, 'nameDef' => 'Aliment B', 'brand' => 'Marque', 'version' => 1, 'DataB' => '1']),
        ];
        $tables['NUTRIENT_VALUES'] = [
            $ligne('NUTRIENT_VALUES', ['refAliment' => self::FOOD_A, 'nutrientLabel' => 'Calcium', 'value' => 1.25]),
            $ligne('NUTRIENT_VALUES', ['refAliment' => self::FOOD_A, 'nutrientLabel' => 'Phosphore', 'value' => 0.9]),
            $ligne('NUTRIENT_VALUES', ['refAliment' => self::FOOD_B, 'nutrientLabel' => 'Calcium', 'value' => 0.5]),
        ];
        $tables['ESPECES_ALIMENTS'] = [$ligne('ESPECES_ALIMENTS', ['refAliment' => self::FOOD_A, 'espece' => 'CHIEN'])];
        $tables['ALIMENT_BIBLIO_REFS'] = [['alimentUuid' => self::FOOD_A, 'biblioRefUuid' => 'biblio-1']];
        $tables['BIBLIO_REFS'] = [$ligne('BIBLIO_REFS', ['uuid' => 'biblio-1', 'firstAuthor' => 'Dupont', 'year' => 2020])];
        $tables['EQUATIONS'] = [$ligne('EQUATIONS', ['uuid' => 'eq-1', 'name' => 'BEE chien', 'bibRef' => 'biblio-1'])];
        $tables['REFERENCE_EV'] = [$ligne('REFERENCE_EV', ['uuid' => self::REF, 'nom' => 'Chien adulte', 'espece' => 'CHIEN'])];
        $tables['REFERENCE_EV_EQUATIONS'] = [$ligne('REFERENCE_EV_EQUATIONS', ['referenceEvId' => self::REF, 'equationId' => 'eq-1', 'equationType' => 'BEE'])];
        $tables['REFERENCE_EV_COEFFICIENTS'] = [$ligne('REFERENCE_EV_COEFFICIENTS', ['uuid' => 'coef-1', 'referenceEvId' => self::REF, 'groupType' => 'K1', 'coef' => 1.2])];
        $tables['REFERENCE_EV_NUTRIENTS'] = [$ligne('REFERENCE_EV_NUTRIENTS', ['uuid' => 'besoin-1', 'referenceEvId' => self::REF, 'nutrientCode' => 'CA', 'quantite' => 1.5, 'biblioRefId' => 'biblio-1'])];
        $tables['CUSTOM_NUTRIENTS'] = [$ligne('CUSTOM_NUTRIENTS', ['label' => 'OMEGA_3', 'displayName' => 'Oméga 3', 'unite' => 'g'])];
        $this->fichierCatalogue = $this->dossier . '/lignes.json';
        file_put_contents($this->fichierCatalogue, json_encode(
            ['format' => CatalogImporter::FORMAT, 'roomVersion' => DataSchema::ROOM_VERSION, 'sourceVersion' => '3.3.19', 'tables' => $tables],
            JSON_UNESCAPED_UNICODE | JSON_PRESERVE_ZERO_FRACTION | JSON_THROW_ON_ERROR
        ));
        $resultat = $this->app->catalogImporter()->import($this->fichierCatalogue);
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $resultat['status']);
    }

    /**
     * Fiche partagée actuelle avec des valeurs nutritionnelles changées,
     * ajoutées ($valeurs) ou retirées ($retirees), et des colonnes de FOOD.
     *
     * @param array<string, float> $valeurs
     * @param list<string> $retirees
     * @param array<string, mixed> $colonnes
     * @return array<string, mixed>
     */
    private function ficheAvec(string $id, array $valeurs, array $retirees = [], array $colonnes = []): array
    {
        $fiche = $this->app->fiches()->read('FOOD', $id, '')['fiche'];
        $fiche['rows']['FOOD'][0] = $colonnes + $fiche['rows']['FOOD'][0];
        $lignes = [];
        foreach ($fiche['rows']['NUTRIENT_VALUES'] as $l) {
            if (!in_array($l['nutrientLabel'], $retirees, true)) {
                $lignes[$l['nutrientLabel']] = $l;
            }
        }
        foreach ($valeurs as $label => $v) {
            $lignes[$label] = ['refAliment' => $id, 'nutrientLabel' => $label, 'value' => $v];
        }
        $fiche['rows']['NUTRIENT_VALUES'] = array_values($lignes);
        return $fiche;
    }

    /**
     * @param array<string, mixed>|null $contenu
     * @param array<string, mixed> $autres
     */
    private function proposer(string $kind, string $table, ?string $cible, ?array $contenu, array $autres = []): TestResponse
    {
        $corps = $this->corps($kind, $table, $cible, $contenu);
        return $this->client->post('/catalog/proposals', $autres + $corps);
    }

    /**
     * @param array<string, mixed>|null $contenu
     * @return array<string, mixed>
     */
    private function corps(string $kind, string $table, ?string $cible, ?array $contenu = null): array
    {
        $corps = ['kind' => $kind, 'targetTable' => $table, 'justification' => 'Calcium corrigé (étiquette 2026)'];
        if ($cible !== null) {
            $corps['targetId'] = $cible;
        }
        if ($contenu !== null) {
            $corps['content'] = $contenu;
        }
        return $corps;
    }

    private function personnel(User $user): string
    {
        return (string) $this->app->workspaces()->personalWorkspaceId($user->id);
    }

    /**
     * Aliment personnel avec deux valeurs nutritionnelles, créé par la synchronisation.
     *
     * @return array{0: array<string, mixed>, 1: list<array<string, mixed>>}
     */
    private function alimentPersonnel(string $ws): array
    {
        $aliment = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Pâtée maison', 'brand' => 'Maison', 'version' => 1]);
        $valeurs = [
            $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'PROT', 'value' => 9.5]),
            $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'FAT', 'value' => 6.0]),
        ];
        $r = $this->sync($ws, [$this->creation('FOOD', $aliment), $this->creation('NUTRIENT_VALUES', $valeurs[0]), $this->creation('NUTRIENT_VALUES', $valeurs[1])]);
        self::assertSame(['applied', 'applied', 'applied'], array_column($r['results'], 'status'), json_encode($r, JSON_THROW_ON_ERROR));
        usort($valeurs, static fn (array $a, array $b): int => strcmp((string) $a['nutrientLabel'], (string) $b['nutrientLabel']));
        return [$aliment, $valeurs];
    }

    /**
     * Animal, consultation (référentiel $referentiel) et ration qui cite l'aliment.
     *
     * @return array{ration: string, ligne: string, row: array<string, mixed>}
     */
    private function rationCitant(string $ws, string $aliment, ?string $referentiel): array
    {
        $animal = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Rex', 'sexId' => 1, 'specieId' => 'CHIEN']);
        $consultation = $this->ligne('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal['uuid'], 'date' => '2026-12-13', 'weight' => 12.0, 'referenceGeneraleId' => $referentiel]);
        $ration = $this->ligne('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $consultation['uuid'], 'name' => 'Ration', 'coef' => 1.0]);
        $ligne = $this->ligne('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $aliment, 'refRation' => $ration['uuid'], 'quantity' => 150.0]);
        $r = $this->sync($ws, [
            $this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation),
            $this->creation('RATIONS', $ration), $this->creation('ALIMENTS', $ligne),
        ]);
        self::assertSame(['applied'], array_values(array_unique(array_column($r['results'], 'status'))), json_encode($r, JSON_THROW_ON_ERROR));
        return ['ration' => $ration['uuid'], 'ligne' => $ligne['uuid'], 'row' => $ligne];
    }

    /**
     * @param list<array<string, mixed>> $changes
     * @return array<string, mixed>
     */
    private function sync(string $ws, array $changes): array
    {
        $r = $this->client->post("/workspaces/$ws/sync", ['changes' => $changes]);
        self::assertSame(200, $r->status(), $r->body());
        return $r->json();
    }

    /**
     * @param array<string, mixed> $ligne
     * @return array<string, mixed>
     */
    private function creation(string $table, array $ligne): array
    {
        return ['table' => $table, 'row' => $ligne, 'baseRowVersion' => null];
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
}
