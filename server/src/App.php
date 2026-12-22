<?php

declare(strict_types=1);

namespace VetNutri;

use VetNutri\Admin\AdminBootstrap;
use VetNutri\Admin\AdminLog;
use VetNutri\Admin\SiteStatistics;
use VetNutri\Auth\KnownDevices;
use VetNutri\Auth\OneTimeTokens;
use VetNutri\Auth\PasswordHasher;
use VetNutri\Auth\RateLimiter;
use VetNutri\Auth\SessionManager;
use VetNutri\Auth\TwoFactor;
use VetNutri\Catalog\CatalogImporter;
use VetNutri\Catalog\CatalogPublisher;
use VetNutri\Catalog\CatalogSnapshots;
use VetNutri\Catalog\Citations;
use VetNutri\Catalog\CatalogGroups;
use VetNutri\Catalog\Fiches;
use VetNutri\Catalog\GroupCatalog;
use VetNutri\Catalog\GroupVisibility;
use VetNutri\Catalog\Proposals;
use VetNutri\Catalog\ReservedIds;
use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Crypto\KeyRing;
use VetNutri\Crypto\MasterKey;
use VetNutri\Db\Database;
use VetNutri\Db\Migrator;
use VetNutri\Exam\ExamService;
use VetNutri\Exam\SchoolStudents;
use VetNutri\Http\Kernel;
use VetNutri\Http\Router;
use VetNutri\Mail\FileMailer;
use VetNutri\Mail\MailTemplates;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\MemoryMailer;
use VetNutri\Mail\PhpMailer;
use VetNutri\Maintenance\Purger;
use VetNutri\Research\ResearchConsents;
use VetNutri\Research\ResearchExporter;
use VetNutri\Research\ResearchOptOuts;
use VetNutri\Support\Clock;
use VetNutri\Support\SystemClock;
use VetNutri\Sync\RowCodec;
use VetNutri\Sync\SyncService;
use VetNutri\User\AccountService;
use VetNutri\User\UserRepository;
use VetNutri\Workspace\Access;
use VetNutri\Workspace\InvitationService;
use VetNutri\Workspace\Revisions;
use VetNutri\Workspace\WorkspaceRequests;
use VetNutri\Workspace\WorkspaceService;

/**
 * Conteneur des services (injection manuelle, création à la demande).
 * Une instance par requête HTTP ; les contrôleurs le reçoivent en second
 * argument : $app->users(), $app->access(), $app->sessions()…
 *
 * Les tests remplacent des services par $overrides (clé = nom de la méthode) :
 * new App($config, ['clock' => new FixedClock(), 'mailer' => new MemoryMailer()]).
 * La clé « masterKeys » (version => 32 octets) remplace la lecture des fichiers.
 */
final class App
{
    /** @var array<string, object> */
    private array $services = [];

    /** @var array<int, string>|null */
    private ?array $clesMaitresses;

    /** @param array<string, mixed> $overrides */
    public function __construct(private readonly Config $config, array $overrides = [])
    {
        $this->clesMaitresses = $overrides['masterKeys'] ?? null;
        unset($overrides['masterKeys']);
        foreach ($overrides as $nom => $service) {
            if (!is_object($service)) {
                throw new \InvalidArgumentException('Service de remplacement invalide : ' . $nom);
            }
            $this->services[$nom] = $service;
        }
    }

    public static function fromConfigFile(?string $chemin = null): self
    {
        return new self(Config::fromFile($chemin));
    }

    /** Dossier racine du serveur (contient src/, migrations/, bin/…). */
    public static function rootDir(): string
    {
        return dirname(__DIR__);
    }

    public function config(): Config
    {
        return $this->config;
    }

    public function clock(): Clock
    {
        return $this->service('clock', static fn (): Clock => new SystemClock());
    }

    public function db(): Database
    {
        return $this->service('db', fn (): Database => new Database(
            $this->config->string('db.dsn'),
            $this->config->string('db.user'),
            $this->config->string('db.password'),
        ));
    }

