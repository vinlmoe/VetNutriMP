<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Db\Database;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Dates;
use VetNutri\Support\Clock;
use VetNutri\Sync\RowCodec;

/**
 * Visibilité des fiches personnelles d'un espace pour les AUTRES espaces,
 * à travers les groupes de partage (étude, « Partage de bases personnelles »).
 *
 * Une fiche (table versionnée) d'un espace propriétaire O est lisible par un
 * espace V ≠ O :
 *  - « shared » : partagée par O (fiche par fiche, ou toute sa base) avec un
 *    groupe dont O et V sont tous deux membres acceptés ;
 *  - « reference » : fiche de O citée par une fiche « shared » ou
 *    « withdrawn » de O (bibliographie d'un aliment, équation d'un
 *    référentiel…), nécessaire pour la lire ; seules les fiches du même
 *    propriétaire sont ajoutées ainsi ;
 *  - « withdrawn » : plus partagée (partage arrêté, départ du groupe), mais
 *    citée par une ligne vivante de V qui l'a citée pendant qu'elle lui était
 *    visible (catalog_share_grants) : les rations déjà faites restent
 *    analysables. L'accès noté disparaît dès que plus aucune ligne de V ne
 *    cite la fiche (releaseGrants à l'écriture, ou à la lecture suivante).
 * Les fiches partagées (workspace_id NULL) et celles de V ne passent pas ici.
 * Seules FOOD, REFERENCE_EV, EQUATIONS et BIBLIO_REFS sont citables ; un
 * nutriment personnalisé (clé = étiquette, propre à chaque base) se lit
 * seulement (« shared »).
 *
 * Ce service ne fait que des lectures, sauf grantCitations() et
 * releaseGrants() (dans la transaction de l'écriture qui cite) et la
 * suppression d'un accès noté qui ne couvre plus aucune citation.
 */
final class GroupVisibility
{
    public const ACCESS_SHARED = 'shared';
    public const ACCESS_REFERENCE = 'reference';
    public const ACCESS_WITHDRAWN = 'withdrawn';

    /** Tables dont une fiche peut être citée par une ligne d'un autre espace (clé : uuid). */
    public const CITABLE_TABLES = ['FOOD', 'REFERENCE_EV', 'EQUATIONS', 'BIBLIO_REFS'];

