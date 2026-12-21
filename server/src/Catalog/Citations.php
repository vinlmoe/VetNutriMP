<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Db\Database;
use VetNutri\Schema\DataSchema;

/**
 * Lignes qui citent une fiche versionnée (règle des versions appliquée aux
 * fiches personnelles : une fiche déjà citée ne se modifie plus en place).
 *
 * Citations prises en compte (lignes vivantes ; pour une fiche personnelle,
 * celles de son espace et celles des espaces qui l'ont citée pendant qu'elle
 * leur était visible, voir count()) :
 *  - FOOD : lignes de ration (ALIMENTS.refAlimUnif), aliments de recette
 *    (ALIMENTS_RECETTES.refAlimUnif) ;
 *  - REFERENCE_EV : consultations (referenceGeneraleId, et
 *    referencesMaladiesJson : identifiants séparés par des virgules dans
 *    l'application, tableau JSON accepté aussi) ;
 *  - EQUATIONS : équations d'un référentiel (REFERENCE_EV_EQUATIONS.equationId) ;
 *  - BIBLIO_REFS : ALIMENT_BIBLIO_REFS.biblioRefUuid, EQUATIONS.bibRef,
 *    REFERENCE_EV_NUTRIENTS.biblioRefId ;
 *  - CUSTOM_NUTRIENTS : valeurs nutritionnelles (NUTRIENT_VALUES.nutrientLabel)
 *    de la même portée seulement (l'étiquette n'est unique que dans sa portée).
 */
final class Citations
{
    /**
     * Table citée => [table qui cite => colonnes (mode « eq » : égalité ; « list » : liste d'identifiants)].
     */
    public const CITING = [
        'FOOD' => ['ALIMENTS' => ['refAlimUnif' => 'eq'], 'ALIMENTS_RECETTES' => ['refAlimUnif' => 'eq']],
        'REFERENCE_EV' => ['CONSULTATIONS' => ['referenceGeneraleId' => 'eq', 'referencesMaladiesJson' => 'list']],
        'EQUATIONS' => ['REFERENCE_EV_EQUATIONS' => ['equationId' => 'eq']],
        'BIBLIO_REFS' => [
            'ALIMENT_BIBLIO_REFS' => ['biblioRefUuid' => 'eq'],
            'EQUATIONS' => ['bibRef' => 'eq'],
            'REFERENCE_EV_NUTRIENTS' => ['biblioRefId' => 'eq'],
        ],
        'CUSTOM_NUTRIENTS' => ['NUTRIENT_VALUES' => ['nutrientLabel' => 'eq']],
    ];

    /** Citations limitées à la portée de la fiche (clé à portée). */
    private const PAR_PORTEE = ['CUSTOM_NUTRIENTS'];

    public function __construct(private readonly Database $db)
    {
    }

    /**
     * Nombre de lignes vivantes qui citent la fiche ($portee : portée de la
     * fiche, utile aux clés à portée). Fiche personnelle ($portee ≠ '') : les
     * lignes de son espace, et celles d'un autre espace seulement s'il l'a
     * citée pendant qu'elle lui était visible (catalog_share_grants). Une
     * colonne non vérifiée (CONSULTATIONS.referenceGeneraleId) ne suffit donc
     * pas à un inconnu pour figer la fiche de quelqu'un d'autre.
     *
     * $seuil : le comptage s'arrête dès que le total le dépasse (le résultat
     * est alors un minimum) ; les colonnes indexées sont comptées d'abord.
     */
    public function count(string $table, string $id, string $portee, ?int $seuil = null): int
    {
        if ($portee === '' || in_array($table, self::PAR_PORTEE, true)) {
            return $this->compter($table, $id, $portee, null, null, $seuil);
        }
        // Deux requêtes indexables au lieu d'un OR sur un EXISTS corrélé (qui balayait toutes
        // les consultations du site) : l'espace de la fiche d'abord (préfixe de l'index de
        // synchronisation), puis les autres espaces seulement si la fiche leur a été partagée.
        $total = $this->compter($table, $id, $portee, '%s = ?', [$portee], $seuil);
        if ($seuil !== null && $total > $seuil) {
            return $total;
        }
        $partagee = $this->db->fetchValue(
            'SELECT 1 FROM `catalog_share_grants` WHERE `table_name` = ? AND `row_id` = ? AND `workspace_id` <> ? LIMIT 1',
            [$table, $id, $portee]
        ) !== null;
        if (!$partagee) {
            return $total;
        }
        return $total + $this->compter(
            $table,
            $id,
            $portee,
            '%s <> ? AND %s IN (SELECT g.`workspace_id` FROM `catalog_share_grants` g WHERE g.`table_name` = ? AND g.`row_id` = ?)',
            [$portee, $table, $id],
            $seuil === null ? null : $seuil - $total
        );
    }

    /**
     * Nombre de lignes vivantes DE L'ESPACE $espace (ration, recette,
     * consultation, fiche personnelle) qui citent la fiche : une fiche de
     * groupe retirée reste lisible par l'espace tant qu'il la cite.
     */
    public function countIn(string $table, string $id, string $espace): int
    {
        return in_array($table, self::PAR_PORTEE, true) ? 0 : $this->compter($table, $id, '', '%s = ?', [$espace], null);
    }

    /**
     * Nombre de lignes vivantes des AUTRES espaces que $espace (propriétaire
     * de la fiche) qui la citent et l'ont citée pendant qu'elle leur était
     * visible (catalog_share_grants) : une fiche de groupe citée par un membre
     * ne se supprime plus.
     */
    public function countOutside(string $table, string $id, string $espace): int
    {
        return in_array($table, self::PAR_PORTEE, true)
            ? 0
            : $this->compter($table, $id, '', '%s <> ? AND ' . self::ACCES, [$espace, $table, $id], 0);
    }

