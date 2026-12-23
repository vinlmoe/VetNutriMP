<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Admin\AdminLog;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\MailTemplates;
use VetNutri\Mail\Message;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\Support\Uuid;
use VetNutri\User\User;
use VetNutri\User\UserRepository;
use VetNutri\Workspace\Access;
use VetNutri\Workspace\Membership;
use VetNutri\Workspace\Revisions;
use VetNutri\Workspace\Role;

/**
 * Propositions pour la base partagée, décisions des administrateurs,
 * changements en attente de publication et nouvelles versions des fiches
 * personnelles (étude, « Bases partagées, bases personnelles et
 * propositions »). La publication elle-même : CatalogPublisher.
 *
 *  - proposition de RÉVISION : fiche partagée existante (non dépréciée),
 *    contenu complet proposé qui garde l'identifiant de la fiche visée ;
 *  - proposition de CRÉATION : fiche personnelle d'un espace où l'auteur est
 *    vétérinaire ou responsable (contenu lu sur le serveur, jamais envoyé par
 *    le client), ou contenu libre ;
 *  - accepter ne publie pas : la décision devient un changement en attente
 *    (catalog_pending_changes) ; plusieurs se regroupent avant la publication ;
 *  - justification, source et réponse chiffrées avec la clé système
 *    (texte libre qui peut citer un cas clinique) ; le contenu (fiche du
 *    catalogue) est en clair ;
 *  - chaque décision d'un administrateur est inscrite dans admin_log, dans la
 *    transaction de l'action ; courriel à l'auteur après validation.
 */
final class Proposals
{
    public const KIND_CREATION = 'creation';
    public const KIND_REVISION = 'revision';

    /** Propositions qu'un auteur peut avoir en cours d'examen (pending, needs_info). */
    public const MAX_EN_COURS_PAR_AUTEUR = 50;

    public const STATUS_PENDING = 'pending';
    public const STATUS_NEEDS_INFO = 'needs_info';
    public const STATUS_ACCEPTED = 'accepted';
    public const STATUS_REFUSED = 'refused';
    public const STATUS_WITHDRAWN = 'withdrawn';
    public const STATUSES = [self::STATUS_PENDING, self::STATUS_NEEDS_INFO, self::STATUS_ACCEPTED, self::STATUS_REFUSED, self::STATUS_WITHDRAWN];

    /** États où l'auteur peut encore modifier ou retirer sa proposition, et où l'administrateur décide. */
    private const OUVERTS = [self::STATUS_PENDING, self::STATUS_NEEDS_INFO];

    public const JUSTIFICATION_MAX = 5000;
    public const SOURCE_MAX = 2000;
    public const RESPONSE_MAX = 5000;

    public const ACTION_CREATE = 'create';
    public const ACTION_NEW_VERSION = 'new_version';
    public const ACTION_RETIRE = 'retire';
    public const ACTION_ACCEPT_PERSONAL = 'accept_personal';

    private const TABLE = 'catalog_proposals';

    public function __construct(
        private readonly Database $db,
        private readonly Fiches $fiches,
        private readonly FieldCipher $cipher,
        private readonly ReservedIds $reservedIds,
        private readonly AdminLog $log,
        private readonly Access $access,
        private readonly UserRepository $users,
        private readonly Revisions $revisions,
        private readonly Mailer $mailer,
        private readonly MailTemplates $templates,
        private readonly Clock $clock,
        private readonly ?CatalogGroups $groups = null,
        private readonly ?GroupVisibility $visibility = null,
    ) {
    }

    // --- Auteur -----------------------------------------------------------------

