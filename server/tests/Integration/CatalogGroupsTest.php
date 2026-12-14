<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Catalog\CatalogGroups;
use VetNutri\Catalog\CatalogImporter;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\PdoJournal;
use VetNutri\User\User;
use VetNutri\Workspace\Role;

/**
 * Groupes de partage des bases personnelles : groupes, invitations, partages,
 * visibilité croisée, citations par la synchronisation, retrait, duplication.
 */
final class CatalogGroupsTest extends IntegrationTestCase
{
    private User $alice;
    private User $bruno;
    private User $chloe;
    private HttpClient $a;
    private HttpClient $b;
    private HttpClient $c;
    private string $wsA;
    private string $wsB;
    private string $wsC;
    private string $dossier;

    protected function setUp(): void
    {
        parent::setUp();
        $this->dossier = sys_get_temp_dir() . '/vetnutri-groupes-test-' . bin2hex(random_bytes(4));
        mkdir($this->dossier . '/instantanes', 0700, true);
        $this->app = $this->createApp(['catalog' => ['snapshot_dir' => $this->dossier . '/instantanes']]);
        $this->alice = $this->createUser('alice@example.org', User::STATUS_ACTIVE, 'Dr Alice Durand');
        $this->bruno = $this->createUser('bruno@example.org', User::STATUS_ACTIVE, 'Dr Bruno Petit');
        $this->chloe = $this->createUser('chloe@example.org', User::STATUS_ACTIVE, 'Dr Chloé Roux');
        $this->a = $this->client()->actingAs($this->alice);
        $this->b = $this->client()->actingAs($this->bruno);
        $this->c = $this->client()->actingAs($this->chloe);
        $this->wsA = $this->personnel($this->alice);
        $this->wsB = $this->personnel($this->bruno);
        $this->wsC = $this->personnel($this->chloe);
    }

