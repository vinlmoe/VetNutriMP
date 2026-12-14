<?php

declare(strict_types=1);

namespace VetNutri\Research;

use VetNutri\App;

/**
 * Ligne de commande de bin/research-export.php (testée par ResearchExportTest).
 *
 * Extraction :
 *   --admin <adresse|id> [--totp <code>] --purpose "finalité" --species DOG,CAT
 *   [--year-from 2024] [--year-to 2026] [--min-consultations 1] [--k 5]
 * Transmission :
 *   --admin … --transmission <exportId> --recipient "nom, organisme"
 *   --commitment-ref "référence de l'engagement signé" --commitment-date AAAA-MM-JJ
 * Journal :
 *   --admin … --list
 *
 * Code de double authentification : --totp, sinon variable VETNUTRI_TOTP,
 * sinon demandé sur l'entrée standard. Codes de sortie : 0 fait, 1 erreur
 * (paramètres, données), 3 authentification refusée.
 */
final class ResearchCommand
{
    public const OK = 0;
    public const ERREUR = 1;
    public const REFUS = 3;

    private const OPTIONS = [
        'admin', 'totp', 'purpose', 'species', 'year-from', 'year-to', 'min-consultations', 'k',
        'transmission', 'recipient', 'commitment-ref', 'commitment-date',
    ];

    /** @var resource */
    private $sortie;
    /** @var resource */
    private $erreurs;

    /**
     * @param resource $sortie
     * @param resource $erreurs
     * @param (callable(): string)|null $lireCode lecture du code TOTP si absent des options
     */
    public function __construct(private readonly App $app, $sortie, $erreurs, private $lireCode = null)
    {
        $this->sortie = $sortie;
        $this->erreurs = $erreurs;
    }

    /** @param list<string> $arguments arguments après le nom du script */
    public function run(array $arguments): int
    {
        try {
            [$options, $liste] = self::lireOptions($arguments);
        } catch (ResearchException $e) {
            fwrite($this->erreurs, $e->getMessage() . "\n" . self::usage());
            return self::ERREUR;
        }
        if (!isset($options['admin'])) {
            fwrite($this->erreurs, "--admin est obligatoire (adresse ou identifiant d'un compte administrateur).\n" . self::usage());
            return self::ERREUR;
        }
        $code = $options['totp'] ?? (getenv('VETNUTRI_TOTP') ?: null);
        if ($code === null && $this->lireCode !== null) {
            $code = ($this->lireCode)();
        }
        $exporteur = $this->app->researchExporter();
        try {
            $admin = $exporteur->authenticate($options['admin'], (string) $code);
        } catch (ResearchException $e) {
            fwrite($this->erreurs, 'Refusé : ' . $e->getMessage() . "\n");
            return self::REFUS;
        }

        try {
            if ($liste) {
                $this->afficherJournal($exporteur->journal(true));
                return self::OK;
            }
            if (isset($options['transmission'])) {
                $t = $exporteur->transmit(
                    $admin,
                    $options['transmission'],
                    $options['recipient'] ?? '',
                    $options['commitment-ref'] ?? '',
                    $options['commitment-date'] ?? ''
                );
                fwrite($this->sortie, sprintf(
                    "Transmission %s notée pour l'extraction %s.\nFichier : %s\nSHA-256 : %s\nTransmettez-le chiffré (archive protégée par une phrase de passe communiquée par un autre canal).\n",
                    $t['id'], $t['exportId'], $t['file'], $t['sha256']
                ));
                return self::OK;
            }
            $criteres = [
                'species' => array_values(array_filter(array_map('trim', explode(',', $options['species'] ?? '')), static fn (string $s): bool => $s !== '')),
                'yearFrom' => $options['year-from'] ?? null,
                'yearTo' => $options['year-to'] ?? null,
                'minConsultations' => $options['min-consultations'] ?? 1,
            ];
            $k = $options['k'] ?? (string) Anonymizer::K_MIN;
            if (!preg_match('/^\d{1,4}$/', $k)) {
                throw new ResearchException('invalid_k', '--k : entier (au moins ' . Anonymizer::K_MIN . ').');
            }
            $r = $exporteur->export($admin, $options['purpose'] ?? '', $criteres, (int) $k);
            $this->afficherRapport($r);
            return self::OK;
        } catch (ResearchException $e) {
            fwrite($this->erreurs, 'Impossible : ' . $e->getMessage() . "\n");
            return self::ERREUR;
        }
    }

