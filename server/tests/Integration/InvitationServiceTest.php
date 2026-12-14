<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Http\ApiException;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;
use VetNutri\Workspace\InvitationService;
use VetNutri\Workspace\Role;

final class InvitationServiceTest extends IntegrationTestCase
{
    private string $ecole;
    private User $responsable;

    protected function setUp(): void
    {
        parent::setUp();
        $this->responsable = $this->createUser('prof@example.org');
        $this->ecole = $this->app->workspaces()->create($this->responsable->id, 'ecole', 'École vétérinaire')['id'];
    }

    public function testCreationEtUtilisationParUnCompteExistant(): void
    {
        $invitations = $this->app->invitations();
        $cree = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+7 days'), 2);
        self::assertMatchesRegularExpression('/^VN(-[A-Z2-7]{4}){8}$/', $cree['key']);
        self::assertArrayNotHasKey('key', $cree['invitation']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM invitation_keys WHERE key_hash = ?', [hash('sha256', $cree['key'])]), 'empreinte de la forme normalisée seulement');
        self::assertSame(InvitationService::hash($cree['key']), $this->db()->fetchValue('SELECT key_hash FROM invitation_keys'));

        $etudiant = $this->createUser('etu@example.org');
        $appartenance = $invitations->redeem(strtolower($cree['key']), $etudiant->id);
        self::assertSame(Role::LECTURE, $appartenance->role);
        self::assertSame($this->ecole, $appartenance->workspaceId);
        self::assertSame(1, $invitations->listForWorkspace($this->ecole)[0]['uses']);

        try {
            $invitations->redeem($cree['key'], $etudiant->id);
            self::fail('deuxième adhésion');
        } catch (ApiException $e) {
            self::assertSame('already_member', $e->errorCode());
        }
        self::assertSame(1, $invitations->listForWorkspace($this->ecole)[0]['uses'], 'non décomptée');
    }

    public function testCleExpireeRevoqueeOuEpuiseeMemeRefus(): void
    {
        $invitations = $this->app->invitations();
        $expiree = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+1 hour'), 5)['key'];
        $revoquee = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+2 days'), 5);
        $epuisee = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+2 days'), 1)['key'];

        $invitations->redeem($epuisee, $this->createUser('premier@example.org')->id);
        $invitations->revoke($this->ecole, $revoquee['invitation']['id']);
        $this->clock->advance(3601);

        $compte = $this->createUser('x@example.org');
        $messages = [];
        foreach ([$expiree, $revoquee['key'], $epuisee, 'VN-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA', 'n importe quoi'] as $cle) {
            self::assertNull($invitations->findValid($cle));
            try {
                $invitations->redeem($cle, $compte->id);
                self::fail('clé invalide acceptée');
            } catch (ApiException $e) {
                self::assertSame(422, $e->status());
                $messages[] = $e->errorCode() . '|' . $e->getMessage();
            }
        }
        self::assertCount(1, array_unique($messages), 'aucune raison révélée');
    }

    public function testRegles(): void
    {
        $invitations = $this->app->invitations();
        $personnel = (string) $this->app->workspaces()->personalWorkspaceId($this->responsable->id);
        $demain = $this->clock->now()->modify('+1 day');
        $cas = [
            fn () => $invitations->create($personnel, $this->responsable->id, Role::LECTURE, $demain, 1),
            fn () => $invitations->create($this->ecole, $this->responsable->id, 'chef', $demain, 1),
            fn () => $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now(), 1),
            fn () => $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $demain, 0),
            fn () => $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+2 years'), 1),
        ];
        foreach ($cas as $i => $action) {
            try {
                $action();
                self::fail("règle $i non appliquée");
            } catch (ApiException $e) {
                self::assertContains($e->status(), [403, 422]);
            }
        }
    }

    public function testRevocationLimiteeASonEspace(): void
    {
        $invitations = $this->app->invitations();
        $cle = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+1 day'), 1);
        $autre = $this->app->workspaces()->create($this->createUser('o@example.org')->id, 'cabinet', 'Autre')['id'];
        try {
            $invitations->revoke($autre, $cle['invitation']['id']);
            self::fail('révocation depuis un autre espace');
        } catch (ApiException $e) {
            self::assertSame(404, $e->status());
        }
        self::assertNotNull($invitations->findValid($cle['key']));
        $invitations->revoke($this->ecole, $cle['invitation']['id']);
        $invitations->revoke($this->ecole, $cle['invitation']['id']); // idempotent
        self::assertFalse($invitations->listForWorkspace($this->ecole)[0]['valid']);
    }

    public function testInscriptionAvecCleValidationDOffice(): void
    {
        $invitations = $this->app->invitations();
        $cle = $invitations->create($this->ecole, $this->responsable->id, Role::ASSISTANT, $this->clock->now()->modify('+1 day'), 10);
        $valide = $invitations->findValid($cle['key']);
        self::assertNotNull($valide);

        $users = $this->app->users();
        $etudiant = $users->create('etu@example.org', self::PASSWORD, 'Étudiant', 'etudiant', null, $valide['id']);
        $etudiant = $users->confirmEmail($etudiant->id);
        self::assertSame(User::STATUS_ACTIVE, $etudiant->status);
        self::assertNull($etudiant->pendingInvitationId);
        self::assertSame(Role::ASSISTANT, $this->app->workspaces()->membership($this->ecole, $etudiant->id)?->role);
        self::assertNotNull($this->app->workspaces()->personalWorkspaceId($etudiant->id), 'espace personnel créé');

        $toutes = $invitations->listAll();
        self::assertSame($etudiant->id, $toutes[0]['usedBy'][0]['userId']);
    }

    public function testInscriptionAvecCleDevenueInvalideAttendLAdministrateur(): void
    {
        $invitations = $this->app->invitations();
        $cle = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+1 day'), 1);
        $users = $this->app->users();
        $etudiant = $users->create('etu@example.org', self::PASSWORD, 'Étudiant', 'etudiant', null, $cle['invitation']['id']);
        $invitations->revoke($this->ecole, $cle['invitation']['id']);
        $etudiant = $users->confirmEmail($etudiant->id);
        self::assertSame(User::STATUS_PENDING_ADMIN, $etudiant->status);
        self::assertNull($this->app->workspaces()->membership($this->ecole, $etudiant->id));
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($etudiant->id)->status, 'sans effet une seconde fois');
    }

    public function testCleDejaUtiliseeParUnMembreRetire(): void
    {
        $invitations = $this->app->invitations();
        $membre = $this->createUser('membre@example.org');
        $cle = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+30 days'), 50)['key'];
        $invitations->redeem($cle, $membre->id);
        $this->app->workspaces()->removeMember($this->ecole, $membre->id);
        // La même clé ne le fait pas revenir : refus net (auparavant une erreur 500).
        try {
            $invitations->redeem($cle, $membre->id);
            self::fail('clé déjà utilisée par ce compte');
        } catch (ApiException $e) {
            self::assertSame('invalid_invitation', $e->errorCode());
        }
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ?', [$this->ecole, $membre->id]));
    }

    public function testClesDUnResponsableRetireOuRetrogradeSontRevoquees(): void
    {
        $invitations = $this->app->invitations();
        $espaces = $this->app->workspaces();
        $second = $this->createUser('second@example.org');
        $espaces->addMember($this->ecole, $second->id, Role::RESPONSABLE);
        $cleDuSecond = $invitations->create($this->ecole, $second->id, Role::RESPONSABLE, $this->clock->now()->modify('+30 days'), 50)['key'];
        $cleDuPremier = $invitations->create($this->ecole, $this->responsable->id, Role::LECTURE, $this->clock->now()->modify('+30 days'), 50)['key'];

        // Retiré de l'espace : sa clé ne le fait pas revenir.
        $espaces->removeMember($this->ecole, $second->id);
        try {
            $invitations->redeem($cleDuSecond, $second->id);
            self::fail('clé d\'un membre retiré');
        } catch (ApiException $e) {
            self::assertSame('invalid_invitation', $e->errorCode());
        }
        self::assertNull($espaces->membership($this->ecole, $second->id));
        // Les clés des autres membres restent valables.
        self::assertNotNull($invitations->findValid($cleDuPremier));

        // Rétrogradé : ses clés de responsable sont révoquées aussi.
        $espaces->addMember($this->ecole, $second->id, Role::RESPONSABLE);
        $nouvelle = $invitations->create($this->ecole, $second->id, Role::RESPONSABLE, $this->clock->now()->modify('+30 days'), 50)['key'];
        $espaces->changeRole($this->ecole, $second->id, Role::LECTURE);
        self::assertNull($invitations->findValid($nouvelle));
    }
}