    public function migrator(): Migrator
    {
        return $this->service('migrator', fn (): Migrator => new Migrator($this->db(), self::rootDir() . '/migrations'));
    }

    public function keyRing(): KeyRing
    {
        return $this->service('keyRing', fn (): KeyRing => new KeyRing(
            $this->db(),
            $this->masterKeys(),
            $this->config->int('crypto.master_key_version', 1),
            $this->clock(),
        ));
    }

    public function cipher(): FieldCipher
    {
        return $this->service('cipher', fn (): FieldCipher => new FieldCipher($this->keyRing()));
    }

    public function blindIndex(): BlindIndex
    {
        return $this->service('blindIndex', function (): BlindIndex {
            $version = $this->config->int('crypto.blind_index_version', 1);
            $cles = $this->masterKeys();
            if (!isset($cles[$version])) {
                throw new \RuntimeException('Clé maîtresse de l\'index aveugle absente (version ' . $version . ').');
            }
            return new BlindIndex($cles[$version]);
        });
    }

    public function passwords(): PasswordHasher
    {
        return $this->service('passwords', fn (): PasswordHasher => new PasswordHasher(
            $this->config->get('security.password_algo'),
            (array) $this->config->get('security.password_options', []),
        ));
    }

    public function sessions(): SessionManager
    {
        return $this->service('sessions', fn (): SessionManager => new SessionManager(
            $this->db(),
            $this->clock(),
            $this->config->int('session.idle_timeout', 1800),
            $this->config->int('session.absolute_timeout', 43200),
            $this->config->int('session.persistent_idle_timeout', 2592000),
            $this->config->int('session.persistent_absolute_timeout', 7776000),
        ));
    }

    public function rateLimiter(): RateLimiter
    {
        return $this->service('rateLimiter', fn (): RateLimiter => new RateLimiter(
            $this->db(),
            $this->clock(),
            $this->blindIndex(),
            $this->config->int('security.login_max_failures', 5),
            $this->config->int('security.login_window', 900),
            $this->config->int('security.login_account_max_failures', 50),
            $this->config->int('security.login_ip_max_failures', 30),
        ));
    }

    /** Défi anti-robot de l'inscription (registration.* de la configuration). */
    public function registrationChallenge(): \VetNutri\Auth\RegistrationChallenge
    {
        return $this->service('registrationChallenge', fn (): \VetNutri\Auth\RegistrationChallenge => new \VetNutri\Auth\RegistrationChallenge(
            $this->rateLimiter(),
            $this->blindIndex(),
            $this->clock(),
            $this->config->int('registration.challenge_bits', 20),
            $this->config->int('registration.challenge_max_bits', 24),
            $this->config->int('registration.challenge_min_delay', 4),
            $this->config->int('registration.busy_threshold', 30),
        ));
    }

    /** Plafond du nombre de requêtes par compte et par adresse réseau (http.rate_* de la configuration). */
    public function requestThrottle(): \VetNutri\Http\RequestThrottle
    {
        return $this->service('requestThrottle', fn (): \VetNutri\Http\RequestThrottle => new \VetNutri\Http\RequestThrottle(
            $this->db(),
            $this->clock(),
            $this->blindIndex(),
            $this->config->int('http.rate_window', 60),
            $this->config->int('http.rate_account_max', 600),
            $this->config->int('http.rate_ip_max', 300),
        ));
    }

    public function knownDevices(): KnownDevices
    {
        return $this->service('knownDevices', fn (): KnownDevices => new KnownDevices($this->db(), $this->clock()));
    }

