<?php

declare(strict_types=1);

namespace VetNutri\Sync;

use VetNutri\Db\Database;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;

/**
 * Vide le contenu d'une ligne supprimée d'un espace.
 *
 * La suppression est logique (marque `deleted`, gardée pour que les autres
 * appareils l'apprennent). Sans ce nettoyage, le nom du propriétaire, les
 * comptes rendus ou les prescriptions d'une fiche supprimée — par exemple à
 * la demande d'effacement d'un client — resteraient en base sans limite de
 * durée, relus par tout membre de l'espace.
 *
 * Seules restent la clé, les colonnes de lien (identifiants opaques) et les
 * valeurs non nulles sans texte libre : colonnes nullables mises à NULL,
 * textes obligatoires mis à vide. Tables de données d'un espace seulement :
 * les fiches du catalogue (aliments, référentiels…) ne portent pas de donnée
 * de client et gardent leurs règles de version.
 */
final class DeletedRowScrubber
{
    /** Textes obligatoires gardés : codes et dates sans texte libre. */
    private const GARDES = ['typeConsultation', 'date', 'modelVersion', 'moduleState', 'animalUuid', 'espece'];

    private const LOT = 500;

    public function __construct(
        private readonly Database $db,
        private readonly RowCodec $codec,
    ) {
    }

    /** Vrai si les lignes supprimées de cette table sont vidées. */
    public static function concerne(string $table): bool
    {
        return !DataSchema::isCatalog($table) && self::colonnesDeContenu($table) !== [];
    }

    /**
     * Colonnes stockées à écrire pour vider la ligne (colonne stockée => valeur) ;
     * tableau vide si la table n'est pas concernée.
     *
     * @param array<string, mixed> $stockee ligne lue en base (SELECT *)
     * @return array<string, mixed>
     */
    public function contenuVide(string $table, string $workspaceId, array $stockee): array
    {
        if (!self::concerne($table)) {
            return [];
        }
        $room = $this->codec->fromStored($table, $stockee);
        $colonnes = self::colonnesDeContenu($table);
        foreach ($colonnes as $nom => $vide) {
            $room[$nom] = $vide;
        }
        $nouvelle = $this->codec->toStored($table, $workspaceId, $room);
        $meta = RowCodec::meta($table)['columns'];
        $resultat = [];
        foreach (array_keys($colonnes) as $nom) {
            $resultat[$meta[$nom]['stored']] = $nouvelle[$meta[$nom]['stored']];
        }
        return $resultat;
    }

    /**
     * Vide les lignes supprimées avant ce nettoyage (tâche planifiée), par
     * lots. Ni version ni révision ne changent : les appareils connaissent
     * déjà la suppression. Renvoie le nombre de lignes vidées.
     */
    public function scrubExisting(int $lotsMax = 20): int
    {
        $total = 0;
        foreach (array_keys(RoomTables::TABLES) as $table) {
            if (!self::concerne($table)) {
                continue;
            }
            $meta = RowCodec::meta($table)['columns'];
            // Lignes supprimées qui portent encore du contenu : une colonne nullable non nulle.
            $pleines = [];
            foreach (self::colonnesDeContenu($table) as $nom => $vide) {
                if ($vide === null) {
                    $pleines[] = '`' . $meta[$nom]['stored'] . '` IS NOT NULL';
                }
            }
            if ($pleines === []) {
                continue;
            }
            for ($lot = 0; $lot < $lotsMax; $lot++) {
                $lignes = $this->db->fetchAll(
                    'SELECT * FROM `' . $table . '` WHERE `deleted` = 1 AND `workspace_id` IS NOT NULL AND (' . implode(' OR ', $pleines) . ') LIMIT ' . self::LOT
                );
                foreach ($lignes as $ligne) {
                    $valeurs = $this->contenuVide($table, (string) $ligne['workspace_id'], $ligne);
                    $cle = [];
                    foreach (RowCodec::meta($table)['serverPrimaryKey'] as $colonne) {
                        $cle[$colonne] = $ligne[$colonne];
                    }
                    $this->db->execute(
                        'UPDATE `' . $table . '` SET ' . implode(', ', array_map(static fn (string $c): string => '`' . $c . '` = ?', array_keys($valeurs)))
                        . ' WHERE `deleted` = 1 AND ' . implode(' AND ', array_map(static fn (string $c): string => '`' . $c . '` = ?', array_keys($cle))),
                        [...array_values($valeurs), ...array_values($cle)]
                    );
                    $total++;
                }
                if (count($lignes) < self::LOT) {
                    break;
                }
            }
        }
        return $total;
    }

    /**
     * Colonnes Room vidées à la suppression : nom => valeur vide (null, ou
     * '' pour un texte obligatoire). Clés, liens et index uniques exclus.
     *
     * @return array<string, null|string>
     */
    private static function colonnesDeContenu(string $table): array
    {
        $cles = array_flip(RowCodec::keyColumns($table));
        $resultat = [];
        foreach (RowCodec::meta($table)['columns'] as $nom => $colonne) {
            if (isset($cles[$nom])) {
                continue;
            }
            if ($colonne['nullable']) {
                $resultat[$nom] = null;
            } elseif ($colonne['type'] === 'text' && !in_array($nom, self::GARDES, true)) {
                $resultat[$nom] = '';
            }
        }
        return $resultat;
    }
}
