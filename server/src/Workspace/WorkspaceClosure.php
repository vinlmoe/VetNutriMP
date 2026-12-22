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
 * Personne ne perd ses données par surprise : les responsables retirés ou rétrogradés dans les
 * [DELAI_JOURS] jours qui précèdent la demande sont prévenus aussi, et rien n'est effacé sans un
 * rappel vieux d'au moins [PREAVIS_JOURS] jours (l'échéance est repoussée s'il le faut : tâche
 * planifiée arrêtée, obstacle levé tard).
 *
 * L'appelant a vérifié le rôle et l'identité (mot de passe, code) du demandeur.
 */
final class WorkspaceClosure
{
    public const DELAI_JOURS = 30;
    public const RAPPEL_JOURS = 7;
    public const PREAVIS_JOURS = 6;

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
            $membres = $this->membres($id);
            $this->prevenir($membres, fn (string $a, string $n): Message => $this->templates->workspaceClosing(
                $a, $n, (string) $espace['name'], $demandeur, $this->jour($espace['closingAt'])
            ));
            $this->prevenir($this->anciensResponsables($id, $membres), fn (string $a, string $n): Message => $this->templates->workspaceClosingFormerManager(
                $a, $n, (string) $espace['name'], $demandeur, $this->jour($espace['closingAt'])
            ));
        }
        return $espace;
    }

    /** Prévient un responsable que [$auteur] a retiré de l'espace ([$retire]) ou rétrogradé. */
    public function notifyFormerManager(Membership $auteur, string $userId, bool $retire): void
    {
        $nom = (string) $this->workspaces->get($auteur->workspaceId)['name'];
        $par = $this->users->requireById($auteur->userId)->displayName;
        $this->prevenir([$userId], fn (string $a, string $n): Message => $this->templates->managerRemoved($a, $n, $nom, $par, $retire));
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
            'SELECT id, closing_at FROM workspaces WHERE closing_at IS NOT NULL AND closing_reminded_at IS NULL AND closing_at <= ?',
            [Dates::toDb($maintenant->modify('+' . self::RAPPEL_JOURS . ' days'))]
        ) as $l) {
            $id = (string) $l['id'];
            if ($this->retenu($id)) {
                continue; // pas de rappel d'un effacement qui n'aura pas lieu ; il partira une fois l'obstacle levé
            }
            $echeance = max(Dates::fromDb((string) $l['closing_at']), $maintenant->modify('+' . self::PREAVIS_JOURS . ' days'));
            // Noté avant l'envoi : une panne de courriel ne fait pas repartir le rappel chaque heure,
            // et deux passages simultanés n'en envoient qu'un.
            if ($this->db->execute(
                'UPDATE workspaces SET closing_reminded_at = ?, closing_at = ? WHERE id = ? AND closing_reminded_at IS NULL AND closing_at = ?',
                [Dates::toDb($maintenant), Dates::toDb($echeance), $id, (string) $l['closing_at']]
            ) !== 1) {
                continue;
            }
            $espace = $this->workspaces->get($id);
            $this->prevenir($this->membres($id, true), fn (string $a, string $n): Message => $this->templates->workspaceClosingSoon(
                $a, $n, (string) $espace['name'], $this->jour($espace['closingAt'])
            ));
        }
        $effaces = 0;
        foreach ($this->db->fetchAll('SELECT id FROM workspaces WHERE closing_at <= ? AND closing_reminded_at IS NOT NULL ORDER BY closing_at', [Dates::toDb($maintenant)]) as $l) {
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
                $date = $this->db->fetchValue('SELECT closing_at FROM workspaces WHERE id = ? AND closing_reminded_at IS NOT NULL FOR UPDATE', [$id]);
                if ($date === null || Dates::fromDb((string) $date) > $this->clock->now()) {
                    return false;
                }
                $this->accounts->eraseWorkspaces([$id]);
                $this->adminLog->record(null, 'workspace_erased', 'workspace', $id);
                return true;
            });
        } catch (ApiException $e) {
            // Obstacle apparu depuis le rappel : rien n'est effacé, l'administration est alertée ;
            // une fois levé, un nouveau rappel précédera l'effacement.
            $this->db->execute('UPDATE workspaces SET closing_reminded_at = NULL WHERE id = ?', [$id]);
            $this->signalerObstacle($id);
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

    /** Vrai si l'effacement rencontrerait un obstacle ; les responsables en sont prévenus une fois. */
    private function retenu(string $id): bool
    {
        try {
            $this->accounts->assertErasable([$id]);
            return false;
        } catch (ApiException) {
            $this->signalerObstacle($id);
            return true;
        }
    }

    private function signalerObstacle(string $id): void
    {
        // Déjà signalé depuis la dernière demande de fermeture ?
        $dernier = $this->db->fetchValue(
            "SELECT action FROM workspace_log WHERE workspace_id = ? AND action IN ('workspace_closing', 'workspace_closing_blocked') ORDER BY id DESC LIMIT 1",
            [$id]
        );
        if ($dernier === 'workspace_closing_blocked') {
            return;
        }
        $this->log->record($id, null, 'workspace_closing_blocked');
        $nom = (string) $this->workspaces->get($id)['name'];
        $this->prevenir($this->membres($id, true), fn (string $a, string $n): Message => $this->templates->workspaceClosingBlocked($a, $n, $nom));
    }

    /**
     * Responsables retirés ou rétrogradés par un autre depuis [DELAI_JOURS] jours : une fermeture
     * demandée juste après leur départ ne doit pas leur échapper.
     *
     * @param list<string> $dejaPrevenus
     * @return list<string>
     */
    private function anciensResponsables(string $id, array $dejaPrevenus): array
    {
        $comptes = [];
        foreach ($this->db->fetchAll(
            "SELECT l.target_user_id, l.details FROM workspace_log l JOIN users u ON u.id = l.target_user_id
             WHERE l.workspace_id = ? AND l.created_at > ? AND l.action IN ('member_remove', 'member_role') AND u.status = 'active'",
            [$id, Dates::toDb($this->clock->now()->modify('-' . self::DELAI_JOURS . ' days'))]
        ) as $l) {
            $details = json_decode((string) $l['details'], true);
            $role = is_array($details) ? ($details['role'] ?? $details['from'] ?? null) : null;
            if ($role === 'responsable') {
                $comptes[(string) $l['target_user_id']] = true;
            }
        }
        return array_values(array_diff(array_map('strval', array_keys($comptes)), $dejaPrevenus));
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
