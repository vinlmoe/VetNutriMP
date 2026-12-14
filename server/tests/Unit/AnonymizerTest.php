<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Research\Anonymizer;

/**
 * Règles d'anonymisation de l'extraction pour la recherche, une par une
 * (docs/RECHERCHE_DONNEES_ANONYMISEES.tex, section « Règles »).
 */
final class AnonymizerTest extends TestCase
{
    // --- 1. Identifiants directs ------------------------------------------------------------

    public function testIdentifiantsDirectsSupprimes(): void
    {
        $dossiers = $this->groupe(5, ['nom' => 'Médor', 'ownerName' => 'M. Dupont', 'jsonbinId' => 'BIN-42', 'examStudentNumber' => 'E2026-17', 'id' => 'PUCE-250269', 'workspace_id' => 'ESPACE-1', 'created_by' => 'VETO-1']);
        $sortie = $this->json((new Anonymizer())->anonymize($dossiers));
        foreach (['Médor', 'Dupont', 'BIN-42', 'E2026-17', 'PUCE-250269', 'ESPACE-1', 'VETO-1', 'animal-', 'consult-', 'ration-'] as $identifiant) {
            self::assertStringNotContainsString($identifiant, $sortie, "identifiant $identifiant présent dans le jeu");
        }
        $animal = (new Anonymizer())->anonymize($dossiers)['animals'][0];
        self::assertSame(
            ['id', 'species', 'breed', 'breedGeneralized', 'sex', 'neutered', 'firstConsultationYear', 'ageClass', 'weights', 'consultations'],
            array_keys($animal),
            'seules les colonnes prévues sortent'
        );
    }

    // --- 2. Textes libres -------------------------------------------------------------------

    public function testTextesLibresSupprimes(): void
    {
        $textes = [
            'observation' => 'Abattement depuis lundi',
            'cRendu' => 'Compte rendu : insuffisance rénale',
            'objectConsult' => 'Motif : amaigrissement',
            'prescriptionAnamnese' => 'Vit chez Mme Martin',
            'prescriptionAdditionalText' => 'Rappeler le 06 12 34 56 78',
            'keywordsJson' => '["clinique des Tilleuls"]',
        ];
        $dossiers = $this->groupe(5, ['summary' => 'Chien de berger du voisin'], $textes, ['name' => 'Ration de Médor', 'nomLibre' => 'Ration Tilleuls', 'description' => 'Régime de la clinique']);
        $sortie = $this->json((new Anonymizer())->anonymize($dossiers));
        foreach ([...array_values($textes), 'Chien de berger du voisin', 'Ration de Médor', 'Ration Tilleuls', 'Régime de la clinique', 'Tilleuls'] as $texte) {
            self::assertStringNotContainsString($texte, $sortie);
        }
    }

    // --- 3. Nouveaux identifiants -----------------------------------------------------------

    public function testNouveauxIdentifiantsAChaqueExtraction(): void
    {
        $dossiers = $this->groupe(5);
        $a = (new Anonymizer())->anonymize($dossiers)['animals'];
        $b = (new Anonymizer())->anonymize($dossiers)['animals'];
        $idsA = array_column($a, 'id');
        $idsB = array_column($b, 'id');
        self::assertCount(5, array_unique($idsA));
        self::assertSame([], array_intersect($idsA, $idsB), 'un animal ne se relie pas d\'une extraction à l\'autre');
        $consultations = array_merge(...array_map(static fn (array $x): array => array_column($x['consultations'], 'id'), $a));
        self::assertSame([], preg_grep('/consult-/', $consultations));
        foreach ($idsA as $id) {
            self::assertMatchesRegularExpression('/^[0-9a-f]{16}$/', $id);
        }
    }

    // --- 4. Âge et dates --------------------------------------------------------------------

