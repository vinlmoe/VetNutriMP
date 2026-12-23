# Serveur VetNutri (API PHP)

API JSON de la version web et de la synchronisation des applications installées
(étude : `docs/ETUDE_HEBERGEMENT_WEB_2026-12-13.tex`). Cible : hébergement mutualisé
**OVH Pro**, PHP 8.2 ou plus récent, MySQL/MariaDB, déploiement par SFTP.

**Aucune dépendance d'exécution** : PHP standard et les extensions `pdo_mysql`, `sodium`,
`mbstring`, `openssl`. Composer ne sert qu'au développement (PHPUnit) ; `vendor/` n'est
jamais déployé.

## Arborescence

```
server/
├── .htaccess            refuse tout si ce dossier était exposé par erreur
├── public/              racine web (OVH : le dossier du site pointe ici)
│   ├── index.php        contrôleur frontal de /api/v1/*
│   ├── cgu.html, confidentialite.html   conditions d'utilisation et confidentialité (français)
│   ├── terms.html, privacy.html         mêmes textes en anglais
│   └── .htaccess        réécriture, HTTPS, en-têtes de sécurité (CSP du site), cache, type wasm, compression
├── bootstrap.php        chargeur PSR-4 maison (VetNutri\ → src/)
├── config/
│   └── config.sample.php   modèle (le vrai config.php est ignoré par Git)
├── src/                 code (espace de noms VetNutri\)
│   ├── App.php          conteneur des services (injection manuelle)
│   ├── Config.php
│   ├── Http/            Request, Response, Router, Kernel, ApiException
│   ├── Routes/          UN fichier de routes par module, chargé automatiquement
│   ├── Db/              Database (PDO), Migrator
│   ├── Crypto/          KeyRing, FieldCipher, BlindIndex, MasterKey
│   ├── Auth/            SessionManager, PasswordHasher, Totp, TwoFactor, RateLimiter, OneTimeTokens
│   ├── User/            User, UserRepository, AccountService (export et suppression du compte)
│   ├── Legal/           Terms (version des conditions d'utilisation et adresses des pages)
│   ├── Workspace/       WorkspaceService, Access, InvitationService, Revisions, Role
│   ├── Sync/            SyncService (GET/POST …/sync), RowCodec (format d'échange d'une ligne)
│   ├── Catalog/         CatalogImporter (import de la base partagée), CatalogSnapshots
│   │                    (instantanés gzip), JsonStreamReader (lecture JSON en flux),
│   │                    ReservedIds (identifiants réservés à la base partagée),
│   │                    Fiches (fiche versionnée : format, copie, comparaison), Citations,
│   │                    Proposals (propositions, changements en attente), CatalogPublisher,
│   │                    CatalogGroups (groupes, partages), GroupVisibility (fiches lisibles
│   │                    par un autre espace), GroupCatalog (fiches de groupe, duplication)
│   ├── Exam/            ExamService (examens, remises, notes), SchoolStudents (étudiants d'une école)
│   ├── Research/        ResearchConsents (accord), ResearchOptOuts (opposition par animal),
│   │                    Anonymizer (règles), ResearchExporter, ResearchCommand (extraction)
│   ├── Admin/           AdminLog, AdminBootstrap (premier administrateur)
│   ├── Mail/            Mailer (mail() d'OVH, mémoire), MailTemplates
│   ├── Maintenance/     Purger (tâche planifiée)
│   ├── Schema/          DataSchema (règles), RoomSchemaConverter (schéma Room → SQL),
│   │                    RoomTables (métadonnées des tables synchronisées, générées)
│   └── Support/         Clock, Dates, Uuid, Tokens, Log
├── migrations/          NNNN_nom.sql (0003 : générée depuis le schéma Room ; 0004 à 0012 : à la main)
├── bin/                 ligne de commande : migrate.php, cron.php, genkey.php,
│                        make-admin.php, import-catalog.php, research-export.php,
│                        generate-data-schema.php (développement)
├── var/catalog/         instantanés du catalogue par défaut (créé à la demande, ignoré par Git)
├── var/research/        jeux de données anonymisés par défaut (mode 0600, ignoré par Git)
├── docs/
│   └── schema-donnees.md   décisions du schéma des données (migrations 0003 à 0006)
└── tests/               PHPUnit (Unit/ sans base, Integration/ avec base)
```

## Conventions de l'API

- Préfixe `/api/v1`, corps JSON (objet), réponses JSON en UTF-8. Toute requête
  autre que GET qui a un corps doit le déclarer `Content-Type: application/json`
  (sinon 415 `unsupported_media_type`) : un formulaire HTML d'un autre site ne peut pas
  envoyer ce type sans prévérification CORS, ce qui ferme la porte au « login CSRF »
  sur les routes publiques. Une écriture marquée `Sec-Fetch-Site: cross-site` par le
  navigateur est refusée (403 `cross_site_request`).
- Erreur : `{"error": "code_machine", "message": "texte en français"}` avec le bon code
  HTTP (400 `invalid_json`, 401 `unauthenticated`, 403, 404, 405, 409, 415, 422
  `validation_error` + `field`, 429 `too_many_requests` + `Retry-After`, 500
  `internal_error` sans aucun détail hors mode debug).
- Identifiants UUID v4 (`CHAR(36)`), dates ISO 8601 UTC (`2026-12-13T12:00:00Z`).
- Session : cookie `__Host-vn_session` (HttpOnly, Secure, SameSite=Strict, Path=/),
  24 h d'inactivité, 7 jours au plus (`session.*`). Application installée (`remember: true` à la connexion, sans
  en-tête `Origin`) : session durable, 30 jours sans usage et 90 au plus (migration 0016) ; son second
  facteur ne vaut que 12 h.
- Toute requête autre que GET exige l'en-tête `X-CSRF-Token` égal au jeton de la
  session, sauf les routes publiques déclarées `'csrf' => false` (register, login,
  verify-email, password/forgot, password/reset).
- Requêtes préparées PDO uniquement. Jamais de donnée personnelle ni de secret dans
  un journal.

## Comptes et connexion : règles de sécurité

- **Inscription** : réponse identique que l'adresse ait un compte ou non. Si l'adresse
  appartient à un compte jamais confirmé (`pending_email`), la nouvelle inscription
  **remplace** l'ancienne (mot de passe, nom, profession, numéro d'ordre, clé
  d'invitation), ferme ses sessions et annule ses liens : un tiers qui aurait inscrit
  l'adresse d'un confrère avant lui ne récupère pas le compte que ce dernier confirme.
  Nom et numéro d'ordre : une seule ligne, sans caractère de contrôle. Le courriel de
  confirmation n'affiche pas le nom saisi (« Bonjour, »), et aucun courriel n'en affiche
  tant que l'adresse n'est pas confirmée. Au plus 3 inscriptions par adresse et par heure :
  au-delà, même réponse mais plus aucun courriel.
- **Validation des inscriptions** : par défaut (`accounts.require_validation` à vrai), un compte
  sans clé d'invitation passe en `pending_admin` après la confirmation de son adresse et attend un
  administrateur (onglet Comptes) ; un compte entré par une clé est restreint comme décrit
  ci-dessous. À faux, un compte est actif dès que son adresse est confirmée.
- **Validation sans confirmation de l'adresse** : `POST /admin/accounts/{id}/validate`
  `{withoutEmail: true}` active un compte resté en `pending_email` (courriel jamais reçu). Sans ce
  champ, 409 comme avant. L'adresse reste notée non confirmée (`emailVerifiedAt` nul), le journal
  porte `emailConfirmed: false`, et le courriel de validation n'emploie pas le nom saisi. À réserver
  aux personnes identifiées par un autre moyen : rien ne prouve que l'adresse leur appartient.
- **Pré-tri des inscriptions** (`Auth/SignupScreening`, migration 0019) : à l'inscription, le
  serveur relève des signaux d'inscription étrange ou automatique — requête hors navigateur, agent
  d'un outil, aucune langue annoncée, formulaire envoyé en moins de 12 s, courriel jetable ou
  aléatoire, nom contenant un lien ou incohérent, nom recopié de l'adresse, 3 inscriptions ou plus
  du même réseau dans l'heure, site très sollicité, vétérinaire sans numéro d'ordre. Seuls les codes
  sont gardés (`users.signup_flags`). `GET /admin/accounts` rend pour chaque compte
  `screening: {level, score, flags}` (`ok`, `check` à partir de 20 points, `suspect` à partir de 50 ;
  null pour un compte antérieur). Le pré-tri ne refuse rien et ne change aucune réponse faite à la
  personne : il aide l'administrateur à décider.
- **Compte entré par une clé d'invitation** (`invitedOnly`, migration 0012) : actif sans
  validation par un administrateur, il ne peut pas créer de cabinet ni d'école
  (`POST /workspaces` : 403 `account_not_validated`), donc pas non plus émettre ses propres
  clés. Un administrateur lève la restriction par `POST /admin/accounts/{id}/validate`.
- **Clés d'invitation d'un membre qui part** : quand un membre quitte un espace, en est
  retiré ou n'en est plus responsable, les clés qu'il y avait créées sont révoquées.