    /** Connexion par un compte Google ou Apple (external_login.* de la configuration). */
    public function externalLogins(): \VetNutri\Auth\External\ExternalLogins
    {
        return $this->service('externalLogins', fn (): \VetNutri\Auth\External\ExternalLogins => new \VetNutri\Auth\External\ExternalLogins(
            $this->db(),
            $this->cipher(),
            $this->blindIndex(),
            new \VetNutri\Auth\External\IdTokenVerifier(
                $this->httpFetcher(),
                $this->clock(),
                ($dossier = $this->config->get('external_login.jwks_cache_dir', '')) === null ? null
                    : ($dossier === '' ? dirname(__DIR__) . '/var/jwks' : (string) $dossier),
            ),
            $this->clock(),
            [
                \VetNutri\Auth\External\Provider::GOOGLE => $this->config->get('external_login.google.client_id'),
                \VetNutri\Auth\External\Provider::APPLE => $this->config->get('external_login.apple.client_id'),
            ],
        ));
    }

    /** Lecture HTTPS sortante (clés publiques des fournisseurs d'identité). */
    public function httpFetcher(): \VetNutri\Auth\External\HttpFetcher
    {
        return $this->service('httpFetcher', static fn (): \VetNutri\Auth\External\HttpFetcher => new \VetNutri\Auth\External\StreamHttpFetcher());
    }

    public function tokens(): OneTimeTokens
    {
        return $this->service('tokens', fn (): OneTimeTokens => new OneTimeTokens($this->db(), $this->clock()));
    }

    public function twoFactor(): TwoFactor
    {
        return $this->service('twoFactor', fn (): TwoFactor => new TwoFactor(
            $this->db(),
            $this->cipher(),
            $this->blindIndex(),
            $this->clock(),
        ));
    }

    public function users(): UserRepository
    {
        return $this->service('users', fn (): UserRepository => new UserRepository(
            $this->db(),
            $this->cipher(),
            $this->blindIndex(),
            $this->passwords(),
            $this->workspaces(),
            $this->invitations(),
            $this->clock(),
            $this->config->bool('accounts.require_validation', true),
            $this->autoValidatedDomains(),
            $this->adminLog(),
        ));
    }

    /** Domaines d'adresse validés automatiquement à l'inscription (administration). */
    public function autoValidatedDomains(): \VetNutri\User\AutoValidatedDomains
    {
        return $this->service('autoValidatedDomains', fn (): \VetNutri\User\AutoValidatedDomains => new \VetNutri\User\AutoValidatedDomains(
            $this->db(),
            $this->clock(),
            $this->workspaces(),
            $this->schoolStudents(),
        ));
    }

    public function revisions(): Revisions
    {
        return $this->service('revisions', fn (): Revisions => new Revisions($this->db()));
    }

    public function workspaces(): WorkspaceService
    {
        return $this->service('workspaces', fn (): WorkspaceService => new WorkspaceService(
            $this->db(),
            $this->cipher(),
            $this->keyRing(),
            $this->revisions(),
            $this->clock(),
            $this->workspaceLog(),
        ));
    }

    /** Journal de gestion de chaque espace partagé. */
    public function workspaceLog(): \VetNutri\Workspace\WorkspaceLog
    {
        return $this->service('workspaceLog', fn (): \VetNutri\Workspace\WorkspaceLog => new \VetNutri\Workspace\WorkspaceLog(
            $this->db(),
            $this->cipher(),
            $this->clock(),
        ));
    }

    /** Fermeture d'une clinique ou d'une école : délai, rappel, effacement (tâche planifiée). */
    public function workspaceClosure(): \VetNutri\Workspace\WorkspaceClosure
    {
        return $this->service('workspaceClosure', fn (): \VetNutri\Workspace\WorkspaceClosure => new \VetNutri\Workspace\WorkspaceClosure(
            $this->db(),
            $this->workspaces(),
            $this->accounts(),
            $this->users(),
            $this->workspaceLog(),
            $this->adminLog(),
            $this->mailer(),
            $this->mailTemplates(),
            $this->clock(),
        ));
    }

    /** Export d'une clinique ou d'une école par un responsable. */
    public function workspaceExport(): \VetNutri\Workspace\WorkspaceExport
    {
        return $this->service('workspaceExport', fn (): \VetNutri\Workspace\WorkspaceExport => new \VetNutri\Workspace\WorkspaceExport(
            $this->workspaces(),
            $this->accounts(),
            $this->schoolStudents(),
            $this->studentGroups(),
            $this->exams(),
            $this->workspaceLog(),
            $this->clock(),
        ));
    }