    public function testAgeEnMoisALaConsultation(): void
    {
        self::assertSame(0, Anonymizer::ageEnMois(Anonymizer::date('2026-01-15'), Anonymizer::date('2026-02-14')));
        self::assertSame(1, Anonymizer::ageEnMois(Anonymizer::date('2026-01-15'), Anonymizer::date('2026-02-15')));
        self::assertSame(35, Anonymizer::ageEnMois(Anonymizer::date('2020-03-31'), Anonymizer::date('2023-03-01')));
        self::assertNull(Anonymizer::ageEnMois(Anonymizer::date('2027-01-01'), Anonymizer::date('2026-01-01')), 'naissance après la consultation');
        self::assertNull(Anonymizer::ageEnMois(null, Anonymizer::date('2026-01-01')));
        self::assertNull(Anonymizer::date('13/12/2026'));
        self::assertNull(Anonymizer::date('2026-02-30'));
        self::assertSame('2026-12-13', Anonymizer::date('2026-12-13T10:00')?->format('Y-m-d'));

        $animal = (new Anonymizer())->anonymize($this->groupe(5))['animals'][0];
        self::assertSame('1 à 6 ans', $animal['ageClass'], 'âge publié : classe à la première consultation');
        foreach ($animal['consultations'] as $c) {
            self::assertArrayNotHasKey('ageMonths', $c, 'pas d\'âge par consultation');
            self::assertArrayNotHasKey('ageClass', $c);
        }
    }

    public function testClassesDAgePourLesEspecesRares(): void
    {
        self::assertSame('moins de 1 an', Anonymizer::classeAge(11));
        self::assertSame('1 à 6 ans', Anonymizer::classeAge(12));
        self::assertSame('7 à 11 ans', Anonymizer::classeAge(84));
        self::assertSame('12 ans et plus', Anonymizer::classeAge(200));
        self::assertSame(Anonymizer::AGE_INCONNU, Anonymizer::classeAge(null));

        $animal = (new Anonymizer())->anonymize($this->groupe(5, ['specieId' => 'LAPIN']))['animals'][0];
        self::assertSame('LAPIN', $animal['species']);
        self::assertSame('1 à 6 ans', $animal['ageClass']);
    }

    /** Audit F7 : poids arrondis, délais à la semaine, listes fermées. */
    public function testValeursArrondiesEtListesFermees(): void
    {
        self::assertSame([0.035, 0.42, 4.4, 9.9, 12.0, 30.5, 99.5, 510.0, null, null],
            array_map(Anonymizer::poids(...), [0.03549, 0.4234, 4.37, 9.94, 12.1, 30.4, 99.6, 512.3, 0, 'x']));
        self::assertSame([0, 0, 7, -14, 175], array_map(Anonymizer::semaine(...), [0, 3, 4, -12, 177]));
        self::assertSame('EVOLUTIVE', Anonymizer::valeurFermee('EVOLUTIVE', Anonymizer::TYPES_CONSULTATION));
        self::assertNull(Anonymizer::valeurFermee('Suivi de M. Dupont', Anonymizer::TYPES_CONSULTATION));
        self::assertNull(Anonymizer::valeurFermee(null, Anonymizer::TYPES_CONSULTATION));
        $perso = Anonymizer::referentiel(['shared' => false, 'espece' => 'DOG', 'stadePhysio' => 'Élevage des Tilleuls', 'maladie' => 0]);
        self::assertNull($perso['physiologicalStage']);
        self::assertSame('ADULTE', Anonymizer::referentiel(['shared' => false, 'espece' => 'DOG', 'stadePhysio' => 'Adulte'])['physiologicalStage']);
        $animal = (new Anonymizer())->anonymize($this->groupe(5))['animals'][0];
        self::assertSame(['STANDARD', null], array_column($animal['consultations'], 'type'), 'type inconnu (SUIVI) retiré');
    }

    /** Audit F7 : un groupe doit réunir des animaux de plusieurs espaces. */
    public function testGroupeDUnSeulEspaceExclu(): void
    {
        $unSeul = array_map(static fn (array $d): array => ['workspace' => 'ws-1'] + $d, $this->groupe(6));
        $r = (new Anonymizer())->anonymize($unSeul);
        self::assertSame([[], 6], [$r['animals'], $r['excluded']['k_anonymat']]);
        $deux = $unSeul;
        $deux[5]['workspace'] = 'ws-2';
        $r = (new Anonymizer())->anonymize($deux);
        self::assertCount(6, $r['animals']);
        self::assertStringNotContainsString('ws-', json_encode($r, JSON_THROW_ON_ERROR), "l'espace n'est jamais publié");
    }

    public function testDatesRemplaceesParDesDelaisEtLAnnee(): void
    {
        $resultat = (new Anonymizer())->anonymize($this->groupe(5));
        $animal = $resultat['animals'][0];
        self::assertSame([0, 175], array_column($animal['consultations'], 'day'), 'délais ramenés à la semaine');
        self::assertSame([], array_column($animal['consultations'], 'year'), 'pas d\'année par consultation');
        self::assertSame(2025, $animal['firstConsultationYear']);
        self::assertSame([['day' => -14, 'weightKg' => 30.5], ['day' => 175, 'weightKg' => 31.0]], $animal['weights'], 'pesée à 0 ignorée');
        self::assertDoesNotMatchRegularExpression('/\d{4}-\d{2}-\d{2}/', $this->json($resultat), 'aucune date complète (naissance, consultation, pesée)');
    }

