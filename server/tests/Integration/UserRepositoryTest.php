<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Http\ApiException;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;
use VetNutri\Workspace\Role;

final class UserRepositoryTest extends IntegrationTestCase
{
    public function testCreationChiffreeEtRechercheParIndexAveugle(): void
    {
        $users = $this->app->users();
        $user = $users->create(' Camille.Martin@Example.org ', self::PASSWORD, 'Dr Camille Martin', 'veterinaire', '12345');
        self::assertSame(User::STATUS_PENDING_EMAIL, $user->status);
        self::assertSame(User::ROLE_USER, $user->role);
        self::assertSame('Camille.Martin@Example.org', $user->email);
        self::assertSame('12345', $user->ordinalNumber);

        $ligne = $this->db()->fetchOne('SELECT * FROM users WHERE id = ?', [$user->id]);
        self::assertNotNull($ligne);
        foreach (['email_enc', 'display_name_enc', 'ordinal_number_enc'] as $colonne) {
            self::assertStringStartsWith('v1:', (string) $ligne[$colonne]);
        }
        $brut = implode('|', array_map('strval', array_filter($ligne, 'is_scalar')));
        foreach (['Camille', 'Martin', 'example', '12345'] as $fragment) {
            self::assertStringNotContainsStringIgnoringCase($fragment, $brut, "« $fragment » en clair dans la base");
        }

        self::assertSame($user->id, $users->findByEmail('camille.martin@example.org')?->id);
        self::assertNull($users->findByEmail('autre@example.org'));
        self::assertArrayNotHasKey('passwordHash', $user->toArray());
    }

    public function testValidations(): void
    {
        $users = $this->app->users();
        $cas = [
            ['pas-une-adresse', self::PASSWORD, 'Nom', 'veterinaire', 'email'],
            ['a@example.org', 'court', 'Nom', 'veterinaire', 'password'],
            ['a@example.org', self::PASSWORD, '  ', 'veterinaire', 'displayName'],
            ['a@example.org', self::PASSWORD, 'Nom', 'boulanger', 'profession'],
        ];
        foreach ($cas as [$email, $mdp, $nom, $profession, $champ]) {
            try {
                $users->create($email, $mdp, $nom, $profession);
                self::fail("champ $champ non vérifié");
            } catch (ApiException $e) {
                self::assertSame(422, $e->status());
                self::assertSame($champ, $e->extra()['field'] ?? null);
            }
        }
    }

    public function testAdresseEnDouble(): void
    {
        $this->app->users()->create('a@example.org', self::PASSWORD, 'A', 'autre');
        try {
            $this->app->users()->create('A@EXAMPLE.ORG', self::PASSWORD, 'B', 'autre');
            self::fail('doublon accepté');
        } catch (ApiException $e) {
            self::assertSame('email_taken', $e->errorCode());
        }
    }

    public function testParcoursValidationParAdministrateur(): void
    {
        $users = $this->app->users();
        $user = $users->create('a@example.org', self::PASSWORD, 'A', 'etudiant');
        $user = $users->confirmEmail($user->id);
        self::assertSame(User::STATUS_PENDING_ADMIN, $user->status);
        self::assertNotNull($user->emailVerifiedAt);
        self::assertNull($this->app->workspaces()->personalWorkspaceId($user->id), 'pas d\'espace avant activation');

        [$admin] = $this->createAdmin();
        $user = $users->activate($user->id, $admin->id);
        self::assertSame(User::STATUS_ACTIVE, $user->status);
        $espaces = $this->app->workspaces()->listForUser($user->id);
        self::assertCount(1, $espaces);
        self::assertSame('personal', $espaces[0]['type']);
        self::assertSame(Role::RESPONSABLE, $espaces[0]['role']);

        // Réactivation après désactivation : pas de second espace personnel.
        $users->disable($user->id);
        $users->activate($user->id, $admin->id);
        self::assertCount(1, $this->app->workspaces()->listForUser($user->id));
    }

    public function testTransitionsInterdites(): void
    {
        $users = $this->app->users();
        $enAttente = $this->createUser('a@example.org', User::STATUS_PENDING_EMAIL);
        $refuse = $this->createUser('b@example.org', User::STATUS_REFUSED);
        $actif = $this->createUser('c@example.org');
        $cas = [
            fn () => $users->disable($enAttente->id),
            fn () => $users->activate($refuse->id, null),
            fn () => $users->refuse($actif->id, 'motif'),
        ];
        foreach ($cas as $i => $action) {
            try {
                $action();
                self::fail("transition $i acceptée");
            } catch (ApiException $e) {
                self::assertSame('invalid_status_transition', $e->errorCode());
            }
        }
        self::assertSame('Motif de test', $users->statusReason($refuse->id));
    }