    /** Vue d'ensemble d'un espace pour ses responsables (nombres seulement). */
    public function workspaceOverview(): \VetNutri\Workspace\WorkspaceOverview
    {
        return $this->service('workspaceOverview', fn (): \VetNutri\Workspace\WorkspaceOverview => new \VetNutri\Workspace\WorkspaceOverview(
            $this->db(),
            $this->clock(),
        ));
    }

    public function reservedIds(): ReservedIds
    {
        return $this->service('reservedIds', fn (): ReservedIds => new ReservedIds($this->db()));
    }

    public function rowCodec(): RowCodec
    {
        return $this->service('rowCodec', fn (): RowCodec => new RowCodec(
            $this->cipher(),
            $this->blindIndex(),
            $this->config->int('sync.max_row_bytes', RowCodec::DEFAULT_MAX_ROW_BYTES),
        ));
    }

    public function sync(): SyncService
    {
        return $this->service('sync', fn (): SyncService => new SyncService(
            $this->db(),
            $this->rowCodec(),
            $this->revisions(),
            $this->clock(),
            $this->reservedIds(),
            $this->citations(),
            $this->groupVisibility(),
        ));
    }

    /** Lignes qui citent une fiche versionnée (règle des versions du catalogue personnel). */
    public function citations(): Citations
    {
        return $this->service('citations', fn (): Citations => new Citations($this->db()));
    }

    /** Fiches versionnées : format, lecture, comparaison, règle des versions. */
    public function fiches(): Fiches
    {
        return $this->service('fiches', fn (): Fiches => new Fiches($this->db(), $this->rowCodec(), $this->groupVisibility()));
    }

    /** Visibilité des fiches personnelles d'autres espaces à travers les groupes. */
    public function groupVisibility(): GroupVisibility
    {
        return $this->service('groupVisibility', fn (): GroupVisibility => new GroupVisibility($this->db(), $this->citations(), $this->clock()));
    }

    /** Groupes de partage des bases personnelles, membres, invitations, partages. */
    public function catalogGroups(): CatalogGroups
    {
        return $this->service('catalogGroups', fn (): CatalogGroups => new CatalogGroups(
            $this->db(),
            $this->cipher(),
            $this->workspaces(),
            $this->users(),
            $this->access(),
            $this->fiches(),
            $this->mailer(),
            $this->mailTemplates(),
            $this->clock(),
        ));
    }

    /** Fiches de groupe lisibles par un espace (GET …/catalog/visible) et duplication. */
    public function groupCatalog(): GroupCatalog
    {
        return $this->service('groupCatalog', fn (): GroupCatalog => new GroupCatalog(
            $this->db(),
            $this->groupVisibility(),
            $this->fiches(),
            $this->sync(),
            $this->catalogGroups(),
            $this->revisions(),
            $this->clock(),
        ));
    }

    /** Propositions, décisions, changements en attente, nouvelles versions personnelles. */
    public function proposals(): Proposals
    {
        return $this->service('proposals', fn (): Proposals => new Proposals(
            $this->db(),
            $this->fiches(),
            $this->cipher(),
            $this->reservedIds(),
            $this->adminLog(),
            $this->access(),
            $this->users(),
            $this->revisions(),
            $this->mailer(),
            $this->mailTemplates(),
            $this->clock(),
            $this->catalogGroups(),
            $this->groupVisibility(),
        ));
    }

    /** Publication des changements en attente (nouvelle version de la base partagée). */
    public function catalogPublisher(): CatalogPublisher
    {
        return $this->service('catalogPublisher', fn (): CatalogPublisher => new CatalogPublisher(
            $this->db(),
            $this->fiches(),
            $this->rowCodec(),
            $this->catalogSnapshots(),
            $this->catalogImporter(),
            $this->reservedIds(),
            $this->revisions(),
            $this->adminLog(),
            $this->users(),
            $this->mailTemplates(),
            $this->proposals(),
            $this->clock(),
        ));
    }

