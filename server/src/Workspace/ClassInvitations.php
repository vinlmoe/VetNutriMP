<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use DateTimeImmutable;
use VetNutri\Auth\RateLimiter;
use VetNutri\Crypto\BlindIndex;
use VetNutri\Exam\SchoolStudents;
use VetNutri\Exam\StudentGroups;
use VetNutri\Http\ApiException;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\MailTemplates;
use VetNutri\Support\Log;
use VetNutri\Support\Uuid;

/**
 * Invitation d'une promotion : une école donne la liste des adresses de ses étudiants, chacune
 * reçoit une clé personnelle (rôle « étudiant », une utilisation). Rôle étudiant seulement : une
 * liste collée par erreur ne donne jamais accès à l'espace.
 *
 * Les adresses ne sont pas conservées. Résultat par adresse :
 *  - sent     : clé envoyée ;
 *  - enrolled : déjà inscrite dans cette école (que le responsable lit déjà), rien n'est parti ;
 *               l'étudiant est ajouté au groupe demandé (passage dans l'année suivante) ;
 *  - invalid  : ce n'est pas une adresse ;
 *  - limited  : plafond du jour atteint (du responsable, ou de cette adresse) ;
 *  - failed   : le courriel n'est pas parti, la clé est retirée.
 * Rien ne dit si une adresse a un compte sur le site.
 *
 * L'appelant a vérifié que le compte est responsable de l'espace.
 */
final class ClassInvitations
{
    /** Adresses par appel : l'envoi d'une promotion se fait en plusieurs appels, sans dépasser le temps d'une requête. */
    public const PAR_APPEL = 20;

    private const JOUR = 86400;
    private const PAR_ADRESSE_ET_PAR_JOUR = 3;

    public function __construct(
        private readonly InvitationService $invitations,
        private readonly WorkspaceService $workspaces,
        private readonly SchoolStudents $students,
        private readonly RateLimiter $limiteur,
        private readonly Mailer $mailer,
        private readonly MailTemplates $templates,
        private readonly int $parJour,
        private readonly StudentGroups $groups,
    ) {
    }

    /**
     * @param mixed $adresses liste reçue (contrôlée ici)
     * @param string|null $lot lot commencé par un appel précédent : mêmes conditions, une seule entrée
     * @param string|null $groupe groupe de l'école où chaque étudiant est aussi inscrit
     * @return array{batchId: string|null, results: list<array{email: string, status: string}>}
     */
    public function send(Membership $responsable, string $invitant, mixed $adresses, DateTimeImmutable $expiration, ?string $lot = null, ?string $groupe = null): array
    {
        if (!is_array($adresses) || !array_is_list($adresses) || $adresses === [] || count($adresses) > self::PAR_APPEL
            || array_filter($adresses, static fn (mixed $a): bool => !is_string($a) || strlen($a) > 254) !== []) {
            throw ApiException::validation(sprintf('Liste de 1 à %d adresses attendue.', self::PAR_APPEL), 'emails');
        }
        $espace = $this->workspaces->get($responsable->workspaceId);
        if ($espace['type'] !== WorkspaceType::ECOLE) {
            throw ApiException::forbidden('not_a_school', 'Seule une école invite une promotion.');
        }
        if ($lot === null || $lot === '') {
            $this->invitations->checkExpiry($expiration);
            $lot = null;
        } else {
            $expiration = $this->invitations->batchExpiry($responsable->workspaceId, $lot);
        }
        $groupe = $this->groups->check($responsable->workspaceId, $groupe);
        $inscrits = [];
        foreach ($this->students->studentsOf($responsable->workspaceId) as $e) {
            $inscrits[BlindIndex::normalizeEmail($e['email'])] = $e['userId'];
        }

        $resultats = [];
        $envoyees = 0;
        $vues = [];
        foreach ($adresses as $adresse) {
            $adresse = trim($adresse);
            $cle = BlindIndex::normalizeEmail($adresse);
            if (isset($vues[$cle])) {
                continue; // deux fois dans la liste : un seul courriel, un seul résultat
            }
            $vues[$cle] = true;
            $etat = match (true) {
                filter_var($adresse, FILTER_VALIDATE_EMAIL) === false => 'invalid',
                isset($inscrits[$cle]) => 'enrolled',
                !$this->reserver($responsable->userId, $cle) => 'limited',
                default => null,
            };
            if ($etat === null) {
                $lotDeLEnvoi = $lot ?? Uuid::v4();
                if ($this->inviter($responsable, (string) $espace['name'], $invitant, $adresse, $expiration, $lotDeLEnvoi, $groupe)) {
                    $etat = 'sent';
                    $envoyees++;
                    $lot = $lotDeLEnvoi;
                } else {
                    $etat = 'failed';
                    $this->rendre($responsable->userId, $cle);
                }
            }
            $resultats[] = ['email' => $adresse, 'status' => $etat];
        }
        $dejaInscrits = array_values(array_intersect_key($inscrits, $vues));
        if ($groupe !== null && $dejaInscrits !== []) {
            $this->groups->change($responsable->workspaceId, $groupe, $dejaInscrits, []);
        }
        if ($envoyees > 0) {
            $this->invitations->logBatch($responsable->workspaceId, $responsable->userId, $envoyees);
        }
        return ['batchId' => $lot, 'results' => $resultats];
    }

    private function inviter(Membership $m, string $ecole, string $invitant, string $adresse, DateTimeImmutable $expiration, string $lot, ?string $groupe): bool
    {
        $cle = $this->invitations->createInBatch($m->workspaceId, $m->userId, $lot, $expiration, $groupe);
        try {
            $this->mailer->send($this->templates->workspaceInvitation($adresse, $ecole, $invitant, $cle['key'], $expiration->format('d/m/Y')));
            return true;
        } catch (\RuntimeException $e) {
            Log::warning('promotion : courriel non envoyé (' . $e::class . ')');
            $this->invitations->discardUnsent($cle['id']);
            return false;
        }
    }

    /** Boîte à laquelle mène l'adresse : « nom+suffixe@… » arrive chez « nom@… », et compte avec elle. */
    public static function boite(string $adresse): string
    {
        return (string) preg_replace('/^([^+@]+)\+[^@]*@/', '$1@', $adresse);
    }

    /** Compte l'envoi pour le responsable et pour l'adresse (plafond commun avec l'invitation d'une personne). */
    private function reserver(string $userId, string $adresse): bool
    {
        $adresse = self::boite($adresse);
        if (!$this->limiteur->reserve('workspace_invite_class', $userId, $this->parJour, self::JOUR)) {
            $this->limiteur->release('workspace_invite_class', $userId);
            return false;
        }
        if (!$this->limiteur->reserve('workspace_invite_to', $adresse, self::PAR_ADRESSE_ET_PAR_JOUR, self::JOUR)) {
            $this->rendre($userId, $adresse);
            return false;
        }
        return true;
    }

    private function rendre(string $userId, string $adresse): void
    {
        $adresse = self::boite($adresse);
        $this->limiteur->release('workspace_invite_class', $userId);
        $this->limiteur->release('workspace_invite_to', $adresse);
    }
}