    // --- 5. k-anonymat ----------------------------------------------------------------------

    public function testKAnonymatRaceGardeeRegroupeeOuExclue(): void
    {
        $dossiers = [
            ...$this->groupe(5, ['race' => 'Labrador Retriever']),
            // Deux races rares du même groupe (chien, mâle, 1 à 6 ans) : regroupées en « autre race ».
            ...$this->groupe(3, ['race' => 'Chien nu du Pérou']),
            ...$this->groupe(2, ['race' => 'Mudi']),
            // Croisés : 2 seulement, même après regroupement → exclus.
            ...$this->groupe(2, ['race' => 'Croisé berger']),
        ];
        $r = (new Anonymizer(5))->anonymize($dossiers);
        $races = array_count_values(array_column($r['animals'], 'breed'));
        ksort($races);
        self::assertSame([Anonymizer::RACE_AUTRE => 5, 'labrador retriever' => 5], $races);
        self::assertSame(2, $r['excluded']['k_anonymat']);
        self::assertSame(7, $r['generalizedBreeds']);
        self::assertSame(7, $r['generalizedYears'], 'année retirée avant de regrouper la race');
        foreach ($r['animals'] as $a) {
            self::assertSame($a['breed'] !== 'labrador retriever', $a['breedGeneralized']);
        }
        self::assertStringNotContainsString('rou', implode(' ', array_column($r['animals'], 'breed')));
    }

    public function testKAnonymatSurSexeEtClasseDAge(): void
    {
        $dossiers = [...$this->groupe(5), ...$this->groupe(4, ['sexId' => 3]), ...$this->groupe(1, ['birthdate' => '2024-06-01'])];
        $r = (new Anonymizer())->anonymize($dossiers);
        self::assertCount(5, $r['animals']);
        self::assertSame(5, $r['excluded']['k_anonymat']);
        self::assertSame(['M'], array_values(array_unique(array_column($r['animals'], 'sex'))));
    }

    /**
     * Relecture J7 : année par consultation et âge en mois exact redonnaient
     * les dates de visite (écart qui enjambe un 1er janvier) et de naissance
     * (passage de 59 à 60 mois entre deux visites proches).
     */
    public function testDatesDeVisiteEtDeNaissanceNonReconstructibles(): void
    {
        $dossiers = [];
        foreach ([0, 0, 0, 0, 0] as $i => $sexe) {
            $dossiers[] = $this->dossierDates("lab-$i", $sexe, '2020-03-17', ['2024-12-30', '2025-01-02', '2025-03-15', '2025-03-18']);
        }
        $r = (new Anonymizer())->anonymize($dossiers);
        self::assertCount(5, $r['animals']);
        foreach ($r['animals'] as $animal) {
            self::assertSame(2024, $animal['firstConsultationYear']);
            self::assertSame('1 à 6 ans', $animal['ageClass']);
            self::assertSame([0, 0, 77, 77], array_column($animal['consultations'], 'day'));
            foreach ($animal['consultations'] as $c) {
                self::assertSame([], array_intersect(['year', 'ageMonths', 'ageClass'], array_keys($c)), 'ni année ni âge par consultation');
            }
        }
    }