    /** Instantanés de la base partagée (dossier : config catalog.snapshot_dir). */
    public function catalogSnapshots(): CatalogSnapshots
    {
        return $this->service('catalogSnapshots', function (): CatalogSnapshots {
            $dossier = $this->config->get('catalog.snapshot_dir');
            return new CatalogSnapshots(
                $this->db(),
                $this->rowCodec(),
                is_string($dossier) && $dossier !== '' ? rtrim($dossier, '/') : self::rootDir() . '/var/catalog',
            );
        });
    }

    public function catalogImporter(): CatalogImporter
    {
        return $this->service('catalogImporter', fn (): CatalogImporter => new CatalogImporter(
            $this->db(),
            $this->rowCodec(),
            $this->catalogSnapshots(),
            $this->adminLog(),
            $this->clock(),
            $this->reservedIds(),
            $this->citations(),
        ));
    }

    public function access(): Access
    {
        return $this->service('access', fn (): Access => new Access($this->workspaces()));
    }

    public function invitations(): InvitationService
    {
        return $this->service('invitations', fn (): InvitationService => new InvitationService(
            $this->db(),
            $this->workspaces(),
            $this->clock(),
            $this->workspaceLog(),
            $this->schoolStudents(),
            $this->studentGroups(),
        ));
    }

    /** Invitation d'une promotion par une liste d'adresses. */
    public function classInvitations(): \VetNutri\Workspace\ClassInvitations
    {
        return $this->service('classInvitations', fn (): \VetNutri\Workspace\ClassInvitations => new \VetNutri\Workspace\ClassInvitations(
            $this->invitations(),
            $this->workspaces(),
            $this->schoolStudents(),
            $this->rateLimiter(),
            $this->mailer(),
            $this->mailTemplates(),
            $this->config->int('invitations.class_daily_max', 300),
            $this->studentGroups(),
        ));
    }

    public function schoolStudents(): SchoolStudents
    {
        return $this->service('schoolStudents', fn (): SchoolStudents => new SchoolStudents(
            $this->db(),
            $this->cipher(),
            $this->clock(),
        ));
    }

    public function exams(): ExamService
    {
        return $this->service('exams', fn (): ExamService => new ExamService(
            $this->db(),
            $this->cipher(),
            $this->schoolStudents(),
            $this->clock(),
            $this->studentGroups(),
        ));
    }

    /** Groupes d'étudiants des écoles (année, TD). */
    public function studentGroups(): \VetNutri\Exam\StudentGroups
    {
        return $this->service('studentGroups', fn (): \VetNutri\Exam\StudentGroups => new \VetNutri\Exam\StudentGroups(
            $this->db(),
            $this->cipher(),
            $this->clock(),
        ));
    }

    /** Accord des espaces pour la recherche sur données anonymisées. */
    public function researchConsents(): ResearchConsents
    {
        return $this->service('researchConsents', fn (): ResearchConsents => new ResearchConsents($this->db(), $this->clock()));
    }

    /** Oppositions des clients (« Exclure de la recherche » sur la fiche d'un animal). */
    public function researchOptOuts(): ResearchOptOuts
    {
        return $this->service('researchOptOuts', fn (): ResearchOptOuts => new ResearchOptOuts($this->db(), $this->clock()));
    }

    /** Extraction anonymisée et transmissions (bin/research-export.php et administration du site ; dossier : config research.export_dir). */
    public function researchExporter(): ResearchExporter
    {
        return $this->service('researchExporter', function (): ResearchExporter {
            $dossier = $this->config->get('research.export_dir');
            return new ResearchExporter(
                $this->db(),
                $this->users(),
                $this->twoFactor(),
                $this->researchConsents(),
                $this->researchOptOuts(),
                $this->cipher(),
                $this->adminLog(),
                $this->clock(),
                is_string($dossier) && $dossier !== '' ? rtrim($dossier, '/') : self::rootDir() . '/var/research',
                self::rootDir() . '/public',
            );
        });
    }

