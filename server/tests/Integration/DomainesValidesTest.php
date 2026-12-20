<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Domaines d'adresse validés automatiquement (migration 0022, User\AutoValidatedDomains) : une
 * inscription d'un de ces domaines (ou d'un sous-domaine) est active dès la confirmation de son
 * adresse ; les autres attendent toujours un administrateur.
 */
final class DomainesValidesTest extends IntegrationTestCase
{
    public function testListeTenueParLesAdministrateursEtValidationALaConfirmation(): void
    {
        [$admin] = $this->createAdmin();
        $client = $this->client()->actingAs($admin, totpVerified: true);

        // Saisie normalisée ; domaine invalide ou messagerie ouverte à tous refusés
        $r = $client->post('/admin/auto-domains', ['domain' => ' @VetAgro-Sup.FR. ', 'note' => 'École de Lyon']);
        self::assertSame(200, $r->status());
        self::assertSame(['vetagro-sup.fr'], array_column($r->json()['domains'], 'domain'));
        self::assertSame('École de Lyon', $r->json()['domains'][0]['note']);
        self::assertSame(422, $client->post('/admin/auto-domains', ['domain' => 'pas un domaine'])->status());
        self::assertSame(422, $client->post('/admin/auto-domains', ['domain' => 'gmail.com'])->status());
        self::assertSame('auto_domain_add', $this->app->adminLog()->list()[0]['action']);

        // Un compte non administrateur n'y a pas accès
        $autre = $this->createUser('dr@example.org', User::STATUS_ACTIVE);
        self::assertSame(403, $this->client()->actingAs($autre)->get('/admin/auto-domains')->status());

        $users = $this->app->users();
        $ecole = $this->createUser('prenom.nom@vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        $etudiant = $this->createUser('e1@etu.vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        $voisin = $this->createUser('x@faux-vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        $ailleurs = $this->createUser('y@example.org', User::STATUS_PENDING_EMAIL);

        self::assertSame(User::STATUS_ACTIVE, $users->confirmEmail($ecole->id)->status);
        self::assertSame(User::STATUS_ACTIVE, $users->confirmEmail($etudiant->id)->status, 'sous-domaine');
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($voisin->id)->status, 'domaine entier seulement');
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($ailleurs->id)->status);
        self::assertNotNull($this->app->workspaces()->personalWorkspaceId($ecole->id), 'espace personnel créé');

        $journal = $this->app->adminLog()->list();
        self::assertSame('user_auto_validate', $journal[0]['action']);
        self::assertSame($etudiant->id, $journal[0]['targetId']);
        self::assertSame(['domain' => 'vetagro-sup.fr'], $journal[0]['details']);

        // Retiré : les inscriptions suivantes attendent de nouveau
        $r = $client->delete('/admin/auto-domains/vetagro-sup.fr');
        self::assertSame(200, $r->status());
        self::assertSame([], $r->json()['domains']);
        self::assertSame(404, $client->delete('/admin/auto-domains/vetagro-sup.fr')->status());
        $apres = $this->createUser('z@vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($apres->id)->status);
    }

    public function testRattachementAUneEcoleOuUneClinique(): void
    {
        [$admin] = $this->createAdmin();
        $client = $this->client()->actingAs($admin, totpVerified: true);
        $responsable = $this->createUser('resp@vetagro-sup.fr', User::STATUS_ACTIVE, 'Pr Responsable', 'enseignant');
        $ecole = $this->app->workspaces()->create($responsable->id, 'ecole', 'VetAgro Sup')['id'];
        $clinique = $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique des Lilas')['id'];

        // Organisations proposées ; rôle responsable refusé ; clinique sans rôle refusée
        $r = $client->get('/admin/auto-domains');
        self::assertSame(['Clinique des Lilas', 'VetAgro Sup'], array_column($r->json()['organisations'], 'name'));
        self::assertSame(422, $client->post('/admin/auto-domains', ['domain' => 'vetagro-sup.fr', 'workspaceId' => $ecole, 'memberRole' => 'responsable'])->status());
        self::assertSame(422, $client->post('/admin/auto-domains', ['domain' => 'lilas.vet', 'workspaceId' => $clinique])->status());

        $r = $client->post('/admin/auto-domains', ['domain' => 'vetagro-sup.fr', 'workspaceId' => $ecole, 'memberRole' => 'veterinaire']);
        self::assertSame(200, $r->status());
        self::assertSame(['id' => $ecole, 'type' => 'ecole', 'name' => 'VetAgro Sup'], $r->json()['domains'][0]['workspace']);
        self::assertSame('veterinaire', $r->json()['domains'][0]['memberRole']);
        self::assertSame(200, $client->post('/admin/auto-domains', ['domain' => 'lilas.vet', 'workspaceId' => $clinique, 'memberRole' => 'assistant'])->status());

        $users = $this->app->users();
        $etudiant = $this->createUser('e1@etu.vetagro-sup.fr', User::STATUS_PENDING_EMAIL, 'Étudiant Un', 'etudiant');
        $enseignant = $this->createUser('prof@vetagro-sup.fr', User::STATUS_PENDING_EMAIL, 'Pr Deux', 'enseignant');
        $asv = $this->createUser('asv@lilas.vet', User::STATUS_PENDING_EMAIL, 'ASV Trois', 'autre');
        foreach ([$etudiant, $asv] as $u) {
            self::assertSame(User::STATUS_ACTIVE, $users->confirmEmail($u->id)->status);
        }
        // Membre d'une école : la profession se déclare librement, un administrateur valide
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($enseignant->id)->status);
        self::assertNull($this->app->workspaces()->membership($ecole, $enseignant->id));
        // Un étudiant du domaine qui se dit enseignant n'entre pas seul dans l'école
        $faux = $this->createUser('faux@etu.vetagro-sup.fr', User::STATUS_PENDING_EMAIL, 'Étudiant Faux', 'enseignant');
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($faux->id)->status);
        self::assertNull($this->app->workspaces()->membership($ecole, $faux->id));
        self::assertSame(200, $client->post('/admin/accounts/' . $enseignant->id . '/validate')->status());