    public static function usage(): string
    {
        return "Usage :\n"
            . "  php bin/research-export.php --admin <adresse|id> [--totp <code>] --purpose \"finalité\" --species DOG,CAT\n"
            . "        [--year-from AAAA] [--year-to AAAA] [--min-consultations N] [--k 5]\n"
            . "  php bin/research-export.php --admin … --transmission <exportId> --recipient \"destinataire\"\n"
            . "        --commitment-ref \"référence de l'engagement\" --commitment-date AAAA-MM-JJ\n"
            . "  php bin/research-export.php --admin … --list\n";
    }

    /**
     * @param list<string> $arguments
     * @return array{0: array<string, string>, 1: bool}
     */
    private static function lireOptions(array $arguments): array
    {
        $options = [];
        $liste = false;
        for ($i = 0; $i < count($arguments); $i++) {
            $argument = $arguments[$i];
            if ($argument === '--list') {
                $liste = true;
                continue;
            }
            if (!str_starts_with($argument, '--')) {
                throw new ResearchException('usage', 'Argument inattendu : ' . $argument);
            }
            $nom = substr($argument, 2);
            $valeur = null;
            if (str_contains($nom, '=')) {
                [$nom, $valeur] = explode('=', $nom, 2);
            }
            if (!in_array($nom, self::OPTIONS, true)) {
                throw new ResearchException('usage', 'Option inconnue : --' . $nom);
            }
            $valeur ??= $arguments[++$i] ?? null;
            if ($valeur === null) {
                throw new ResearchException('usage', "--$nom attend une valeur.");
            }
            $options[$nom] = $valeur;
        }
        return [$options, $liste];
    }

    /** @param array{exportId: string, file: string, reportFile: string, sha256: string, report: array<string, mixed>} $r */
    private function afficherRapport(array $r): void
    {
        $rapport = $r['report'];
        fwrite($this->sortie, sprintf(
            "Extraction %s : %d animaux (%d consultations), k = %d, %d espace(s) avec accord, %d race(s) regroupée(s) en classe, "
                . "%d année(s) et %d statut(s) stérilisé(s) retirés.\n",
            $r['exportId'], $rapport['animals'], $rapport['consultations'], $rapport['k'], $rapport['workspacesWithConsent'], $rapport['generalizedBreeds'],
            $rapport['generalizedYears'], $rapport['generalizedNeutered']
        ));
        fwrite($this->sortie, "Exclusions :\n");
        foreach ($rapport['excluded'] as $motif => $n) {
            fwrite($this->sortie, sprintf("  %-26s %7d\n", $motif, $n));
        }
        fwrite($this->sortie, sprintf("Jeu de données : %s\nRapport : %s\nSHA-256 : %s\n", $r['file'], $r['reportFile'], $r['sha256']));
    }

    /** @param list<array<string, mixed>> $journal */
    private function afficherJournal(array $journal): void
    {
        if ($journal === []) {
            fwrite($this->sortie, "Aucune extraction.\n");
            return;
        }
        foreach ($journal as $e) {
            fwrite($this->sortie, sprintf(
                "%s  %s  k=%d  %d animaux  %d exclus  %s\n    Finalité : %s\n",
                $e['createdAt'], $e['id'], $e['k'], $e['animals'], $e['excluded'], (string) $e['file'], $e['purpose']
            ));
            foreach ($e['transmissions'] as $t) {
                fwrite($this->sortie, sprintf(
                    "    Transmis le %s à %s (engagement %s signé le %s)\n",
                    $t['transmittedAt'], (string) $t['recipient'], $t['commitmentRef'], $t['commitmentSignedOn']
                ));
            }
        }
    }
}
