<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\App;
use VetNutri\Config;
use VetNutri\Crypto\CryptoException;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Crypto\KeyRing;
use VetNutri\Crypto\MasterKey;
use VetNutri\Tests\Support\IntegrationTestCase;

final class CryptoTest extends IntegrationTestCase
{
    public function testAllerRetourEtFormat(): void
    {
        $cipher = $this->app->cipher();
        $valeur = $cipher->encrypt(null, 'users', 'email_enc', 'id-1', 'veto@example.org');
        self::assertMatchesRegularExpression('/^v1:\d+:[A-Za-z0-9+\/=]+$/', $valeur);
        self::assertStringNotContainsString('veto', $valeur);
        self::assertSame('veto@example.org', $cipher->decrypt(null, 'users', 'email_enc', 'id-1', $valeur));
        // Nonce aléatoire : deux chiffrements de la même valeur diffèrent.
        self::assertNotSame($valeur, $cipher->encrypt(null, 'users', 'email_enc', 'id-1', 'veto@example.org'));
        self::assertSame('', $cipher->decrypt(null, 't', 'c', 'r', $cipher->encrypt(null, 't', 'c', 'r', '')));
        self::assertNull($cipher->encryptNullable(null, 't', 'c', 'r', null));
    }

    public function testDonneesAssocieesLigneEtColonne(): void
    {
        $cipher = $this->app->cipher();
        $valeur = $cipher->encrypt(null, 'users', 'email_enc', 'id-1', 'secret');
        foreach ([['users', 'email_enc', 'id-2'], ['users', 'display_name_enc', 'id-1'], ['autre', 'email_enc', 'id-1']] as [$t, $c, $id]) {
            try {
                $cipher->decrypt(null, $t, $c, $id, $valeur);
                self::fail("valeur déchiffrée hors de sa place ($t.$c.$id)");
            } catch (CryptoException) {
                $this->addToAssertionCount(1);
            }
        }
    }

    public function testValeurAltereeRefusee(): void
    {
        $cipher = $this->app->cipher();
        $valeur = $cipher->encrypt(null, 't', 'c', 'r', 'données');
        [$v, $id, $b64] = explode(':', $valeur);
        $brut = base64_decode($b64);
        $brut[30] = chr(ord($brut[30]) ^ 1);
        $this->expectException(CryptoException::class);
        $cipher->decrypt(null, 't', 'c', 'r', "$v:$id:" . base64_encode($brut));
    }

    public function testCleParEspaceEtPorteeVerifiee(): void
    {
        $user = $this->createUser();
        $a = $this->app->workspaces()->create($user->id, 'cabinet', 'Clinique A');
        $b = $this->app->workspaces()->create($user->id, 'cabinet', 'Clinique B');
        $keyRing = $this->app->keyRing();
        self::assertNotSame($keyRing->activeKey($a['id'])->id, $keyRing->activeKey($b['id'])->id);
        self::assertNotSame($keyRing->activeKey(null)->id, $keyRing->activeKey($a['id'])->id);

        $cipher = $this->app->cipher();
        $valeur = $cipher->encrypt($a['id'], 'animals', 'owner_name_enc', 'x', 'M. Dupont');
        self::assertSame('M. Dupont', $cipher->decrypt($a['id'], 'animals', 'owner_name_enc', 'x', $valeur));
        $this->expectException(CryptoException::class);
        $cipher->decrypt($b['id'], 'animals', 'owner_name_enc', 'x', $valeur);
    }

