<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Admin\AdminLog;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\MailTemplates;
use VetNutri\Mail\Message;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\User\AccountService;
use VetNutri\User\UserRepository;

/**
 * Fermeture d'une clinique ou d'une école, demandée par un responsable.
 *
 * L'espace reste utilisable pendant [DELAI_JOURS] jours : chaque membre est prévenu, un responsable
 * peut exporter les données ou annuler. Passé ce délai, la tâche planifiée l'efface avec tout son
 * contenu (WorkspaceService et les clés étrangères). Un obstacle (fiches citées par d'autres
 * espaces, groupe de partage sans autre responsable) est refusé à la demande et revérifié à
 * l'effacement : l'espace est alors gardé et l'administration du site alertée (closure_blocked).
 *
 * L'appelant a vérifié le rôle et l'identité (mot de passe, code) du demandeur.
 */
final class WorkspaceClosure
{
    public const DELAI_JOURS = 30;
    public const RAPPEL_JOURS = 7;

    public function __construct(
        private readonly Database $db,
        private readonly WorkspaceService $workspaces,
        private readonly AccountService $accounts,
        private readonly UserRepository $users,
        private readonly WorkspaceLog $log,
        private readonly AdminLog $adminLog,
        private readonly Mailer $mailer,
        private readonly MailTemplates $templates,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Programme l'effacement ; une demande déjà faite garde sa date.
     *
     * @return array<string, mixed> l'espace, avec closingAt
     */
    public function request(Membership $responsable): array
    {
        $id = $responsable->workspaceId;
        $nouvelle = $this->db->transaction(function () use ($id, $responsable): bool {
            $espace = $this->db->fetchOne('SELECT type, closing_at FROM workspaces WHERE id = ? FOR UPDATE', [$id])
                ?? throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
            if ($espace['type'] === WorkspaceType::PERSONAL) {
                throw ApiException::forbidden('personal_workspace', 'L\'espace personnel s\'efface avec le compte.');
            }
            if ($espace['closing_at'] !== null) {
                return false;
            }
            $this->accounts->assertErasable([$id]);
            $this->db->execute(
                'UPDATE workspaces SET closing_at = ?, closing_requested_by = ?, closing_reminded_at = NULL WHERE id = ?',
                [Dates::toDb($this->clock->now()->modify('+' . self::DELAI_JOURS . ' days')), $responsable->userId, $id]
            );
            $this->log->record($id, $responsable->userId, 'workspace_closing');
            $this->adminLog->record(null, 'workspace_closing', 'workspace', $id);
            return true;
        });
        $espace = $this->workspaces->get($id);
        if ($nouvelle) {
            $demandeur = $this->users->requireById($responsable->userId)->displayName;
            $this->prevenir($this->membres($id), fn (string $a, string $n): Message => $this->templates->workspaceClosing(
                $a, $n, (string) $espace['name'], $demandeur, $this->jour($espace['closingAt'])
            ));
        }
        return $espace;
    }

    /** @return array<string, mixed> l'espace, sans date d'effacement */
    public function cancel(Membership $responsable): array
    {
        $id = $responsable->workspaceId;
        $annulee = $this->db->transaction(function () use ($id, $responsable): bool {
            $n = $this->db->execute(
                'UPDATE workspaces SET closing_at = NULL, closing_requested_by = NULL, closing_reminded_at = NULL WHERE id = ? AND closing_at IS NOT NULL',
                [$id]
            );
            if ($n > 0) {
                $this->log->record($id, $responsable->userId, 'workspace_reopened');
                $this->adminLog->record(null, 'workspace_reopened', 'workspace', $id);
            }
            return $n > 0;
        });
        $espace = $this->workspaces->get($id);
        if ($annulee) {
            $this->prevenir($this->membres($id), fn (string $a, string $n): Message => $this->templates->workspaceReopened($a, $n, (string) $espace['name']));
        }
        return $espace;
    }

    /** Tâche planifiée : rappelle les effacements proches, puis efface les espaces arrivés à échéance. */
    public function run(): int
    {
        // Tâche planifiée passée avant l'application de la migration 0031 : rien à faire.
        if ($this->db->fetchOne("SHOW COLUMNS FROM workspaces LIKE 'closing_at'") === null) {
            return 0;
        }
        $maintenant = $this->clock->now();
        foreach ($this->db->fetchAll(
            'SELECT id FROM workspaces WHERE closing_at IS NOT NULL AND closing_reminded_at IS NULL AND closing_at > ? AND closing_at <= ?',
            [Dates::toDb($maintenant), Dates::toDb($maintenant->modify('+' . self::RAPPEL_JOURS . ' days'))]
        ) as $l) {
            $id = (string) $l['id'];
            // Noté avant l'envoi : une panne de courriel ne fait pas repartir le rappel chaque heure.
            $this->db->execute('UPDATE workspaces SET closing_reminded_at = ? WHERE id = ?', [Dates::toDb($maintenant), $id]);
            $espace = $this->workspaces->get($id);
            $this->prevenir($this->membres($id, true), fn (string $a, string $n): Message => $this->templates->workspaceClosingSoon(
                $a, $n, (string) $espace['name'], $this->jour($espace['closingAt'])
            ));
        }
        $effaces = 0;
        foreach ($this->db->fetchAll('SELECT id FROM workspaces WHERE closing_at IS NOT NULL AND closing_at <= ? ORDER BY closing_at', [Dates::toDb($maintenant)]) as $l) {
            if ($this->effacer((string) $l['id'])) {
                $effaces++;
            }
        }
        return $effaces;
    }

    private function effacer(string $id): bool
    {
        try {
            $espace = $this->workspaces->get($id);
            $responsables = $this->membres($id, true);
            $fait = $this->db->transaction(function () use ($id): bool {
                // Relu sous verrou : une annulation faite entre-temps l'emporte.
                $date = $this->db->fetchValue('SELECT closing_at FROM workspaces WHERE id = ? FOR UPDATE', [$id]);
                if ($date === null || Dates::fromDb((string) $date) > $this->clock->now()) {
                    return false;
                }
                $this->accounts->eraseWorkspaces([$id]);
                $this->adminLog->record(null, 'workspace_erased', 'workspace', $id);
                return true;
            });
        } catch (ApiException $e) {
            // Obstacle apparu depuis la demande : rien n'est effacé, l'administration est alertée.
            Log::warning('fermeture d\'un espace en attente : ' . $e->errorCode());
            return false;
        } catch (\Throwable $e) {
            // Un espace qui ne s'efface pas n'arrête ni les autres ni la purge.
            Log::error('fermeture d\'un espace impossible : ' . $e::class);
            return false;
        }
        if ($fait) {
            $this->prevenir($responsables, fn (string $a, string $n): Message => $this->templates->workspaceErased($a, $n, (string) $espace['name']));
        }
        return $fait;
    }

    /**
     * Comptes actifs de l'espace.
     *
     * @return list<string>
     */
    private function membres(string $workspaceId, bool $responsables = false): array
    {
        return array_map('strval', array_column($this->db->fetchAll(
            "SELECT m.user_id FROM workspace_members m JOIN users u ON u.id = m.user_id
             WHERE m.workspace_id = ? AND u.status = 'active'" . ($responsables ? " AND m.role = 'responsable'" : ''),
            [$workspaceId]
        ), 'user_id'));
    }

    /**
     * @param list<string> $comptes
     * @param callable(string, string): Message $message
     */
    private function prevenir(array $comptes, callable $message): void
    {
        foreach ($comptes as $id) {
            try {
                $compte = $this->users->requireById($id);
                $this->mailer->send($message($compte->email, $compte->displayName));
            } catch (\RuntimeException $e) {
                Log::warning('fermeture d\'un espace : courriel non envoyé (' . $e::class . ')');
            }
        }
    }

    private function jour(mixed $iso): string
    {
        return (new \DateTimeImmutable((string) $iso))->setTimezone(new \DateTimeZone('Europe/Paris'))->format('d/m/Y');
    }
}
