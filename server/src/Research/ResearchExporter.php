<?php

declare(strict_types=1);

namespace VetNutri\Research;

use VetNutri\Admin\AdminLog;
use VetNutri\Auth\TwoFactor;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;
use VetNutri\User\User;
use VetNutri\User\UserRepository;
use VetNutri\Workspace\WorkspaceType;

/**
 * Extraction d'un jeu de données anonymisé et journal des transmissions
 * (docs/RECHERCHE_DONNEES_ANONYMISEES.tex). Lancée par bin/research-export.php
 * ou, si research.web_export le permet, par l'administration du site
 * (Routes/research.php) : dans les deux cas un code de double authentification
 * frais est exigé à chaque action, et aucune route GET ne sert un jeu de données.
 *
 * Seul un administrateur actif, avec la double authentification activée, qui
 * donne un code valide ({@see authenticate()}), peut extraire ou transmettre.
 * Seules les colonnes en clair utiles sont lues : aucune colonne chiffrée
 * (noms, propriétaire, comptes rendus, observations, prescriptions,
 * descriptions…) n'est sélectionnée, donc rien n'est déchiffré ; seul le
 * destinataire d'une transmission est chiffré (clé système).
 */
final class ResearchExporter
{
    public const FORMAT = 'vetnutri-research-dataset';
    public const FORMAT_VERSION = 3;

    /** Motifs d'exclusion du rapport, dans l'ordre où ils sont appliqués. */
    public const MOTIFS = [
        'espace_ecole', 'espace_sans_accord', 'supprime', 'opposition', 'troupeau', 'copie_examen',
        'hors_criteres', 'sans_consultation_datee', 'k_anonymat',
    ];

    private static ?string $jeton = null;

    public function __construct(
        private readonly Database $db,
        private readonly UserRepository $users,
        private readonly TwoFactor $twoFactor,
        private readonly ResearchConsents $consents,
        private readonly ResearchOptOuts $optOuts,
        private readonly FieldCipher $cipher,
        private readonly AdminLog $adminLog,
        private readonly Clock $clock,
        private readonly string $dossierExports,
        private readonly string $dossierPublic,
    ) {
    }

    /** @internal jeton de {@see AuthenticatedAdmin}, propre au processus */
    public static function jetonInterne(): string
    {
        return self::$jeton ??= bin2hex(random_bytes(16));
    }

    /**
     * Vérifie le compte (identifiant ou adresse) et son code de double
     * authentification (TOTP ou code de secours) : compte actif, administrateur,
     * double authentification activée.
     */
    public function authenticate(string $compte, string $code): AuthenticatedAdmin
    {
        $compte = trim($compte);
        $user = Uuid::isValid($compte) ? $this->users->findById($compte) : ($compte === '' ? null : $this->users->findByEmail($compte));
        if ($user === null || !$user->isActive() || !$user->isAdmin()) {
            throw new ResearchException('admin_required', 'Réservé à un compte administrateur actif.');
        }
        if (!$user->totpEnabled || !$this->twoFactor->isEnabled($user->id)) {
            throw new ResearchException('totp_required', 'La double authentification doit être activée sur ce compte administrateur.');
        }
        if (trim($code) === '' || !$this->twoFactor->verify($user->id, $code)) {
            $this->adminLog->record($user->id, 'research_auth_failed', 'user', $user->id);
            throw new ResearchException('totp_invalid', 'Code de double authentification invalide.');
        }
        return new AuthenticatedAdmin($user, self::jetonInterne());
    }

