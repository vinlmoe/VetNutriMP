<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Http\ApiException;
use VetNutri\Http\Request;

/**
 * Contrôle d'accès central aux espaces de travail.
 *
 * TOUTE route qui touche un espace (ou une donnée d'un espace) appelle
 * require() avec l'utilisateur de la SESSION — jamais un identifiant
 * d'utilisateur envoyé par le client. Un non-membre reçoit 404 (l'existence de
 * l'espace n'est pas révélée) ; un membre sans le rôle requis reçoit 403.
 *
 *     $m = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
 */
final class Access
{
    public function __construct(private readonly WorkspaceService $workspaces)
    {
    }

    /**
     * @param list<string> $roles rôles autorisés ; vide = tout membre
     * @throws ApiException 404 workspace_not_found, 403 insufficient_role
     */
    public function require(string $userId, string $workspaceId, array $roles = []): Membership
    {
        $appartenance = $this->workspaces->membership($workspaceId, $userId)
            ?? throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
        if ($roles !== [] && !$appartenance->hasRole($roles)) {
            throw ApiException::forbidden('insufficient_role', 'Votre rôle dans cet espace ne permet pas cette action.');
        }
        return $appartenance;
    }

    /**
     * Comme require(), pour l'utilisateur connecté de la requête.
     *
     * @param list<string> $roles
     */
    public function requireForRequest(Request $request, string $workspaceId, array $roles = []): Membership
    {
        return $this->require($request->requireUser()->id, $workspaceId, $roles);
    }

    /** @param list<string> $roles */
    public function can(string $userId, string $workspaceId, array $roles = []): bool
    {
        $appartenance = $this->workspaces->membership($workspaceId, $userId);
        return $appartenance !== null && ($roles === [] || $appartenance->hasRole($roles));
    }
}
