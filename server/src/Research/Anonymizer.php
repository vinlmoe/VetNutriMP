<?php

declare(strict_types=1);

namespace VetNutri\Research;

use DateTimeImmutable;

/**
 * Règles d'anonymisation d'une extraction pour la recherche
 * (docs/RECHERCHE_DONNEES_ANONYMISEES.tex), sans accès à la base : chaque
 * règle est une fonction testée à part (tests/Unit/AnonymizerTest.php).
 *
 * Entrée : dossiers bruts assemblés par {@see ResearchExporter} à partir des
 * seules colonnes en clair utiles (aucune colonne chiffrée, aucun texte libre
 * n'est lu) ; les animaux à exclure (opposition, espace sans accord, école,
 * troupeau, copie d'examen, ligne supprimée) sont déjà écartés et comptés.
 *
 * Sortie : animaux sans identifiant direct, avec de nouveaux identifiants
 * aléatoires propres à l'extraction, des délais à la place des dates et un
 * k-anonymat (k ≥ {@see K_MIN}) sur tous les quasi-identifiants publiés.
 *
 * Dates : seuls sortent les jours écoulés depuis la première consultation,
 * l'année de cette première consultation et la classe d'âge à cette date. Ni
 * l'année de chaque consultation (un écart en jours qui enjambe un 1er janvier
 * situerait la première visite à quelques jours près), ni l'âge à chaque
 * consultation (le passage d'un mois, ou d'une classe, au suivant entre deux
 * visites proches donnerait le jour de naissance).
 *
 * k-anonymat : la clé est exactement ce qui est publié sur l'animal (espèce,
 * race, sexe, statut stérilisé, classe d'âge à la première consultation, année
 * de la première consultation). Un groupe plus petit que k est généralisé pas à
 * pas ({@see GENERALISATIONS}) : année retirée, puis race regroupée en classe,
 * puis statut stérilisé retiré ; l'animal est exclu si son groupe reste trop
 * petit. Un groupe doit aussi réunir des animaux d'au moins {@see MIN_ESPACES}
 * espaces : cinq animaux d'un même élevage ne forment pas une classe, et une
 * race (texte libre) ne sort telle quelle que saisie dans plusieurs espaces.
 *
 * Valeurs : poids arrondis ({@see poids}), délais ramenés à la semaine
 * ({@see semaine}), type de consultation et stade physiologique pris dans des
 * listes fermées : deux pesées exactes connues d'un tiers ne suffisent plus à
 * retrouver un dossier.
 */
final class Anonymizer
{
    /** Seuil minimal du k-anonymat (jamais moins, quel que soit le paramètre). */
    public const K_MIN = 5;

    /** Espaces distincts exigés dans chaque groupe du k-anonymat. */
    public const MIN_ESPACES = 2;

    /** Types de consultation publiés (énumération TypeConsultation) ; autre valeur : null. */
    public const TYPES_CONSULTATION = ['STANDARD', 'EVOLUTIVE'];

    /** Stades physiologiques publiés (énumération StadePhysio) ; autre valeur : null. */
    public const STADES_PHYSIO = ['ADULTE', 'CROISSANCE', 'LACTATION', 'GESTATION', 'HOSPIT'];

    /** Classes d'âge (bornes en mois, incluses à gauche). */
    public const CLASSES_AGE = [
        [0, 12, 'moins de 1 an'],
        [12, 84, '1 à 6 ans'],
        [84, 144, '7 à 11 ans'],
        [144, PHP_INT_MAX, '12 ans et plus'],
    ];
    public const AGE_INCONNU = 'inconnu';

    public const RACE_NON_PRECISEE = 'classe : non précisée';
    public const RACE_CROISEE = 'classe : croisée ou commune';
    public const RACE_AUTRE = 'classe : autre race';

    /** Généralisations successives d'un groupe trop petit (champ publié retouché). */
    public const GENERALISATIONS = ['firstConsultationYear', 'breed', 'neutered'];

