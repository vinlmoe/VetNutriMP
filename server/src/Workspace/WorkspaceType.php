<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

final class WorkspaceType
{
    /** Espace personnel : son titulaire seul, non partageable. */
    public const PERSONAL = 'personal';
    public const CABINET = 'cabinet';
    public const ECOLE = 'ecole';

    /** Types qu'un compte peut créer (et qui acceptent membres et invitations). */
    public const SHARED = [self::CABINET, self::ECOLE];
}
