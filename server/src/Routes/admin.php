<?php

declare(strict_types=1);

/*
 * Administration du site (rôle admin ET session validée par TOTP : option
 * AUTH_ADMIN, sinon 403 avant même le contrôleur).
 *
 *   GET  /admin/accounts?status=pending_admin   file des comptes (par statut ; all : tous)
 *   POST /admin/accounts/{id}/validate          valide (ou réactive un compte désactivé)
 *   POST /admin/accounts/{id}/refuse {reason}   refuse une inscription en attente
 *   POST /admin/users/{id}/role {role}          rôle de site : user | admin
 *   POST /admin/users/{id}/disable              désactive un compte
 *   POST /admin/users/{id}/totp/reset           réinitialise la double authentification
 *                                               d'un compte non administrateur
 *   GET  /admin/log?before=&target=             journal des actions d'administration, avec les noms relus
 *   GET  /admin/stats?months=12                 pilotage et statistiques (nombres seulement)
 *   GET  /admin/accounts/{id}                   fiche d'un compte : organisations, écoles, sessions, historique
 *   POST /admin/users/{id}/sessions/close       ferme les sessions ouvertes d'un compte
 *   GET  /admin/invitations                     toutes les clés d'invitation et leurs utilisations
 *   POST /admin/invitations/{id}/revoke         révoque une clé
 *   (cabinets et écoles, état du serveur : routes admin_organisations.php et admin_server.php)
 *   GET  /admin/workspace-requests?status=pending   demandes de création d'une organisation
 *   POST /admin/workspace-requests/{id}/accept      accepte : crée le cabinet ou l'école
 *   POST /admin/workspace-requests/{id}/refuse {reason}  refuse avec un motif
 *   GET    /admin/auto-domains                  domaines validés automatiquement {domains, organisations}
 *   POST   /admin/auto-domains {domain, note?, workspaceId?, memberRole?}
 *                                               ajoute un domaine (ou change sa note et son organisation)
 *   DELETE /admin/auto-domains/{domain}         retire un domaine
 *
 * Chaque modification est inscrite dans admin_log, dans la même transaction
 * que l'action : pas d'action sans trace. Le journal ne contient que des
 * identifiants techniques et des statuts/rôles (jamais d'adresse, de nom ni
 * le motif d'un refus). Les courriels partent après la transaction ; un échec
 * d'envoi est journalisé sans annuler l'action.
 */

use VetNutri\Admin\SiteStatistics;
use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Router;
use VetNutri\Mail\Message;
use VetNutri\Support\Log;
use VetNutri\Support\Uuid;
use VetNutri\User\User;
use VetNutri\Workspace\WorkspaceRequests;
use VetNutri\Workspace\WorkspaceType;