    /** Libellés et numéros de l'énumération Espece de l'application → libellé canonique. */
    private const ESPECES = [
        'DOG' => 'DOG', 'CHIEN' => 'DOG', '0' => 'DOG',
        'CAT' => 'CAT', 'CHAT' => 'CAT', '1' => 'CAT',
        'PRIMATE' => 'PRIMATE', '3' => 'PRIMATE',
        'RAT' => 'RAT', '4' => 'RAT',
        'SOURIS' => 'SOURIS', '5' => 'SOURIS',
        'FURET' => 'FURET', '6' => 'FURET',
        'LAPIN' => 'LAPIN', '7' => 'LAPIN',
        'CHEVAL' => 'CHEVAL', '8' => 'CHEVAL',
        'FELIN' => 'FELIN', '9' => 'FELIN',
        'CANIN' => 'CANIN', '10' => 'CANIN',
        'HERBIVORE' => 'HERBIVORE', '11' => 'HERBIVORE',
        'FOLIVORE' => 'FOLIVORE', '12' => 'FOLIVORE',
    ];

    /** @var callable(): string */
    private $nouvelId;

    /**
     * @param int $k seuil du k-anonymat, relevé à {@see K_MIN} s'il est plus petit
     * @param (callable(): string)|null $nouvelId fabrique d'identifiants (aléatoires par défaut)
     */
    public function __construct(
        private readonly int $k = self::K_MIN,
        ?callable $nouvelId = null,
        private readonly int $espacesMin = self::MIN_ESPACES
    ) {
        if ($espacesMin < 1) {
            throw new \InvalidArgumentException('Il faut au moins un espace par groupe.');
        }
        if ($k < self::K_MIN) {
            throw new \InvalidArgumentException('k doit valoir au moins ' . self::K_MIN . '.');
        }
        $this->nouvelId = $nouvelId ?? static fn (): string => bin2hex(random_bytes(8));
    }

    // --- Règles élémentaires -------------------------------------------------------------

    /** Espèce canonique (libellé de l'énumération Espece) ; AUTRE si inconnue. */
    public static function espece(?string $specieId): string
    {
        $cle = strtoupper(trim((string) $specieId));
        return self::ESPECES[$cle] ?? 'AUTRE';
    }

    /** Date AAAA-MM-JJ (début d'un texte ISO) ; null si absente ou invalide. */
    public static function date(?string $texte): ?DateTimeImmutable
    {
        $texte = trim((string) $texte);
        if (!preg_match('/^(\d{4})-(\d{2})-(\d{2})/', $texte, $m) || !checkdate((int) $m[2], (int) $m[3], (int) $m[1])) {
            return null;
        }
        return new DateTimeImmutable($m[1] . '-' . $m[2] . '-' . $m[3] . ' 00:00:00', new \DateTimeZone('UTC'));
    }

    /** Âge en mois révolus à une date ; null si inconnu ou négatif (saisie incohérente). */
    public static function ageEnMois(?DateTimeImmutable $naissance, ?DateTimeImmutable $le): ?int
    {
        if ($naissance === null || $le === null) {
            return null;
        }
        $mois = ((int) $le->format('Y') - (int) $naissance->format('Y')) * 12
            + (int) $le->format('n') - (int) $naissance->format('n')
            - ((int) $le->format('j') < (int) $naissance->format('j') ? 1 : 0);
        return $mois < 0 || $mois > 600 ? null : $mois;
    }

    public static function classeAge(?int $mois): string
    {
        if ($mois === null) {
            return self::AGE_INCONNU;
        }
        foreach (self::CLASSES_AGE as [$min, $max, $libelle]) {
            if ($mois >= $min && $mois < $max) {
                return $libelle;
            }
        }
        return self::AGE_INCONNU;
    }

    /** Délai ramené à la semaine la plus proche (multiple de 7 jours). */
    public static function semaine(int $jours): int
    {
        return 7 * (int) round($jours / 7);
    }