    /**
     * Critères obligatoires : espèces (au moins une) ; facultatifs : années de
     * consultation (yearFrom, yearTo), nombre minimal de consultations.
     *
     * @param array<string, mixed> $criteres
     * @return array{species: list<string>, yearFrom: int|null, yearTo: int|null, minConsultations: int}
     */
    public static function validerCriteres(array $criteres): array
    {
        $especes = [];
        foreach ((array) ($criteres['species'] ?? []) as $e) {
            $canonique = Anonymizer::espece(is_scalar($e) ? (string) $e : null);
            if ($canonique === 'AUTRE' && strtoupper(trim((string) $e)) !== 'AUTRE') {
                throw new ResearchException('invalid_criteria', 'Espèce inconnue : ' . (is_scalar($e) ? (string) $e : '?'));
            }
            $especes[$canonique] = true;
        }
        if ($especes === []) {
            throw new ResearchException('invalid_criteria', 'Critère obligatoire : au moins une espèce (--species DOG,CAT…).');
        }
        $annee = static function (mixed $v, string $nom): ?int {
            if ($v === null || $v === '') {
                return null;
            }
            if (!is_numeric($v) || (int) $v < 1980 || (int) $v > 2200) {
                throw new ResearchException('invalid_criteria', "$nom : année invalide.");
            }
            return (int) $v;
        };
        $de = $annee($criteres['yearFrom'] ?? null, 'yearFrom');
        $a = $annee($criteres['yearTo'] ?? null, 'yearTo');
        if ($de !== null && $a !== null && $de > $a) {
            throw new ResearchException('invalid_criteria', 'yearFrom doit précéder yearTo.');
        }
        $min = $criteres['minConsultations'] ?? 1;
        if (!is_numeric($min) || (int) $min < 1 || (int) $min > 1000) {
            throw new ResearchException('invalid_criteria', 'minConsultations : entier de 1 à 1000.');
        }
        $liste = array_keys($especes);
        sort($liste);
        return ['species' => $liste, 'yearFrom' => $de, 'yearTo' => $a, 'minConsultations' => (int) $min];
    }

    /** Finalité obligatoire : au moins 20 caractères, au plus 2000. */
    public static function validerFinalite(string $finalite): string
    {
        $finalite = trim($finalite);
        if (mb_strlen($finalite) < 20 || mb_strlen($finalite) > 2000 || !mb_check_encoding($finalite, 'UTF-8')) {
            throw new ResearchException('invalid_purpose', 'Finalité obligatoire : de 20 à 2000 caractères décrivant l\'étude.');
        }
        return $finalite;
    }

    /** Dossier des jeux de données, refusé s'il est dans la racine web (public/). */
    public function dossier(): string
    {
        $dossier = rtrim($this->dossierExports, '/');
        if (!is_dir($dossier) && !@mkdir($dossier, 0700, true) && !is_dir($dossier)) {
            throw new ResearchException('export_dir', 'Dossier des extractions impossible à créer : ' . $dossier);
        }
        $reel = (string) realpath($dossier);
        $public = realpath($this->dossierPublic);
        if ($reel === '' || ($public !== false && ($reel === $public || str_starts_with($reel . '/', rtrim($public, '/') . '/')))) {
            throw new ResearchException('export_dir', 'Le dossier des extractions doit être hors de la racine web (public/).');
        }
        return $reel;
    }

