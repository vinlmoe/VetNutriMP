<?php

declare(strict_types=1);

namespace VetNutri\Cases;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Annuaire des référents (vétérinaires) et des enseignants, pour adresser un cas sans échanger
 * de lien. Inscription volontaire seulement : un compte vétérinaire ou enseignant s'y inscrit
 * lui-même, choisit ce qu'il montre, et s'en retire quand il veut (sa ligne est effacée). Aucun
 * compte n'y figure d'office ; un compte désactivé ou supprimé n'y apparaît plus.
 *
 * Ce qui est montré : nom du compte, type (vétérinaire ou enseignant), domaines (liste fermée),
 * structure, localité, présentation, et s'il accepte des cas. Jamais l'adresse de connexion ni le
 * numéro d'ordre. Consultable par tout compte actif.
 */
final class Directory
{
    /** Domaines proposés (codes, libellés dans l'application). */
    public const DOMAINES = [
        'nutrition', 'medecine_interne', 'nephrologie', 'gastroenterologie', 'endocrinologie',
        'dermatologie', 'cardiologie', 'oncologie', 'comportement', 'reproduction',
        'nac', 'equine', 'rente', 'faune',
    ];
    public const TYPES = ['veterinaire', 'enseignant'];
    private const DOMAINES_MAX = 6;
    private const STRUCTURE_MAX = 200;
    private const LOCALITE_MAX = 100;
    private const PRESENTATION_MAX = 1000;
    /** Réponses d'une recherche, au plus. */
    public const RESULTATS_MAX = 100;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Inscription du compte (null s'il n'est pas inscrit) et ce qu'il peut faire.
     *
     * @return array{entry: ?array<string, mixed>, allowed: bool, kind: ?string, school: ?string}
     */
    public function mine(string $userId): array
    {
        $compte = $this->compte($userId);
        $ligne = $this->db->fetchOne(
            'SELECT d.*, u.display_name_enc FROM directory_entries d JOIN users u ON u.id = d.user_id WHERE d.user_id = ?',
            [$userId]
        );
        $type = self::typeDuCompte((string) $compte['profession']);
        return [
            'entry' => $ligne === null ? null : $this->fiche($ligne, $userId),
            'allowed' => $type !== null,
            'kind' => $type,
            // École déclarée d'un enseignant : proposée comme structure
            'school' => $type === 'enseignant' ? $this->cipher->decryptNullable(null, 'users', 'school_enc', $userId, $compte['school_enc'] === null ? null : (string) $compte['school_enc']) : null,
        ];
    }

    /**
     * Inscrit le compte ou modifie son inscription. Le type suit le type du compte
     * (vétérinaire ou enseignant) ; un autre type de compte ne s'inscrit pas.
     *
     * @param list<mixed> $domaines
     * @return array<string, mixed>
     */
    public function save(string $userId, array $domaines, ?string $structure, ?string $localite, ?string $presentation, bool $accepteCas): array
    {
        $compte = $this->compte($userId);
        $type = self::typeDuCompte((string) $compte['profession']);
        if ($type === null) {
            throw ApiException::forbidden('directory_not_allowed', 'L\'annuaire est réservé aux comptes vétérinaires et enseignants.');
        }
        $codes = [];
        foreach ($domaines as $d) {
            if (!is_string($d) || !in_array($d, self::DOMAINES, true)) {
                throw ApiException::validation('Domaine inconnu.', 'specialties');
            }
            $codes[$d] = true;
        }
        if (count($codes) > self::DOMAINES_MAX) {
            throw ApiException::validation('Six domaines au plus.', 'specialties');
        }
        $structure = self::texte($structure, self::STRUCTURE_MAX, 'structure');
        $localite = self::texte($localite, self::LOCALITE_MAX, 'city');
        $presentation = self::texte($presentation, self::PRESENTATION_MAX, 'presentation');
        $maintenant = Dates::toDb($this->clock->now());
        $valeurs = [
            $type,
            implode(',', array_keys($codes)),
            $this->cipher->encryptNullable(null, 'directory_entries', 'structure_enc', $userId, $structure),
            $this->cipher->encryptNullable(null, 'directory_entries', 'city_enc', $userId, $localite),
            $this->cipher->encryptNullable(null, 'directory_entries', 'presentation_enc', $userId, $presentation),
            $accepteCas ? 1 : 0,
        ];
        $this->db->execute(
            'INSERT INTO directory_entries (user_id, kind, specialties, structure_enc, city_enc, presentation_enc, accepts_cases, created_at, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
             ON DUPLICATE KEY UPDATE kind = VALUES(kind), specialties = VALUES(specialties), structure_enc = VALUES(structure_enc),
                city_enc = VALUES(city_enc), presentation_enc = VALUES(presentation_enc), accepts_cases = VALUES(accepts_cases),
                updated_at = VALUES(updated_at)',
            array_merge([$userId], $valeurs, [$maintenant, $maintenant])
        );
        return $this->mine($userId)['entry'] ?? throw new \LogicException('Inscription introuvable après écriture.');
    }

    /** Retire le compte de l'annuaire (sans effet s'il n'y était pas). */
    public function remove(string $userId): void
    {
        $this->db->execute('DELETE FROM directory_entries WHERE user_id = ?', [$userId]);
    }