    /**
     * Poids arrondi : deux chiffres significatifs sous 1 kg, 0,1 kg sous 10 kg,
     * 0,5 kg sous 100 kg, 5 kg au-delà.
     */
    public static function poids(mixed $valeur): ?float
    {
        $kg = self::positif($valeur);
        if ($kg === null) {
            return null;
        }
        if ($kg < 1) {
            $pas = 10 ** (floor(log10($kg)) - 1);
        } else {
            $pas = $kg < 10 ? 0.1 : ($kg < 100 ? 0.5 : 5.0);
        }
        return round(round($kg / $pas) * $pas, 6);
    }

    /** Valeur d'une liste fermée (casse et accents ignorés), sinon null. */
    public static function valeurFermee(mixed $valeur, array $liste): ?string
    {
        if (!is_string($valeur)) {
            return null;
        }
        $cle = strtoupper(str_replace(' ', '', self::normaliserRace($valeur)));
        return in_array($cle, $liste, true) ? $cle : null;
    }

    /** Jours écoulés depuis $origine (négatif avant). */
    public static function joursDepuis(DateTimeImmutable $origine, DateTimeImmutable $date): int
    {
        return (int) round(($date->getTimestamp() - $origine->getTimestamp()) / 86400);
    }

    /**
     * Race saisie (texte libre) ramenée à une forme comparable : minuscules,
     * sans accents ni ponctuation. Texte vide ou trop long (plus qu'un nom de
     * race) : '' (non précisée).
     */
    public static function normaliserRace(?string $race): string
    {
        $texte = trim((string) $race);
        if ($texte === '') {
            return '';
        }
        if (class_exists(\Normalizer::class)) {
            $texte = (string) \Normalizer::normalize($texte, \Normalizer::FORM_D);
            $texte = (string) preg_replace('/\p{Mn}+/u', '', $texte);
        } else {
            $translit = @iconv('UTF-8', 'ASCII//TRANSLIT//IGNORE', $texte);
            $texte = $translit === false ? $texte : $translit;
        }
        $texte = str_replace(['œ', 'Œ', 'æ', 'Æ'], ['oe', 'oe', 'ae', 'ae'], $texte);
        $texte = mb_strtolower($texte, 'UTF-8');
        $texte = (string) preg_replace('/[^\p{L}\p{N}]+/u', ' ', $texte);
        $texte = trim((string) preg_replace('/\s+/', ' ', $texte));
        return mb_strlen($texte) > 60 ? '' : $texte;
    }

    /** Classe d'une race normalisée, quand elle est trop rare pour être gardée. */
    public static function classeRace(string $raceNormalisee): string
    {
        if ($raceNormalisee === '' || in_array($raceNormalisee, ['inconnue', 'inconnu', 'nc', 'non precisee', 'unknown'], true)) {
            return self::RACE_NON_PRECISEE;
        }
        if (preg_match('/\b(crois\w*|cross\w*|mix\w*|x|batard|corniaud|europeen|european|gouttiere|domestique|domestic|commun\w*)\b/u', $raceNormalisee)) {
            return self::RACE_CROISEE;
        }
        return self::RACE_AUTRE;
    }

    /** Sexe et statut reproducteur depuis l'énumération Sex (0 mâle entier… 3 femelle stérilisée). */
    public static function sexe(int $sexId): array
    {
        return match ($sexId) {
            0 => ['M', false],
            1 => ['M', true],
            2 => ['F', false],
            3 => ['F', true],
            default => ['inconnu', null],
        };
    }

    /**
     * Identifiants des référentiels d'une consultation : général puis maladies
     * (liste séparée par des virgules, ou tableau JSON).
     *
     * @return list<string>
     */
    public static function idsReferentiels(?string $generale, ?string $maladies): array
    {
        $ids = [];
        if ($generale !== null && trim($generale) !== '') {
            $ids[] = trim($generale);
        }
        $texte = trim((string) $maladies);
        if ($texte !== '') {
            $liste = str_starts_with($texte, '[') ? json_decode($texte, true) : explode(',', $texte);
            foreach (is_array($liste) ? $liste : [] as $id) {
                if (is_string($id) && trim($id) !== '') {
                    $ids[] = trim($id);
                }
            }
        }
        return array_values(array_unique($ids));
    }

