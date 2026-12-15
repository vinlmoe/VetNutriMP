<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;
use VetNutri\Auth\SignupScreening;

/** Pré-tri des inscriptions : une règle, un cas. */
final class SignupScreeningTest extends TestCase
{
    /** Inscription ordinaire depuis un navigateur. */
    private static function inscription(array $autres = []): array
    {
        return $autres + [
            'email' => 'alice.durand@example.org',
            'displayName' => 'Dr Alice Durand',
            'profession' => 'veterinaire',
            'ordinalNumber' => '12345',
            'userAgent' => 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15',
            'acceptLanguage' => 'fr-FR,fr;q=0.9',
            'origin' => 'https://vetnutri.fr',
            'secFetchSite' => 'same-origin',
            'secondsToSubmit' => 45,
            'registrationsFromNetwork' => 0,
            'siteBusy' => false,
        ];
    }

    public function testInscriptionOrdinaireSansSignal(): void
    {
        self::assertSame([], SignupScreening::evaluate(self::inscription()));
        self::assertSame(['level' => 'ok', 'score' => 0, 'flags' => []], SignupScreening::describe(''));
        self::assertNull(SignupScreening::describe(null), 'compte antérieur au pré-tri');
        // Noms et adresses ordinaires qui ne doivent rien déclencher.
        foreach (['Jean-François L\'Hôte', 'Dr. Franck Müller', '王小明', 'Nguyễn Thị Hương', 'M. Schwartz', 'Strzelczyk Krzysztof'] as $nom) {
            self::assertSame([], SignupScreening::evaluate(self::inscription(['displayName' => $nom])), $nom);
        }
        foreach (['jf.dupont+vetnutri@clinique-des-lilas.fr', 'cabinet2024@orange.fr', 'schwartz@uni-leipzig.de'] as $adresse) {
            self::assertSame([], SignupScreening::evaluate(self::inscription(['email' => $adresse])), $adresse);
        }
        // Sans défi, la durée de saisie est inconnue : pas de signal.
        self::assertSame([], SignupScreening::evaluate(self::inscription(['secondsToSubmit' => null])));
    }

    /** @return array<string, array{0: array<string, mixed>, 1: string}> */
    public static function signaux(): array
    {
        return [
            'hors navigateur' => [['origin' => null, 'secFetchSite' => null], 'hors_navigateur'],
            'agent absent' => [['userAgent' => ''], 'agent_script'],
            'agent curl' => [['userAgent' => 'curl/8.4.0'], 'agent_script'],
            'agent python' => [['userAgent' => 'python-requests/2.32'], 'agent_script'],
            'navigateur piloté' => [['userAgent' => 'Mozilla/5.0 HeadlessChrome/126.0'], 'agent_script'],
            'sans langue' => [['acceptLanguage' => null], 'sans_langue'],
            'saisie rapide' => [['secondsToSubmit' => 5], 'saisie_rapide'],
            'courriel jetable' => [['email' => 'x@yopmail.com'], 'courriel_jetable'],
            'sous-domaine jetable' => [['email' => 'alice@abc.mailinator.com'], 'courriel_jetable'],
            'courriel en chiffres' => [['email' => 'user8472619@example.org'], 'courriel_aleatoire'],
            'courriel sans voyelle' => [['email' => 'xkqzvbnmtrpw@example.org'], 'courriel_aleatoire'],
            'nom avec lien' => [['displayName' => 'Gagnez sur https://exemple.test'], 'nom_lien'],
            'nom avec domaine' => [['displayName' => 'casino-bonus.com'], 'nom_lien'],
            'nom en chiffres' => [['displayName' => 'user 84726'], 'nom_incoherent'],
            'nom sans lettre' => [['displayName' => '--'], 'nom_incoherent'],
            'nom imprononçable' => [['displayName' => 'Xkqzvbnmtr Dupont'], 'nom_incoherent'],
            'nom répété' => [['displayName' => 'aaaaaa bb'], 'nom_incoherent'],
            'nom recopié' => [['displayName' => 'Alice.Durand'], 'nom_egal_courriel'],
            'réseau actif' => [['registrationsFromNetwork' => 3], 'reseau_actif'],
            'site sollicité' => [['siteBusy' => true], 'site_sollicite'],
            'vétérinaire sans numéro' => [['ordinalNumber' => null], 'veterinaire_sans_numero'],
        ];
    }

    /** @param array<string, mixed> $autres */
    #[DataProvider('signaux')]
    public function testChaqueSignal(array $autres, string $attendu): void
    {
        self::assertContains($attendu, SignupScreening::evaluate(self::inscription($autres)));
    }

    public function testEtudiantSansNumeroNEstPasSignale(): void
    {
        self::assertSame([], SignupScreening::evaluate(self::inscription(['profession' => 'etudiant', 'ordinalNumber' => null])));
    }

    public function testNiveauxEtCodesInconnus(): void
    {
        self::assertSame('ok', SignupScreening::describe('veterinaire_sans_numero')['level']);
        self::assertSame('check', SignupScreening::describe('saisie_rapide')['level']);
        $suspect = SignupScreening::describe('hors_navigateur,agent_script,code_retire');
        self::assertSame(['level' => 'suspect', 'score' => 70, 'flags' => ['hors_navigateur', 'agent_script']], $suspect);
        self::assertSame(100, SignupScreening::describe(implode(',', array_keys(SignupScreening::POIDS)))['score'], 'plafonné');
        // Codes gardés dans l'ordre de la liste, inconnus écartés, dans la taille de la colonne.
        self::assertSame('hors_navigateur,nom_lien', SignupScreening::encode(['nom_lien', 'inconnu', 'hors_navigateur']));
        self::assertLessThanOrEqual(255, strlen(SignupScreening::encode(array_keys(SignupScreening::POIDS))));
    }
}
