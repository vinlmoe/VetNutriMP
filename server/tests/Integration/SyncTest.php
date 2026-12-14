<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Schema\RoomTables;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\PdoAvantRequete;
use VetNutri\Tests\Support\TestResponse;
use VetNutri\User\User;
use VetNutri\Workspace\Role;

/**
 * API de synchronisation : GET/POST /workspaces/{id}/sync.
 */
final class SyncTest extends IntegrationTestCase
{
    // --- Aller-retour -------------------------------------------------------

    public function testAllerRetourAnimalConsultationRationAliment(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $croquettes = $this->alimentPartage();

        $lignes = $this->dossierComplet($croquettes);
        // Envoyé dans le désordre : le serveur traite les parents d'abord.
        $r = $this->envoyer($client, $ws, array_map(
            static fn (array $l): array => ['table' => $l[0], 'row' => $l[1], 'baseRowVersion' => null],
            array_reverse($lignes)
        ));
        self::assertSame(200, $r->status());
        self::assertSame(1, $r->json()['revision']);
        self::assertSame(array_keys($lignes), array_column($r->json()['results'], 'index'));
        foreach ($r->json()['results'] as $resultat) {
            self::assertSame('applied', $resultat['status'], json_encode($resultat, JSON_THROW_ON_ERROR));
            self::assertSame(1, $resultat['rowVersion']);
        }

        $p = $client->get("/workspaces/$ws/sync?since=0");
        self::assertSame(200, $p->status());
        $pull = $p->json();
        self::assertSame(1, $pull['revision']);
        self::assertFalse($pull['hasMore']);
        self::assertSame(1, $pull['nextSince']);
        self::assertSame(
            ['ANIMALS', 'CONSULTATIONS', 'WEIGHT', 'RATIONS', 'SUPPLEMENTAL_VARIABLES', 'ALIMENTS', 'RATION_SUPPLEMENTAL_VARIABLES'],
            array_column($pull['changes'], 'table')
        );
        $parTable = [];
        foreach ($pull['changes'] as $change) {
            $parTable[$change['table']] = $change;
            self::assertFalse($change['deleted']);
            self::assertSame(1, $change['rowVersion']);
            self::assertSame(1, $change['revision']);
            self::assertSame('2026-12-13T12:00:00.000Z', $change['updatedAt']);
        }
        foreach ($lignes as [$table, $ligne]) {
            self::assertSame($ligne, $parTable[$table]['row'], "ligne $table rendue à l'identique");
        }
        // L'aliment partagé n'est pas une donnée de l'espace : jamais dans le pull.
        self::assertNotContains('FOOD', array_column($pull['changes'], 'table'));

        // En base : colonnes personnelles chiffrées, colonnes serveur renseignées par le serveur.
        $animal = $this->db()->fetchOne('SELECT * FROM ANIMALS WHERE uuid = ?', [$lignes[0][1]['uuid']]);
        self::assertNotNull($animal);
        self::assertStringStartsWith('v1:', (string) $animal['nom_enc']);
        self::assertStringStartsWith('v1:', (string) $animal['ownerName_enc']);
        $brut = implode('|', array_map(static fn ($v): string => (string) $v, $animal));
        foreach (['Rex', 'Dupont'] as $clair) {
            self::assertStringNotContainsString($clair, $brut);
        }
        self::assertSame($ws, $animal['workspace_id']);
        self::assertSame($user->id, $animal['created_by']);
        self::assertSame(1, (int) $animal['server_revision']);
        self::assertArrayNotHasKey('research_opt_out', $animal);
        $consultation = $this->db()->fetchOne('SELECT cRendu_enc, observation_enc FROM CONSULTATIONS');
        self::assertNotNull($consultation);
        self::assertStringNotContainsString('Insuffisance', (string) $consultation['cRendu_enc']);
        self::assertStringNotContainsString('Abattement', (string) $consultation['observation_enc']);
        $ration = $this->db()->fetchOne('SELECT description_enc FROM RATIONS');
        self::assertStringNotContainsString('rénale', (string) ($ration['description_enc'] ?? ''));

        // Rien de nouveau depuis la révision 1.
        $p = $client->get("/workspaces/$ws/sync?since=1");
        self::assertSame(['revision' => 1, 'changes' => [], 'hasMore' => false, 'nextSince' => 1], $p->json());
    }