    /** Nombre strictement positif, sinon null (0 = non saisi dans l'application). */
    public static function positif(mixed $valeur): ?float
    {
        if (!is_numeric($valeur)) {
            return null;
        }
        $nombre = (float) $valeur;
        return $nombre > 0 && is_finite($nombre) ? $nombre : null;
    }

    // --- Jeu de données --------------------------------------------------------------------

    /**
     * Anonymise des dossiers bruts.
     *
     * Dossier : ['workspace' => espace d'origine (jamais publié ; absent : chaque dossier compte
     *  pour un espace distinct), 'animal' => colonnes en clair d'ANIMALS (specieId, sexId, birthdate, race),
     *  'weights' => [['date', 'value']], 'consultations' => [colonnes en clair de CONSULTATIONS
     *  + 'references' => [référentiel résolu], 'rations' => [colonnes de RATIONS + 'foods' => [...]]]].
     * Référentiel résolu : ['shared' => bool, 'uuid', 'version', 'espece', 'stadePhysio', 'maladie'] ;
     * aliment : ['shared' => bool, 'uuid', 'version', 'groupAlim', 'typeAlim', 'quantity', 'refTarget'].
     *
     * @param list<array<string, mixed>> $dossiers
     * @return array{animals: list<array<string, mixed>>, excluded: array<string, int>, generalizedBreeds: int, generalizedYears: int, generalizedNeutered: int}
     */
    public function anonymize(array $dossiers): array
    {
        $exclus = ['sans_consultation_datee' => 0, 'k_anonymat' => 0];
        $animaux = [];
        foreach ($dossiers as $numero => $dossier) {
            $animal = $this->animal($dossier);
            if ($animal === null) {
                $exclus['sans_consultation_datee']++;
                continue;
            }
            // Race exacte d'abord ; regroupée en classe si son groupe est trop petit.
            $animal['breed'] = $animal['_race'] === '' ? self::RACE_NON_PRECISEE : $animal['_race'];
            $animal['_espace'] = isset($dossier['workspace']) ? 'e:' . $dossier['workspace'] : 'd:' . $numero;
            $animaux[] = $animal;
        }

        // k-anonymat sur la combinaison publiée : chaque groupe trop petit est
        // généralisé d'un cran, puis les groupes sont recalculés.
        $generalises = array_fill_keys(self::GENERALISATIONS, 0);
        foreach (self::GENERALISATIONS as $champ) {
            foreach ($this->groupesTropPetits($animaux) as $indices) {
                foreach ($indices as $i) {
                    if ($champ === 'breed') {
                        $animaux[$i]['breed'] = self::classeRace($animaux[$i]['_race']);
                        $animaux[$i]['breedGeneralized'] = true;
                    } elseif ($animaux[$i][$champ] === null) {
                        continue;
                    } else {
                        $animaux[$i][$champ] = null;
                    }
                    $generalises[$champ]++;
                }
            }
        }
        $exclusIndices = [];
        foreach ($this->groupesTropPetits($animaux) as $indices) {
            $exclus['k_anonymat'] += count($indices);
            foreach ($indices as $i) {
                $exclusIndices[$i] = true;
            }
        }

        $sortie = [];
        foreach ($animaux as $i => $a) {
            if (isset($exclusIndices[$i])) {
                continue;
            }
            unset($a['_race'], $a['_espace']);
            $sortie[] = $a;
        }
        // Ordre sans rapport avec la base (identifiants aléatoires).
        usort($sortie, static fn (array $x, array $y): int => strcmp($x['id'], $y['id']));
        return [
            'animals' => $sortie,
            'excluded' => $exclus,
            'generalizedBreeds' => $generalises['breed'],
            'generalizedYears' => $generalises['firstConsultationYear'],
            'generalizedNeutered' => $generalises['neutered'],
        ];
    }