    /** Droits du titulaire d'un compte : export de ses données, suppression du compte. */
    /** Changement de l'adresse de connexion (lien envoyé à la nouvelle). */
    public function emailChanges(): \VetNutri\User\EmailChanges
    {
        return $this->service('emailChanges', fn (): \VetNutri\User\EmailChanges => new \VetNutri\User\EmailChanges(
            $this->db(),
            $this->cipher(),
            $this->blindIndex(),
            $this->users(),
            $this->clock(),
        ));
    }

    public function accounts(): AccountService
    {
        return $this->service('accounts', fn (): AccountService => new AccountService(
            $this->db(),
            $this->cipher(),
            $this->users(),
            $this->workspaces(),
            $this->sync(),
            $this->proposals(),
            $this->adminLog(),
            $this->clock(),
            $this->revisions(),
            $this->directory(),
            $this->emailChanges(),
        ));
    }

    public function adminBootstrap(): AdminBootstrap
    {
        return $this->service('adminBootstrap', fn (): AdminBootstrap => new AdminBootstrap($this->db(), $this->users(), $this->adminLog()));
    }

    /** Demandes de création d'un cabinet ou d'une école, décidées par un administrateur. */
    public function workspaceRequests(): WorkspaceRequests
    {
        return $this->service('workspaceRequests', fn (): WorkspaceRequests => new WorkspaceRequests(
            $this->db(),
            $this->cipher(),
            $this->workspaces(),
            $this->users(),
            $this->adminLog(),
            $this->clock(),
        ));
    }

    /** Cas envoyés pour avis ou correction, et leurs commentaires. */
    public function sharedCases(): \VetNutri\Cases\SharedCases
    {
        return $this->service('sharedCases', fn (): \VetNutri\Cases\SharedCases => new \VetNutri\Cases\SharedCases(
            $this->db(),
            $this->cipher(),
            $this->clock(),
            $this->directory(),
            $this->caseNotifications(),
            $this->blindIndex(),
            $this->caseContacts(),
        ));
    }

    /** Contacts proposés pour adresser un cas : correspondants récents, collègues. */
    public function caseContacts(): \VetNutri\Cases\CaseContacts
    {
        return $this->service('caseContacts', fn (): \VetNutri\Cases\CaseContacts => new \VetNutri\Cases\CaseContacts($this->db(), $this->cipher(), $this->clock()));
    }

    /** Annuaire des référents et des enseignants (inscription volontaire). */
    public function directory(): \VetNutri\Cases\Directory
    {
        return $this->service('directory', fn (): \VetNutri\Cases\Directory => new \VetNutri\Cases\Directory(
            $this->db(),
            $this->cipher(),
            $this->clock(),
        ));
    }

    /** Courriels de suivi des cas (adressé, message, avis rendu). */
    public function caseNotifications(): \VetNutri\Cases\CaseNotifications
    {
        return $this->service('caseNotifications', fn (): \VetNutri\Cases\CaseNotifications => new \VetNutri\Cases\CaseNotifications(
            $this->db(),
            $this->cipher(),
            $this->mailer(),
            $this->mailTemplates(),
            $this->clock(),
        ));
    }

    public function adminLog(): AdminLog
    {
        return $this->service('adminLog', fn (): AdminLog => new AdminLog($this->db(), $this->clock(), $this->cipher()));
    }

    /** Pilotage et statistiques du site (nombres seulement). */
    public function siteStatistics(): SiteStatistics
    {
        return $this->service('siteStatistics', fn (): SiteStatistics => new SiteStatistics(
            $this->db(),
            $this->clock(),
            dirname(__DIR__) . '/var/cache',
            $this->config->int('admin.stats_cache_seconds', 600),
        ));
    }

    /** Cabinets et écoles, vus par l'administration du site. */
    public function organisations(): \VetNutri\Admin\Organisations
    {
        return $this->service('organisations', fn (): \VetNutri\Admin\Organisations => new \VetNutri\Admin\Organisations(
            $this->db(),
            $this->cipher(),
            $this->workspaces(),
            $this->users(),
            $this->adminLog(),
            $this->clock(),
        ));
    }