    /**
     * Relecture J7 : la clé du k-anonymat laissait de côté le statut stérilisé
     * et l'année ; un labrador castré parmi 4 entiers sortait seul de sa
     * combinaison publiée.
     */
    public function testKAnonymatSurTousLesQuasiIdentifiantsPublies(): void
    {
        $dossiers = [];
        foreach ([0, 1, 0, 0, 0] as $i => $sexe) {
            $dossiers[] = $this->dossierDates("lab-$i", $sexe, '2020-03-17', ['2025-01-02', '2025-03-15']);
        }
        // Un sixième, même profil, suivi à partir de 2024 : seul de son année.
        $dossiers[] = $this->dossierDates('lab-annee', 0, '2020-03-17', ['2024-06-02']);
        $r = (new Anonymizer())->anonymize($dossiers);
        // L'année retirée réunit les 5 entiers ; le castré, seul même sans race
        // ni statut, est exclu.
        self::assertCount(5, $r['animals']);
        $this->assertKAnonyme($r['animals'], 5);
        self::assertSame(1, $r['excluded']['k_anonymat']);
        self::assertSame(6, $r['generalizedYears']);
        self::assertSame([null], array_values(array_unique(array_column($r['animals'], 'firstConsultationYear'))));
        self::assertSame([false], array_values(array_unique(array_column($r['animals'], 'neutered'))));
        self::assertSame(['labrador'], array_values(array_unique(array_column($r['animals'], 'breed'))));

        // Toute la combinaison publiée de l'animal entre dans la clé.
        $publie = array_diff(array_keys($r['animals'][0]), ['id', 'breedGeneralized', 'weights', 'consultations']);
        sort($publie);
        self::assertSame(['ageClass', 'breed', 'firstConsultationYear', 'neutered', 'sex', 'species'], array_values($publie));

        // Groupe assez grand avec un castré seul : il est exclu plutôt que d'être reconnaissable.
        $dossiers = [];
        foreach ([0, 0, 0, 0, 0, 1] as $i => $sexe) {
            $dossiers[] = $this->dossierDates("lab-b$i", $sexe, '2020-03-17', ['2025-01-02']);
        }
        $r = (new Anonymizer())->anonymize($dossiers);
        $this->assertKAnonyme($r['animals'], 5);
        self::assertSame(1, $r['excluded']['k_anonymat']);
        self::assertSame([false], array_values(array_unique(array_column($r['animals'], 'neutered'))));
    }

