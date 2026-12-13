<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Db\Database;
use VetNutri\Schema\DataSchema;

/**
 * Lignes qui citent une fiche versionnée (règle des versions appliquée aux
 * fiches personnelles : une fiche déjà citée ne se modifie plus en place).
 *
 * Citations prises en compte (lignes vivantes, tous espaces et base partagée) :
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
     * fiche, utile aux clés à portée).
     */
    public function count(string $table, string $id, string $portee): int
    {
        return $this->compter($table, $id, $portee, null, false);
    }

    /**
     * Nombre de lignes vivantes DE L'ESPACE $espace (ration, recette,
     * consultation, fiche personnelle) qui citent la fiche : une fiche de
     * groupe retirée reste lisible par l'espace tant qu'il la cite.
     */
    public function countIn(string $table, string $id, string $espace): int
    {
        return in_array($table, self::PAR_PORTEE, true) ? 0 : $this->compter($table, $id, '', $espace, false);
    }

    /**
     * Nombre de lignes vivantes des AUTRES espaces que $espace qui citent la
     * fiche (fiche de groupe citée par un membre : elle ne se supprime plus).
     */
    public function countOutside(string $table, string $id, string $espace): int
    {
        return in_array($table, self::PAR_PORTEE, true) ? 0 : $this->compter($table, $id, '', $espace, true);
    }

    private function compter(string $table, string $id, string $portee, ?string $espaceCitant, bool $exclure): int
    {
        $total = 0;
        foreach (self::CITING[$table] ?? [] as $citante => $colonnes) {
            $conditions = [];
            $params = [];
            foreach ($colonnes as $colonne => $mode) {
                $q = '`' . $colonne . '`';
                if ($mode === 'eq') {
                    $conditions[] = $q . ' = ?';
                    $params[] = $id;
                } else {
                    $conditions[] = '(FIND_IN_SET(?, ' . $q . ') > 0 OR ' . $q . ' LIKE ?)';
                    $params[] = $id;
                    $params[] = '%"' . addcslashes($id, '%_\\') . '"%';
                }
            }
            $sql = 'SELECT COUNT(*) FROM `' . $citante . '` WHERE `deleted` = 0 AND (' . implode(' OR ', $conditions) . ')';
            if ($espaceCitant !== null) {
                // Portée de la ligne qui cite (workspace_id ou workspace_scope, jamais nulle).
                $sql .= ' AND `' . DataSchema::scopeColumn($citante) . '` ' . ($exclure ? '<> ?' : '= ?');
                $params[] = $espaceCitant;
            } elseif (in_array($table, self::PAR_PORTEE, true)) {
                $sql .= ' AND `workspace_scope` = ?';
                $params[] = $portee;
            }
            $total += (int) $this->db->fetchValue($sql, $params);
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