    /**
     * Nouvelle proposition (statut pending).
     *
     * @param array<string, mixed> $corps corps JSON de la requête
     * @return array<string, mixed>
     */
    public function create(User $auteur, array $corps): array
    {
        $kind = self::choix($corps, 'kind', [self::KIND_CREATION, self::KIND_REVISION]);
        $table = self::tableFiche($corps['targetTable'] ?? null, 'targetTable');
        $justification = self::texte($corps, 'justification', true, self::JUSTIFICATION_MAX);
        $source = self::texte($corps, 'source', false, self::SOURCE_MAX);
        $espace = self::identifiantOptionnel($corps, 'workspaceId');
        $cible = self::identifiantOptionnel($corps, 'targetId');
        $aContenu = array_key_exists('content', $corps) && $corps['content'] !== null;

        return $this->db->transaction(function () use ($auteur, $kind, $table, $justification, $source, $espace, $cible, $aContenu, $corps): array {
            if ($kind === self::KIND_REVISION) {
                if ($espace !== null) {
                    throw ApiException::validation('« workspaceId » ne s\'emploie qu\'avec une proposition de création depuis une fiche personnelle.', 'workspaceId');
                }
                if ($cible === null) {
                    throw ApiException::validation('« targetId » (fiche partagée visée) est obligatoire pour une révision.', 'targetId');
                }
                if (!$aContenu) {
                    throw ApiException::validation('Le contenu proposé (« content ») est obligatoire pour une révision.', 'content');
                }
                $fiche = $this->fiches->parse($table, $corps['content'], $cible);
                $this->fichePartagee($table, $cible);
            } elseif ($espace !== null) {
                $this->access->require($auteur->id, $espace, Role::VETERINARIANS);
                if ($aContenu) {
                    throw ApiException::validation('Le contenu d\'une fiche personnelle est lu sur le serveur : n\'envoyez pas « content ».', 'content');
                }
                if ($cible === null) {
                    throw ApiException::validation('« targetId » (fiche personnelle proposée) est obligatoire.', 'targetId');
                }
                $fiche = $this->fichePersonnelle($table, $cible, $espace)['fiche'];
                if ($this->db->fetchValue(
                    'SELECT 1 FROM catalog_proposals WHERE workspace_id = ? AND target_table = ? AND target_id = ?'
                    . " AND (status IN ('pending', 'needs_info') OR (status = 'accepted' AND catalog_version IS NULL)) LIMIT 1",
                    [$espace, $table, $cible]
                ) !== null) {
                    throw ApiException::conflict('proposal_exists', 'Cette fiche personnelle fait déjà l\'objet d\'une proposition en cours.');
                }
            } else {
                if ($cible !== null) {
                    throw ApiException::validation('« targetId » ne s\'emploie pas pour une création libre (ou indiquez « workspaceId »).', 'targetId');
                }
                if (!$aContenu) {
                    throw ApiException::validation('Le contenu proposé (« content ») est obligatoire.', 'content');
                }
                $fiche = $this->fiches->parse($table, $corps['content']);
            }
            $this->fiches->checkReferences($fiche, null);
            // Propositions en cours d'un même auteur : bornées (chacune peut peser plusieurs Mo).
            $this->db->fetchValue('SELECT id FROM users WHERE id = ? FOR UPDATE', [$auteur->id]);
            $enCours = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM catalog_proposals WHERE author_id = ? AND status IN ('pending', 'needs_info')",
                [$auteur->id]
            );
            if ($enCours >= self::MAX_EN_COURS_PAR_AUTEUR) {
                throw ApiException::conflict('too_many_proposals', sprintf('Vous avez déjà %d propositions en cours d\'examen : attendez une réponse ou retirez-en une.', self::MAX_EN_COURS_PAR_AUTEUR));
            }

            $id = Uuid::v4();
            $maintenant = $this->maintenant();
            $this->db->insert(self::TABLE, [
                'id' => $id,
                'author_id' => $auteur->id,
                'workspace_id' => $espace,
                'kind' => $kind,
                'target_table' => $table,
                'target_id' => $cible,
                'content' => CatalogSnapshots::json($fiche),
                'justification_enc' => $this->chiffrer($id, 'justification', $justification),
                'source_enc' => $this->chiffrer($id, 'source', $source),
                'status' => self::STATUS_PENDING,
                'created_at' => $maintenant,
                'updated_at' => $maintenant,
                'row_version' => 1,
            ]);
            return $this->toArray($this->ligne($id), true);
        });
    }

    /**
     * Propositions d'un auteur, les plus récentes d'abord (sans contenu).
     *
     * @return list<array<string, mixed>>
     */
    public function listMine(string $auteurId, int $limite, int $decalage): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT * FROM catalog_proposals WHERE author_id = ? ORDER BY created_at DESC, id LIMIT ? OFFSET ?',
            [$auteurId, $limite, $decalage]
        );
        return array_map(fn (array $l): array => $this->toArray($l, false), $lignes);
    }

    /**
     * Toutes les propositions d'un auteur, avec leur contenu (export des données du compte).
     *
     * @return list<array<string, mixed>>
     */
    public function allForAuthor(string $auteurId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT * FROM catalog_proposals WHERE author_id = ? ORDER BY created_at, id',
            [$auteurId]
        );
        // Même règle que get() : la fiche d'un espace que l'auteur a quitté sort sans son contenu.
        return array_map(
            fn (array $l): array => $this->auteurToujoursMembre($l) ? $this->toArray($l, true) : $this->toArray($l, false) + ['content' => null],
            $lignes
        );
    }

    /**
     * Détail d'une proposition : son auteur, ou un administrateur dont la
     * session est validée par la double authentification ; 404 sinon (son
     * existence n'est pas révélée).
     *
     * @return array<string, mixed>
     */
    public function get(string $id, User $user, bool $totpVerifie): array
    {
        $ligne = $this->trouver($id);
        $admin = $user->isAdmin() && $totpVerifie;
        if ($ligne === null || ($ligne['author_id'] !== $user->id && !$admin)) {
            throw self::introuvable();
        }
        // Fiche d'un espace que l'auteur a quitté : plus son contenu (content null).
        if (!$admin && !$this->auteurToujoursMembre($ligne)) {
            return $this->toArray($ligne, false) + ['content' => null];
        }
        return $this->toArray($ligne, true, $admin);
    }

    /**
     * Modification par l'auteur (pending ou needs_info), verrou optimiste
     * (rowVersion) ; la proposition repasse en attente.
     *
     * @param array<string, mixed> $corps
     * @return array<string, mixed>
     */
    public function update(string $id, User $auteur, array $corps): array
    {
        $versionAttendue = $corps['rowVersion'] ?? null;
        if (!is_int($versionAttendue) || $versionAttendue < 1) {
            throw ApiException::validation('« rowVersion » (version de la proposition lue) est obligatoire.', 'rowVersion');
        }
        return $this->db->transaction(function () use ($id, $auteur, $corps, $versionAttendue): array {
            $ligne = $this->ligneVerrouillee($id);
            if ($ligne['author_id'] !== $auteur->id) {
                throw self::introuvable();
            }
            if ((int) $ligne['row_version'] !== $versionAttendue) {
                throw new ApiException(409, 'row_version_mismatch', 'La proposition a changé depuis votre lecture : rechargez-la.', ['rowVersion' => (int) $ligne['row_version']]);
            }
            if (!in_array($ligne['status'], self::OUVERTS, true)) {
                throw ApiException::conflict('invalid_status', 'Seule une proposition en attente (ou en attente de complément) se modifie.');
            }
            $table = (string) $ligne['target_table'];
            $valeurs = [];
            if ($ligne['workspace_id'] !== null) {
                if (array_key_exists('content', $corps)) {
                    throw ApiException::validation('Le contenu d\'une fiche personnelle est relu sur le serveur : n\'envoyez pas « content ».', 'content');
                }
                // Contenu relu : la fiche personnelle telle qu'elle est maintenant.
                $this->access->require($auteur->id, (string) $ligne['workspace_id'], Role::VETERINARIANS);
                $fiche = $this->fichePersonnelle($table, (string) $ligne['target_id'], (string) $ligne['workspace_id'])['fiche'];
                $this->fiches->checkReferences($fiche, null);
                $valeurs['content'] = CatalogSnapshots::json($fiche);
            } elseif (array_key_exists('content', $corps)) {
                $revision = $ligne['kind'] === self::KIND_REVISION;
                $fiche = $this->fiches->parse($table, $corps['content'], $revision ? (string) $ligne['target_id'] : null);
                if ($revision) {
                    $this->fichePartagee($table, (string) $ligne['target_id']);
                }
                $this->fiches->checkReferences($fiche, null);
                $valeurs['content'] = CatalogSnapshots::json($fiche);
            }
            if (array_key_exists('justification', $corps)) {
                $valeurs['justification_enc'] = $this->chiffrer($id, 'justification', self::texte($corps, 'justification', true, self::JUSTIFICATION_MAX));
            }
            if (array_key_exists('source', $corps)) {
                $valeurs['source_enc'] = $this->chiffrer($id, 'source', self::texte($corps, 'source', false, self::SOURCE_MAX));
            }
            $valeurs['status'] = self::STATUS_PENDING;
            $this->modifier($id, $valeurs);
            return $this->toArray($this->ligne($id), true);
        });
    }

    /** @return array<string, mixed> */
    public function withdraw(string $id, User $auteur): array
    {
        return $this->db->transaction(function () use ($id, $auteur): array {
            $ligne = $this->ligneVerrouillee($id);
            if ($ligne['author_id'] !== $auteur->id) {
                throw self::introuvable();
            }
            if (!in_array($ligne['status'], self::OUVERTS, true)) {
                throw ApiException::conflict('invalid_status', 'Seule une proposition en attente (ou en attente de complément) se retire.');
            }
            $this->modifier($id, ['status' => self::STATUS_WITHDRAWN]);
            return $this->toArray($this->ligne($id), false);
        });
    }

    // --- Administrateur : propositions ----------------------------------------

    /**
     * File des propositions (les plus anciennes d'abord), filtrée.
     *
     * @return array{proposals: list<array<string, mixed>>, total: int}
     */
    public function adminList(?string $statut, ?string $kind, ?string $table, int $limite, int $decalage): array
    {
        $conditions = [];
        $params = [];
        if ($statut !== null && $statut !== 'all') {
            if (!in_array($statut, self::STATUSES, true)) {
                throw ApiException::validation('Statut inconnu.', 'status');
            }
            $conditions[] = 'status = ?';
            $params[] = $statut;
        }
        if ($kind !== null) {
            if (!in_array($kind, [self::KIND_CREATION, self::KIND_REVISION], true)) {
                throw ApiException::validation('Type de proposition inconnu.', 'kind');
            }
            $conditions[] = 'kind = ?';
            $params[] = $kind;
        }
        if ($table !== null) {
            $conditions[] = 'target_table = ?';
            $params[] = self::tableFiche($table, 'table');
        }
        $where = $conditions === [] ? '' : ' WHERE ' . implode(' AND ', $conditions);
        $total = (int) $this->db->fetchValue('SELECT COUNT(*) FROM catalog_proposals' . $where, $params);
        $lignes = $this->db->fetchAll(
            'SELECT * FROM catalog_proposals' . $where . ' ORDER BY created_at, id LIMIT ? OFFSET ?',
            [...$params, $limite, $decalage]
        );
        return ['proposals' => array_map(fn (array $l): array => $this->toArray($l, false, true), $lignes), 'total' => $total];
    }

    /**
     * Comparaison valeur par valeur entre la fiche partagée actuelle (révision)
     * et la proposition ; pour une création, tout est ajouté.
     *
     * @return array<string, mixed>
     */
    public function diff(string $id): array
    {
        $ligne = $this->trouver($id) ?? throw self::introuvable();
        $propose = self::contenu($ligne);
        $actuelle = null;
        if ($ligne['kind'] === self::KIND_REVISION) {
            $lue = $this->fiches->read((string) $ligne['target_table'], (string) $ligne['target_id'], '');
            $actuelle = $lue === null || (int) $lue['root']['deleted'] === 1 ? null : $lue['fiche'];
        }
        return [
            'proposal' => $this->toArray($ligne, false, true),
            'base' => $actuelle === null ? null : 'shared',
        ] + Fiches::diff($actuelle, $propose);
    }

    /**
     * Accepte une proposition (pending ou needs_info), éventuellement retouchée
     * ($contenu) : la décision devient un changement en attente de publication.
     * $versionLue : rowVersion de la proposition que l'administrateur a relue
     * (409 row_version_mismatch si l'auteur l'a modifiée depuis).
     * Fiche personnelle acceptée sans retouche : son auteur doit être encore
     * vétérinaire ou responsable de l'espace d'origine (409
     * author_no_longer_member ; une acceptation avec retouche crée une
     * nouvelle fiche partagée et laisse celle de l'espace intacte).
     *
     * @return array{proposal: array<string, mixed>, pendingChange: array<string, mixed>, retouched: bool}
     */
    public function accept(string $id, string $adminId, int $versionLue, mixed $contenu, ?string $reponse): array
    {
        $resultat = $this->db->transaction(function () use ($id, $adminId, $versionLue, $contenu, $reponse): array {
            $ligne = $this->ligneVerrouillee($id);
            self::verifierVersionLue($ligne, $versionLue);
            if (!in_array($ligne['status'], self::OUVERTS, true)) {
                throw ApiException::conflict('invalid_status', 'Seule une proposition en attente (ou en attente de complément) peut être acceptée.');
            }
            $table = (string) $ligne['target_table'];
            $cible = $ligne['target_id'] === null ? null : (string) $ligne['target_id'];
            $propose = self::contenu($ligne);
            $espace = $ligne['workspace_id'] === null ? null : (string) $ligne['workspace_id'];

            if ($ligne['kind'] === self::KIND_REVISION) {
                $finale = $contenu === null ? $propose : $this->fiches->parse($table, $contenu, (string) $cible);
                $actuelle = $this->fichePartagee($table, (string) $cible);
                $this->fiches->checkReferences($finale, null);
                $changement = [
                    'action' => self::ACTION_NEW_VERSION,
                    'target_id' => $cible,
                    'new_id' => $this->fiches->newId($table, (string) $cible, (int) $actuelle['root']['version'] + 1),
                    'content' => $finale,
                ];
                $retouche = CatalogSnapshots::json($finale) !== CatalogSnapshots::json($propose);
                $nouvelleFiche = false;
            } else {
                $finale = $contenu === null ? $propose : $this->fiches->parse($table, $contenu);
                $retouche = CatalogSnapshots::json($finale) !== CatalogSnapshots::json($propose);
                $this->fiches->checkReferences($finale, null);
                if ($espace !== null && !$retouche) {
                    // Sans retouche : la fiche personnelle passe telle quelle dans la base
                    // partagée et garde son identifiant ; elle ne doit pas avoir changé,
                    // et son auteur doit encore pouvoir en décider pour l'espace.
                    if (!$this->auteurToujoursMembre($ligne)) {
                        throw self::auteurPlusMembre();
                    }
                    $actuelle = $this->fichePersonnelle($table, (string) $cible, $espace, true);
                    if (CatalogSnapshots::json($actuelle['fiche']) !== CatalogSnapshots::json($propose)) {
                        throw ApiException::conflict(
                            'personal_fiche_changed',
                            'La fiche personnelle a été modifiée depuis la proposition : l\'auteur doit mettre la proposition à jour (ou acceptez-la avec une retouche).'
                        );
                    }
                    if ($table === 'CUSTOM_NUTRIENTS' && $this->fiches->labelTaken((string) $cible, '')) {
                        throw ApiException::conflict('id_unavailable', 'Cette étiquette de nutriment existe déjà dans la base partagée.');
                    }
                    $changement = [
                        'action' => self::ACTION_ACCEPT_PERSONAL,
                        'target_id' => $cible,
                        'new_id' => null,
                        'source_workspace_id' => $espace,
                        'content' => $finale,
                    ];
                    $nouvelleFiche = false;
                } else {
                    $changement = [
                        'action' => self::ACTION_CREATE,
                        'target_id' => null,
                        'new_id' => $this->idCreation($table, $finale, $espace),
                        'content' => $finale,
                    ];
                    $nouvelleFiche = $espace !== null;
                }
            }

            $attente = $this->insererChangement($table, $changement, $adminId, $id);
            $resultId = $changement['new_id'] ?? $changement['target_id'];
            $this->modifier($id, [
                'status' => self::STATUS_ACCEPTED,
                'response_enc' => $this->chiffrer($id, 'response', $reponse),
                'decided_by' => $adminId,
                'decided_at' => $this->maintenant(),
                'result_id' => $resultId,
            ]);
            $this->log->record($adminId, 'catalog_proposal_accept', 'catalog_proposal', $id, [
                'table' => $table,
                'action' => $changement['action'],
                'resultId' => $resultId,
                'retouched' => $retouche,
                'pendingChangeId' => $attente['id'],
            ]);
            return [
                'proposal' => $this->toArray($this->ligne($id), true, true),
                'pendingChange' => $attente,
                'retouched' => $retouche,
                'nouvelleFiche' => $nouvelleFiche,
                'auteur' => $ligne['author_id'],
                'fiche' => Fiches::label($finale),
            ];
        });
        $this->prevenir($resultat['auteur'], 'accepted', $resultat['fiche'], $reponse, $resultat['nouvelleFiche']);
        unset($resultat['auteur'], $resultat['fiche'], $resultat['nouvelleFiche']);
        return $resultat;
    }

    /**
     * Refus (refused) ou demande de complément (needs_info), réponse obligatoire.
     *
     * @return array<string, mixed>
     */
    public function decide(string $id, string $adminId, int $versionLue, string $statut, string $reponse): array
    {
        if (!in_array($statut, [self::STATUS_REFUSED, self::STATUS_NEEDS_INFO], true)) {
            throw new \InvalidArgumentException('Décision inconnue : ' . $statut);
        }
        $resultat = $this->db->transaction(function () use ($id, $adminId, $versionLue, $statut, $reponse): array {
            $ligne = $this->ligneVerrouillee($id);
            self::verifierVersionLue($ligne, $versionLue);
            if (!in_array($ligne['status'], self::OUVERTS, true)) {
                throw ApiException::conflict('invalid_status', 'Seule une proposition en attente (ou en attente de complément) peut recevoir cette décision.');
            }
            $this->modifier($id, [
                'status' => $statut,
                'response_enc' => $this->chiffrer($id, 'response', $reponse),
                'decided_by' => $adminId,
                'decided_at' => $this->maintenant(),
            ]);
            // La réponse (texte libre) n'est pas journalisée.
            $this->log->record($adminId, $statut === self::STATUS_REFUSED ? 'catalog_proposal_refuse' : 'catalog_proposal_request_info', 'catalog_proposal', $id, [
                'table' => (string) $ligne['target_table'],
                'from' => (string) $ligne['status'],
            ]);
            return [
                'proposal' => $this->toArray($this->ligne($id), true, true),
                'auteur' => $ligne['author_id'],
                'fiche' => Fiches::label(self::contenu($ligne)),
            ];
        });
        $this->prevenir($resultat['auteur'], $statut, $resultat['fiche'], $reponse);
        return ['proposal' => $resultat['proposal']];
    }

    // --- Administrateur : modification directe --------------------------------

    /**
     * Nouvelle fiche partagée (changement en attente).
     *
     * @return array<string, mixed>
     */
    public function adminCreate(string $adminId, string $table, mixed $contenu): array
    {
        $fiche = $this->fiches->parse($table, $contenu);
        return $this->db->transaction(function () use ($adminId, $table, $fiche): array {
            $this->fiches->checkReferences($fiche, null);
            $attente = $this->insererChangement($table, [
                'action' => self::ACTION_CREATE,
                'target_id' => null,
                'new_id' => $this->idCreation($table, $fiche, null),
                'content' => $fiche,
            ], $adminId, null);
            $this->log->record($adminId, 'catalog_fiche_create', 'catalog_pending_change', (string) $attente['id'], [
                'table' => $table,
                'newId' => $attente['newId'],
            ]);
            return $attente;
        });
    }

    /**
     * Nouvelle version d'une fiche partagée (changement en attente).
     *
     * @return array<string, mixed>
     */
    public function adminNewVersion(string $adminId, string $table, string $rowId, mixed $contenu): array
    {
        $fiche = $this->fiches->parse($table, $contenu, $rowId);
        return $this->db->transaction(function () use ($adminId, $table, $rowId, $fiche): array {
            $actuelle = $this->fichePartagee($table, $rowId);
            $this->fiches->checkReferences($fiche, null);
            $attente = $this->insererChangement($table, [
                'action' => self::ACTION_NEW_VERSION,
                'target_id' => $rowId,
                'new_id' => $this->fiches->newId($table, $rowId, (int) $actuelle['root']['version'] + 1),
                'content' => $fiche,
            ], $adminId, null);
            $this->log->record($adminId, 'catalog_fiche_new_version', 'catalog_pending_change', (string) $attente['id'], [
                'table' => $table,
                'targetId' => $rowId,
                'newId' => $attente['newId'],
            ]);
            return $attente;
        });
    }

    /**
     * Fiche partagée à modifier : contenu actuel, et si un changement attend déjà la publication.
     *
     * @return array{content: array<string, mixed>, version: int, pending: bool}
     */
    public function sharedFiche(string $table, string $rowId): array
    {
        $lue = $this->fichePartagee($table, $rowId);
        return [
            'content' => $lue['fiche'],
            'version' => (int) $lue['root']['version'],
            'pending' => $this->db->fetchValue(
                'SELECT 1 FROM catalog_pending_changes WHERE target_table = ? AND fiche_key = ?',
                [$table, $rowId]
            ) !== null,
        ];
    }

    /**
     * Retrait du marché d'une fiche partagée, sans remplaçant (changement en attente).
     *
     * @return array<string, mixed>
     */
    public function adminRetire(string $adminId, string $table, string $rowId, ?string $motif): array
    {
        return $this->db->transaction(function () use ($adminId, $table, $rowId, $motif): array {
            $this->fichePartagee($table, $rowId);
            $attente = $this->insererChangement($table, [
                'action' => self::ACTION_RETIRE,
                'target_id' => $rowId,
                'new_id' => null,
                'content' => $motif === null ? null : ['reason' => $motif],
            ], $adminId, null);
            $this->log->record($adminId, 'catalog_fiche_retire', 'catalog_pending_change', (string) $attente['id'], [
                'table' => $table,
                'targetId' => $rowId,
            ]);
            return $attente;
        });
    }

    /**
     * Changements en attente de publication, dans l'ordre où ils seront appliqués.
     *
     * @return list<array<string, mixed>>
     */
    public function pending(): array
    {
        return array_map(
            static fn (array $l): array => self::changementToArray($l),
            $this->db->fetchAll('SELECT * FROM catalog_pending_changes ORDER BY id')
        );
    }

    /**
     * Annule un changement non publié. Une proposition acceptée qui en était
     * l'origine repasse en attente (pending) et son auteur est prévenu.
     */
    public function cancelPending(string $adminId, string $id): void
    {
        if (!ctype_digit($id) || strlen($id) > 19) {
            throw ApiException::notFound('pending_change_not_found', 'Changement en attente introuvable.');
        }
        $resultat = $this->db->transaction(function () use ($adminId, $id): ?array {
            $changement = $this->db->fetchOne('SELECT * FROM catalog_pending_changes WHERE id = ? FOR UPDATE', [(int) $id])
                ?? throw ApiException::notFound('pending_change_not_found', 'Changement en attente introuvable.');
            $proposition = null;
            if ($changement['proposal_id'] !== null) {
                $proposition = $this->ligneVerrouillee((string) $changement['proposal_id']);
            }
            $this->db->execute('DELETE FROM catalog_pending_changes WHERE id = ?', [(int) $id]);
            if ($proposition !== null) {
                $this->modifier((string) $proposition['id'], [
                    'status' => self::STATUS_PENDING,
                    'decided_by' => null,
                    'decided_at' => null,
                    'result_id' => null,
                ]);
            }
            $this->log->record($adminId, 'catalog_pending_cancel', 'catalog_pending_change', $id, [
                'action' => (string) $changement['action'],
                'table' => (string) $changement['target_table'],
                'proposalId' => $proposition === null ? null : (string) $proposition['id'],
            ]);
            return $proposition === null ? null : [
                'auteur' => $proposition['author_id'],
                'fiche' => Fiches::label(self::contenu($proposition)),
            ];
        });
        if ($resultat !== null) {
            $this->prevenir($resultat['auteur'], self::STATUS_PENDING, $resultat['fiche'], null);
        }
    }

    // --- Fiches personnelles : nouvelle version --------------------------------

    /**
     * Nouvelle version d'une fiche personnelle (règle des versions) dans une
     * révision de l'espace : nouvelles lignes sous un nouvel identifiant,
     * l'ancienne fiche dépréciée avec remplacePar ; les deux apparaissent au
     * pull. Le contenu garde l'identifiant de la fiche remplacée.
     *
     * @return array{id: string, replaces: string, version: int, revision: int}
     */
    public function newPersonalVersion(Membership $membre, string $table, string $rowId, mixed $contenu): array
    {
        $fiche = $this->fiches->parse($table, $contenu, $rowId);
        try {
            return $this->db->transactionWithRetry(function () use ($membre, $table, $rowId, $fiche): array {
                $espace = $membre->workspaceId;
                $revision = $this->revisions->next($espace);
                $ancienne = $this->fichePersonnelle($table, $rowId, $espace, true);
                if ($this->db->fetchValue(
                    "SELECT 1 FROM catalog_pending_changes WHERE action = 'accept_personal' AND source_workspace_id = ? AND target_table = ? AND target_id = ? LIMIT 1",
                    [$espace, $table, $rowId]
                ) !== null) {
                    throw ApiException::conflict('pending_publication', 'Cette fiche a été acceptée dans la base partagée et attend sa publication : elle ne se modifie plus.');
                }
                $this->fiches->checkReferences($fiche, $espace);
                $version = (int) $ancienne['root']['version'] + 1;
                $nouvelId = $this->fiches->newId($table, $rowId, $version, $espace);
                $maintenant = $this->clock->now()->setTimezone(new \DateTimeZone('UTC'))->format('Y-m-d H:i:s.v');
                $nouvelle = Fiches::rewrite($fiche, $nouvelId, $version);
                $this->fiches->insert($nouvelle, $espace, $version, $membre->userId, $revision, $maintenant);
                $this->fiches->deprecate($table, $rowId, $espace, $nouvelId, $membre->userId, $revision, $maintenant);
                // Partages de groupe : la nouvelle version est partagée comme l'ancienne ;
                // fiches de groupe qu'elle cite : notées (lisibles après un retrait).
                $this->groups?->copyShares($espace, $table, $rowId, $nouvelId, $membre->userId);
                foreach ($nouvelle['rows'] as $t => $lignes) {
                    foreach ($lignes as $room) {
                        $this->visibility?->grantCitations($espace, $t, $room);
                    }
                }
                return ['id' => $nouvelId, 'replaces' => $rowId, 'version' => $version, 'revision' => $revision];
            }, Database::READ_COMMITTED);
        } catch (\PDOException $e) {
            if (Database::isDeadlock($e) || Database::isLockWaitTimeout($e)) {
                throw new ApiException(503, 'server_busy', 'Le serveur est occupé : réessayez dans quelques instants.', [], ['Retry-After' => '5']);
            }
            throw $e;
        }
    }

    // --- Outils -----------------------------------------------------------------

    /**
     * Fiche partagée vivante et non dépréciée.
     *
     * @return array{root: array<string, mixed>, fiche: array<string, mixed>}
     */
    private function fichePartagee(string $table, string $id): array
    {
        $lue = $this->fiches->read($table, $id, '');
        if ($lue === null || (int) $lue['root']['deleted'] === 1) {
            throw ApiException::notFound('fiche_not_found', 'Fiche introuvable dans la base partagée.');
        }
        if ((int) $lue['root']['deprecated'] !== 0) {
            throw ApiException::conflict('fiche_replaced', 'Cette fiche a été remplacée ou retirée : partez de sa version à jour.');
        }
        return $lue;
    }

    /**
     * Fiche personnelle vivante et non dépréciée d'un espace.
     *
     * @return array{root: array<string, mixed>, fiche: array<string, mixed>}
     */
    private function fichePersonnelle(string $table, string $id, string $espace, bool $verrou = false): array
    {
        $lue = $this->fiches->read($table, $id, $espace, $verrou);
        if ($lue === null || $lue['root']['workspace_id'] !== $espace) {
            throw ApiException::notFound('fiche_not_found', 'Fiche introuvable dans cet espace.');
        }
        if ((int) $lue['root']['deleted'] === 1) {
            throw ApiException::conflict('fiche_deleted', 'Cette fiche a été supprimée.');
        }
        if ((int) $lue['root']['deprecated'] !== 0) {
            throw ApiException::conflict('fiche_replaced', 'Cette fiche a été remplacée : partez de sa version à jour.');
        }
        return $lue;
    }

    /**
     * Identifiant d'une fiche partagée créée : uuid généré par le serveur ;
     * CUSTOM_NUTRIENTS garde son étiquette si elle est libre dans la base
     * partagée et, pour une proposition d'un espace ($espace), là où cet
     * espace la verrait (Fiches::labelAvailable), sinon « <ÉTIQUETTE>_V<n> ».
     * Les bases des autres espaces ne sont pas consultées (la réponse ne doit
     * rien en révéler).
     *
     * @param array<string, mixed> $fiche
     */
    private function idCreation(string $table, array $fiche, ?string $espace): string
    {
        if ($table === 'CUSTOM_NUTRIENTS' && $this->fiches->labelAvailable((string) $fiche['rowId'], $espace)) {
            return (string) $fiche['rowId'];
        }
        return $this->fiches->newId($table, (string) $fiche['rowId'], 2, $espace);
    }

    /**
     * @param array<string, mixed> $changement action, target_id, new_id, content, source_workspace_id
     * @return array<string, mixed>
     */
    private function insererChangement(string $table, array $changement, string $adminId, ?string $propositionId): array
    {
        $cle = (string) ($changement['target_id'] ?? $changement['new_id']);
        if ($changement['new_id'] !== null && ReservedIds::isReservable($table)) {
            // Réservé dès la décision : aucune fiche personnelle ne peut le prendre d'ici la publication.
            $this->reservedIds->reserve([[$table, (string) $changement['new_id']]], $this->maintenant());
        }
        try {
            $this->db->insert('catalog_pending_changes', [
                'action' => $changement['action'],
                'target_table' => $table,
                'target_id' => $changement['target_id'],
                'new_id' => $changement['new_id'],
                'fiche_key' => $cle,
                'source_workspace_id' => $changement['source_workspace_id'] ?? null,
                'proposal_id' => $propositionId,
                'content' => $changement['content'] === null ? null : CatalogSnapshots::json($changement['content']),
                'created_by' => $adminId,
                'created_at' => $this->maintenant(),
            ]);
        } catch (\PDOException $e) {
            if (Database::isDuplicateKey($e)) {
                throw ApiException::conflict(
                    'pending_change_exists',
                    'Un changement de cette fiche attend déjà la publication : publiez-le ou annulez-le d\'abord.'
                );
            }
            throw $e;
        }
        $id = (int) $this->db->lastInsertId();
        return self::changementToArray((array) $this->db->fetchOne('SELECT * FROM catalog_pending_changes WHERE id = ?', [$id]));
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    public static function changementToArray(array $l): array
    {
        $contenu = $l['content'] === null ? null : json_decode((string) $l['content'], true, 512, JSON_THROW_ON_ERROR);
        return [
            'id' => (int) $l['id'],
            'action' => (string) $l['action'],
            'table' => (string) $l['target_table'],
            'targetId' => $l['target_id'] === null ? null : (string) $l['target_id'],
            'newId' => $l['new_id'] === null ? null : (string) $l['new_id'],
            'workspaceId' => $l['source_workspace_id'] === null ? null : (string) $l['source_workspace_id'],
            'proposalId' => $l['proposal_id'] === null ? null : (string) $l['proposal_id'],
            'label' => is_array($contenu) && isset($contenu['rows']) ? Fiches::label($contenu) : null,
            'reason' => is_array($contenu) && isset($contenu['reason']) ? (string) $contenu['reason'] : null,
            'createdBy' => $l['created_by'] === null ? null : (string) $l['created_by'],
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ];
    }

    /**
     * @param array<string, mixed> $l ligne de catalog_proposals
     * @return array<string, mixed>
     */
    private function toArray(array $l, bool $avecContenu, bool $vueAdmin = false): array
    {
        $id = (string) $l['id'];
        $resultat = [
            'id' => $id,
            'kind' => (string) $l['kind'],
            'status' => (string) $l['status'],
            'workspaceId' => $l['workspace_id'] === null ? null : (string) $l['workspace_id'],
            'targetTable' => (string) $l['target_table'],
            'targetId' => $l['target_id'] === null ? null : (string) $l['target_id'],
            'resultId' => $l['result_id'] === null ? null : (string) $l['result_id'],
            'label' => Fiches::label(self::contenu($l)),
            'justification' => $this->dechiffrer($id, 'justification', (string) $l['justification_enc']),
            'source' => $l['source_enc'] === null ? null : $this->dechiffrer($id, 'source', (string) $l['source_enc']),
            'response' => $l['response_enc'] === null ? null : $this->dechiffrer($id, 'response', (string) $l['response_enc']),
            'decidedAt' => Dates::dbToIso($l['decided_at'] === null ? null : (string) $l['decided_at']),
            'catalogVersion' => $l['catalog_version'] === null ? null : (int) $l['catalog_version'],
            'published' => $l['catalog_version'] !== null,
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'updatedAt' => Dates::dbToIso((string) $l['updated_at']),
            'rowVersion' => (int) $l['row_version'],
        ];
        if ($vueAdmin) {
            $auteur = $l['author_id'] === null ? null : $this->users->findById((string) $l['author_id']);
            $resultat['author'] = $auteur === null ? null : ['id' => $auteur->id, 'displayName' => $auteur->displayName];
            $resultat['decidedBy'] = $l['decided_by'] === null ? null : (string) $l['decided_by'];
        }
        if ($avecContenu) {
            $resultat['content'] = self::contenu($l);
        }
        return $resultat;
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private static function contenu(array $l): array
    {
        return (array) json_decode((string) $l['content'], true, 512, JSON_THROW_ON_ERROR);
    }

    /** @return array<string, mixed>|null */
    private function trouver(string $id): ?array
    {
        return Uuid::isValid($id) ? $this->db->fetchOne('SELECT * FROM catalog_proposals WHERE id = ?', [$id]) : null;
    }

    /** @return array<string, mixed> */
    private function ligne(string $id): array
    {
        return $this->trouver($id) ?? throw self::introuvable();
    }

    /**
     * rowVersion d'une décision d'administrateur (accepter, refuser, demander
     * un complément), obligatoire : la version de la proposition relue.
     *
     * @param array<string, mixed> $corps
     */
    public static function readVersion(array $corps): int
    {
        $version = $corps['rowVersion'] ?? null;
        if (!is_int($version) || $version < 1) {
            throw ApiException::validation('« rowVersion » (version de la proposition relue) est obligatoire.', 'rowVersion');
        }
        return $version;
    }

    /**
     * Vrai si l'auteur d'une proposition de fiche personnelle est encore
     * vétérinaire ou responsable de l'espace d'origine (proposition d'une
     * fiche partagée : toujours vrai).
     *
     * @param array<string, mixed> $ligne
     */
    public function auteurToujoursMembre(array $ligne): bool
    {
        if ($ligne['workspace_id'] === null) {
            return true;
        }
        return $ligne['author_id'] !== null
            && $this->access->can((string) $ligne['author_id'], (string) $ligne['workspace_id'], Role::VETERINARIANS);
    }

    public static function auteurPlusMembre(): ApiException
    {
        return ApiException::conflict(
            'author_no_longer_member',
            'L\'auteur de la proposition n\'est plus vétérinaire ou responsable de l\'espace d\'origine : la fiche de cet espace ne peut pas passer dans la base partagée (acceptez-la avec une retouche pour en créer une nouvelle).'
        );
    }

    /** @param array<string, mixed> $ligne */
    private static function verifierVersionLue(array $ligne, int $versionLue): void
    {
        if ((int) $ligne['row_version'] !== $versionLue) {
            throw new ApiException(
                409,
                'row_version_mismatch',
                'La proposition a changé depuis votre lecture : relisez-la avant de décider.',
                ['rowVersion' => (int) $ligne['row_version']]
            );
        }
    }

    /** @return array<string, mixed> */
    private function ligneVerrouillee(string $id): array
    {
        if (!Uuid::isValid($id)) {
            throw self::introuvable();
        }
        return $this->db->fetchOne('SELECT * FROM catalog_proposals WHERE id = ? FOR UPDATE', [$id]) ?? throw self::introuvable();
    }

    /** @param array<string, mixed> $valeurs */
    private function modifier(string $id, array $valeurs): void
    {
        $valeurs['updated_at'] = $this->maintenant();
        $affectations = array_map(static fn (string $c): string => '`' . $c . '` = ?', array_keys($valeurs));
        $affectations[] = '`row_version` = `row_version` + 1';
        $this->db->execute(
            'UPDATE catalog_proposals SET ' . implode(', ', $affectations) . ' WHERE id = ?',
            [...array_values($valeurs), $id]
        );
    }

    private function chiffrer(string $id, string $colonne, ?string $clair): ?string
    {
        return $this->cipher->encryptNullable(null, self::TABLE, $colonne, $id, $clair);
    }

    private function dechiffrer(string $id, string $colonne, string $stocke): string
    {
        return $this->cipher->decrypt(null, self::TABLE, $colonne, $id, $stocke);
    }

    /** Courriel à l'auteur d'une proposition (après validation ; un échec est journalisé). */
    private function prevenir(mixed $auteurId, string $etat, string $fiche, ?string $reponse, bool $nouvelleFiche = false): void
    {
        $auteur = is_string($auteurId) ? $this->users->findById($auteurId) : null;
        if ($auteur === null) {
            return;
        }
        $this->send($this->templates->proposalStatusChanged($auteur->email, $auteur->displayName, $etat, $fiche, $reponse, $nouvelleFiche));
    }

    public function send(Message $message): void
    {
        try {
            $this->mailer->send($message);
        } catch (\RuntimeException $e) {
            Log::warning('propositions : courriel non envoyé (' . $e::class . ')');
        }
    }

    private function maintenant(): string
    {
        return Dates::toDb($this->clock->now());
    }

    private static function introuvable(): ApiException
    {
        return ApiException::notFound('proposal_not_found', 'Proposition introuvable.');
    }

    /** Table de fiche versionnée, sinon 422. */
    public static function tableFiche(mixed $valeur, string $champ): string
    {
        if (!is_string($valeur) || !Fiches::isVersioned($valeur)) {
            throw ApiException::validation('Table de fiche inconnue (FOOD, REFERENCE_EV, EQUATIONS, BIBLIO_REFS ou CUSTOM_NUTRIENTS).', $champ);
        }
        return $valeur;
    }

    /**
     * @param array<string, mixed> $corps
     * @param list<string> $permises
     */
    private static function choix(array $corps, string $champ, array $permises): string
    {
        $valeur = $corps[$champ] ?? null;
        if (!is_string($valeur) || !in_array($valeur, $permises, true)) {
            throw ApiException::validation(sprintf('Valeur non permise pour « %s ».', $champ), $champ);
        }
        return $valeur;
    }

    /** @param array<string, mixed> $corps */
    private static function identifiantOptionnel(array $corps, string $champ): ?string
    {
        $valeur = $corps[$champ] ?? null;
        if ($valeur === null) {
            return null;
        }
        if (!is_string($valeur) || $valeur === '' || mb_strlen($valeur) > 191) {
            throw ApiException::validation(sprintf('« %s » est invalide.', $champ), $champ);
        }
        return $valeur;
    }

    /**
     * Texte libre du corps (espaces de bord retirés ; vide = absent).
     *
     * @param array<string, mixed> $corps
     */
    public static function texte(array $corps, string $champ, bool $obligatoire, int $max): ?string
    {
        $valeur = $corps[$champ] ?? null;
        if ($valeur !== null && !is_string($valeur)) {
            throw ApiException::validation(sprintf('Le champ « %s » doit être un texte.', $champ), $champ);
        }
        $valeur = $valeur === null ? '' : trim($valeur);
        if ($valeur === '') {
            if ($obligatoire) {
                throw ApiException::validation(sprintf('Le champ « %s » est obligatoire.', $champ), $champ);
            }
            return null;
        }
        if (mb_strlen($valeur) > $max) {
            throw ApiException::validation(sprintf('Le champ « %s » est trop long (%d caractères au plus).', $champ, $max), $champ);
        }
        return $valeur;
    }
}