    public function testKJamaisInferieurA5(): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new Anonymizer(4);
    }

    public function testKParametrable(): void
    {
        $r = (new Anonymizer(6))->anonymize($this->groupe(5));
        self::assertSame([], $r['animals']);
        self::assertSame(5, $r['excluded']['k_anonymat']);
    }

    public function testRaceNormaliseeEtClasses(): void
    {
        self::assertSame('berger allemand', Anonymizer::normaliserRace('  Berger  Allemand '));
        self::assertSame('epagneul breton', Anonymizer::normaliserRace('Épagneul-Breton'));
        self::assertSame('sacre de birmanie', Anonymizer::normaliserRace('Sacré de Birmanie'));
        self::assertSame('', Anonymizer::normaliserRace(str_repeat('texte libre ', 10)));
        self::assertSame(Anonymizer::RACE_NON_PRECISEE, Anonymizer::classeRace(''));
        self::assertSame(Anonymizer::RACE_CROISEE, Anonymizer::classeRace('croise labrador'));
        self::assertSame(Anonymizer::RACE_CROISEE, Anonymizer::classeRace('europeen'));
        self::assertSame(Anonymizer::RACE_AUTRE, Anonymizer::classeRace('mudi'));
    }

    // --- Ce qui reste ----------------------------------------------------------------------

    public function testCeQuiResteSexeStatutPoidsNecRationsReferentiels(): void
    {
        self::assertSame(['F', true], Anonymizer::sexe(3));
        self::assertSame(['M', false], Anonymizer::sexe(0));
        self::assertSame('DOG', Anonymizer::espece('CHIEN'));
        self::assertSame('CAT', Anonymizer::espece('1'));
        self::assertSame('AUTRE', Anonymizer::espece('dragon'));
        self::assertSame(['REF-G', 'M1', 'M2'], Anonymizer::idsReferentiels('REF-G', 'M1,M2'));
        self::assertSame(['M1'], Anonymizer::idsReferentiels(null, '["M1"]'));

        $animal = (new Anonymizer())->anonymize($this->groupe(5, ['sexId' => 1]))['animals'][0];
        self::assertSame('M', $animal['sex']);
        self::assertTrue($animal['neutered']);
        $c = $animal['consultations'][0];
        self::assertSame(30.0, $c['weightKg']);
        self::assertSame(5, $c['bodyConditionScore']);
        self::assertNull($c['idealWeightKg'], 'poids idéal non saisi (0)');
        self::assertSame([['catalogId' => 'REF-PARTAGE', 'version' => 3], ['personal' => true, 'species' => 'DOG', 'physiologicalStage' => 'ADULTE', 'disease' => true]], $c['references']);
        $ration = $c['rations'][0];
        self::assertTrue($ration['current']);
        self::assertSame(
            [
                ['catalogFoodId' => 'FOOD-PARTAGE', 'version' => 2, 'quantity' => 250.0, 'target' => 1],
                ['personalFood' => true, 'foodGroup' => 4, 'foodType' => 2, 'quantity' => 30.0, 'target' => 0],
            ],
            $ration['foods']
        );
    }

    // --- Outils ---------------------------------------------------------------------------

    /**
     * $n dossiers semblables : chien mâle entier né en 2022, deux consultations
     * en 2025, une ration (aliment partagé et aliment personnel).
     *
     * @param array<string, mixed> $animal colonnes d'ANIMALS à remplacer
     * @param array<string, mixed> $consultation colonnes de CONSULTATIONS ajoutées
     * @param array<string, mixed> $ration colonnes de RATIONS ajoutées
     * @return list<array<string, mixed>>
     */
    private function groupe(int $n, array $animal = [], array $consultation = [], array $ration = []): array
    {
        static $compteur = 0;
        $dossiers = [];
        for ($i = 0; $i < $n; $i++) {
            $numero = $compteur++;
            $dossiers[] = [
                'animal' => $animal + ['uuid' => "animal-$numero", 'specieId' => 'DOG', 'sexId' => 0, 'birthdate' => '2022-01-10', 'race' => 'Labrador Retriever'],
                'weights' => [
                    ['date' => '2025-07-11', 'value' => 31.0],
                    ['date' => '2025-01-01', 'value' => 30.5],
                    ['date' => '2025-02-01', 'value' => 0.0],
                ],
                'consultations' => [
                    $consultation + [
                        'uuid' => "consult-$numero", 'date' => '2025-07-11', 'typeConsultation' => 'SUIVI', 'weight' => 31.0, 'BCS' => 5,
                        'references' => [], 'rations' => [],
                    ],
                    $consultation + [
                        'uuid' => "consult-$numero-0", 'date' => '2025-01-15', 'typeConsultation' => 'STANDARD', 'weight' => 30.0, 'idealWeight' => 0.0, 'BCS' => 5,
                        'MCS' => 3, 'coefficientAjustement' => 1.1, 'k1Value' => 1.0,
                        'references' => [
                            ['shared' => true, 'uuid' => 'REF-PARTAGE', 'version' => 3, 'espece' => 'DOG', 'stadePhysio' => 'ADULTE', 'maladie' => 0],
                            ['shared' => false, 'uuid' => 'REF-PERSO', 'version' => 1, 'espece' => 'DOG', 'stadePhysio' => 'ADULTE', 'maladie' => 1, 'nom' => 'Référentiel clinique des Tilleuls'],
                        ],
                        'rations' => [
                            $ration + [
                                'uuid' => "ration-$numero", 'actual' => 1, 'recette' => 0, 'etapeEvolutive' => 0, 'coef' => 1.0, 'poids' => 30.0,
                                'foods' => [
                                    ['shared' => true, 'uuid' => 'FOOD-PARTAGE', 'version' => 2, 'quantity' => 250.0, 'refTarget' => 1],
                                    ['shared' => false, 'uuid' => 'FOOD-PERSO', 'version' => 1, 'groupAlim' => 4, 'typeAlim' => 2, 'quantity' => 30.0, 'refTarget' => 0, 'nameDef' => 'Pâtée maison Tilleuls'],
                                ],
                            ],
                        ],
                    ],
                ],
            ];
        }
        return $dossiers;
    }

    /**
     * Chaque combinaison publiée (clé du k-anonymat) compte au moins $k animaux.
     *
     * @param list<array<string, mixed>> $animaux
     */
    private function assertKAnonyme(array $animaux, int $k): void
    {
        foreach (array_count_values(array_map(Anonymizer::cleGroupe(...), $animaux)) as $cle => $n) {
            self::assertGreaterThanOrEqual($k, $n, "combinaison publiée $cle");
        }
    }

    /**
     * Labrador ($sexId) né le $naissance, une consultation par date.
     *
     * @param list<string> $dates
     * @return array<string, mixed>
     */
    private function dossierDates(string $uuid, int $sexId, string $naissance, array $dates): array
    {
        return [
            'animal' => ['uuid' => $uuid, 'specieId' => 'DOG', 'sexId' => $sexId, 'birthdate' => $naissance, 'race' => 'Labrador'],
            'weights' => [],
            'consultations' => array_map(
                static fn (string $d): array => ['uuid' => "$uuid-$d", 'date' => $d, 'weight' => 30.0, 'references' => [], 'rations' => []],
                $dates
            ),
        ];
    }

    /** @param array<string, mixed> $resultat */
    private function json(array $resultat): string
    {
        return json_encode($resultat, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR);
    }
}