    /**
     * Extrait un jeu de données anonymisé : fichier JSON et rapport dans le
     * dossier des extractions, journal research_exports et admin_log.
     *
     * @param array<string, mixed> $criteres
     * @return array{exportId: string, file: string, reportFile: string, sha256: string, report: array<string, mixed>}
     */
    public function export(AuthenticatedAdmin $admin, string $finalite, array $criteres, int $k = Anonymizer::K_MIN): array
    {
        $this->reverifier($admin);
        $finalite = self::validerFinalite($finalite);
        $criteres = self::validerCriteres($criteres);
        if ($k < Anonymizer::K_MIN || $k > 1000) {
            throw new ResearchException('invalid_k', 'k doit valoir de ' . Anonymizer::K_MIN . ' à 1000.');
        }
        $dossier = $this->dossier();

        $exclus = array_fill_keys(self::MOTIFS, 0);
        $accord = $this->consents->consentingWorkspaces();
        foreach ($this->db->fetchAll(
            'SELECT a.workspace_id, w.type, COUNT(*) AS n FROM `ANIMALS` a JOIN workspaces w ON w.id = a.workspace_id
             WHERE a.deleted = 0 GROUP BY a.workspace_id, w.type'
        ) as $l) {
            if ($l['type'] === WorkspaceType::ECOLE) {
                $exclus['espace_ecole'] += (int) $l['n'];
            } elseif (!in_array($l['workspace_id'], $accord, true)) {
                $exclus['espace_sans_accord'] += (int) $l['n'];
            }
        }

        $oppositions = $this->optOuts->setFor($accord);
        $dossiers = [];
        foreach ($accord as $espace) {
            foreach ($this->dossiersDeLEspace($espace, $criteres, $oppositions, $exclus) as $d) {
                $dossiers[] = $d;
            }
        }

        $anonymisation = (new Anonymizer($k))->anonymize($dossiers);
        unset($dossiers);
        foreach ($anonymisation['excluded'] as $motif => $n) {
            $exclus[$motif] += $n;
        }

        $id = Uuid::v4();
        $maintenant = $this->clock->now();
        $animaux = count($anonymisation['animals']);
        $rapport = [
            'exportId' => $id,
            'createdAt' => Dates::toIso($maintenant),
            'policyVersion' => ResearchConsents::POLICY_VERSION,
            'purpose' => $finalite,
            'criteria' => $criteres,
            'k' => $k,
            'workspacesWithConsent' => count($accord),
            'animals' => $animaux,
            'consultations' => array_sum(array_map(static fn (array $a): int => count($a['consultations']), $anonymisation['animals'])),
            'generalizedBreeds' => $anonymisation['generalizedBreeds'],
            'generalizedYears' => $anonymisation['generalizedYears'],
            'generalizedNeutered' => $anonymisation['generalizedNeutered'],
            'excluded' => $exclus,
            'excludedTotal' => array_sum($exclus),
        ];
        $jeu = [
            'format' => self::FORMAT,
            'formatVersion' => self::FORMAT_VERSION,
            'exportId' => $id,
            // Jour seulement : l'heure n'apporte rien au chercheur.
            'createdOn' => $maintenant->format('Y-m-d'),
            'policyVersion' => ResearchConsents::POLICY_VERSION,
            'purpose' => $finalite,
            'criteria' => $criteres,
            'k' => $k,
            'minWorkspacesPerGroup' => Anonymizer::MIN_ESPACES,
            'units' => [
                'day' => 'jours depuis la première consultation de l\'animal dans ce jeu, ramenés à la semaine (multiple de 7 ; consultations et pesées)',
                'firstConsultationYear' => 'année de la première consultation ; null si retirée pour le k-anonymat',
                'ageClass' => 'classe d\'âge à la première consultation (seule donnée d\'âge publiée)',
                'neutered' => 'statut stérilisé ; null si inconnu ou retiré pour le k-anonymat',
                'weightKg' => 'kg, arrondi (2 chiffres significatifs sous 1 kg, 0,1 kg sous 10 kg, 0,5 kg sous 100 kg, 5 kg au-delà)', 'quantity' => 'quantité de la ration telle que saisie (g par jour pour un aliment)',
                'catalogId' => 'identifiant de la fiche dans la base partagée VetNutri (version publiée)',
            ],
            'animals' => $anonymisation['animals'],
        ];

        $fichier = "research-$id.json";
        $chemin = "$dossier/$fichier";
        $this->ecrire($chemin, json_encode($jeu, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRESERVE_ZERO_FRACTION | JSON_THROW_ON_ERROR) . "\n");
        $empreinte = (string) hash_file('sha256', $chemin);
        $rapport['file'] = $fichier;
        $rapport['sha256'] = $empreinte;
        $cheminRapport = "$dossier/research-$id-rapport.json";
        $this->ecrire($cheminRapport, json_encode($rapport, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRETTY_PRINT | JSON_THROW_ON_ERROR) . "\n");

        try {
            $this->db->transaction(function () use ($id, $admin, $maintenant, $finalite, $criteres, $k, $animaux, $rapport, $empreinte, $fichier): void {
                $this->db->insert('research_exports', [
                    'id' => $id,
                    'created_by' => $admin->user->id,
                    'created_at' => Dates::toDb($maintenant),
                    'purpose' => $finalite,
                    'criteria_json' => json_encode($criteres, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR),
                    'policy_version' => ResearchConsents::POLICY_VERSION,
                    'k_threshold' => $k,
                    'animal_count' => $animaux,
                    'excluded_count' => $rapport['excludedTotal'],
                    'report_json' => json_encode($rapport, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR),
                    'file_sha256' => $empreinte,
                    'file_name' => $fichier,
                ]);
                $this->adminLog->record($admin->user->id, 'research_export', 'research_export', $id, ['k' => $k, 'animals' => $animaux]);
            });
        } catch (\Throwable $e) {
            @unlink($chemin);
            @unlink($cheminRapport);
            throw $e;
        }
        return ['exportId' => $id, 'file' => $chemin, 'reportFile' => $cheminRapport, 'sha256' => $empreinte, 'report' => $rapport];
    }

