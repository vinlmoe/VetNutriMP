<?php

declare(strict_types=1);

namespace VetNutri\User;

use VetNutri\Admin\AdminLog;
use VetNutri\Auth\PasswordHasher;
use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;
use VetNutri\Workspace\InvitationService;
use VetNutri\Workspace\WorkspaceService;

/**
 * Comptes utilisateurs : création, recherche (index aveugle de l'adresse),
 * transitions de statut, rôle de site.
 *
 * Champs personnels chiffrés avec la clé système, données associées
 * « users.<colonne>.<id> ». Statuts :
 *
 *     pending_email ──confirmEmail()──▶ pending_admin ──activate()──▶ active
 *          │ (clé d'invitation valide)                                  │ ▲
 *          └────────────────────────▶ active                   disable()│ │activate()
 *     pending_* ──refuse()──▶ refused                                   ▼ │
 *                                                                    disabled
 */
final class UserRepository
{
    private const TRANSITIONS = [
        User::STATUS_PENDING_EMAIL => [User::STATUS_PENDING_ADMIN, User::STATUS_ACTIVE, User::STATUS_REFUSED],
        User::STATUS_PENDING_ADMIN => [User::STATUS_ACTIVE, User::STATUS_REFUSED],
        User::STATUS_ACTIVE => [User::STATUS_DISABLED],
        User::STATUS_DISABLED => [User::STATUS_ACTIVE],
        User::STATUS_REFUSED => [],
    ];