    /**
     * Quasi-identifiants publiés d'un animal : la clé du k-anonymat ne doit
     * rien laisser de côté de ce qui sort dans le jeu.
     *
     * @param array<string, mixed> $a
     */
    public static function cleGroupe(array $a): string
    {
        return json_encode(
            [$a['species'], $a['breed'], $a['sex'], $a['neutered'], $a['ageClass'], $a['firstConsultationYear']],
            JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR
        );
    }

    /**
     * @param list<array<string, mixed>> $animaux
     * @return list<list<int>> indices des animaux de chaque groupe de moins de k animaux
     */
    private function groupesTropPetits(array $animaux): array
    {
        $groupes = [];
        foreach ($animaux as $i => $a) {
            $groupes[self::cleGroupe($a)][] = $i;
        }
        return array_values(array_filter($groupes, function (array $indices) use ($animaux): bool {
            $espaces = [];
            foreach ($indices as $i) {
                $espaces[$animaux[$i]['_espace']] = true;
            }
            return count($indices) < $this->k || count($espaces) < $this->espacesMin;
        }));
    }

    /**
     * Un animal anonymisé (avant k-anonymat) ; null s'il n'a aucune consultation datée.
     *
     * @param array<string, mixed> $dossier
     * @return array<string, mixed>|null
     */
    private function animal(array $dossier): ?array
    {
        $a = $dossier['animal'];
        $consultations = [];
        foreach ($dossier['consultations'] ?? [] as $c) {
            $date = self::date($c['date'] ?? null);
            if ($date !== null) {
                $consultations[] = [$date, $c];
            }
        }
        if ($consultations === []) {
            return null;
        }
        usort($consultations, static fn (array $x, array $y): int => $x[0] <=> $y[0]);
        $origine = $consultations[0][0];
        $espece = self::espece(isset($a['specieId']) ? (string) $a['specieId'] : null);
        $naissance = self::date(isset($a['birthdate']) ? (string) $a['birthdate'] : null);
        [$sexe, $sterilise] = self::sexe((int) ($a['sexId'] ?? -1));

        $sortieConsultations = [];
        foreach ($consultations as [$date, $c]) {
            // Ni année ni âge par consultation : avec les délais, ils redonneraient
            // les dates de visite et de naissance (voir l'en-tête de la classe).
            $sortieConsultations[] = [
                'id' => ($this->nouvelId)(),
                'day' => self::semaine(self::joursDepuis($origine, $date)),
                'type' => self::valeurFermee($c['typeConsultation'] ?? null, self::TYPES_CONSULTATION),
                'weightKg' => self::poids($c['weight'] ?? null),
                'idealWeightKg' => self::poids($c['idealWeight'] ?? null),
                'bodyConditionScore' => self::positif($c['BCS'] ?? null) === null ? null : (int) $c['BCS'],
                'muscleConditionScore' => self::positif($c['MCS'] ?? null) === null ? null : (int) $c['MCS'],
                'bodyFatPercent' => self::positif($c['bodyFat'] ?? null),
                'waterPercent' => self::positif($c['water'] ?? null),
                'adjustmentCoefficient' => self::positif($c['coefficientAjustement'] ?? null),
                'kValues' => array_map(
                    static fn (int $n): ?float => isset($c["k{$n}Value"]) && is_numeric($c["k{$n}Value"]) ? (float) $c["k{$n}Value"] : null,
                    [1, 2, 3, 4, 5]
                ),
                'physiology' => [
                    'litterSize' => (int) ($c['nLittle'] ?? 0),
                    'adultWeightKg' => self::poids($c['pAdult'] ?? null),
                    'gestationCoefficient' => (int) ($c['coefGes'] ?? 0),
                    'lactationCoefficient' => (int) ($c['coefLact'] ?? 0),
                ],
                'references' => array_map(self::referentiel(...), $c['references'] ?? []),
                'rations' => array_map(fn (array $r): array => $this->ration($r), $c['rations'] ?? []),
            ];
        }

        $pesees = [];
        foreach ($dossier['weights'] ?? [] as $p) {
            $date = self::date($p['date'] ?? null);
            $valeur = self::poids($p['value'] ?? null);
            if ($date !== null && $valeur !== null) {
                $pesees[] = ['day' => self::semaine(self::joursDepuis($origine, $date)), 'weightKg' => $valeur];
            }
        }
        usort($pesees, static fn (array $x, array $y): int => $x['day'] <=> $y['day']);

        return [
            'id' => ($this->nouvelId)(),
            'species' => $espece,
            'breed' => null,
            'breedGeneralized' => false,
            'sex' => $sexe,
            'neutered' => $sterilise,
            'firstConsultationYear' => (int) $origine->format('Y'),
            // Classe d'âge à la première consultation, seule donnée d'âge publiée.
            'ageClass' => self::classeAge(self::ageEnMois($naissance, $origine)),
            'weights' => $pesees,
            'consultations' => $sortieConsultations,
            '_race' => self::normaliserRace(isset($a['race']) ? (string) $a['race'] : null),
        ];
    }