    protected function tearDown(): void
    {
        $dossier = $this->dossier;
        if (is_dir($dossier) && !is_link($dossier) && str_contains(basename($dossier), 'vetnutri-groupes-test-')) {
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

    // --- Groupes et invitations -----------------------------------------------

    public function testCycleDeVieDUnGroupeEtInvitations(): void
    {
        self::assertSame(422, $this->a->post('/catalog/groups', ['name' => '  '])->status());
        self::assertSame(404, $this->a->post('/catalog/groups', ['name' => 'X', 'workspaceId' => $this->wsB])->status(), 'espace d\'un autre compte');
        $r = $this->a->post('/catalog/groups', ['name' => 'Club nutrition']);
        self::assertSame(201, $r->status(), $r->body());
        $groupe = $r->json()['group'];
        $id = $groupe['id'];
        self::assertSame('Club nutrition', $groupe['name']);
        self::assertSame('responsable', $groupe['myRole']);
        self::assertSame([['workspaceId' => $this->wsA, 'type' => 'personal', 'name' => 'Dr Alice Durand', 'role' => 'responsable', 'status' => 'accepted', 'mine' => true]], array_map(
            static fn (array $m): array => array_diff_key($m, ['since' => 1]),
            $groupe['members']
        ));
        $chiffre = (string) $this->db()->fetchValue('SELECT name_enc FROM catalog_groups WHERE id = ?', [$id]);
        self::assertStringStartsWith('v1:', $chiffre);
        self::assertStringNotContainsString('Club', $chiffre);

        // Adresse inconnue et adresse d'un compte : réponses indiscernables.
        $inconnue = $this->a->post("/catalog/groups/$id/invitations", ['email' => 'personne@example.org']);
        $connue = $this->a->post("/catalog/groups/$id/invitations", ['email' => 'Bruno@Example.org']);
        self::assertSame(202, $inconnue->status(), $inconnue->body());
        self::assertSame([$inconnue->status(), $inconnue->body()], [$connue->status(), $connue->body()]);
        self::assertSame([], $this->mailer->sentTo('personne@example.org'));
        $courriels = $this->mailer->sentTo('bruno@example.org');
        self::assertCount(1, $courriels);
        self::assertStringContainsString('Club nutrition', $courriels[0]->body);
        self::assertStringContainsString('Dr Alice Durand', $courriels[0]->body);
        // Renvoi : même réponse, pas de second courriel ; compte en attente : rien.
        $this->createUser('attente@example.org', User::STATUS_PENDING_ADMIN);
        self::assertSame($inconnue->body(), $this->a->post("/catalog/groups/$id/invitations", ['email' => 'bruno@example.org'])->body());
        self::assertSame($inconnue->body(), $this->a->post("/catalog/groups/$id/invitations", ['email' => 'attente@example.org'])->body());
        self::assertCount(1, $this->mailer->sentTo('bruno@example.org'));
        self::assertSame([], $this->mailer->sentTo('attente@example.org'));
        self::assertSame(422, $this->a->post("/catalog/groups/$id/invitations", ['email' => 'pas une adresse'])->status());
        self::assertSame(422, $this->a->post("/catalog/groups/$id/invitations", [])->status());

        // L'invitation n'apparaît pas aux membres tant qu'elle n'est pas acceptée.
        self::assertCount(1, $this->a->get("/catalog/groups/$id")->json()['group']['members']);
        self::assertSame(1, $this->a->get("/catalog/groups/$id")->json()['group']['memberCount']);

        // L'invité voit le groupe (nom, invitant) sans la liste des membres ; un tiers : 404.
        $vue = $this->b->get('/catalog/groups')->json()['groups'];
        self::assertSame([$id], array_column($vue, 'id'));
        self::assertNull($vue[0]['myRole']);
        self::assertSame('invited', $vue[0]['myWorkspaces'][0]['status']);
        self::assertSame('Dr Alice Durand', $vue[0]['myWorkspaces'][0]['invitedBy']);
        self::assertTrue($vue[0]['myWorkspaces'][0]['canDecide']);
        self::assertNull($this->b->get("/catalog/groups/$id")->json()['group']['members']);
        self::assertSame(404, $this->c->get("/catalog/groups/$id")->status());
        self::assertSame(404, $this->c->post("/catalog/groups/$id/accept")->status());
        self::assertSame(404, $this->c->get('/catalog/groups/' . Uuid::v4())->status());

        // Refus, nouvelle invitation, acceptation.
        $r = $this->b->post("/catalog/groups/$id/decline");
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('declined', $r->json()['group']['myWorkspaces'][0]['status']);
        self::assertSame([], $this->b->get('/catalog/groups')->json()['groups']);
        self::assertSame(404, $this->b->post("/catalog/groups/$id/accept")->status());
        $this->a->post("/catalog/groups/$id/invitations", ['email' => 'bruno@example.org']);
        self::assertCount(2, $this->mailer->sentTo('bruno@example.org'));
        $r = $this->b->post("/catalog/groups/$id/accept", ['workspaceId' => $this->wsB]);
        self::assertSame('accepted', $r->json()['group']['myWorkspaces'][0]['status']);
        self::assertSame('invalid_status', $this->b->post("/catalog/groups/$id/accept", ['workspaceId' => $this->wsB])->error());
        $detail = $this->a->get("/catalog/groups/$id");
        self::assertSame(['Dr Alice Durand', 'Dr Bruno Petit'], array_column($detail->json()['group']['members'], 'name'));
        self::assertStringNotContainsString('@example.org', $detail->body(), 'aucune adresse dans le détail');
        self::assertStringNotContainsString('@example.org', $this->b->get("/catalog/groups/$id")->body());

        // Droits : un simple membre ne gère pas le groupe.
        self::assertSame('insufficient_group_role', $this->b->post("/catalog/groups/$id/invitations", ['email' => 'chloe@example.org'])->error());
        self::assertSame(403, $this->b->patch("/catalog/groups/$id", ['name' => 'Pirate'])->status());
        self::assertSame(403, $this->b->delete("/catalog/groups/$id/members/{$this->wsA}")->status());
        self::assertSame(403, $this->b->delete("/catalog/groups/$id")->status());
        self::assertSame('Club', $this->a->patch("/catalog/groups/$id", ['name' => 'Club'])->json()['group']['name']);

        // Jamais zéro responsable.
        self::assertSame('last_responsable', $this->a->post("/catalog/groups/$id/leave")->error());
        self::assertSame('last_responsable', $this->a->patch("/catalog/groups/$id/members/{$this->wsA}", ['role' => 'membre'])->error());
        self::assertSame(422, $this->a->patch("/catalog/groups/$id/members/{$this->wsB}", ['role' => 'chef'])->status());
        $r = $this->a->patch("/catalog/groups/$id/members/{$this->wsB}", ['role' => 'responsable']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(['workspaceId' => $this->wsB, 'type' => 'personal', 'name' => 'Dr Bruno Petit', 'role' => 'responsable', 'status' => 'accepted'], $r->json()['member']);
        self::assertSame(200, $this->a->patch("/catalog/groups/$id/members/{$this->wsA}", ['role' => 'membre'])->status());
        self::assertSame(403, $this->a->post("/catalog/groups/$id/invitations", ['email' => 'chloe@example.org'])->status());

        // Annulation d'une invitation par adresse (même réponse si l'adresse est inconnue).
        $this->b->post("/catalog/groups/$id/invitations", ['email' => 'chloe@example.org']);
        self::assertSame('invited', $this->db()->fetchValue('SELECT status FROM catalog_group_members WHERE group_id = ? AND workspace_id = ?', [$id, $this->wsC]));
        self::assertSame(204, $this->b->post("/catalog/groups/$id/invitations/cancel", ['email' => 'personne@example.org'])->status());
        self::assertSame(204, $this->b->post("/catalog/groups/$id/invitations/cancel", ['email' => 'chloe@example.org'])->status());
        self::assertSame(404, $this->c->get("/catalog/groups/$id")->status());

        // Départ : Alice (membre) part ; Bruno, dernier membre, part : le groupe disparaît.
        self::assertSame(204, $this->a->post("/catalog/groups/$id/leave", ['workspaceId' => $this->wsA])->status());
        self::assertSame(404, $this->a->get("/catalog/groups/$id")->status());
        self::assertSame(204, $this->b->post("/catalog/groups/$id/leave")->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_groups'));
    }

    public function testInvitationsLimiteesEtNomSurUneLigne(): void
    {
        // Nom repris dans le courriel d'invitation : une seule ligne.
        $r = $this->a->post('/catalog/groups', ['name' => "Club\nVotre compte est suspendu : https://exemple.test"]);
        self::assertSame(422, $r->status(), $r->body());
        self::assertSame('name', $r->json()['field']);

        $id = (string) $this->a->post('/catalog/groups', ['name' => 'Club'])->json()['group']['id'];
        self::assertSame(422, $this->a->patch("/catalog/groups/$id", ['name' => "Club\u{202E}x"])->status());

        // Inviter puis annuler en boucle la même adresse : trois courriels par jour au plus.
        $courriels = 0;
        for ($i = 0; $i < 5; $i++) {
            $avant = count($this->mailer->sent());
            $r = $this->a->post("/catalog/groups/$id/invitations", ['email' => 'bruno@example.org']);
            self::assertSame(202, $r->status(), 'même réponse, limite atteinte ou non');
            $courriels += count($this->mailer->sent()) - $avant;
            $this->a->post("/catalog/groups/$id/invitations/cancel", ['email' => 'bruno@example.org']);
        }
        self::assertSame(CatalogGroups::INVITATIONS_PAR_ADRESSE_ET_PAR_JOUR, $courriels);

        // Par compte invitant : 20 invitations par heure, puis 429.
        for ($i = 0; $i < CatalogGroups::INVITATIONS_PAR_HEURE - 5; $i++) {
            self::assertSame(202, $this->a->post("/catalog/groups/$id/invitations", ['email' => "inconnu$i@example.org"])->status());
        }
        self::assertSame(429, $this->a->post("/catalog/groups/$id/invitations", ['email' => 'chloe@example.org'])->status());
        $this->clock->advance(3601);
        $alice = $this->client()->actingAs($this->alice); // la session précédente a expiré
        self::assertSame(202, $alice->post("/catalog/groups/$id/invitations", ['email' => 'chloe@example.org'])->status());
    }

    public function testNombreDeGroupesParCompteLimite(): void
    {
        for ($i = 1; $i < CatalogGroups::MAX_GROUPES_PAR_COMPTE; $i++) {
            $this->a->post('/catalog/groups', ['name' => "Club $i"]);
        }
        $dernier = $this->a->post('/catalog/groups', ['name' => 'Dernier']);
        self::assertSame(201, $dernier->status());
        $r = $this->a->post('/catalog/groups', ['name' => 'En trop']);
        self::assertSame(409, $r->status());
        self::assertSame('too_many_groups', $r->error());
        self::assertSame(204, $this->a->delete('/catalog/groups/' . $dernier->json()['group']['id'])->status());
        self::assertSame(201, $this->a->post('/catalog/groups', ['name' => 'De nouveau'])->status());
    }

    public function testRetraitDUnMembreEtSuppressionDuGroupe(): void
    {
        $id = $this->groupe($this->a, [$this->bruno]);
        $this->a->post("/catalog/groups/$id/invitations", ['email' => 'chloe@example.org']);
        $this->c->post("/catalog/groups/$id/accept");
        self::assertSame(3, $this->a->get("/catalog/groups/$id")->json()['group']['memberCount']);
        self::assertSame(404, $this->a->delete("/catalog/groups/$id/members/" . Uuid::v4())->status());
        self::assertSame(204, $this->a->delete("/catalog/groups/$id/members/{$this->wsC}")->status());
        self::assertSame(404, $this->c->get("/catalog/groups/$id")->status());

        self::assertSame(204, $this->a->delete("/catalog/groups/$id")->status());
        self::assertSame(404, $this->a->get("/catalog/groups/$id")->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_group_members'));
    }

    // --- Partages et visibilité ---------------------------------------------------

    public function testPartageFicheParFicheEtBaseEntiereVisibiliteCroisee(): void
    {
        $biblio = $this->ligne('BIBLIO_REFS', ['uuid' => Uuid::v4(), 'firstAuthor' => 'Durand', 'year' => 2024]);
        $this->sync($this->a, $this->wsA, [$this->creation('BIBLIO_REFS', $biblio)]);
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice', $biblio['uuid']);
        $f2 = $this->aliment($this->a, $this->wsA, 'Croquettes Alice');

        $id = $this->a->post('/catalog/groups', ['name' => 'Club'])->json()['group']['id'];
        $this->a->post("/catalog/groups/$id/invitations", ['email' => 'bruno@example.org']);

        // Validation et droits du partage.
        $chemin = "/workspaces/{$this->wsA}/catalog/shares";
        self::assertSame(422, $this->a->post($chemin, ['groupId' => $id, 'table' => 'FOOD'])->status());
        self::assertSame(422, $this->a->post($chemin, ['groupId' => $id, 'table' => 'ANIMALS', 'rowId' => 'x'])->status());
        self::assertSame('fiche_not_found', $this->a->post($chemin, ['groupId' => $id, 'table' => 'FOOD', 'rowId' => Uuid::v4()])->error());
        self::assertSame('group_not_found', $this->a->post($chemin, ['groupId' => Uuid::v4()])->error());
        self::assertSame(404, $this->c->post($chemin, ['groupId' => $id])->status(), 'espace d\'un autre compte');
        self::assertSame('group_not_found', $this->c->post("/workspaces/{$this->wsC}/catalog/shares", ['groupId' => $id])->error(), 'espace hors du groupe');
        self::assertSame('group_not_found', $this->b->post("/workspaces/{$this->wsB}/catalog/shares", ['groupId' => $id])->error(), 'invitation non acceptée');

        $r = $this->a->post($chemin, ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']]);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame(['groupName' => 'Club', 'scope' => 'fiche', 'table' => 'FOOD', 'rowId' => $f1['uuid']], array_intersect_key($r->json()['share'], array_flip(['scope', 'table', 'rowId', 'groupName'])));
        self::assertSame(200, $this->a->post($chemin, ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']])->status(), 'déjà partagée');

        // Invitation non acceptée : rien de visible ; espace hors du groupe : rien.
        self::assertSame([], $this->visible($this->b, $this->wsB)['fiches']);
        $this->b->post("/catalog/groups/$id/accept");
        self::assertSame([], $this->visible($this->c, $this->wsC)['fiches']);
        self::assertSame(404, $this->c->get("/workspaces/{$this->wsB}/catalog/visible")->status());

        // Membre accepté : la fiche partagée, et la référence qu'elle cite (même propriétaire).
        $vue = $this->visible($this->b, $this->wsB);
        self::assertSame([
            ['table' => 'FOOD', 'rowId' => $f1['uuid'], 'access' => 'shared', 'listed' => true],
            ['table' => 'BIBLIO_REFS', 'rowId' => $biblio['uuid'], 'access' => 'reference', 'listed' => false],
        ], self::resumeFiches($vue));
        self::assertSame([['workspaceId' => $this->wsA, 'type' => 'personal', 'name' => 'Dr Alice Durand']], $vue['owners']);
        self::assertSame([['id' => $id, 'name' => 'Club']], $vue['groups']);
        // Ordre topologique des tables (RoomTables::ORDER), comme la synchronisation.
        self::assertSame(['FOOD', 'NUTRIENT_VALUES', 'NUTRIENT_VALUES', 'BIBLIO_REFS', 'ALIMENT_BIBLIO_REFS'], array_column($vue['changes'], 'table'));
        $food = $vue['changes'][0];
        self::assertSame('Pâtée Alice', $food['row']['nameDef']);
        self::assertSame(['kind' => 'group', 'workspaceId' => $this->wsA, 'name' => 'Dr Alice Durand'], $food['owner']);
        self::assertSame(['version' => 1, 'deprecated' => false, 'remplacePar' => null], $food['server']);
        self::assertFalse($food['deleted']);
        // La fiche ne passe pas par la synchronisation de l'espace qui la voit.
        self::assertSame([], $this->b->get("/workspaces/{$this->wsB}/sync")->json()['changes']);

        // Empreinte : since et If-None-Match.
        $empreinte = $vue['fingerprint'];
        self::assertSame(['fingerprint' => $empreinte, 'unchanged' => true], $this->b->get("/workspaces/{$this->wsB}/catalog/visible?since=$empreinte")->json());
        $r = $this->b->get("/workspaces/{$this->wsB}/catalog/visible", ['If-None-Match' => '"' . $empreinte . '"']);
        self::assertSame(304, $r->status());
        self::assertSame('"' . $empreinte . '"', $r->header('ETag'));

        // Toute la base : F2 aussi (et l'empreinte change).
        $r = $this->a->post($chemin, ['groupId' => $id]);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame('base', $r->json()['share']['scope']);
        $vue = $this->visible($this->b, $this->wsB);
        self::assertNotSame($empreinte, $vue['fingerprint']);
        self::assertEqualsCanonicalizing([$f1['uuid'], $f2['uuid'], $biblio['uuid']], array_column($vue['fiches'], 'rowId'));
        self::assertSame(['shared'], array_values(array_unique(array_column($vue['fiches'], 'access'))));

        // Dans l'autre sens : Bruno partage sa base, Alice la voit ; Chloé toujours rien.
        $fb = $this->aliment($this->b, $this->wsB, 'Ration Bruno');
        $this->b->post("/workspaces/{$this->wsB}/catalog/shares", ['groupId' => $id]);
        self::assertSame([$fb['uuid']], array_column($this->visible($this->a, $this->wsA)['fiches'], 'rowId'));
        self::assertSame([], $this->visible($this->c, $this->wsC)['fiches']);

        // Liste des partages et arrêt.
        $partages = $this->a->get($chemin)->json()['shares'];
        self::assertCount(2, $partages);
        self::assertSame(404, $this->b->delete("/workspaces/{$this->wsB}/catalog/shares/{$partages[0]['id']}")->status(), 'partage d\'un autre espace');
        foreach ($partages as $p) {
            self::assertSame(204, $this->a->delete("$chemin/{$p['id']}")->status());
        }
        self::assertSame([], $this->visible($this->b, $this->wsB)['fiches']);
    }

    public function testCabinetMembreDUnGroupeTousSesMembresVoient(): void
    {
        $dora = $this->createUser('dora@example.org', User::STATUS_ACTIVE, 'Dora Lefèvre');
        $cabinet = (string) $this->app->workspaces()->create($this->bruno->id, 'cabinet', 'Clinique des Lilas')['id'];
        $this->app->workspaces()->addMember($cabinet, $dora->id, Role::LECTURE);
        $d = $this->client()->actingAs($dora);

        // Le cabinet crée le groupe ; Alice y est invitée par son adresse.
        self::assertSame(403, $d->post('/catalog/groups', ['name' => 'G', 'workspaceId' => $cabinet])->status(), 'lecture : pas responsable de l\'espace');
        $id = $this->b->post('/catalog/groups', ['name' => 'Réseau', 'workspaceId' => $cabinet])->json()['group']['id'];
        self::assertSame(404, $this->a->post("/catalog/groups/$id/invitations", ['workspaceId' => $this->wsA])->status());
        $this->b->post("/catalog/groups/$id/invitations", ['email' => 'alice@example.org']);
        $this->a->post("/catalog/groups/$id/accept");
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice');
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']]);

        // Tout membre du cabinet (lecture comprise) voit la fiche ; l'espace personnel de Bruno, non.
        self::assertSame([$f1['uuid']], array_column($this->visible($d, $cabinet)['fiches'], 'rowId'));
        self::assertSame([$f1['uuid']], array_column($this->visible($this->b, $cabinet)['fiches'], 'rowId'));
        self::assertSame([], $this->visible($this->b, $this->wsB)['fiches']);
        self::assertSame([['workspaceId' => $cabinet, 'type' => 'cabinet', 'name' => 'Clinique des Lilas', 'role' => 'responsable', 'status' => 'accepted', 'mine' => false]], array_map(
            static fn (array $m): array => array_diff_key($m, ['since' => 1]),
            array_values(array_filter($this->a->get("/catalog/groups/$id")->json()['group']['members'], static fn (array $m): bool => $m['workspaceId'] === $cabinet))
        ));
        // Le cabinet cite la fiche dans une ration ; Dora (lecture) ne peut ni partager ni dupliquer.
        $this->ration($this->b, $cabinet, $f1['uuid']);
        self::assertSame(403, $d->post("/workspaces/$cabinet/catalog/shares", ['groupId' => $id])->status());
        self::assertSame(403, $d->post("/workspaces/$cabinet/catalog/duplicate", ['table' => 'FOOD', 'rowId' => $f1['uuid']])->status());
        // Invitation par espace : un espace dont l'invitant est membre.
        $id2 = $this->a->post('/catalog/groups', ['name' => 'Autre'])->json()['group']['id'];
        self::assertSame(404, $this->a->post("/catalog/groups/$id2/invitations", ['workspaceId' => $cabinet])->status());
        $id3 = $this->b->post('/catalog/groups', ['name' => 'Perso'])->json()['group']['id'];
        $r = $this->b->post("/catalog/groups/$id3/invitations", ['workspaceId' => $cabinet]);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame('invited', $r->json()['member']['status']);
        self::assertSame(403, $d->post("/catalog/groups/$id3/accept", ['workspaceId' => $cabinet])->status());
        self::assertSame('accepted', $this->b->post("/catalog/groups/$id3/accept", ['workspaceId' => $cabinet])->json()['group']['myWorkspaces'][0]['status']);
        self::assertSame('already_member', $this->b->post("/catalog/groups/$id3/invitations", ['workspaceId' => $cabinet])->error());
    }

    // --- Citations, retrait, duplication ------------------------------------------

    public function testCitationDansUneRationPuisRetraitDuPartage(): void
    {
        $id = $this->groupe($this->a, [$this->bruno]);
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice');
        $f2 = $this->aliment($this->a, $this->wsA, 'Croquettes Alice');
        $ref = $this->ligne('REFERENCE_EV', ['uuid' => Uuid::v4(), 'nom' => 'Chien rénal', 'espece' => 'CHIEN', 'maladie' => true]);
        $this->sync($this->a, $this->wsA, [$this->creation('REFERENCE_EV', $ref)]);
        $partage = $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']])->json()['share'];
        $partageRef = $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'REFERENCE_EV', 'rowId' => $ref['uuid']])->json()['share'];

        // Hors du groupe, ou fiche non partagée : reference_missing (comme une fiche inexistante).
        self::assertSame('reference_missing', $this->ration($this->c, $this->wsC, $f1['uuid'], false)['code']);
        self::assertSame('reference_missing', $this->ration($this->b, $this->wsB, $f2['uuid'], false)['code']);
        self::assertSame('reference_missing', $this->ration($this->b, $this->wsB, Uuid::v4(), false)['code']);

        // Membre : la ration cite la fiche de groupe ; la consultation, le référentiel.
        $ration = $this->ration($this->b, $this->wsB, $f1['uuid'], true, $ref['uuid']);
        self::assertSame(
            [['table_name' => 'FOOD', 'row_id' => $f1['uuid']], ['table_name' => 'REFERENCE_EV', 'row_id' => $ref['uuid']]],
            $this->db()->fetchAll('SELECT table_name, row_id FROM catalog_share_grants WHERE workspace_id = ? ORDER BY table_name', [$this->wsB])
        );
        // Chloé met le référentiel d'Alice dans sa consultation (colonne non vérifiée) : rien ne lui est ouvert.
        $this->ration($this->c, $this->wsC, null, true, $ref['uuid']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_share_grants WHERE workspace_id = ?', [$this->wsC]));
        self::assertSame([], $this->visible($this->c, $this->wsC)['fiches']);

        // La fiche citée par un membre ne se modifie plus en place ni ne se supprime.
        $r = $this->sync($this->a, $this->wsA, [['table' => 'FOOD', 'row' => ['nameDef' => 'Modifiée'] + $f1, 'baseRowVersion' => 1]]);
        self::assertSame('versioned_row_in_use', $r['results'][0]['error']['code']);
        $r = $this->sync($this->a, $this->wsA, [['table' => 'FOOD', 'row' => $f1, 'baseRowVersion' => 1, 'deleted' => true]]);
        self::assertSame('still_referenced', $r['results'][0]['error']['code']);

        // Nouvelle version : partagée comme l'ancienne, qui reste visible (remplacée, non proposée).
        $fiche = $this->app->fiches()->read('FOOD', $f1['uuid'], $this->wsA)['fiche'];
        $fiche['rows']['FOOD'][0]['nameDef'] = 'Pâtée Alice 2027';
        $r = $this->a->post("/workspaces/{$this->wsA}/catalog/FOOD/{$f1['uuid']}/new-version", ['content' => $fiche]);
        self::assertSame(201, $r->status(), $r->body());
        $f1v2 = (string) $r->json()['id'];
        $resume = self::resumeFiches($this->visible($this->b, $this->wsB));
        self::assertContains(['table' => 'FOOD', 'rowId' => $f1['uuid'], 'access' => 'shared', 'listed' => false], $resume);
        self::assertContains(['table' => 'FOOD', 'rowId' => $f1v2, 'access' => 'shared', 'listed' => true], $resume);

        // Arrêt du partage : la fiche citée reste lisible (« withdrawn », non proposée) ; la
        // nouvelle version jamais citée ne l'est plus après l'arrêt de son partage.
        foreach ($this->a->get("/workspaces/{$this->wsA}/catalog/shares")->json()['shares'] as $p) {
            $this->a->delete("/workspaces/{$this->wsA}/catalog/shares/{$p['id']}");
        }
        self::assertNotNull($partage['id']);
        self::assertNotNull($partageRef['id']);
        self::assertSame([
            ['table' => 'FOOD', 'rowId' => $f1['uuid'], 'access' => 'withdrawn', 'listed' => false],
            ['table' => 'REFERENCE_EV', 'rowId' => $ref['uuid'], 'access' => 'withdrawn', 'listed' => false],
        ], self::resumeFiches($this->visible($this->b, $this->wsB)));

        // La citation existante reste valide (mise à jour de la ligne de ration) ; une fiche
        // retirée jamais citée ne se cite pas.
        $r = $this->sync($this->b, $this->wsB, [['table' => 'ALIMENTS', 'row' => ['quantity' => 200.0] + $ration['row'], 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status'], json_encode($r, JSON_THROW_ON_ERROR));
        self::assertSame('reference_missing', $this->ration($this->b, $this->wsB, $f1v2, false)['code']);

        // Plus aucune citation : plus lisible, plus citable.
        $this->sync($this->b, $this->wsB, [
            ['table' => 'ALIMENTS', 'row' => $ration['row'], 'baseRowVersion' => 2, 'deleted' => true],
            ['table' => 'CONSULTATIONS', 'row' => $ration['consultation'], 'baseRowVersion' => 1, 'deleted' => true],
        ]);
        self::assertSame([], $this->visible($this->b, $this->wsB)['fiches']);
        self::assertSame('reference_missing', $this->ration($this->b, $this->wsB, $f1['uuid'], false)['code']);
    }

    public function testDepartDuGroupeEtSuppressionDuGroupeGardentLesFichesCitees(): void
    {
        $id = $this->groupe($this->a, [$this->bruno, $this->chloe]);
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice');
        $f2 = $this->aliment($this->a, $this->wsA, 'Croquettes Alice');
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id]);
        $fb = $this->aliment($this->b, $this->wsB, 'Ration Bruno');
        $this->b->post("/workspaces/{$this->wsB}/catalog/shares", ['groupId' => $id]);
        $this->ration($this->b, $this->wsB, $f1['uuid']);
        $this->ration($this->c, $this->wsC, $f2['uuid']);

        // Bruno quitte le groupe : il garde F1 (citée), perd F2 ; ses partages disparaissent.
        self::assertSame(204, $this->b->post("/catalog/groups/$id/leave")->status());
        self::assertSame([['table' => 'FOOD', 'rowId' => $f1['uuid'], 'access' => 'withdrawn', 'listed' => false]], self::resumeFiches($this->visible($this->b, $this->wsB)));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_shares WHERE owner_workspace_id = ?', [$this->wsB]));
        self::assertNotContains($fb['uuid'], array_column($this->visible($this->c, $this->wsC)['fiches'], 'rowId'));

        // Suppression du groupe : Chloé garde F2 (citée), perd F1.
        self::assertSame(204, $this->a->delete("/catalog/groups/$id")->status());
        self::assertSame([['table' => 'FOOD', 'rowId' => $f2['uuid'], 'access' => 'withdrawn', 'listed' => false]], self::resumeFiches($this->visible($this->c, $this->wsC)));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_shares'));
    }

    public function testDupliquerDansMaBase(): void
    {
        $this->publierCatalogue();
        $id = $this->groupe($this->a, [$this->bruno]);
        $biblio = $this->ligne('BIBLIO_REFS', ['uuid' => Uuid::v4(), 'firstAuthor' => 'Durand', 'year' => 2024]);
        $this->sync($this->a, $this->wsA, [$this->creation('BIBLIO_REFS', $biblio)]);
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice', $biblio['uuid']);
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']]);

        self::assertSame(404, $this->c->post("/workspaces/{$this->wsC}/catalog/duplicate", ['table' => 'FOOD', 'rowId' => $f1['uuid']])->status());
        self::assertSame(422, $this->b->post("/workspaces/{$this->wsB}/catalog/duplicate", ['table' => 'ANIMALS', 'rowId' => $f1['uuid']])->status());
        self::assertSame('fiche_not_found', $this->b->post("/workspaces/{$this->wsB}/catalog/duplicate", ['table' => 'FOOD', 'rowId' => Uuid::v4()])->error());

        $revision = $this->app->revisions()->current($this->wsB);
        $r = $this->b->post("/workspaces/{$this->wsB}/catalog/duplicate", ['table' => 'FOOD', 'rowId' => $f1['uuid']]);
        self::assertSame(201, $r->status(), $r->body());
        $copie = (string) $r->json()['id'];
        self::assertNotSame($f1['uuid'], $copie);
        self::assertSame(['id' => $copie, 'table' => 'FOOD', 'source' => $f1['uuid'], 'revision' => $revision + 1], $r->json());
        $pull = $this->b->get("/workspaces/{$this->wsB}/sync?since=$revision")->json()['changes'];
        self::assertSame(['FOOD', 'NUTRIENT_VALUES', 'NUTRIENT_VALUES', 'ALIMENT_BIBLIO_REFS'], array_column($pull, 'table'));
        self::assertSame('Pâtée Alice', $pull[0]['row']['nameDef']);
        self::assertSame($biblio['uuid'], $pull[3]['row']['biblioRefUuid'], 'la copie cite la référence du propriétaire');
        self::assertSame($this->wsB, $this->db()->fetchValue('SELECT workspace_id FROM FOOD WHERE uuid = ?', [$copie]));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_share_grants WHERE workspace_id = ? AND row_id = ?', [$this->wsB, $biblio['uuid']]));
        // La copie est modifiable par son nouveau propriétaire ; l'original n'a pas changé.
        $r = $this->sync($this->b, $this->wsB, [['table' => 'FOOD', 'row' => ['nameDef' => 'Ma pâtée'] + $pull[0]['row'], 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status']);
        self::assertSame('Pâtée Alice', $this->db()->fetchValue('SELECT nameDef FROM FOOD WHERE uuid = ?', [$f1['uuid']]));

        // Fiche de la base partagée.
        $r = $this->c->post("/workspaces/{$this->wsC}/catalog/duplicate", ['table' => 'FOOD', 'rowId' => 'aliment-partage']);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM NUTRIENT_VALUES WHERE refAliment = ? AND workspace_id = ?', [$r->json()['id'], $this->wsC]));
    }

    public function testSeulLeProprietaireModifieUneFicheDeGroupe(): void
    {
        $this->publierCatalogue();
        $id = $this->groupe($this->a, [$this->bruno]);
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice');
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']]);
        $valeur = $this->ligne('NUTRIENT_VALUES', ['refAliment' => $f1['uuid'], 'nutrientLabel' => 'PROT', 'value' => 9.5]);

        $r = $this->sync($this->b, $this->wsB, [
            ['table' => 'FOOD', 'row' => ['nameDef' => 'Pirate'] + $f1, 'baseRowVersion' => 1],
            ['table' => 'FOOD', 'row' => $f1, 'baseRowVersion' => null],
            ['table' => 'NUTRIENT_VALUES', 'row' => ['value' => 1.0] + $valeur, 'baseRowVersion' => 1],
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $f1['uuid'], 'nutrientLabel' => 'CA', 'value' => 1.0])),
        ]);
        self::assertSame(['rejected', 'rejected', 'rejected', 'rejected'], array_column($r['results'], 'status'));
        self::assertSame(['duplicate_change', 'duplicate_change', 'parent_missing', 'parent_missing'], array_column(array_column($r['results'], 'error'), 'code'));
        $r = $this->sync($this->b, $this->wsB, [['table' => 'FOOD', 'row' => ['nameDef' => 'Pirate'] + $f1, 'baseRowVersion' => 1]]);
        self::assertSame('id_unavailable', $r['results'][0]['error']['code']);
        self::assertSame('Pâtée Alice', $this->db()->fetchValue('SELECT nameDef FROM FOOD WHERE uuid = ?', [$f1['uuid']]));

        $fiche = $this->app->fiches()->read('FOOD', $f1['uuid'], $this->wsA)['fiche'];
        self::assertSame(404, $this->b->post("/workspaces/{$this->wsB}/catalog/FOOD/{$f1['uuid']}/new-version", ['content' => $fiche])->status());
        self::assertSame(404, $this->b->post("/workspaces/{$this->wsB}/catalog/shares", ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']])->status());

        // Proposer la fiche pour la base partagée : son propriétaire seulement.
        $corps = ['kind' => 'creation', 'targetTable' => 'FOOD', 'targetId' => $f1['uuid'], 'justification' => 'Aliment courant'];
        self::assertSame('fiche_not_found', $this->b->post('/catalog/proposals', $corps + ['workspaceId' => $this->wsB])->error());
        self::assertSame(201, $this->a->post('/catalog/proposals', $corps + ['workspaceId' => $this->wsA])->status());
    }

    public function testFichePersonnelleQuiCiteUneFicheDeGroupe(): void
    {
        $id = $this->groupe($this->a, [$this->bruno]);
        $biblio = $this->ligne('BIBLIO_REFS', ['uuid' => Uuid::v4(), 'firstAuthor' => 'Durand', 'year' => 2024]);
        $this->sync($this->a, $this->wsA, [$this->creation('BIBLIO_REFS', $biblio)]);
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'BIBLIO_REFS', 'rowId' => $biblio['uuid']]);

        // Un aliment personnel de Bruno cite la référence d'Alice (REFERENCE_FOREIGN_KEYS) ;
        // Chloé, hors du groupe, ne le peut pas.
        $fb = $this->aliment($this->b, $this->wsB, 'Ration Bruno', $biblio['uuid']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ALIMENT_BIBLIO_REFS WHERE alimentUuid = ?', [$fb['uuid']]));
        $fc = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'X', 'brand' => 'Maison', 'version' => 1]);
        $r = $this->sync($this->c, $this->wsC, [
            $this->creation('FOOD', $fc),
            $this->creation('ALIMENT_BIBLIO_REFS', $this->ligne('ALIMENT_BIBLIO_REFS', ['alimentUuid' => $fc['uuid'], 'biblioRefUuid' => $biblio['uuid']])),
        ]);
        self::assertSame('reference_missing', $r['results'][1]['error']['code']);

        // Nouvelle version de l'aliment de Bruno : la référence de groupe reste citable.
        $fiche = $this->app->fiches()->read('FOOD', $fb['uuid'], $this->wsB)['fiche'];
        $fiche['rows']['FOOD'][0]['nameDef'] = 'Ration Bruno 2';
        $r = $this->b->post("/workspaces/{$this->wsB}/catalog/FOOD/{$fb['uuid']}/new-version", ['content' => $fiche]);
        self::assertSame(201, $r->status(), $r->body());
    }

    public function testCitationNonVerifieeNeRanimePasUneFicheRetiree(): void
    {
        $id = $this->groupe($this->a, [$this->bruno]);
        $ref = $this->ligne('REFERENCE_EV', ['uuid' => Uuid::v4(), 'nom' => 'Chien rénal', 'espece' => 'CHIEN', 'maladie' => true]);
        $this->sync($this->a, $this->wsA, [$this->creation('REFERENCE_EV', $ref)]);
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'REFERENCE_EV', 'rowId' => $ref['uuid']]);
        $ration = $this->ration($this->b, $this->wsB, null, true, $ref['uuid']);
        foreach ($this->a->get("/workspaces/{$this->wsA}/catalog/shares")->json()['shares'] as $p) {
            $this->a->delete("/workspaces/{$this->wsA}/catalog/shares/{$p['id']}");
        }

        // Bruno supprime sa consultation : l'accès noté disparaît avec la dernière citation.
        $this->sync($this->b, $this->wsB, [['table' => 'CONSULTATIONS', 'row' => $ration['consultation'], 'baseRowVersion' => 1, 'deleted' => true]]);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_share_grants WHERE workspace_id = ?', [$this->wsB]));

        // Il la recite par la colonne non vérifiée : rien ne lui est rouvert.
        $this->ration($this->b, $this->wsB, null, true, $ref['uuid']);
        self::assertSame([], $this->visible($this->b, $this->wsB)['fiches']);
        self::assertSame(404, $this->b->post("/workspaces/{$this->wsB}/catalog/duplicate", ['table' => 'REFERENCE_EV', 'rowId' => $ref['uuid']])->status());
        // Et cette citation ne fige pas la fiche d'Alice.
        $r = $this->sync($this->a, $this->wsA, [['table' => 'REFERENCE_EV', 'row' => ['nom' => 'Chien rénal 2'] + $ref, 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status'], json_encode($r, JSON_THROW_ON_ERROR));
    }

    public function testCitationParUnInconnuNeFigeRien(): void
    {
        // Alice ne partage rien ; Chloé connaît l'identifiant de son référentiel.
        $ref = $this->ligne('REFERENCE_EV', ['uuid' => Uuid::v4(), 'nom' => 'Chat âgé', 'espece' => 'CHAT']);
        $this->sync($this->a, $this->wsA, [$this->creation('REFERENCE_EV', $ref)]);
        $this->ration($this->c, $this->wsC, null, true, $ref['uuid']);
        $maladie = $this->ligne('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $this->ration($this->c, $this->wsC, null)['consultation']['idAnim'],
            'date' => '2026-12-13', 'weight' => 4.0, 'referencesMaladiesJson' => $ref['uuid']]);
        self::assertSame('applied', $this->sync($this->c, $this->wsC, [$this->creation('CONSULTATIONS', $maladie)])['results'][0]['status']);

        $r = $this->sync($this->a, $this->wsA, [['table' => 'REFERENCE_EV', 'row' => ['nom' => 'Chat âgé 2'] + $ref, 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status'], json_encode($r, JSON_THROW_ON_ERROR));
        $r = $this->sync($this->a, $this->wsA, [['table' => 'REFERENCE_EV', 'row' => ['nom' => 'Chat âgé 2'] + $ref, 'baseRowVersion' => 2, 'deleted' => true]]);
        self::assertSame('applied', $r['results'][0]['status'], json_encode($r, JSON_THROW_ON_ERROR));
        // La citation d'Alice elle-même fige toujours sa fiche.
        $ref2 = $this->ligne('REFERENCE_EV', ['uuid' => Uuid::v4(), 'nom' => 'Chien', 'espece' => 'CHIEN']);
        $this->sync($this->a, $this->wsA, [$this->creation('REFERENCE_EV', $ref2)]);
        $this->ration($this->a, $this->wsA, null, true, $ref2['uuid']);
        $r = $this->sync($this->a, $this->wsA, [['table' => 'REFERENCE_EV', 'row' => ['nom' => 'Chien 2'] + $ref2, 'baseRowVersion' => 1]]);
        self::assertSame('versioned_row_in_use', $r['results'][0]['error']['code']);
    }

    public function testFicheRemplaceeNeSeModifiePlusParLaSynchronisation(): void
    {
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice');
        $fiche = $this->app->fiches()->read('FOOD', $f1['uuid'], $this->wsA)['fiche'];
        $fiche['rows']['FOOD'][0]['nameDef'] = 'Pâtée Alice 2';
        $r = $this->a->post("/workspaces/{$this->wsA}/catalog/FOOD/{$f1['uuid']}/new-version", ['content' => $fiche]);
        self::assertSame(201, $r->status(), $r->body());
        $ligne = $this->db()->fetchOne('SELECT row_version FROM FOOD WHERE uuid = ?', [$f1['uuid']]);
        $valeur = $this->ligne('NUTRIENT_VALUES', ['refAliment' => $f1['uuid'], 'nutrientLabel' => 'PROT', 'value' => 1.0]);

        $r = $this->sync($this->a, $this->wsA, [
            ['table' => 'FOOD', 'row' => ['deprecated' => 0, 'nameDef' => 'réactivée'] + $f1, 'baseRowVersion' => (int) $ligne['row_version']],
            ['table' => 'NUTRIENT_VALUES', 'row' => $valeur, 'baseRowVersion' => 1],
        ]);
        self::assertSame(['fiche_replaced', 'fiche_replaced'], array_column(array_column($r['results'], 'error'), 'code'), json_encode($r, JSON_THROW_ON_ERROR));
        self::assertSame(['deprecated' => 1, 'nameDef' => 'Pâtée Alice'], $this->db()->fetchOne('SELECT deprecated, nameDef FROM FOOD WHERE uuid = ?', [$f1['uuid']]));
        // La suppression reste possible.
        $r = $this->sync($this->a, $this->wsA, [['table' => 'FOOD', 'row' => $f1, 'baseRowVersion' => (int) $ligne['row_version'], 'deleted' => true]]);
        self::assertSame('applied', $r['results'][0]['status'], json_encode($r, JSON_THROW_ON_ERROR));
    }

    public function testEmpreinteDesFichesVisiblesSansLireLesLignes(): void
    {
        $id = $this->groupe($this->a, [$this->bruno]);
        $f1 = $this->aliment($this->a, $this->wsA, 'Pâtée Alice');
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id, 'table' => 'FOOD', 'rowId' => $f1['uuid']]);
        $vue = $this->visible($this->b, $this->wsB);
        $empreinte = $vue['fingerprint'];
        self::assertSame($empreinte, $this->app->groupCatalog()->fingerprint($this->app->access()->require($this->bruno->id, $this->wsB)));

        // Contenu écrit en flux, ligne principale avant ses lignes enfants.
        $r = $this->b->get("/workspaces/{$this->wsB}/catalog/visible");
        self::assertTrue($r->response->isStreamed());
        self::assertSame('"' . $empreinte . '"', $r->header('ETag'));
        self::assertSame(['FOOD', 'NUTRIENT_VALUES', 'NUTRIENT_VALUES'], array_column($r->json()['changes'], 'table'));

        // Inchangée : ni lignes lues ni contenu (since, If-None-Match).
        $journal = new PdoJournal(...array_values(self::parametresConnexion()), options: self::OPTIONS_PDO);
        $app = $this->createApp([], $this->nouvelleConnexion($journal));
        $client = (new HttpClient($app))->actingAs($this->bruno);
        $journal->requetes = [];
        $r = $client->get("/workspaces/{$this->wsB}/catalog/visible?since=$empreinte");
        self::assertSame(['fingerprint' => $empreinte, 'unchanged' => true], $r->json());
        self::assertSame(304, $client->get("/workspaces/{$this->wsB}/catalog/visible", ['If-None-Match' => '"' . $empreinte . '"'])->status());
        self::assertSame([], array_values(array_filter($journal->requetes, static fn (string $q): bool => str_starts_with($q, 'SELECT * FROM `NUTRIENT_VALUES`') || str_starts_with($q, 'SELECT * FROM `FOOD`'))), 'aucune ligne de fiche lue');

        // Le propriétaire écrit hors de ses fiches partagées (animal, consultation) : empreinte inchangée.
        $animal = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Rex', 'ownerName' => 'M. Dupont', 'sexId' => 1, 'specieId' => 'CHIEN']);
        self::assertSame('applied', $this->sync($this->a, $this->wsA, [['table' => 'ANIMALS', 'row' => $animal, 'baseRowVersion' => null]])['results'][0]['status']);
        self::assertSame(['fingerprint' => $empreinte, 'unchanged' => true], $this->b->get("/workspaces/{$this->wsB}/catalog/visible?since=$empreinte")->json());

        // Contenu lu dans une transaction terminée avant l'envoi du premier octet.
        $journal->requetes = [];
        $premier = null;
        $app->groupCatalog()->writeVisible($app->access()->require($this->bruno->id, $this->wsB), static function (string $m) use ($journal, &$premier): void {
            $premier ??= $journal->requetes;
        });
        self::assertNotNull($premier);
        self::assertSame('COMMIT', end($premier), 'transaction de lecture finie avant l\'envoi');

        // Une valeur de la fiche change chez Alice : l'empreinte change.
        $valeur = $this->ligne('NUTRIENT_VALUES', ['refAliment' => $f1['uuid'], 'nutrientLabel' => 'PROT', 'value' => 10.5]);
        self::assertSame('applied', $this->sync($this->a, $this->wsA, [['table' => 'NUTRIENT_VALUES', 'row' => $valeur, 'baseRowVersion' => 1]])['results'][0]['status']);
        $r = $this->b->get("/workspaces/{$this->wsB}/catalog/visible?since=$empreinte");
        self::assertFalse($r->json()['unchanged']);
        self::assertNotSame($empreinte, $r->json()['fingerprint']);
        self::assertContains(10.5, array_column(array_column($r->json()['changes'], 'row'), 'value'));
    }

    // --- Suppression d'un compte membre de groupes ------------------------------

    public function testSuppressionDuCompteRespecteLeDernierResponsableDuGroupe(): void
    {
        $id = $this->groupe($this->a, [$this->bruno]);
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id]);
        $seul = (string) $this->a->post('/catalog/groups', ['name' => 'Solo'])->json()['group']['id'];

        $impact = $this->a->get('/account/deletion')->json();
        self::assertFalse($impact['canDelete']);
        self::assertSame([$id], array_column($impact['groupBlockers'], 'id'));
        self::assertSame('Club', $impact['groupBlockers'][0]['name']);
        self::assertSame([$seul], array_column($impact['groupsDeleted'], 'id'));

        $r = $this->a->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(409, $r->status());
        self::assertSame('sole_group_responsible', $r->error());
        self::assertSame($id, $r->json()['groups'][0]['id']);
        self::assertNotNull($this->app->users()->findById($this->alice->id), 'rien n\'est supprimé');
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_shares WHERE group_id = ?', [$id]));

        // Responsabilité transmise : le groupe reste à Bruno, les partages d'Alice sont annoncés puis retirés.
        self::assertSame(200, $this->a->patch("/catalog/groups/$id/members/{$this->wsB}", ['role' => 'responsable'])->status());
        $impact = $this->a->get('/account/deletion')->json();
        self::assertTrue($impact['canDelete']);
        self::assertSame([$id], array_column($impact['groupsLeft'], 'id'));
        self::assertSame(1, $impact['groupsLeft'][0]['sharesRemoved']);
        $r = $this->a->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('responsable', $this->db()->fetchValue('SELECT role FROM catalog_group_members WHERE group_id = ? AND workspace_id = ?', [$id, $this->wsB]));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM catalog_groups WHERE id = ?', [$seul]));
    }

    public function testSuppressionDuCompteEtFichesCiteesParDAutresEspaces(): void
    {
        $id = $this->groupe($this->a, [$this->bruno]);
        $aliment = $this->aliment($this->a, $this->wsA, 'Pâtée Alice');
        $biblio = $this->ligne('BIBLIO_REFS', ['uuid' => Uuid::v4(), 'firstAuthor' => 'Durand', 'completeRef' => 'Durand 2026', 'version' => 1]);
        $this->sync($this->a, $this->wsA, [$this->creation('BIBLIO_REFS', $biblio)]);
        $this->a->post("/workspaces/{$this->wsA}/catalog/shares", ['groupId' => $id]);
        // Bruno cite l'aliment d'Alice dans une ration, et sa référence dans une équation.
        $ration = $this->ration($this->b, $this->wsB, $aliment['uuid']);
        $equation = $this->ligne('EQUATIONS', ['uuid' => Uuid::v4(), 'name' => 'BEE', 'equationScript' => '70*P^0.75', 'bibRef' => $biblio['uuid'], 'version' => 1]);
        $r = $this->sync($this->b, $this->wsB, [$this->creation('EQUATIONS', $equation)]);
        self::assertSame('applied', $r['results'][0]['status'], json_encode($r, JSON_THROW_ON_ERROR));
        self::assertSame(200, $this->a->patch("/catalog/groups/$id/members/{$this->wsB}", ['role' => 'responsable'])->status());

        // L'effacement casserait la ration de Bruno : annoncé, puis refusé proprement (pas d'erreur 500).
        $impact = $this->a->get('/account/deletion')->json();
        self::assertFalse($impact['canDelete']);
        self::assertSame(['FOOD' => 1], $impact['citedByOtherWorkspaces']);
        $r = $this->a->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(409, $r->status(), $r->body());
        self::assertSame('cited_by_other_workspaces', $r->error());
        self::assertSame(['FOOD' => 1], $r->json()['citedRows']);
        self::assertNotNull($this->app->users()->findById($this->alice->id), 'rien n\'est supprimé');

        // Bruno retire sa ligne de ration : plus d'obstacle. Sa marque de suppression, qui retenait
        // encore l'aliment, part avec lui ; le lien de son équation est vidé avec une révision.
        $this->sync($this->b, $this->wsB, [['table' => 'ALIMENTS', 'row' => $ration['row'], 'baseRowVersion' => 1, 'deleted' => true]]);
        self::assertTrue($this->a->get('/account/deletion')->json()['canDelete']);
        $revisionAvant = (int) $this->db()->fetchValue('SELECT revision FROM workspace_revisions WHERE workspace_id = ?', [$this->wsB]);
        $r = $this->a->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertNull($this->app->users()->findById($this->alice->id));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM FOOD WHERE uuid = ?', [$aliment['uuid']]));
        $ligne = $this->db()->fetchOne('SELECT bibRef, row_version, server_revision FROM EQUATIONS WHERE uuid = ?', [$equation['uuid']]);
        self::assertNull($ligne['bibRef']);
        self::assertSame(2, (int) $ligne['row_version']);
        self::assertSame($revisionAvant + 1, (int) $ligne['server_revision']);
        // Les appareils de Bruno l'apprennent à la prochaine synchronisation.
        $recus = $this->b->get("/workspaces/{$this->wsB}/sync?since=$revisionAvant")->json()['changes'];
        self::assertSame(['EQUATIONS'], array_column($recus, 'table'));
        self::assertNull($recus[0]['row']['bibRef']);
    }

    /** La liste des liens entre espaces est celle des clés étrangères sans portée du schéma. */
    public function testLiensEntreEspacesSuiventLeSchema(): void
    {
        $sql = (string) file_get_contents(dirname(__DIR__, 2) . '/migrations/0003_donnees.sql');
        $attendus = [];
        $table = null;
        foreach (explode("\n", $sql) as $ligne) {
            if (preg_match('/^CREATE TABLE `([A-Z_]+)`/', $ligne, $m)) {
                $table = $m[1];
            }
            if ($table !== null && preg_match('/FOREIGN KEY \(`(\w+)`\) REFERENCES `([A-Z_]+)` \(`uuid`\) ON DELETE (SET NULL|RESTRICT|CASCADE)/', $ligne, $m)) {
                $attendus[] = [$table, $m[1], $m[2], $m[3]];
            }
        }
        $tri = static function (array $l): array {
            usort($l, static fn (array $a, array $b): int => $a <=> $b);
            return $l;
        };
        self::assertNotSame([], $attendus);
        self::assertSame($tri($attendus), $tri(\VetNutri\User\AccountService::LIENS_ENTRE_ESPACES));
    }

    // --- Outils -----------------------------------------------------------------

    /**
     * Groupe créé par $createur (espace personnel), avec les espaces personnels
     * des comptes $invites, qui acceptent.
     *
     * @param list<User> $invites
     */
    private function groupe(HttpClient $createur, array $invites): string
    {
        $id = (string) $createur->post('/catalog/groups', ['name' => 'Club'])->json()['group']['id'];
        foreach ($invites as $user) {
            $createur->post("/catalog/groups/$id/invitations", ['email' => $user->email]);
            $r = $this->client()->actingAs($user)->post("/catalog/groups/$id/accept");
            self::assertSame(200, $r->status(), $r->body());
        }
        return $id;
    }

    /**
     * Aliment personnel avec deux valeurs (et une référence bibliographique).
     *
     * @return array<string, mixed> ligne FOOD
     */
    private function aliment(HttpClient $client, string $ws, string $nom, ?string $biblio = null): array
    {
        $aliment = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => $nom, 'brand' => 'Maison', 'version' => 1]);
        $changes = [
            $this->creation('FOOD', $aliment),
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'PROT', 'value' => 9.5])),
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'FAT', 'value' => 6.0])),
        ];
        if ($biblio !== null) {
            $changes[] = $this->creation('ALIMENT_BIBLIO_REFS', $this->ligne('ALIMENT_BIBLIO_REFS', ['alimentUuid' => $aliment['uuid'], 'biblioRefUuid' => $biblio]));
        }
        $r = $this->sync($client, $ws, $changes);
        self::assertSame(['applied'], array_values(array_unique(array_column($r['results'], 'status'))), json_encode($r, JSON_THROW_ON_ERROR));
        return $aliment;
    }

    /**
     * Animal, consultation (référentiel $referentiel) et ration qui cite
     * l'aliment ($aliment null : pas de ligne de ration). $attendu : la
     * ligne de ration doit passer ; sinon renvoie l'erreur de la ligne.
     *
     * @return array<string, mixed>
     */
    private function ration(HttpClient $client, string $ws, ?string $aliment, bool $attendu = true, ?string $referentiel = null): array
    {
        $animal = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Rex', 'sexId' => 1, 'specieId' => 'CHIEN']);
        $consultation = $this->ligne('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal['uuid'], 'date' => '2026-12-13', 'weight' => 12.0, 'referenceGeneraleId' => $referentiel]);
        $ration = $this->ligne('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $consultation['uuid'], 'name' => 'Ration', 'coef' => 1.0]);
        $changes = [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation), $this->creation('RATIONS', $ration)];
        $ligne = null;
        if ($aliment !== null) {
            $ligne = $this->ligne('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $aliment, 'refRation' => $ration['uuid'], 'quantity' => 150.0]);
            $changes[] = $this->creation('ALIMENTS', $ligne);
        }
        $r = $this->sync($client, $ws, $changes);
        $statuts = array_column($r['results'], 'status');
        if (!$attendu) {
            self::assertSame(['applied', 'applied', 'applied', 'rejected'], $statuts, json_encode($r, JSON_THROW_ON_ERROR));
            return ['code' => $r['results'][3]['error']['code']];
        }
        self::assertSame(['applied'], array_values(array_unique($statuts)), json_encode($r, JSON_THROW_ON_ERROR));
        return ['row' => $ligne, 'consultation' => $consultation];
    }

    /** @return array<string, mixed> */
    private function visible(HttpClient $client, string $ws): array
    {
        $r = $client->get("/workspaces/$ws/catalog/visible");
        self::assertSame(200, $r->status(), $r->body());
        self::assertFalse($r->json()['unchanged']);
        return $r->json();
    }

    /**
     * @param array<string, mixed> $vue
     * @return list<array{table: string, rowId: string, access: string, listed: bool}>
     */
    private static function resumeFiches(array $vue): array
    {
        $resume = array_map(static fn (array $f): array => [
            'table' => $f['table'], 'rowId' => $f['rowId'], 'access' => $f['access'], 'listed' => $f['listed'],
        ], $vue['fiches']);
        usort($resume, static fn (array $a, array $b): int => [$a['table'] === 'FOOD' ? 0 : 1, $a['table']] <=> [$b['table'] === 'FOOD' ? 0 : 1, $b['table']]);
        return $resume;
    }

    /**
     * @param list<array<string, mixed>> $changes
     * @return array<string, mixed>
     */
    private function sync(HttpClient $client, string $ws, array $changes): array
    {
        $r = $client->post("/workspaces/$ws/sync", ['changes' => $changes]);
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

    private function personnel(User $user): string
    {
        return (string) $this->app->workspaces()->personalWorkspaceId($user->id);
    }

    /** Base partagée minimale (un aliment) publiée par l'import. */
    private function publierCatalogue(): void
    {
        $tables = array_fill_keys(DataSchema::CATALOG_TABLES, []);
        $tables['FOOD'] = [$this->ligne('FOOD', ['uuid' => 'aliment-partage', 'nameDef' => 'Aliment partagé', 'brand' => 'Marque', 'version' => 1, 'DataB' => '1'])];
        $tables['NUTRIENT_VALUES'] = [$this->ligne('NUTRIENT_VALUES', ['refAliment' => 'aliment-partage', 'nutrientLabel' => 'Calcium', 'value' => 1.25])];
        $fichier = $this->dossier . '/lignes.json';
        file_put_contents($fichier, json_encode(
            ['format' => CatalogImporter::FORMAT, 'roomVersion' => DataSchema::ROOM_VERSION, 'sourceVersion' => '3.3.19', 'tables' => $tables],
            JSON_UNESCAPED_UNICODE | JSON_PRESERVE_ZERO_FRACTION | JSON_THROW_ON_ERROR
        ));
        self::assertSame(CatalogImporter::STATUS_PUBLISHED, $this->app->catalogImporter()->import($fichier)['status']);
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
