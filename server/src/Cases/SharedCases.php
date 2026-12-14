<?php

declare(strict_types=1);

namespace VetNutri\Cases;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Cas envoyés pour avis ou correction : copie figée d'une fiche (export JSON), ouverte par un
 * lien avec un compte actif, et commentaires de correction accrochés à ses éléments.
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
    public const MAX_COMMENTAIRES = 500;
    public const ANCRES = ['case', 'consultation', 'ration', 'ration_line', 'nutrient'];
    public const NATURES = ['remark', 'error', 'to_fix', 'ok'];
    private const TITRE_MAX = 200;
    private const MESSAGE_MAX = 2000;
    private const COMMENTAIRE_MAX = 4000;
    private const DUREE_MAX_JOURS = 365;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Envoie un cas. Le jeton du lien n'est renvoyé qu'ici (seule son empreinte est gardée).
     *
     * @return array{case: array<string, mixed>, token: string}
     */
    public function create(string $userId, string $titre, ?string $message, string $contenu, bool $anonymise, ?int $joursValidite): array
    {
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
        $taille = strlen($contenu);
        if ($taille === 0 || $taille > self::MAX_CONTENT_BYTES) {
            throw ApiException::validation('Le cas est vide ou trop volumineux (4 Mo au plus).', 'content');
        }
        if (!is_array(json_decode($contenu, true))) {
            throw ApiException::validation('Le cas doit être un export JSON.', 'content');
        }
        if ($joursValidite !== null && ($joursValidite < 1 || $joursValidite > self::DUREE_MAX_JOURS)) {
            throw ApiException::validation('Durée de validité invalide (1 à 365 jours).', 'expiresInDays');
        }

        return $this->db->transaction(function () use ($userId, $titre, $message, $contenu, $taille, $anonymise, $joursValidite): array {
            $compte = $this->db->fetchOne('SELECT status FROM users WHERE id = ? FOR UPDATE', [$userId]);
            if ($compte === null || $compte['status'] !== 'active') {
                throw ApiException::forbidden('account_not_validated', 'Compte non validé.');
            }
            $nombre = (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_cases WHERE sender_id = ?', [$userId]);
            if ($nombre >= self::MAX_PAR_COMPTE) {
                throw ApiException::conflict('too_many_shared_cases', 'Trop de cas envoyés : supprimez-en d\'anciens.');
            }
            $id = Uuid::v4();
            $jeton = rtrim(strtr(base64_encode(random_bytes(24)), '+/', '-_'), '=');
            $maintenant = $this->clock->now();
            $this->db->insert('shared_cases', [
                'id' => $id,
                'token_hash' => hash('sha256', $jeton),
                'sender_id' => $userId,
                'title_enc' => $this->cipher->encrypt(null, 'shared_cases', 'title_enc', $id, $titre),
                'message_enc' => $this->cipher->encryptNullable(null, 'shared_cases', 'message_enc', $id, $message),
                'content_enc' => $this->cipher->encrypt(null, 'shared_cases', 'content_enc', $id, $contenu),
                'content_bytes' => $taille,
                'anonymized' => $anonymise ? 1 : 0,
                'created_at' => Dates::toDb($maintenant),
                'expires_at' => $joursValidite === null ? null : Dates::toDb($maintenant->modify('+' . $joursValidite . ' days')),
            ]);
            return ['case' => $this->resume($this->ligne($id), $userId), 'token' => $jeton];
        });
    }

    /**
     * Cas envoyés par le compte et cas qu'il a ouverts (reçus), les plus récents d'abord.
     *
     * @return array{sent: list<array<string, mixed>>, received: list<array<string, mixed>>}
     */
    public function listForUser(string $userId): array
    {
        $envoyes = $this->db->fetchAll('SELECT * FROM shared_cases WHERE sender_id = ? ORDER BY created_at DESC, id LIMIT 200', [$userId]);
        $recus = $this->db->fetchAll(
            'SELECT c.* FROM shared_case_access a JOIN shared_cases c ON c.id = a.case_id
             WHERE a.user_id = ? AND c.sender_id <> ? ORDER BY a.opened_at DESC, c.id LIMIT 200',
            [$userId, $userId]
        );
        $recus = array_values(array_filter($recus, fn (array $l): bool => $this->ouvert($l)));
        return [
            'sent' => array_map(fn (array $l): array => $this->resume($l, $userId), $envoyes),
            'received' => array_map(fn (array $l): array => $this->resume($l, $userId), $recus),
        ];
    }

    /**
     * Ouvre un cas par le jeton de son lien et note l'accès du compte.
     *
     * @return array<string, mixed>
     */
    public function open(string $userId, string $jeton): array
    {
        $jeton = trim($jeton);
        // Lien complet collé : le jeton est après « cas= ».
        $position = strrpos($jeton, 'cas=');
        if ($position !== false) {
            $jeton = substr($jeton, $position + 4);
        }
        $ligne = $jeton === '' ? null : $this->db->fetchOne('SELECT * FROM shared_cases WHERE token_hash = ?', [hash('sha256', $jeton)]);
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
     * Le cas avec son contenu figé (auteur ou destinataire).
     *
     * @return array<string, mixed>
     */
    public function get(string $userId, string $id): array
    {
        $ligne = $this->accessible($userId, $id);
        return $this->resume($ligne, $userId) + [
            'content' => $this->cipher->decrypt(null, 'shared_cases', 'content_enc', (string) $ligne['id'], (string) $ligne['content_enc']),
        ];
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
        return $this->db->fetchOne('SELECT * FROM shared_cases WHERE id = ?', [$id])
            ?? throw ApiException::notFound('shared_case_not_found', 'Cas introuvable.');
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
        $nom = $this->db->fetchValue('SELECT display_name_enc FROM users WHERE id = ?', [$auteur]);
        return [
            'id' => $id,
            'title' => $this->cipher->decrypt(null, 'shared_cases', 'title_enc', $id, (string) $l['title_enc']),
            'message' => $this->cipher->decryptNullable(null, 'shared_cases', 'message_enc', $id, $l['message_enc'] === null ? null : (string) $l['message_enc']),
            'sender' => [
                'userId' => $auteur,
                'displayName' => is_string($nom) ? $this->cipher->decrypt(null, 'users', 'display_name_enc', $auteur, $nom) : null,
            ],
            'mine' => $auteur === $userId,
            'anonymized' => (int) $l['anonymized'] === 1,
            'bytes' => (int) $l['content_bytes'],
            'open' => $this->ouvert($l),
            'revoked' => $l['revoked_at'] !== null,
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'expiresAt' => Dates::dbToIso($l['expires_at'] === null ? null : (string) $l['expires_at']),
            'comments' => (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_case_comments WHERE case_id = ?', [$id]),
            'openComments' => (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_case_comments WHERE case_id = ? AND resolved = 0 AND parent_id IS NULL', [$id]),
            'readers' => $auteur === $userId
                ? (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_case_access WHERE case_id = ?', [$id])
                : null,
        ];
    }
}
