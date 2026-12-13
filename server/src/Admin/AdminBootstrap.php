<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use DomainException;
use VetNutri\Db\Database;
use VetNutri\User\User;
use VetNutri\User\UserRepository;

/**
 * Nomination d'un administrateur en ligne de commande (bin/make-admin.php),
 * en particulier du PREMIER : sans administrateur, personne ne peut valider
 * les inscriptions ni donner le rôle par l'API.
 *
 * Procédure (le script est relancé jusqu'à « promoted ») :
 *  1. la personne s'inscrit par l'application et confirme son adresse
 *     (compte pending_admin) ;
 *  2. premier passage : le compte est activé (espace personnel créé) ;
 *  3. la personne se connecte et active la double authentification
 *     (POST /auth/totp/setup puis /auth/totp/confirm) : un administrateur
 *     sans double authentification ne pourrait plus se connecter ;
 *  4. second passage : le rôle admin est donné.
 *
 * Chaque changement est inscrit dans admin_log (admin_id NULL, source « cli »).
 */
final class AdminBootstrap
{
    /** Compte actif, double authentification à activer avant de relancer. */
    public const TOTP_REQUIRED = 'totp_required';
    public const PROMOTED = 'promoted';
    public const ALREADY_ADMIN = 'already_admin';

    public function __construct(
        private readonly Database $db,
        private readonly UserRepository $users,
        private readonly AdminLog $log,
    ) {
    }

    /**
     * Fait avancer le compte autant que possible. DomainException (message
     * en français) si le compte est introuvable ou dans un statut qui ne le
     * permet pas.
     *
     * @return array{result: string, activated: bool, user: User}
     */
    public function promote(string $email): array
    {
        $user = $this->users->findByEmail($email)
            ?? throw new DomainException('Aucun compte avec cette adresse. Inscrivez-vous d\'abord par l\'application.');

        $active = false;
        switch ($user->status) {
            case User::STATUS_PENDING_EMAIL:
                throw new DomainException('Adresse non confirmée : ouvrez d\'abord le lien du courriel de confirmation.');
            case User::STATUS_REFUSED:
                throw new DomainException('Compte refusé : il ne peut pas devenir administrateur.');
            case User::STATUS_DISABLED:
                throw new DomainException('Compte désactivé : il ne peut pas devenir administrateur.');
            case User::STATUS_PENDING_ADMIN:
                $user = $this->db->transaction(function () use ($user): User {
                    $actif = $this->users->activate($user->id, null);
                    $this->log->record(null, 'account_validate', 'user', $user->id, [
                        'from' => User::STATUS_PENDING_ADMIN,
                        'to' => User::STATUS_ACTIVE,
                        'source' => 'cli',
                    ]);
                    return $actif;
                });
                $active = true;
        }

        if ($user->isAdmin()) {
            return ['result' => self::ALREADY_ADMIN, 'activated' => $active, 'user' => $user];
        }
        if (!$user->totpEnabled) {
            return ['result' => self::TOTP_REQUIRED, 'activated' => $active, 'user' => $user];
        }
        $user = $this->db->transaction(function () use ($user): User {
            [$avant, $promu] = $this->users->changeRole($user->id, User::ROLE_ADMIN);
            $this->log->record(null, 'user_role', 'user', $user->id, [
                'from' => $avant,
                'to' => User::ROLE_ADMIN,
                'source' => 'cli',
            ]);
            return $promu;
        });
        return ['result' => self::PROMOTED, 'activated' => $active, 'user' => $user];
    }
}
