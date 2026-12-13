<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Http\ApiException;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;
use VetNutri\Workspace\Role;

final class WorkspaceServiceTest extends IntegrationTestCase
{
    public function testCreationDUnCabinetChiffre(): void
    {
        $user = $this->createUser();
        $espaces = $this->app->workspaces();
        $cabinet = $espaces->create($user->id, 'cabinet', '  Clinique des Lilas ', ['adresse' => '1 rue des Lilas', 'telephone' => '0102030405']);
        self::assertSame('cabinet', $cabinet['type']);
        self::assertSame('Clinique des Lilas', $cabinet['name']);
        self::assertSame(Role::RESPONSABLE, $cabinet['role']);
        self::assertSame('1 rue des Lilas', $cabinet['coordonnees']['adresse']);

        $ligne = $this->db()->fetchOne('SELECT name_enc, coordonnees_enc FROM workspaces WHERE id = ?', [$cabinet['id']]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('Lilas', (string) $ligne['name_enc'] . $ligne['coordonnees_enc']);
        self::assertSame($cabinet['id'], $this->db()->fetchValue('SELECT workspace_id FROM data_keys WHERE workspace_id = ?', [$cabinet['id']]), 'clé propre à l\'espace');
        self::assertSame(0, $this->app->revisions()->current($cabinet['id']));

        $liste = $espaces->listForUser($user->id);
        self::assertSame(['personal', 'cabinet'], array_column($liste, 'type'));

        $modifie = $espaces->update($cabinet['id'], 'Clinique des Roses', null);
        self::assertSame('Clinique des Roses', $modifie['name']);
        self::assertSame('1 rue des Lilas', $modifie['coordonnees']['adresse'], 'coordonnées inchangées');
    }

    public function testSeulUnCompteActifCreeUnEspace(): void
    {
        $enAttente = $this->createUser('a@example.org', User::STATUS_PENDING_ADMIN);
        foreach ([[$enAttente->id, 'cabinet', 'forbidden'], [$this->createUser('b@example.org')->id, 'personal', 'validation']] as [$id, $type, $attendu]) {
            try {
                $this->app->workspaces()->create($id, $type, 'X');
                self::fail('création acceptée');
            } catch (ApiException $e) {
                self::assertSame($attendu === 'forbidden' ? 403 : 422, $e->status());
            }
        }
    }

    public function testMembresEtJamaisZeroResponsable(): void
    {
        $responsable = $this->createUser('r@example.org', displayName: 'Responsable');
        $veto = $this->createUser('v@example.org', displayName: 'Vétérinaire');
        $espaces = $this->app->workspaces();
        $id = $espaces->create($responsable->id, 'cabinet', 'Clinique')['id'];

        $espaces->addMember($id, $veto->id, Role::VETERINAIRE);
        $membres = $espaces->members($id);
        self::assertSame(['Responsable', 'Vétérinaire'], array_column($membres, 'displayName'));
        self::assertSame([Role::RESPONSABLE, Role::VETERINAIRE], array_column($membres, 'role'));

        $this->assertErreur('already_member', fn () => $espaces->addMember($id, $veto->id, Role::LECTURE));
        $this->assertErreur('last_responsable', fn () => $espaces->changeRole($id, $responsable->id, Role::VETERINAIRE));
        $this->assertErreur('last_responsable', fn () => $espaces->removeMember($id, $responsable->id));
        $this->assertErreur('validation_error', fn () => $espaces->changeRole($id, $veto->id, 'chef'));

        $espaces->changeRole($id, $veto->id, Role::RESPONSABLE);
        $espaces->removeMember($id, $responsable->id);
        self::assertNull($espaces->membership($id, $responsable->id));
        self::assertSame(Role::RESPONSABLE, $espaces->membership($id, $veto->id)?->role);
        $this->assertErreur('member_not_found', fn () => $espaces->removeMember($id, $responsable->id));
    }

    /** Un responsable dont le compte est désactivé ne compte pas : il ne peut plus agir. */
    public function testResponsableDesactiveNeComptePas(): void
    {
        $r1 = $this->createUser('r1@example.org');
        $r2 = $this->createUser('r2@example.org');
        $espaces = $this->app->workspaces();
        $id = $espaces->create($r1->id, 'cabinet', 'Clinique')['id'];
        $espaces->addMember($id, $r2->id, Role::RESPONSABLE);

        $this->app->users()->disable($r2->id);
        $this->assertErreur('last_responsable', fn () => $espaces->removeMember($id, $r1->id));
        $this->assertErreur('last_responsable', fn () => $espaces->changeRole($id, $r1->id, Role::VETERINAIRE));
        // Le responsable actif peut retirer ou rétrograder le responsable désactivé.
        $espaces->changeRole($id, $r2->id, Role::LECTURE);
        $espaces->removeMember($id, $r2->id);
        self::assertSame(Role::RESPONSABLE, $espaces->membership($id, $r1->id)?->role);
    }

    public function testEspacePersonnelNonPartageable(): void
    {
        $titulaire = $this->createUser('a@example.org');
        $autre = $this->createUser('b@example.org');
        $espaces = $this->app->workspaces();
        $personnel = (string) $espaces->personalWorkspaceId($titulaire->id);
        self::assertSame($personnel, $espaces->createPersonal($titulaire->id), 'idempotent');

        $this->assertErreur('personal_workspace', fn () => $espaces->addMember($personnel, $autre->id, Role::LECTURE));
        $this->assertErreur('personal_workspace', fn () => $espaces->removeMember($personnel, $titulaire->id));
        $this->assertErreur('personal_workspace', fn () => $espaces->changeRole($personnel, $titulaire->id, Role::LECTURE));
    }

    public function testAjoutDUnCompteNonActifRefuse(): void
    {
        $responsable = $this->createUser('r@example.org');
        $enAttente = $this->createUser('p@example.org', User::STATUS_PENDING_ADMIN);
        $id = $this->app->workspaces()->create($responsable->id, 'ecole', 'École')['id'];
        $this->assertErreur('account_not_active', fn () => $this->app->workspaces()->addMember($id, $enAttente->id, Role::LECTURE));
    }

    public function testRevisionsCroissantes(): void
    {
        $user = $this->createUser();
        $id = $this->app->workspaces()->create($user->id, 'cabinet', 'C')['id'];
        $revisions = $this->app->revisions();
        self::assertSame(1, $revisions->next($id));
        self::assertSame(2, $revisions->next($id));
        self::assertSame(2, $revisions->current($id));
        $autre = (string) $this->app->workspaces()->personalWorkspaceId($user->id);
        self::assertSame(1, $revisions->next($autre), 'compteur propre à chaque espace');
    }

    private function assertErreur(string $code, callable $action): void
    {
        try {
            $action();
            self::fail("erreur $code attendue");
        } catch (ApiException $e) {
            self::assertSame($code, $e->errorCode());
        }
    }
}
