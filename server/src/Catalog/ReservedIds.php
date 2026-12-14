<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Db\Database;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;

/**
 * Identifiants réservés à la base partagée (table catalog_reserved_ids,
 * migration 0004).
 *
 * Les identifiants du catalogue sont publics (ils sont livrés avec
 * l'application) : sans réservation, n'importe quel compte pourrait créer par
 * la synchronisation une fiche personnelle sous l'identifiant d'une fiche que
 * le prochain import publiera. La synchronisation refuse donc de créer une
 * fiche personnelle sous un identifiant réservé (id_unavailable).
 *
 * Seules les fiches « racines » sont réservées : tables du catalogue dont la
 * clé est globale (ni portée, ni colonne d'un lien d'appartenance). Une ligne
 * enfant (valeur nutritionnelle…) a pour clé l'identifiant de sa fiche : sa
 * fiche réservée suffit à la protéger.
 */
final class ReservedIds
{
    private const LOT = 1000;

    public function __construct(private readonly Database $db)
    {
    }

    /** Table dont les identifiants se réservent (clé globale à une colonne, hors lien d'appartenance). */
    public static function isReservable(string $table): bool
    {
        if (!DataSchema::isCatalog($table) || !isset(RoomTables::TABLES[$table])) {
            return false;
        }
        $meta = RoomTables::TABLES[$table];
        if (in_array(DataSchema::CATALOG_SCOPE_COLUMN, $meta['serverPrimaryKey'], true) || count($meta['syncKey']) !== 1) {
            return false;
        }
        foreach ($meta['foreignKeys'] as $fk) {
            if ($fk['ownership'] && array_intersect($fk['columns'], $meta['syncKey']) !== []) {
                return false;
            }
        }
        return true;
    }

    /** @return list<string> */
    public static function reservableTables(): array
    {
        return array_values(array_filter(DataSchema::CATALOG_TABLES, self::isReservable(...)));
    }

    /**
     * Identifiant réservable d'une ligne Room validée (null si la table ne se réserve pas).
     *
     * @param array<string, mixed> $room
     */
    public static function rowId(string $table, array $room): ?string
    {
        if (!self::isReservable($table)) {
            return null;
        }
        $valeur = $room[RoomTables::TABLES[$table]['syncKey'][0]] ?? null;
        return $valeur === null ? null : (string) $valeur;
    }

    public function isReserved(string $table, string $rowId): bool
    {
        return $this->db->fetchValue(
            'SELECT 1 FROM catalog_reserved_ids WHERE table_name = ? AND row_id = ?',
            [$table, $rowId]
        ) !== null;
    }

    /**
     * Réserve des identifiants (déjà réservés : ignorés).
     *
     * @param list<array{0: string, 1: string}> $identifiants [table, identifiant]
     * @return int nombre de nouvelles réservations
     */
    public function reserve(array $identifiants, string $maintenant): int
    {
        $nouvelles = 0;
        foreach (array_chunk($identifiants, self::LOT) as $lot) {
            $params = [];
            foreach ($lot as [$table, $id]) {
                array_push($params, $table, $id, $maintenant);
            }
            $nouvelles += $this->db->execute(
                'INSERT IGNORE INTO catalog_reserved_ids (table_name, row_id, reserved_at) VALUES '
                . implode(', ', array_fill(0, count($lot), '(?, ?, ?)')),
                $params
            );
        }
        return $nouvelles;
    }
}
