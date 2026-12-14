<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Catalog\CatalogImportException;
use VetNutri\Catalog\JsonStreamReader;
use VetNutri\Http\Negotiation;

/**
 * Lecture en flux du fichier de lignes du catalogue, et négociation HTTP de
 * l'instantané.
 */
final class JsonStreamReaderTest extends TestCase
{
    /** @var list<string> */
    private array $fichiers = [];

    protected function tearDown(): void
    {
        foreach ($this->fichiers as $fichier) {
            @unlink($fichier);
        }
        parent::tearDown();
    }

    public function testParcoursPositionsEtValeurs(): void
    {
        $lignes = [
            ['a' => 'guillemet " et barre \\', 'b' => 1.5, 'c' => null, 'd' => true],
            ['a' => 'fin par barre \\', 'b' => -2, 'c' => 'Œuf {[accolades]}', 'd' => false],
            ['a' => '\\"', 'b' => 1e300, 'c' => "ligne\nnouvelle", 'd' => false],
        ];
        foreach ([0, JSON_PRETTY_PRINT] as $options) {
            $lecteur = new JsonStreamReader($this->fichier(json_encode(
                ['entete' => 'x', 'tables' => ['T1' => $lignes, 'T2' => []]],
                JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR | $options
            )));
            self::assertTrue($lecteur->open('{'));
            self::assertSame('entete', $lecteur->readKey());
            self::assertSame('x', $lecteur->readValue(0));
            self::assertTrue($lecteur->nextOrClose('}'));
            self::assertSame('tables', $lecteur->readKey());
            self::assertTrue($lecteur->open('{'));
            self::assertSame('T1', $lecteur->readKey());
            $position = $lecteur->tell();
            self::assertTrue($lecteur->open('['));
            $n = 0;
            do {
                $lecteur->skipValue();
                $n++;
            } while ($lecteur->nextOrClose(']'));
            self::assertSame(3, $n);
            self::assertTrue($lecteur->nextOrClose('}'));
            self::assertSame('T2', $lecteur->readKey());
            self::assertFalse($lecteur->open('['));
            self::assertFalse($lecteur->nextOrClose('}'));
            self::assertFalse($lecteur->nextOrClose('}'));
            self::assertSame('', $lecteur->peek());

            $lecteur->seek($position);
            self::assertTrue($lecteur->open('['));
            $lues = [];
            do {
                $lues[] = $lecteur->readValue(1);
            } while ($lecteur->nextOrClose(']'));
            self::assertSame($lignes, $lues);
        }
    }

    public function testValeursAChevalSurPlusieursBlocs(): void
    {
        // Lignes de taille variable autour des limites du tampon (1 Mo).
        $lignes = [];
        for ($i = 0; $i < 300; $i++) {
            $lignes[] = ['id' => $i, 'texte' => str_repeat('é"\\', $i * 7 % 5000 + 1), 'v' => $i / 3];
        }
        $lignes[] = ['id' => -1, 'texte' => str_repeat('x', 2_500_000), 'v' => 0.5];
        $lecteur = new JsonStreamReader($this->fichier(json_encode($lignes, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR)));
        self::assertTrue($lecteur->open('['));
        $i = 0;
        do {
            self::assertSame(md5(serialize($lignes[$i])), md5(serialize($lecteur->readValue(1))), "ligne $i");
            $i++;
        } while ($lecteur->nextOrClose(']'));
        self::assertSame(count($lignes), $i);
    }

    public function testErreursDeSyntaxe(): void
    {
        foreach (['', '{"a": ', '{"a": "non terminé', '[{"a": 1}', '{"a" 1}', '[1 2]', '{"a": {"b": {"c": 1}}}'] as $texte) {
            $lecteur = new JsonStreamReader($this->fichier($texte));
            try {
                if ($lecteur->peek() === '[') {
                    $lecteur->open('[');
                    do {
                        $lecteur->readValue(1);
                    } while ($lecteur->nextOrClose(']'));
                } else {
                    $lecteur->open('{');
                    $lecteur->readKey();
                    $lecteur->readValue(1);
                    $lecteur->nextOrClose('}');
                }
                self::fail('Erreur attendue pour ' . json_encode($texte));
            } catch (CatalogImportException $e) {
                self::assertStringContainsString('JSON invalide', $e->getMessage());
            }
        }
        $this->expectException(CatalogImportException::class);
        new JsonStreamReader('/chemin/inexistant.json');
    }

    public function testNegociation(): void
    {
        $etag = 'W/"3-abc"';
        foreach (['W/"3-abc"', '"3-abc"', 'W/"1-x", W/"3-abc"', '*'] as $valeur) {
            self::assertTrue(Negotiation::etagMatches($valeur, $etag), $valeur);
        }
        foreach ([null, '', 'W/"2-abc"', '"3-ab"'] as $valeur) {
            self::assertFalse(Negotiation::etagMatches($valeur, $etag), (string) $valeur);
        }
        foreach (['gzip', 'br, gzip;q=0.5', 'GZIP', 'x-gzip', '*', 'deflate, *;q=0.1'] as $valeur) {
            self::assertTrue(Negotiation::acceptsGzip($valeur), $valeur);
        }
        foreach ([null, '', 'identity', 'gzip;q=0', 'br, deflate', '*;q=0', 'gzip;q=0, *'] as $valeur) {
            self::assertFalse(Negotiation::acceptsGzip($valeur), (string) $valeur);
        }
    }

    private function fichier(string $contenu): string
    {
        $chemin = (string) tempnam(sys_get_temp_dir(), 'vetnutri-json-');
        file_put_contents($chemin, $contenu);
        $this->fichiers[] = $chemin;
        return $chemin;
    }
}