    public function testClesStockeesEnveloppeesEtRelues(): void
    {
        $cle = $this->app->keyRing()->activeKey(null);
        $ligne = $this->db()->fetchOne('SELECT * FROM data_keys WHERE id = ?', [$cle->id]);
        self::assertNotNull($ligne);
        self::assertSame(1, (int) $ligne['master_key_version']);
        self::assertSame('system', $ligne['active_scope']);
        self::assertStringNotContainsString(base64_encode($cle->key), (string) $ligne['wrapped_key']);

        // Une autre « requête » (App neuve, cache vide) relit la même clé.
        $valeur = $this->app->cipher()->encrypt(null, 't', 'c', 'r', 'v');
        self::assertSame('v', $this->createApp()->cipher()->decrypt(null, 't', 'c', 'r', $valeur));
        self::assertSame($cle->id, $this->createApp()->keyRing()->activeKey(null)->id);
    }

    public function testRotationGardeLesAnciennesValeursLisibles(): void
    {
        $cipher = $this->app->cipher();
        $ancienne = $cipher->encrypt(null, 't', 'c', 'r', 'avant');
        $ancienId = FieldCipher::keyIdOf($ancienne);
        $nouvelle = $this->app->keyRing()->rotate(null);
        self::assertNotSame($ancienId, $nouvelle->id);
        $apres = $cipher->encrypt(null, 't', 'c', 'r', 'après');
        self::assertSame($nouvelle->id, FieldCipher::keyIdOf($apres));
        $relu = $this->createApp()->cipher();
        self::assertSame('avant', $relu->decrypt(null, 't', 'c', 'r', $ancienne));
        self::assertSame('après', $relu->decrypt(null, 't', 'c', 'r', $apres));
        self::assertSame(1, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM data_keys WHERE workspace_id IS NULL AND active = 1"));
    }

    public function testCleCreeeDansUneTransactionAnnuleeNEstPasGardee(): void
    {
        $keyRing = $this->app->keyRing();
        try {
            $this->db()->transaction(function () use ($keyRing): void {
                $keyRing->activeKey(null);
                throw new \RuntimeException('annulation');
            });
        } catch (\RuntimeException) {
        }
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM data_keys'));
        $valeur = $this->app->cipher()->encrypt(null, 't', 'c', 'r', 'v');
        self::assertSame('v', $this->createApp()->cipher()->decrypt(null, 't', 'c', 'r', $valeur), 'la clé utilisée existe bien en base');
    }

    public function testRotationDeLaCleMaitresse(): void
    {
        $valeur = $this->app->cipher()->encrypt(null, 't', 'c', 'r', 'v');
        $ancienne = $this->app->keyRing()->masterKey(1);
        $nouvelle = sodium_crypto_secretbox_keygen();

        $deuxCles = new KeyRing($this->db(), [1 => $ancienne, 2 => $nouvelle], 2, $this->clock);
        self::assertSame(1, $deuxCles->rewrapAll());
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT master_key_version FROM data_keys'));

        // L'ancienne version peut maintenant être retirée.
        $seule = new FieldCipher(new KeyRing($this->db(), [2 => $nouvelle], 2, $this->clock));
        self::assertSame('v', $seule->decrypt(null, 't', 'c', 'r', $valeur));
    }

    public function testFichierDeCleMaitresse(): void
    {
        $dossier = sys_get_temp_dir() . '/vetnutri-test-' . bin2hex(random_bytes(6));
        $chemin = $dossier . '/master.key';
        try {
            MasterKey::generate($chemin);
            self::assertSame('0600', substr(sprintf('%o', fileperms($chemin)), -4));
            self::assertSame(32, strlen(MasterKey::load($chemin)));
            try {
                MasterKey::generate($chemin);
                self::fail('une clé existante a été écrasée');
            } catch (CryptoException) {
                $this->addToAssertionCount(1);
            }
            $app = new App(new Config(['crypto' => ['master_keys' => [1 => $chemin]]]));
            self::assertSame(MasterKey::load($chemin), $app->keyRing()->masterKey(1));
            file_put_contents($chemin, "pas une clé\n");
            $this->expectException(CryptoException::class);
            MasterKey::load($chemin);
        } finally {
            @unlink($chemin);
            @rmdir($dossier);
        }
    }
}
