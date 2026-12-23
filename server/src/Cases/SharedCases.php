<?php

declare(strict_types=1);

namespace VetNutri\Cases;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Cas envoyés pour avis ou correction : copie d'une fiche (export JSON de l'animal entier),
 * ouverte par un lien avec un compte actif, et commentaires de correction accrochés à ses
 * éléments. Cas figé : le contenu de l'envoi ne change plus. Cas vivant (live) : son auteur
 * renvoie le contenu quand sa fiche change (updateContent), le lien montre la fiche du moment.
 * Boîte de dépôt : lien permanent d'un compte (un enseignant) où d'autres comptes déposent leurs
 * cas ; il ne sert qu'à déposer, jamais à lire.
 *
 * Cas adressé : l'auteur choisit ses destinataires dans l'annuaire (Directory, inscription
 * volontaire) ; ils le reçoivent aussitôt, sans lien, et un courriel les prévient
 * (CaseNotifications), comme les messages et l'avis rendu qui suivent. Il peut aussi l'adresser à
 * une adresse électronique (shared_case_invites) : le compte actif de cette adresse le reçoit
 * aussitôt ; sinon un courriel invite à s'inscrire, et le cas parvient au compte créé avec cette
 * adresse (30 jours). L'auteur ne voit pas si l'adresse avait déjà un compte : un destinataire par
 * adresse n'apparaît dans son suivi qu'après avoir ouvert le cas.
 * Retour de référé (reply_to_id) : le destinataire d'un cas en renvoie un à son auteur, lié au
 * premier ; read_only : le destinataire lit sans pouvoir dupliquer (protection de l'application).
 *
 * Accès à un cas : son auteur, et tout compte qui l'a ouvert par son lien (shared_case_access).
 * Un cas retiré par son auteur ou expiré ne s'ouvre plus et ne se lit plus par les
 * destinataires ; l'auteur le voit encore dans sa liste jusqu'à sa suppression.
 */
final class SharedCases
{
    public const MAX_CONTENT_BYTES = 4 * 1024 * 1024;
    /** Cas qu'un compte peut garder envoyés en même temps. */
    public const MAX_PAR_COMPTE = 100;
    /** Place totale des cas d'un compte (contenus avant chiffrement) : 100 cas de 4 Mo feraient 400 Mo. */
    public const MAX_OCTETS_PAR_COMPTE = 64 * 1024 * 1024;
    public const MAX_COMMENTAIRES = 500;
    /** Boîtes de dépôt qu'un compte peut garder. */
    public const MAX_BOITES = 20;
    public const ANCRES = ['case', 'consultation', 'ration', 'ration_line', 'nutrient'];
    public const NATURES = ['remark', 'error', 'to_fix', 'ok'];
    private const TITRE_MAX = 200;
    private const MESSAGE_MAX = 2000;
    private const COMMENTAIRE_MAX = 4000;
    private const DUREE_MAX_JOURS = 365;
    private const COAUTEURS_MAX = 10;
    /** Destinataires choisis dans l'annuaire, au plus, par envoi. */
    public const DESTINATAIRES_MAX = 5;
    public const URGENCES = ['routine', 'soon', 'urgent'];
    /** Durée d'une invitation par adresse électronique. */
    public const INVITATION_JOURS = 30;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
        private readonly ?Directory $directory = null,
        private readonly ?CaseNotifications $notifications = null,
        private readonly ?BlindIndex $blindIndex = null,
        private readonly ?CaseContacts $contacts = null,
    ) {
    }

    /**
     * Envoie un cas. Le jeton du lien n'est renvoyé qu'ici (seule son empreinte est gardée).
     *
     * @return array{case: array<string, mixed>, token: string}
     */
    public function create(
        string $userId,
        string $titre,
        ?string $message,
        string $contenu,
        bool $anonymise,
        ?int $joursValidite,
        bool $vivant = false,
        ?string $animalId = null,
        ?string $depot = null,
        array $destinataires = [],
        ?string $urgence = null,
        array $courriels = [],
        ?string $reponseA = null,
        bool $lectureSeule = false,
        array $coAuteurs = [],
    ): array {
        // Adresses électroniques : normalisées, sans doublon
        $adressesCourriel = [];
        foreach ($courriels as $c) {
            $c = is_string($c) ? trim($c) : '';
            if ($c === '' || strlen($c) > 254 || filter_var($c, FILTER_VALIDATE_EMAIL) === false) {
                throw ApiException::validation('Adresse électronique invalide.', 'emails');
            }
            // Première saisie gardée telle quelle
            $adressesCourriel[mb_strtolower($c)] ??= $c;
        }
        $adressesCourriel = array_values($adressesCourriel);
        if ($adressesCourriel !== [] && $this->blindIndex === null) {
            throw ApiException::validation('Envoi par adresse indisponible.', 'emails');
        }
        // Retour de référé : vers l'auteur d'un cas reçu, sans passer par l'annuaire
        $origine = null;
        if ($reponseA !== null) {
            $origine = $this->accessible($userId, $reponseA);
            if ((string) $origine['sender_id'] === $userId) {
                throw ApiException::validation('Un retour s\'adresse à l\'auteur d\'un cas reçu.', 'replyTo');
            }
        }
        if ($urgence !== null && !in_array($urgence, self::URGENCES, true)) {
            throw ApiException::validation('Urgence inconnue.', 'urgency');
        }
        $adresses = [];
        foreach ($destinataires as $d) {
            if (!is_string($d) || !Uuid::isValid($d)) {
                throw ApiException::validation('Destinataire invalide.', 'recipients');
            }
            $adresses[$d] = true;
        }
        $adresses = array_keys($adresses);
        if (count($adresses) + count($adressesCourriel) > self::DESTINATAIRES_MAX) {
            throw ApiException::validation('Cinq destinataires au plus.', 'recipients');
        }
        if (in_array($userId, $adresses, true)) {
            throw ApiException::validation('Vous ne pouvez pas vous adresser un cas.', 'recipients');
        }
        $retourA = $origine === null ? null : (string) $origine['sender_id'];
        foreach ($adresses as $d) {
            // L'annuaire (inscription volontaire) dit qui accepte des cas d'inconnus ; un retour de
            // référé va à l'auteur du cas reçu ; un contact (correspondant, collègue) se choisit aussi
            if ($d !== $retourA && ($this->directory === null || !$this->directory->acceptsCases($d))
                && ($this->contacts === null || !$this->contacts->isContact($userId, $d))) {
                throw ApiException::validation('Ce destinataire n\'est plus dans l\'annuaire ou n\'accepte pas de cas.', 'recipients');
            }
        }
        $titre = trim($titre);
        if ($titre === '' || mb_strlen($titre) > self::TITRE_MAX) {
            throw ApiException::validation('Le titre du cas est obligatoire (200 caractères au plus).', 'title');
        }
        $message = $message === null ? null : trim($message);
        if ($message === '') {
            $message = null;
        }
        if ($message !== null && mb_strlen($message) > self::MESSAGE_MAX) {
            throw ApiException::validation('Message trop long.', 'message');
        }
        $taille = $this->tailleContenu($contenu);
        $animalId = $animalId === null ? null : trim($animalId);
        if ($animalId === '') {
            $animalId = null;
        }
        if ($animalId !== null && strlen($animalId) > 191) {
            throw ApiException::validation('Identifiant de l\'animal invalide.', 'animalId');
        }
        if ($joursValidite !== null && ($joursValidite < 1 || $joursValidite > self::DUREE_MAX_JOURS)) {
            throw ApiException::validation('Durée de validité invalide (1 à 365 jours).', 'expiresInDays');
        }
        if ($retourA !== null && !in_array($retourA, $adresses, true)) {
            if (count($adresses) + count($adressesCourriel) >= self::DESTINATAIRES_MAX) {
                throw ApiException::validation('Cinq destinataires au plus.', 'recipients');
            }
            $adresses[] = $retourA;
        }

        $invitations = [];
        $resultat = $this->db->transaction(function () use ($userId, $titre, $message, $contenu, $taille, $anonymise, $joursValidite, $vivant, $animalId, $depot, &$adresses, $urgence, $adressesCourriel, $origine, $lectureSeule, &$invitations, $coAuteurs): array {
            $compte = $this->db->fetchOne('SELECT status FROM users WHERE id = ? FOR UPDATE', [$userId]);
            if ($compte === null || $compte['status'] !== 'active') {
                throw ApiException::forbidden('account_not_validated', 'Compte non validé.');
            }
            $nombre = (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_cases WHERE sender_id = ?', [$userId]);
            if ($nombre >= self::MAX_PAR_COMPTE) {
                throw ApiException::conflict('too_many_shared_cases', 'Trop de cas envoyés : supprimez-en d\'anciens.');
            }
            $this->exigerPlace($userId, $taille, null);
            // Dépôt dans la boîte d'un autre compte : il reçoit le cas sans échange de lien.
            $boite = $depot === null ? null : $this->boiteDuLien($depot);
            if ($boite !== null && (string) $boite['owner_id'] === $userId) {
                throw ApiException::validation('Cette boîte de dépôt est la vôtre.', 'dropbox');
            }
            $id = Uuid::v4();
            $jeton = self::jeton();
            $maintenant = $this->clock->now();
            $this->db->insert('shared_cases', [
                'id' => $id,
                'token_hash' => hash('sha256', $jeton),
                'sender_id' => $userId,
                'dropbox_id' => $boite === null ? null : (string) $boite['id'],
                'reply_to_id' => $origine === null ? null : (string) $origine['id'],
                'read_only' => $lectureSeule ? 1 : 0,
                'live' => $vivant ? 1 : 0,
                'urgency' => $urgence,
                'source_animal_id' => $animalId,
                'title_enc' => $this->cipher->encrypt(null, 'shared_cases', 'title_enc', $id, $titre),
                'message_enc' => $this->cipher->encryptNullable(null, 'shared_cases', 'message_enc', $id, $message),
                'content_enc' => $this->cipher->encrypt(null, 'shared_cases', 'content_enc', $id, $contenu),
                'content_bytes' => $taille,
                'anonymized' => $anonymise ? 1 : 0,
                'created_at' => Dates::toDb($maintenant),
                'expires_at' => $joursValidite === null ? null : Dates::toDb($maintenant->modify('+' . $joursValidite . ' days')),
            ]);
            if ($boite !== null) {
                $this->db->insert('shared_case_access', [
                    'case_id' => $id,
                    'user_id' => (string) $boite['owner_id'],
                    'opened_at' => Dates::toDb($maintenant),
                ]);
            }
            foreach ($adresses as $d) {
                $this->db->execute(
                    'INSERT INTO shared_case_access (case_id, user_id, opened_at, addressed) VALUES (?, ?, ?, 1)
                     ON DUPLICATE KEY UPDATE addressed = 1',
                    [$id, $d, Dates::toDb($maintenant)]
                );
            }
            foreach ($adressesCourriel as $courriel) {
                $empreinte = $this->blindIndex->email($courriel);
                $compte = $this->db->fetchOne('SELECT id, status, email_verified_at FROM users WHERE email_bidx = ?', [$empreinte]);
                if ($compte !== null && (string) $compte['id'] === $userId) {
                    throw ApiException::validation('Vous ne pouvez pas vous adresser un cas.', 'emails');
                }
                // Adresse confirmée exigée : un compte validé sans confirmation du courriel
                // n'a pas prouvé qu'il tient cette boîte, il ne reçoit pas ce qui lui est adressé
                $remis = $compte !== null && $compte['status'] === 'active' && $compte['email_verified_at'] !== null;
                // Une seule invitation par adresse et par jour, tous expéditeurs confondus
                $dejaInvitee = $this->db->fetchOne(
                    'SELECT 1 AS oui FROM shared_case_invites WHERE email_bidx = ? AND claimed_at IS NULL AND created_at > ? LIMIT 1',
                    [$empreinte, Dates::toDb($maintenant->modify('-1 day'))]
                ) !== null;
                $inviteId = Uuid::v4();
                $this->db->insert('shared_case_invites', [
                    'id' => $inviteId,
                    'case_id' => $id,
                    'email_bidx' => $empreinte,
                    'email_enc' => $this->cipher->encrypt(null, 'shared_case_invites', 'email_enc', $inviteId, $courriel),
                    'created_at' => Dates::toDb($maintenant),
                    'expires_at' => Dates::toDb($maintenant->modify('+' . self::INVITATION_JOURS . ' days')),
                    'claimed_at' => $remis ? Dates::toDb($maintenant) : null,
                ]);
                if ($remis) {
                    $this->db->execute(
                        'INSERT INTO shared_case_access (case_id, user_id, opened_at, addressed, via_email) VALUES (?, ?, ?, 1, 1)
                         ON DUPLICATE KEY UPDATE addressed = 1',
                        [$id, (string) $compte['id'], Dates::toDb($maintenant)]
                    );
                    if (!in_array((string) $compte['id'], $adresses, true)) {
                        $adresses[] = (string) $compte['id'];
                    }
                } elseif ($compte === null && !$dejaInvitee) {
                    // Pas de compte : invitation à s'inscrire (un compte en attente le recevra à sa validation)
                    $invitations[] = $courriel;
                }
            }
            $this->ajouterCoAuteurs($id, $userId, $coAuteurs);
            return ['case' => $this->resume($this->ligne($id), $userId), 'token' => $jeton];
        });
        // Après l'écriture : un courriel qui ne part pas n'annule rien
        if ($adresses !== []) {
            $this->notifications?->addressed((string) $resultat['case']['id'], $userId, $adresses, $urgence, $retourA);
        }
        foreach ($invitations as $courriel) {
            $this->notifications?->invited($courriel, $userId, $urgence, self::INVITATION_JOURS);
        }
        return $resultat;
    }

    /**
     * L'auteur renvoie le contenu de sa fiche : automatiquement pour un cas vivant, à la demande
     * (« Mettre à jour le cas ») pour un cas figé ; le fil de commentaires reste le même et les
     * destinataires voient « Mis à jour ». Sans effet si rien n'a changé. [$coAuteurs] : co-auteurs
     * apparus depuis l'envoi (ajoutés seulement).
     *
     * @param list<mixed> $coAuteurs
     * @return array<string, mixed>
     */
    public function updateContent(string $userId, string $id, string $contenu, array $coAuteurs = []): array
    {
        $taille = $this->tailleContenu($contenu);
        $ligne = $this->duCompte($userId, $id);
        $casId = (string) $ligne['id'];
        if (!$this->ouvert($ligne)) {
            throw ApiException::conflict('shared_case_closed', 'Ce cas est clos : il ne se met plus à jour.');
        }
        $this->ajouterCoAuteurs($casId, $userId, $coAuteurs);
        $actuel = $this->contenu($casId);
        if ($actuel !== $contenu) {
            $this->exigerPlace($userId, $taille, $casId);
            $this->db->execute(
                'UPDATE shared_cases SET content_enc = ?, content_bytes = ?, content_updated_at = ? WHERE id = ?',
                [$this->cipher->encrypt(null, 'shared_cases', 'content_enc', $casId, $contenu), $taille, Dates::toDb($this->clock->now()), $casId]
            );
        }
        return $this->resume($this->ligne($casId), $userId);
    }

    /**
     * Co-auteurs de la fiche envoyée (comptes qui ont créé ou modifié une de ses consultations) :
     * ils gardent l'accès au cas et à ses commentaires. Seuls les comptes actifs qui partagent un
     * cabinet ou une école avec l'auteur sont retenus ; les autres sont ignorés sans le dire.
     *
     * @param list<mixed> $coAuteurs
     */
    private function ajouterCoAuteurs(string $casId, string $userId, array $coAuteurs): void
    {
        $ids = [];
        foreach ($coAuteurs as $c) {
            if (is_string($c) && Uuid::isValid($c) && $c !== $userId) {
                $ids[$c] = true;
            }
        }
        foreach (array_slice(array_keys($ids), 0, self::COAUTEURS_MAX) as $c) {
            $commun = $this->db->fetchValue(
                "SELECT 1 FROM workspace_members a JOIN workspace_members b ON b.workspace_id = a.workspace_id
                 JOIN workspaces w ON w.id = a.workspace_id JOIN users u ON u.id = b.user_id
                 WHERE a.user_id = ? AND b.user_id = ? AND w.type IN ('cabinet', 'ecole') AND u.status = 'active'
                   AND (w.totp_required_from IS NULL OR w.totp_required_from > ? OR u.totp_enabled = 1) LIMIT 1",
                [$userId, $c, Dates::toDb($this->clock->now())]
            );
            if ($commun === null) {
                continue;
            }
            $this->db->execute(
                'INSERT INTO shared_case_access (case_id, user_id, opened_at, coauthor) VALUES (?, ?, ?, 1)
                 ON DUPLICATE KEY UPDATE coauthor = 1',
                [$casId, $c, Dates::toDb($this->clock->now())]
            );
        }
    }

    /**
     * Refuse un contenu qui ferait dépasser au compte la place totale de ses cas ([$saufCas] :
     * le cas dont le contenu est remplacé, qui ne compte pas deux fois).
     */
    private function exigerPlace(string $userId, int $taille, ?string $saufCas): void
    {
        $occupe = (int) $this->db->fetchValue(
            'SELECT COALESCE(SUM(content_bytes), 0) FROM shared_cases WHERE sender_id = ? AND id <> ?',
            [$userId, $saufCas ?? '']
        );
        if ($occupe + $taille > self::MAX_OCTETS_PAR_COMPTE) {
            throw ApiException::conflict('shared_cases_storage_full', 'Place des cas envoyés dépassée : supprimez-en d\'anciens.');
        }
    }

    /** Espace où le compte ouvre et duplique ses cas reçus (null : l'espace ouvert). */
    public function importWorkspace(string $userId): ?string
    {
        $v = $this->db->fetchValue('SELECT case_workspace_id FROM users WHERE id = ?', [$userId]);
        return is_string($v) ? $v : null;
    }

    /** Choisit l'espace des cas reçus : un espace dont le compte est membre avec droit d'écriture, ou null. */
    public function setImportWorkspace(string $userId, ?string $espace): ?string
    {
        if ($espace !== null) {
            $role = $this->db->fetchValue(
                'SELECT m.role FROM workspace_members m JOIN workspaces w ON w.id = m.workspace_id JOIN users u ON u.id = m.user_id
                 WHERE m.workspace_id = ? AND m.user_id = ? AND (w.totp_required_from IS NULL OR w.totp_required_from > ? OR u.totp_enabled = 1)',
                [$espace, $userId, Dates::toDb($this->clock->now())]
            );
            if (!is_string($role) || $role === 'lecture') {
                throw ApiException::validation('Espace inconnu, ou en lecture seule.', 'importWorkspaceId');
            }
        }
        $this->db->execute('UPDATE users SET case_workspace_id = ? WHERE id = ?', [$espace, $userId]);
        return $espace;
    }

    // --- Boîtes de dépôt ------------------------------------------------------------------------

    /**
     * Crée une boîte de dépôt : lien permanent où d'autres comptes envoient leurs cas.
     *
     * @return array<string, mixed>
     */
    public function createDropbox(string $userId, string $titre): array
    {
        $titre = trim($titre);
        if ($titre === '' || mb_strlen($titre) > self::TITRE_MAX) {
            throw ApiException::validation('Le nom de la boîte est obligatoire (200 caractères au plus).', 'title');
        }
        return $this->db->transaction(function () use ($userId, $titre): array {
            $compte = $this->db->fetchOne('SELECT status FROM users WHERE id = ? FOR UPDATE', [$userId]);
            if ($compte === null || $compte['status'] !== 'active') {
                throw ApiException::forbidden('account_not_validated', 'Compte non validé.');
            }
            $nombre = (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_case_dropboxes WHERE owner_id = ?', [$userId]);
            if ($nombre >= self::MAX_BOITES) {
                throw ApiException::conflict('too_many_dropboxes', 'Trop de boîtes de dépôt : supprimez-en d\'anciennes.');
            }
            $id = Uuid::v4();
            $jeton = self::jeton();
            $this->db->insert('shared_case_dropboxes', [
                'id' => $id,
                'token_hash' => hash('sha256', $jeton),
                'token_enc' => $this->cipher->encrypt(null, 'shared_case_dropboxes', 'token_enc', $id, $jeton),
                'owner_id' => $userId,
                'title_enc' => $this->cipher->encrypt(null, 'shared_case_dropboxes', 'title_enc', $id, $titre),
                'created_at' => Dates::toDb($this->clock->now()),
            ]);
            return $this->boite($this->db->fetchOne('SELECT * FROM shared_case_dropboxes WHERE id = ?', [$id]) ?? []);
        });
    }

    /**
     * Boîtes de dépôt du compte, avec leur lien (le propriétaire peut le relire).
     *
     * @return list<array<string, mixed>>
     */
    public function dropboxes(string $userId): array
    {
        $lignes = $this->db->fetchAll('SELECT * FROM shared_case_dropboxes WHERE owner_id = ? ORDER BY created_at DESC, id', [$userId]);
        return array_map(fn (array $l): array => $this->boite($l), $lignes);
    }

    /** Supprime une boîte : son lien ne reçoit plus rien ; les cas déjà déposés restent. */
    public function deleteDropbox(string $userId, string $id): void
    {
        $retirees = Uuid::isValid($id)
            ? $this->db->execute('DELETE FROM shared_case_dropboxes WHERE id = ? AND owner_id = ?', [$id, $userId])
            : 0;
        if ($retirees === 0) {
            throw ApiException::notFound('dropbox_not_found', 'Boîte de dépôt introuvable.');
        }
    }

    /**
     * Ce qu'un déposant voit d'une boîte avant d'y envoyer un cas : son nom et son propriétaire.
     *
     * @return array<string, mixed>
     */
    public function checkDropbox(string $lien): array
    {
        $boite = $this->boiteDuLien($lien);
        $id = (string) $boite['id'];
        $proprietaire = (string) $boite['owner_id'];
        $nom = $this->db->fetchValue('SELECT display_name_enc FROM users WHERE id = ?', [$proprietaire]);
        return [
            'title' => $this->cipher->decrypt(null, 'shared_case_dropboxes', 'title_enc', $id, (string) $boite['title_enc']),
            'owner' => [
                'userId' => $proprietaire,
                'displayName' => is_string($nom) ? $this->cipher->decrypt(null, 'users', 'display_name_enc', $proprietaire, $nom) : null,
            ],
        ];
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function boite(array $l): array
    {
        $id = (string) $l['id'];
        return [
            'id' => $id,
            'title' => $this->cipher->decrypt(null, 'shared_case_dropboxes', 'title_enc', $id, (string) $l['title_enc']),
            'token' => $this->cipher->decrypt(null, 'shared_case_dropboxes', 'token_enc', $id, (string) $l['token_enc']),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'cases' => (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_cases WHERE dropbox_id = ?', [$id]),
        ];
    }

    /**
     * La boîte d'un lien de dépôt (ou de son jeton) ; 404 si elle n'existe pas ou plus.
     *
     * @return array<string, mixed>
     */
    private function boiteDuLien(string $lien): array
    {
        $jeton = self::jetonDuLien($lien, 'depot=');
        $boite = $jeton === '' ? null : $this->db->fetchOne('SELECT * FROM shared_case_dropboxes WHERE token_hash = ?', [hash('sha256', $jeton)]);
        return $boite ?? throw ApiException::notFound('dropbox_not_found', 'Ce lien de dépôt n\'est pas valable : boîte supprimée ou lien incomplet.');
    }

    private static function jeton(): string
    {
        return rtrim(strtr(base64_encode(random_bytes(24)), '+/', '-_'), '=');
    }

    /** Jeton d'un lien complet collé (après $cle), ou le jeton lui-même. */
    private static function jetonDuLien(string $lien, string $cle): string
    {
        $jeton = trim($lien);
        $position = strrpos($jeton, $cle);
        return $position === false ? $jeton : substr($jeton, $position + strlen($cle));
    }

    /** Taille d'un contenu valable (export JSON, 4 Mo au plus). */
    private function tailleContenu(string $contenu): int
    {
        $taille = strlen($contenu);
        if ($taille === 0 || $taille > self::MAX_CONTENT_BYTES) {
            throw ApiException::validation('Le cas est vide ou trop volumineux (4 Mo au plus).', 'content');
        }
        if (!is_array(json_decode($contenu, true))) {
            throw ApiException::validation('Le cas doit être un export JSON.', 'content');
        }
        return $taille;
    }

    /**
     * Cas envoyés par le compte et cas qu'il a ouverts (reçus), les plus récents d'abord.
     *
     * @return array{sent: list<array<string, mixed>>, received: list<array<string, mixed>>}
     */
    public function listForUser(string $userId): array
    {
        $this->remettreInvitations($userId);
        $envoyes = $this->db->fetchAll('SELECT ' . $this->colonnes() . ' FROM shared_cases WHERE sender_id = ? ORDER BY created_at DESC, id LIMIT 200', [$userId]);
        $recus = $this->db->fetchAll(
            'SELECT ' . $this->colonnes('c') . ' FROM shared_case_access a JOIN shared_cases c ON c.id = a.case_id
             WHERE a.user_id = ? AND c.sender_id <> ? ORDER BY a.opened_at DESC, c.id LIMIT 200',
            [$userId, $userId]
        );
        // Un cas clos (retiré ou échu) reste dans la liste du destinataire, marqué fermé : il ne
        // disparaît pas sans explication. Son contenu ne se lit plus.
        // Dernière activité d'abord (envoi, mise à jour d'un cas vivant, commentaire).
        $parActivite = static function (array $cas): array {
            usort($cas, static fn (array $a, array $b): int => strcmp((string) $b['lastActivityAt'], (string) $a['lastActivityAt']));
            return $cas;
        };
        return [
            'sent' => $parActivite(array_map(fn (array $l): array => $this->resume($l, $userId), $envoyes)),
            'received' => $parActivite(array_map(fn (array $l): array => $this->resume($l, $userId), $recus)),
        ];
    }

    /**
     * Cas adressés à l'adresse du compte avant qu'il n'existe (ou ne soit validé) : remis au
     * compte actif, tant que l'invitation vaut et que le cas est ouvert.
     */
    private function remettreInvitations(string $userId): void
    {
        $compte = $this->db->fetchOne('SELECT email_bidx, status, email_verified_at FROM users WHERE id = ?', [$userId]);
        if ($compte === null || $compte['status'] !== 'active' || $compte['email_verified_at'] === null) {
            return;
        }
        $maintenant = Dates::toDb($this->clock->now());
        $invitations = $this->db->fetchAll(
            'SELECT i.id, i.case_id FROM shared_case_invites i JOIN shared_cases c ON c.id = i.case_id
             WHERE i.email_bidx = ? AND i.claimed_at IS NULL AND i.expires_at > ? AND c.sender_id <> ? LIMIT 100',
            [(string) $compte['email_bidx'], $maintenant, $userId]
        );
        foreach ($invitations as $i) {
            $this->db->execute(
                'INSERT INTO shared_case_access (case_id, user_id, opened_at, addressed, via_email) VALUES (?, ?, ?, 1, 1)
                 ON DUPLICATE KEY UPDATE addressed = 1',
                [(string) $i['case_id'], $userId, $maintenant]
            );
            $this->db->execute('UPDATE shared_case_invites SET claimed_at = ? WHERE id = ?', [$maintenant, (string) $i['id']]);
        }
    }

    /** Efface les invitations par adresse échues (purge planifiée). */
    public function purgeInvites(): int
    {
        return $this->db->execute('DELETE FROM shared_case_invites WHERE expires_at < ?', [Dates::toDb($this->clock->now())]);
    }

    /**
     * Ouvre un cas par le jeton de son lien et note l'accès du compte.
     *
     * @return array<string, mixed>
     */
    public function open(string $userId, string $jeton): array
    {
        // Lien complet collé : le jeton est après « cas= ».
        $jeton = self::jetonDuLien($jeton, 'cas=');
        $ligne = $jeton === '' ? null : $this->db->fetchOne('SELECT ' . $this->colonnes() . ' FROM shared_cases WHERE token_hash = ?', [hash('sha256', $jeton)]);
        if ($ligne === null || !$this->ouvert($ligne)) {
            throw ApiException::notFound('shared_case_not_found', 'Ce lien n\'est pas valable : cas retiré, expiré ou lien incomplet.');
        }
        if ((string) $ligne['sender_id'] !== $userId) {
            $this->db->execute(
                'INSERT INTO shared_case_access (case_id, user_id, opened_at) VALUES (?, ?, ?)
                 ON DUPLICATE KEY UPDATE opened_at = opened_at',
                [(string) $ligne['id'], $userId, Dates::toDb($this->clock->now())]
            );
        }
        return $this->resume($ligne, $userId);
    }

    /**
     * Le cas avec son contenu (auteur ou destinataire).
     *
     * @return array<string, mixed>
     */
    public function get(string $userId, string $id): array
    {
        $ligne = $this->accessible($userId, $id);
        $cas = $this->resume($ligne, $userId) + [
            'content' => $this->contenu((string) $ligne['id']),
        ];
        // Le cas est lu : ce qui était nouveau (cas, commentaires, mise à jour) ne l'est plus à la
        // prochaine liste. La réponse garde l'état d'avant la lecture.
        $maintenant = Dates::toDb($this->clock->now());
        if ((string) $ligne['sender_id'] === $userId) {
            $this->db->execute('UPDATE shared_cases SET sender_seen_at = ? WHERE id = ?', [$maintenant, (string) $ligne['id']]);
        } else {
            $this->db->execute('UPDATE shared_case_access SET seen_at = ? WHERE case_id = ? AND user_id = ?', [$maintenant, (string) $ligne['id'], $userId]);
        }
        return $cas;
    }

    public const ETATS = ['new', 'in_progress', 'done'];

    /**
     * Le destinataire dit où il en est du cas (à traiter, en cours, avis rendu) ; l'auteur le lit
     * dans son suivi. L'auteur n'a pas d'état à donner à son propre cas (404, comme un tiers).
     *
     * @return array<string, mixed>
     */
    public function setStatus(string $userId, string $id, string $etat): array
    {
        if (!in_array($etat, self::ETATS, true)) {
            throw ApiException::validation('État inconnu.', 'status');
        }
        $ligne = $this->accessible($userId, $id);
        if ((string) $ligne['sender_id'] === $userId) {
            throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
        }
        $avant = $this->db->fetchOne('SELECT status, advice_notified_at FROM shared_case_access WHERE case_id = ? AND user_id = ?', [(string) $ligne['id'], $userId]);
        // Un seul courriel « avis rendu » par cas et par destinataire : repasser l'état de
        // « nouveau » à « rendu » en boucle ne fait pas partir un courriel à chaque fois.
        if ($etat === 'done' && ($avant['status'] ?? null) !== 'done' && ($avant['advice_notified_at'] ?? null) === null) {
            $marque = $this->db->execute(
                'UPDATE shared_case_access SET advice_notified_at = ? WHERE case_id = ? AND user_id = ? AND advice_notified_at IS NULL',
                [Dates::toDb($this->clock->now()), (string) $ligne['id'], $userId]
            );
            if ($marque === 1) {
                $this->notifications?->adviceGiven($ligne, $userId);
            }
        }
        $this->db->execute(
            'UPDATE shared_case_access SET status = ?, status_at = ? WHERE case_id = ? AND user_id = ?',
            [$etat, Dates::toDb($this->clock->now()), (string) $ligne['id'], $userId]
        );
        return $this->resume($ligne, $userId);
    }

    /** L'auteur retire le lien : les destinataires ne lisent plus le cas. */
    public function revoke(string $userId, string $id): void
    {
        $ligne = $this->duCompte($userId, $id);
        if ($ligne['revoked_at'] === null) {
            $this->db->execute('UPDATE shared_cases SET revoked_at = ? WHERE id = ?', [Dates::toDb($this->clock->now()), (string) $ligne['id']]);
        }
    }

    /** L'auteur supprime le cas et ses commentaires ; un destinataire le retire de sa liste. */
    public function delete(string $userId, string $id): void
    {
        if (!Uuid::isValid($id)) {
            throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
        }
        $ligne = $this->db->fetchOne('SELECT id, sender_id FROM shared_cases WHERE id = ?', [$id]);
        if ($ligne !== null && (string) $ligne['sender_id'] === $userId) {
            $this->db->execute('DELETE FROM shared_cases WHERE id = ?', [$id]);
            return;
        }
        $retires = $this->db->execute('DELETE FROM shared_case_access WHERE case_id = ? AND user_id = ?', [$id, $userId]);
        if ($ligne === null || $retires === 0) {
            throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
        }
    }

    /**
     * Commentaires du cas, dans l'ordre d'écriture.
     *
     * @return list<array<string, mixed>>
     */
    public function comments(string $userId, string $id): array
    {
        $ligne = $this->accessible($userId, $id);
        $lignes = $this->db->fetchAll(
            'SELECT k.*, u.display_name_enc FROM shared_case_comments k LEFT JOIN users u ON u.id = k.author_id
             WHERE k.case_id = ? ORDER BY k.created_at, k.id',
            [(string) $ligne['id']]
        );
        return array_map(fn (array $l): array => $this->commentaire($l, $userId), $lignes);
    }

    /**
     * Ajoute un commentaire (ou une réponse : $parentId) au cas.
     *
     * @return array<string, mixed>
     */
    public function addComment(string $userId, string $id, string $ancre, ?string $ancreId, string $nature, string $texte, ?string $parentId): array
    {
        $ligne = $this->accessible($userId, $id);
        $casId = (string) $ligne['id'];
        if (!in_array($ancre, self::ANCRES, true)) {
            throw ApiException::validation('Point d\'accroche inconnu.', 'anchorType');
        }
        if (!in_array($nature, self::NATURES, true)) {
            throw ApiException::validation('Nature de commentaire inconnue.', 'kind');
        }
        $ancreId = $ancreId === null ? null : trim($ancreId);
        if ($ancre === 'case') {
            $ancreId = null;
        } elseif ($ancreId === null || $ancreId === '' || strlen($ancreId) > 191) {
            throw ApiException::validation('L\'élément commenté est obligatoire.', 'anchorId');
        }
        $texte = trim($texte);
        if ($texte === '' || mb_strlen($texte) > self::COMMENTAIRE_MAX) {
            throw ApiException::validation('Le commentaire est vide ou trop long (4000 caractères au plus).', 'body');
        }
        if ($parentId !== null) {
            $parent = Uuid::isValid($parentId)
                ? $this->db->fetchOne('SELECT anchor_type, anchor_id FROM shared_case_comments WHERE id = ? AND case_id = ?', [$parentId, $casId])
                : null;
            if ($parent === null) {
                throw ApiException::validation('Commentaire d\'origine introuvable.', 'parentId');
            }
            // Une réponse reste accrochée au même élément que le commentaire d'origine.
            $ancre = (string) $parent['anchor_type'];
            $ancreId = $parent['anchor_id'] === null ? null : (string) $parent['anchor_id'];
        }
        $nombre = (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_case_comments WHERE case_id = ?', [$casId]);
        if ($nombre >= self::MAX_COMMENTAIRES) {
            throw ApiException::conflict('too_many_comments', 'Ce cas a atteint le nombre maximal de commentaires.');
        }
        $commentaireId = Uuid::v4();
        $maintenant = Dates::toDb($this->clock->now());
        $this->db->insert('shared_case_comments', [
            'id' => $commentaireId,
            'case_id' => $casId,
            'author_id' => $userId,
            'parent_id' => $parentId,
            'anchor_type' => $ancre,
            'anchor_id' => $ancreId,
            'kind' => $nature,
            'body_enc' => $this->cipher->encrypt(null, 'shared_case_comments', 'body_enc', $commentaireId, $texte),
            'resolved' => 0,
            'created_at' => $maintenant,
            'updated_at' => $maintenant,
        ]);
        // Premier commentaire d'un destinataire : son suivi passe de « à traiter » à « en cours ».
        if ((string) $ligne['sender_id'] !== $userId) {
            $this->db->execute(
                "UPDATE shared_case_access SET status = 'in_progress', status_at = ? WHERE case_id = ? AND user_id = ? AND status = 'new'",
                [Dates::toDb($this->clock->now()), (string) $ligne['id'], $userId]
            );
        }
        $this->notifications?->newMessage($ligne, $userId);
        return $this->commentaireParId($commentaireId, $userId);
    }

    /**
     * Marque un commentaire traité ou non (tout participant du cas).
     *
     * @return array<string, mixed>
     */
    public function resolveComment(string $userId, string $id, string $commentaireId, bool $traite): array
    {
        $ligne = $this->accessible($userId, $id);
        $modifies = Uuid::isValid($commentaireId) ? $this->db->execute(
            'UPDATE shared_case_comments SET resolved = ?, updated_at = ? WHERE id = ? AND case_id = ?',
            [$traite ? 1 : 0, Dates::toDb($this->clock->now()), $commentaireId, (string) $ligne['id']]
        ) : 0;
        $commentaire = Uuid::isValid($commentaireId)
            ? $this->db->fetchOne('SELECT id FROM shared_case_comments WHERE id = ? AND case_id = ?', [$commentaireId, (string) $ligne['id']])
            : null;
        if ($commentaire === null && $modifies === 0) {
            throw ApiException::notFound('comment_not_found', 'Commentaire introuvable.');
        }
        return $this->commentaireParId($commentaireId, $userId);
    }

    /** Supprime un de ses commentaires (et ses réponses). */
    public function deleteComment(string $userId, string $id, string $commentaireId): void
    {
        $ligne = $this->accessible($userId, $id);
        $retires = Uuid::isValid($commentaireId) ? $this->db->execute(
            'DELETE FROM shared_case_comments WHERE id = ? AND case_id = ? AND author_id = ?',
            [$commentaireId, (string) $ligne['id'], $userId]
        ) : 0;
        if ($retires === 0) {
            throw ApiException::notFound('comment_not_found', 'Commentaire introuvable, ou écrit par un autre compte.');
        }
    }

    /** @return array<string, mixed> */
    private function commentaireParId(string $commentaireId, string $userId): array
    {
        $l = $this->db->fetchOne(
            'SELECT k.*, u.display_name_enc FROM shared_case_comments k LEFT JOIN users u ON u.id = k.author_id WHERE k.id = ?',
            [$commentaireId]
        ) ?? throw ApiException::notFound('comment_not_found', 'Commentaire introuvable.');
        return $this->commentaire($l, $userId);
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function commentaire(array $l, string $userId): array
    {
        $auteur = $l['author_id'] === null ? null : (string) $l['author_id'];
        return [
            'id' => (string) $l['id'],
            'parentId' => $l['parent_id'] === null ? null : (string) $l['parent_id'],
            'anchorType' => (string) $l['anchor_type'],
            'anchorId' => $l['anchor_id'] === null ? null : (string) $l['anchor_id'],
            'kind' => (string) $l['kind'],
            'body' => $this->cipher->decrypt(null, 'shared_case_comments', 'body_enc', (string) $l['id'], (string) $l['body_enc']),
            'resolved' => (int) $l['resolved'] === 1,
            'author' => $auteur === null || $l['display_name_enc'] === null ? null : [
                'userId' => $auteur,
                'displayName' => $this->cipher->decrypt(null, 'users', 'display_name_enc', $auteur, (string) $l['display_name_enc']),
            ],
            'mine' => $auteur === $userId,
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ];
    }

    /** @return array<string, mixed> */
    private function ligne(string $id): array
    {
        if (!Uuid::isValid($id)) {
            throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
        }
        return $this->db->fetchOne('SELECT ' . $this->colonnes() . ' FROM shared_cases WHERE id = ?', [$id])
            ?? throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
    }

    /** @var array<string, string> listes de colonnes de shared_cases sans le contenu, par alias */
    private array $colonnesSansContenu = [];

    /**
     * Colonnes de shared_cases SANS content_enc (jusqu'à 5 Mo par cas) : listes, commentaires et
     * changements d'état n'en ont pas besoin, et le lire pour 200 cas épuisait la mémoire. Le
     * contenu se lit par contenu(). Liste prise du schéma : une colonne ajoutée par une
     * migration y entre sans changer ce code.
     */
    private function colonnes(string $alias = ''): string
    {
        if (!isset($this->colonnesSansContenu[$alias])) {
            $noms = [];
            foreach ($this->db->fetchAll('SHOW COLUMNS FROM shared_cases') as $c) {
                $nom = (string) ($c['Field'] ?? '');
                if ($nom !== '' && $nom !== 'content_enc') {
                    $noms[] = ($alias === '' ? '' : $alias . '.') . '`' . $nom . '`';
                }
            }
            $this->colonnesSansContenu[$alias] = implode(', ', $noms);
        }
        return $this->colonnesSansContenu[$alias];
    }

    /** Contenu déchiffré d'un cas. */
    private function contenu(string $id): string
    {
        $chiffre = $this->db->fetchValue('SELECT content_enc FROM shared_cases WHERE id = ?', [$id]);
        return $this->cipher->decrypt(null, 'shared_cases', 'content_enc', $id, (string) $chiffre);
    }

    /** @var array<string, string|null> noms affichés déjà lus dans cette requête */
    private array $noms = [];

    private function nomDe(string $userId): ?string
    {
        if (!array_key_exists($userId, $this->noms)) {
            $nom = $this->db->fetchValue('SELECT display_name_enc FROM users WHERE id = ?', [$userId]);
            $this->noms[$userId] = is_string($nom) ? $this->cipher->decrypt(null, 'users', 'display_name_enc', $userId, $nom) : null;
        }
        return $this->noms[$userId];
    }

    /** @return array<string, mixed> */
    private function duCompte(string $userId, string $id): array
    {
        $ligne = $this->ligne($id);
        if ((string) $ligne['sender_id'] !== $userId) {
            throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
        }
        return $ligne;
    }

    /**
     * Le cas si le compte peut le lire : son auteur, ou un destinataire tant que le lien vaut.
     * Même réponse (404) qu'un cas inexistant : rien n'est révélé à un tiers.
     *
     * @return array<string, mixed>
     */
    private function accessible(string $userId, string $id): array
    {
        $ligne = $this->ligne($id);
        if ((string) $ligne['sender_id'] === $userId) {
            return $ligne;
        }
        $acces = $this->db->fetchOne('SELECT 1 FROM shared_case_access WHERE case_id = ? AND user_id = ?', [(string) $ligne['id'], $userId]);
        if ($acces === null || !$this->ouvert($ligne)) {
            throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
        }
        return $ligne;
    }

    /**
     * Cas d'origine d'un retour de référé, nommé si le compte peut encore le lire.
     *
     * @param array<string, mixed> $l
     * @return array{id: string, title: string}|null
     */
    private function origine(array $l, string $userId): ?array
    {
        if (!isset($l['reply_to_id'])) {
            return null;
        }
        try {
            $o = $this->accessible($userId, (string) $l['reply_to_id']);
        } catch (ApiException) {
            return null;
        }
        return ['id' => (string) $o['id'], 'title' => $this->cipher->decrypt(null, 'shared_cases', 'title_enc', (string) $o['id'], (string) $o['title_enc'])];
    }

    private function titreBoite(string $id): ?string
    {
        $titre = $this->db->fetchValue('SELECT title_enc FROM shared_case_dropboxes WHERE id = ?', [$id]);
        return is_string($titre) ? $this->cipher->decrypt(null, 'shared_case_dropboxes', 'title_enc', $id, $titre) : null;
    }

    /** @param array<string, mixed> $l */
    private function ouvert(array $l): bool
    {
        if ($l['revoked_at'] !== null) {
            return false;
        }
        return $l['expires_at'] === null || (string) $l['expires_at'] > Dates::toDb($this->clock->now());
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function resume(array $l, string $userId): array
    {
        $id = (string) $l['id'];
        $auteur = (string) $l['sender_id'];
        // Commentaires : total et fils ouverts en une requête
        $compteurs = $this->db->fetchOne(
            'SELECT COUNT(*) AS n, COALESCE(SUM(resolved = 0 AND parent_id IS NULL), 0) AS ouverts FROM shared_case_comments WHERE case_id = ?',
            [$id]
        ) ?? ['n' => 0, 'ouverts' => 0];
        // Le suivi complète et précise le résumé (animalId pour un co-auteur)
        return array_replace([
            'id' => $id,
            'title' => $this->cipher->decrypt(null, 'shared_cases', 'title_enc', $id, (string) $l['title_enc']),
            'message' => $this->cipher->decryptNullable(null, 'shared_cases', 'message_enc', $id, $l['message_enc'] === null ? null : (string) $l['message_enc']),
            'sender' => [
                'userId' => $auteur,
                'displayName' => $this->nomDe($auteur),
            ],
            'mine' => $auteur === $userId,
            'anonymized' => (int) $l['anonymized'] === 1,
            // Lecture seule : le destinataire ne le duplique pas dans sa base
            'readOnly' => (int) ($l['read_only'] ?? 0) === 1,
            // Retour de référé : le cas d'origine, s'il se lit encore
            'replyTo' => $this->origine($l, $userId),
            'live' => (int) $l['live'] === 1,
            // Délai souhaité par l'auteur (routine, soon, urgent) ; null : non précisé
            'urgency' => isset($l['urgency']) ? (string) $l['urgency'] : null,
            // Animal d'origine : l'application de l'auteur y retrouve ses cas à tenir à jour.
            'animalId' => $auteur === $userId && $l['source_animal_id'] !== null ? (string) $l['source_animal_id'] : null,
            'dropbox' => $l['dropbox_id'] === null ? null : $this->titreBoite((string) $l['dropbox_id']),
            'updatedAt' => Dates::dbToIso($l['content_updated_at'] === null ? null : (string) $l['content_updated_at']),
            'bytes' => (int) $l['content_bytes'],
            'open' => $this->ouvert($l),
            'revoked' => $l['revoked_at'] !== null,
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'expiresAt' => Dates::dbToIso($l['expires_at'] === null ? null : (string) $l['expires_at']),
            'comments' => (int) $compteurs['n'],
            'openComments' => (int) $compteurs['ouverts'],
            'readers' => $auteur === $userId
                // Comptes qui ont réellement lu le cas (un cas adressé non ouvert ne compte pas)
                ? (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_case_access WHERE case_id = ? AND seen_at IS NOT NULL', [$id])
                : null,
            // Destinataire : combien d'autres comptes lisent ce cas (et ses commentaires) ; un nombre, sans nom
            'otherRecipients' => $auteur === $userId
                ? null
                // Un accès créé pour une adresse saisie ne compte qu'une fois le cas ouvert : sinon ce
                // nombre dirait à l'auteur (par un second compte) si l'adresse avait un compte
                : (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_case_access WHERE case_id = ? AND user_id <> ? AND (via_email = 0 OR seen_at IS NOT NULL)', [$id, $userId]),
        ], $this->suivi($l, $userId));
    }

    /**
     * Suivi du cas pour le compte : ce qui est nouveau depuis sa dernière lecture, et, pour
     * l'auteur, où en est chaque destinataire.
     *
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function suivi(array $l, string $userId): array
    {
        $id = (string) $l['id'];
        $auteur = (string) $l['sender_id'] === $userId;
        $acces = $auteur ? null : $this->db->fetchOne('SELECT seen_at, status, addressed, via_email, coauthor FROM shared_case_access WHERE case_id = ? AND user_id = ?', [$id, $userId]);
        // Dernière lecture : l'auteur a vu son cas en l'envoyant ; un destinataire, peut-être jamais.
        $vu = $auteur ? (string) ($l['sender_seen_at'] ?? $l['created_at']) : ($acces['seen_at'] ?? null);
        // Nouveaux commentaires des autres et dernière activité, en une requête
        $com = $this->db->fetchOne(
            'SELECT COALESCE(SUM((author_id IS NULL OR author_id <> ?)' . ($vu === null ? '' : ' AND created_at > ?') . '), 0) AS nouveaux, MAX(created_at) AS dernier'
            . ' FROM shared_case_comments WHERE case_id = ?',
            $vu === null ? [$userId, $id] : [$userId, (string) $vu, $id]
        ) ?? ['nouveaux' => 0, 'dernier' => null];
        $nouveaux = (int) $com['nouveaux'];
        $dernier = $com['dernier'];
        $activite = max((string) $l['created_at'], (string) ($l['content_updated_at'] ?? ''), is_string($dernier) ? $dernier : '');
        $suivi = [
            'unread' => !$auteur && $vu === null,
            'newComments' => $nouveaux,
            'contentChanged' => !$auteur && $vu !== null && $l['content_updated_at'] !== null && (string) $l['content_updated_at'] > (string) $vu,
            'lastActivityAt' => Dates::dbToIso($activite),
            'status' => $auteur ? null : (string) ($acces['status'] ?? 'new'),
            // Adressé au compte par son auteur (annuaire), sans lien
            'addressed' => !$auteur && (int) ($acces['addressed'] ?? 0) === 1,
            // Adressé à l'adresse électronique du compte (et non choisi dans l'annuaire)
            'viaEmail' => !$auteur && (int) ($acces['via_email'] ?? 0) === 1,
            // Co-auteur de la fiche (collègue de l'auteur) : accès gardé, pas d'avis à rendre
            'coauthor' => !$auteur && (int) ($acces['coauthor'] ?? 0) === 1,
        ];
        if ($suivi['coauthor'] && $l['source_animal_id'] !== null) {
            // Le co-auteur retrouve la fiche d'origine dans l'espace commun
            $suivi['animalId'] = (string) $l['source_animal_id'];
        }
        if ($auteur) {
            $suivi['recipients'] = array_map(function (array $a): array {
                $compte = (string) $a['user_id'];
                return [
                    'userId' => $compte,
                    'displayName' => $this->nomDe($compte),
                    'addressed' => (int) ($a['addressed'] ?? 0) === 1,
                    'coauthor' => (int) ($a['coauthor'] ?? 0) === 1,
                    'receivedAt' => Dates::dbToIso((string) $a['opened_at']),
                    'seenAt' => Dates::dbToIso($a['seen_at'] === null ? null : (string) $a['seen_at']),
                    'status' => (string) $a['status'],
                    'statusAt' => Dates::dbToIso($a['status_at'] === null ? null : (string) $a['status_at']),
                ];
            }, $this->db->fetchAll('SELECT * FROM shared_case_access WHERE case_id = ? AND (via_email = 0 OR seen_at IS NOT NULL) ORDER BY opened_at, user_id LIMIT 50', [$id]));
            // Adresses saisies : même présentation qu'il y ait eu un compte ou non
            $invitations = array_map(fn (array $i): array => [
                'email' => $this->cipher->decrypt(null, 'shared_case_invites', 'email_enc', (string) $i['id'], (string) $i['email_enc']),
                'sentAt' => Dates::dbToIso((string) $i['created_at']),
                'expiresAt' => Dates::dbToIso((string) $i['expires_at']),
            ], $this->db->fetchAll('SELECT id, email_enc, created_at, expires_at FROM shared_case_invites WHERE case_id = ? ORDER BY created_at, id LIMIT 20', [$id]));
            // Adresses envoyées ensemble : par ordre alphabétique (stable d'une base à l'autre)
            usort($invitations, static fn (array $a, array $b): int => strcmp((string) $a['sentAt'], (string) $b['sentAt']) ?: strcmp(mb_strtolower($a['email']), mb_strtolower($b['email'])));
            $suivi['invitations'] = $invitations;
        }
        return $suivi;
    }
}
