<?php

declare(strict_types=1);

namespace VetNutri\Cases;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Mail\MailTemplates;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\Message;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;

/**
 * Courriels de suivi des cas : cas adressé, nouveau message, avis rendu. Ils ne disent rien du
 * cas lui-même. Chacun les coupe (users.case_mail = none). Un nouveau message ne donne qu'un
 * courriel par cas tant que le compte ne l'a pas relu : la suite se lit dans l'application.
 * Un courriel qui ne part pas est journalisé, jamais bloquant.
 */
final class CaseNotifications
{
    public const PREFERENCES = ['each', 'none'];

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Mailer $mailer,
        private readonly MailTemplates $templates,
        private readonly Clock $clock,
    ) {
    }

    public function preference(string $userId): string
    {
        $valeur = $this->db->fetchValue('SELECT case_mail FROM users WHERE id = ?', [$userId]);
        return is_string($valeur) ? $valeur : 'each';
    }

    public function setPreference(string $userId, string $preference): string
    {
        if (!in_array($preference, self::PREFERENCES, true)) {
            throw \VetNutri\Http\ApiException::validation('Choix inconnu.', 'mail');
        }
        $this->db->execute('UPDATE users SET case_mail = ? WHERE id = ?', [$preference, $userId]);
        return $preference;
    }

    /** Le cas [$casId] de [$auteurId] vient d'être adressé à [$destinataires]. */
    public function addressed(string $casId, string $auteurId, array $destinataires, ?string $urgence, ?string $retourA = null): void
    {
        $auteur = $this->nom($auteurId) ?? 'Un confrère';
        foreach ($destinataires as $id) {
            $compte = $this->joignable((string) $id);
            if ($compte === null) {
                continue;
            }
            // L'auteur du cas d'origine reçoit un retour de référé
            $this->envoyer((string) $id === $retourA
                ? $this->templates->caseReturned($compte['email'], $compte['nom'], $auteur)
                : $this->templates->caseAddressed($compte['email'], $compte['nom'], $auteur, $urgence));
            $this->db->execute('UPDATE shared_case_access SET notified_at = ? WHERE case_id = ? AND user_id = ?', [$this->maintenant(), $casId, (string) $id]);
        }
    }

    /**
     * [$auteurId] a écrit sur le cas [$cas] : les autres participants (auteur du cas et
     * destinataires) en sont prévenus, une fois tant qu'ils n'ont pas relu le cas.
     *
     * @param array<string, mixed> $cas ligne de shared_cases
     */
    public function newMessage(array $cas, string $auteurId): void
    {
        $casId = (string) $cas['id'];
        $nom = $this->nom($auteurId) ?? 'Un participant';
        $maintenant = $this->maintenant();
        $expediteur = (string) $cas['sender_id'];
        if ($expediteur !== $auteurId) {
            $ligne = $this->db->fetchOne('SELECT created_at, sender_seen_at, sender_notified_at FROM shared_cases WHERE id = ?', [$casId]);
            $vu = (string) ($ligne['sender_seen_at'] ?? $ligne['created_at'] ?? '');
            $prevenu = $ligne['sender_notified_at'] ?? null;
            if ($prevenu === null || $vu >= (string) $prevenu) {
                $compte = $this->joignable($expediteur);
                if ($compte !== null) {
                    $this->envoyer($this->templates->caseNewMessage($compte['email'], $compte['nom'], $nom));
                    $this->db->execute('UPDATE shared_cases SET sender_notified_at = ? WHERE id = ?', [$maintenant, $casId]);
                }
            }
        }
        $acces = $this->db->fetchAll('SELECT user_id, seen_at, notified_at FROM shared_case_access WHERE case_id = ? AND user_id <> ? LIMIT 50', [$casId, $auteurId]);
        foreach ($acces as $a) {
            $prevenu = $a['notified_at'] ?? null;
            // Prévenu et pas encore relu depuis : rien de plus
            if ($prevenu !== null && ($a['seen_at'] === null || (string) $a['seen_at'] < (string) $prevenu)) {
                continue;
            }
            $compte = $this->joignable((string) $a['user_id']);
            if ($compte === null) {
                continue;
            }
            $this->envoyer($this->templates->caseNewMessage($compte['email'], $compte['nom'], $nom));
            $this->db->execute('UPDATE shared_case_access SET notified_at = ? WHERE case_id = ? AND user_id = ?', [$maintenant, $casId, (string) $a['user_id']]);
        }
    }

    /** Invitation à s'inscrire : un cas attend l'adresse [$courriel], sans compte. */
    public function invited(string $courriel, string $auteurId, ?string $urgence, int $jours): void
    {
        $this->envoyer($this->templates->caseInvitation($courriel, $this->nom($auteurId) ?? 'Un confrère', $urgence, $jours));
    }

    /** [$referentId] a rendu son avis sur le cas [$cas] : son auteur en est prévenu. */
    public function adviceGiven(array $cas, string $referentId): void
    {
        $compte = $this->joignable((string) $cas['sender_id']);
        if ($compte === null) {
            return;
        }
        $this->envoyer($this->templates->caseAdviceGiven($compte['email'], $compte['nom'], $this->nom($referentId) ?? 'Le destinataire'));
    }

    /**
     * Adresse et nom d'un compte actif qui veut ces courriels (null sinon).
     *
     * @return array{email: string, nom: string}|null
     */
    private function joignable(string $userId): ?array
    {
        $l = $this->db->fetchOne("SELECT email_enc, display_name_enc, case_mail FROM users WHERE id = ? AND status = 'active'", [$userId]);
        if ($l === null || $l['case_mail'] !== 'each') {
            return null;
        }
        return [
            'email' => $this->cipher->decrypt(null, 'users', 'email_enc', $userId, (string) $l['email_enc']),
            'nom' => $this->cipher->decrypt(null, 'users', 'display_name_enc', $userId, (string) $l['display_name_enc']),
        ];
    }

    private function nom(string $userId): ?string
    {
        $valeur = $this->db->fetchValue('SELECT display_name_enc FROM users WHERE id = ?', [$userId]);
        return is_string($valeur) ? $this->cipher->decrypt(null, 'users', 'display_name_enc', $userId, $valeur) : null;
    }

    private function envoyer(Message $message): void
    {
        try {
            $this->mailer->send($message);
        } catch (\RuntimeException $e) {
            Log::warning('cas : courriel de suivi non envoyé (' . $e::class . ')');
        }
    }

    private function maintenant(): string
    {
        return Dates::toDb($this->clock->now());
    }
}