    /**
     * Note la transmission d'un jeu de données à un chercheur, après signature
     * de l'engagement d'utilisation. Le fichier doit être intact (même empreinte
     * qu'à l'extraction).
     *
     * @return array{id: string, exportId: string, file: string, sha256: string}
     */
    public function transmit(AuthenticatedAdmin $admin, string $exportId, string $destinataire, string $engagement, string $signeLe): array
    {
        $this->reverifier($admin);
        $destinataire = trim($destinataire);
        $engagement = trim($engagement);
        if (mb_strlen($destinataire) < 3 || mb_strlen($destinataire) > 500) {
            throw new ResearchException('invalid_recipient', 'Destinataire : de 3 à 500 caractères (nom, organisme, adresse).');
        }
        if ($engagement === '' || mb_strlen($engagement) > 255) {
            throw new ResearchException('invalid_commitment', 'Référence de l\'engagement signé obligatoire (255 caractères au plus).');
        }
        $date = \DateTimeImmutable::createFromFormat('!Y-m-d', $signeLe, new \DateTimeZone('UTC'));
        if ($date === false || $date->format('Y-m-d') !== $signeLe || $date > $this->clock->now()) {
            throw new ResearchException('invalid_commitment', 'Date de signature de l\'engagement : AAAA-MM-JJ, pas dans le futur.');
        }
        $fichier = $this->fichierIntact($exportId);
        $chemin = $fichier['chemin'];
        $extraction = ['file_sha256' => $fichier['sha256']];
        $id = Uuid::v4();
        $maintenant = Dates::toDb($this->clock->now());
        $this->db->transaction(function () use ($id, $exportId, $destinataire, $engagement, $date, $admin, $maintenant): void {
            $this->db->insert('research_export_transmissions', [
                'id' => $id,
                'export_id' => $exportId,
                'recipient_enc' => $this->cipher->encrypt(null, 'research_export_transmissions', 'recipient', $id, $destinataire),
                'commitment_ref' => $engagement,
                'commitment_signed_at' => $date->format('Y-m-d') . ' 00:00:00',
                'transmitted_by' => $admin->user->id,
                'transmitted_at' => $maintenant,
            ]);
            $this->adminLog->record($admin->user->id, 'research_transmission', 'research_export', $exportId, ['transmission' => $id]);
        });
        return ['id' => $id, 'exportId' => $exportId, 'file' => $chemin, 'sha256' => (string) $extraction['file_sha256']];
    }