- **Limitation des connexions** (fenêtre de 15 min) : 5 échecs par couple (adresse, IP),
  30 par IP tous comptes confondus (`security.login_ip_max_failures` : une école ou un
  cabinet sort par une seule adresse), plafond global de 50 par adresse
  (`security.login_account_max_failures`). Une adresse IPv6 est comptée par réseau /64.
  Le plafond global atteint, la réponse est 429 que le mot de passe soit juste ou non.
  Passent encore : un **appareil connu** du compte avec le bon mot de passe (cookie
  `__Host-vn_device`, posé à chaque connexion réussie, 180 jours ; table `known_devices`,
  empreinte seule ; il ne donne aucun accès par lui-même), et un compte à double
  authentification (bon mot de passe et bon code, depuis une IP sans échec récent). Un
  tiers ne tient donc pas un compte hors ligne avec de mauvais mots de passe. Les
  applications installées gardent ce jeton à côté de la session (`sync_session.json.appareil`)
  et le présentent à la connexion. Compte à double authentification sous attaque, depuis une
  IP sans échec : un mauvais mot de passe reçoit la même réponse qu'un bon (`totp_required`,
  ou `invalid_totp` avec un code), pour que le mot de passe ne se cherche pas en ligne.
  Les limites se **réservent avant** la vérification (code de double authentification, mot
  de passe redemandé, clé d'invitation) : des essais simultanés ne dépassent pas le plafond.
- **Courriels** : `POST /auth/forgot-password` envoie son courriel après la réponse (même
  durée que l'adresse ait un compte ou non). Invitations d'un groupe par adresse : 20 par
  compte et par heure (429), 3 par adresse invitée et par jour (même réponse 202, sans envoi).
- **Création d'une organisation** (cabinet, école) : tant que `workspaces.require_validation` est vrai
  (défaut), `POST /workspaces` répond 403 `workspace_validation_required` hors administrateur ; le compte
  dépose une demande (`POST /workspace-requests` `{type, name, message?}`, `GET /workspace-requests`,
  `DELETE /workspace-requests/{id}` ; 5 en attente au plus, 409 `too_many_workspace_requests`) qu'un
  administrateur décide (`GET /admin/workspace-requests?status=pending`,
  `POST /admin/workspace-requests/{id}/accept` crée l'espace avec le demandeur pour responsable,
  `…/refuse` `{reason}` ; 409 `workspace_request_decided` ; courriel au demandeur, décision au journal sans
  le motif). Table `workspace_requests` (migration 0013, nom, message et motif chiffrés par la clé du site).
  Tests : `WorkspaceRequestsTest`.
- **Profil** : `GET /account/profile`, `POST /account/profile` `{displayName?, ordinalNumber?, school?,
  profession?}` (chaîne vide : efface le numéro d'ordre ou l'école ; un enseignant garde une école). Un autre
  type de compte est une demande, décidée par `POST /admin/accounts/{id}/profession` `{accept}` (liste :
  `GET /admin/profession-requests` ; 409 `no_profession_request`). Inscription d'un enseignant : `school`
  obligatoire. Migration 0014. Tests : `ProfilTest`.
- **Adresse de connexion** (migration 0033, `User/EmailChanges`) : `POST /account/email` `{email, password, totp?}` → 202,
  même réponse si l'adresse a déjà un compte (sa boîte est prévenue) ; 5 demandes par jour et par compte, 3 par
  adresse visée. Un lien de 24 h part à la nouvelle adresse (page `/confirmer-changement`), un avis à l'actuelle.
  `POST /auth/confirm-email-change` `{token}` change l'adresse et ferme toutes les sessions ; 409 `email_taken`.
  `DELETE /account/email` annule ; une réinitialisation du mot de passe aussi. `GET /account/profile` rend
  `emailChange`. Tests : `ChangementAdresseTest`.
- **Organisations, comptes et serveur depuis l'administration** (migration 0028 ; administrateur validé par
  TOTP) :
  - `GET /admin/workspaces` (cabinets et écoles : membres, responsables actifs, étudiants, clés valides ;
    jamais leurs données), `GET /admin/workspaces/{id}` (avec les membres), `POST …/{id}/members`
    `{email, role}`, `PATCH` / `DELETE …/{id}/members/{userId}` : pour rétablir une organisation dont le
    responsable est parti. Jamais soi-même (403 `self_membership_forbidden`), jamais un espace personnel
    (404) ; journal du site et de l'espace, courriel aux responsables et au compte concerné.
  - `GET /admin/accounts/{id}` (organisations, écoles, sessions ouvertes sans adresse réseau, historique),
    `GET /admin/accounts?status=all`, `POST /admin/users/{id}/sessions/close`,
    `POST /admin/invitations/{id}/revoke`, `GET /admin/log?target=<compte>` ; les noms du journal sont relus
    à l'affichage, jamais enregistrés.
  - `GET /admin/server` : versions, taille de la base, migrations en attente, dernière purge, courriels et
    `alerts` (`{code, count}`, voir `Admin/ServerStatus`) ; `POST /admin/server/purge`,
    `POST /admin/server/mail-test`, `POST /admin/server/migrate` `{code}` (code TOTP frais, 5 essais par
    15 min ; sauvegarder la base avant), `POST /admin/server/restore-test` (note un essai de restauration réussi ;
    `restoreTest` dans l'état, alerte `restore_test_due` après 180 jours ; migration 0033). Table `maintenance_runs` : passages de la purge, 90 jours.
- **Gestion d'un cabinet ou d'une école par ses responsables** : `GET /workspaces/{id}/overview` (nombres),
  `GET /workspaces/{id}/log?before=` (table `workspace_log` : entrées, départs, rôles, clés, étudiants,
  réglages ; identifiants seulement, 730 jours) ; `POST /workspaces/{id}/invitations` avec `email` envoie la
  clé, alors d'une seule utilisation, à cette adresse, qui n'est pas conservée (`emailed` dans la réponse ;
  50 par jour et par compte, 3 par adresse).
- **Invitation d'une promotion** (migration 0029 ; responsable d'une école) : `POST
  /workspaces/{id}/invitations/batch` `{emails, expiresAt, batchId?}`, 20 adresses par appel (nombre annoncé par
  `classInviteSize` de la vue d'ensemble) → `{batchId, results: [{email, status}]}`, `status` : `sent`,
  `enrolled` (déjà inscrite dans cette école), `invalid`, `limited`, `failed`. Chaque adresse reçoit une clé
  `etudiant` personnelle ; aucune n'est conservée, et rien ne dit si elle a un compte. Les clés d'un envoi
  (`invitation_keys.batch_id`) comptent pour une seule entrée dans les listes et se révoquent d'un bloc.
  Plafond : `invitations.class_daily_max` (300 courriels par responsable et par jour), 3 par adresse ; vérifier
  aussi la limite d'envoi de l'hébergement avant une grande promotion. Tests : `ClassInvitationsTest`.
- **Résumé quotidien des administrateurs** (migration 0029, `Admin/AdminDigest`) : la tâche planifiée envoie à
  chaque administrateur actif, au premier passage après 7 h (heure de Paris), les files d'attente et les alertes
  du serveur ; rien s'il n'y a rien à faire. Des nombres et des anciennetés, aucun nom. Réglage par compte :
  `POST /admin/server/digest` `{mail: daily|none}` (`digest` de `GET /admin/server`). Tests : `AdminDigestTest`.
- **Pilotage et statistiques** : `GET /admin/stats?months=12` (administrateur validé par TOTP ; 1 à 36 mois)
  rend les files d'attente de l'administration (`pending` : nombre et date du plus ancien élément) et des
  statistiques d'usage (`accounts`, `workspaces`, `data`, `catalog`, `teaching`, `research`, `sessions`, et
  `series` : créations par mois). **Des nombres et des dates seulement** : aucun nom, adresse, identifiant ni
  détail par espace, rien n'est déchiffré (`Admin/SiteStatistics`). Les comptages parcourent les tables de
  données : route appelée à la demande, non journalisée. Tests : `SiteStatisticsTest`.
- **Auteur des consultations** : `GET /workspaces/{id}/consultations/authors?animalId=…` (tout membre) :
  `createdBy`, `updatedBy` (`userId`, `displayName`), dates.
- **Plafonds par compte** (409) : 20 espaces créés (`too_many_workspaces`), 20 groupes
  (`too_many_groups`), 50 propositions en cours (`too_many_proposals`), 200 oppositions à la
  recherche sans fiche synchronisée (`too_many_pending_opt_outs`) ; 200 fiches citées par
  ligne envoyée (`too_many_citations`). Corps d'une route publique : 64 Kio au plus (413).
- **Clé d'invitation** : un compte qui a déjà utilisé une clé ne peut plus s'en resservir
  après son retrait de l'espace (`invalid_invitation`).
- **Lignes supprimées** : une suppression vide le contenu de la ligne (colonnes chiffrées et
  textes ; il reste la clé, la version et le marqueur, nécessaires aux autres appareils). La
  tâche planifiée vide de même les lignes supprimées avant cette règle (`deletedRows`).
  Hors tables du catalogue, dont l'ancienne version peut être citée.
- **Suppression d'un compte** : refusée (409 `cited_by_other_workspaces`, liste `citedRows`,
  aussi dans `GET /account/deletion-impact` : `citedByOtherWorkspaces`) tant qu'une fiche
  vivante d'un autre espace cite une fiche de l'espace à effacer ; les liens facultatifs
  (bibliographie d'une équation…) sont vidés avec une nouvelle révision de l'espace touché.
- **Assistant** : ne peut pas rattacher à un autre animal une consultation dont le compte
  rendu ou la prescription est rempli, ou qui a une ration.
  5 codes de double authentification faux par compte bloquent la saisie du code, à la
  connexion comme à l'activation (`/auth/totp/confirm`). Activer ou désactiver la double
  authentification ferme les autres sessions du compte.
- **Connexion d'une adresse inconnue** : une seule vérification de mot de passe, contre
  une empreinte factice aux mêmes paramètres (même durée qu'un compte existant).
- **IP derrière un mandataire** : `security.trusted_proxy_header` n'est lu que si
  `REMOTE_ADDR` appartient à `security.trusted_proxies` (IP ou plages CIDR) ; la liste
  est remontée de droite à gauche (voir `config.sample.php`). Sans mandataire : ne rien
  configurer.
- **Double authentification** : l'activer (`/auth/totp/setup {password}`) ou la
  désactiver demande le mot de passe ; le titulaire est prévenu par courriel. Un
  administrateur peut la réinitialiser pour un compte non administrateur qui a perdu
  son application (`POST /admin/users/{id}/totp/reset`, tracé dans `admin_log`, sessions
  fermées, titulaire prévenu).
- **Administrateurs** : jamais zéro administrateur actif, y compris face à deux
  rétrogradations ou désactivations simultanées (comptage par lecture verrouillante,
  verrous toujours pris dans l'ordre administrateurs puis cible).
- **Espaces** : jamais zéro responsable dont le compte est actif.

### Groupes, sécurité et fermeture d'une organisation, annonces

- **Groupes d'étudiants** (migration 0030, `Exam/StudentGroups`) : `/workspaces/{id}/student-groups` (lecture :
  vétérinaire et responsable ; écriture : responsable), `…/{groupId}/students {add?, remove?}`,
  `POST …/students/remove {userIds}` pour désinscrire une promotion. `groupId` dans une clé ou une invitation de
  promotion inscrit directement dans le groupe. `groupIds` d'un examen le réserve (absent : inchangé ; vide : toute
  l'école) : un étudiant d'un autre groupe ne le voit pas et ne peut pas y remettre de copie (sorti du groupe après avoir rendu : il garde sa remise, sans pouvoir la remplacer). Un groupe auquel un examen
  non terminé est réservé ne se supprime pas (409). Tests : `StudentGroupsTest`.
- **Double authentification exigée** (migration 0031) : `PUT /workspaces/{id}/security {requireTotp, password?, totp?}`
  (responsable). L'exiger demande de l'avoir soi-même (409 `totp_own_required`) et prend effet 7 jours plus tard
  (courriel aux membres qui ne l'ont pas) ; ensuite 403 `workspace_totp_required`, sauf pour quitter l'espace. La
  lever redemande le mot de passe et le code.
- **Export** : `POST /workspaces/{id}/export {password, totp?}` rend un JSON déchiffré de l'espace (sans le contenu
  des copies d'examen) ; inscrit au journal de l'espace.
- **Fermeture** : `POST /workspaces/{id}/closure {password, totp?}` puis effacement définitif après 30 jours par
  `bin/cron.php` (rappel 7 jours avant) ; `DELETE …/closure` l'annule. Sans tâche planifiée, rien n'est effacé. Un
  espace retenu (fiches citées ailleurs, groupe de partage sans autre responsable) reste en place et lève l'alerte
  `closure_blocked` de l'onglet Serveur (`closure_requested` : fermetures à venir). Jamais d'effacement sans un rappel
  vieux d'au moins 6 jours : l'échéance est repoussée si la tâche planifiée était arrêtée. Responsables retirés ou
  rétrogradés depuis 30 jours prévenus aussi ; 5 demandes par jour. Une organisation dont des membres ou des étudiants
  ont été retirés depuis moins de 30 jours ne s'efface pas avec le compte de son responsable (409
  `organisation_to_close`). Tests : `WorkspaceClosureTest`.
- **Transmission** : `POST /workspaces/{id}/transfer` `{userId, myRole, password, totp?}` (`myRole` : `veterinaire`,
  `assistant`, `lecture` ou `leave`) : le membre devient responsable, le compte prend `myRole` ou part. 409
  `transfer_totp_missing` si l'organisation exige la double authentification et que le membre ne l'a pas. Journal
  `workspace_transfer`, courriels aux responsables. Tests : `WorkspaceClosureTest`.
- **Annonces** (migration 0032, `Admin/SiteNotices`) : `GET /notices` est **public** (page de connexion) et ne rend que
  les annonces en cours ; `/admin/notices` les liste, les publie (`kind` `info` ou `maintenance`, `fr` obligatoire,
  `en`, `zh`, `startsAt`, `endsAt`) et les retire. Ne rien y écrire de confidentiel. Tests : `SiteNoticesTest`.

### Défi anti-robot de l'inscription

L'inscription n'affiche pas d'énigme à lire ou à cliquer : un programme qui « voit » les résout
mieux qu'une personne. Elle exige une **preuve de calcul** (`Auth/RegistrationChallenge`) :

1. `POST /api/v1/auth/register/challenge` → `{required, challenge, difficulty, minDelay, expiresIn}`.
   Le défi est signé (HMAC), lié à l'adresse réseau qui le demande, valable 30 minutes ; 40 défis par
   adresse réseau et par heure.
2. La page cherche un nombre `solution` tel que SHA-256(`challenge:solution`) commence par
   `difficulty` bits à zéro, pendant que la personne remplit le formulaire.
3. `POST /api/v1/auth/register` porte `challenge` et `solution`, au plus tôt `minDelay` secondes
   après la remise du défi. Sinon : 422 `challenge_required` ou `challenge_invalid` (faux, expiré,
   déjà utilisé, autre réseau, trop tôt) ; la page en demande un nouveau.

La difficulté part de `registration.challenge_bits` (20 : environ un million d'essais) et monte de
1 par inscription de la même adresse réseau dans l'heure (4 au plus), de 2 quand le site reçoit
`registration.busy_threshold` inscriptions par heure, de 2 encore au triple, sans dépasser
`registration.challenge_max_bits`. Ce défi renchérit et ralentit les inscriptions en masse ; il
n'identifie pas un robot isolé. Les autres défenses restent : 10 inscriptions par adresse réseau et
par heure, confirmation du courriel et, si `accounts.require_validation` est vrai, validation
par un administrateur.

### Connexion avec un compte Google ou Apple

OpenID Connect, sans dépendance ni secret client (`Auth/External/`, migration 0026, routes
`/auth/external/*`). Le jeton d'identité revient directement au serveur (`response_mode=form_post`) ;
il est accepté seulement signé RS256 par une clé publique du fournisseur (JWKS gardé une heure,
`external_login.jwks_cache_dir`), avec l'émetteur du fournisseur, l'identifiant client du site en
audience, le nonce de la demande et une date valide.

1. `GET /auth/external/providers` → `{providers}` : fournisseurs dont `external_login.<fournisseur>.client_id`
   est renseigné (sinon aucun bouton).
2. `GET /auth/external/{google|apple}/start?mode=web` (page web : cookie `__Host-vn_external` qui lie
   la connexion au navigateur) ou `?mode=app&handoff=<SHA-256 hex d'un secret de l'application>`
   → 303 vers le fournisseur. Connexion valable 10 minutes.
3. `POST /auth/external/{fournisseur}/callback` (formulaire posté par le fournisseur : seule route,
   avec `confirm`, qui admet un corps `x-www-form-urlencoded` venu d'un autre site) : jeton vérifié,
   identité gardée chiffrée. Web : 303 vers `<base_url>/#externe=<ticket>`. Application : page qui
   montre le code de contrôle affiché par l'application et demande de confirmer
   (`POST /auth/external/confirm`) : sans cette confirmation, un lien de connexion envoyé à un tiers
   donnerait sa session à l'auteur du lien.
4. `POST /auth/external/complete {ticket | handoff, totp?, remember?}` → profil et cookie de session
   comme `/auth/login` ; `409 external_login_pending` (l'application attend), `410` (expirée ou déjà
   utilisée ; un ticket présenté sans le cookie du navigateur aussi). Sans compte lié :
   - un compte dont l'adresse est confirmée et égale à l'adresse **vérifiée** par le fournisseur est
     relié (courriel d'information) ; refusé ou désactivé : 403 ;
   - sinon `409 registration_required {provider, email, displayName}` ; la même connexion revient avec
     `register: true, displayName, profession, ordinalNumber?, school?, invitationKey?, acceptTerms,
     termsVersion` : compte créé (ou inscription jamais confirmée remplacée), adresse confirmée
     d'emblée, puis validation selon `accounts.require_validation` et les domaines validés. Mot de
     passe aléatoire inconnu : « Mot de passe oublié » en donne un (nécessaire pour la double
     authentification et la suppression du compte).

La double authentification reste exigée des comptes qui l'ont activée et des administrateurs.
Le « sub » du fournisseur n'est gardé qu'en index aveugle (`user_identities.subject_bidx`) ; les
connexions échues sont purgées (`Purger`, `externalLogins`). Adresses de retour à déclarer :
`<base_url>/api/v1/auth/external/google/callback` (ID client OAuth « Application Web » de Google) et
`…/apple/callback` (Services ID « Sign in with Apple », domaine du site déclaré). Tests :
`tests/Integration/ConnexionExterneTest.php` (faux fournisseur `tests/Support/FauxFournisseurIdentite`).

### Téléchargement et connexion d'une application par le navigateur

- `/telecharger` (page publique) : liens de `GET /downloads`, configuration `downloads` (`latest`, `releases` : GitHub ;
  `app_store`, `google_play` : fiches des boutiques) ; `null` masque un lien.
- « Se connecter avec le navigateur » : l'application ouvre `GET /auth/external/vetnutri/start?mode=app&handoff=<empreinte>`,
  renvoyé vers `/connecter-application`. La personne s'y connecte, saisit le code affiché par l'application :
  `POST /auth/app-link {handoff, code}` (422 `invalid_code`, 410 après 5 essais ou 10 minutes ; courriel au titulaire).
  L'application termine par `POST /auth/external/complete`. Rien à configurer ; les deux pages sont servies par
  `public/.htaccess`. Tests : `ConnexionExterneTest`.

### Plafond du nombre de requêtes

`Http/RequestThrottle` (table `request_counters`, migration 0018) compte chaque requête de l'API,
par fenêtre de `http.rate_window` secondes (60) : par **compte** quand la session est valide
(`http.rate_account_max`, 600, tous appareils confondus), sinon par adresse réseau
(`http.rate_ip_max`, 300 ; IPv6 par /64). Au-delà : 429 `rate_limited` avec `Retry-After`, avant
tout travail : la requête se renvoie telle quelle. Les applications régulent leurs envois
(8 requêtes par seconde après une rafale de 60) et reprennent seules après un refus. `0` retire le
plafond. Si la table manque (migration pas encore passée), la requête passe.

## Installation locale

```bash
cd server
COMPOSER_ALLOW_SUPERUSER=1 composer install --no-interaction   # PHPUnit seulement
cp config/config.sample.php config/config.php                  # puis l'éditer
php bin/genkey.php ~/vetnutri-prive/master-1.key                # clé maîtresse hors du dépôt
php bin/migrate.php                                             # crée les tables
php -S 127.0.0.1:8080 -t public public/index.php                # serveur de développement
curl http://127.0.0.1:8080/api/v1/health
```

Base locale (MariaDB) :

```sql
CREATE DATABASE vetnutri CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE vetnutri_test CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'vetnutri'@'127.0.0.1' IDENTIFIED BY 'vetnutri';
GRANT ALL ON vetnutri.* TO 'vetnutri'@'127.0.0.1';
GRANT ALL ON vetnutri_test.* TO 'vetnutri'@'127.0.0.1';
```

En développement, `'mail' => ['transport' => 'memory']` évite tout envoi (`'file'` les écrit
dans un dossier, voir « Serveur de test ») et
`'debug' => true` ajoute le détail des erreurs 500 dans la réponse (ignoré quand `'env'` vaut
`'production'`).
Le cookie `__Host-` étant `Secure`, un navigateur ne le renvoie qu'en HTTPS (ou sur
`localhost` pour certains navigateurs).

## Serveur de test

Instance jetable pour essayer l'API (locale, ou sous-domaine OVH dédié comme
`test.vetbrain.fr` avec **sa propre base et sa propre clé maîtresse**, jamais celles de
la production) :

- `'env' => 'development'`, `'base_url'` du serveur de test ;
- `'mail' => ['transport' => 'file', 'directory' => '/chemin/hors/public/courriels', …]` :
  chaque courriel (confirmation d'adresse, réinitialisation, validation) devient un fichier
  texte ; le jeton est dans le lien (`#jeton=…`). Ces fichiers contiennent des jetons
  valides : dossier hors de la racine web, et jamais ce transport en production (le serveur
  refuse les deux : dossier sous `public/`, ou `'env' => 'production'`) ;
- configuration hors du dépôt possible avec la variable `VETNUTRI_CONFIG`.

Parcours vérifié (inscription → confirmation → `make-admin.php` → double authentification
→ `make-admin.php` → validation d'un second compte → création d'un cabinet) :

```bash
export VETNUTRI_CONFIG=~/vetnutri-test/config.php
php bin/migrate.php
php -S 127.0.0.1:8080 -t public public/index.php
B=http://127.0.0.1:8080/api/v1; J='Content-Type: application/json'
curl -XPOST $B/auth/register -H "$J" -d '{"email":"admin@test.invalid","password":"…","displayName":"Admin","profession":"veterinaire"}'
curl -XPOST $B/auth/verify-email -H "$J" -d '{"token":"<jeton du fichier courriel>"}'
php bin/make-admin.php admin@test.invalid            # code 2 : activer la double authentification
curl -c cj -XPOST $B/auth/login -H "$J" -d '{"email":"admin@test.invalid","password":"…"}'
curl -b cj $B/auth/me                                 # csrfToken → en-tête X-CSRF-Token
curl -b cj -XPOST $B/auth/totp/setup -H "$J" -H "X-CSRF-Token: …" -d '{"password":"…"}'
curl -b cj -XPOST $B/auth/totp/confirm -H "$J" -H "X-CSRF-Token: …" -d '{"code":"123456"}'
php bin/make-admin.php admin@test.invalid            # code 0 : administrateur
curl -b cj $B/admin/accounts                          # inscriptions en attente
curl -b cj -XPOST $B/admin/accounts/<id>/validate -H "$J" -H "X-CSRF-Token: …" -d '{}'
```

Le code TOTP vient d'une application d'authentification (secret ou `uri` renvoyés par
`totp/setup`) ou, en local, de `php -r "require 'bootstrap.php'; echo VetNutri\Auth\Totp::code('SECRET', time());"`.

## Tests

```bash
cd server
vendor/bin/phpunit                      # tout
vendor/bin/phpunit --testsuite unit     # sans base de données
```

Les tests d'intégration utilisent une base **dédiée**, entièrement vidée puis recréée
par les migrations au début de chaque lancement, et vidée avant chaque test :

| Variable | Défaut |
|----------|--------|
| `VETNUTRI_TEST_DSN` | `mysql:host=127.0.0.1;port=3306;dbname=vetnutri_test;charset=utf8mb4` |
| `VETNUTRI_TEST_USER` | `vetnutri` |
| `VETNUTRI_TEST_PASSWORD` | `vetnutri` |

Ne jamais pointer ces variables vers une base qui contient des données.

La CI (job `server-php`) lance la suite sur **MariaDB 10.11 et MySQL 8.0** : une
migration doit passer sur les deux. Pour tester MySQL 8 en local, par exemple :
`docker run -d -p 3307:3306 -e MYSQL_DATABASE=vetnutri_test -e MYSQL_USER=vetnutri
-e MYSQL_PASSWORD=vetnutri -e MYSQL_ROOT_PASSWORD=root mysql:8.0`, puis
`VETNUTRI_TEST_DSN="mysql:host=127.0.0.1;port=3307;dbname=vetnutri_test;charset=utf8mb4" vendor/bin/phpunit`.

Le job dépend aussi du schéma Room de l'application : `DataSchemaGenerationTest`
vérifie que `migrations/0003_donnees.sql` et `src/Schema/RoomTables.php` sont exactement
la sortie du générateur et que
le **dernier** schéma Room exporté (`composeApp/schemas/…`) est entièrement classé. Une
nouvelle version Room avec une table non classée fait donc échouer `server-php` : voir
[docs/schema-donnees.md](docs/schema-donnees.md).

### Écrire un test

Hériter de `VetNutri\Tests\Support\IntegrationTestCase`, qui fournit :

- `$this->app` : `App` avec horloge figée (`$this->clock`, `advance()`), courriels en
  mémoire (`$this->mailer->sent()`, `last()`, `sentTo()`), clé maîtresse de test ;
- `$this->createUser($email, $status)` (statut `active` par défaut, avec espace
  personnel), `$this->createAdmin()` (admin actif avec TOTP, renvoie `[$user, $secret]`) ;
- `$this->client()` : client HTTP interne qui appelle le `Kernel` (même chaîne que
  `public/index.php`), garde les cookies et renvoie le jeton CSRF :

```php
$client = $this->client()->actingAs($user);          // session ouverte directement
$r = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'Clinique']);
self::assertSame(201, $r->status());
self::assertSame('cabinet', $r->json()['type']);
$client->actingAs($admin, totpVerified: true);       // session admin validée par TOTP
```

Le client capte aussi `csrfToken` dans toute réponse JSON (connexion, `/auth/me`).
`$this->createApp(['debug' => true])` donne une autre instance avec une configuration
modifiée (même base, même horloge) ; `$this->createApp([], $this->nouvelleConnexion())`
une instance sur une seconde connexion (transactions concurrentes, voir
`AdminConcurrenceTest`).

## Ajouter un module (routes)

Créer `src/Routes/<module>.php` (chargé automatiquement, ordre alphabétique ; aucun
fichier commun à modifier). Une route déclarée deux fois lève une erreur.

```php
<?php
declare(strict_types=1);

use VetNutri\App;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    // Compte actif exigé par défaut ; CSRF exigé pour tout sauf GET.
    $r->get('/workspaces/{id}/members', static function (Request $req, App $app): array {
        $app->access()->requireForRequest($req, $req->param('id'));          // 404 si non membre
        return ['members' => $app->workspaces()->members($req->param('id'))];
    });

    $r->post('/auth/login', static function (Request $req, App $app): Response {
        // …
        return Response::json([...])->withCookie($app->sessions()->cookieHeader($jeton));
    }, ['auth' => Router::AUTH_NONE, 'csrf' => false]);
};
```

Options `auth` : `AUTH_ACTIVE` (défaut), `AUTH_SESSION` (compte en attente admis :
`/auth/me`, `/auth/logout`), `AUTH_ADMIN` (rôle admin **et** session validée par TOTP),
`AUTH_NONE` (public). Le gestionnaire reçoit `(Request $req, App $app)` et renvoie une
`Response`, un tableau (JSON 200) ou `null` (204). L'utilisateur et la session viennent
**uniquement** de `$req->user()` / `$req->session()` ; ne jamais se fier à un identifiant
d'utilisateur envoyé par le client. Lever `ApiException` pour toute erreur destinée au
client. Lecture du corps : `$req->string('name')`, `$req->rawString('password')`,
`$req->int('maxUses', min: 1)`, `$req->enum('role', Role::ALL)`, `$req->json()`.

## API : synchronisation

Échange des données d'un espace avec les applications installées (étude, section
« Synchronisation »). Code : `src/Sync/` (`SyncService`, `RowCodec`), routes
`src/Routes/sync.php`. Mêmes règles que les autres routes d'espace : session, compte actif,
CSRF et `Content-Type: application/json` pour l'envoi, `Access::require` d'abord (non-membre :
404).

**Périmètre.** Toutes les tables de données de l'espace (`DataSchema::WORKSPACE_TABLES`) et
les lignes **personnelles** de l'espace dans les tables du catalogue (`workspace_id` = espace).
Les lignes de la base partagée (`workspace_id NULL`) ne passent jamais par la synchronisation :
elles se lisent par l'instantané du catalogue, et toute écriture sur l'une d'elles reçoit le
statut `read_only`.

**Format d'une ligne.** Objet `{ colonneRoom: valeur }` avec **exactement** les colonnes Room de
la table (noms Room, casse comprise ; liste dans `src/Schema/RoomTables.php`, générée).
Colonne inconnue ou manquante : modification refusée. Types : `bool` → `true`/`false` (0/1
acceptés en entrée), `int` → entier 32 bits, `bigint` → entier 64 bits, `double` → nombre fini
(un entier est accepté en entrée ; en sortie il garde sa partie décimale, `12.0`), `text` →
chaîne ; `null` seulement si la colonne est nullable **côté serveur** : les colonnes Room nullables,
plus `ESPECES_ALIMENTS.id` (NOT NULL et auto-incrémentée dans Room, propre à chaque appareil) qui est
**toujours échangée à `null`** : toute valeur reçue est ignorée, le pull renvoie `null`, l'application
la génère à l'insertion et applique la ligne par `(refAliment, espece)`. Longueurs : clés ≤ 191
caractères, `VARCHAR(255)` ≤ 255 caractères, `TEXT` ≤ 65 535 octets, `MEDIUMTEXT` ≤ 16 Mo (pour une
colonne chiffrée, c'est le chiffré qui doit tenir) ; **ligne entière** ≤ `sync.max_row_bytes` une fois
stockée (8 Mo par défaut, chiffré compris, sous `max_allowed_packet`) : au-delà, `rejected` /
`value_too_long` pour cette ligne seule. **Colonnes de clé** (clé primaire, clé d'identité, clé
étrangère, index unique) : une valeur qui finit par une espace est refusée (`rejected` /
`invalid_key`) : les clés serveur sont en `utf8mb4_bin`, classement PAD SPACE, où « Fer » et
« Fer␣␣ » sont la même clé (pas dans Room). Colonnes chiffrées et index aveugle
(`EXAM_GRADES.studentId`) : traités par le serveur, le client envoie et reçoit le clair. Les
colonnes serveur (`workspace_id`, `workspace_scope`, `created_by`, `updated_by`, dates,
`row_version`, `deleted`, `server_revision`, et `version`/`deprecated`/
`remplacePar` quand elles ne sont pas des colonnes Room) ne sont jamais écrites par le client.
`FOOD.version` et `FOOD.deprecated` sont des colonnes Room : elles passent avec la ligne.

**Identité d'une ligne** : sa clé primaire Room (`ESPECES_ALIMENTS` : la clé naturelle
`(refAliment, espece)`, son `id` est toujours `null` ; `EXAM_GRADES` : retrouvée par l'index aveugle
de `studentId`). Clés globales (`uuid`…) : une clé déjà prise dans un **autre** espace donne
`rejected` / `id_unavailable`, sans rien révéler de l'autre ligne ; une clé d'une ligne partagée
donne `read_only` ; une clé **réservée** à la base partagée (identifiant d'une fiche du catalogue,
voir « Import ») : `rejected` / `id_unavailable` à la création. Clé composée autour d'un parent
(`SUPPLEMENTAL_VARIABLES (idConsult, variableKind)`, `NUTRIENT_VALUES (refAliment, nutrientLabel)`…) :
le parent est cherché **d'abord**, dans l'espace ou la base partagée ; s'il n'y est pas (absent ou
d'un autre espace), création et mise à jour reçoivent `rejected` / `parent_missing` et une
suppression `applied` / `unchanged`, sans regarder la ligne enfant (la réponse ne dit pas quelles
lignes existent sous la fiche d'un autre espace). Les tables de `DataSchema::SCOPED_PRIMARY_KEYS` ont
une clé par espace : pas de collision entre espaces ; mais une création personnelle qui reprend la
clé d'une ligne **partagée** vivante (`CUSTOM_NUTRIENTS.label`, `HTML_SECTIONS.id`,
`HTML_SECTION_LIBRARIES.id`) est refusée (`id_unavailable`) : dans la base Room du client, partagé et
personnel ont une seule clé primaire. Fiches versionnées (`versioned_row_in_use`,
`pending_publication`, `server`, `movedToShared`) : voir « Base partagée : propositions et
publication ».

### `GET /api/v1/workspaces/{id}/sync?since=N&limit=L`

Tout membre (lecture comprise). `since` (défaut 0) : dernière révision reçue ; `limit` (défaut
500, 1 à 2000) : nombre de lignes visé.

```json
{
  "revision": 42,
  "changes": [
    {"table": "ANIMALS", "row": {"uuid": "…", "nom": "Rex", …}, "deleted": false,
     "rowVersion": 3, "revision": 41, "updatedAt": "2026-12-13T12:00:00.000Z"}
  ],
  "hasMore": false,
  "nextSince": 42
}
```

- Lignes de l'espace dont `server_revision > since`, triées par (révision, ordre topologique des
  tables `RoomTables::ORDER`, clé primaire serveur). Toutes les lectures se font dans une même
  transaction (instantané cohérent).
- **Ligne supprimée** : `deleted: true` et la ligne **complète** (déchiffrée), comme une ligne
  vivante : le client sait quoi supprimer et peut la restaurer.
- **Pagination par révision** : une révision n'est jamais coupée. La page s'arrête avant la
  révision qui ferait dépasser `limit` ; si la première révision dépasse à elle seule `limit`,
  elle est renvoyée entière. `hasMore: true` : redemander avec `since = nextSince` (dernière
  révision complète renvoyée). `hasMore: false` : `nextSince` = révision courante de l'espace.
- **`since` supérieur à la révision de l'espace** : **409 `sync_reset_required`** (le serveur a
  été restauré ou l'espace n'est pas celui que croit le client) ; le client doit repartir de
  zéro (`since=0`) plutôt que de croire qu'il est à jour. `since` ou `limit` invalide : 422.

### `POST /api/v1/workspaces/{id}/sync`

```json
{"changes": [
  {"table": "ANIMALS", "row": {…}, "baseRowVersion": null},
  {"table": "CONSULTATIONS", "row": {…}, "baseRowVersion": 2},
  {"table": "WEIGHT", "row": {"uuid": "…"}, "baseRowVersion": 1, "deleted": true}
]}
```

Réponse 200 :

```json
{"revision": 43, "results": [
  {"index": 0, "status": "applied", "rowVersion": 1},
  {"index": 1, "status": "conflict", "error": {"code": "row_version_mismatch", "message": "…"},
   "rowVersion": 3, "serverRow": {"table": "CONSULTATIONS", "row": {…}, "deleted": false,
   "rowVersion": 3, "revision": 40, "updatedAt": "…"}},
  {"index": 2, "status": "applied", "rowVersion": 2}
]}
```

- **Tout ou rien** sur demande : `{"atomic": true, "changes": […]}` (version web : une saisie n'est
  jamais enregistrée à moitié). Si une modification n'est pas appliquée (conflit, refus), tout le lot
  est annulé, aucune révision n'est consommée et les modifications valables reviennent
  `{"status": "not_applied", "error": {"code": "batch_rolled_back"}}` à côté de la vraie cause.
  `atomic` absent ou `false` (applications installées) : chaque ligne est appliquée ou refusée
  seule, comme ci-dessous. `atomic` qui n'est pas un booléen : 422.
- Au plus **500 modifications** (au-delà : 413 `too_many_changes`, rien n'est traité) ;
  `changes` absent ou qui n'est pas une liste : 422. Corps de requête ≤ `http.max_body_bytes`
  (16 Mo par défaut ; `post_max_size` de PHP doit le permettre) : au-delà, **413 `too_large`** avant
  toute lecture ; le client découpe ses lots selon leur taille autant que leur nombre.
- **Une ligne au plus une fois par lot.** Deux modifications de la même ligne (même table, même clé
  d'identité) : **toutes** sont refusées (`rejected` / `duplicate_change`), le reste du lot passe. Le
  client fusionne ses modifications d'une ligne jusqu'à son **dernier état** (une suppression suivie
  d'une réinsertion sous la même clé, comme le fait le DAO de l'application pour les rations et les
  variables d'une consultation, s'envoie comme une seule mise à jour de la ligne).
- **Rôles** : `lecture` ne peut rien envoyer (403 `insufficient_role` pour tout le lot).
  `ANIMALS`, `WEIGHT`, `CONSULTATIONS`, `SUPPLEMENTAL_VARIABLES`, `WEIGHT_FORECAST_LOGS` :
  responsable, vétérinaire, assistant. Toutes les autres tables (rations, lignes de ration,
  variables de ration, notation d'examen, explorations, catalogue personnel) : responsable et
  vétérinaire. Dans un lot mixte, chaque modification est jugée selon sa table (`forbidden`).
  Un **assistant** ne peut ni remplir ni changer le compte rendu et la prescription d'une
  consultation (`cRendu`, `prescription*`) : `forbidden` / `protected_column` si ces valeurs
  diffèrent de celles du serveur (ou ne sont pas vides à la création) ; il ne peut pas non plus
  supprimer une consultation qui en a, ni une ligne dont la cascade toucherait des lignes qu'il ne
  peut pas modifier (`cascade_forbidden`).
- **Un envoi = une transaction = une révision.** `Revisions::next` est pris en premier : il
  verrouille le compteur de l'espace jusqu'à la fin de la transaction, ce qui sérialise les envois
  d'un même espace (un lecteur ne voit jamais la révision R avant que R−1 soit validée). Toutes
  les écritures du lot portent cette révision. Si **aucune** modification n'est écrite (tout
  refusé, en conflit ou déjà à jour), la transaction est annulée : la révision n'est pas
  consommée et `revision` vaut la révision courante.
- **Concurrence entre espaces** : la transaction d'envoi est en **READ COMMITTED** : la recherche
  d'une clé absente (création) ne pose pas de verrou d'intervalle, deux espaces qui créent au même
  moment des lignes de la même table ne s'interbloquent pas. Un interblocage restant (InnoDB 1213)
  relance le lot entier (3 essais, il n'a rien laissé). Même identifiant créé au même instant par un
  autre espace (validé entre la recherche et l'INSERT) : `rejected` / `id_unavailable` pour cette
  modification seule. Interblocage persistant ou attente de verrou trop longue (1205, par exemple
  derrière un import du catalogue qui modifie l'aliment cité) : **503 `server_busy`**
  (`Retry-After: 5`), rien n'est écrit, le client renvoie le même lot.
- **Ordre** : créations et mises à jour dans l'ordre topologique (parents d'abord), puis
  suppressions dans l'ordre inverse (enfants d'abord) ; à rang égal, l'ordre de la requête. Un refus
  qu'une autre modification du lot peut lever est **rejoué** tant que le lot progresse : création
  refusée par un index unique (`unique_violation`) dont la ligne gênante est supprimée plus loin dans
  le lot ; suppression refusée (`still_referenced`) d'un aliment dont la ration est supprimée dans le
  même lot. Ces refus sont levés avant toute écriture. `results` est rangé par `index` (position
  dans la requête).
- **Statuts** : `applied` (`rowVersion` ; `unchanged: true` quand il n'y avait rien à écrire),
  `conflict` (`serverRow`), `rejected`, `forbidden`, `read_only`, avec `error: {code, message}` sauf
  pour `applied`. Pour `applied`, `rowVersion` est la version de la ligne **à la fin du lot** : une
  ligne écrite puis rattrapée par la cascade ou la mise à `NULL` d'une suppression du même lot
  annonce sa version finale, et `deleted: true` si elle a fini supprimée. Le contenu final se lit par
  la réception (`GET … ?since=`) : le client applique aussi les lignes de sa propre révision.

Règles d'une modification :

| Situation | Résultat |
|-----------|----------|
| Ligne absente, `baseRowVersion: null` | création : `row_version` 1, `created_by/at` |
| Ligne absente, `baseRowVersion` renseigné | `rejected` / `row_missing` (la renvoyer comme création) |
| Ligne absente, `deleted: true` | `applied`, `unchanged` (rien à supprimer) |
| Ligne présente, contenu identique et non supprimée | `applied`, `unchanged` (renvoi après une réponse perdue), quelle que soit `baseRowVersion` |
| Ligne présente, `deleted: true` et déjà supprimée | `applied`, `unchanged` (suppression idempotente, utile après une cascade) |
| Ligne présente, `baseRowVersion` ≠ `row_version` (ou null) | `conflict` + `serverRow` (ligne serveur déchiffrée) |
| Ligne présente, bonne version | mise à jour (`row_version` + 1, `updated_by/at`, révision de l'envoi) ; si elle était supprimée et que `deleted` est faux : **restauration** |

- **Suppression** : logique uniquement (`deleted = 1`, jamais de `DELETE`). Seules les colonnes
  de la clé sont exigées dans `row` ; le contenu de la ligne n'est pas modifié. **Cascade** : les
  lignes vivantes de l'espace rattachées par une clé étrangère Room en `CASCADE` (lien
  d'appartenance : consultations, pesées, rations, lignes de ration, variables ; pour le catalogue
  personnel, valeurs nutritionnelles, espèces, indications… d'un aliment) sont marquées supprimées
  dans la même révision, récursivement ; de même, comme dans Room, les lignes **de l'espace** qui
  citent la ligne supprimée par un lien de référence en `CASCADE`
  (`DataSchema::REFERENCE_FOREIGN_KEYS` : lien d'un référentiel vers une équation personnelle
  supprimée, référence bibliographique d'un aliment) ; une ligne partagée citée, elle, n'est jamais
  supprimée par la synchronisation. Références Room `SET NULL` nullables (`FOOD.RefRation`,
  `EQUATIONS.bibRef`, `REFERENCE_EV_NUTRIENTS.biblioRefId`) : mises à `NULL` dans les lignes
  vivantes de l'espace, même révision. Référence qui interdit la suppression (`SET NULL` sur une
  colonne non nullable, `RESTRICT`) : un aliment cité par une ligne de ration vivante de l'espace
  ne se supprime pas (`rejected` / `still_referenced`). **Restauration** : renvoyer la ligne avec
  `deleted: false` et la bonne `baseRowVersion` ; les enfants supprimés par la cascade restent
  supprimés (à restaurer un par un, parents d'abord).
- **Clés étrangères** (création, mise à jour, restauration) : parent d'un lien d'appartenance
  absent ou supprimé dans l'espace → `rejected` / `parent_missing`. Fiche citée
  (`ALIMENTS.refAlimUnif → FOOD`, `EQUATIONS.bibRef`, `REFERENCE_EV_EQUATIONS.equationId`…) :
  elle doit exister, ne pas être supprimée et être partagée, personnelle de **cet** espace, ou fiche
  de groupe lisible par l'espace (voir « Groupes et partage des bases personnelles »), sinon
  `rejected` / `reference_missing`, sans distinguer une fiche d'un autre espace d'une fiche
  inexistante. Une clé étrangère dont une colonne est nulle n'est pas vérifiée (comme en SQL).
- **Index uniques Room** (`ALIMENTS (refAlimUnif, refRation)`, `ALIMENTS_RECETTES (refAlimUnif,
  refRecipe)`, `CONSULTATION_KEYWORDS.label`) : lignes **vivantes** de l'espace et, pour le
  catalogue, de la base partagée → `rejected` / `unique_violation`. Une ligne supprimée ne compte
  plus (Room la supprime physiquement) : la base porte la même règle (colonne générée
  `unique_live`, migration 0004). Restaurer une ligne supprimée dont les valeurs ont été reprises
  par une autre est refusé de même.
- Codes de validation (`rejected`) : `invalid_change`, `unknown_table`, `invalid_row`,
  `unknown_column`, `missing_column`, `invalid_type`, `null_not_allowed`, `value_too_long`,
  `invalid_key`, `duplicate_change`.
- **Aucune erreur SQL ne fuit** : les violations prévisibles sont vérifiées avant d'écrire (et le
  doublon d'une création concurrente devient `id_unavailable`) ; interblocage et attente de verrou :
  503 `server_busy` ; une erreur inattendue annule **tout** le lot (500 `internal_error` générique,
  journalisé sans donnée).
- Le serveur ne fait jamais confiance au client pour `workspace_id`, `created_by`,
  `row_version`, `server_revision` ni pour l'état des lignes enfants.

## Chiffrement

- Clé maîtresse : 32 octets (fichier base64, `bin/genkey.php`, droits 0600) **hors de la
  racine web et hors de la base**, jamais dans Git. Une copie hors ligne est obligatoire :
  sa perte rend toutes les données chiffrées illisibles.
- Clés de données (table `data_keys`) : une clé « système » (comptes) et une clé par
  espace, enveloppées par la clé maîtresse (`crypto_secretbox`).
- Champs : XChaCha20-Poly1305, nonce aléatoire, données associées
  `table.colonne.idLigne`, format `v1:<idClé>:<base64>` (`FieldCipher`).
- Adresse de connexion : index aveugle HMAC-SHA256 de l'adresse normalisée
  (`BlindIndex`, sous-clé dérivée de la clé maîtresse par `crypto_kdf`).
- Rotation d'une clé de données : `KeyRing::rotate($workspaceId)` (les anciennes valeurs
  restent lisibles). Rotation de la clé maîtresse : ajouter la version 2 dans
  `crypto.master_keys`, passer `master_key_version` à 2, appeler
  `KeyRing::rewrapAll()`, puis retirer la version 1 **sauf** si `blind_index_version`
  y fait encore référence.

## Déploiement OVH Pro

L'accès SSH n'étant pas garanti sur l'offre Pro, tout se fait par SFTP et par
l'espace client OVH. Ordre à suivre pour une première installation ; pour une mise à
jour, voir « Mise à jour » plus bas.

1. **Base** : créer une base MySQL dans l'espace client (Hébergement → Bases de
   données), noter hôte, nom, utilisateur, mot de passe. Encodage par défaut :
   le serveur crée ses tables en `utf8mb4`.
2. **Fichiers** (SFTP) : envoyer `public/`, `src/`, `bootstrap.php`, `migrations/`,
   `bin/`, `config/config.sample.php` **et `.htaccess`** (celui de `server/`, fichier caché :
   vérifier qu'il est bien arrivé) dans un dossier, par exemple `~/vetnutri/`. Ne pas
   envoyer `vendor/`, `tests/`, `composer.*`, `phpunit.xml.dist`. `public/` contient
   déjà les pages légales (`cgu.html`, `confidentialite.html`, `terms.html`,
   `privacy.html`) : les faire relire avant la mise en ligne (voir « Compte et
   confidentialité »).
3. **Dossier du site** : dans Multisite, faire pointer le domaine (ex. `vetnutri.fr`)
   sur `vetnutri/public` (et non sur `www` ni sur `vetnutri/`). `config/`, `src/` et la clé
   restent ainsi hors de la racine web ; `server/.htaccess` refuse tout par sécurité si
   le dossier parent était exposé par erreur. Activer le certificat SSL Let's Encrypt.
4. **Version de PHP** : 8.2 ou plus dans la configuration de l'hébergement
   (`.ovhconfig`, `app.engine.version`), environnement `production`.
5. **Configuration** : créer `~/vetnutri/config/config.php` à partir du modèle (droits
   0600 ou 0640) : base, adresse publique du site, expéditeur des courriels, dossiers
   `catalog` et `research` hors de la racine web.
6. **Clé maîtresse** : la créer hors de `www` et hors du dossier du site, par exemple
   `~/vetnutri-prive/master-1.key` (tâche planifiée ponctuelle sur
   `vetnutri/bin/genkey.php` avec ce chemin en argument si pas de SSH, ou générée
   localement avec `php bin/genkey.php` puis envoyée par SFTP), droits 0600. Copier le
   fichier **hors ligne** (coffre, support chiffré) avant toute mise en service : sans
   elle, les données chiffrées de la base sont perdues.
7. **Migrations** (voir ci-dessous) : `0001` à `0033` ; `php bin/migrate.php --status`
   doit les montrer toutes appliquées.
8. **Premier administrateur** (voir ci-dessous) : sans lui, personne ne peut valider
   les inscriptions.
9. **Tâche planifiée de maintenance** (Hébergement → Tâches planifiées - Cron) :
   `vetnutri/bin/cron.php`, langage PHP 8.x, toutes les heures, journal activé. Purge
   les sessions expirées, les jetons, les anciennes tentatives de connexion, les comptes
   non validés depuis 30 jours et l'historique ancien du catalogue ; vide le contenu des
   anciennes lignes supprimées (`deletedRows`) ; envoie le résumé quotidien des administrateurs. Vérifier son journal
   après le premier passage (« Purge : … »).
10. **Base partagée** : premier import du catalogue (voir « Catalogue partagé : import et
    instantané ») : `exportCatalogRows` sur un poste, envoi du fichier, puis
    `bin/import-catalog.php`.
11. **Site** : construire et envoyer la version web (voir « Version web »).
12. **Vérifications** :
    - `https://vetnutri.fr/api/v1/health` → `{"status":"ok", …}` ;
    - `https://vetnutri.fr/api/v1/legal` → version des conditions ;
    - `https://vetnutri.fr/cgu.html` et `/confidentialite.html` s'affichent ;
    - `https://vetnutri.fr/` ouvre l'écran de connexion de la version web ;
    - en-têtes (`curl -I`) : `Strict-Transport-Security`, `Content-Security-Policy` sur
      le site, `Cache-Control: no-store` sur l'API.
13. **Sauvegardes** :
    - base : sauvegardes automatiques de l'offre (Hébergement → Bases de données →
      Restaurer une sauvegarde : vérifier la fréquence et la durée de conservation de
      l'offre souscrite) et, au moins chaque semaine, un export téléchargé depuis
      l'espace client et rangé chiffré hors d'OVH ;
    - clé maîtresse et `config.php` : copie hors ligne, rangée **à part** de la base
      (une sauvegarde de la base seule ne révèle pas les données chiffrées) ;
    - `var/catalog/` n'a pas besoin de sauvegarde (un nouvel import le reconstruit) ;
      `var/research/` contient des jeux de données transmis : les garder selon
      l'engagement signé, puis les supprimer ;
    - essai de restauration sur une base de test avant l'ouverture, puis tous les
      six mois ; le noter dans l'onglet Serveur de l'administration (alerte sinon).

### Mise à jour

1. Sauvegarder la base (export depuis l'espace client).
2. Envoyer `src/`, `bin/`, `migrations/`, les pages légales de `public/` et
   `public/.htaccess` s'il a changé (jamais `config/config.php` ni la clé).
3. Appliquer les migrations nouvelles (`bin/migrate.php`).
4. Envoyer la nouvelle version du site (fichiers de `siteWeb/`, voir « Version web »).
5. Refaire les vérifications de l'étape 12.

### Migrations

- **Depuis l'application** (serveur déjà en 0028 ou après) : Administration du site > Serveur > « Appliquer
  les migrations », avec un code de double authentification.
- **Avec SSH** : `php bin/migrate.php` (et `--status`).
- **Sans SSH, par tâche planifiée** : créer une tâche ponctuelle sur
  `vetnutri/bin/migrate.php`, consulter son journal, puis la supprimer.
- **Sans SSH, par HTTP** (désactivé par défaut) : dans `config.php`, mettre
  `maintenance.migrate_token_sha256` à l'empreinte d'un jeton long et aléatoire
  (`php -r 'echo hash("sha256", "JETON"), "\n";'`), puis :

  ```bash
  curl -X POST -H "X-Maintenance-Token: JETON" https://vetnutri.fr/api/v1/maintenance/migrate
  ```

  La route répond 404 tant que l'empreinte est absente, 403 pour un mauvais jeton
  (5 essais par IP et par 15 min, dès que la table des tentatives existe). Elle
  fonctionne aussi sur une base **vide** (première installation) : le jeton est vérifié
  avant tout accès à la base. Remettre la valeur à `null` aussitôt après.

Une migration est une suite d'instructions SQL sans `DELIMITER` ; MySQL valide chaque
instruction DDL séparément, donc une migration interrompue doit être corrigée à la main
avant d'être relancée. `0003` est générée (voir ci-dessous) ; une migration déjà
déployée ne se modifie plus.

### Premier administrateur

Un administrateur ne peut être nommé que par un autre, sauf par
`bin/make-admin.php`, à relancer jusqu'au message « Rôle administrateur donné » :

1. la personne s'inscrit par l'application et ouvre le lien de confirmation (compte
   en attente de validation) ;
2. `php bin/make-admin.php son@adresse.fr` : compte activé, espace personnel créé
   (code de sortie 2 : double authentification à activer) ;
3. la personne se connecte et active la double authentification dans son profil
   (obligatoire pour un administrateur, qui ne pourrait plus se connecter sans) ;
4. `php bin/make-admin.php son@adresse.fr` à nouveau : rôle admin donné (code 0).

Sans SSH : tâche planifiée ponctuelle sur `vetnutri/bin/make-admin.php` avec l'adresse
en paramètre, consulter son journal, puis la supprimer. Chaque changement est inscrit
dans `admin_log` (administrateur NULL, `"source": "cli"`). Les administrateurs suivants
se nomment par l'API (`POST /admin/users/{id}/role`).

## Version web (fichiers statiques)

La version web de l'application (Compose Multiplatform, cible wasmJs) est un site statique servi
par Apache **dans le même dossier `public/` que l'API** : même origine, donc le cookie
`__Host-vn_session` et le jeton CSRF fonctionnent sans CORS. Elle n'écrit rien sur le poste :
session par le cookie, données relues à chaque ouverture (`GET …/sync`), chaque enregistrement
envoyé aussitôt (`POST …/sync`), base partagée lue dans l'instantané (`/catalog/snapshot`).

1. Construire : `./gradlew :composeApp:siteWeb` à la racine du dépôt → `composeApp/build/siteWeb/`
   (`index.html`, `vetnutri.js`, `vetnutri.js.LICENSE.txt`, deux `.wasm` (application et moteur
   de rendu), `strings_*.json`, `composeResources/`, environ 15 Mo, 5 Mo une fois compressés), et le guide
   d'utilisation (`guide-utilisateur.pdf`, `user-guide.pdf`, 3 Mo chacun, copiés de `docs/guide_utilisateur/`).
2. Envoyer **le contenu** de ce dossier par SFTP dans `vetnutri/public/`, à côté de `index.php`
   et de `.htaccess` (ne pas les écraser). `DirectoryIndex index.html index.php` sert la page à
   la racine du site ; `/api/…` reste au contrôleur frontal.
3. `public/.htaccess` déclare déjà `application/wasm`, compresse JavaScript (`text/javascript`
   comme `application/javascript`), JSON et `.wasm` (`mod_deflate`), et pose les en-têtes du site
   (hors API, qui envoie les siens) :
   - `Content-Security-Policy` compatible wasm : `default-src 'self'; script-src 'self'
     'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'` (le `<style>` de `index.html`),
     images `self data: blob:`, `connect-src 'self' https://fonts.gstatic.com` (API sur la même
     origine ; le moteur de rendu de Compose télécharge chez Google les polices Noto des
     caractères absents de sa police de base : chinois, exposants de « kg⁰·⁷⁵ », sans quoi ils
     s'affichent en carrés vides), ni objet, ni cadre, ni formulaire ;
   - cache : les `.wasm`, au nom tiré de leur contenu, sont gardés un an (`immutable`) ;
     `index.html`, `vetnutri.js`, `strings_*.json` et `composeResources/` gardent leur nom et
     sont revalidés à chaque ouverture (`no-cache`, réponse 304 s'ils n'ont pas changé : le
     suffixe `-gzip` que `mod_deflate` ajoute à l'ETag est retiré de `If-None-Match`).

   **Mise à jour** : remplacer seulement les fichiers du site (`index.html`, `vetnutri.js*`,
   `*.wasm`, `strings_*.json`, `composeResources/`, `*.pdf`), **sans toucher à `index.php` ni à
   `.htaccess`** ni au reste de `public/` (jamais de copie « miroir » qui supprime ce qui manque
   dans `siteWeb/`). Par exemple :

   ```bash
   rsync -av --exclude index.php --exclude .htaccess composeApp/build/siteWeb/ \
       compte@ssh.cluster0XX.hosting.ovh.net:vetnutri/public/
   ```

   Garder les anciens `.wasm` quelques jours (une page déjà ouverte avant la mise à jour peut
   encore les demander) ; les supprimer ensuite.
4. Ouvrir `https://vetnutri.fr/` : connexion avec un compte validé (et son code de double
   authentification s'il l'a activée).

Essai local (le navigateur n'envoie le cookie `Secure` en HTTP qu'à `localhost`) : servir le
dossier et l'API sur `http://localhost:<port>` par un routeur PHP (`php -S localhost:8091
routeur.php`) qui passe `/api/` à `public/index.php` et sert les autres chemins depuis
`composeApp/build/siteWeb/`.

## Catalogue partagé : export des lignes

Le catalogue (aliments, valeurs nutritionnelles, référentiels, équations, bibliographie,
recettes, conseils, mots-clés) est livré à l'application au format domaine
(`composeApp/src/commonMain/resources/data/vetnutri_export_init.json`). Pour la base
partagée du serveur, il est converti au format des tables Room par l'application
elle-même : import dans une base Room temporaire (même code qu'au premier lancement),
puis relecture brute de chaque table.

```bash
./gradlew :composeApp:exportCatalogRows                       # composeApp/build/catalog/catalog-rows.json
./gradlew :composeApp:exportCatalogRows -Psortie=chemin.json  # chemin relatif à la racine du dépôt
```

```json
{ "format": "vetnutri-room-rows", "roomVersion": 43, "sourceVersion": "3.3.19",
  "tables": { "FOOD": [ { "uuid": "…", "groupAlim": 0, … }, … ], "NUTRIENT_VALUES": [ … ], … } }
```

- Tables : `FOOD`, `NUTRIENT_VALUES`, `ENERGY_PER_SPECIES`, `ESPECES_ALIMENTS`,
  `INDICATIONS_ALIMENTS`, `ALIMENT_BIBLIO_REFS`, `BIBLIO_REFS`, `EQUATIONS`, `REFERENCE_EV`,
  `REFERENCE_EV_EQUATIONS`, `REFERENCE_EV_COEFFICIENTS`, `REFERENCE_EV_NUTRIENTS`,
  `CUSTOM_NUTRIENTS`, `RECETTES`, `ALIMENTS_RECETTES`, `HTML_SECTIONS`,
  `HTML_SECTION_LIBRARIES`, `CONSULTATION_KEYWORDS` (toujours présentes, tableau vide
  si la table l'est).
- Lignes : noms de colonnes Room, dans l'ordre du schéma ; valeurs selon le type SQLite
  stocké (INTEGER → entier, REAL → nombre, TEXT → chaîne, NULL → `null`) ; booléens en
  0/1. Une ligne par ligne de texte, triées par clé primaire.
- Sortie déterministe (aucune date d'export) : deux exécutions donnent le même fichier.
  Avec les données 3.3.19 : environ 59 Mo, 522 072 lignes dont 11 471 aliments et
  506 056 valeurs nutritionnelles.

Le fichier est un artefact de build : il ne se commite pas (ni ici, ni dans `server/`).
Code : `Outils/ExportLignesCatalogue.kt` et `DataBase/LecteurLignesRoom.kt` (desktopMain),
test `ExportLignesCatalogueTest`.

## Catalogue partagé : import et instantané

La base partagée (fiches communes à tous : `workspace_id NULL`, `workspace_scope ''`) se
remplit par import du fichier de lignes ci-dessus ; chaque import qui change quelque chose
publie une **version** (`catalog_versions`). Les clients ne la lisent pas ligne à ligne :
ils téléchargent l'**instantané** de la dernière version (étude, « Bases partagées » et
« Catalogue commun »). Code : `src/Catalog/`, `bin/import-catalog.php`, routes
`src/Routes/catalog.php`.

### Import : `bin/import-catalog.php`

```bash
php bin/import-catalog.php catalog-rows.json [--notes "Mise à jour Ciqual 2026"] [--allow-mass-removal] [--allow-in-place-update]
php bin/import-catalog.php                      # fichier de la config catalog.import_file
php bin/import-catalog.php --rebuild-snapshot   # régénère l'instantané de la dernière version
```

Ligne de commande seulement (404 si le script est appelé par le web). Codes de sortie : 0
(version publiée, ou rien à publier), 1 (refus ou erreur : rien n'est écrit). Le résumé
donne, par table, les lignes créées, modifiées, dépréciées, supprimées, la durée et la
mémoire maximale.

- **Contrôles** (tout refus annule l'import entier, message en français) : `format`
  `vetnutri-room-rows` ; `roomVersion` égal à `DataSchema::ROOM_VERSION` (sinon : mettre le
  serveur à jour ou exporter avec la bonne version de l'application) ; les 18 tables du
  catalogue présentes (une table vide s'écrit `[]`), aucune autre ; chaque ligne validée par
  le **codec de la synchronisation** (`RowCodec` : colonnes exactement Room, types,
  longueurs) ; clé en double refusée (`ESPECES_ALIMENTS` : doublon ignoré, Room l'autorise) ;
  clés étrangères Room : parent d'appartenance présent dans le fichier, fiche citée présente
  dans le fichier ou déjà dans la base partagée, aucune référence à une donnée d'espace
  (`FOOD.RefRation` doit être nul) ; index uniques Room.
- **Même fichier** que la dernière version publiée (empreinte SHA-256, `catalog_versions.source_sha256`) :
  arrêt immédiat, sans lire ni verrouiller la base (« Même fichier que la dernière version
  publiée : rien n'est publié »). La tâche planifiée quotidienne ne coûte donc rien tant que le
  fichier ne change pas.
- **Identifiants réservés** (`catalog_reserved_ids`, migration 0004) : avant d'écrire, l'import
  réserve, dans une transaction validée aussitôt, l'identifiant de chaque fiche racine du fichier
  (`FOOD`, `BIBLIO_REFS`, `EQUATIONS`, `REFERENCE_EV`, `REFERENCE_EV_COEFFICIENTS`,
  `REFERENCE_EV_NUTRIENTS`, `RECETTES`, `ALIMENTS_RECETTES`, `CONSULTATION_KEYWORDS` : clé globale à
  une colonne ; une ligne enfant est protégée par sa fiche). La synchronisation refuse ensuite toute
  création personnelle sous l'un d'eux (`id_unavailable`). Les identifiants du catalogue sont publics
  (livrés avec l'application) : **dès que le fichier de la prochaine version est connu**, le réserver
  sans rien publier : `php bin/import-catalog.php --reserve catalog-rows.json` (« Identifiants
  réservés : N nouveaux, M déjà réservés », et le nombre déjà pris par une fiche personnelle). Une
  réservation reste acquise même si l'import est ensuite refusé.
- **Identifiant déjà pris par une fiche personnelle** (créée avant sa réservation, supprimée
  logiquement ou non) : l'import **ne s'arrête pas**. La fiche est **reprise** dans la base partagée :
  `workspace_id NULL`, `workspace_scope ''` (ses lignes enfants suivent par la clé étrangère
  d'appartenance), `remplacePar` vidé, puis écrasée par le contenu du fichier ; ses lignes enfants
  absentes du fichier sont supprimées comme toute ligne partagée absente. Les rations de l'espace qui
  la citaient citent la fiche partagée, de même identifiant. Chaque reprise est inscrite dans
  `admin_log` (action `catalog_import_takeover`, cible `workspace` = l'espace, détails : table,
  identifiant, état supprimé, version) et comptée dans le résumé (« fiches personnelles reprises »).
  L'espace ne reçoit rien par sa synchronisation : ses appareils reçoivent la fiche par l'instantané,
  sous le même identifiant.
- **Version** : numéro suivant de `catalog_versions` (`published_by` NULL, `notes` : option
  `--notes` ou « Import du catalogue (source 3.3.19). », `snapshot_sha256`). Les lignes créées
  ou modifiées reçoivent `server_revision` = ce numéro (`row_version` + 1 pour une
  modification) ; les autres gardent le leur.
- **Historique** (`catalog_history`) **par fiche** : une ligne par fiche racine créée, modifiée,
  supprimée (action `import`) ou dépréciée (`deprecate`), `row_id` = son identifiant ; les lignes
  enfants (valeurs nutritionnelles, espèces, besoins d'un référentiel…) sont **regroupées** : une
  ligne d'historique par fiche et par table enfant (`table_name` = table enfant, `row_id` =
  identifiant de la fiche), `before_json` et `after_json` étant des objets indexés par la clé propre
  de la ligne dans sa fiche (`"Calcium"`, `"CHIEN"`, l'`uuid` d'un besoin…). Contenu, au format de
  l'instantané (ligne Room, `_server`, `_deleted`) :
  - création : `before_json` NULL, `after_json` `{}` (la base et l'instantané de la version portent
    le contenu) ; les lignes enfants d'une fiche créée par le même import ne sont pas notées ;
  - modification : **colonnes changées seulement**, avant et après ;
  - suppression : ligne complète avant, après NULL (dépréciation : colonnes changées).
  Le retour arrière d'une version se fait depuis l'état courant avec les `before_json`. Volume
  (catalogue 3.3.19) : environ 11 600 lignes d'historique pour la première publication, au lieu
  d'une par ligne Room (522 072, 180 Mo) ; une publication qui change une valeur de chaque aliment
  ajoute une ligne par aliment.
- **Rétention** : `bin/cron.php` supprime l'historique d'import (actions `import` et `deprecate`)
  des versions antérieures aux `catalog.history_versions` dernières (10 par défaut ; 0 : tout
  garder). L'historique des propositions acceptées n'est pas touché.
- **Idempotent** : un fichier identique à la base partagée (même contenu, quelle que soit la
  présentation) ne publie rien : « Aucun changement… la version N reste la dernière ». Les
  nombres à virgule sont comparés exactement (voir `Database::run`).
- **Ligne partagée absente du fichier** : jamais supprimée physiquement (des rations la
  citent). Fiche versionnée (`DataSchema::VERSIONED_TABLES`) : `deprecated = 1` (pour `FOOD`
  la colonne Room, sinon la colonne serveur), elle reste dans l'instantané pour les
  anciennes rations. Autre ligne : `deleted = 1` (absente de l'instantané), sauf si elle
  **appartient** à une fiche versionnée absente elle aussi : elle reste alors telle quelle avec
  sa fiche dépréciée (valeurs nutritionnelles d'un aliment retiré, besoins d'un référentiel
  retiré). Une ligne d'une fiche toujours présente qui manque (une valeur nutritionnelle
  retirée) est supprimée. Une fiche dépréciée par un import précédent qui revient est rétablie
  (`deleted = 0`, `deprecated = 0`) ; une fiche remplacée ou retirée par un administrateur ne
  l'est jamais (voir « Import après une publication »).
- **Retrait massif** : si un import dépréciait ou supprimait plus de 20 % des lignes vivantes
  d'une table (et plus de 10 lignes), il est refusé (fichier tronqué ?) ; `--allow-mass-removal`
  l'accepte.
- **Règle des versions** : une fiche partagée existante **remplacée** (`remplacePar`) ou **citée par
  une donnée d'un espace** (ligne de ration ou de recette, consultation, fiche personnelle ; les
  citations entre fiches de la base partagée elle-même ne comptent pas) dont le fichier changerait
  le contenu en place (ligne principale, ligne enfant modifiée, ajoutée ou retirée) fait **refuser
  tout l'import** : « Le fichier modifierait en place N fiche(s) … : FOOD x (citée), … ». Publier
  plutôt une nouvelle version de ces fiches (`POST /admin/catalog/fiches/{table}/{rowId}/new-version`),
  ou relancer avec `--allow-in-place-update` pour accepter la modification en place en connaissance
  de cause (résumé : « fiches utilisées modifiées en place »). Une fiche dépréciée par un import
  précédent qui revient telle quelle n'est pas une modification. Une fiche personnelle reprise
  (identifiant réservé) suit la même règle : ses rations la citent.
- **Une transaction** pour tout l'import (READ COMMITTED, relancée une fois sur interblocage) et
  un seul import à la fois **par base** : verrou MySQL `GET_LOCK` nommé
  `vetnutri_catalog_import:<sha1 du nom de la base>` (le verrou nommé porte sur toute l'instance
  SQL : deux bases du même serveur, préproduction et production, ne se bloquent pas). Le fichier est
  lu **en flux** (`JsonStreamReader`) : un premier passage vérifie l'en-tête et repère chaque table,
  le second lit les tables dans l'ordre des clés étrangères (`RoomTables::ORDER`), par lots de 500
  lignes (requêtes préparées multi-lignes, toujours sous la limite de 65 535 marqueurs, historique
  compris). Seules les empreintes des clés vues restent en mémoire.
- **Verrous** : les lignes partagées sont relues **sans verrou** (la synchronisation n'écrit jamais
  une ligne partagée, `GET_LOCK` sérialise les imports) ; seules les lignes réellement écrites sont
  verrouillées, jusqu'à la fin de l'import. Un envoi de synchronisation qui crée une ligne citant une
  fiche **modifiée** par l'import en cours attend la fin de l'import (contrôle de clé étrangère
  d'InnoDB) ; au-delà de `innodb_lock_wait_timeout` (50 s), il reçoit 503 `server_busy` et le renvoie.
  Planifier l'import aux **heures creuses**.
- **Journal** : `admin_log`, action `catalog_import`, administrateur NULL, détails `source: cli`,
  version source, nombres de lignes, empreinte de l'instantané.

**Mesures** (catalogue 3.3.19 exporté par `exportCatalogRows` : 522 072 lignes dont 506 056 valeurs
nutritionnelles, fichier de 59 Mo ; MariaDB 10.11 local, PHP 8.3, 4 cœurs) :

| Opération | Durée | Mémoire maximale |
|-----------|-------|------------------|
| Première publication (base vide, réservations comprises) | 38 s | 58 Mo |
| Fichier modifié (une fiche changée, tout le reste comparé) | 30 s | 56 Mo |
| Même fichier que la dernière version (empreinte identique) | 1 s | 8 Mo |

Après la première publication : `NUTRIENT_VALUES` 149 Mo (données et index), `catalog_history`
11 642 lignes (3,6 Mo : une ligne par fiche créée, sans ses lignes enfants), `catalog_reserved_ids` 12 906
identifiants (1,5 Mo). Un mutualisé est plus lent : compter plusieurs minutes et garder une marge
sur `max_execution_time` de la tâche planifiée.

**Sans SSH (OVH)** : envoyer le fichier par SFTP hors de la racine web (par exemple
`~/vetnutri-prive/catalog-rows.json`), le déclarer dans `catalog.import_file`, puis créer
une tâche planifiée **ponctuelle** sur `vetnutri/bin/import-catalog.php` (langage PHP 8.x),
consulter son journal (résumé ou « Import refusé : … ») et la supprimer. Elle peut aussi
rester quotidienne, de préférence la nuit : tant que le fichier ne change pas, elle s'arrête sur
l'empreinte du fichier sans rien lire. Pour réserver les identifiants d'un nouveau fichier avant de
le publier : même tâche avec l'argument `--reserve`.

### Instantané

À chaque publication, l'import écrit `catalog-<version>.json.gz` dans `catalog.snapshot_dir`
(défaut : `var/catalog` du serveur, **hors de `public/`**) : écrit **après** la validation de la
transaction de l'import ou de la publication (verrou nommé toujours tenu), sur une lecture cohérente
(`REPEATABLE READ`, sans verrou de ligne), dans un fichier temporaire renommé ensuite ; son empreinte
enregistrée en dernier rend la version visible (`GET /catalog/version` ne donne que la dernière
version dont l'instantané est en place). Les instantanés antérieurs à la version précédente sont
supprimés (un client peut être en train de télécharger la précédente). Fichier perdu, nouveau
dossier ou publication interrompue avant son instantané : `--rebuild-snapshot` (régénère celui de
la dernière version et l'annonce, sous le verrou nommé du catalogue : refusé pendant une
publication, qui pourrait sinon valider la version suivante entre la lecture du numéro et celle
des lignes).

```json
{"format": "vetnutri-catalog-snapshot", "version": 3, "publishedAt": "2026-12-13T12:00:00Z",
 "roomVersion": 43, "tables": {
"RECETTES": [ … ],
"FOOD": [
{"uuid": "…", "groupAlim": 0, …, "_server": {"version": 1, "deprecated": false, "remplacePar": null}},
…
```

- Tables du catalogue dans l'ordre des clés étrangères (`RoomTables::ORDER`), une ligne de
  table par ligne de texte, triées par clé primaire serveur : contenu déterministe.
- Lignes partagées **non supprimées**, fiches dépréciées comprises (les anciennes rations en
  ont besoin ; l'application les masque des listes).
- Chaque ligne a exactement les colonnes Room (mêmes types que la synchronisation). Les
  fiches versionnées portent en plus `_server` : `version`, `deprecated` (booléen) et
  `remplacePar` (colonnes serveur ; pour `FOOD`, `version` et `deprecated` répètent les
  colonnes Room). Le client retire `_server` avant d'écrire la ligne dans Room.
- `catalog_versions.snapshot_sha256` : SHA-256 du JSON **non compressé**. Catalogue 3.3.19 :
  51 Mo de JSON, **4,1 Mo** compressé.

### `GET /api/v1/catalog/version`

Compte actif. `{"version": 3, "publishedAt": "…Z", "sha256": "…"}` ; 404
`catalog_not_published` tant qu'aucune version n'existe. Léger : le client l'interroge pour
savoir s'il doit télécharger l'instantané.

### `GET /api/v1/catalog/snapshot`

Compte actif (**décision** : la base partagée n'est pas publique ; elle sert les comptes
validés, comme le reste de l'API). Renvoie l'instantané de la dernière version :

- `Accept-Encoding` qui accepte gzip : le fichier tel quel, `Content-Encoding: gzip`,
  `Content-Length` ; sinon décompressé **à la volée, en flux** (jamais chargé en mémoire) ;
- `ETag: W/"<version>-<sha256>"` (faible : le même pour les deux encodages),
  `Cache-Control: private, no-cache` (le client garde sa copie et la revalide),
  `Vary: Accept-Encoding` ;
- `If-None-Match` correspondant (comparaison faible, liste ou `*`) : **304** sans corps ;
- fichier absent : 503 `snapshot_unavailable` (journalisé ; relancer `--rebuild-snapshot`).

Apache (`public/.htaccess`) ne force pas `no-store` sur cette route et ne la recompresse pas
(`no-gzip`).

`?light=1` : **instantané allégé** (`catalog-<version>-light.json.gz`, écrit en même temps que
l'instantané complet) : toutes les tables sauf `NUTRIENT_VALUES`, suivies de
`"nutrientLabels": […]` (libellés distincts des valeurs partagées). `ETag` suffixé `-light`.
Fichier allégé absent (instantané écrit par une version antérieure du serveur) : 404
`light_snapshot_unavailable`, le client lit alors l'instantané complet ; `--rebuild-snapshot`
écrit les deux fichiers. La version web l'utilise et lit les valeurs à la demande.

### Valeurs nutritionnelles à la demande

Compte actif ; lignes de la base partagée seulement (les valeurs d'un espace viennent par sa
synchronisation).

- `POST /api/v1/catalog/nutrient-values` `{"foods": ["<uuid>", …]}` (1000 au plus, sinon 422) :
  `{"labels": ["…"], "values": {"<uuid>": [[indice du libellé, valeur], …]}}` ; un aliment
  inconnu ou sans valeur est absent de `values`.
- `GET /api/v1/catalog/nutrient-values?label=<libellé>` : `{"label": "…", "values": {"<uuid>": valeur}}`,
  la colonne entière d'un nutriment (tri ou filtre d'une liste d'aliments), par l'index
  `idx_NUTRIENT_VALUES_nutrientLabel`.

## Base partagée : propositions et publication

Les comptes proposent des fiches ; les administrateurs décident, puis publient les décisions
ensemble, en une version (étude, « Bases partagées »). Code : `src/Catalog/Fiches.php` (fiche :
lecture, validation, copie, comparaison), `Proposals.php` (propositions, décisions, changements en
attente, nouvelles versions personnelles), `CatalogPublisher.php` (publication),
`Citations.php` (fiches citées) ; routes `src/Routes/proposals.php` et
`src/Routes/admin_catalog.php` ; migration `0005_propositions.sql`.

### Format d'une fiche

Une fiche est une ligne racine d'une table versionnée (`FOOD`, `REFERENCE_EV`, `EQUATIONS`,
`BIBLIO_REFS`, `CUSTOM_NUTRIENTS`) et ses lignes enfants, **au format des lignes Room** (le même
que la synchronisation et l'import, validé par `RowCodec`), et non au format domaine de l'export
de l'application :

```json
{"table": "FOOD", "rowId": "<uuid>",
 "rows": {"FOOD": [{"uuid": "<uuid>", "nameDef": "…", …}],
          "NUTRIENT_VALUES": [{"refAliment": "<uuid>", "nutrientLabel": "Calcium", "value": 1.25}, …],
          "ESPECES_ALIMENTS": [], "INDICATIONS_ALIMENTS": [], "ALIMENT_BIBLIO_REFS": [],
          "ENERGY_PER_SPECIES": []}}
```

- Lignes enfants : `FOOD` → `ESPECES_ALIMENTS`, `INDICATIONS_ALIMENTS`, `NUTRIENT_VALUES`,
  `ALIMENT_BIBLIO_REFS`, `ENERGY_PER_SPECIES` ; `REFERENCE_EV` → `REFERENCE_EV_EQUATIONS`,
  `REFERENCE_EV_COEFFICIENTS`, `REFERENCE_EV_NUTRIENTS` ; les autres tables n'en ont pas. Une table
  absente vaut `[]` ; toute autre table est refusée.
- Exactement une ligne racine, dont l'identifiant (`uuid`, ou `label` pour `CUSTOM_NUTRIENTS`) est
  `rowId` ; chaque ligne enfant pointe vers `rowId` ; pas de clé en double ; 5 000 lignes au plus.
- Fiches citées (bibliographie d'un aliment, équations d'un référentiel, aliment d'une recette…) :
  elles doivent être **partagées** et vivantes (`reference_not_shared`, `reference_missing`, 422) ;
  pour une nouvelle version personnelle, partagées ou de l'espace.
- Erreurs de format : 422 `validation_error`, champ `content`, message qui nomme la table et la
  ligne fautives.
- Le serveur renvoie la fiche **normalisée** : toutes les tables de la famille, lignes triées par
  clé.

### Règle des versions

Une fiche publiée ne change jamais en place :

- **Modification** = nouvelle fiche : nouvel identifiant généré par le serveur (uuid v4 ;
  `CUSTOM_NUTRIENTS` : `<ÉTIQUETTE>_V<n>`, libre là où la fiche sera vue : base partagée et
  créations en attente, et pour une fiche d'un espace, sa portée et les nutriments de groupe qu'il
  lit ; les bases des autres espaces ne sont **pas** consultées, la réponse n'en dirait rien. Une
  étiquette déjà prise dans une base qui reçoit la fiche plus tard se résout dans l'application),
  `version + 1` (aussi dans
  la colonne Room `FOOD.version`), lignes enfants copiées sous le nouvel identifiant (clés uuid
  propres renouvelées). L'ancienne reçoit `deprecated = 1` et `remplacePar = <nouvelle>`. Les
  rations, consultations et fiches qui la citaient la gardent, avec leurs valeurs.
- **Retrait du marché** : `deprecated = 1`, `remplacePar` vide. Rien n'est jamais supprimé.
- Les trois colonnes passent dans la réception de la synchronisation (clé `server`) et dans
  l'instantané (`_server`).

### Propositions (compte actif)

| Route | Rôle |
|-------|------|
| `POST /api/v1/catalog/proposals` | nouvelle proposition → **201** `{proposal}` |
| `GET /api/v1/catalog/proposals?mine=1&limit=&offset=` | mes propositions, plus récentes d'abord, sans le contenu |
| `GET /api/v1/catalog/proposals/{id}` | détail (auteur ; administrateur validé par TOTP) ; **404** pour tout autre compte |
| `PATCH /api/v1/catalog/proposals/{id}` | modification par l'auteur (`pending`, `needs_info`) ; repasse en `pending` |
| `POST /api/v1/catalog/proposals/{id}/withdraw` | retrait par l'auteur (`pending`, `needs_info`) |

Corps de création :

```json
{"kind": "revision", "targetTable": "FOOD", "targetId": "<uuid partagé>",
 "content": {…fiche…}, "justification": "Calcium corrigé", "source": "Fiche fabricant 2026"}
```

- `kind: "revision"` : fiche partagée vivante, non dépréciée (`fiche_not_found` 404,
  `fiche_replaced` 409) ; `content` obligatoire, avec le même identifiant.
- `kind: "creation"` avec `workspaceId` et `targetId` : proposer une **fiche personnelle** de cet
  espace (`Access::require`, vétérinaire ou responsable ; non-membre : 404). Le contenu est **lu
  sur le serveur** (`content` refusé) ; une seule proposition ouverte ou acceptée non publiée par
  fiche (`proposal_exists`, 409).
- `kind: "creation"` sans espace : contenu libre, `targetId` refusé ; l'identifiant définitif sera
  généré à l'acceptation.
- `justification` obligatoire (≤ 5 000 caractères), `source` facultative (≤ 2 000).
  Justification, source et réponse sont **chiffrées** avec la clé système ; le contenu (données du
  catalogue) ne l'est pas.
- `PATCH` : `rowVersion` obligatoire (verrou optimiste : **409 `row_version_mismatch`** avec la
  `rowVersion` actuelle) ; `justification`, `source` (null l'efface), `content` (révision ou
  création libre ; pour une fiche personnelle, le contenu est relu sur le serveur à chaque
  modification).
- États : `pending`, `needs_info`, `accepted`, `refused`, `withdrawn` (action impossible dans
  l'état : 409 `invalid_status`). `accepted` dès la décision ; `published: true` et
  `catalogVersion` une fois publiée ; `resultId` : identifiant de la fiche qui sera publiée.
  **Seuls `published: true` / `catalogVersion` signifient « dans la base partagée »** : une
  proposition `accepted` non publiée repasse en `pending` si un administrateur annule le changement
  en attente (courriel à l'auteur). Écart assumé avec l'étude (qui ne passe à `accepted` qu'à la
  publication) : l'auteur est prévenu de la décision sans attendre la publication groupée.
- Détail d'une proposition de fiche personnelle dont l'auteur n'est plus vétérinaire ou
  responsable de l'espace d'origine : `content: null` (il ne relit plus la fiche de cet espace).
- **Courriel** à l'auteur à chaque changement d'état décidé par un administrateur (acceptée,
  refusée, complément demandé avec la réponse, remise en attente) et à la publication (lien vers
  `base_url/mes-propositions`). Aucun courriel pour ses propres actions.

### Administration (`AUTH_ADMIN` : rôle admin et session validée par TOTP ; sinon 403)

| Route | Rôle |
|-------|------|
| `GET /api/v1/admin/catalog/proposals?status=pending&kind=&table=&limit=&offset=` | file, plus anciennes d'abord (`status=all` : tout) ; `{proposals, total}`, avec l'auteur |
| `GET /api/v1/admin/catalog/proposals/{id}/diff` | comparaison avec la fiche actuelle |
| `POST /api/v1/admin/catalog/proposals/{id}/accept` `{rowVersion, content?, response?}` | accepte (avec retouche si `content`) → changement en attente |
| `POST /api/v1/admin/catalog/proposals/{id}/refuse` `{rowVersion, response}` | refuse (réponse obligatoire) |
| `POST /api/v1/admin/catalog/proposals/{id}/request-info` `{rowVersion, response}` | demande un complément (`needs_info`) |
| `GET /api/v1/admin/catalog/fiches?table=&q=&limit=` | recherche dans la base partagée → `{fiches, more}` |
| `GET /api/v1/admin/catalog/fiches/{table}/{rowId}` | fiche entière → `{content, version, pending}` |
| `POST /api/v1/admin/catalog/fiches` `{table, content}` | nouvelle fiche partagée → 201 `{pendingChange}` |
| `POST /api/v1/admin/catalog/fiches/{table}/{rowId}/new-version` `{content}` | nouvelle version directe → 201 |
| `POST /api/v1/admin/catalog/fiches/{table}/{rowId}/deprecate` `{reason?}` | retrait du marché → 201 |
| `GET /api/v1/admin/catalog/pending` | changements en attente de publication |
| `DELETE /api/v1/admin/catalog/pending/{id}` | annule un changement non publié → 204 ; sa proposition repasse en `pending` |
| `POST /api/v1/admin/catalog/publish` `{notes}` | publie tout ce qui attend → 201 |

- **Comparaison** : `{proposal, base, tables: [{table, rows: [{key, status, columns | row}],
  unchanged}], summary: {added, removed, changed, unchanged}}`. `base` : `shared` (révision, comparée à
  la fiche partagée actuelle) ou `null` (création : toutes les lignes sont ajoutées). Ligne `changed` :
  colonnes changées `{column, before, after, deltaPercent}` (écart relatif en %, nombres seulement,
  null si l'avant vaut 0) ; `added` / `removed` : la ligne entière.
- **Décisions et verrou optimiste** : `rowVersion` (obligatoire, 422 sinon) est la version de la
  proposition que l'administrateur a relue (`proposal.rowVersion` de la comparaison). Si l'auteur
  l'a modifiée depuis (`PATCH`), **409 `row_version_mismatch`** avec la `rowVersion` actuelle et
  rien n'est décidé : relire la comparaison, puis décider de nouveau.
- **Accepter ne publie rien** : la décision devient un **changement en attente**
  (`catalog_pending_changes`), un seul par fiche (`pending_change_exists`, 409). Actions :
  `new_version` (révision acceptée, ou modification directe), `create` (création libre, fiche
  personnelle retouchée, création directe), `retire`, `accept_personal` (fiche personnelle sans
  retouche). Le nouvel identifiant est choisi et **réservé** (`catalog_reserved_ids`) dès la
  décision ; il figure dans `newId` et dans `resultId` de la proposition.
- **Fiche personnelle sans retouche** : elle doit être encore identique au contenu proposé
  (`personal_fiche_changed`, 409 : l'auteur met sa proposition à jour), et son auteur encore
  vétérinaire ou responsable de l'espace d'origine (**409 `author_no_longer_member`** ; revérifié à
  la publication : `pending_change_invalid`). Un ancien membre d'un cabinet ne fait donc pas passer
  une fiche du cabinet dans la base partagée ; une acceptation **avec retouche** reste possible (elle
  crée une nouvelle fiche partagée et laisse celle du cabinet intacte). À la publication, elle
  **change de propriétaire** et garde son identifiant (voir « Synchronisation » plus bas). Tant
  qu'elle attend, la synchronisation et `new-version` la refusent (`pending_publication`).
- **Avec retouche** (`content` à l'acceptation) : nouvelle fiche partagée (nouvel identifiant,
  version 1) ; la fiche personnelle reste à son auteur, inchangée.
- **Publication** : verrou `GET_LOCK` de l'import (`CatalogImporter::lockName`), pris sans
  attendre : une autre publication ou un import en cours → **409 `catalog_busy`**. Puis une seule
  transaction : nouvelle ligne `catalog_versions` (administrateur, notes, empreinte du fichier
  importé reprise de la version précédente), chaque changement appliqué et revérifié (fiche visée
  encore vivante, références encore partagées, identifiant encore libre ; sinon **409
  `pending_change_invalid`** avec `pendingChangeId` et **rien n'est publié**), une ligne
  `catalog_history` par fiche (`create`, `new_version` avec la fiche avant et après, `retire`,
  `accept_personal`), propositions marquées `catalog_version`, changements en attente supprimés.
  Les révisions des espaces dont une fiche passe dans la base partagée sont prises **en premier**,
  dans l'ordre de leurs identifiants (comme la synchronisation : révision, puis lignes), pour ne pas
  croiser ses verrous. **L'instantané est écrit après la validation**, hors de la transaction (lecture
  cohérente sans verrou de ligne, verrou nommé du catalogue toujours tenu) : les envois de ces
  espaces n'attendent que les écritures de la publication (quelques millisecondes), pas les secondes
  de l'écriture du fichier. La version n'est annoncée (`GET /catalog/version`, nouvel `ETag`) qu'une
  fois son instantané en place ; s'il échoue, la publication reste faite (`sha256` null dans la
  réponse, erreur journalisée), les clients restent sur la version précédente et
  `--rebuild-snapshot` le refait. Un fichier temporaire d'instantané abandonné (processus arrêté)
  de plus d'une heure est supprimé à l'écriture suivante. Puis courriel à chaque auteur. Rien à
  publier : 409 `nothing_to_publish`. Réponse : `{version, publishedAt, sha256, changes,
  proposals}`.
- **Journal** (`admin_log`, dans la transaction de l'action, identifiants seulement, jamais la
  réponse ni le motif) : `catalog_proposal_accept`, `catalog_proposal_refuse`,
  `catalog_proposal_request_info`, `catalog_fiche_create`, `catalog_fiche_new_version`,
  `catalog_fiche_retire`, `catalog_pending_cancel`, `catalog_publish`.
- **Import après une publication** : l'import planifié du **même** fichier s'arrête sur son
  empreinte (reprise par la publication). Un **nouveau** fichier (exporté de l'application, qui
  ignore les décisions du serveur) ne les défait pas :
  - une fiche **remplacée** (`remplacePar`) ou **retirée du marché** (ligne `retire` de
    `catalog_history`) garde `deprecated = 1` même si le fichier la donne active (colonne Room de
    `FOOD` comme colonne serveur des autres tables ; résumé : « retirées par un administrateur,
    laissées retirées ») ;
  - une fiche **née d'une publication** (création, nouvelle version, fiche personnelle acceptée)
    absente du fichier est **gardée** telle quelle, pas dépréciée (résumé : « publiées par un
    administrateur, gardées ») : seul un retrait décidé (`…/deprecate`) la retire, si bien que la
    chaîne `remplacePar` aboutit toujours à une fiche vivante ;
  - le contenu d'une fiche remplacée ou utilisée ne change pas en place (« Règle des versions »
    de l'import, ci-dessus).

### Nouvelle version d'une fiche personnelle

`POST /api/v1/workspaces/{id}/catalog/{table}/{rowId}/new-version` `{content}` (vétérinaire ou
responsable ; non-membre : 404 ; lecture, assistant : 403) : même règle des versions pour une fiche
**personnelle** de l'espace. Une révision de l'espace (`Revisions::next`), une transaction :
nouvelle fiche (identifiant du serveur, `version + 1`), ancienne dépréciée avec `remplacePar`.
Réponse **201** `{id, replaces, version, revision}` ; les lignes arrivent par la réception de la
synchronisation. Fiche absente ou d'un autre espace : 404 `fiche_not_found` ; supprimée : 409
`fiche_deleted` ; déjà remplacée : 409 `fiche_replaced` ; en attente de publication dans la base
partagée : 409 `pending_publication`.

### Synchronisation et fiches versionnées

- **`versioned_row_in_use`** (`rejected`) : une fiche versionnée personnelle (racine ou ligne
  enfant) **citée** par une ligne vivante (ligne de ration ou de recette pour un aliment,
  consultation pour un référentiel — `referenceGeneraleId` et `referencesMaladiesJson` —,
  référentiel pour une équation, aliment, équation ou besoin pour une référence bibliographique,
  valeur nutritionnelle pour un nutriment personnalisé) ne se modifie plus en place : passer par
  `new-version`. Une citation créée dans le même envoi ne compte pas (fiche et ration créées
  ensemble) ; une suppression de la ligne qui cite, dans le même envoi, lève le refus. Supprimer
  la racine reste permis (règles habituelles, `still_referenced` compris), sauf si une ligne d'un
  **autre** espace la cite (fiche de groupe : `still_referenced`).
- Seules comptent les citations de l'espace propriétaire et celles d'un autre espace qui a pu lire
  la fiche (fiche de groupe citée pendant qu'elle lui était visible, `catalog_share_grants`) : un
  espace qui écrit l'identifiant d'un référentiel inconnu dans une consultation (colonne non
  vérifiée) ne fige ni ne bloque la fiche de quelqu'un d'autre. Un seul comptage par fiche et par
  envoi ; égalités indexées d'abord (migration 0007), listes (`referencesMaladiesJson`) ensuite.
- **`fiche_replaced`** (`rejected`) : fiche personnelle remplacée par une nouvelle version
  (`remplacePar` renseigné) : ni mise à jour, ni restauration, ni écriture d'une ligne enfant (même
  non citée) ; seule sa suppression reste permise.
- **`pending_publication`** (`rejected`) : fiche personnelle acceptée telle quelle, en attente de
  publication.
- Ligne enfant (création comprise) sous une fiche **partagée** : `read_only` / `shared_row`.
- **Réception** : les lignes des tables versionnées portent `server: {version, deprecated,
  remplacePar}` (à côté de `row`, jamais renvoyé dans un envoi). Une fiche personnelle passée dans
  la base partagée revient une fois dans la réception de son espace d'origine, dans une révision de
  l'espace prise à la publication : chaque ligne (racine et enfants) avec `deleted: false` et
  `movedToShared: <version du catalogue>`. Le client ne la supprime pas (les rations la citent) :
  il la considère comme partagée (lecture seule) et la retrouve dans l'instantané de cette version.
  Les envois suivants sur ces lignes reçoivent `read_only`, y compris pour un nutriment personnalisé
  (clé à portée : la ligne n'est plus dans la portée de l'espace, `catalog_transfers` le dit).

## Groupes et partage des bases personnelles

Un compte partage ses fiches personnelles (aliments, référentiels, équations, références
bibliographiques, nutriments personnalisés) avec d'autres comptes sans passer par la base partagée
(étude, « Partage de bases personnelles »). Code : `src/Catalog/CatalogGroups.php` (groupes,
membres, invitations, partages), `GroupVisibility.php` (règle de visibilité, citations),
`GroupCatalog.php` (fiches de groupe, duplication) ; routes `src/Routes/catalog_groups.php` ;
migration `0006_visibilite_groupes.sql`.

**Un membre de groupe est un espace** : l'espace personnel d'un compte invité par son adresse, ou un
cabinet / une école (tous ses membres, lecture comprise, voient alors les partages). Les décisions
d'un espace (créer un groupe en son nom, accepter, refuser, quitter) sont prises par un
**responsable de l'espace** ; partager, arrêter un partage et dupliquer : vétérinaire ou
responsable. Un compte est **responsable du groupe** s'il est responsable d'un espace membre accepté
avec le rôle `responsable` du groupe.

### Groupes (compte actif)

| Route | Rôle |
|-------|------|
| `POST /api/v1/catalog/groups` `{name, workspaceId?}` | crée un groupe ; l'espace (défaut : espace personnel ; responsable de l'espace, sinon 404/403) en est responsable → **201** `{group}` |
| `GET /api/v1/catalog/groups` | groupes où l'un de mes espaces est invité ou membre : `{id, name, myRole, myWorkspaces: [{workspaceId, role, status, canDecide, invitedBy, invitedAt}], memberCount, createdAt}` |
| `GET /api/v1/catalog/groups/{id}` | même chose, avec `members` (membres acceptés) si l'un de mes espaces est membre accepté ; `null` pour un invité |
| `PATCH /api/v1/catalog/groups/{id}` `{name}` | renomme (responsable du groupe) |
| `DELETE /api/v1/catalog/groups/{id}` | supprime le groupe, ses membres et ses partages (responsable du groupe) → 204 |
| `POST /api/v1/catalog/groups/{id}/invitations` `{email}` | invite l'espace personnel du compte de cette adresse (responsable du groupe) → **202** toujours identique |
| `POST /api/v1/catalog/groups/{id}/invitations` `{workspaceId}` | invite un espace dont l'invitant est membre (sinon 404) → **201** `{member}` ; déjà membre : 409 `already_member` |
| `POST /api/v1/catalog/groups/{id}/invitations/cancel` `{email}` | annule l'invitation en attente de cette adresse → 204 (même réponse si l'adresse est inconnue) |
| `POST /api/v1/catalog/groups/{id}/accept` `{workspaceId?}` | accepte (responsable de l'espace invité ; sans `workspaceId` : le seul espace invité dont on est responsable) |
| `POST /api/v1/catalog/groups/{id}/decline` `{workspaceId?}` | refuse |
| `POST /api/v1/catalog/groups/{id}/leave` `{workspaceId?}` | quitte (responsable de l'espace ; défaut : espace personnel) → 204 |
| `PATCH /api/v1/catalog/groups/{id}/members/{workspaceId}` `{role}` | `responsable` ou `membre` d'un membre accepté (responsable du groupe) |
| `DELETE /api/v1/catalog/groups/{id}/members/{workspaceId}` | retire un espace, invitation en attente comprise (responsable du groupe) → 204 |

- Groupe dont aucun de mes espaces n'est invité ou membre : **404 `group_not_found`**, comme un groupe
  inexistant. Action de gestion par un simple membre : 403 `insufficient_group_role`.
- **Jamais sans responsable** : rétrograder, retirer ou faire partir le dernier espace responsable
  accepté alors qu'il reste d'autres membres : 409 `last_responsable`. Le dernier membre accepté qui
  part (ou est retiré) supprime le groupe. Les changements de membres verrouillent la ligne du groupe.
- **Invitation par adresse** (prudence RGPD) : réponse 202 identique que l'adresse ait un compte actif
  ou non, qu'elle soit déjà invitée ou membre ; courriel (`catalogGroupInvitation` : nom du groupe et
  de l'invitant, lien `base_url/groupes`) seulement au compte actif nouvellement invité. Rien n'est
  stocké pour une adresse inconnue. Une invitation **n'apparaît pas** dans la liste des membres tant
  qu'elle n'est pas acceptée : sinon la liste dirait à l'invitant que l'adresse a un compte. Elle
  s'annule par l'adresse (`invitations/cancel`). Un espace qui a refusé peut être invité de nouveau
  (nouveau courriel).
- **Aucune adresse électronique** n'est jamais renvoyée, pas même celle que l'invitant a saisie.
  Un membre est affiché par le nom du cabinet ou de l'école, ou par le **nom affiché** du titulaire
  d'un espace personnel (`{workspaceId, type, name, role, status, mine, since}`), seulement aux membres
  acceptés ; l'invité voit le nom du groupe, le nom de son invitant et le nombre de membres.
- Nom du groupe chiffré avec la clé système (`catalog_groups.name_enc`).
- Quitter un groupe ou en être retiré supprime les partages de l'espace avec ce groupe.

### Partages (`/api/v1/workspaces/{id}/catalog/shares`)

| Route | Rôle |
|-------|------|
| `POST …/catalog/shares` `{groupId, table?, rowId?}` | partage une fiche personnelle de l'espace (`table` versionnée et `rowId`) ou toute sa base (ni l'un ni l'autre) → **201** `{share}` (200 si déjà partagé) |
| `GET …/catalog/shares` | partages de l'espace (tout membre) : `{id, groupId, groupName, scope: fiche\|base, table, rowId, createdBy, createdAt}` |
| `DELETE …/catalog/shares/{shareId}` | arrête un partage → 204 |

Vétérinaire ou responsable de l'espace propriétaire, membre **accepté** du groupe (sinon 404
`group_not_found`) ; fiche absente, supprimée ou d'un autre espace : 404 `fiche_not_found`. Une
**nouvelle version** (`new-version`) d'une fiche partagée fiche par fiche est partagée avec les mêmes
groupes (l'ancienne aussi, pour les rations qui la citent).

### Visibilité (calculée par le serveur)

Une fiche est lisible par un espace V si elle est partagée (base partagée), personnelle de V, ou
personnelle d'un autre espace O et :

- **`shared`** : partagée par O, fiche par fiche ou base entière, avec un groupe dont O **et** V sont
  membres **acceptés** (une invitation en attente ne voit rien) ; fiche vivante (dépréciée comprise :
  les anciennes rations la citent) ;
- **`reference`** : fiche de O citée par une fiche lisible de O (référence bibliographique d'un
  aliment, équation d'un référentiel…), nécessaire pour la lire ; seules les fiches du même
  propriétaire sont ajoutées ainsi (une fiche d'un troisième espace n'est fournie que si elle est
  lisible par V pour son propre compte ; sinon la citation arrive seule, à afficher comme
  indisponible) ;
- **`withdrawn`** : plus partagée (partage arrêté, départ ou suppression du groupe), mais **citée par
  une ligne vivante de V** (ligne de ration, recette, consultation — `referenceGeneraleId`,
  `referencesMaladiesJson` —, fiche personnelle) qui l'a citée pendant qu'elle était visible. Une fiche
  retirée qui n'est plus citée n'est plus lisible.

« Citée pendant qu'elle était visible » : chaque écriture d'une ligne qui cite une fiche d'un autre
espace visible à ce moment (synchronisation, nouvelle version, duplication) l'inscrit dans
`catalog_share_grants`. Sans cette trace, une colonne non vérifiée (`CONSULTATIONS.referenceGeneraleId`)
suffirait à lire la fiche de n'importe quel espace. L'inscription ne couvre que des citations
**continues** : dès que plus aucune ligne vivante de V ne cite la fiche (ligne supprimée, cascade
comprise, ou modifiée dans un envoi ; à défaut, à la lecture suivante), elle est effacée ; une
nouvelle citation par une colonne non vérifiée ne la ranime pas.

### `GET /api/v1/workspaces/{id}/catalog/visible?since=<empreinte>`

Tout membre de l'espace. Fiches de groupe lisibles, au format des lignes de la synchronisation, en
lecture seule :

```json
{"unchanged": false, "fingerprint": "<sha256>",
 "owners": [{"workspaceId": "…", "type": "personal", "name": "Dr Alice Durand"}],
 "groups": [{"id": "…", "name": "Club"}],
 "fiches": [{"table": "FOOD", "rowId": "…", "ownerWorkspaceId": "…", "access": "shared",
             "groups": ["…"], "listed": true}],
 "changes": [{"table": "FOOD", "row": {…}, "deleted": false, "rowVersion": 1, "revision": 7,
              "updatedAt": "…", "server": {"version": 1, "deprecated": false, "remplacePar": null},
              "owner": {"kind": "group", "workspaceId": "…", "name": "Dr Alice Durand"},
              "access": "shared"}]}
```

- `changes` : ligne principale de chaque fiche et ses lignes enfants vivantes, dans l'ordre
  topologique des tables (`RoomTables::ORDER`). `revision` est celle de l'espace propriétaire (sans
  signification pour le client). `listed` : à proposer dans les listes (`shared` et ni remplacée ni
  retirée) ; les autres fiches servent seulement aux lignes qui les citent.
- **Choix : liste complète + empreinte**, pas de réception par révision. La liste mêle des fiches de
  plusieurs espaces propriétaires (chacun sa suite de révisions) et change aussi sans écriture de
  ligne (partage ajouté ou arrêté, invitation acceptée, départ). `fingerprint` est calculée **sans
  lire les lignes** : sha256 de la liste des fiches lisibles (propriétaire, table, identifiant,
  accès, groupes), des agrégats de leurs lignes (pour chaque table de fiche et ses tables enfants
  et chaque propriétaire : nombre de lignes, de lignes supprimées, `server_revision` la plus haute)
  et des noms affichés. Elle change quand le contenu renvoyé peut changer, et **pas** quand le
  propriétaire écrit ailleurs (consultation, pesée) : chaque écriture d'un membre ne fait plus
  relire toute la liste aux autres. C'est aussi l'`ETag` (`If-None-Match`
  correspondant : **304**) et la valeur de `since` : liste inchangée →
  `{"fingerprint": "…", "unchanged": true}` sans les lignes, **sans les lire ni les encoder**. Le
  client remplace sinon sa copie des fiches de groupe par la liste reçue (une fiche absente de la
  liste n'est plus lisible).
- **Réponse en flux** : liste changée, les lignes sont lues table par table, par paquets de
  500 fiches (requêtes non tamponnées), encodées et écrites dans un **fichier temporaire**
  (`php://temp` : en mémoire jusqu'à 2 Mo, puis sur disque) pendant la transaction de lecture, puis
  envoyées après sa fin : un client lent ne garde ni la vue de lecture (purge InnoDB) ni un curseur
  ouvert (`net_write_timeout`), et une erreur de lecture donne encore une vraie réponse d'erreur.
  `changes` vient en premier, puis `fiches`, `owners`, `groups`. Mémoire du serveur bornée (mesuré
  sur MariaDB locale : 90 000 lignes, réponse de 29,4 Mo en 0,8 à 0,9 s et 5 Mo ; 150 000 lignes,
  49 Mo en 1,8 à 2,1 s et 7 Mo ; liste inchangée, `since` ou `If-None-Match` : 0,12 s pour 90 000
  lignes, 0,2 s pour 150 000, même juste après une écriture du propriétaire hors de ses fiches,
  qui coûtait avant une relecture complète). Le `fingerprint` du corps et l'`ETag` sont ceux de
  l'état lu. Pas de pagination : une base entière partagée avec un groupe se lit en une fois, mais
  sans limite de mémoire côté serveur. Une erreur pendant l'envoi laisse un corps incomplet (JSON
  invalide, journalisé) : le client recommence au passage suivant.
- Ces lignes ne passent **jamais** par `GET …/sync` de l'espace qui les voit.

### `POST /api/v1/workspaces/{id}/catalog/duplicate` `{table, rowId}`

« Dupliquer dans ma base » (vétérinaire ou responsable) : copie personnelle d'une fiche **partagée**
ou d'une fiche de groupe **lisible** par l'espace (sinon 404 `fiche_not_found`, sans dire si elle
existe ailleurs). Nouvel identifiant (uuid v4 ; nutriment personnalisé : son étiquette si elle est
libre pour l'espace — base partagée, sa portée, nutriments de groupe qu'il lit —, sinon
`<ÉTIQUETTE>_V<n>`), version 1, lignes enfants copiées (clés uuid propres
renouvelées), fiches citées gardées (elles doivent rester citables par l'espace), dans une révision
de l'espace → **201** `{id, table, source, revision}` ; la copie arrive par la synchronisation et se
modifie librement.

### Synchronisation et fiches de groupe

- **Citer** une fiche de groupe lisible : ligne de ration ou de recette (`refAlimUnif`), fiche
  personnelle (`REFERENCE_EV_EQUATIONS.equationId`, `ALIMENT_BIBLIO_REFS.biblioRefUuid`,
  `EQUATIONS.bibRef`, `REFERENCE_EV_NUTRIENTS.biblioRefId`), consultation (non vérifiée, comme
  avant) : permis. Fiche non lisible : `reference_missing`, comme une fiche inexistante. Une citation
  existante reste valide après le retrait (mise à jour de la ligne qui cite).
- **Seul le propriétaire modifie** une fiche de groupe : les envois des autres espaces reçoivent
  `id_unavailable` (ligne principale) ou `parent_missing` (ligne enfant), sans rien révéler ; idem
  `new-version` et les partages (404). « Proposer pour la base partagée » : son propriétaire seulement
  (fiche personnelle de l'espace de la proposition).
- Une fiche citée par un membre (ration, fiche…) ne se modifie plus en place
  (`versioned_row_in_use`, la règle compte les citations des espaces qui l'ont citée pendant
  qu'elle leur était visible) et sa ligne principale **ne se supprime pas** (`still_referenced`) :
  arrêter le partage suffit à la retirer des listes.
- **Concurrence** : le membre qui cite une fiche de groupe en lit la ligne principale avec un verrou
  partagé ; le propriétaire verrouille la ligne principale (`FOR UPDATE`) avant de compter les
  citations d'une modification ou d'une suppression. Une suppression et une citation simultanées
  ne passent donc pas toutes les deux.
- Limites : un nutriment personnalisé partagé se lit mais ne se cite pas d'un autre espace (sa clé est
  une étiquette propre à chaque base, comme dans la base Room du client) ; une fiche de groupe passée
  dans la base partagée (proposition acceptée telle quelle) sort des fiches de groupe et se lit dans
  l'instantané.

## Notation d'examen en ligne (écoles)

Conception : [docs/NOTATION_EXAMEN_EN_LIGNE.tex](../docs/NOTATION_EXAMEN_EN_LIGNE.tex). Code :
`src/Exam/`, `src/Routes/exams.php` ; migrations `0008_examens.sql` (`school_students`, `exams`,
`exam_submissions`, `exam_results`) et `0009_identite_remises.sql` (identité de l'étudiant figée sur
chaque remise) ; tests : `tests/Integration/ExamensTest.php`.

- **Étudiant** : compte personnel inscrit dans une école par une clé d'invitation de rôle `etudiant`
  (`POST /api/v1/workspaces/{école}/invitations {role: "etudiant", …}`, école seulement : 422 sinon),
  utilisée à l'inscription (`invitationKey`) ou par `POST /api/v1/invitations/redeem` (qui ne lui
  renvoie que `id`, `type`, `name` et `role` de l'école, jamais ses coordonnées). Il n'est
  **pas** membre de l'école : `/workspaces/{école}/…` lui répond 404 et l'école n'apparaît pas dans
  `/workspaces`. `etudiant` n'est jamais un rôle de membre.
- **Enseignant** : vétérinaire ou responsable de l'école (les autres membres lisent la liste des
  examens, sans copie ni écriture : 403).
- Chiffré avec la clé de l'école : identité de l'étudiant (nom, courriel, numéro ; à l'inscription
  et figée sur chaque remise : la copie garde son auteur après le départ de l'étudiant), copie, nom de
  l'animal, note et détail.

| Route | Effet |
|-------|-------|
| `GET /api/v1/workspaces/{id}/exams` · `GET …/exams/{examId}` | examens de l'école (membre) |
| `POST /api/v1/workspaces/{id}/exams` `{examCode, exerciseCode, title, instructions, opensAt, closesAt, status}` | crée (vétérinaire, responsable) → **201** ; hors école : 403 `not_a_school` ; identifiants pris : 409 `exam_code_taken` |
| `PATCH …/exams/{examId}` `{…, rowVersion}` | modifie, clôt (`status: "clos"`), rouvre ; version périmée : 409 `exam_version_mismatch` |
| `DELETE …/exams/{examId}` | supprime un examen sans remise (sinon 409 `exam_has_submissions`) → 204 |
| `GET …/exams/{examId}/submissions[?withCopies=1[&offset=n]]` | copies remises : identité (figée à la remise, sinon celle de l'inscription ; `enrolled`), remise (`attempt`), note enregistrée. Sans `withCopies` : toutes les remises, sans leur contenu. Avec : une page de copies bornée en volume (12 Mo, une copie au moins) à partir de `offset` ; `nextOffset` donne la page suivante (null : fin) |
| `PUT …/exams/{examId}/results` `{results: [{submissionId, attempt, score, maxScore, detail: [{label, points, maxPoints, ok}], comment}]}` | enregistre des notes ; `attempt` = remise notée (obligatoire, 422 au-delà de la remise actuelle) → `{saved, outdated, exam}` |
| `POST` / `DELETE …/exams/{examId}/results/publish` | publie (examen clos ou clôture passée, sinon 409 `exam_still_open`) / dépublie les notes → examen |
| `GET /api/v1/workspaces/{id}/students` | étudiants inscrits (vétérinaire, responsable) |
| `DELETE /api/v1/workspaces/{id}/students/{userId}` | retire un étudiant (responsable) → 204 |
| `GET /api/v1/student/schools` · `PATCH /student/schools/{id}` `{studentNumber}` · `DELETE /student/schools/{id}` | écoles de l'étudiant, numéro d'étudiant, quitter l'école |
| `GET /api/v1/student/exams` · `GET /student/exams/{examId}` | examens publiés ou clos de ses écoles (jamais les brouillons), sa remise, sa note **si publiée** et si l'examen n'accepte plus de copies |
| `POST /api/v1/student/exams/{examId}/submission` `{copy, studentNumber?}` | rend la copie (export JSON : un animal, au moins une consultation ; 4 Mio au plus : 413 `copy_too_large`) ; hors période ou examen clos : 409 `exam_not_open` / `exam_closed` |

Une nouvelle remise avant la clôture **remplace** la précédente (même ligne, `attempt` + 1) ; une note
reste celle de la remise réellement notée (`attempt` envoyé par le client, celui de la copie chargée) :
envoyée après une nouvelle remise, elle est marquée `outdated` (chez l'étudiant et l'enseignant, et
comptée dans la réponse du `PUT`). La publication attend la clôture : aucun étudiant ne lit sa note ni
le barème pendant qu'il peut encore rendre une copie.

## Cas envoyés pour avis ou correction

Hors examen aussi : un compte actif envoie la fiche d'un animal (export JSON de l'animal entier, 4 Mo au
plus), chiffrée par la clé du site. Cas **figé** : le contenu de l'envoi ne change plus. Cas **vivant**
(`live`) : l'application de l'auteur renvoie le contenu quand la fiche change. Sans `expiresInDays`, le lien
vaut jusqu'à son retrait. **Boîte de dépôt** : lien permanent d'un compte (un enseignant) où d'autres comptes
déposent leurs cas ; il ne sert qu'à déposer, jamais à lire, et son propriétaire peut le relire (jeton gardé
chiffré). Migrations `0015_cas_envoyes.sql` et `0017_cas_vivants_et_depots.sql`, service
`src/Cases/SharedCases.php`.

| Route | Rôle |
|-------|------|
| `GET /api/v1/cases` | `{sent, received}` |
| `POST /api/v1/cases` `{title, content, message?, anonymized?, expiresInDays?, live?, animalId?, dropbox?}` | 201 `{case, token}` ; le jeton du lien n'est donné qu'ici (empreinte SHA-256 en base) ; `animalId` : animal d'origine, rendu à l'auteur seul ; `dropbox` : lien de dépôt (`…#depot=<jeton>`), le propriétaire de la boîte reçoit le cas (404 `dropbox_not_found`, 422 dans sa propre boîte) |
| `POST /api/v1/cases/{id}/content` `{content}` | l'auteur d'un cas vivant renvoie sa fiche (409 `shared_case_frozen` pour un cas figé ; sans effet si rien n'a changé) |
| `GET`, `POST /api/v1/case-dropboxes` `{title}` | boîtes de dépôt du compte, avec leur lien ; création |
| `POST /api/v1/case-dropboxes/check` `{token}` | nom et propriétaire d'une boîte, avant d'y déposer |
| `DELETE /api/v1/case-dropboxes/{id}` | supprime la boîte ; les cas déjà déposés restent |
| `POST /api/v1/cases/open` `{token}` | ouvre par le lien (`…#cas=<jeton>`) ou le jeton ; note l'accès du compte |
| `GET /api/v1/cases/{id}` | cas et contenu (auteur, ou compte qui l'a ouvert tant que le lien vaut) |
| `POST /api/v1/cases/{id}/revoke` | l'auteur retire le lien |
| `DELETE /api/v1/cases/{id}` | l'auteur supprime le cas ; un destinataire le retire de sa liste |
| `GET`, `POST /api/v1/cases/{id}/comments` | commentaires accrochés (`anchorType` : `case`, `consultation`, `ration`, `ration_line`, `nutrient` ; `kind` : `remark`, `error`, `to_fix`, `ok` ; `parentId` : réponse) |
| `POST …/comments/{commentId}/resolve` `{resolved}` | traité ou non (tout participant) |
| `DELETE …/comments/{commentId}` | son propre commentaire |

Un compte sans accès reçoit 404 (`shared_case_not_found`), comme pour un cas inexistant. Plafonds : 100 cas
par compte, 20 boîtes de dépôt, 500 commentaires par cas, 30 envois, 240 renvois de contenu et 60 ouvertures
(ou vérifications de boîte) par heure. La suppression du compte de
l'auteur emporte ses cas ; ses commentaires ailleurs restent, sans nom. Tests :
`tests/Integration/SharedCasesTest.php`.

## Recherche sur données anonymisées

Conception : [docs/RECHERCHE_DONNEES_ANONYMISEES.tex](../docs/RECHERCHE_DONNEES_ANONYMISEES.tex). Code :
`src/Research/`, `src/Routes/research.php`, `bin/research-export.php` ; migration `0010_recherche.sql`
(`research_opt_outs`, retrait de la colonne `ANIMALS.research_opt_out`, `research_exports.file_name`) ;
tests : `tests/Unit/AnonymizerTest.php` (chaque règle), `tests/Integration/RechercheTest.php`.

| Route | Effet |
|-------|-------|
| `GET /api/v1/workspaces/{id}/research/consent` | accord en vigueur (`granted` : dernière décision, pour la version actuelle de la règle `currentPolicyVersion`), `eligible` (faux pour une école), `canDecide` (responsable), `outdated`, historique (tout membre) |
| `PUT …/research/consent` `{granted, policyVersion}` | donne ou retire l'accord (responsable ; école : 403 `research_school_excluded` ; accord sur une autre version que l'actuelle : 409 `policy_outdated`). Chaque décision ajoute une ligne à `research_consents` (jamais effacée) |
| `GET …/research/opt-outs` · `GET …/research/opt-outs/{animalId}` | animaux exclus de l'espace · opposition d'un animal (tout membre ; `canChange` faux pour le rôle lecture) |
| `PUT` / `DELETE …/research/opt-outs/{animalId}` | « Exclure de la recherche » / lever l'opposition (responsable, vétérinaire, assistant) ; l'animal n'a pas à être déjà envoyé |
| `GET /api/v1/admin/research/exports` | journal des extractions et transmissions (`AUTH_ADMIN`), sans destinataire ni fichier ; `webExport` : la voie web est ouverte |
| `POST /api/v1/admin/research/exports` `{code, purpose, species[], yearFrom?, yearTo?, minConsultations?, k?}` | lance une extraction ; rend l'identifiant, le nom du fichier, son empreinte et le rapport (des nombres) |
| `POST …/exports/{id}/transmissions` `{code, recipient, commitmentRef, commitmentDate}` | note la transmission à un chercheur (destinataire chiffré) |
| `POST …/exports/{id}/download` `{code}` | rend le jeu de données tel qu'extrait (`X-Content-SHA256`) ; 409 `file_altered` si le fichier a changé, 410 `file_missing` s'il n'est plus là |

**Depuis l'administration du site** (onglet « Recherche »). Ces trois `POST` exigent, en plus d'une session
d'administrateur validée par TOTP, un **code de double authentification frais** dans `code` (TOTP ou code de
secours), vérifié comme en ligne de commande : anti-rejeu (un code ne sert qu'une fois : 403 `totp_invalid`),
cinq codes faux en un quart d'heure bloquent (429), un code faux est journalisé (`research_auth_failed`). Les
paramètres sont contrôlés avant le code. Le téléchargement est journalisé (`research_download`) ; aucune route
`GET` ne sert un jeu de données, et aucune réponse ne donne un chemin du serveur. `research.web_export` à
`false` dans la configuration ferme ces trois routes (403 `research_web_disabled`) : il ne reste que la ligne
de commande. Le destinataire d'une transmission ne se relit qu'en ligne de commande (`--list`).

**En ligne de commande** (administrateur actif, double authentification activée, code TOTP ou de secours
demandé à chaque lancement) :

```bash
php bin/research-export.php --admin admin@exemple.fr --purpose "finalité de l'étude (20 caractères au moins)" \
    --species DOG,CAT [--year-from 2024] [--year-to 2026] [--min-consultations 1] [--k 5]
php bin/research-export.php --admin admin@exemple.fr --transmission <exportId> \
    --recipient "Dr X, laboratoire Y" --commitment-ref "ENG-2027-001" --commitment-date 2027-01-15
php bin/research-export.php --admin admin@exemple.fr --list
```

Code : `--totp 123456`, variable `VETNUTRI_TOTP`, sinon demandé au clavier. Codes de sortie : 0 fait,
1 erreur (paramètres), 3 refus (compte non administrateur, double authentification absente, code
faux ; un code faux est noté `research_auth_failed` dans `admin_log`). `k` vaut 5 par défaut et
jamais moins. Sorties dans `research.export_dir` (`var/research` par défaut ; refusé dans
`public/`) : `research-<id>.json` (jeu de données, format 3 : délais ramenés à la semaine, poids arrondis, année et classe
d'âge de la première consultation seulement, ni année ni âge par consultation ; type de consultation et stade
physiologique pris dans des listes fermées ; pesées limitées aux années des critères) et
`research-<id>-rapport.json` (animaux, exclusions par motif, `k`, généralisations : races regroupées, années et
statuts stérilisés retirés, SHA-256), journal `research_exports` et `admin_log`
(`research_export`). Une transmission vérifie que le fichier est intact (même empreinte) puis note
destinataire (chiffré), référence et date de l'engagement signé dans
`research_export_transmissions`. Seules des colonnes en clair sont lues (rien n'est déchiffré). Le
k-anonymat porte sur tous les quasi-identifiants publiés de l'animal (espèce, race, sexe, statut stérilisé,
classe d'âge, année de la première consultation) ; chaque groupe doit réunir des animaux d'au moins deux
espaces (`Anonymizer::MIN_ESPACES`), sinon il est généralisé puis exclu.
Règles d'anonymisation : section « Règles » de la note de conception. Le code TOTP change toutes les
30 s : lancer la commande par SSH (offre Pro), pas par une tâche planifiée.

## Compte et confidentialité

Code : `src/User/AccountService.php`, `src/Legal/Terms.php`, `src/Routes/account.php` ; migration
`0011_conditions_utilisation.sql` (`users.terms_version`, `users.terms_accepted_at`) ; tests :
`tests/Integration/CompteRgpdTest.php`. Textes : source `docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex`,
pages `public/cgu.html`, `public/confidentialite.html` (français), `public/terms.html`,
`public/privacy.html` (anglais), toutes en version **2026-12-23**. Elles commencent par un commentaire
HTML invisible rappelant de les faire relire par un juriste ou un DPO : le retirer après relecture.

**Changer de version** : modifier le texte (source LaTeX et les quatre pages), puis la même date dans
`Terms::VERSION`, dans `VERSION_CONDITIONS` de l'application (`Compte/ServiceCompte.kt`) et en tête des
pages (le test `CompteTest` de l'application vérifie qu'elles concordent). Les comptes qui ont accepté
une version antérieure se voient proposer la nouvelle à la connexion (version web) et dans « Mon
compte » ; une application plus ancienne que le serveur demande sa mise à jour avant d'accepter.

| Route | Effet |
|-------|-------|
| `GET /api/v1/legal` (public) | `{version, pages: {fr: {terms, privacy}, en: {…}}}` |
| `POST /api/v1/auth/register` `{…, acceptTerms: true, termsVersion}` | `acceptTerms` faux ou absent : 422 `terms_not_accepted` ; `termsVersion` différente de la version en vigueur : 409 `terms_outdated` (+ `currentVersion`). Version et date enregistrées |
| `GET /api/v1/auth/me` | profil + `terms: {acceptedVersion, acceptedAt, currentVersion, upToDate}` |
| `POST /api/v1/account/terms` `{termsVersion}` | accepte la version en vigueur (autre version : 409 `terms_outdated`) |
| `GET /api/v1/account/export` | export complet (JSON téléchargé, `Content-Disposition: attachment`, `Cache-Control: no-store`) : profil, conditions acceptées, sécurité (double authentification, nombre de codes de secours, sessions), appartenances, espaces détenus seul avec toutes leurs lignes déchiffrées (format des lignes de la synchronisation), propositions, décisions de recherche (accords donnés, oppositions), inscriptions d'étudiant, copies d'examen remises et notes publiées |
| `GET /api/v1/account/deletion` | conséquences d'une suppression : `canDelete`, `blockers` (espaces dont il est seul responsable avec d'autres membres ou des étudiants), `lastAdmin`, `workspacesDeleted`, `workspacesLeft`, `examSubmissionsDeleted`, `totpRequired`, `groupBlockers` (groupes de partage dont un espace effacé est le seul responsable alors que d'autres membres restent), `groupsDeleted` (groupes sans autre membre, supprimés), `groupsLeft` (`sharesRemoved` : partages retirés) |
| `POST /api/v1/account/delete` `{password, totp?}` | mot de passe faux : 401 ; code de double authentification manquant ou faux (si activée, et toujours pour un administrateur) : 401 `totp_required` / `invalid_totp` ; seul responsable : 409 `sole_responsible` (+ `workspaces`) ; seul responsable d'un groupe de partage : 409 `sole_group_responsible` (+ `groups`) ; dernier administrateur : 409 `last_admin`. Sinon : espaces personnels et espaces dont il est le seul membre supprimés avec leurs données, appartenances, inscriptions d'étudiant et copies remises supprimées, auteur (`created_by`, `updated_by`) effacé des lignes des autres espaces, sessions fermées, courriel de confirmation, `admin_log` `account_deleted` (sans adresse ni nom), anciennes entrées `admin_log` visant le compte sans cible (`target_id` NULL) → 200 et cookie effacé |

Toutes ces routes (sauf `/legal` et l'inscription) demandent une session (`AUTH_SESSION`) : un compte
en attente de validation peut aussi exporter ses données ou supprimer son compte. Les fiches d'un
espace supprimé partagées avec un groupe disparaissent pour les autres membres du groupe (le texte
d'information le dit).

## Tables de données (migrations 0003 à 0007)

`migrations/0003_donnees.sql` (38 tables) est **générée** depuis le schéma Room exporté
par l'application (v43, 29 tables de données) et contient aussi les tables des bases
partagées et de la recherche. Le même script génère `src/Schema/RoomTables.php` :
métadonnées des tables synchronisées (colonnes Room et types, clés, clés étrangères, ordre
topologique), lues par l'API de synchronisation (le serveur déployé n'a pas
`composeApp/schemas`). Ne modifier aucun des deux fichiers à la main : changer les règles
(`src/Schema/DataSchema.php`) puis relancer

```bash
php bin/generate-data-schema.php           # écrit la migration et RoomTables.php
php bin/generate-data-schema.php --check   # code 1 si l'un des deux n'est pas à jour
```

Une nouvelle version du schéma Room demande une nouvelle migration (0008…), pas une
régénération de 0003 une fois déployée. `0004_synchronisation.sql`, écrite à la main,
ajoute `catalog_reserved_ids`, `catalog_versions.source_sha256` et la colonne générée
`unique_live` des index uniques Room (seules les lignes non supprimées y comptent).
`0005_propositions.sql` (à la main) chiffre les textes libres des propositions, ajoute
`catalog_pending_changes`, `catalog_transfers` et l'action `retire` de l'historique ;
`0006_visibilite_groupes.sql` (à la main, appliquée après elle : ordre des noms) ajoute
`catalog_share_grants` et un index de `catalog_shares` ; `0007_index_citations.sql` (à la main)
indexe les citations comptées par la règle des versions (`NUTRIENT_VALUES.nutrientLabel`, préfixe de
`CONSULTATIONS.referenceGeneraleId`) ; `0008_examens.sql` (à la main) ajoute la notation d'examen en ligne
(voir plus haut) ; `0010_recherche.sql` (à la main) remplace la colonne `ANIMALS.research_opt_out`
par la table `research_opt_outs` (recherche sur données anonymisées). La
vérification `--check` ne porte que sur 0003. Décisions et détail :
[docs/schema-donnees.md](docs/schema-donnees.md).

Chaque table de données porte : `workspace_id`, `created_by`, `updated_by`,
`created_at`, `updated_at`, `row_version` (verrou optimiste : une écriture sur une
version périmée est refusée en 409), `deleted` (suppression logique) et
`server_revision` (obtenue par `Revisions::next($workspaceId)` dans la transaction de
l'écriture). Les champs personnels sont chiffrés avec la clé de l'espace :
`$app->cipher()->encrypt($workspaceId, 'table', 'colonne', $idLigne, $valeur)`.
