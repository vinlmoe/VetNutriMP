<?php

declare(strict_types=1);

namespace VetNutri\Research;

use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Workspace\Membership;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceType;

/**
 * Accord d'un espace pour la recherche sur données anonymisées
 * (docs/RECHERCHE_DONNEES_ANONYMISEES.tex).
 *
 * Journal research_consents : chaque décision (accord ou retrait) est une
 * nouvelle ligne, rien n'est effacé ; la décision en vigueur est la dernière.
 * Un accord ne vaut que pour la version de la règle qu'il cite : une nouvelle
 * version de l'article 6 de la politique de confidentialité ({@see POLICY_VERSION})
 * demande un nouvel accord. Décision : responsable de l'espace (le titulaire
 * pour un espace personnel) ; lecture : tout membre. Une école n'est jamais
 * extraite (copies d'examen) : aucun accord n'y est possible.
 */
final class ResearchConsents
{
    /** Version de la règle (article 6 de la politique de confidentialité) acceptée par un accord. */
    public const POLICY_VERSION = '2026-12';

    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
    ) {
    }

    /**
     * État de l'accord vu par un membre de l'espace.
     *
     * @return array{workspaceId: string, eligible: bool, canDecide: bool, granted: bool, policyVersion: string|null,
     *     currentPolicyVersion: string, outdated: bool, decidedAt: string|null, decidedByMe: bool,
     *     history: list<array{granted: bool, policyVersion: string, decidedAt: string|null, decidedByMe: bool}>}
     */
    public function status(Membership $membre): array
    {
        $eligible = $membre->workspaceType !== WorkspaceType::ECOLE;
        $lignes = $this->db->fetchAll(
            'SELECT granted, policy_version, decided_by, decided_at FROM research_consents WHERE workspace_id = ? ORDER BY id DESC LIMIT 50',
            [$membre->workspaceId]
        );
        $historique = array_map(static fn (array $l): array => [
            'granted' => (bool) $l['granted'],
            'policyVersion' => (string) $l['policy_version'],
            'decidedAt' => Dates::dbToIso((string) $l['decided_at']),
            'decidedByMe' => $l['decided_by'] === $membre->userId,
        ], $lignes);
        $derniere = $historique[0] ?? null;
        $accordee = $eligible && $derniere !== null && $derniere['granted'];
        $aJour = $accordee && $derniere['policyVersion'] === self::POLICY_VERSION;
        return [
            'workspaceId' => $membre->workspaceId,
            'eligible' => $eligible,
            'canDecide' => $eligible && $membre->hasRole(Role::MANAGERS),
            // Accord en vigueur : donné pour la version actuelle de la règle.
            'granted' => $aJour,
            'policyVersion' => $derniere['policyVersion'] ?? null,
            'currentPolicyVersion' => self::POLICY_VERSION,
            // Accord donné pour une version antérieure : à renouveler.
            'outdated' => $accordee && !$aJour,
            'decidedAt' => $derniere['decidedAt'] ?? null,
            'decidedByMe' => $derniere['decidedByMe'] ?? false,
            'history' => $historique,
        ];
    }

    /**
     * Donne ou retire l'accord. $versionLue : version de la règle affichée à
     * l'utilisateur ; un accord sur une autre version que l'actuelle est refusé
     * (409 policy_outdated : le texte a changé, le relire).
     *
     * @return array<string, mixed> l'état après la décision ({@see status()})
     */
    public function decide(Membership $membre, bool $accord, ?string $versionLue): array
    {
        if ($membre->workspaceType === WorkspaceType::ECOLE) {
            throw ApiException::forbidden('research_school_excluded', 'Les espaces école ne participent jamais à la recherche (copies d\'examen).');
        }
        if (!$membre->hasRole(Role::MANAGERS)) {
            throw ApiException::forbidden('insufficient_role', 'Seul le responsable de l\'espace donne ou retire l\'accord.');
        }
        if ($accord && $versionLue !== self::POLICY_VERSION) {
            throw ApiException::conflict('policy_outdated', 'La règle de confidentialité a changé : relisez-la avant de donner votre accord.');
        }
        $this->db->insert('research_consents', [
            'workspace_id' => $membre->workspaceId,
            'granted' => $accord ? 1 : 0,
            'policy_version' => self::POLICY_VERSION,
            'decided_by' => $membre->userId,
            'decided_at' => Dates::toDb($this->clock->now()),
        ]);
        return $this->status($membre);
    }

    /**
     * Espaces dont l'accord en vigueur est donné pour la version actuelle de la
     * règle (jamais une école).
     *
     * @return list<string>
     */
    public function consentingWorkspaces(): array
    {
        $lignes = $this->db->fetchAll(
            "SELECT rc.workspace_id, rc.granted, rc.policy_version
             FROM research_consents rc
             JOIN (SELECT workspace_id, MAX(id) AS id FROM research_consents GROUP BY workspace_id) d ON d.id = rc.id
             JOIN workspaces w ON w.id = rc.workspace_id
             WHERE w.type <> 'ecole'"
        );
        $ids = [];
        foreach ($lignes as $l) {
            if ((int) $l['granted'] === 1 && $l['policy_version'] === self::POLICY_VERSION) {
                $ids[] = (string) $l['workspace_id'];
            }
        }
        sort($ids);
        return $ids;
    }
}