    /**
     * Contenu d'un jeu de données déjà extrait, pour son téléchargement par
     * l'administration du site. Le fichier doit être intact ; la lecture est
     * inscrite au journal d'administration (research_download).
     *
     * @return array{exportId: string, name: string, sha256: string, content: string}
     */
    public function read(AuthenticatedAdmin $admin, string $exportId): array
    {
        $this->reverifier($admin);
        $fichier = $this->fichierIntact($exportId);
        $contenu = file_get_contents($fichier['chemin']);
        if ($contenu === false) {
            throw new ResearchException('file_missing', 'Fichier du jeu de données illisible : ' . $fichier['chemin']);
        }
        $this->adminLog->record($admin->user->id, 'research_download', 'research_export', $exportId);
        return ['exportId' => $exportId, 'name' => $fichier['nom'], 'sha256' => $fichier['sha256'], 'content' => $contenu];
    }

    /**
     * Fichier d'une extraction, présent et de même empreinte qu'à l'extraction.
     *
     * @return array{chemin: string, nom: string, sha256: string}
     */
    private function fichierIntact(string $exportId): array
    {
        $extraction = Uuid::isValid($exportId)
            ? $this->db->fetchOne('SELECT id, file_name, file_sha256 FROM research_exports WHERE id = ?', [$exportId])
            : null;
        if ($extraction === null || $extraction['file_name'] === null) {
            throw new ResearchException('export_not_found', 'Extraction inconnue.');
        }
        $nom = basename((string) $extraction['file_name']);
        $chemin = $this->dossier() . '/' . $nom;
        if (!is_file($chemin)) {
            throw new ResearchException('file_missing', 'Fichier du jeu de données introuvable : ' . $chemin);
        }
        if (!hash_equals((string) $extraction['file_sha256'], (string) hash_file('sha256', $chemin))) {
            throw new ResearchException('file_altered', 'Le fichier du jeu de données a changé depuis l\'extraction : transmission refusée.');
        }
        return ['chemin' => $chemin, 'nom' => $nom, 'sha256' => (string) $extraction['file_sha256']];
    }

    /**
     * Journal des extractions et de leurs transmissions (destinataires déchiffrés
     * seulement si $avecDestinataires : affichage en ligne de commande).
     *
     * @return list<array<string, mixed>>
     */
    public function journal(bool $avecDestinataires = false, int $limite = 100): array
    {
        $limite = max(1, min($limite, 500));
        $extractions = $this->db->fetchAll(
            "SELECT id, created_by, created_at, purpose, criteria_json, policy_version, k_threshold, animal_count, excluded_count, report_json, file_sha256, file_name
             FROM research_exports ORDER BY created_at DESC, id LIMIT $limite"
        );
        $sortie = [];
        foreach ($extractions as $e) {
            $transmissions = [];
            foreach ($this->db->fetchAll(
                'SELECT id, recipient_enc, commitment_ref, commitment_signed_at, transmitted_by, transmitted_at
                 FROM research_export_transmissions WHERE export_id = ? ORDER BY transmitted_at, id',
                [$e['id']]
            ) as $t) {
                $transmissions[] = [
                    'id' => $t['id'],
                    'recipient' => $avecDestinataires
                        ? $this->cipher->decrypt(null, 'research_export_transmissions', 'recipient', (string) $t['id'], (string) $t['recipient_enc'])
                        : null,
                    'commitmentRef' => $t['commitment_ref'],
                    'commitmentSignedOn' => substr((string) $t['commitment_signed_at'], 0, 10),
                    'transmittedBy' => $t['transmitted_by'],
                    'transmittedAt' => Dates::dbToIso((string) $t['transmitted_at']),
                ];
            }
            $rapport = $e['report_json'] === null ? null : json_decode((string) $e['report_json'], true);
            $sortie[] = [
                'id' => $e['id'],
                'createdBy' => $e['created_by'],
                'createdAt' => Dates::dbToIso((string) $e['created_at']),
                'purpose' => $e['purpose'],
                'criteria' => json_decode((string) $e['criteria_json'], true),
                'policyVersion' => $e['policy_version'],
                'k' => (int) $e['k_threshold'],
                'animals' => (int) $e['animal_count'],
                'excluded' => (int) $e['excluded_count'],
                'excludedByReason' => is_array($rapport) ? ($rapport['excluded'] ?? []) : [],
                'sha256' => $e['file_sha256'],
                'file' => $e['file_name'],
                'transmissions' => $transmissions,
            ];
        }
        return $sortie;
    }

