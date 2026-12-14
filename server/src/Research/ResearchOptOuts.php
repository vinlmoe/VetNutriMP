<?php

declare(strict_types=1);

namespace VetNutri\Research;

use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Opposition d'un client à la réutilisation des données de son animal
 * (« Exclure de la recherche » sur la fiche). Table serveur research_opt_outs,
 * hors du schéma Room et de la synchronisation : une ligne = animal exclu ;
 * lever l'opposition retire la ligne. L'animal n'a pas à être déjà connu du
 * serveur (application installée qui n'a pas encore envoyé la fiche).
 */
final class ResearchOptOuts
{
    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
    ) {
    }

    /** Identifiant d'animal reçu dans l'URL : texte de 1 à 191 caractères, sans caractère de contrôle. */
    public static function validerAnimal(string $animalId): string
    {
        if ($animalId === '' || strlen($animalId) > 191 || !mb_check_encoding($animalId, 'UTF-8') || preg_match('/[\x00-\x1F\x7F]/', $animalId)) {
            throw ApiException::validation('Identifiant d\'animal invalide.', 'animalId');
        }
        return $animalId;
    }

    /** @return array{animalId: string, optedOut: bool, decidedAt: string|null} */
    public function get(string $workspaceId, string $animalId): array
    {
        $date = $this->db->fetchValue(
            'SELECT decided_at FROM research_opt_outs WHERE workspace_id = ? AND animal_uuid = ?',
            [$workspaceId, self::validerAnimal($animalId)]
        );
        return [
            'animalId' => $animalId,
            'optedOut' => $date !== null,
            'decidedAt' => $date === null ? null : Dates::dbToIso((string) $date),
        ];
    }

    /** @return array{animalId: string, optedOut: bool, decidedAt: string|null} */
    public function set(string $workspaceId, string $animalId, string $userId, bool $exclu): array
    {
        self::validerAnimal($animalId);
        if ($exclu) {
            // Déjà exclu : date et auteur d'origine gardés.
            $this->db->execute(
                'INSERT IGNORE INTO research_opt_outs (workspace_id, animal_uuid, decided_by, decided_at) VALUES (?, ?, ?, ?)',
                [$workspaceId, $animalId, $userId, Dates::toDb($this->clock->now())]
            );
        } else {
            $this->db->execute('DELETE FROM research_opt_outs WHERE workspace_id = ? AND animal_uuid = ?', [$workspaceId, $animalId]);
        }
        return $this->get($workspaceId, $animalId);
    }

    /** @return list<string> animaux exclus de l'espace */
    public function listFor(string $workspaceId): array
    {
        return array_map('strval', array_column(
            $this->db->fetchAll('SELECT animal_uuid FROM research_opt_outs WHERE workspace_id = ? ORDER BY animal_uuid', [$workspaceId]),
            'animal_uuid'
        ));
    }

    /**
     * Animaux exclus de plusieurs espaces, indexés « espace|animal ».
     *
     * @param list<string> $espaces
     * @return array<string, true>
     */
    public function setFor(array $espaces): array
    {
        if ($espaces === []) {
            return [];
        }
        $exclus = [];
        foreach (array_chunk($espaces, 500) as $lot) {
            $lignes = $this->db->fetchAll(
                'SELECT workspace_id, animal_uuid FROM research_opt_outs WHERE workspace_id IN (' . implode(',', array_fill(0, count($lot), '?')) . ')',
                $lot
            );
            foreach ($lignes as $l) {
                $exclus[$l['workspace_id'] . '|' . $l['animal_uuid']] = true;
            }
        }
        return $exclus;
    }
}