        // La liste des comptes dit par quel domaine chacun est entré
        $actifs = $client->get('/admin/accounts?status=active')->json()['accounts'];
        $parId = array_column($actifs, 'autoDomain', 'id');
        self::assertSame('vetagro-sup.fr', $parId[$etudiant->id]);
        self::assertSame('lilas.vet', $parId[$asv->id]);
        self::assertNull($parId[$responsable->id]);

        // L'étudiant est inscrit dans l'école, jamais membre de l'espace
        self::assertTrue($this->app->schoolStudents()->isEnrolled($ecole, $etudiant->id));
        self::assertNull($this->app->workspaces()->membership($ecole, $etudiant->id));
        self::assertSame('veterinaire', $this->app->workspaces()->membership($ecole, $enseignant->id)?->role);
        self::assertSame('assistant', $this->app->workspaces()->membership($clinique, $asv->id)?->role);
        $journal = array_column(array_reverse($this->app->adminLog()->list()), 'details', 'action');
        self::assertSame(['domain' => 'lilas.vet', 'workspaceId' => $clinique, 'role' => 'assistant'], $journal['user_auto_validate']);
        self::assertSame(['domain' => 'vetagro-sup.fr', 'workspaceId' => $ecole, 'role' => 'veterinaire'], $journal['user_domain_attach']);

        // Organisation supprimée : rattachement oublié, la validation continue
        $this->app->db()->execute('UPDATE auto_validated_domains SET workspace_id = NULL WHERE domain = ?', ['lilas.vet']);
        $suivant = $this->createUser('b@lilas.vet', User::STATUS_PENDING_EMAIL);
        self::assertSame(User::STATUS_ACTIVE, $users->confirmEmail($suivant->id)->status);
        self::assertNull($this->app->workspaces()->membership($clinique, $suivant->id));

        // Une école sans rôle n'inscrit que ses étudiants
        self::assertSame(200, $client->post('/admin/auto-domains', ['domain' => 'vetagro-sup.fr', 'workspaceId' => $ecole])->status());
        $autreProf = $this->createUser('p3@vetagro-sup.fr', User::STATUS_PENDING_EMAIL, 'Pr Trois', 'enseignant');
        self::assertSame(User::STATUS_ACTIVE, $users->confirmEmail($autreProf->id)->status);
        self::assertNull($this->app->workspaces()->membership($ecole, $autreProf->id));
    }
}
