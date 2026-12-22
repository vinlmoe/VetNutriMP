<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Admin\ServerStatus;
use VetNutri\App;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\Message;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/** Résumé quotidien des administrateurs : quand il part, à qui, et ce qu'il ne dit pas. */
final class AdminDigestTest extends IntegrationTestCase
{
    private User $admin;

    protected function setUp(): void
    {
        parent::setUp(); // 13 décembre, 12 h UTC (13 h à Paris)
        [$this->admin] = $this->createAdmin();
        $this->app->serverStatus()->purge('cron'); // la tâche planifiée tourne : pas d'alerte
    }

    private function passer(): int
    {
        return $this->createApp()->adminDigest()->send();
    }

    public function testRienATraiterRienNePart(): void
    {
        // Un seul administrateur : une précaution, pas de quoi écrire tous les jours.
        self::assertContains('single_admin', array_column($this->app->serverStatus()->alerts(), 'code'));
        self::assertSame(0, $this->passer());
        self::assertNull($this->app->adminDigest()->preference($this->admin->id)['lastSentAt']);
    }

    public function testUneFoisParJourDesNombresSansNomNiAdresse(): void
    {
        $this->createUser('marie.durand@example.org', User::STATUS_PENDING_ADMIN, 'Marie Durand');
        $this->createUser('simple@example.org');
        self::assertSame(1, $this->passer());
        self::assertSame(0, $this->passer(), 'la tâche tourne chaque heure, le courriel part une fois');
        $courriel = $this->mailer->sentTo('admin@example.org')[0];
        self::assertStringContainsString('inscriptions à valider : 1', $courriel->body);
        self::assertStringNotContainsString('Durand', $courriel->subject . $courriel->body);
        self::assertStringNotContainsString('marie', $courriel->subject . $courriel->body);
        self::assertSame([], $this->mailer->sentTo('simple@example.org'));

        // Le lendemain : pas avant 7 h à Paris (6 h UTC), puis avec l'ancienneté.
        $this->clock->advance(17 * 3600 + 1800); // 5 h 30 UTC
        self::assertSame(0, $this->passer());
        $this->clock->advance(3600);
        self::assertSame(1, $this->passer());
        $this->clock->advance(86400);
        self::assertSame(1, $this->passer());
        self::assertStringContainsString('depuis 1 jour)', $this->mailer->sentTo('admin@example.org')[2]->body);

        $this->app->users()->activate($this->app->users()->findByEmail('marie.durand@example.org')->id, $this->admin->id);
        $this->app->serverStatus()->purge('cron');
        $this->clock->advance(86400);
        self::assertSame(0, $this->passer(), 'plus rien à traiter');
    }

    public function testAlerteDuServeurSansFileDAttente(): void
    {
        $this->clock->advance(50 * 3600);
        self::assertSame(1, $this->passer());
        self::assertStringContainsString('pas tourné depuis 50 heures', $this->mailer->sentTo('admin@example.org')[0]->body);
    }

    public function testChacunLeCoupePourLuiMeme(): void
    {
        [$autre] = $this->createAdmin('autre@example.org');
        $this->createUser('a@example.org', User::STATUS_PENDING_ADMIN);
        self::assertSame(403, $this->client()->actingAs($this->createUser('x@example.org'))->post('/admin/server/digest', ['mail' => 'none'])->status());
        $http = $this->client()->actingAs($this->admin, true);
        self::assertSame(['mail' => 'daily', 'lastSentAt' => null], $http->get('/admin/server')->json()['digest']);
        self::assertSame(422, $http->post('/admin/server/digest', ['mail' => 'parfois'])->status());
        self::assertSame('none', $http->post('/admin/server/digest', ['mail' => 'none'])->json()['digest']['mail']);
        self::assertSame(1, $this->passer());
        self::assertSame([], $this->mailer->sentTo('admin@example.org'));
        self::assertCount(1, $this->mailer->sentTo('autre@example.org'));
        $this->app->users()->disable($autre->id);
        $this->clock->advance(86400);
        self::assertSame(0, $this->passer(), 'un compte désactivé ne reçoit plus rien');
    }

    public function testCourrielNonPartiReessayeAuPassageSuivant(): void
    {
        $this->createUser('a@example.org', User::STATUS_PENDING_ADMIN);
        $panne = new class () implements Mailer {
            public function send(Message $message): void
            {
                throw new \RuntimeException('panne');
            }
        };
        self::assertSame(0, $this->createApp(services: ['mailer' => $panne])->adminDigest()->send());
        self::assertSame(1, $this->passer());
    }

    public function testChaqueAlerteDuServeurADesMots(): void
    {
        preg_match_all("/ajouter\('([a-z_]+)'/", (string) file_get_contents((string) (new \ReflectionClass(ServerStatus::class))->getFileName()), $codes);
        self::assertGreaterThan(5, count($codes[1]));
        foreach ($codes[1] as $code) {
            $corps = $this->app->mailTemplates()->adminDigest('a@example.org', null, [], [['code' => $code, 'count' => 3]])->body;
            self::assertStringNotContainsString($code, $corps);
        }
        self::assertStringContainsString('adminDigest()->send()', (string) file_get_contents(App::rootDir() . '/bin/cron.php'));
    }
}