    /**
     * Fiche de la base PARTAGÉE : nombre de lignes vivantes des espaces
     * (rations, consultations, fiches personnelles) qui la citent, les lignes
     * de la base partagée exclues ; s'arrête dès qu'il dépasse $seuil.
     * Nutriment personnalisé : valeurs des espaces qui n'ont pas leur propre
     * nutriment de même étiquette.
     */
    public function countFromWorkspaces(string $table, string $id, int $seuil = 0): int
    {
        if (in_array($table, self::PAR_PORTEE, true)) {
            return $this->compter($table, $id, null, "%s <> '' AND NOT EXISTS (SELECT 1 FROM `CUSTOM_NUTRIENTS` c WHERE c.`label` = ? AND c.`workspace_scope` = `NUTRIENT_VALUES`.`workspace_scope`)", [$id], $seuil);
        }
        return $this->compter($table, $id, '', "%s <> ''", [], $seuil);
    }

    /** Fiches qu'une ligne peut citer (référentiels d'une consultation, liste d'identifiants…). */
    public const MAX_PAR_LIGNE = 200;

    /** Accès noté de l'espace de la ligne qui cite (%s : sa colonne de portée). */
    private const ACCES = 'EXISTS (SELECT 1 FROM `catalog_share_grants` g WHERE g.`workspace_id` = %s AND g.`table_name` = ? AND g.`row_id` = ?)';

    /**
     * @param string|null $portee portée de la fiche pour une clé à portée (null : aucun filtre)
     * @param string|null $filtre condition sur la portée de la ligne qui cite (%s : sa colonne)
     * @param list<mixed> $paramsFiltre
     */
    private function compter(string $table, string $id, ?string $portee, ?string $filtre, ?array $paramsFiltre, ?int $seuil): int
    {
        // Deux passes : égalités (colonnes indexées) puis listes (balayage),
        // la seconde évitée si la première suffit déjà à dépasser le seuil.
        $passes = [[], []];
        foreach (self::CITING[$table] ?? [] as $citante => $colonnes) {
            $egalites = [];
            $paramsEgalites = [];
            $listes = [];
            $paramsListes = [];
            foreach ($colonnes as $colonne => $mode) {
                $q = '`' . $colonne . '`';
                if ($mode === 'eq') {
                    $egalites[] = $q . ' = ?';
                    $paramsEgalites[] = $id;
                } else {
                    $listes[] = '(FIND_IN_SET(?, ' . $q . ') > 0 OR ' . $q . ' LIKE ?)';
                    $paramsListes[] = $id;
                    $paramsListes[] = '%"' . addcslashes($id, '%_\\') . '"%';
                }
            }
            $portees = '';
            $paramsPortee = [];
            if ($filtre !== null) {
                $colonnePortee = '`' . $citante . '`.`' . DataSchema::scopeColumn($citante) . '`';
                $portees = ' AND ' . str_replace('%s', $colonnePortee, $filtre);
                $paramsPortee = $paramsFiltre ?? [];
            } elseif ($portee !== null && in_array($table, self::PAR_PORTEE, true)) {
                $portees = ' AND `workspace_scope` = ?';
                $paramsPortee = [$portee];
            }
            if ($egalites !== []) {
                $passes[0][] = [
                    'SELECT COUNT(*) FROM `' . $citante . '` WHERE `deleted` = 0 AND (' . implode(' OR ', $egalites) . ')' . $portees,
                    [...$paramsEgalites, ...$paramsPortee],
                ];
            }
            if ($listes !== []) {
                // Lignes déjà comptées par une égalité exclues (COALESCE : colonne NULL).
                $deja = array_map(static fn (string $c): string => 'NOT COALESCE(' . $c . ', 0)', $egalites);
                $passes[1][] = [
                    'SELECT COUNT(*) FROM `' . $citante . '` WHERE `deleted` = 0 AND (' . implode(' OR ', $listes) . ')'
                    . ($deja === [] ? '' : ' AND ' . implode(' AND ', $deja)) . $portees,
                    [...$paramsListes, ...$paramsEgalites, ...$paramsPortee],
                ];
            }
        }
        $total = 0;
        foreach ([...$passes[0], ...$passes[1]] as [$sql, $params]) {
            $total += (int) $this->db->fetchValue($sql, $params);
            if ($seuil !== null && $total > $seuil) {
                break;
            }
        }
        return $total;
    }

    /**
     * Fiches citées par une ligne (table qui cite) : liste de [table citée, identifiant].
     *
     * @param array<string, mixed> $room
     * @return list<array{0: string, 1: string}>
     */
    public static function citedBy(string $citante, array $room): array
    {
        $resultat = [];
        foreach (self::CITING as $citee => $parTable) {
            if (!isset($parTable[$citante])) {
                continue;
            }
            $ids = [];
            foreach ($parTable[$citante] as $colonne => $mode) {
                $valeur = $room[$colonne] ?? null;
                if (!is_string($valeur) || $valeur === '') {
                    continue;
                }
                if ($mode === 'eq') {
                    $ids[$valeur] = true;
                    continue;
                }
                $liste = json_decode($valeur, true);
                foreach (is_array($liste) ? $liste : explode(',', $valeur) as $id) {
                    if (is_string($id) && $id !== '') {
                        $ids[$id] = true;
                    }
                }
            }
            foreach (array_keys($ids) as $id) {
                $resultat[] = [$citee, (string) $id];
            }
        }
        return $resultat;
    }
}