    /**
     * Recherche dans l'annuaire : chaque mot de [$requete] doit figurer dans le nom, la structure,
     * la localité, la présentation ou un domaine (casse et accents ignorés). Comptes actifs
     * seulement, par nom.
     *
     * @return list<array<string, mixed>>
     */
    public function search(string $userId, ?string $requete, ?string $type, ?string $domaine): array
    {
        $this->compte($userId);
        if ($type !== null && !in_array($type, self::TYPES, true)) {
            throw ApiException::validation('Type inconnu.', 'kind');
        }
        if ($domaine !== null && !in_array($domaine, self::DOMAINES, true)) {
            throw ApiException::validation('Domaine inconnu.', 'specialty');
        }
        $mots = array_values(array_filter(explode(' ', self::normaliser(mb_substr($requete ?? '', 0, 200))), static fn (string $m): bool => $m !== ''));
        $lignes = $this->db->fetchAll(
            "SELECT d.*, u.display_name_enc FROM directory_entries d JOIN users u ON u.id = d.user_id
             WHERE u.status = 'active'" . ($type === null ? '' : ' AND d.kind = ?') . ' LIMIT 5000',
            $type === null ? [] : [$type]
        );
        $resultats = [];
        foreach ($lignes as $ligne) {
            if ($domaine !== null && !in_array($domaine, self::codes((string) $ligne['specialties']), true)) {
                continue;
            }
            $fiche = $this->fiche($ligne, $userId);
            if ($mots !== []) {
                $texte = self::normaliser(implode(' ', array_merge(
                    [(string) $fiche['displayName'], (string) $fiche['structure'], (string) $fiche['city'], (string) $fiche['presentation']],
                    $fiche['specialties']
                )));
                foreach ($mots as $mot) {
                    if (!str_contains($texte, $mot)) {
                        continue 2;
                    }
                }
            }
            $resultats[] = $fiche;
        }
        usort($resultats, static fn (array $a, array $b): int => strcmp(self::normaliser((string) $a['displayName']), self::normaliser((string) $b['displayName'])));
        return array_slice($resultats, 0, self::RESULTATS_MAX);
    }

    /** Vrai si [$userId] figure dans l'annuaire, actif, et accepte des cas. */
    public function acceptsCases(string $userId): bool
    {
        return $this->db->fetchValue(
            "SELECT 1 FROM directory_entries d JOIN users u ON u.id = d.user_id
             WHERE d.user_id = ? AND d.accepts_cases = 1 AND u.status = 'active'",
            [$userId]
        ) !== null;
    }

    /**
     * Inscription du compte pour l'export de ses données.
     *
     * @return array<string, mixed>|null
     */
    public function export(string $userId): ?array
    {
        $ligne = $this->db->fetchOne(
            'SELECT d.*, u.display_name_enc FROM directory_entries d JOIN users u ON u.id = d.user_id WHERE d.user_id = ?',
            [$userId]
        );
        return $ligne === null ? null : $this->fiche($ligne, $userId);
    }

    /** Type d'annuaire d'un type de compte (null : ne s'inscrit pas). */
    public static function typeDuCompte(string $profession): ?string
    {
        return in_array($profession, self::TYPES, true) ? $profession : null;
    }

    /** @return array<string, mixed> */
    private function compte(string $userId): array
    {
        $compte = $this->db->fetchOne('SELECT status, profession, school_enc FROM users WHERE id = ?', [$userId]);
        if ($compte === null || $compte['status'] !== 'active') {
            throw ApiException::forbidden('account_not_validated', 'Compte non validé.');
        }
        return $compte;
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function fiche(array $l, string $userId): array
    {
        $id = (string) $l['user_id'];
        $lire = fn (string $colonne): ?string => $this->cipher->decryptNullable(null, 'directory_entries', $colonne, $id, $l[$colonne] === null ? null : (string) $l[$colonne]);
        return [
            'userId' => $id,
            'displayName' => $this->cipher->decrypt(null, 'users', 'display_name_enc', $id, (string) $l['display_name_enc']),
            'kind' => (string) $l['kind'],
            'specialties' => self::codes((string) $l['specialties']),
            'structure' => $lire('structure_enc'),
            'city' => $lire('city_enc'),
            'presentation' => $lire('presentation_enc'),
            'acceptsCases' => (int) $l['accepts_cases'] === 1,
            'mine' => $id === $userId,
            'updatedAt' => Dates::dbToIso((string) $l['updated_at']),
        ];
    }

    /** @return list<string> */
    private static function codes(string $liste): array
    {
        return array_values(array_filter(explode(',', $liste), static fn (string $c): bool => in_array($c, self::DOMAINES, true)));
    }

    private static function texte(?string $valeur, int $max, string $champ): ?string
    {
        $valeur = $valeur === null ? null : trim($valeur);
        if ($valeur === null || $valeur === '') {
            return null;
        }
        if (mb_strlen($valeur) > $max) {
            throw ApiException::validation('Texte trop long (' . $max . ' caractères au plus).', $champ);
        }
        return $valeur;
    }

    /** Minuscules sans accents ni ligatures, espaces simples (comme Utils/Recherche de l'application). */
    public static function normaliser(string $texte): string
    {
        $texte = mb_strtolower($texte);
        $texte = strtr($texte, ['œ' => 'oe', 'æ' => 'ae', 'ß' => 'ss']);
        if (class_exists(\Normalizer::class)) {
            $decompose = \Normalizer::normalize($texte, \Normalizer::FORM_D);
            if (is_string($decompose)) {
                $texte = (string) preg_replace('/\p{Mn}+/u', '', $decompose);
            }
        } else {
            $texte = strtr($texte, ['à' => 'a', 'â' => 'a', 'ä' => 'a', 'é' => 'e', 'è' => 'e', 'ê' => 'e', 'ë' => 'e', 'î' => 'i', 'ï' => 'i', 'ô' => 'o', 'ö' => 'o', 'ù' => 'u', 'û' => 'u', 'ü' => 'u', 'ç' => 'c', 'ÿ' => 'y']);
        }
        return trim((string) preg_replace('/[^\p{L}\p{N}]+/u', ' ', $texte));
    }
}