    public function __construct(
        private readonly Database $db,
        private readonly Citations $citations,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Fiches d'autres espaces lisibles par l'espace $espace, par clé
     * « table\0identifiant ».
     *
     * @return array<string, array{table: string, id: string, owner: string, access: string, groups: list<string>}>
     */
    public function readableFiches(string $espace): array
    {
        $fiches = [];
        $partages = $this->partagesVisibles($espace);

        // Bases entières : toutes les fiches vivantes du propriétaire.
        $basesEntieres = [];
        foreach ($partages as $p) {
            if ($p['table_name'] === '') {
                $basesEntieres[(string) $p['owner_workspace_id']][] = (string) $p['group_id'];
            }
        }
        foreach ($basesEntieres as $proprietaire => $groupes) {
            foreach (DataSchema::VERSIONED_TABLES as $table) {
                $colonne = self::q(Fiches::idColumn($table));
                foreach ($this->db->fetchAll(
                    'SELECT ' . $colonne . ' AS id FROM ' . self::q($table) . ' WHERE `workspace_id` = ? AND `deleted` = 0',
                    [$proprietaire]
                ) as $l) {
                    self::ajouter($fiches, $table, (string) $l['id'], $proprietaire, self::ACCESS_SHARED, $groupes);
                }
            }
        }

        // Fiches partagées une par une (vivantes, toujours au propriétaire).
        $isolees = [];
        foreach ($partages as $p) {
            if ($p['table_name'] === '') {
                continue;
            }
            $table = (string) $p['table_name'];
            $id = (string) $p['row_id'];
            $proprietaire = (string) $p['owner_workspace_id'];
            if (!Fiches::isVersioned($table) || !$this->ficheVivanteDe($table, $id, $proprietaire)) {
                continue;
            }
            $cle = $table . "\0" . $id;
            $dejaVue = isset($fiches[$cle]);
            self::ajouter($fiches, $table, $id, $proprietaire, self::ACCESS_SHARED, [(string) $p['group_id']]);
            if (!$dejaVue) {
                $isolees[$cle] = [$table, $id, $proprietaire];
            }
        }
        $this->ajouterReferences($fiches, $isolees);

        // Fiches retirées encore citées par l'espace.
        $retirees = [];
        foreach ($this->db->fetchAll(
            'SELECT table_name, row_id, owner_workspace_id FROM catalog_share_grants WHERE workspace_id = ? ORDER BY table_name, row_id',
            [$espace]
        ) as $g) {
            $table = (string) $g['table_name'];
            $id = (string) $g['row_id'];
            $proprietaire = (string) $g['owner_workspace_id'];
            if (isset($fiches[$table . "\0" . $id]) || !$this->ficheVivanteDe($table, $id, $proprietaire)) {
                continue;
            }
            if ($this->citations->countIn($table, $id, $espace) === 0) {
                // Plus citée : plus lisible, et l'accès noté s'éteint (une nouvelle
                // citation par une colonne non vérifiée ne le ranime pas).
                $this->revoquer($espace, $table, $id);
                continue;
            }
            self::ajouter($fiches, $table, $id, $proprietaire, self::ACCESS_WITHDRAWN, []);
            $retirees[$table . "\0" . $id] = [$table, $id, $proprietaire];
        }
        $this->ajouterReferences($fiches, $retirees);

        ksort($fiches);
        return $fiches;
    }

    /**
     * Vrai si l'espace $espace peut citer la fiche $table/$id d'un autre
     * espace (synchronisation, nouvelle version, duplication) : elle lui est
     * lisible (partagée, référence ou retirée encore citée). Faux pour une
     * fiche partagée, de l'espace lui-même ou inexistante : l'appelant les
     * a déjà traitées.
     *
     * La ligne principale de la fiche est lue avec un verrou partagé (dans la
     * transaction de l'appelant) : le propriétaire ne peut ni la supprimer ni
     * la modifier en place tant que la citation n'est pas validée, et une
     * suppression en cours est vue validée avant d'accepter la citation.
     */
    public function isCitable(string $espace, string $table, string $id): bool
    {
        if (!in_array($table, self::CITABLE_TABLES, true)) {
            return false;
        }
        $proprietaire = $this->proprietaire($table, $id, true);
        if ($proprietaire === null || $proprietaire === $espace) {
            return false;
        }
        if ($this->partageeDirectement($espace, $table, $id, $proprietaire)) {
            return true;
        }
        if ($this->accordee($espace, $table, $id)) {
            if ($this->citations->countIn($table, $id, $espace) > 0) {
                return true;
            }
            $this->revoquer($espace, $table, $id);
        }
        // Référence d'une fiche lisible (cas rare : calcul complet).
        return ($this->readableFiches($espace)[$table . "\0" . $id] ?? null) !== null;
    }

    /**
     * Note les fiches d'autres espaces citées par une ligne que l'espace vient
     * d'écrire, si elles lui sont visibles (catalog_share_grants) : elles
     * resteront lisibles à travers cette citation après un retrait. À appeler
     * dans la transaction de l'écriture.
     *
     * @param array<string, mixed> $room ligne Room écrite
     */
    public function grantCitations(string $espace, string $table, array $room): void
    {
        foreach (Citations::citedBy($table, $room) as [$citee, $id]) {
            if (!in_array($citee, self::CITABLE_TABLES, true)) {
                continue;
            }
            $proprietaire = $this->proprietaire($citee, $id);
            if ($proprietaire === null || $proprietaire === $espace || $this->accordee($espace, $citee, $id)) {
                continue;
            }
            if ($this->partageeDirectement($espace, $citee, $id, $proprietaire)
                || isset($this->readableFiches($espace)[$citee . "\0" . $id])) {
                $this->db->execute(
                    'INSERT IGNORE INTO catalog_share_grants (workspace_id, table_name, row_id, owner_workspace_id, created_at) VALUES (?, ?, ?, ?, ?)',
                    [$espace, $citee, $id, $proprietaire, Dates::toDb($this->clock->now())]
                );
            }
        }
    }

    /**
     * Fiches d'autres espaces dont l'espace vient de retirer ou de modifier
     * une citation (ligne supprimée, cascade comprise, ou mise à jour) :
     * l'accès noté (catalog_share_grants) disparaît pour celles que plus
     * aucune ligne vivante de l'espace ne cite. Un accès ne couvre ainsi que
     * des citations continues depuis le temps où la fiche était visible. À
     * appeler à la fin de l'écriture, dans sa transaction.
     *
     * @param list<array{0: string, 1: string}> $fiches [table, identifiant]
     */
    public function releaseGrants(string $espace, array $fiches): void
    {
        $vues = [];
        foreach ($fiches as [$table, $id]) {
            $cle = $table . "\0" . $id;
            if (isset($vues[$cle]) || !in_array($table, self::CITABLE_TABLES, true)) {
                continue;
            }
            $vues[$cle] = true;
            if ($this->accordee($espace, $table, $id) && $this->citations->countIn($table, $id, $espace) === 0) {
                $this->revoquer($espace, $table, $id);
            }
        }
    }

    private function revoquer(string $espace, string $table, string $id): void
    {
        $this->db->execute(
            'DELETE FROM catalog_share_grants WHERE workspace_id = ? AND table_name = ? AND row_id = ?',
            [$espace, $table, $id]
        );
    }

    /**
     * Partages applicables à l'espace : propriétaire et espace membres
     * acceptés du même groupe, propriétaire différent de l'espace.
     *
     * @return list<array<string, mixed>>
     */
    private function partagesVisibles(string $espace): array
    {
        return $this->db->fetchAll(
            "SELECT s.owner_workspace_id, s.group_id, s.table_name, s.row_id
             FROM catalog_shares s
             JOIN catalog_group_members mo ON mo.group_id = s.group_id AND mo.workspace_id = s.owner_workspace_id AND mo.status = 'accepted'
             JOIN catalog_group_members mv ON mv.group_id = s.group_id AND mv.workspace_id = ? AND mv.status = 'accepted'
             WHERE s.owner_workspace_id <> ?
             ORDER BY s.owner_workspace_id, s.table_name, s.row_id, s.group_id",
            [$espace, $espace]
        );
    }

    private function partageeDirectement(string $espace, string $table, string $id, string $proprietaire): bool
    {
        if (!$this->ficheVivanteDe($table, $id, $proprietaire)) {
            return false;
        }
        return $this->db->fetchValue(
            "SELECT 1 FROM catalog_shares s
             JOIN catalog_group_members mo ON mo.group_id = s.group_id AND mo.workspace_id = s.owner_workspace_id AND mo.status = 'accepted'
             JOIN catalog_group_members mv ON mv.group_id = s.group_id AND mv.workspace_id = ? AND mv.status = 'accepted'
             WHERE s.owner_workspace_id = ? AND ((s.table_name = '' AND s.row_id = '') OR (s.table_name = ? AND s.row_id = ?))
             LIMIT 1",
            [$espace, $proprietaire, $table, $id]
        ) !== null;
    }

    private function accordee(string $espace, string $table, string $id): bool
    {
        return $this->db->fetchValue(
            'SELECT 1 FROM catalog_share_grants WHERE workspace_id = ? AND table_name = ? AND row_id = ?',
            [$espace, $table, $id]
        ) !== null;
    }

    /** Espace propriétaire d'une fiche citable (null : absente ou partagée). */
    private function proprietaire(string $table, string $id, bool $verrou = false): ?string
    {
        $valeur = $this->db->fetchValue(
            'SELECT `workspace_id` FROM ' . self::q($table) . ' WHERE ' . self::q(Fiches::idColumn($table)) . ' = ?' . ($verrou ? ' LOCK IN SHARE MODE' : ''),
            [$id]
        );
        return $valeur === null ? null : (string) $valeur;
    }

    private function ficheVivanteDe(string $table, string $id, string $proprietaire): bool
    {
        return $this->db->fetchValue(
            'SELECT 1 FROM ' . self::q($table) . ' WHERE ' . self::q(Fiches::idColumn($table)) . ' = ? AND `workspace_scope` = ? AND `deleted` = 0',
            [$id, $proprietaire]
        ) !== null;
    }

    /**
     * Ajoute (« reference »), de proche en proche, les fiches du même
     * propriétaire citées par les fiches données (clés étrangères Room qui ne
     * sont pas un lien d'appartenance, dans la ligne principale et ses lignes
     * enfants vivantes).
     *
     * @param array<string, array<string, mixed>> $fiches
     * @param array<string, array{0: string, 1: string, 2: string}> $depart
     */
    private function ajouterReferences(array &$fiches, array $depart): void
    {
        $aTraiter = array_values($depart);
        while ($aTraiter !== []) {
            [$table, $id, $proprietaire] = array_pop($aTraiter);
            foreach ([$table, ...Fiches::childTables($table)] as $t) {
                $lien = $t === $table ? [Fiches::idColumn($table)] : self::lien($t, $table);
                foreach (RowCodec::meta($t)['foreignKeys'] as $fk) {
                    if ($fk['ownership'] || count($fk['columns']) !== 1 || !in_array($fk['table'], self::CITABLE_TABLES, true)) {
                        continue;
                    }
                    $colonne = self::q($fk['columns'][0]);
                    $cites = $this->db->fetchAll(
                        'SELECT DISTINCT ' . $colonne . ' AS id FROM ' . self::q($t) . ' WHERE ' . self::q($lien[0]) . ' = ?'
                        . ' AND `workspace_scope` = ? AND `deleted` = 0 AND ' . $colonne . ' IS NOT NULL',
                        [$id, $proprietaire]
                    );
                    foreach ($cites as $c) {
                        $cite = (string) $c['id'];
                        $cle = $fk['table'] . "\0" . $cite;
                        if (isset($fiches[$cle]) || !$this->ficheVivanteDe($fk['table'], $cite, $proprietaire)) {
                            continue;
                        }
                        self::ajouter($fiches, $fk['table'], $cite, $proprietaire, self::ACCESS_REFERENCE, []);
                        $aTraiter[] = [$fk['table'], $cite, $proprietaire];
                    }
                }
            }
        }
    }

    /**
     * @param array<string, array<string, mixed>> $fiches
     * @param list<string> $groupes
     */
    private static function ajouter(array &$fiches, string $table, string $id, string $proprietaire, string $acces, array $groupes): void
    {
        $cle = $table . "\0" . $id;
        if (!isset($fiches[$cle])) {
            $fiches[$cle] = ['table' => $table, 'id' => $id, 'owner' => $proprietaire, 'access' => $acces, 'groups' => []];
        }
        foreach ($groupes as $g) {
            if (!in_array($g, $fiches[$cle]['groups'], true)) {
                $fiches[$cle]['groups'][] = $g;
            }
        }
        sort($fiches[$cle]['groups']);
    }

    /** @return list<string> colonnes du lien d'appartenance de $enfant vers $parent */
    private static function lien(string $enfant, string $parent): array
    {
        foreach (RoomTables::TABLES[$enfant]['foreignKeys'] as $fk) {
            if ($fk['ownership'] && $fk['table'] === $parent) {
                return $fk['columns'];
            }
        }
        return [];
    }

    private static function q(string $nom): string
    {
        return '`' . str_replace('`', '``', $nom) . '`';
    }
}