    /**
     * Référentiel : fiche de la base partagée par son identifiant de catalogue ;
     * fiche personnelle par un libellé générique (espèce, stade physiologique,
     * maladie oui/non), sans son nom ni sa description, textes libres qui
     * peuvent nommer le cabinet.
     *
     * @param array<string, mixed> $r
     * @return array<string, mixed>
     */
    public static function referentiel(array $r): array
    {
        if ($r['shared'] ?? false) {
            return ['catalogId' => (string) $r['uuid'], 'version' => (int) ($r['version'] ?? 1)];
        }
        return [
            'personal' => true,
            'species' => self::espece(isset($r['espece']) ? (string) $r['espece'] : null),
            'physiologicalStage' => self::valeurFermee($r['stadePhysio'] ?? null, self::STADES_PHYSIO),
            'disease' => (bool) ($r['maladie'] ?? false),
        ];
    }

    /**
     * Ration : aliments et quantités ; nom, nom libre et description (textes
     * libres) supprimés.
     *
     * @param array<string, mixed> $r
     * @return array<string, mixed>
     */
    private function ration(array $r): array
    {
        return [
            'id' => ($this->nouvelId)(),
            'current' => (bool) ($r['actual'] ?? false),
            'recipe' => (bool) ($r['recette'] ?? false),
            'evolutionStep' => (bool) ($r['etapeEvolutive'] ?? false),
            'coefficient' => isset($r['coef']) && is_numeric($r['coef']) ? (float) $r['coef'] : null,
            'targetWeightKg' => self::poids($r['poids'] ?? null),
            'foods' => array_map(self::aliment(...), $r['foods'] ?? []),
        ];
    }

    /**
     * Aliment d'une ration : aliment de la base partagée par son identifiant de
     * catalogue ; aliment personnel par son groupe et son type seulement.
     *
     * @param array<string, mixed> $f
     * @return array<string, mixed>
     */
    public static function aliment(array $f): array
    {
        $quantite = isset($f['quantity']) && is_numeric($f['quantity']) ? (float) $f['quantity'] : null;
        if ($f['shared'] ?? false) {
            return ['catalogFoodId' => (string) $f['uuid'], 'version' => (int) ($f['version'] ?? 1), 'quantity' => $quantite, 'target' => (int) ($f['refTarget'] ?? 0)];
        }
        return [
            'personalFood' => true,
            'foodGroup' => isset($f['groupAlim']) ? (int) $f['groupAlim'] : null,
            'foodType' => isset($f['typeAlim']) ? (int) $f['typeAlim'] : null,
            'quantity' => $quantite,
            'target' => (int) ($f['refTarget'] ?? 0),
        ];
    }
}