    /** État technique du serveur (administration) et purge dont le passage est noté. */
    public function serverStatus(): \VetNutri\Admin\ServerStatus
    {
        return $this->service('serverStatus', fn (): \VetNutri\Admin\ServerStatus => new \VetNutri\Admin\ServerStatus(
            $this->db(),
            $this->migrator(),
            $this->purger(),
            $this->organisations(),
            $this->config,
            $this->clock(),
        ));
    }

    /** Annonces du site (bandeau : maintenance, nouveauté). */
    public function siteNotices(): \VetNutri\Admin\SiteNotices
    {
        return $this->service('siteNotices', fn (): \VetNutri\Admin\SiteNotices => new \VetNutri\Admin\SiteNotices(
            $this->db(),
            $this->adminLog(),
            $this->clock(),
        ));
    }

    /** Résumé quotidien des administrateurs (tâche planifiée). */
    public function adminDigest(): \VetNutri\Admin\AdminDigest
    {
        return $this->service('adminDigest', fn (): \VetNutri\Admin\AdminDigest => new \VetNutri\Admin\AdminDigest(
            $this->db(),
            $this->siteStatistics(),
            $this->serverStatus(),
            $this->users(),
            $this->mailer(),
            $this->mailTemplates(),
            $this->clock(),
        ));
    }

    public function mailer(): Mailer
    {
        return $this->service('mailer', fn (): Mailer => match ($this->config->string('mail.transport', 'mail')) {
            'memory' => new MemoryMailer(),
            'file' => new FileMailer(
                $this->config->string('mail.directory'),
                dirname(__DIR__) . '/public',
                $this->config->isProduction(),
            ),
            default => new PhpMailer($this->config->string('mail.from'), $this->config->string('mail.from_name', 'VetNutri')),
        });
    }

    public function mailTemplates(): MailTemplates
    {
        return $this->service('mailTemplates', fn (): MailTemplates => new MailTemplates($this->config->baseUrl()));
    }

    public function purger(): Purger
    {
        return $this->service('purger', fn (): Purger => new Purger(
            $this->sessions(),
            $this->tokens(),
            $this->rateLimiter(),
            $this->users(),
            $this->db(),
            $this->config->int('catalog.history_versions', Purger::CATALOG_HISTORY_VERSIONS),
            $this->knownDevices(),
            new \VetNutri\Sync\DeletedRowScrubber($this->db(), $this->rowCodec()),
            $this->requestThrottle(),
            $this->sharedCases(),
            $this->externalLogins(),
            ($heures = $this->config->int('maintenance.scrub_interval_hours', 24)) > 0 ? dirname(__DIR__) . '/var/cache/scrub.stamp' : null,
            $heures * 3600,
            $this->workspaceLog(),
            $this->workspaceClosure(),
            $this->emailChanges(),
        ));
    }

    /** Routeur avec les routes de tous les modules (src/Routes/*.php). */
    public function router(): Router
    {
        return $this->service('router', static function (): Router {
            $router = new Router();
            $router->loadDirectory(__DIR__ . '/Routes');
            return $router;
        });
    }

    public function kernel(): Kernel
    {
        return $this->service('kernel', fn (): Kernel => new Kernel($this));
    }

    /** @return array<int, string> */
    private function masterKeys(): array
    {
        if ($this->clesMaitresses === null) {
            $cles = [];
            foreach ((array) $this->config->get('crypto.master_keys', []) as $version => $chemin) {
                $cles[(int) $version] = MasterKey::load((string) $chemin);
            }
            $this->clesMaitresses = $cles;
        }
        return $this->clesMaitresses;
    }

    /**
     * @template T of object
     * @param callable(): T $fabrique
     * @return T
     */
    private function service(string $nom, callable $fabrique): object
    {
        return $this->services[$nom] ??= $fabrique();
    }
}
