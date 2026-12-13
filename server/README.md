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
│   └── .htaccess        réécriture, HTTPS, en-têtes de sécurité, type wasm, compression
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
│   ├── User/            User, UserRepository
│   ├── Workspace/       WorkspaceService, Access, InvitationService, Revisions, Role
│   ├── Admin/           AdminLog, AdminBootstrap (premier administrateur)
│   ├── Mail/            Mailer (mail() d'OVH, mémoire), MailTemplates
│   ├── Maintenance/     Purger (tâche planifiée)
│   ├── Schema/          DataSchema (règles), RoomSchemaConverter (schéma Room → SQL)
│   └── Support/         Clock, Dates, Uuid, Tokens, Log
├── migrations/          NNNN_nom.sql (0003 : générée depuis le schéma Room)
├── bin/                 ligne de commande : migrate.php, cron.php, genkey.php,
│                        make-admin.php, generate-data-schema.php (développement)
├── docs/
│   └── schema-donnees.md   décisions du schéma des données (migration 0003)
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
  30 min d'inactivité, 12 h au plus.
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
  tant que l'adresse n'est pas confirmée.
- **Limitation des connexions** (fenêtre de 15 min) : 5 échecs par IP, 5 par couple
  (adresse, IP), plafond global de 50 par adresse (`security.login_account_max_failures`).
  Le plafond global atteint, la réponse est 429 que le mot de passe soit juste ou non ;
  seul un compte à double authentification passe encore (bon mot de passe et bon code,
  depuis une IP sans échec récent) : un administrateur ne peut pas être tenu hors
  ligne. 5 codes de double authentification faux par compte bloquent la saisie du code.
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
`'debug' => true` ajoute le détail des erreurs 500 dans la réponse (jamais en production).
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
  valides : dossier hors de la racine web, et jamais ce transport en production ;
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
vérifie que `migrations/0003_donnees.sql` est exactement la sortie du générateur et que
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
l'espace client OVH.

1. **Base** : créer une base MySQL dans l'espace client (Hébergement → Bases de
   données), noter hôte, nom, utilisateur, mot de passe.
2. **Fichiers** (SFTP) : envoyer `public/`, `src/`, `bootstrap.php`, `migrations/`,
   `bin/`, `config/config.sample.php` dans un dossier, par exemple `~/vetnutri/`. Ne pas
   envoyer `vendor/`, `tests/`, `composer.*`, `phpunit.xml.dist`.
3. **Dossier du site** : dans Multisite, faire pointer le domaine (ex. `app.vetbrain.fr`)
   sur `vetnutri/public` (et non sur `www` ni sur `vetnutri/`). `config/`, `src/` et la clé
   restent ainsi hors de la racine web ; `server/.htaccess` refuse tout par sécurité si
   le dossier parent était exposé par erreur. Activer le certificat SSL Let's Encrypt.
4. **Version de PHP** : 8.2 ou plus dans la configuration de l'hébergement
   (`.ovhconfig`, `app.engine.version`), environnement `production`.
5. **Configuration** : créer `~/vetnutri/config/config.php` à partir du modèle (droits
   0600 ou 0640).
6. **Clé maîtresse** : la créer hors de `www` et hors du dossier du site, par exemple
   `~/vetnutri-prive/master-1.key` (tâche planifiée ponctuelle sur
   `vetnutri/bin/genkey.php` avec ce chemin en argument si pas de SSH, ou générée
   localement avec `php bin/genkey.php` puis envoyée par SFTP), droits 0600. Copier le
   fichier **hors ligne** (coffre, support chiffré) avant toute mise en service.
7. **Migrations** (voir ci-dessous).
8. **Premier administrateur** (voir ci-dessous) : sans lui, personne ne peut valider
   les inscriptions.
9. **Tâche planifiée** (Hébergement → Tâches planifiées - Cron) : `vetnutri/bin/cron.php`,
   langage PHP 8.x, toutes les heures. Purge les sessions expirées, les jetons, les
   anciennes tentatives de connexion et les comptes non validés depuis 30 jours.
   Prévoir aussi la sauvegarde quotidienne de la base (mysqldump chiffré, à écrire).
10. Vérifier `https://app.vetbrain.fr/api/v1/health` → `{"status":"ok", …}`.

### Migrations

- **Avec SSH** : `php bin/migrate.php` (et `--status`).
- **Sans SSH, par tâche planifiée** : créer une tâche ponctuelle sur
  `vetnutri/bin/migrate.php`, consulter son journal, puis la supprimer.
- **Sans SSH, par HTTP** (désactivé par défaut) : dans `config.php`, mettre
  `maintenance.migrate_token_sha256` à l'empreinte d'un jeton long et aléatoire
  (`php -r 'echo hash("sha256", "JETON"), "\n";'`), puis :

  ```bash
  curl -X POST -H "X-Maintenance-Token: JETON" https://app.vetbrain.fr/api/v1/maintenance/migrate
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

## Tables de données (migration 0003)

`migrations/0003_donnees.sql` (38 tables) est **générée** depuis le schéma Room exporté
par l'application (v43, 29 tables de données) et contient aussi les tables des bases
partagées et de la recherche. Ne pas la modifier à la main : changer les règles
(`src/Schema/DataSchema.php`) puis relancer

```bash
php bin/generate-data-schema.php           # écrit la migration
php bin/generate-data-schema.php --check   # code 1 si elle n'est pas à jour
```

Une nouvelle version du schéma Room demande une nouvelle migration (0004…), pas une
régénération de 0003 une fois déployée. Décisions et détail :
[docs/schema-donnees.md](docs/schema-donnees.md).

Chaque table de données porte : `workspace_id`, `created_by`, `updated_by`,
`created_at`, `updated_at`, `row_version` (verrou optimiste : une écriture sur une
version périmée est refusée en 409), `deleted` (suppression logique) et
`server_revision` (obtenue par `Revisions::next($workspaceId)` dans la transaction de
l'écriture). Les champs personnels sont chiffrés avec la clé de l'espace :
`$app->cipher()->encrypt($workspaceId, 'table', 'colonne', $idLigne, $valeur)`.
