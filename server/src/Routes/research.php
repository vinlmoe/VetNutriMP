<?php

declare(strict_types=1);

/*
 * Recherche sur données anonymisées (compte actif exigé ; membre de l'espace,
 * sinon 404). Conception : docs/RECHERCHE_DONNEES_ANONYMISEES.tex.
 *
 *   GET    /workspaces/{id}/research/consent               accord de l'espace et historique (tout membre)
 *   PUT    /workspaces/{id}/research/consent {granted, policyVersion}
 *                                                          donne ou retire l'accord (responsable ; jamais une école)
 *   GET    /workspaces/{id}/research/opt-outs              animaux exclus de la recherche (tout membre)
 *   GET    /workspaces/{id}/research/opt-outs/{animalId}   opposition d'un animal (tout membre ; canChange :
 *                                                          faux pour le rôle lecture, qui ne peut pas la modifier)
 *   PUT    /workspaces/{id}/research/opt-outs/{animalId}   « Exclure de la recherche » (responsable, vétérinaire, assistant)
 *   DELETE /workspaces/{id}/research/opt-outs/{animalId}   lève l'opposition (mêmes rôles)
 *
 * Administration (rôle admin ET session validée par TOTP) :
 *   GET    /admin/research/exports                         journal des extractions et transmissions
 *                                                          (sans les destinataires ni les fichiers)
 *   POST   /admin/research/exports {code, purpose, species[], yearFrom?, yearTo?, minConsultations?, k?}
 *                                                          lance une extraction ; rend son rapport
 *   POST   /admin/research/exports/{id}/transmissions {code, recipient, commitmentRef, commitmentDate}
 *                                                          note la transmission à un chercheur
 *   POST   /admin/research/exports/{id}/download {code}    rend le jeu de données (fichier intact seulement)
 *
 * Ces trois actions exigent, EN PLUS de la session, un code de double
 * authentification (ou de secours) frais dans « code », comme la commande
 * php bin/research-export.php : un code ne sert qu'une fois (anti-rejeu), cinq
 * codes faux en un quart d'heure bloquent (429). Chacune est inscrite au
 * journal d'administration. « research.web_export » à faux dans la
 * configuration ferme ces trois routes (403 research_web_disabled) : il ne
 * reste alors que la ligne de commande.
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Research\Anonymizer;
use VetNutri\Research\AuthenticatedAdmin;
use VetNutri\Research\ResearchException;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    $r->get('/workspaces/{id}/research/consent', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return $app->researchConsents()->status($membre);
    });

    $r->put('/workspaces/{id}/research/consent', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        $accord = $req->json()['granted'] ?? null;
        if (!is_bool($accord)) {
            throw ApiException::validation('Le champ « granted » doit être un booléen.', 'granted');
        }
        $version = $req->json()['policyVersion'] ?? null;
        if ($version !== null && !is_string($version)) {
            throw ApiException::validation('Le champ « policyVersion » doit être un texte.', 'policyVersion');
        }
        return $app->researchConsents()->decide($membre, $accord, $version);
    });

    $r->get('/workspaces/{id}/research/opt-outs', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return ['animals' => $app->researchOptOuts()->listFor($membre->workspaceId)];
    });

    $r->get('/workspaces/{id}/research/opt-outs/{animalId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        // canChange : le rôle permet-il de modifier l'opposition (pas le rôle lecture).
        return $app->researchOptOuts()->get($membre->workspaceId, $req->param('animalId'))
            + ['canChange' => $membre->hasRole(Role::EDITORS)];
    });

    $r->put('/workspaces/{id}/research/opt-outs/{animalId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::EDITORS);
        return $app->researchOptOuts()->set($membre->workspaceId, $req->param('animalId'), $membre->userId, true) + ['canChange' => true];
    });

    $r->delete('/workspaces/{id}/research/opt-outs/{animalId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::EDITORS);
        return $app->researchOptOuts()->set($membre->workspaceId, $req->param('animalId'), $membre->userId, false) + ['canChange' => true];
    });

    $admin = ['auth' => Router::AUTH_ADMIN];
    $voieWeb = static fn (App $app): bool => $app->config()->bool('research.web_export', true);

    /** Refus de l'exportateur en erreur de l'API, sans chemin du serveur dans le message. */
    $erreur = static function (ResearchException $e): ApiException {
        return match ($e->raison) {
            'totp_invalid' => ApiException::forbidden('totp_invalid', 'Code de double authentification invalide ou déjà utilisé : attendez le code suivant.'),
            'admin_required', 'totp_required' => ApiException::forbidden($e->raison, $e->getMessage()),
            'export_not_found' => ApiException::notFound('export_not_found', 'Extraction inconnue.'),
            'file_missing' => ApiException::gone('file_missing', 'Le fichier de ce jeu de données n\'est plus sur le serveur.'),
            'file_altered' => ApiException::conflict('file_altered', 'Le fichier du jeu de données a changé depuis l\'extraction : action refusée.'),
            'export_dir' => new ApiException(500, 'export_dir', 'Le dossier des extractions du serveur est inutilisable (voir research.export_dir).'),
            default => ApiException::validation($e->getMessage()),
        };
    };

    /**
     * Administrateur de la session, prouvé de nouveau par le code du corps.
     * Essai compté avant la vérification, retiré si le code est bon.
     */
    $authentifier = static function (Request $req, App $app) use ($voieWeb, $erreur): AuthenticatedAdmin {
        if (!$voieWeb($app)) {
            throw ApiException::forbidden('research_web_disabled', 'Sur ce serveur, les extractions se font en ligne de commande seulement.');
        }
        $user = $req->requireUser();
        $code = (string) $req->string('code', true, 64);
        $limiteur = $app->rateLimiter();
        if (!$limiteur->reserve('research_totp', $user->id, 5, 900)) {
            throw ApiException::tooManyRequests(900);
        }
        try {
            $prouve = $app->researchExporter()->authenticate($user->id, $code);
        } catch (ResearchException $e) {
            if ($e->raison !== 'totp_invalid') {
                $limiteur->release('research_totp', $user->id); // pas un code faux : essai non compté
            }
            throw $erreur($e);
        }
        $limiteur->release('research_totp', $user->id);
        return $prouve;
    };

    $r->get('/admin/research/exports', static function (Request $req, App $app) use ($voieWeb): array {
        return ['exports' => $app->researchExporter()->journal(false), 'webExport' => $voieWeb($app)];
    }, $admin);

    $r->post('/admin/research/exports', static function (Request $req, App $app) use ($authentifier, $erreur): array {
        // Paramètres lus avant le code : une demande mal formée ne consomme pas de code.
        $finalite = (string) $req->string('purpose', true, 2000);
        $corps = $req->json();
        $especes = $corps['species'] ?? null;
        if (!is_array($especes) || $especes === [] || count($especes) > 20) {
            throw ApiException::validation('Le champ « species » est une liste d\'au moins une espèce.', 'species');
        }
        $criteres = [
            'species' => array_values($especes),
            'yearFrom' => $corps['yearFrom'] ?? null,
            'yearTo' => $corps['yearTo'] ?? null,
            'minConsultations' => $corps['minConsultations'] ?? 1,
        ];
        $k = $req->int('k', false, Anonymizer::K_MIN, 1000) ?? Anonymizer::K_MIN;
        try {
            // Finalité et critères contrôlés avant le code : une demande refusée ne le consomme pas.
            \VetNutri\Research\ResearchExporter::validerFinalite($finalite);
            \VetNutri\Research\ResearchExporter::validerCriteres($criteres);
            $resultat = $app->researchExporter()->export($authentifier($req, $app), $finalite, $criteres, $k);
        } catch (ResearchException $e) {
            throw $erreur($e);
        }
        // Ni chemin du serveur ni contenu : le rapport (nombres) et l'empreinte.
        return ['export' => [
            'id' => $resultat['exportId'],
            'file' => basename($resultat['file']),
            'sha256' => $resultat['sha256'],
            'report' => $resultat['report'],
        ]];
    }, $admin);

    $r->post('/admin/research/exports/{id}/transmissions', static function (Request $req, App $app) use ($authentifier, $erreur): array {
        $destinataire = (string) $req->string('recipient', true, 500);
        $engagement = (string) $req->string('commitmentRef', true, 255);
        $signeLe = (string) $req->string('commitmentDate', true, 10);
        try {
            $t = $app->researchExporter()->transmit($authentifier($req, $app), $req->param('id'), $destinataire, $engagement, $signeLe);
        } catch (ResearchException $e) {
            throw $erreur($e);
        }
        return ['transmission' => ['id' => $t['id'], 'exportId' => $t['exportId'], 'sha256' => $t['sha256']]];
    }, $admin);

    $r->post('/admin/research/exports/{id}/download', static function (Request $req, App $app) use ($authentifier, $erreur): Response {
        try {
            $jeu = $app->researchExporter()->read($authentifier($req, $app), $req->param('id'));
        } catch (ResearchException $e) {
            throw $erreur($e);
        }
        return new Response(200, $jeu['content'], [
            'Content-Type' => 'application/json; charset=utf-8',
            'Content-Disposition' => 'attachment; filename="' . $jeu['name'] . '"',
            'Cache-Control' => 'no-store',
            'X-Content-SHA256' => $jeu['sha256'],
        ]);
    }, $admin);
};