    private const NOM_MAX = 200;
    private const NUMERO_ORDRE_MAX = 50;
    private const MOTIF_MAX = 2000;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly BlindIndex $blindIndex,
        private readonly PasswordHasher $passwords,
        private readonly WorkspaceService $workspaces,
        private readonly InvitationService $invitations,
        private readonly Clock $clock,
        /** Une inscription sans clé d'invitation attend-elle un administrateur (accounts.require_validation) ? */
        private readonly bool $validationRequise = true,
        /** Domaines d'adresse validés automatiquement (null : aucun). */
        private readonly ?AutoValidatedDomains $domainesAuto = null,
        private readonly ?AdminLog $journal = null,
    ) {
    }

    /**
     * Compte créé par un fournisseur d'identité (Google, Apple) : sans mot de passe, adresse
     * vérifiée par le fournisseur. Une inscription jamais confirmée (pending_email) avec la même
     * adresse est remplacée, comme par une nouvelle inscription : la personne qui saisit une
     * adresse ne garde pas le compte que le titulaire ouvre. Le statut suit ensuite la
     * confirmation de l'adresse (confirmEmail : clé d'invitation, domaine validé, administrateur).
     * 409 email_taken si un compte confirmé a déjà l'adresse.
     */
    public function createExternal(
        string $email,
        string $displayName,
        string $profession,
        ?string $ordinalNumber,
        ?string $invitationId,
        ?string $school,
    ): User {
        $email = self::validerEmail($email);
        $school = self::validateSchool($school);
        $displayName = self::validateDisplayName($displayName);
        if (!in_array($profession, User::PROFESSIONS, true)) {
            throw ApiException::validation('Profession inconnue.', 'profession');
        }
        $ordinalNumber = self::validateOrdinalNumber($ordinalNumber);
        $id = $this->db->transaction(function () use ($email, $displayName, $profession, $ordinalNumber, $invitationId, $school): string {
            $this->db->execute(
                "DELETE FROM users WHERE email_bidx = ? AND status = 'pending_email'",
                [$this->blindIndex->email($email)]
            );
            $id = Uuid::v4();
            $maintenant = Dates::toDb($this->clock->now());
            try {
                $this->db->insert('users', [
                    'id' => $id,
                    'email_enc' => $this->cipher->encrypt(null, 'users', 'email_enc', $id, $email),
                    'email_bidx' => $this->blindIndex->email($email),
                    'display_name_enc' => $this->cipher->encrypt(null, 'users', 'display_name_enc', $id, $displayName),
                    'ordinal_number_enc' => $this->cipher->encryptNullable(null, 'users', 'ordinal_number_enc', $id, $ordinalNumber),
                    'school_enc' => $this->cipher->encryptNullable(null, 'users', 'school_enc', $id, $school),
                    'profession' => $profession,
                    'password_hash' => null,
                    'status' => User::STATUS_PENDING_EMAIL,
                    'role' => User::ROLE_USER,
                    'pending_invitation_id' => $invitationId,
                    'created_at' => $maintenant,
                    'updated_at' => $maintenant,
                ]);
            } catch (\PDOException $e) {
                if (Database::isDuplicateKey($e)) {
                    throw ApiException::conflict('email_taken', 'Un compte existe déjà avec cette adresse.');
                }
                throw $e;
            }
            return $id;
        });
        return $this->confirmEmail($id);
    }

    /**
     * Crée un compte en statut pending_email. Valide les champs (422) et le
     * mot de passe. 409 email_taken si l'adresse existe déjà : le contrôleur
     * d'inscription doit le tester AVANT (findByEmail) et répondre comme si de
     * rien n'était, pour ne pas révéler les comptes existants.
     */
    public function create(
        string $email,
        string $motDePasse,
        string $displayName,
        string $profession,
        ?string $ordinalNumber = null,
        ?string $invitationId = null,
        ?string $school = null,
    ): User {
        $email = self::validerEmail($email);
        $school = self::validateSchool($school);
        $displayName = self::validateDisplayName($displayName);
        if (!in_array($profession, User::PROFESSIONS, true)) {
            throw ApiException::validation('Profession inconnue.', 'profession');
        }
        $ordinalNumber = self::validateOrdinalNumber($ordinalNumber);
        $this->passwords->validate($motDePasse);

        $id = Uuid::v4();
        $maintenant = Dates::toDb($this->clock->now());
        try {
            $this->db->insert('users', [
                'id' => $id,
                'email_enc' => $this->cipher->encrypt(null, 'users', 'email_enc', $id, $email),
                'email_bidx' => $this->blindIndex->email($email),
                'display_name_enc' => $this->cipher->encrypt(null, 'users', 'display_name_enc', $id, $displayName),
                'ordinal_number_enc' => $this->cipher->encryptNullable(null, 'users', 'ordinal_number_enc', $id, $ordinalNumber),
                'school_enc' => $this->cipher->encryptNullable(null, 'users', 'school_enc', $id, $school),
                'profession' => $profession,
                'password_hash' => $this->passwords->hash($motDePasse),
                'status' => User::STATUS_PENDING_EMAIL,
                'role' => User::ROLE_USER,
                'pending_invitation_id' => $invitationId,
                'created_at' => $maintenant,
                'updated_at' => $maintenant,
            ]);
        } catch (\PDOException $e) {
            if (Database::isDuplicateKey($e)) {
                throw ApiException::conflict('email_taken', 'Un compte existe déjà avec cette adresse.');
            }
            throw $e;
        }
        return $this->requireById($id);
    }

    /**
     * Nouvelle inscription avec l'adresse d'un compte jamais confirmé
     * (pending_email) : les données de l'inscription précédente sont
     * remplacées (mot de passe, nom, profession, numéro d'ordre, clé
     * d'invitation), ses sessions fermées et ses liens annulés. Le lien
     * envoyé ensuite confirme donc le compte tel que la DERNIÈRE inscription
     * l'a décrit, jamais celui d'un tiers qui aurait saisi l'adresse avant.
     *
     * Renvoie faux (rien n'est modifié) si le compte n'est plus en pending_email.
     */
    public function replacePendingRegistration(
        string $userId,
        string $motDePasse,
        string $displayName,
        string $profession,
        ?string $ordinalNumber,
        ?string $invitationId,
        ?string $school = null,
    ): bool {
        $school = self::validateSchool($school);
        $displayName = self::validateDisplayName($displayName);
        if (!in_array($profession, User::PROFESSIONS, true)) {
            throw ApiException::validation('Profession inconnue.', 'profession');
        }
        $ordinalNumber = self::validateOrdinalNumber($ordinalNumber);
        $this->passwords->validate($motDePasse);
        $empreinte = $this->passwords->hash($motDePasse);

        return $this->db->transaction(function () use ($userId, $empreinte, $displayName, $profession, $ordinalNumber, $invitationId, $school): bool {
            $user = $this->verrouiller($userId);
            if ($user->status !== User::STATUS_PENDING_EMAIL) {
                return false;
            }
            $this->db->execute(
                'UPDATE users SET password_hash = ?, display_name_enc = ?, ordinal_number_enc = ?, profession = ?,
                    school_enc = ?, profession_request = NULL, profession_request_school_enc = NULL, profession_request_at = NULL,
                    pending_invitation_id = ?, totp_enabled = 0, totp_secret_enc = NULL, totp_last_step = NULL, updated_at = ?
                 WHERE id = ?',
                [
                    $empreinte,
                    $this->cipher->encrypt(null, 'users', 'display_name_enc', $userId, $displayName),
                    $this->cipher->encryptNullable(null, 'users', 'ordinal_number_enc', $userId, $ordinalNumber),
                    $profession,
                    $this->cipher->encryptNullable(null, 'users', 'school_enc', $userId, $school),
                    $invitationId,
                    Dates::toDb($this->clock->now()),
                    $userId,
                ]
            );
            $this->db->execute('DELETE FROM recovery_codes WHERE user_id = ?', [$userId]);
            $this->db->execute('DELETE FROM sessions WHERE user_id = ?', [$userId]);
            $this->db->execute('DELETE FROM email_verifications WHERE user_id = ? AND used_at IS NULL', [$userId]);
            $this->db->execute('DELETE FROM password_resets WHERE user_id = ? AND used_at IS NULL', [$userId]);
            return true;
        });
    }

    public function findById(string $id): ?User
    {
        if (!Uuid::isValid($id)) {
            return null;
        }
        $ligne = $this->db->fetchOne('SELECT * FROM users WHERE id = ?', [$id]);
        return $ligne === null ? null : $this->versUser($ligne);
    }

    /** 404 user_not_found si absent. */
    public function requireById(string $id): User
    {
        return $this->findById($id) ?? throw ApiException::notFound('user_not_found', 'Compte introuvable.');
    }

    /** Recherche par adresse (index aveugle de l'adresse normalisée). */
    public function findByEmail(string $email): ?User
    {
        $ligne = $this->db->fetchOne('SELECT * FROM users WHERE email_bidx = ?', [$this->blindIndex->email($email)]);
        return $ligne === null ? null : $this->versUser($ligne);
    }

    /** Signaux du pré-tri de l'inscription (codes de SignupScreening, chaîne vide : rien à signaler). */
    public function recordSignupFlags(string $userId, string $codes): void
    {
        $this->db->execute('UPDATE users SET signup_flags = ? WHERE id = ?', [substr($codes, 0, 255), $userId]);
    }

    /**
     * Adresse confirmée : avec une clé d'invitation encore valide, le compte
     * est activé et rejoint l'espace émetteur avec le rôle de la clé (décomptée).
     * Sans clé, il est activé aussitôt, ou, si les inscriptions sont validées
     * par un administrateur (accounts.require_validation), passe en attente
     * (pending_admin). Sans effet si le compte n'est plus en pending_email.
     */
    public function confirmEmail(string $userId): User
    {
        return $this->db->transaction(function () use ($userId): User {
            $user = $this->verrouiller($userId);
            if ($user->status !== User::STATUS_PENDING_EMAIL) {
                return $user;
            }
            $maintenant = Dates::toDb($this->clock->now());
            $this->db->execute(
                'UPDATE users SET email_verified_at = ?, updated_at = ? WHERE id = ?',
                [$maintenant, $maintenant, $userId]
            );
            $invitation = $user->pendingInvitationId;
            if ($invitation !== null && $this->invitations->isValidId($invitation, true)) {
                $this->activate($userId, null);
                if ($this->validationRequise) {
                    // Activé par la clé seule : pas de création d'espace tant qu'un
                    // administrateur n'a pas validé le compte.
                    $this->db->execute('UPDATE users SET invited_only = 1 WHERE id = ?', [$userId]);
                }
                $this->invitations->redeemById($invitation, $userId);
            } elseif (!$this->validationRequise) {
                // Pas de validation des inscriptions : l'adresse confirmée suffit.
                $this->activate($userId, null);
            } elseif (($domaine = $this->domainesAuto?->matching($user->email)) !== null) {
                // Adresse confirmée d'un domaine validé automatiquement (école, organisme)
                $this->activate($userId, null);
                $rattachement = $this->domainesAuto->rattacher($domaine, $userId, $user->profession);
                $this->journal?->record(null, 'user_auto_validate', 'user', $userId, ['domain' => $domaine] + ($rattachement ?? []));
            } else {
                $this->changerStatut($user, User::STATUS_PENDING_ADMIN);
            }
            $this->db->execute('UPDATE users SET pending_invitation_id = NULL WHERE id = ?', [$userId]);
            return $this->requireById($userId);
        });
    }

    /**
     * Active le compte (validation par un administrateur, clé d'invitation, ou
     * réactivation d'un compte désactivé) et crée son espace personnel s'il
     * n'existe pas.
     */
    public function activate(string $userId, ?string $validePar): User
    {
        return $this->db->transaction(function () use ($userId, $validePar): User {
            $user = $this->verrouiller($userId);
            $autres = [
                'validated_at' => $user->validatedAt ?? Dates::toDb($this->clock->now()),
                'validated_by' => $validePar,
                'status_reason_enc' => null,
            ];
            if ($validePar !== null) {
                $autres['invited_only'] = 0;
            }
            $this->changerStatut($user, User::STATUS_ACTIVE, $autres);
            $this->workspaces->createPersonal($userId);
            return $this->requireById($userId);
        });
    }

    /**
     * Un administrateur valide un compte dont l'adresse n'a jamais été confirmée
     * (pending_email) : le compte devient actif, avec son espace personnel, et
     * rejoint l'espace de sa clé d'invitation si elle vaut encore. L'adresse
     * reste non confirmée (email_verified_at nul) ; le lien du courriel, s'il
     * arrive plus tard, est sans effet.
     */
    public function activateUnconfirmed(string $userId, string $validePar): User
    {
        return $this->db->transaction(function () use ($userId, $validePar): User {
            $user = $this->verrouiller($userId);
            if ($user->status !== User::STATUS_PENDING_EMAIL) {
                throw ApiException::conflict('invalid_status_transition', 'Ce compte n\'attend plus la confirmation de son adresse.');
            }
            $this->activate($userId, $validePar);
            $invitation = $user->pendingInvitationId;
            if ($invitation !== null && $this->invitations->isValidId($invitation, true)) {
                $this->invitations->redeemById($invitation, $userId);
            }
            $this->db->execute('UPDATE users SET pending_invitation_id = NULL WHERE id = ?', [$userId]);
            return $this->requireById($userId);
        });
    }

    /**
     * Un administrateur valide un compte actif entré par une clé d'invitation :
     * la restriction « pas de création d'espace » est levée.
     */
    public function validateInvited(string $userId, string $validePar): User
    {
        return $this->db->transaction(function () use ($userId, $validePar): User {
            $user = $this->verrouiller($userId);
            if (!$user->isActive() || !$user->invitedOnly) {
                throw ApiException::conflict(
                    'invalid_status_transition',
                    'Seul un compte en attente de validation (ou désactivé) peut être validé.'
                );
            }
            $maintenant = Dates::toDb($this->clock->now());
            $this->db->execute(
                'UPDATE users SET invited_only = 0, validated_by = ?, updated_at = ? WHERE id = ?',
                [$validePar, $maintenant, $userId]
            );
            return $this->requireById($userId);
        });
    }

    /** Refuse une inscription en attente, avec un motif (chiffré). */
    public function refuse(string $userId, string $motif): User
    {
        $motif = trim($motif);
        if ($motif === '' || mb_strlen($motif) > self::MOTIF_MAX) {
            throw ApiException::validation('Motif de refus obligatoire (2000 caractères au plus).', 'reason');
        }
        return $this->db->transaction(function () use ($userId, $motif): User {
            $user = $this->verrouiller($userId);
            $this->changerStatut($user, User::STATUS_REFUSED, [
                'status_reason_enc' => $this->cipher->encrypt(null, 'users', 'status_reason_enc', $userId, $motif),
            ]);
            $this->db->execute('DELETE FROM sessions WHERE user_id = ?', [$userId]);
            return $this->requireById($userId);
        });
    }

    /**
     * Désactive un compte actif et ferme ses sessions. Refusé pour le dernier
     * administrateur actif.
     */
    public function disable(string $userId): User
    {
        return $this->db->transaction(function () use ($userId): User {
            $this->verrouillerAdministrateurs();
            $user = $this->verrouiller($userId);
            if ($user->isAdmin() && $user->isActive() && $this->compterAdministrateursActifsVerrouille() <= 1) {
                throw ApiException::conflict('last_admin', 'Impossible de désactiver le dernier administrateur actif.');
            }
            $this->changerStatut($user, User::STATUS_DISABLED);
            $this->db->execute('DELETE FROM sessions WHERE user_id = ?', [$userId]);
            return $this->requireById($userId);
        });
    }

    /**
     * Rôle de site. Donner « admin » exige un compte actif avec la double
     * authentification active ; retirer « admin » au dernier administrateur
     * actif est refusé.
     */
    public function setRole(string $userId, string $role): User
    {
        return $this->changeRole($userId, $role)[1];
    }

    /**
     * Comme setRole(), en renvoyant aussi le rôle d'avant, lu sous verrou
     * (journal d'administration) : [ancien rôle, compte].
     *
     * @return array{0: string, 1: User}
     */
    public function changeRole(string $userId, string $role): array
    {
        if (!in_array($role, [User::ROLE_USER, User::ROLE_ADMIN], true)) {
            throw ApiException::validation('Rôle inconnu.', 'role');
        }
        return $this->db->transaction(function () use ($userId, $role): array {
            $this->verrouillerAdministrateurs();
            $user = $this->verrouiller($userId);
            if ($user->role === $role) {
                return [$user->role, $user];
            }
            if ($role === User::ROLE_ADMIN) {
                if (!$user->isActive()) {
                    throw ApiException::conflict('account_not_active', 'Seul un compte actif peut devenir administrateur.');
                }
                if (!$user->totpEnabled) {
                    throw ApiException::conflict('totp_required', 'Le compte doit d\'abord activer la double authentification.');
                }
            } elseif ($user->isActive() && $this->compterAdministrateursActifsVerrouille() <= 1) {
                throw ApiException::conflict('last_admin', 'Il doit rester au moins un administrateur actif.');
            }
            $this->db->execute(
                'UPDATE users SET role = ?, updated_at = ? WHERE id = ?',
                [$role, Dates::toDb($this->clock->now()), $userId]
            );
            return [$user->role, $this->requireById($userId)];
        });
    }

    /** Vérifie et enregistre un nouveau mot de passe (règles de PasswordHasher). */
    public function updatePassword(string $userId, string $nouveau): void
    {
        $this->passwords->validate($nouveau, 'newPassword');
        $this->db->execute(
            'UPDATE users SET password_hash = ?, updated_at = ? WHERE id = ?',
            [$this->passwords->hash($nouveau), Dates::toDb($this->clock->now()), $userId]
        );
    }

    /**
     * Après une connexion réussie : date de connexion et, si l'algorithme ou
     * le coût a changé, nouvelle empreinte du mot de passe.
     */
    public function recordLogin(User $user, ?string $motDePasse): void
    {
        $maintenant = Dates::toDb($this->clock->now());
        if ($motDePasse !== null && $user->passwordHash !== null && $this->passwords->needsRehash($user->passwordHash)) {
            $this->db->execute(
                'UPDATE users SET password_hash = ?, last_login_at = ? WHERE id = ?',
                [$this->passwords->hash($motDePasse), $maintenant, $user->id]
            );
            return;
        }
        $this->db->execute('UPDATE users SET last_login_at = ? WHERE id = ?', [$maintenant, $user->id]);
    }

    /**
     * Modifie le profil (null : inchangé ; numéro d'ordre et école : chaîne vide pour effacer).
     */
    public function updateProfile(string $userId, ?string $displayName = null, ?string $profession = null, ?string $ordinalNumber = null, ?string $school = null): User
    {
        $champs = ['updated_at = ?'];
        $valeurs = [Dates::toDb($this->clock->now())];
        if ($displayName !== null) {
            $champs[] = 'display_name_enc = ?';
            $valeurs[] = $this->cipher->encrypt(null, 'users', 'display_name_enc', $userId, self::validateDisplayName($displayName));
        }
        if ($profession !== null) {
            if (!in_array($profession, User::PROFESSIONS, true)) {
                throw ApiException::validation('Profession inconnue.', 'profession');
            }
            $champs[] = 'profession = ?';
            $valeurs[] = $profession;
        }
        if ($ordinalNumber !== null) {
            $champs[] = 'ordinal_number_enc = ?';
            $valeurs[] = $this->cipher->encryptNullable(null, 'users', 'ordinal_number_enc', $userId, self::validateOrdinalNumber($ordinalNumber));
        }
        if ($school !== null) {
            $champs[] = 'school_enc = ?';
            $valeurs[] = $this->cipher->encryptNullable(null, 'users', 'school_enc', $userId, self::validateSchool($school));
        }
        $valeurs[] = $userId;
        $this->db->execute('UPDATE users SET ' . implode(', ', $champs) . ' WHERE id = ?', $valeurs);
        return $this->requireById($userId);
    }

    /**
     * Demande de changement de type de compte, décidée par un administrateur
     * (decideProfessionRequest). Le type actuel retire la demande en attente. Le type
     * enseignant exige une école : $school, sinon celle déjà déclarée (422).
     */
    public function requestProfession(string $userId, string $profession, ?string $school = null): User
    {
        if (!in_array($profession, User::PROFESSIONS, true)) {
            throw ApiException::validation('Profession inconnue.', 'profession');
        }
        $school = self::validateSchool($school);
        return $this->db->transaction(function () use ($userId, $profession, $school): User {
            $user = $this->verrouiller($userId);
            $maintenant = Dates::toDb($this->clock->now());
            if ($profession === $user->profession) {
                $this->db->execute(
                    'UPDATE users SET profession_request = NULL, profession_request_school_enc = NULL, profession_request_at = NULL, updated_at = ? WHERE id = ?',
                    [$maintenant, $userId]
                );
                return $this->requireById($userId);
            }
            if ($profession === 'enseignant' && $school === null && $user->school === null) {
                throw ApiException::validation('Indiquez votre établissement d\'enseignement.', 'school');
            }
            $this->db->execute(
                'UPDATE users SET profession_request = ?, profession_request_school_enc = ?, profession_request_at = ?, updated_at = ? WHERE id = ?',
                [
                    $profession,
                    $this->cipher->encryptNullable(null, 'users', 'profession_request_school_enc', $userId, $school),
                    $maintenant,
                    $maintenant,
                    $userId,
                ]
            );
            return $this->requireById($userId);
        });
    }

    /**
     * Décision d'un administrateur sur un changement de type de compte : accepté, le type
     * (et l'école jointe à la demande) remplace l'ancien ; dans les deux cas la demande est
     * retirée. 409 no_profession_request sans demande en attente.
     *
     * @return array{user: User, from: string, to: string}
     */
    public function decideProfessionRequest(string $userId, bool $accepter): array
    {
        return $this->db->transaction(function () use ($userId, $accepter): array {
            $user = $this->verrouiller($userId);
            $demande = $user->professionRequest
                ?? throw ApiException::conflict('no_profession_request', 'Ce compte n\'a pas de changement de type en attente.');
            $champs = ['profession_request = NULL', 'profession_request_school_enc = NULL', 'profession_request_at = NULL', 'updated_at = ?'];
            $valeurs = [Dates::toDb($this->clock->now())];
            if ($accepter) {
                $champs[] = 'profession = ?';
                $valeurs[] = $demande;
                if ($user->professionRequestSchool !== null) {
                    $champs[] = 'school_enc = ?';
                    $valeurs[] = $this->cipher->encrypt(null, 'users', 'school_enc', $userId, $user->professionRequestSchool);
                }
            }
            $valeurs[] = $userId;
            $this->db->execute('UPDATE users SET ' . implode(', ', $champs) . ' WHERE id = ?', $valeurs);
            return ['user' => $this->requireById($userId), 'from' => $user->profession, 'to' => $demande];
        });
    }

    /**
     * Comptes actifs qui demandent un changement de type, les plus anciennes demandes d'abord.
     *
     * @return list<User>
     */
    public function listProfessionRequests(int $limite = 100, int $decalage = 0): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT * FROM users WHERE profession_request IS NOT NULL ORDER BY profession_request_at, id LIMIT ? OFFSET ?',
            [max(1, min($limite, 500)), max(0, $decalage)]
        );
        return array_map(fn (array $l): User => $this->versUser($l), $lignes);
    }

    /** Motif de refus déchiffré (null si aucun). */
    /**
     * Note l'acceptation des conditions d'utilisation (version publiée, VetNutri\Legal\Terms).
     */
    public function recordTermsAcceptance(string $userId, string $version): User
    {
        $maintenant = Dates::toDb($this->clock->now());
        $this->db->execute(
            'UPDATE users SET terms_version = ?, terms_accepted_at = ?, updated_at = ? WHERE id = ?',
            [$version, $maintenant, $maintenant, $userId]
        );
        return $this->requireById($userId);
    }

    public function statusReason(string $userId): ?string
    {
        $valeur = $this->db->fetchValue('SELECT status_reason_enc FROM users WHERE id = ?', [$userId]);
        return $valeur === null ? null : $this->cipher->decrypt(null, 'users', 'status_reason_enc', $userId, (string) $valeur);
    }

    /**
     * Comptes d'un statut, du plus ancien au plus récent (file de validation).
     *
     * @return list<User>
     */
    public function listByStatus(string $statut, int $limite = 100, int $decalage = 0): array
    {
        if (!array_key_exists($statut, self::TRANSITIONS)) {
            throw ApiException::validation('Statut inconnu.', 'status');
        }
        $lignes = $this->db->fetchAll(
            'SELECT * FROM users WHERE status = ? ORDER BY created_at, id LIMIT ? OFFSET ?',
            [$statut, max(1, min($limite, 500)), max(0, $decalage)]
        );
        return array_map(fn (array $l): User => $this->versUser($l), $lignes);
    }

    public function countActiveAdmins(): int
    {
        return (int) $this->db->fetchValue("SELECT COUNT(*) FROM users WHERE role = 'admin' AND status = 'active'");
    }

    /**
     * Supprime les comptes jamais validés (pending_email, pending_admin) créés
     * il y a plus de $jours jours (minimisation RGPD ; tâche planifiée).
     */
    public function deleteStaleUnvalidated(int $jours = 30): int
    {
        return $this->db->execute(
            "DELETE FROM users WHERE status IN ('pending_email', 'pending_admin') AND created_at < ?",
            [Dates::toDb($this->clock->now()->modify('-' . $jours . ' days'))]
        );
    }

    /** @param array<string, mixed> $autres colonnes à écrire avec le statut */
    private function changerStatut(User $user, string $nouveau, array $autres = []): void
    {
        if (!in_array($nouveau, self::TRANSITIONS[$user->status] ?? [], true)) {
            throw ApiException::conflict(
                'invalid_status_transition',
                sprintf('Changement de statut impossible (%s → %s).', $user->status, $nouveau)
            );
        }
        $champs = ['status = ?', 'updated_at = ?'];
        $valeurs = [$nouveau, Dates::toDb($this->clock->now())];
        foreach ($autres as $colonne => $valeur) {
            $champs[] = $colonne . ' = ?';
            $valeurs[] = $valeur;
        }
        $valeurs[] = $user->id;
        $this->db->execute('UPDATE users SET ' . implode(', ', $champs) . ' WHERE id = ?', $valeurs);
    }

    private function verrouiller(string $userId): User
    {
        if (!Uuid::isValid($userId)) {
            throw ApiException::notFound('user_not_found', 'Compte introuvable.');
        }
        $ligne = $this->db->fetchOne('SELECT * FROM users WHERE id = ? FOR UPDATE', [$userId])
            ?? throw ApiException::notFound('user_not_found', 'Compte introuvable.');
        return $this->versUser($ligne);
    }

    /**
     * Nombre d'administrateurs actifs par une lecture VERROUILLANTE : elle voit
     * la dernière version validée des lignes. Une lecture ordinaire relirait
     * l'instantané de la transaction (REPEATABLE READ), qui peut dater
     * d'avant les verrous : deux rétrogradations simultanées compteraient
     * alors chacune deux administrateurs et n'en laisseraient aucun.
     */
    private function compterAdministrateursActifsVerrouille(): int
    {
        return (int) $this->db->fetchValue("SELECT COUNT(*) FROM users WHERE role = 'admin' AND status = 'active' FOR UPDATE");
    }

    /** Sérialise les changements touchant les administrateurs (règle du dernier admin). */
    private function verrouillerAdministrateurs(): void
    {
        $this->db->fetchAll("SELECT id FROM users WHERE role = 'admin' FOR UPDATE");
    }

    /** @param array<string, mixed> $l */
    private function versUser(array $l): User
    {
        $id = (string) $l['id'];
        $date = static fn (mixed $v): ?string => $v === null ? null : (string) $v;
        return new User(
            $id,
            $this->cipher->decrypt(null, 'users', 'email_enc', $id, (string) $l['email_enc']),
            $this->cipher->decrypt(null, 'users', 'display_name_enc', $id, (string) $l['display_name_enc']),
            $this->cipher->decryptNullable(null, 'users', 'ordinal_number_enc', $id, $date($l['ordinal_number_enc'])),
            (string) $l['profession'],
            (string) $l['status'],
            (string) $l['role'],
            (bool) $l['totp_enabled'],
            $date($l['password_hash']),
            $date($l['pending_invitation_id']),
            (string) $l['created_at'],
            $date($l['email_verified_at']),
            $date($l['validated_at']),
            $date($l['last_login_at']),
            $date($l['terms_version'] ?? null),
            $date($l['terms_accepted_at'] ?? null),
            (bool) ($l['invited_only'] ?? false),
            $this->cipher->decryptNullable(null, 'users', 'school_enc', $id, $date($l['school_enc'] ?? null)),
            $date($l['profession_request'] ?? null),
            $this->cipher->decryptNullable(null, 'users', 'profession_request_school_enc', $id, $date($l['profession_request_school_enc'] ?? null)),
            $date($l['profession_request_at'] ?? null),
            $date($l['signup_flags'] ?? null),
        );
    }

    private static function validerEmail(string $email): string
    {
        $email = trim($email);
        if (strlen($email) > 254 || filter_var($email, FILTER_VALIDATE_EMAIL) === false) {
            throw ApiException::validation('Adresse de courriel invalide.', 'email');
        }
        return $email;
    }

    /**
     * Nom affiché : obligatoire, 200 caractères au plus, une seule ligne.
     * Public : l'inscription valide AVANT de chercher l'adresse (une erreur
     * ne doit pas dépendre de l'existence du compte).
     */
    public static function validateDisplayName(string $nom): string
    {
        $nom = trim($nom);
        if ($nom === '' || mb_strlen($nom) > self::NOM_MAX) {
            throw ApiException::validation('Nom obligatoire (200 caractères au plus).', 'displayName');
        }
        if (!self::texteSurUneLigne($nom)) {
            throw ApiException::validation('Le nom ne doit contenir ni saut de ligne ni caractère de contrôle.', 'displayName');
        }
        return $nom;
    }

    /** Numéro d'ordre facultatif (null ou vide : aucun), 50 caractères au plus, une seule ligne. */
    /** École déclarée : une ligne de 200 caractères au plus ; vide ou null → null. */
    public static function validateSchool(?string $ecole): ?string
    {
        if ($ecole === null) {
            return null;
        }
        $ecole = trim($ecole);
        if ($ecole === '') {
            return null;
        }
        if (mb_strlen($ecole) > self::NOM_MAX) {
            throw ApiException::validation('Nom de l\'établissement trop long.', 'school');
        }
        if (!self::texteSurUneLigne($ecole)) {
            throw ApiException::validation('Le nom de l\'établissement ne doit contenir ni saut de ligne ni caractère de contrôle.', 'school');
        }
        return $ecole;
    }

    public static function validateOrdinalNumber(?string $numero): ?string
    {
        if ($numero === null) {
            return null;
        }
        $numero = trim($numero);
        if ($numero === '') {
            return null;
        }
        if (mb_strlen($numero) > self::NUMERO_ORDRE_MAX) {
            throw ApiException::validation('Numéro d\'ordre trop long.', 'ordinalNumber');
        }
        if (!self::texteSurUneLigne($numero)) {
            throw ApiException::validation('Le numéro d\'ordre ne doit contenir ni saut de ligne ni caractère de contrôle.', 'ordinalNumber');
        }
        return $numero;
    }

    /**
     * Vrai si le texte est de l'UTF-8 valide sans caractère de contrôle
     * (\r, \n, tabulation…), séparateur de ligne ou de paragraphe Unicode,
     * ni contrôle de direction (U+202A–U+202E, U+2066–U+2069) : ces textes
     * sont repris dans des courriels et des écrans.
     */
    private static function texteSurUneLigne(string $texte): bool
    {
        return preg_match('/[\p{Cc}\p{Zl}\p{Zp}\x{202A}-\x{202E}\x{2066}-\x{2069}]/u', $texte) === 0;
    }
}