    public function testRefusEtDesactivationFermentLesSessions(): void
    {
        $user = $this->createUser('a@example.org');
        [, $jeton] = $this->app->sessions()->start($user->id);
        $this->app->users()->disable($user->id);
        self::assertNull($this->app->sessions()->resume($jeton));
    }

    public function testRoleAdministrateur(): void
    {
        $users = $this->app->users();
        [$admin] = $this->createAdmin();
        $user = $this->createUser('u@example.org');

        try {
            $users->setRole($user->id, User::ROLE_ADMIN);
            self::fail('admin sans double authentification');
        } catch (ApiException $e) {
            self::assertSame('totp_required', $e->errorCode());
        }
        foreach ([fn () => $users->setRole($admin->id, User::ROLE_USER), fn () => $users->disable($admin->id)] as $action) {
            try {
                $action();
                self::fail('dernier administrateur retiré');
            } catch (ApiException $e) {
                self::assertSame('last_admin', $e->errorCode());
            }
        }
        [$second] = $this->createAdmin('admin2@example.org');
        self::assertSame(2, $users->countActiveAdmins());
        self::assertSame(User::ROLE_USER, $users->setRole($admin->id, User::ROLE_USER)->role);
        self::assertSame(1, $users->countActiveAdmins());
        self::assertSame(User::ROLE_ADMIN, $second->role);
    }

    public function testListeParStatutProfilEtMotDePasse(): void
    {
        $users = $this->app->users();
        $a = $this->createUser('a@example.org', User::STATUS_PENDING_ADMIN);
        $this->clock->advance(60);
        $b = $this->createUser('b@example.org', User::STATUS_PENDING_ADMIN);
        $this->createUser('c@example.org');
        self::assertSame([$a->id, $b->id], array_map(static fn (User $u): string => $u->id, $users->listByStatus(User::STATUS_PENDING_ADMIN)));

        $modifie = $users->updateProfile($a->id, 'Nouveau nom', 'enseignant', '');
        self::assertSame('Nouveau nom', $modifie->displayName);
        self::assertSame('enseignant', $modifie->profession);
        self::assertNull($modifie->ordinalNumber);

        $users->updatePassword($a->id, 'nouveau mot de passe long');
        $relu = $users->requireById($a->id);
        self::assertTrue($this->app->passwords()->verify('nouveau mot de passe long', $relu->passwordHash));
        $users->recordLogin($relu, 'nouveau mot de passe long');
        self::assertNotNull($users->requireById($a->id)->lastLoginAt);
    }

    public function testRehashALaConnexion(): void
    {
        $user = $this->createUser('a@example.org');
        // Empreinte bcrypt héritée : remplacée à la connexion suivante.
        $this->db()->execute('UPDATE users SET password_hash = ? WHERE id = ?', [password_hash(self::PASSWORD, PASSWORD_BCRYPT, ['cost' => 4]), $user->id]);
        $user = $this->app->users()->requireById($user->id);
        $this->app->users()->recordLogin($user, self::PASSWORD);
        $relu = $this->app->users()->requireById($user->id);
        self::assertNotSame($user->passwordHash, $relu->passwordHash);
        self::assertTrue($this->app->passwords()->verify(self::PASSWORD, $relu->passwordHash));
    }

    public function testSuppressionDesComptesNonValidesApresTrenteJours(): void
    {
        $users = $this->app->users();
        $enAttente = $this->createUser('a@example.org', User::STATUS_PENDING_EMAIL);
        $aValider = $this->createUser('b@example.org', User::STATUS_PENDING_ADMIN);
        $actif = $this->createUser('c@example.org');
        $this->clock->advance(29 * 86400);
        self::assertSame(0, $users->deleteStaleUnvalidated());
        $this->clock->advance(86400 + 1);
        self::assertSame(2, $users->deleteStaleUnvalidated());
        self::assertNull($users->findById($enAttente->id));
        self::assertNull($users->findById($aValider->id));
        self::assertNotNull($users->findById($actif->id));
    }
}