    /** Droits relus en base au moment de l'action (rôle retiré entre-temps : refus). */
    private function reverifier(AuthenticatedAdmin $admin): void
    {
        $user = $this->users->findById($admin->user->id);
        if ($user === null || !$user->isActive() || !$user->isAdmin() || !$user->totpEnabled) {
            throw new ResearchException('admin_required', 'Réservé à un compte administrateur actif avec double authentification.');
        }
    }

    private function ecrire(string $chemin, string $contenu): void
    {
        $ancien = umask(0077);
        try {
            if (file_put_contents($chemin, $contenu, LOCK_EX) === false) {
                throw new ResearchException('export_dir', 'Écriture impossible : ' . $chemin);
            }
            @chmod($chemin, 0600);
        } finally {
            umask($ancien);
        }
    }

    /**
     * Date datée et comprise dans les années des critères (consultation ou pesée).
     *
     * @param array{yearFrom: int|null, yearTo: int|null} $criteres
     */
    public static function dansLesAnnees(string $date, array $criteres): bool
    {
        $jour = Anonymizer::date($date);
        if ($jour === null) {
            return false;
        }
        $annee = (int) $jour->format('Y');
        return ($criteres['yearFrom'] === null || $annee >= $criteres['yearFrom'])
            && ($criteres['yearTo'] === null || $annee <= $criteres['yearTo']);
    }

