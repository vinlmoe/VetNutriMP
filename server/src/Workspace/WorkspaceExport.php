<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Exam\ExamService;
use VetNutri\Exam\SchoolStudents;
use VetNutri\Exam\StudentGroups;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\User\AccountService;

/**
 * Export d'une clinique ou d'une école par un responsable : membres, dossiers au format des lignes
 * de l'application, étudiants, groupes, examens et notes, journal. Les copies d'examen (jusqu'à
 * 4 Mo chacune) n'y sont pas : elles s'enregistrent par la notation (« Dossier de notation »).
 */
final class WorkspaceExport
{
    public const FORMAT = 'vetnutri-workspace-export';
    public const VERSION = 1;

    public function __construct(
        private readonly WorkspaceService $workspaces,
        private readonly AccountService $accounts,
        private readonly SchoolStudents $students,
        private readonly StudentGroups $groups,
        private readonly ExamService $exams,
        private readonly WorkspaceLog $log,
        private readonly Clock $clock,
    ) {
    }

    /** @return array<string, mixed> */
    public function export(string $workspaceId): array
    {
        $espace = $this->workspaces->get($workspaceId);
        $donnees = [
            'format' => self::FORMAT,
            'formatVersion' => self::VERSION,
            'exportedAt' => Dates::toIso($this->clock->now()),
            'workspace' => $espace,
            'members' => $this->workspaces->members($workspaceId),
            'rows' => (object) $this->accounts->workspaceRows($workspaceId),
            'log' => $this->journal($workspaceId),
        ];
        if ($espace['type'] === WorkspaceType::ECOLE) {
            $groupes = $this->groups->byStudent($workspaceId);
            $donnees['studentGroups'] = $this->groups->list($workspaceId);
            $donnees['students'] = array_map(
                static fn (array $e): array => $e + ['groupIds' => $groupes[$e['userId']] ?? []],
                $this->students->studentsOf($workspaceId)
            );
            $donnees['exams'] = array_map(
                fn (array $e): array => $e + ['copies' => $this->exams->submissions($workspaceId, (string) $e['id'], false)['submissions']],
                $this->exams->listForWorkspace($workspaceId)
            );
        }
        return $donnees;
    }

    /** @return list<array<string, mixed>> */
    private function journal(string $workspaceId): array
    {
        $entrees = [];
        $avant = null;
        do {
            $page = $this->log->list($workspaceId, 200, $avant);
            $entrees = [...$entrees, ...$page];
            $avant = $page === [] ? null : (int) end($page)['id'];
        } while (count($page) === 200);
        return $entrees;
    }
}