return static function (Router $r): void {
    $admin = ['auth' => Router::AUTH_ADMIN];

    /** Entier positif de la chaîne de requête, borné ; défaut si absent. */
    $entierRequete = static function (Request $req, string $nom, int $defaut, int $min, int $max): int {
        $valeur = $req->query($nom);
        if ($valeur === null || $valeur === '') {
            return $defaut;
        }
        if (!preg_match('/^\d{1,9}$/', $valeur)) {
            throw ApiException::validation(sprintf('Le paramètre « %s » doit être un entier.', $nom), $nom);
        }
        return max($min, min((int) $valeur, $max));
    };

    /** Statut du compte relu sous verrou (dans la transaction de l'action). */
    $statutVerrouille = static function (App $app, string $userId): string {
        if (!Uuid::isValid($userId)) {
            throw ApiException::notFound('user_not_found', 'Compte introuvable.');
        }
        $statut = $app->db()->fetchValue('SELECT status FROM users WHERE id = ? FOR UPDATE', [$userId]);
        if ($statut === null) {
            throw ApiException::notFound('user_not_found', 'Compte introuvable.');
        }
        return (string) $statut;
    };

    $envoyer = static function (App $app, Message $message, string $nature): void {
        try {
            $app->mailer()->send($message);
        } catch (\RuntimeException $e) {
            Log::warning('administration : courriel « ' . $nature . ' » non envoyé (' . $e::class . ')');
        }
    };

    $r->get('/admin/accounts', static function (Request $req, App $app) use ($entierRequete): array {
        $statut = $req->query('status') ?? User::STATUS_PENDING_ADMIN;
        $comptes = $app->users()->listByStatus(
            $statut,
            $entierRequete($req, 'limit', 100, 1, 500),
            $entierRequete($req, 'offset', 0, 0, PHP_INT_MAX),
        );
        return [
            'status' => $statut,
            // screening : pré-tri de l'inscription, pour l'administrateur seulement.
            // caseInvite : un cas adressé à cette adresse attend le compte (invitation d'un confrère) ;
            // autoDomain : domaine qui a validé le compte sans administrateur.
            'accounts' => array_map(
                static function (User $u) use ($app): array {
                    $invite = $app->db()->fetchValue(
                        'SELECT 1 FROM shared_case_invites i JOIN users u ON u.email_bidx = i.email_bidx WHERE u.id = ? LIMIT 1',
                        [$u->id]
                    );
                    $journal = $app->db()->fetchValue(
                        "SELECT details FROM admin_log WHERE action = 'user_auto_validate' AND target_id = ? ORDER BY id DESC LIMIT 1",
                        [$u->id]
                    );
                    $details = is_string($journal) ? json_decode($journal, true) : null;
                    return $u->toArray() + [
                        'screening' => \VetNutri\Auth\SignupScreening::describe($u->signupFlags),
                        'caseInvite' => $invite !== null && $invite !== false,
                        'autoDomain' => is_array($details) && is_string($details['domain'] ?? null) ? $details['domain'] : null,
                    ];
                },
                $comptes
            ),
        ];
    }, $admin);

    $r->post('/admin/accounts/{id}/validate', static function (Request $req, App $app) use ($statutVerrouille, $envoyer): array {
        $adminId = $req->requireUser()->id;
        $cibleId = $req->param('id');
        $sansCourriel = $req->body() !== '' && ($req->json()['withoutEmail'] ?? null) === true;
        $compte = $app->db()->transaction(static function () use ($app, $adminId, $cibleId, $statutVerrouille, $sansCourriel): User {
            $avant = $statutVerrouille($app, $cibleId);
            // Compte actif entré par une clé d'invitation : la validation lève
            // la restriction (création d'espace), sans changer le statut.
            if ($avant === User::STATUS_ACTIVE && $app->users()->requireById($cibleId)->invitedOnly) {
                $compte = $app->users()->validateInvited($cibleId, $adminId);
                $app->adminLog()->record($adminId, 'account_validate', 'user', $cibleId, [
                    'from' => $avant,
                    'to' => User::STATUS_ACTIVE,
                    'invitedOnly' => false,
                ]);
                return $compte;
            }
            // Compte qui n'a pas confirmé son adresse (courriel jamais reçu…) : validable
            // seulement à la demande expresse de l'administrateur (withoutEmail), car
            // rien ne prouve alors que l'adresse appartient au demandeur. L'adresse
            // reste notée « non confirmée ».
            if ($avant === User::STATUS_PENDING_EMAIL && $sansCourriel) {
                $compte = $app->users()->activateUnconfirmed($cibleId, $adminId);
                $app->adminLog()->record($adminId, 'account_validate', 'user', $cibleId, [
                    'from' => $avant,
                    'to' => User::STATUS_ACTIVE,
                    'emailConfirmed' => false,
                ]);
                return $compte;
            }
            if ($avant !== User::STATUS_PENDING_ADMIN && $avant !== User::STATUS_DISABLED) {
                throw ApiException::conflict(
                    'invalid_status_transition',
                    'Seul un compte en attente de validation (ou désactivé) peut être validé.'
                );
            }
            $compte = $app->users()->activate($cibleId, $adminId);
            $app->adminLog()->record($adminId, 'account_validate', 'user', $cibleId, [
                'from' => $avant,
                'to' => User::STATUS_ACTIVE,
            ]);
            return $compte;
        });
        // Adresse jamais confirmée : le courriel n'appelle pas la personne par le nom saisi.
        $nom = $compte->emailVerifiedAt === null ? null : $compte->displayName;
        $envoyer($app, $app->mailTemplates()->accountValidated($compte->email, $nom), 'compte validé');
        return ['account' => $compte->toArray()];
    }, $admin);

    $r->post('/admin/accounts/{id}/refuse', static function (Request $req, App $app) use ($statutVerrouille, $envoyer): array {
        $adminId = $req->requireUser()->id;
        $cibleId = $req->param('id');
        $motif = (string) $req->string('reason', true, 2000);
        $compte = $app->db()->transaction(static function () use ($app, $adminId, $cibleId, $motif, $statutVerrouille): User {
            $avant = $statutVerrouille($app, $cibleId);
            $compte = $app->users()->refuse($cibleId, $motif);
            // Le motif (texte libre, éventuellement personnel) n'est pas journalisé.
            $app->adminLog()->record($adminId, 'account_refuse', 'user', $cibleId, [
                'from' => $avant,
                'to' => User::STATUS_REFUSED,
            ]);
            return $compte;
        });
        $envoyer($app, $app->mailTemplates()->accountRefused($compte->email, $compte->displayName, $motif), 'inscription refusée');
        return ['account' => $compte->toArray()];
    }, $admin);

    // Changements de type de compte demandés par leur titulaire.
    $r->get('/admin/profession-requests', static function (Request $req, App $app) use ($entierRequete): array {
        $comptes = $app->users()->listProfessionRequests(
            $entierRequete($req, 'limit', 100, 1, 500),
            $entierRequete($req, 'offset', 0, 0, PHP_INT_MAX),
        );
        return ['accounts' => array_map(static fn (User $u): array => $u->toArray(), $comptes)];
    }, $admin);

    $r->post('/admin/accounts/{id}/profession', static function (Request $req, App $app) use ($envoyer): array {
        $adminId = $req->requireUser()->id;
        $cibleId = $req->param('id');
        $accepter = $req->json()['accept'] ?? null;
        if (!is_bool($accepter)) {
            throw ApiException::validation('Le champ « accept » (vrai ou faux) est obligatoire.', 'accept');
        }
        $resultat = $app->db()->transaction(static function () use ($app, $adminId, $cibleId, $accepter): array {
            $resultat = $app->users()->decideProfessionRequest($cibleId, $accepter);
            $app->adminLog()->record($adminId, $accepter ? 'profession_accept' : 'profession_refuse', 'user', $cibleId, [
                'from' => $resultat['from'],
                'to' => $resultat['to'],
            ]);
            return $resultat;
        });
        $compte = $resultat['user'];
        $envoyer($app, $app->mailTemplates()->professionDecision($compte->email, $compte->displayName, $accepter), 'type de compte');
        return ['account' => $compte->toArray()];
    }, $admin);

    $r->post('/admin/users/{id}/role', static function (Request $req, App $app): array {
        $adminId = $req->requireUser()->id;
        $cibleId = $req->param('id');
        $role = (string) $req->enum('role', [User::ROLE_USER, User::ROLE_ADMIN]);
        $compte = $app->db()->transaction(static function () use ($app, $adminId, $cibleId, $role): User {
            // Rôle d'avant lu SOUS VERROU par changeRole : aucune lecture
            // ordinaire avant les verrous (elle figerait l'instantané de la
            // transaction, voir UserRepository::compterAdministrateursActifsVerrouille).
            [$avant, $compte] = $app->users()->changeRole($cibleId, $role);
            if ($avant !== $compte->role) {
                $app->adminLog()->record($adminId, 'user_role', 'user', $cibleId, [
                    'from' => $avant,
                    'to' => $compte->role,
                ]);
            }
            return $compte;
        });
        return ['user' => $compte->toArray()];
    }, $admin);

    $r->post('/admin/users/{id}/disable', static function (Request $req, App $app): array {
        $adminId = $req->requireUser()->id;
        $cibleId = $req->param('id');
        $compte = $app->db()->transaction(static function () use ($app, $adminId, $cibleId): User {
            // disable() prend tous les verrous, dans l'ordre administrateurs
            // puis cible, comme setRole() : verrouiller la cible ici d'abord
            // croiserait l'ordre et provoquerait un interblocage entre deux
            // désactivations simultanées. Seul un compte actif se désactive :
            // le statut d'avant est donc « active ».
            $compte = $app->users()->disable($cibleId);
            $app->adminLog()->record($adminId, 'user_disable', 'user', $cibleId, [
                'from' => User::STATUS_ACTIVE,
                'to' => User::STATUS_DISABLED,
            ]);
            return $compte;
        });
        return ['user' => $compte->toArray()];
    }, $admin);

    // Compte qui a perdu son application d'authentification et ses codes de
    // secours (ou dont la double authentification a été activée par un tiers
    // depuis une session volée) : sur demande vérifiée hors ligne, un
    // administrateur la réinitialise. Refusé pour un administrateur (elle lui
    // est obligatoire). Les sessions du compte sont fermées et il est prévenu.
    $r->post('/admin/users/{id}/totp/reset', static function (Request $req, App $app) use ($envoyer): array {
        $adminId = $req->requireUser()->id;
        $cibleId = $req->param('id');
        if (!Uuid::isValid($cibleId)) {
            throw ApiException::notFound('user_not_found', 'Compte introuvable.');
        }
        $compte = $app->db()->transaction(static function () use ($app, $adminId, $cibleId): User {
            $ligne = $app->db()->fetchOne('SELECT role, totp_enabled FROM users WHERE id = ? FOR UPDATE', [$cibleId])
                ?? throw ApiException::notFound('user_not_found', 'Compte introuvable.');
            if ($ligne['role'] === User::ROLE_ADMIN) {
                throw ApiException::forbidden('totp_required_for_admin', 'La double authentification est obligatoire pour un administrateur.');
            }
            if (!(bool) $ligne['totp_enabled']) {
                throw ApiException::conflict('totp_not_enabled', 'La double authentification n\'est pas active sur ce compte.');
            }
            $app->twoFactor()->disable($cibleId);
            $app->sessions()->destroyAllForUser($cibleId);
            $app->adminLog()->record($adminId, 'user_totp_reset', 'user', $cibleId);
            return $app->users()->requireById($cibleId);
        });
        $envoyer($app, $app->mailTemplates()->totpReset($compte->email, $compte->displayName), 'double authentification réinitialisée');
        return ['user' => $compte->toArray()];
    }, $admin);

    // Fiche d'un compte, pour répondre à son titulaire : où il est membre, ses sessions ouvertes, ce
    // que l'administration a fait sur lui. Rien du contenu de ses espaces.
    $r->get('/admin/accounts/{id}', static function (Request $req, App $app): array {
        $compte = $app->users()->requireById($req->param('id'));
        $organisations = array_values(array_filter(
            $app->workspaces()->listForUser($compte->id),
            static fn (array $e): bool => $e['type'] !== WorkspaceType::PERSONAL
        ));
        $sessions = $app->sessions()->openForUser($compte->id);
        return [
            'account' => $compte->toArray(),
            'workspaces' => array_map(
                static fn (array $e): array => ['id' => $e['id'], 'type' => $e['type'], 'name' => $e['name'], 'role' => $e['role']],
                $organisations
            ),
            'schools' => array_map(
                static fn (array $e): array => ['id' => $e['workspaceId'], 'name' => $e['name'], 'enrolledAt' => $e['enrolledAt']],
                $app->schoolStudents()->schoolsOf($compte->id)
            ),
            'sessions' => $sessions,
            'log' => $app->adminLog()->withNames($app->adminLog()->list(50, null, $compte->id)),
        ];
    }, $admin);

    // Appareil perdu ou session suspecte : le compte devra se reconnecter partout. Ses propres
    // sessions : toutes sauf celle-ci.
    $r->post('/admin/users/{id}/sessions/close', static function (Request $req, App $app): array {
        $adminId = $req->requireUser()->id;
        $cible = $app->users()->requireById($req->param('id'));
        $fermees = $app->db()->transaction(static function () use ($app, $req, $adminId, $cible): int {
            $fermees = $app->sessions()->destroyAllForUser($cible->id, $cible->id === $adminId ? $req->session()?->id : null);
            $app->adminLog()->record($adminId, 'user_sessions_close', 'user', $cible->id, ['count' => $fermees]);
            return $fermees;
        });
        return ['closed' => $fermees];
    }, $admin);

    $r->get('/admin/log', static function (Request $req, App $app) use ($entierRequete): array {
        $avant = $req->query('before');
        $cible = $req->query('target');
        if ($cible !== null && $cible !== '' && !Uuid::isValid($cible)) {
            throw ApiException::validation('Le paramètre « target » doit être un identifiant.', 'target');
        }
        return ['entries' => $app->adminLog()->withNames($app->adminLog()->list(
            $entierRequete($req, 'limit', 100, 1, 500),
            $avant === null || $avant === '' ? null : $entierRequete($req, 'before', 0, 1, PHP_INT_MAX),
            $cible === '' ? null : $cible,
        ))];
    }, $admin);

    // Pilotage : files d'attente de l'administration et statistiques d'usage.
    // Des nombres seulement (voir SiteStatistics) ; une lecture n'est pas journalisée.
    $r->get('/admin/stats', static function (Request $req, App $app) use ($entierRequete): array {
        return $app->siteStatistics()->summary(
            $entierRequete($req, 'months', SiteStatistics::MOIS_DEFAUT, 1, SiteStatistics::MOIS_MAX)
        );
    }, $admin);

    // Domaines validés automatiquement : une inscription dont l'adresse confirmée en est
    // devient active sans attendre (User\AutoValidatedDomains).
    $r->get('/admin/auto-domains', static function (Request $req, App $app): array {
        return ['domains' => $app->autoValidatedDomains()->list(), 'organisations' => $app->autoValidatedDomains()->organisations()];
    }, $admin);

    $r->post('/admin/auto-domains', static function (Request $req, App $app): array {
        $adminId = $req->requireUser()->id;
        $corps = $req->json();
        $saisie = $corps['domain'] ?? null;
        $note = $corps['note'] ?? null;
        $espace = $corps['workspaceId'] ?? null;
        $role = $corps['memberRole'] ?? null;
        if (!is_string($saisie) || ($note !== null && !is_string($note))) {
            throw ApiException::validation('Domaine attendu.', 'domain');
        }
        if (($espace !== null && (!is_string($espace) || !Uuid::isValid($espace))) || ($role !== null && !is_string($role))) {
            throw ApiException::validation('Organisation ou rôle invalide.', 'workspaceId');
        }
        $app->db()->transaction(static function () use ($app, $adminId, $saisie, $note, $espace, $role): void {
            $domaine = $app->autoValidatedDomains()->add($saisie, $note, $adminId, $espace, $role);
            $app->adminLog()->record($adminId, 'auto_domain_add', 'domain', null, ['domain' => $domaine, 'workspaceId' => $espace, 'memberRole' => $espace === null ? null : $role]);
        });
        return ['domains' => $app->autoValidatedDomains()->list()];
    }, $admin);

    $r->delete('/admin/auto-domains/{domain}', static function (Request $req, App $app): array {
        $adminId = $req->requireUser()->id;
        $saisie = $req->param('domain');
        $app->db()->transaction(static function () use ($app, $adminId, $saisie): void {
            if (!$app->autoValidatedDomains()->remove($saisie)) {
                throw ApiException::notFound('domain_not_found', 'Domaine introuvable.');
            }
            $app->adminLog()->record($adminId, 'auto_domain_remove', 'domain', null, ['domain' => strtolower($saisie)]);
        });
        return ['domains' => $app->autoValidatedDomains()->list()];
    }, $admin);

    $r->get('/admin/invitations', static function (Request $req, App $app) use ($entierRequete): array {
        $cles = $app->invitations()->listAll(
            $entierRequete($req, 'limit', 200, 1, 1000),
            $entierRequete($req, 'offset', 0, 0, PHP_INT_MAX),
        );
        // Type et nom de l'espace émetteur (déchiffrés), une lecture par espace.
        $espaces = [];
        foreach ($cles as $i => $cle) {
            $id = (string) $cle['workspaceId'];
            $espaces[$id] ??= $app->workspaces()->find($id);
            $cles[$i]['workspace'] = $espaces[$id] === null ? null : [
                'id' => $id,
                'type' => $espaces[$id]['type'],
                'name' => $espaces[$id]['name'],
            ];
        }
        return ['invitations' => $cles];
    }, $admin);

    $r->post('/admin/invitations/{id}/revoke', static function (Request $req, App $app): array {
        $adminId = $req->requireUser()->id;
        $cleId = $req->param('id');
        $app->db()->transaction(static function () use ($app, $adminId, $cleId): void {
            $espace = $app->invitations()->revokeBySite($cleId, $adminId);
            $app->adminLog()->record($adminId, 'invitation_revoke', 'invitation', $cleId, ['workspaceId' => $espace]);
        });
        return ['revoked' => true];
    }, $admin);

    $r->get('/admin/workspace-requests', static function (Request $req, App $app) use ($entierRequete): array {
        $statut = $req->query('status') ?? WorkspaceRequests::PENDING;
        return [
            'status' => $statut,
            'requests' => $app->workspaceRequests()->listByStatus(
                $statut,
                $entierRequete($req, 'limit', 100, 1, 500),
                $entierRequete($req, 'offset', 0, 0, PHP_INT_MAX),
            ),
        ];
    }, $admin);

    $r->post('/admin/workspace-requests/{id}/accept', static function (Request $req, App $app) use ($envoyer): array {
        $demande = $app->workspaceRequests()->accept($req->requireUser()->id, $req->param('id'));
        $demandeur = $app->users()->findById((string) $demande['userId']);
        if ($demandeur !== null) {
            $envoyer(
                $app,
                $app->mailTemplates()->workspaceRequestAccepted($demandeur->email, $demandeur->displayName, (string) $demande['name']),
                'organisation acceptée'
            );
        }
        return ['request' => $demande];
    }, $admin);

    $r->post('/admin/workspace-requests/{id}/refuse', static function (Request $req, App $app) use ($envoyer): array {
        $motif = (string) $req->string('reason', true, 2000);
        $demande = $app->workspaceRequests()->refuse($req->requireUser()->id, $req->param('id'), $motif);
        $demandeur = $app->users()->findById((string) $demande['userId']);
        if ($demandeur !== null) {
            $envoyer(
                $app,
                $app->mailTemplates()->workspaceRequestRefused($demandeur->email, $demandeur->displayName, (string) $demande['name'], $motif),
                'organisation refusée'
            );
        }
        return ['request' => $demande];
    }, $admin);
};