    /**
     * Dossiers bruts des animaux retenus d'un espace qui a donné son accord.
     * Colonnes en clair seulement ; lignes supprimées ignorées.
     *
     * @param array{species: list<string>, yearFrom: int|null, yearTo: int|null, minConsultations: int} $criteres
     * @param array<string, true> $oppositions
     * @param array<string, int> $exclus
     * @return list<array<string, mixed>>
     */
    private function dossiersDeLEspace(string $espace, array $criteres, array $oppositions, array &$exclus): array
    {
        $retenus = [];
        foreach ($this->db->fetchAll(
            'SELECT uuid, deleted, exam, herdTypesJson, specieId, sexId, birthdate, race FROM `ANIMALS` WHERE workspace_id = ?',
            [$espace]
        ) as $a) {
            $troupeau = trim((string) ($a['herdTypesJson'] ?? ''));
            $motif = match (true) {
                (int) $a['deleted'] === 1 => 'supprime',
                isset($oppositions[$espace . '|' . $a['uuid']]) => 'opposition',
                !in_array($troupeau, ['', 'null', '[]'], true) => 'troupeau',
                (int) $a['exam'] === 1 => 'copie_examen',
                !in_array(Anonymizer::espece((string) $a['specieId']), $criteres['species'], true) => 'hors_criteres',
                default => null,
            };
            if ($motif !== null) {
                // Les animaux supprimés d'un espace avec accord sont comptés, pas les autres.
                $exclus[$motif]++;
                continue;
            }
            $retenus[(string) $a['uuid']] = ['workspace' => $espace, 'animal' => $a, 'consultations' => [], 'weights' => []];
        }
        if ($retenus === []) {
            return [];
        }

        $consultations = [];
        foreach ($this->db->fetchAll(
            'SELECT uuid, idAnim, date, typeConsultation, weight, idealWeight, water, bodyFat, BCS, MCS, coefficientAjustement,
                    k1Value, k2Value, k3Value, k4Value, k5Value, nLittle, pAdult, coefGes, coefLact,
                    referenceGeneraleId, referencesMaladiesJson
             FROM `CONSULTATIONS` WHERE workspace_id = ? AND deleted = 0',
            [$espace]
        ) as $c) {
            if (!isset($retenus[$c['idAnim']])) {
                continue;
            }
            if (!self::dansLesAnnees((string) $c['date'], $criteres)) {
                continue;
            }
            $c['references'] = [];
            $c['rations'] = [];
            $c['_refs'] = Anonymizer::idsReferentiels($c['referenceGeneraleId'], $c['referencesMaladiesJson']);
            $consultations[(string) $c['uuid']] = $c;
        }

        // Rations et aliments (aliment de la base partagée : workspace_id NULL).
        $rations = [];
        foreach ($this->db->fetchAll(
            'SELECT uuid, idConsult, actual, recette, etapeEvolutive, coef, poids FROM `RATIONS` WHERE workspace_id = ? AND deleted = 0',
            [$espace]
        ) as $r) {
            if (isset($consultations[$r['idConsult']])) {
                $r['foods'] = [];
                $rations[(string) $r['uuid']] = $r;
            }
        }
        if ($rations !== []) {
            foreach ($this->db->fetchAll(
                'SELECT a.refRation, a.quantity, a.refTarget, f.uuid, f.workspace_id AS food_workspace, f.version, f.groupAlim, f.typeAlim
                 FROM `ALIMENTS` a LEFT JOIN `FOOD` f ON f.uuid = a.refAlimUnif
                 WHERE a.workspace_id = ? AND a.deleted = 0',
                [$espace]
            ) as $f) {
                if (isset($rations[$f['refRation']])) {
                    $f['shared'] = $f['uuid'] !== null && $f['food_workspace'] === null;
                    $rations[$f['refRation']]['foods'][] = $f;
                }
            }
        }
        foreach ($rations as $r) {
            $consultations[$r['idConsult']]['rations'][] = $r;
        }

        // Référentiels cités.
        $ids = [];
        foreach ($consultations as $c) {
            foreach ($c['_refs'] as $id) {
                $ids[$id] = true;
            }
        }
        $referentiels = [];
        foreach (array_chunk(array_keys($ids), 500) as $lot) {
            foreach ($this->db->fetchAll(
                'SELECT uuid, workspace_id, version, espece, stadePhysio, maladie FROM `REFERENCE_EV` WHERE uuid IN (' . implode(',', array_fill(0, count($lot), '?')) . ')',
                $lot
            ) as $r) {
                $r['shared'] = $r['workspace_id'] === null;
                $referentiels[(string) $r['uuid']] = $r;
            }
        }
        foreach ($consultations as $c) {
            foreach ($c['_refs'] as $id) {
                if (isset($referentiels[$id])) {
                    $c['references'][] = $referentiels[$id];
                }
            }
            unset($c['_refs']);
            $retenus[$c['idAnim']]['consultations'][] = $c;
        }

        // Pesées soumises aux mêmes critères d'années que les consultations
        // (minimisation : rien hors de la période annoncée).
        foreach ($this->db->fetchAll('SELECT refAnimal, date, value FROM `WEIGHT` WHERE workspace_id = ? AND deleted = 0', [$espace]) as $p) {
            if (!isset($retenus[$p['refAnimal']]) || !self::dansLesAnnees((string) $p['date'], $criteres)) {
                continue;
            }
            $retenus[$p['refAnimal']]['weights'][] = $p;
        }

        $sortie = [];
        foreach ($retenus as $d) {
            if (count($d['consultations']) < $criteres['minConsultations']) {
                $exclus['hors_criteres']++;
                continue;
            }
            $sortie[] = $d;
        }
        return $sortie;
    }
}