    public function testNombresAVirguleRendusExactement(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal();
        // 104.60000000000001 et 0.1 + 0.2 : arrondis à 104.6 et 0.3 si la valeur passait par « precision » (14 chiffres).
        $consultation = $this->consultation($animal['uuid'], ['weight' => 104.60000000000001, 'idealWeight' => 0.1 + 0.2, 'water' => 1.0e-300]);
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation)]);

        $recue = array_column($client->get("/workspaces/$ws/sync?since=0")->json()['changes'], 'row', 'table')['CONSULTATIONS'];
        self::assertSame(104.60000000000001, $recue['weight']);
        self::assertSame(0.30000000000000004, $recue['idealWeight']);
        self::assertSame(1.0e-300, $recue['water']);
        // Renvoi à l'identique : reconnu comme tel (aucune écriture).
        $r = $this->envoyerOk($client, $ws, [['table' => 'CONSULTATIONS', 'row' => $consultation, 'baseRowVersion' => 1]]);
        self::assertTrue($r['results'][0]['unchanged']);
    }

    public function testPaginationSansCouperUneRevision(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $this->animal()), $this->creation('ANIMALS', $this->animal()), $this->creation('ANIMALS', $this->animal())]);
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $this->animal())]);
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $this->animal()), $this->creation('ANIMALS', $this->animal())]);

        // La révision 1 (3 lignes) dépasse la limite : renvoyée entière.
        $p = $client->get("/workspaces/$ws/sync?since=0&limit=2")->json();
        self::assertSame([1, 1, 1], array_column($p['changes'], 'revision'));
        self::assertTrue($p['hasMore']);
        self::assertSame(1, $p['nextSince']);
        self::assertSame(3, $p['revision']);
        $uuids = array_column(array_column($p['changes'], 'row'), 'uuid');
        $tries = $uuids;
        sort($tries, SORT_STRING);
        self::assertSame($tries, $uuids, 'tri par clé dans une révision');

        // Révisions 2 (1 ligne) et 3 (2 lignes) : la 3 ferait dépasser, elle attend.
        $p = $client->get("/workspaces/$ws/sync?since=1&limit=2")->json();
        self::assertSame([2], array_column($p['changes'], 'revision'));
        self::assertTrue($p['hasMore']);
        self::assertSame(2, $p['nextSince']);

        $p = $client->get("/workspaces/$ws/sync?since=2&limit=2")->json();
        self::assertSame([3, 3], array_column($p['changes'], 'revision'));
        self::assertFalse($p['hasMore']);
        self::assertSame(3, $p['nextSince']);

        $p = $client->get("/workspaces/$ws/sync?since=0&limit=6")->json();
        self::assertCount(6, $p['changes']);
        self::assertFalse($p['hasMore']);

        $r = $client->get("/workspaces/$ws/sync?since=4");
        self::assertSame(409, $r->status());
        self::assertSame('sync_reset_required', $r->error());
        foreach (['limit=0', 'limit=2001', 'since=-1', 'since=abc', 'limit=1.5'] as $parametre) {
            self::assertSame(422, $client->get("/workspaces/$ws/sync?$parametre")->status(), $parametre);
        }
    }

    // --- Verrou optimiste ----------------------------------------------------

    public function testConflitAvecLigneServeur(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal(['nom' => 'Rex']);
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $animal)]);

        $modifie = ['nom' => 'Rex II'] + $animal;
        $r = $this->envoyerOk($client, $ws, [['table' => 'ANIMALS', 'row' => $modifie, 'baseRowVersion' => 1]]);
        self::assertSame(2, $r['results'][0]['rowVersion']);
        self::assertSame(2, $r['revision']);

        // Un autre appareil, resté à la version 1.
        $autre = ['nom' => 'Rex III'] + $animal;
        $r = $this->envoyer($client, $ws, [['table' => 'ANIMALS', 'row' => $autre, 'baseRowVersion' => 1]])->json();
        self::assertSame(2, $r['revision'], 'aucune révision consommée');
        $resultat = $r['results'][0];
        self::assertSame('conflict', $resultat['status']);
        self::assertSame('row_version_mismatch', $resultat['error']['code']);
        self::assertSame(2, $resultat['rowVersion']);
        self::assertSame('Rex II', $resultat['serverRow']['row']['nom']);
        self::assertSame(2, $resultat['serverRow']['rowVersion']);
        self::assertFalse($resultat['serverRow']['deleted']);

        // Création d'une ligne existante (baseRowVersion null) : conflit aussi.
        $r = $this->envoyer($client, $ws, [$this->creation('ANIMALS', $autre)])->json();
        self::assertSame('conflict', $r['results'][0]['status']);

        // Renvoi identique (réponse perdue) avec une version périmée : appliqué sans écriture.
        $r = $this->envoyer($client, $ws, [['table' => 'ANIMALS', 'row' => $modifie, 'baseRowVersion' => 1]])->json();
        self::assertSame('applied', $r['results'][0]['status']);
        self::assertTrue($r['results'][0]['unchanged']);
        self::assertSame(2, $r['revision']);

        // Mise à jour d'une ligne absente du serveur.
        $r = $this->envoyer($client, $ws, [['table' => 'ANIMALS', 'row' => $this->animal(), 'baseRowVersion' => 3]])->json();
        self::assertSame('rejected', $r['results'][0]['status']);
        self::assertSame('row_missing', $r['results'][0]['error']['code']);
    }

    public function testEnvoiToutOuRienAnnuleLeLotEnConflit(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal(['nom' => 'Rex']);
        $consultation = $this->consultation($animal['uuid'], ['observation' => 'v1']);
        $r = $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation)]);
        $revision = $r['revision'];
        // Modifiée ailleurs (version 2).
        $this->envoyerOk($client, $ws, [['table' => 'CONSULTATIONS', 'row' => ['observation' => 'v2 ailleurs'] + $consultation, 'baseRowVersion' => 1]]);

        // Saisie faite sur la version 1 : nouvelle ration + modification de la consultation.
        $ration = $this->ration($consultation['uuid']);
        $r = $client->post("/workspaces/$ws/sync", ['atomic' => true, 'changes' => [
            $this->creation('RATIONS', $ration),
            ['table' => 'CONSULTATIONS', 'row' => ['observation' => 'v3 web'] + $consultation, 'baseRowVersion' => 1],
        ]]);
        self::assertSame(200, $r->status(), $r->body());
        $j = $r->json();
        self::assertSame($revision + 1, $j['revision'], 'aucune révision consommée');
        self::assertSame('not_applied', $j['results'][0]['status']);
        self::assertSame('batch_rolled_back', $j['results'][0]['error']['code']);
        self::assertSame('conflict', $j['results'][1]['status']);
        $ligne = $this->db()->fetchOne('SELECT `deleted` FROM `RATIONS` WHERE `uuid` = ?', [$ration['uuid']]);
        self::assertNull($ligne, 'la ration du lot annulé n\'est pas créée');

        // Sans conflit, le lot tout ou rien est appliqué ; « atomic » doit être un booléen.
        $r = $client->post("/workspaces/$ws/sync", ['atomic' => true, 'changes' => [$this->creation('RATIONS', $ration)]])->json();
        self::assertSame('applied', $r['results'][0]['status']);
        self::assertSame(422, $client->post("/workspaces/$ws/sync", ['atomic' => 'oui', 'changes' => []])->status());

        // Sans « atomic » (applications installées), comportement ligne à ligne inchangé.
        $autre = $this->ration($consultation['uuid']);
        $r = $this->envoyerOk($client, $ws, [
            $this->creation('RATIONS', $autre),
            ['table' => 'CONSULTATIONS', 'row' => ['observation' => 'v3'] + $consultation, 'baseRowVersion' => 1],
        ]);
        self::assertSame('applied', $r['results'][0]['status']);
        self::assertSame('conflict', $r['results'][1]['status']);
    }

    // --- Cloisonnement -------------------------------------------------------

    public function testIdentifiantDUnAutreEspace(): void
    {
        $alice = $this->createUser('alice@example.org');
        $bruno = $this->createUser('bruno@example.org');
        $wsA = $this->personnel($alice);
        $wsB = $this->personnel($bruno);
        $clientA = $this->client()->actingAs($alice);
        $clientB = $this->client()->actingAs($bruno);

        $animalB = $this->animal(['nom' => 'Secret de Bruno', 'ownerName' => 'Mme Bernard']);
        $this->envoyerOk($clientB, $wsB, [$this->creation('ANIMALS', $animalB)]);

        foreach ([null, 1] as $base) {
            $r = $this->envoyer($clientA, $wsA, [['table' => 'ANIMALS', 'row' => ['nom' => 'Pirate'] + $animalB, 'baseRowVersion' => $base]]);
            self::assertSame(200, $r->status());
            $resultat = $r->json()['results'][0];
            self::assertSame('rejected', $resultat['status']);
            self::assertSame('id_unavailable', $resultat['error']['code']);
            self::assertArrayNotHasKey('serverRow', $resultat);
            self::assertStringNotContainsString('Bruno', $r->body());
            self::assertStringNotContainsString($wsB, $r->body());
        }
        // Une consultation de A sur l'animal de B : parent absent (dans l'espace de A).
        $r = $this->envoyer($clientA, $wsA, [$this->creation('CONSULTATIONS', $this->consultation($animalB['uuid']))])->json();
        self::assertSame('parent_missing', $r['results'][0]['error']['code']);
        self::assertSame(0, $r['revision']);

        $pullB = $clientB->get("/workspaces/$wsB/sync")->json();
        self::assertSame($animalB, $pullB['changes'][0]['row']);
        self::assertSame(1, $pullB['changes'][0]['rowVersion']);
        self::assertSame([], $clientA->get("/workspaces/$wsA/sync")->json()['changes']);

        // Non-membre : 404, comme toute route d'espace.
        foreach ([$clientA->get("/workspaces/$wsB/sync"), $this->envoyer($clientA, $wsB, [])] as $r) {
            self::assertSame(404, $r->status());
            self::assertSame('workspace_not_found', $r->error());
        }
    }

    public function testLectureSeuleRefuseeEnBloc(): void
    {
        $responsable = $this->createUser('r@example.org');
        $lecteur = $this->createUser('l@example.org');
        $ws = $this->cabinet($responsable);
        $this->app->workspaces()->addMember($ws, $lecteur->id, Role::LECTURE);
        $this->envoyerOk($this->client()->actingAs($responsable), $ws, [$this->creation('ANIMALS', $this->animal())]);

        $client = $this->client()->actingAs($lecteur);
        $p = $client->get("/workspaces/$ws/sync");
        self::assertSame(200, $p->status());
        self::assertCount(1, $p->json()['changes']);

        $r = $this->envoyer($client, $ws, [$this->creation('ANIMALS', $this->animal())]);
        self::assertSame(403, $r->status());
        self::assertSame('insufficient_role', $r->error());
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));

        // Session et CSRF comme les autres routes.
        self::assertSame(401, $this->client()->get("/workspaces/$ws/sync")->status());
        $r = $this->client()->actingAs($responsable)->setCsrfToken('faux')->post("/workspaces/$ws/sync", ['changes' => []]);
        self::assertSame(403, $r->status());
        self::assertSame('csrf_invalid', $r->error());
        $r = $this->client()->actingAs($responsable)->request('POST', "/workspaces/$ws/sync", null, ['Content-Type' => 'text/plain'], '{"changes":[]}');
        self::assertSame(415, $r->status());
    }

    public function testAssistantEtCompteRendu(): void
    {
        $veto = $this->createUser('v@example.org');
        $assistant = $this->createUser('a@example.org');
        $ws = $this->cabinet($veto);
        $this->app->workspaces()->addMember($ws, $assistant->id, Role::ASSISTANT);
        $clientV = $this->client()->actingAs($veto);
        $clientA = $this->client()->actingAs($assistant);

        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid']);
        $r = $this->envoyerOk($clientA, $ws, [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation)]);
        self::assertSame(['applied', 'applied'], array_column($r['results'], 'status'));

        // Création avec un compte rendu : refusée.
        $avecCr = $this->consultation($animal['uuid'], ['cRendu' => 'Diagnostic']);
        $r = $this->envoyer($clientA, $ws, [$this->creation('CONSULTATIONS', $avecCr)])->json();
        self::assertSame('forbidden', $r['results'][0]['status']);
        self::assertSame('protected_column', $r['results'][0]['error']['code']);

        // Le vétérinaire rédige le compte rendu et la prescription.
        $redigee = ['cRendu' => 'Insuffisance rénale', 'prescriptionAnamnese' => 'Polyuro-polydipsie'] + $consultation;
        $this->envoyerOk($clientV, $ws, [['table' => 'CONSULTATIONS', 'row' => $redigee, 'baseRowVersion' => 1]]);

        // L'assistant met à jour le poids sans toucher au compte rendu : permis.
        $pesee = ['weight' => 13.2] + $redigee;
        $r = $this->envoyerOk($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => $pesee, 'baseRowVersion' => 2]]);
        self::assertSame(3, $r['results'][0]['rowVersion']);

        // Changer ou effacer la prescription : refusé.
        foreach ([['prescriptionAnamnese' => 'Autre'], ['cRendu' => null], ['prescriptionSelectedRationIdsJson' => '["x"]']] as $changement) {
            $r = $this->envoyer($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => $changement + $pesee, 'baseRowVersion' => 3]])->json();
            self::assertSame('forbidden', $r['results'][0]['status']);
        }
        // Rattacher la consultation rédigée à un autre animal : refusé (permis au vétérinaire).
        $autreAnimal = $this->animal();
        $this->envoyerOk($clientA, $ws, [$this->creation('ANIMALS', $autreAnimal)]);
        $r = $this->envoyer($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => ['idAnim' => $autreAnimal['uuid']] + $pesee, 'baseRowVersion' => 3]])->json();
        self::assertSame('forbidden', $r['results'][0]['status']);
        self::assertSame('protected_column', $r['results'][0]['error']['code']);
        // Supprimer la consultation rédigée, ou l'animal (cascade) : refusé.
        $r = $this->envoyer($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => ['uuid' => $consultation['uuid']], 'baseRowVersion' => 3, 'deleted' => true]])->json();
        self::assertSame('forbidden', $r['results'][0]['status']);
        $r = $this->envoyer($clientA, $ws, [['table' => 'ANIMALS', 'row' => $animal, 'baseRowVersion' => 1, 'deleted' => true]])->json();
        self::assertSame('forbidden', $r['results'][0]['status']);
        self::assertSame('cascade_forbidden', $r['results'][0]['error']['code']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS WHERE deleted = 1'));

        // Rations : vétérinaires seulement. Lot mixte : chaque modification selon sa table.
        $ration = $this->ration($consultation['uuid']);
        $pesee2 = $this->pesee($animal['uuid']);
        $r = $this->envoyerOk($clientA, $ws, [$this->creation('RATIONS', $ration), $this->creation('WEIGHT', $pesee2)]);
        self::assertSame('forbidden', $r['results'][0]['status']);
        self::assertSame('insufficient_role', $r['results'][0]['error']['code']);
        self::assertSame('applied', $r['results'][1]['status']);
        self::assertSame('applied', $this->envoyerOk($clientV, $ws, [$this->creation('RATIONS', $ration)])['results'][0]['status']);

        // Une ration vivante empêche l'assistant de supprimer même une consultation sans compte rendu.
        $simple = $this->consultation($animal['uuid']);
        $rationSimple = $this->ration($simple['uuid']);
        $this->envoyerOk($clientV, $ws, [$this->creation('CONSULTATIONS', $simple), $this->creation('RATIONS', $rationSimple)]);
        $r = $this->envoyer($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => $simple, 'baseRowVersion' => 1, 'deleted' => true]])->json();
        self::assertSame('cascade_forbidden', $r['results'][0]['error']['code']);
        // Ni de la rattacher à un autre animal ; sans ration ni compte rendu, c'est permis.
        $r = $this->envoyer($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => ['idAnim' => $autreAnimal['uuid']] + $simple, 'baseRowVersion' => 1]])->json();
        self::assertSame('protected_column', $r['results'][0]['error']['code']);
        $libre = $this->consultation($animal['uuid']);
        $this->envoyerOk($clientA, $ws, [$this->creation('CONSULTATIONS', $libre)]);
        $r = $this->envoyerOk($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => ['idAnim' => $autreAnimal['uuid']] + $libre, 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status']);
    }

    public function testAssistantEtListesDePrescriptionVides(): void
    {
        // Les applications (et la version web) écrivent les listes vides de la prescription « [] ».
        $veto = $this->createUser('v@example.org');
        $assistant = $this->createUser('a@example.org');
        $ws = $this->cabinet($veto);
        $this->app->workspaces()->addMember($ws, $assistant->id, Role::ASSISTANT);
        $clientA = $this->client()->actingAs($assistant);
        $animal = $this->animal();
        $vides = [
            'prescriptionSelectedConseilIdsJson' => '[]',
            'prescriptionLocalHtmlSectionsJson' => '[]',
            'prescriptionSelectedRationIdsJson' => '[]',
            'prescriptionAnamnese' => '',
        ];
        $consultation = $this->consultation($animal['uuid'], $vides);
        $r = $this->envoyerOk($clientA, $ws, [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation)]);
        self::assertSame(['applied', 'applied'], array_column($r['results'], 'status'));

        // Autre écriture du vide (null) : permise ; une liste remplie reste refusée.
        $autreVide = ['prescriptionSelectedRationIdsJson' => null, 'weight' => 13.0] + $consultation;
        $r = $this->envoyerOk($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => $autreVide, 'baseRowVersion' => 1]]);
        self::assertSame('applied', $r['results'][0]['status']);
        $remplie = ['prescriptionSelectedConseilIdsJson' => '["c1"]'] + $autreVide;
        $r = $this->envoyer($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => $remplie, 'baseRowVersion' => 2]])->json();
        self::assertSame('protected_column', $r['results'][0]['error']['code']);

        // Sans compte rendu ni prescription, l'assistant peut la supprimer.
        $r = $this->envoyerOk($clientA, $ws, [['table' => 'CONSULTATIONS', 'row' => ['uuid' => $consultation['uuid']], 'baseRowVersion' => 2, 'deleted' => true]]);
        self::assertSame('applied', $r['results'][0]['status']);
    }

    // --- Suppression, cascade, restauration ---------------------------------

    public function testSuppressionEnCascadeEtRestauration(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $lignes = $this->dossierComplet($this->alimentPartage());
        $this->envoyerOk($client, $ws, array_map(fn (array $l): array => $this->creation($l[0], $l[1]), $lignes));
        $animal = $lignes[0][1];
        $journal = $this->animal();
        $this->envoyerOk($client, $ws, [$this->creation('WEIGHT_FORECAST_LOGS', $this->ligne('WEIGHT_FORECAST_LOGS', [
            'uuid' => Uuid::v4(), 'animalUuid' => $animal['uuid'], 'createdAt' => 1765627200000,
        ])), $this->creation('ANIMALS', $journal)]);

        // Suppression de l'animal : clé seule suffit.
        $r = $this->envoyerOk($client, $ws, [['table' => 'ANIMALS', 'row' => ['uuid' => $animal['uuid']], 'baseRowVersion' => 1, 'deleted' => true]]);
        self::assertSame(3, $r['revision']);
        self::assertSame(2, $r['results'][0]['rowVersion']);

        $pull = $client->get("/workspaces/$ws/sync?since=2")->json();
        self::assertSame(
            ['ANIMALS', 'CONSULTATIONS', 'WEIGHT', 'RATIONS', 'SUPPLEMENTAL_VARIABLES', 'ALIMENTS', 'RATION_SUPPLEMENTAL_VARIABLES'],
            array_column($pull['changes'], 'table')
        );
        foreach ($pull['changes'] as $change) {
            self::assertTrue($change['deleted']);
            self::assertSame(3, $change['revision']);
            self::assertSame(2, $change['rowVersion']);
        }
        // Une ligne supprimée ne garde que sa clé et ses liens : son contenu (nom du
        // propriétaire, compte rendu, description…) est vidé en base, pas seulement masqué.
        $supprime = $pull['changes'][0]['row'];
        self::assertSame($animal['uuid'], $supprime['uuid']);
        self::assertSame(array_keys($animal), array_keys($supprime), 'mêmes colonnes, pour les applications');
        self::assertNull($supprime['nom']);
        self::assertNull($supprime['ownerName']);
        self::assertNull($this->db()->fetchValue('SELECT ownerName_enc FROM ANIMALS WHERE uuid = ?', [$animal['uuid']]));
        $consultationSupprimee = $pull['changes'][1]['row'];
        self::assertSame($animal['uuid'], $consultationSupprimee['idAnim'], 'lien gardé');
        self::assertNull($consultationSupprimee['observation']);
        self::assertNull($this->db()->fetchValue('SELECT description_enc FROM RATIONS WHERE deleted = 1 LIMIT 1'));
        // Aucune suppression physique ; le journal de prévision (sans clé étrangère Room) et l'autre animal restent.
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM WEIGHT_FORECAST_LOGS'));

        // Supprimer à nouveau : déjà fait, rien à écrire.
        $r = $this->envoyer($client, $ws, [['table' => 'CONSULTATIONS', 'row' => ['uuid' => $lignes[1][1]['uuid']], 'baseRowVersion' => 1, 'deleted' => true]])->json();
        self::assertSame(['index' => 0, 'status' => 'applied', 'rowVersion' => 2, 'unchanged' => true], $r['results'][0]);
        self::assertSame(3, $r['revision']);
        // Supprimer une ligne que le serveur n'a jamais eue : rien à faire.
        $r = $this->envoyer($client, $ws, [['table' => 'ANIMALS', 'row' => ['uuid' => Uuid::v4()], 'baseRowVersion' => null, 'deleted' => true]])->json();
        self::assertSame('applied', $r['results'][0]['status']);
        self::assertSame(3, $r['revision']);

        // Une ration sur la consultation supprimée : parent absent.
        $r = $this->envoyer($client, $ws, [$this->creation('RATIONS', $this->ration($lignes[1][1]['uuid']))])->json();
        self::assertSame('parent_missing', $r['results'][0]['error']['code']);
        // Restaurer la consultation avant l'animal : parent supprimé.
        $r = $this->envoyer($client, $ws, [['table' => 'CONSULTATIONS', 'row' => $lignes[1][1], 'baseRowVersion' => 2]])->json();
        self::assertSame('parent_missing', $r['results'][0]['error']['code']);

        // Restauration : animal puis consultation dans le même envoi (ordre indifférent).
        $r = $this->envoyerOk($client, $ws, [
            ['table' => 'CONSULTATIONS', 'row' => $lignes[1][1], 'baseRowVersion' => 2, 'deleted' => false],
            ['table' => 'ANIMALS', 'row' => $animal, 'baseRowVersion' => 2, 'deleted' => false],
        ]);
        self::assertSame(['applied', 'applied'], array_column($r['results'], 'status'));
        self::assertSame(4, $r['revision']);
        $pull = $client->get("/workspaces/$ws/sync?since=3")->json();
        self::assertSame(['ANIMALS', 'CONSULTATIONS'], array_column($pull['changes'], 'table'));
        self::assertSame([false, false], array_column($pull['changes'], 'deleted'));
        self::assertSame([3, 3], array_column($pull['changes'], 'rowVersion'));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deleted FROM RATIONS'), 'les enfants restent supprimés');
    }

    public function testParentEtReferencesManquants(): void
    {
        $alice = $this->createUser('alice@example.org');
        $bruno = $this->createUser('bruno@example.org');
        $wsA = $this->personnel($alice);
        $wsB = $this->personnel($bruno);
        $clientA = $this->client()->actingAs($alice);
        $clientB = $this->client()->actingAs($bruno);

        $r = $this->envoyer($clientA, $wsA, [$this->creation('CONSULTATIONS', $this->consultation(Uuid::v4()))])->json();
        self::assertSame('rejected', $r['results'][0]['status']);
        self::assertSame('parent_missing', $r['results'][0]['error']['code']);
        self::assertSame(0, $r['revision']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM CONSULTATIONS'));
        self::assertSame(0, $this->app->revisions()->current($wsA), 'aucune révision consommée');

        // Aliment personnel de B : invisible pour une ration de A.
        $alimentB = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Recette maison de Bruno']);
        $this->envoyerOk($clientB, $wsB, [$this->creation('FOOD', $alimentB)]);
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid']);
        $ration = $this->ration($consultation['uuid']);
        $this->envoyerOk($clientA, $wsA, [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation), $this->creation('RATIONS', $ration)]);
        foreach ([$alimentB['uuid'], Uuid::v4()] as $refAliment) {
            $r = $this->envoyer($clientA, $wsA, [$this->creation('ALIMENTS', $this->lignAliment($refAliment, $ration['uuid']))]);
            $resultat = $r->json()['results'][0];
            self::assertSame('rejected', $resultat['status']);
            self::assertSame('reference_missing', $resultat['error']['code']);
            self::assertStringNotContainsString('Bruno', $r->body());
        }
        // Son propre aliment personnel : permis ; deux lignes pour le même aliment dans une ration : refusé.
        $alimentA = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Ration ménagère']);
        $r = $this->envoyerOk($clientA, $wsA, [
            $this->creation('ALIMENTS', $this->lignAliment($alimentA['uuid'], $ration['uuid'])),
            $this->creation('FOOD', $alimentA),
            $this->creation('ALIMENTS', $this->lignAliment($alimentA['uuid'], $ration['uuid'])),
        ]);
        self::assertSame(['applied', 'applied', 'rejected'], array_column($r['results'], 'status'));
        self::assertSame('unique_violation', $r['results'][2]['error']['code']);

        // L'aliment utilisé par une ligne de ration vivante ne se supprime pas.
        $r = $this->envoyer($clientA, $wsA, [['table' => 'FOOD', 'row' => $alimentA, 'baseRowVersion' => 1, 'deleted' => true]])->json();
        self::assertSame('still_referenced', $r['results'][0]['error']['code']);
    }

    public function testLignePartageeEnLectureSeule(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $partage = $this->alimentPartage();
        $this->insererPartage('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $partage['uuid'], 'nutrientLabel' => 'PROT', 'value' => 25.0]));

        $r = $this->envoyer($client, $ws, [
            ['table' => 'FOOD', 'row' => ['nameDef' => 'Modifié'] + $partage, 'baseRowVersion' => null],
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $partage['uuid'], 'nutrientLabel' => 'PROT', 'value' => 99.0])),
        ])->json();
        self::assertSame(['read_only', 'read_only'], array_column($r['results'], 'status'));
        self::assertSame('shared_row', $r['results'][0]['error']['code']);
        $r = $this->envoyer($client, $ws, [['table' => 'FOOD', 'row' => $partage, 'baseRowVersion' => 1, 'deleted' => true]])->json();
        self::assertSame('read_only', $r['results'][0]['status']);
        self::assertSame('Croquettes partagées', $this->db()->fetchValue('SELECT nameDef FROM FOOD'));
        self::assertSame(25.0, (float) $this->db()->fetchValue('SELECT value FROM NUTRIENT_VALUES'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM FOOD'));
        // Une valeur nutritionnelle nouvelle sur un aliment partagé : la fiche est en lecture seule.
        $r = $this->envoyer($client, $ws, [$this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $partage['uuid'], 'nutrientLabel' => 'FAT']))])->json();
        self::assertSame('read_only', $r['results'][0]['status']);
        self::assertSame('shared_row', $r['results'][0]['error']['code']);
    }

    // --- Validation des lignes ----------------------------------------------

    public function testLignesInvalidesRefuseesSansEcriture(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal();
        $sansNom = $animal;
        unset($sansNom['nom']);

        $cas = [
            'unknown_column' => ['table' => 'ANIMALS', 'row' => $animal + ['workspace_id' => $ws]],
            'unknown_column ' => ['table' => 'ANIMALS', 'row' => ['UUID' => 'x'] + $animal],
            'missing_column' => ['table' => 'ANIMALS', 'row' => $sansNom],
            'invalid_type' => ['table' => 'ANIMALS', 'row' => ['sexId' => '1'] + $animal],
            'invalid_type ' => ['table' => 'ANIMALS', 'row' => ['dead' => 2] + $animal],
            'invalid_type  ' => ['table' => 'ANIMALS', 'row' => ['sexId' => 2147483648] + $animal],
            'invalid_type   ' => ['table' => 'CONSULTATIONS', 'row' => ['weight' => '12'] + $this->consultation($animal['uuid'])],
            'invalid_type    ' => ['table' => 'ANIMALS', 'row' => ['nom' => 12] + $animal],
            'null_not_allowed' => ['table' => 'ANIMALS', 'row' => ['exam' => null] + $animal],
            'null_not_allowed ' => ['table' => 'ANIMALS', 'row' => ['uuid' => null] + $animal],
            'value_too_long' => ['table' => 'ANIMALS', 'row' => ['uuid' => str_repeat('é', 192)] + $animal],
            'unknown_table' => ['table' => 'users', 'row' => $animal],
            'unknown_table ' => ['table' => 'catalog_versions', 'row' => []],
            'invalid_row' => ['table' => 'ANIMALS', 'row' => [1, 2]],
            'invalid_change' => ['table' => 'ANIMALS', 'row' => $animal, 'baseRowVersion' => 0],
            'invalid_change ' => ['table' => 'ANIMALS', 'row' => $animal, 'deleted' => 'non'],
            'invalid_change  ' => ['table' => 'ANIMALS', 'row' => $animal, 'workspace_id' => $ws],
            'invalid_change   ' => 'texte',
        ];
        $r = $this->envoyer($client, $ws, array_values($cas));
        self::assertSame(200, $r->status());
        $json = $r->json();
        self::assertSame(0, $json['revision']);
        self::assertSame(array_map('trim', array_keys($cas)), array_column(array_column($json['results'], 'error'), 'code'));
        self::assertSame(array_fill(0, count($cas), 'rejected'), array_column($json['results'], 'status'));
        self::assertSame(range(0, count($cas) - 1), array_column($json['results'], 'index'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));

        // Booléens 0/1 et entier pour un double acceptés ; la ligne revient typée.
        $r = $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', ['dead' => 1, 'exam' => 0] + $animal)]);
        self::assertSame('applied', $r['results'][0]['status']);
        $row = $client->get("/workspaces/$ws/sync")->json()['changes'][0]['row'];
        self::assertTrue($row['dead']);
        self::assertFalse($row['exam']);

        self::assertSame(422, $this->envoyer($client, $ws, null)->status());
        self::assertSame(422, $client->post("/workspaces/$ws/sync", ['changes' => ['a' => 1]])->status());
    }

    public function testLotTropGrosRefuse(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $changes = [];
        for ($i = 0; $i < 501; $i++) {
            $changes[] = $this->creation('ANIMALS', $this->animal());
        }
        $r = $this->envoyer($client, $ws, $changes);
        self::assertSame(413, $r->status());
        self::assertSame('too_many_changes', $r->error());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));

        array_pop($changes);
        $r = $this->envoyerOk($client, $ws, $changes);
        self::assertCount(500, $r['results']);
        self::assertSame(1, $r['revision']);
    }

    // --- Tables particulières -----------------------------------------------

    public function testNotesDExamenIndexAveugle(): void
    {
        $alice = $this->createUser('alice@example.org');
        $bruno = $this->createUser('bruno@example.org');
        $wsA = $this->cabinet($alice, 'École A');
        $wsB = $this->cabinet($bruno, 'École B');
        $clientA = $this->client()->actingAs($alice);
        $clientB = $this->client()->actingAs($bruno);

        $note = $this->ligne('EXAM_GRADES', [
            'examId' => 'EXAM-2026', 'exerciseId' => 'ex1', 'studentId' => 'etudiant-42',
            'animalName' => 'Médor', 'autoScore' => 12.5, 'finalScore' => 12.5, 'detailsJson' => '{}',
            'updatedAtEpochMs' => 1765627200123,
        ]);
        $regle = $this->ligne('EXAM_GRADING_RULES', ['examId' => 'EXAM-2026', 'exerciseId' => 'ex1', 'rulesJson' => '[]', 'updatedAtEpochMs' => 1]);
        $this->envoyerOk($clientA, $wsA, [$this->creation('EXAM_GRADES', $note), $this->creation('EXAM_GRADING_RULES', $regle)]);
        // Même examen, même étudiant dans une autre école : aucune collision.
        $r = $this->envoyerOk($clientB, $wsB, [$this->creation('EXAM_GRADES', ['finalScore' => 8.0] + $note), $this->creation('EXAM_GRADING_RULES', $regle)]);
        self::assertSame(['applied', 'applied'], array_column($r['results'], 'status'));

        $lignes = $this->db()->fetchAll('SELECT * FROM EXAM_GRADES ORDER BY workspace_id');
        self::assertCount(2, $lignes);
        self::assertNotSame($lignes[0]['studentId_bidx'], $lignes[1]['studentId_bidx']);
        foreach ($lignes as $ligne) {
            self::assertMatchesRegularExpression('/^[0-9a-f]{64}$/', (string) $ligne['studentId_bidx']);
            self::assertStringNotContainsString('etudiant-42', (string) $ligne['studentId_enc']);
            self::assertStringNotContainsString('Médor', (string) $ligne['animalName_enc']);
        }

        // Mise à jour retrouvée par l'index aveugle.
        $r = $this->envoyerOk($clientA, $wsA, [['table' => 'EXAM_GRADES', 'row' => ['manualScore' => 14.0, 'finalScore' => 14.0] + $note, 'baseRowVersion' => 1]]);
        self::assertSame(2, $r['results'][0]['rowVersion']);
        $pullA = $clientA->get("/workspaces/$wsA/sync?since=1")->json();
        self::assertSame(array_replace($note, ['manualScore' => 14.0, 'finalScore' => 14.0]), $pullA['changes'][0]['row']);
        $pullB = $clientB->get("/workspaces/$wsB/sync")->json()['changes'];
        self::assertSame(['EXAM_GRADING_RULES', 'EXAM_GRADES'], array_column($pullB, 'table'));
        self::assertSame(8.0, $pullB[1]['row']['finalScore']);
        self::assertSame('etudiant-42', $pullB[1]['row']['studentId']);
        self::assertSame(1765627200123, $pullA['changes'][0]['row']['updatedAtEpochMs']);
    }

    public function testCataloguePersonnel(): void
    {
        $veto = $this->createUser('v@example.org');
        $assistant = $this->createUser('a@example.org');
        $ws = $this->cabinet($veto);
        $this->app->workspaces()->addMember($ws, $assistant->id, Role::ASSISTANT);
        $client = $this->client()->actingAs($veto);

        $aliment = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Pâtée maison', 'brand' => 'Maison', 'version' => 1]);
        $valeurs = [
            $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'PROT', 'value' => 9.5]),
            $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'FAT', 'value' => 6.0]),
        ];
        $espece = $this->ligne('ESPECES_ALIMENTS', ['id' => 7, 'refAliment' => $aliment['uuid'], 'espece' => 'CHIEN']);
        $mot = $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4(), 'label' => 'obésité']);

        $r = $this->envoyer($this->client()->actingAs($assistant), $ws, [$this->creation('FOOD', $aliment)])->json();
        self::assertSame('forbidden', $r['results'][0]['status']);

        $r = $this->envoyerOk($client, $ws, [
            $this->creation('NUTRIENT_VALUES', $valeurs[0]),
            $this->creation('ESPECES_ALIMENTS', $espece),
            $this->creation('FOOD', $aliment),
            $this->creation('NUTRIENT_VALUES', $valeurs[1]),
            $this->creation('CONSULTATION_KEYWORDS', $mot),
            $this->creation('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4()] + $mot),
        ]);
        self::assertSame(['applied', 'applied', 'applied', 'applied', 'applied', 'rejected'], array_column($r['results'], 'status'));
        self::assertSame('unique_violation', $r['results'][5]['error']['code']);

        $ligne = $this->db()->fetchOne('SELECT workspace_id, workspace_scope, version, deprecated, remplacePar FROM FOOD');
        self::assertSame(['workspace_id' => $ws, 'workspace_scope' => $ws, 'version' => 1, 'deprecated' => 0, 'remplacePar' => null], $ligne);
        self::assertSame([$ws, $ws], array_column($this->db()->fetchAll('SELECT workspace_scope FROM NUTRIENT_VALUES'), 'workspace_scope'));

        $pull = $client->get("/workspaces/$ws/sync")->json();
        self::assertSame(['FOOD', 'ESPECES_ALIMENTS', 'NUTRIENT_VALUES', 'NUTRIENT_VALUES', 'CONSULTATION_KEYWORDS'], array_column($pull['changes'], 'table'));
        self::assertSame($aliment, $pull['changes'][0]['row']);
        // id : clé auto-incrémentée propre à chaque appareil, jamais gardée ni renvoyée.
        self::assertSame(['id' => null] + $espece, $pull['changes'][1]['row']);
        self::assertNull($this->db()->fetchValue('SELECT id FROM ESPECES_ALIMENTS'));

        // Suppression de l'aliment : ses valeurs et espèces suivent, dans la même révision.
        $r = $this->envoyerOk($client, $ws, [['table' => 'FOOD', 'row' => ['uuid' => $aliment['uuid']], 'baseRowVersion' => 1, 'deleted' => true]]);
        $pull = $client->get("/workspaces/$ws/sync?since=1")->json();
        self::assertSame(['FOOD', 'ESPECES_ALIMENTS', 'NUTRIENT_VALUES', 'NUTRIENT_VALUES'], array_column($pull['changes'], 'table'));
        self::assertSame([true, true, true, true], array_column($pull['changes'], 'deleted'));
        self::assertSame([$r['revision']], array_values(array_unique(array_column($pull['changes'], 'revision'))));
    }

    public function testReferenceNullableMiseANullALaSuppression(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $biblio = $this->ligne('BIBLIO_REFS', ['uuid' => Uuid::v4(), 'firstAuthor' => 'Martin', 'year' => 2020]);
        $equation = $this->ligne('EQUATIONS', ['uuid' => Uuid::v4(), 'name' => 'BEE', 'bibRef' => $biblio['uuid']]);
        $this->envoyerOk($client, $ws, [$this->creation('EQUATIONS', $equation), $this->creation('BIBLIO_REFS', $biblio)]);

        $r = $this->envoyerOk($client, $ws, [['table' => 'BIBLIO_REFS', 'row' => $biblio, 'baseRowVersion' => 1, 'deleted' => true]]);
        $pull = $client->get("/workspaces/$ws/sync?since=1")->json();
        self::assertSame(['BIBLIO_REFS', 'EQUATIONS'], array_column($pull['changes'], 'table'));
        self::assertSame([true, false], array_column($pull['changes'], 'deleted'));
        self::assertNull($pull['changes'][1]['row']['bibRef']);
        self::assertSame(2, $pull['changes'][1]['rowVersion']);
        self::assertSame($r['revision'], $pull['changes'][1]['revision']);
    }

    public function testErreurInattendueAnnuleToutLeLot(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid'], ['cRendu' => 'Texte']);
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation)]);
        // Valeur chiffrée altérée en base : illisible pour le serveur.
        $this->db()->execute("UPDATE CONSULTATIONS SET cRendu_enc = 'v1:1:AAAA'");

        $r = $this->envoyer($client, $ws, [
            $this->creation('ANIMALS', $this->animal()),
            ['table' => 'CONSULTATIONS', 'row' => ['weight' => 20.0] + $consultation, 'baseRowVersion' => 1],
        ]);
        self::assertSame(500, $r->status());
        self::assertSame(['error' => 'internal_error', 'message' => 'Erreur interne du serveur.'], $r->json());
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'), 'rien n\'est écrit');
        self::assertSame(1, $this->app->revisions()->current($ws));
    }

    // --- Constats de relecture ----------------------------------------------

    /**
     * Clé composée autour d'un parent d'un autre espace : la réponse est la
     * même que la ligne enfant existe ou non (aucun oracle sur son contenu).
     */
    public function testCleComposeeSousLaFicheDUnAutreEspace(): void
    {
        $a = $this->createUser('a@example.org');
        $b = $this->createUser('b@example.org');
        $wsA = $this->personnel($a);
        $wsB = $this->personnel($b);
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid']);
        $aliment = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Pâtée', 'version' => 1]);
        $this->envoyerOk($this->client()->actingAs($a), $wsA, [
            $this->creation('ANIMALS', $animal),
            $this->creation('CONSULTATIONS', $consultation),
            $this->creation('SUPPLEMENTAL_VARIABLES', $this->ligne('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation['uuid'], 'variableKind' => 3, 'value' => 2.0])),
            $this->creation('FOOD', $aliment),
            $this->creation('NUTRIENT_VALUES', $this->ligne('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'PROT', 'value' => 9.0])),
        ]);

        $suppression = static fn (string $table, array $cle): array => ['table' => $table, 'row' => $cle, 'baseRowVersion' => null, 'deleted' => true];
        $clientB = $this->client()->actingAs($b);
        $r = $this->envoyer($clientB, $wsB, [
            $suppression('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation['uuid'], 'variableKind' => 1]),
            $suppression('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation['uuid'], 'variableKind' => 3]),
            $suppression('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'FAT']),
            $suppression('NUTRIENT_VALUES', ['refAliment' => $aliment['uuid'], 'nutrientLabel' => 'PROT']),
        ])->json();
        $r2 = $this->envoyer($clientB, $wsB, [
            $this->creation('SUPPLEMENTAL_VARIABLES', $this->ligne('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation['uuid'], 'variableKind' => 1])),
            $this->creation('SUPPLEMENTAL_VARIABLES', $this->ligne('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation['uuid'], 'variableKind' => 3])),
        ])->json();
        $resultats = array_map(static fn (array $x): array => array_diff_key($x, ['index' => 0]), [...$r['results'], ...$r2['results']]);
        self::assertSame($resultats[0], $resultats[1], 'variable absente ou présente : même réponse');
        self::assertSame($resultats[2], $resultats[3], 'valeur absente ou présente : même réponse');
        self::assertSame(['status' => 'applied', 'unchanged' => true], $resultats[0]);
        self::assertSame($resultats[4], $resultats[5]);
        self::assertSame('parent_missing', $resultats[4]['error']['code']);
        self::assertSame(0, $this->app->revisions()->current($wsB));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT SUM(deleted) FROM SUPPLEMENTAL_VARIABLES'));
    }

    /**
     * Une ligne supprimée ne compte plus dans un index unique Room, et une
     * suppression du lot passe avant la création qui reprend ses valeurs.
     */
    public function testIndexUniqueApresSuppression(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $aliment = $this->alimentPartage();
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid']);
        $ration = $this->ration($consultation['uuid']);
        $x = $this->lignAliment($aliment['uuid'], $ration['uuid']);
        $mot = $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4(), 'label' => 'Obésité']);
        $this->envoyerOk($client, $ws, [
            $this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation),
            $this->creation('RATIONS', $ration), $this->creation('ALIMENTS', $x), $this->creation('CONSULTATION_KEYWORDS', $mot),
        ]);

        // Retrait puis rajout de l'aliment dans la ration (nouvelle ligne Y), dans le même lot.
        $y = ['uuid' => Uuid::v4()] + $x;
        $motBis = ['uuid' => Uuid::v4()] + $mot;
        $r = $this->envoyerOk($client, $ws, [
            $this->creation('ALIMENTS', $y),
            ['table' => 'ALIMENTS', 'row' => ['uuid' => $x['uuid']], 'baseRowVersion' => 1, 'deleted' => true],
            $this->creation('CONSULTATION_KEYWORDS', $motBis),
            ['table' => 'CONSULTATION_KEYWORDS', 'row' => ['uuid' => $mot['uuid']], 'baseRowVersion' => 1, 'deleted' => true],
        ]);
        self::assertSame(['applied', 'applied', 'applied', 'applied'], array_column($r['results'], 'status'), json_encode($r, JSON_THROW_ON_ERROR));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ALIMENTS WHERE deleted = 0'));

        // Puis en deux envois : la ligne supprimée Y ne bloque plus une nouvelle ligne Z.
        $this->envoyerOk($client, $ws, [['table' => 'ALIMENTS', 'row' => ['uuid' => $y['uuid']], 'baseRowVersion' => 1, 'deleted' => true]]);
        $r = $this->envoyerOk($client, $ws, [$this->creation('ALIMENTS', ['uuid' => Uuid::v4()] + $x)]);
        self::assertSame('applied', $r['results'][0]['status']);
        // Une ligne vivante bloque toujours.
        $r = $this->envoyer($client, $ws, [$this->creation('ALIMENTS', ['uuid' => Uuid::v4()] + $x)])->json();
        self::assertSame('unique_violation', $r['results'][0]['error']['code']);
        // Restaurer une ligne supprimée dont les valeurs sont reprises : refusé aussi.
        $r = $this->envoyer($client, $ws, [['table' => 'ALIMENTS', 'row' => $y, 'baseRowVersion' => 2]])->json();
        self::assertSame('unique_violation', $r['results'][0]['error']['code']);
    }

    /** Deux modifications de la même ligne dans un lot : toutes refusées, rien n'est écrit. */
    public function testMemeLigneDeuxFoisDansUnLot(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid']);
        $variable = $this->ligne('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation['uuid'], 'variableKind' => 3, 'value' => 2.0]);
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation), $this->creation('SUPPLEMENTAL_VARIABLES', $variable)]);

        $r = $this->envoyer($client, $ws, [
            ['table' => 'SUPPLEMENTAL_VARIABLES', 'row' => $variable, 'baseRowVersion' => 1, 'deleted' => true],
            $this->creation('SUPPLEMENTAL_VARIABLES', ['value' => 9.0] + $variable),
            $this->creation('ANIMALS', $this->animal()),
        ])->json();
        self::assertSame(['rejected', 'rejected', 'applied'], array_column($r['results'], 'status'));
        self::assertSame(['duplicate_change', 'duplicate_change'], [$r['results'][0]['error']['code'], $r['results'][1]['error']['code']]);
        $variable = $this->db()->fetchOne('SELECT deleted, value, row_version FROM SUPPLEMENTAL_VARIABLES');
        self::assertSame([0, 2.0, 1], [(int) $variable['deleted'], (float) $variable['value'], (int) $variable['row_version']], 'la ligne n\'a pas bougé');
    }

    /**
     * Supprimer une ration et l'aliment personnel qu'elle utilise dans le même
     * lot : la cascade de la ration libère l'aliment (refus rejoué).
     */
    public function testSuppressionDUneRationEtDeSonAliment(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $aliment = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Pâtée maison', 'version' => 1]);
        $lignes = $this->dossierComplet($aliment);
        $this->envoyerOk($client, $ws, [$this->creation('FOOD', $aliment), ...array_map(fn (array $l): array => $this->creation($l[0], $l[1]), $lignes)]);
        $ration = $lignes[3][1];

        $r = $this->envoyerOk($client, $ws, [
            ['table' => 'RATIONS', 'row' => ['uuid' => $ration['uuid']], 'baseRowVersion' => 1, 'deleted' => true],
            ['table' => 'FOOD', 'row' => ['uuid' => $aliment['uuid']], 'baseRowVersion' => 1, 'deleted' => true],
        ]);
        self::assertSame(['applied', 'applied'], array_column($r['results'], 'status'), json_encode($r, JSON_THROW_ON_ERROR));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deleted FROM FOOD'));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT deleted FROM ALIMENTS'));

        // Un aliment toujours cité par une ligne vivante reste refusé.
        $autre = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Autre', 'version' => 1]);
        $lignes = $this->dossierComplet($autre);
        $this->envoyerOk($client, $ws, [$this->creation('FOOD', $autre), ...array_map(fn (array $l): array => $this->creation($l[0], $l[1]), $lignes)]);
        $r = $this->envoyer($client, $ws, [['table' => 'FOOD', 'row' => ['uuid' => $autre['uuid']], 'baseRowVersion' => 1, 'deleted' => true]])->json();
        self::assertSame('still_referenced', $r['results'][0]['error']['code']);
    }

    /**
     * Supprimer une équation personnelle supprime les liens de référentiels
     * de l'espace qui la citent (comme la cascade de Room).
     */
    public function testSuppressionDUneEquationPersonnelleCitee(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $equation = $this->ligne('EQUATIONS', ['uuid' => Uuid::v4(), 'name' => 'BEE']);
        $referentiel = $this->ligne('REFERENCE_EV', ['uuid' => Uuid::v4(), 'nom' => 'Chien adulte']);
        $lien = $this->ligne('REFERENCE_EV_EQUATIONS', ['referenceEvId' => $referentiel['uuid'], 'equationType' => 'BEE', 'equationId' => $equation['uuid']]);
        $r = $this->envoyerOk($client, $ws, [$this->creation('EQUATIONS', $equation), $this->creation('REFERENCE_EV', $referentiel), $this->creation('REFERENCE_EV_EQUATIONS', $lien)]);
        self::assertSame(['applied', 'applied', 'applied'], array_column($r['results'], 'status'));

        $r = $this->envoyerOk($client, $ws, [['table' => 'EQUATIONS', 'row' => ['uuid' => $equation['uuid']], 'baseRowVersion' => 1, 'deleted' => true]]);
        $pull = $client->get("/workspaces/$ws/sync?since=1")->json();
        self::assertSame(['EQUATIONS', 'REFERENCE_EV_EQUATIONS'], array_column($pull['changes'], 'table'));
        self::assertSame([true, true], array_column($pull['changes'], 'deleted'));
        self::assertSame([$r['revision'], $r['revision']], array_column($pull['changes'], 'revision'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM REFERENCE_EV'), 'le référentiel reste');
    }

    /** Une clé suivie d'une espace (égale à la clé sans espace pour le serveur) est refusée. */
    public function testCleFinissantParUneEspace(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $nutriment = $this->ligne('CUSTOM_NUTRIENTS', ['label' => 'Fer', 'displayName' => 'Fer']);
        $this->envoyerOk($client, $ws, [$this->creation('CUSTOM_NUTRIENTS', $nutriment)]);

        $aliment = $this->alimentPartage();
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid']);
        $ration = $this->ration($consultation['uuid']);
        $r = $this->envoyer($client, $ws, [
            ['table' => 'CUSTOM_NUTRIENTS', 'row' => ['label' => 'Fer  ', 'displayName' => 'Écrasé'] + $nutriment, 'baseRowVersion' => 1],
            $this->creation('CUSTOM_NUTRIENTS', ['label' => 'Fer '] + $nutriment),
            $this->creation('ANIMALS', $animal),
            $this->creation('CONSULTATIONS', $consultation),
            $this->creation('RATIONS', $ration),
            $this->creation('ALIMENTS', $this->lignAliment($aliment['uuid'] . ' ', $ration['uuid'])),
            ['table' => 'ANIMALS', 'row' => ['uuid' => $animal['uuid'] . ' '], 'baseRowVersion' => 1, 'deleted' => true],
        ])->json();
        self::assertSame(['rejected', 'rejected', 'applied', 'applied', 'applied', 'rejected', 'rejected'], array_column($r['results'], 'status'));
        self::assertSame('invalid_key', $r['results'][0]['error']['code']);
        self::assertSame('invalid_key', $r['results'][5]['error']['code'], 'clé étrangère comprise');
        self::assertSame('Fer', $this->db()->fetchValue('SELECT displayName FROM CUSTOM_NUTRIENTS'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT deleted FROM ANIMALS'));
    }

    /**
     * Ligne écrite puis rattrapée par la cascade d'une suppression du même
     * lot : le résultat donne sa version finale et deleted.
     */
    public function testVersionFinaleApresCascadeDuMemeLot(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid']);
        $biblio = $this->ligne('BIBLIO_REFS', ['uuid' => Uuid::v4(), 'firstAuthor' => 'Martin']);
        $equation = $this->ligne('EQUATIONS', ['uuid' => Uuid::v4(), 'name' => 'BEE', 'bibRef' => $biblio['uuid']]);
        $this->envoyerOk($client, $ws, [
            $this->creation('ANIMALS', $animal), $this->creation('CONSULTATIONS', $consultation),
            $this->creation('BIBLIO_REFS', $biblio), $this->creation('EQUATIONS', $equation),
        ]);

        $r = $this->envoyerOk($client, $ws, [
            ['table' => 'CONSULTATIONS', 'row' => ['weight' => 13.0] + $consultation, 'baseRowVersion' => 1],
            ['table' => 'ANIMALS', 'row' => ['uuid' => $animal['uuid']], 'baseRowVersion' => 1, 'deleted' => true],
            ['table' => 'EQUATIONS', 'row' => ['name' => 'BEE 2'] + $equation, 'baseRowVersion' => 1],
            ['table' => 'BIBLIO_REFS', 'row' => ['uuid' => $biblio['uuid']], 'baseRowVersion' => 1, 'deleted' => true],
        ]);
        self::assertSame(['index' => 0, 'status' => 'applied', 'rowVersion' => 3, 'deleted' => true], $r['results'][0]);
        self::assertSame(['index' => 1, 'status' => 'applied', 'rowVersion' => 2], $r['results'][1]);
        self::assertSame(['index' => 2, 'status' => 'applied', 'rowVersion' => 3], $r['results'][2], 'mise à NULL de bibRef après la mise à jour');
        $c = $this->db()->fetchOne('SELECT row_version, deleted FROM CONSULTATIONS');
        self::assertSame([3, 1], [(int) $c['row_version'], (int) $c['deleted']]);
    }

    /**
     * Clé à portée ou index unique déjà pris par une ligne PARTAGÉE vivante :
     * une seule clé dans la base Room du client, création refusée.
     */
    public function testCleDejaPriseParLaBasePartagee(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $this->insererPartage('CONSULTATION_KEYWORDS', $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4(), 'label' => 'Obésité']));
        $this->insererPartage('CUSTOM_NUTRIENTS', $this->ligne('CUSTOM_NUTRIENTS', ['label' => 'Fer', 'displayName' => 'Fer']));
        $this->insererPartage('HTML_SECTIONS', $this->ligne('HTML_SECTIONS', ['id' => 'conseil_promenades', 'title' => 'Promenades']));
        $supprimee = $this->ligne('CUSTOM_NUTRIENTS', ['label' => 'Zinc', 'displayName' => 'Zinc']);
        $this->insererPartage('CUSTOM_NUTRIENTS', $supprimee);
        $this->db()->execute("UPDATE CUSTOM_NUTRIENTS SET deleted = 1 WHERE label = 'Zinc'");

        $r = $this->envoyer($client, $ws, [
            $this->creation('CONSULTATION_KEYWORDS', $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4(), 'label' => 'Obésité'])),
            $this->creation('CUSTOM_NUTRIENTS', $this->ligne('CUSTOM_NUTRIENTS', ['label' => 'Fer', 'displayName' => 'Mon fer'])),
            $this->creation('HTML_SECTIONS', $this->ligne('HTML_SECTIONS', ['id' => 'conseil_promenades', 'title' => 'À moi'])),
            $this->creation('CUSTOM_NUTRIENTS', $supprimee),
            $this->creation('CONSULTATION_KEYWORDS', $this->ligne('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4(), 'label' => 'Maigreur'])),
        ])->json();
        self::assertSame(['rejected', 'rejected', 'rejected', 'applied', 'applied'], array_column($r['results'], 'status'));
        self::assertSame(['unique_violation', 'id_unavailable', 'id_unavailable'], array_map(static fn (array $x): string => $x['error']['code'], array_slice($r['results'], 0, 3)));
    }

    /** Ligne trop grosse : refusée seule ; corps trop gros : 413 avant toute lecture. */
    public function testTaillesBornees(): void
    {
        $this->app = $this->createApp(['sync' => ['max_row_bytes' => 4096], 'http' => ['max_body_bytes' => 20000]]);
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $r = $this->envoyerOk($client, $ws, [
            $this->creation('ANIMALS', $this->animal(['summary' => str_repeat('a', 2500), 'herdTypesJson' => str_repeat('b', 2500)])),
            $this->creation('ANIMALS', $this->animal(['summary' => str_repeat('a', 2500)])),
        ]);
        self::assertSame(['rejected', 'applied'], array_column($r['results'], 'status'));
        self::assertSame('value_too_long', $r['results'][0]['error']['code']);

        $r = $this->envoyer($client, $ws, [$this->creation('ANIMALS', $this->animal(['summary' => str_repeat('a', 25000)]))]);
        self::assertSame(413, $r->status());
        self::assertSame('too_large', $r->json()['error']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));
    }

    /** Lignes supprimées avant le nettoyage à la suppression : vidées par la tâche planifiée. */
    public function testTachePlanifieeVideLesAnciennesLignesSupprimees(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal();
        $vivant = $this->animal();
        $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $animal), $this->creation('ANIMALS', $vivant)]);
        // Ancienne suppression : la marque seule, le contenu resté en base.
        $this->db()->execute('UPDATE ANIMALS SET deleted = 1 WHERE uuid = ?', [$animal['uuid']]);
        $avant = $this->db()->fetchOne('SELECT row_version, server_revision FROM ANIMALS WHERE uuid = ?', [$animal['uuid']]);

        self::assertSame(1, $this->app->purger()->run()['deletedRows']);
        $ligne = $this->db()->fetchOne('SELECT * FROM ANIMALS WHERE uuid = ?', [$animal['uuid']]);
        self::assertNull($ligne['ownerName_enc']);
        self::assertNull($ligne['nom_enc']);
        self::assertSame([$avant['row_version'], $avant['server_revision']], [$ligne['row_version'], $ligne['server_revision']], 'ni version ni révision changées');
        self::assertNotNull($this->db()->fetchValue('SELECT ownerName_enc FROM ANIMALS WHERE uuid = ?', [$vivant['uuid']]), 'ligne vivante intacte');
        self::assertSame(0, $this->app->purger()->run()['deletedRows'], 'rien à refaire');
    }

    /** Route publique : quelques champs seulement, 64 Kio au plus. */
    public function testCorpsDUneRoutePubliqueBorne(): void
    {
        $r = $this->client()->post('/auth/login', ['email' => 'a@example.org', 'password' => str_repeat('x', 70000)]);
        self::assertSame(413, $r->status());
        self::assertSame('too_large', $r->json()['error']);
    }

    /** Une ligne cite un nombre borné de fiches (chacune coûte des requêtes). */
    public function testNombreDeFichesCiteesBorne(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $animal = $this->animal();
        $ids = array_map(static fn (int $i): string => "ref-$i", range(1, 201));
        $r = $this->envoyerOk($client, $ws, [
            $this->creation('ANIMALS', $animal),
            $this->creation('CONSULTATIONS', $this->consultation($animal['uuid'], ['referencesMaladiesJson' => json_encode($ids)])),
        ]);
        self::assertSame(['applied', 'rejected'], array_column($r['results'], 'status'));
        self::assertSame('too_many_citations', $r['results'][1]['error']['code']);
    }

    // --- Concurrence entre espaces --------------------------------------------

    /**
     * Deux envois d'espaces différents créent au même moment des clés voisines
     * (même intervalle de l'index) : aucun verrou d'intervalle, aucune attente.
     * L'autre envoi est intercalé entre la recherche (FOR UPDATE) et l'INSERT
     * de celui-ci, avec la même séquence.
     */
    public function testCreationsSimultaneesDansDeuxEspaces(): void
    {
        $a = $this->createUser('a@example.org');
        $b = $this->createUser('b@example.org');
        $wsA = $this->personnel($a);
        $wsB = $this->personnel($b);
        foreach (['rv-100', 'rv-900'] as $uuid) {
            $this->insererLigneDEspace('ANIMALS', $wsB, $this->animal(['uuid' => $uuid]));
        }
        [$pdo, $client] = $this->clientIntercale($a);
        $autre = $this->nouvelleConnexion();
        $autre->execute('SET SESSION innodb_lock_wait_timeout = 1');
        $pdo->avant('/^INSERT INTO `ANIMALS`/', function () use ($autre, $wsB): void {
            // Même séquence qu'un envoi de l'espace B (READ COMMITTED, recherche verrouillante, INSERT).
            $autre->transaction(function (\VetNutri\Db\Database $db) use ($wsB): void {
                self::assertNull($db->fetchOne("SELECT * FROM ANIMALS WHERE uuid = 'rv-300' FOR UPDATE"));
                $this->insererLigneDEspace('ANIMALS', $wsB, $this->animal(['uuid' => 'rv-300']), $db);
            }, \VetNutri\Db\Database::READ_COMMITTED);
        });
        $r = $this->envoyerOk($client, $wsA, [$this->creation('ANIMALS', $this->animal(['uuid' => 'rv-500']))]);
        self::assertSame('applied', $r['results'][0]['status']);
        self::assertSame(4, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));
    }

    /**
     * Le même identifiant créé par un autre espace entre la recherche et
     * l'INSERT : id_unavailable pour cette modification seule, le reste du
     * lot est appliqué (pas de 500).
     */
    public function testMemeIdentifiantCreeAuMemeMomentParUnAutreEspace(): void
    {
        $a = $this->createUser('a@example.org');
        $b = $this->createUser('b@example.org');
        $wsA = $this->personnel($a);
        $wsB = $this->personnel($b);
        $convoite = $this->animal();
        [$pdo, $client] = $this->clientIntercale($a);
        $pdo->avant('/^INSERT INTO `ANIMALS`/', function () use ($wsB, $convoite): void {
            $this->insererLigneDEspace('ANIMALS', $wsB, $convoite, $this->nouvelleConnexion());
        });
        $r = $this->envoyerOk($client, $wsA, [$this->creation('ANIMALS', $convoite), $this->creation('ANIMALS', $this->animal())]);
        self::assertSame(['rejected', 'applied'], array_column($r['results'], 'status'));
        self::assertSame('id_unavailable', $r['results'][0]['error']['code']);
        self::assertSame($wsB, $this->db()->fetchValue('SELECT workspace_id FROM ANIMALS WHERE uuid = ?', [$convoite['uuid']]));
        self::assertSame(1, $this->app->revisions()->current($wsA));
    }

    // --- Révisions -----------------------------------------------------------

    public function testRevisionsMonotonesEtSansDoublon(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        // Deux « appareils » sur deux connexions distinctes, envois alternés.
        $clientA = $this->client()->actingAs($user);
        $clientB = $this->client($this->createApp([], $this->nouvelleConnexion()))->actingAs($user);

        $revisions = [];
        for ($i = 0; $i < 6; $i++) {
            $client = $i % 2 === 0 ? $clientA : $clientB;
            $revisions[] = $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $this->animal()), $this->creation('ANIMALS', $this->animal())])['revision'];
            if ($i === 2) {
                // Lot entièrement refusé : la révision n'est pas consommée.
                $r = $this->envoyer($client, $ws, [$this->creation('CONSULTATIONS', $this->consultation(Uuid::v4()))])->json();
                self::assertSame(3, $r['revision']);
            }
        }
        self::assertSame([1, 2, 3, 4, 5, 6], $revisions);
        self::assertSame(6, $this->app->revisions()->current($ws));
        $parRevision = $this->db()->fetchAll('SELECT server_revision AS r, COUNT(*) AS n FROM ANIMALS GROUP BY server_revision ORDER BY server_revision');
        self::assertSame([1, 2, 3, 4, 5, 6], array_map('intval', array_column($parRevision, 'r')));
        self::assertSame(array_fill(0, 6, 2), array_map('intval', array_column($parRevision, 'n')));

        $pull = $clientB->get("/workspaces/$ws/sync?since=0")->json();
        self::assertCount(12, $pull['changes']);
        $vues = array_column($pull['changes'], 'revision');
        $triees = $vues;
        sort($triees);
        self::assertSame($triees, $vues);
    }

    /**
     * Un envoi attend le verrou du compteur tenu par une autre transaction de
     * l'espace : il ne prend jamais la même révision qu'elle.
     */
    public function testEnvoiSerialiseParLeCompteur(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $autre = $this->nouvelleConnexion();
        $autre->pdo()->beginTransaction();
        $revisionAutre = $this->createApp([], $autre)->revisions()->next($ws);
        self::assertSame(1, $revisionAutre);

        $this->db()->execute('SET SESSION innodb_lock_wait_timeout = 1');
        try {
            $r = $this->envoyer($client, $ws, [$this->creation('ANIMALS', $this->animal())]);
            self::assertSame(503, $r->status(), 'attente du verrou, pas de révision en double');
            self::assertSame('server_busy', $r->json()['error']);
            self::assertSame('5', $r->header('Retry-After'));
        } finally {
            $this->db()->execute('SET SESSION innodb_lock_wait_timeout = DEFAULT');
            $autre->pdo()->commit();
        }
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));
        $r = $this->envoyerOk($client, $ws, [$this->creation('ANIMALS', $this->animal())]);
        self::assertSame(2, $r['revision']);
    }

    // --- Outils ------------------------------------------------------------

    private function personnel(User $user): string
    {
        return (string) $this->app->workspaces()->personalWorkspaceId($user->id);
    }

    private function cabinet(User $responsable, string $nom = 'Clinique'): string
    {
        return (string) $this->app->workspaces()->create($responsable->id, 'cabinet', $nom)['id'];
    }

    /** @param list<mixed>|null $changes */
    private function envoyer(HttpClient $client, string $ws, ?array $changes): TestResponse
    {
        return $client->post("/workspaces/$ws/sync", $changes === null ? ['autre' => 1] : ['changes' => $changes]);
    }

    /**
     * @param list<mixed> $changes
     * @return array<string, mixed>
     */
    private function envoyerOk(HttpClient $client, string $ws, array $changes): array
    {
        $r = $this->envoyer($client, $ws, $changes);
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

    /** @param array<string, mixed> $valeurs */
    private function animal(array $valeurs = []): array
    {
        return $this->ligne('ANIMALS', $valeurs + ['uuid' => Uuid::v4(), 'nom' => 'Rex', 'ownerName' => 'M. Dupont', 'sexId' => 1, 'specieId' => 'CHIEN']);
    }

    /** @param array<string, mixed> $valeurs */
    private function consultation(string $idAnim, array $valeurs = []): array
    {
        return $this->ligne('CONSULTATIONS', $valeurs + [
            'uuid' => Uuid::v4(), 'idAnim' => $idAnim, 'date' => '2026-12-13', 'observation' => 'Abattement',
            'weight' => 12.5, 'idealWeight' => 11.0, 'BCS' => 6, 'typeConsultation' => 'STANDARD', 'coefficientAjustement' => 1.0,
        ]);
    }

    /** @return array<string, mixed> */
    private function ration(string $idConsult): array
    {
        return $this->ligne('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $idConsult, 'name' => 'Ration 1', 'coef' => 1.0, 'actual' => true, 'description' => 'Régime rénale', 'poids' => 12.5]);
    }

    /** @return array<string, mixed> */
    private function pesee(string $refAnimal): array
    {
        return $this->ligne('WEIGHT', ['uuid' => Uuid::v4(), 'refAnimal' => $refAnimal, 'date' => '2026-12-01', 'value' => 12.1]);
    }

    /** @return array<string, mixed> */
    private function lignAliment(string $refAliment, string $refRation): array
    {
        return $this->ligne('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $refAliment, 'refRation' => $refRation, 'quantity' => 150.0, 'refTarget' => 1]);
    }

    /**
     * Dossier complet (animal, consultation, pesée, ration, variables, ligne de ration).
     *
     * @param array<string, mixed> $aliment
     * @return list<array{0: string, 1: array<string, mixed>}>
     */
    private function dossierComplet(array $aliment): array
    {
        $animal = $this->animal();
        $consultation = $this->consultation($animal['uuid'], ['cRendu' => 'Insuffisance rénale chronique']);
        $ration = $this->ration($consultation['uuid']);
        return [
            ['ANIMALS', $animal],
            ['CONSULTATIONS', $consultation],
            ['WEIGHT', $this->pesee($animal['uuid'])],
            ['RATIONS', $ration],
            ['SUPPLEMENTAL_VARIABLES', $this->ligne('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation['uuid'], 'variableKind' => 3, 'value' => 2.5])],
            ['ALIMENTS', $this->lignAliment($aliment['uuid'], $ration['uuid'])],
            ['RATION_SUPPLEMENTAL_VARIABLES', $this->ligne('RATION_SUPPLEMENTAL_VARIABLES', ['idRation' => $ration['uuid'], 'variableKind' => 1, 'value' => 0.8])],
        ];
    }

    /**
     * Client HTTP sur une connexion qui permet d'intercaler une action avant
     * une requête (PdoAvantRequete).
     *
     * @return array{0: PdoAvantRequete, 1: HttpClient}
     */
    private function clientIntercale(User $user): array
    {
        $c = self::parametresConnexion();
        $pdo = new PdoAvantRequete($c['dsn'], $c['user'], $c['password'], self::OPTIONS_PDO);
        $app = $this->createApp([], $this->nouvelleConnexion($pdo));
        return [$pdo, $this->client($app)->actingAs($user)];
    }

    /**
     * Ligne d'un espace insérée directement (sans chiffrement : colonnes
     * chiffrées laissées nulles).
     *
     * @param array<string, mixed> $ligne
     */
    private function insererLigneDEspace(string $table, string $ws, array $ligne, ?\VetNutri\Db\Database $db = null): void
    {
        $valeurs = [];
        foreach (RoomTables::TABLES[$table]['columns'] as $nom => $colonne) {
            if ($colonne['stored'] === $nom) {
                $valeurs[$nom] = is_bool($ligne[$nom]) ? (int) $ligne[$nom] : $ligne[$nom];
            }
        }
        ($db ?? $this->db())->insert($table, $valeurs + [
            'workspace_id' => $ws,
            'created_at' => '2026-12-01 00:00:00',
            'updated_at' => '2026-12-01 00:00:00',
            'row_version' => 1,
            'deleted' => 0,
            'server_revision' => 1,
        ]);
    }

    /** Aliment de la base partagée (inséré directement, comme une publication). */
    private function alimentPartage(): array
    {
        $aliment = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Croquettes partagées', 'brand' => 'Marque', 'version' => 1]);
        $this->insererPartage('FOOD', $aliment);
        return $aliment;
    }

    /** @param array<string, mixed> $ligne */
    private function insererPartage(string $table, array $ligne): void
    {
        $valeurs = array_map(static fn (mixed $v): mixed => is_bool($v) ? (int) $v : $v, $ligne);
        $this->db()->insert($table, $valeurs + [
            'workspace_id' => null,
            'workspace_scope' => '',
            'created_at' => '2026-12-01 00:00:00',
            'updated_at' => '2026-12-01 00:00:00',
            'row_version' => 1,
            'deleted' => 0,
            'server_revision' => 1,
        ]);
    }
}
