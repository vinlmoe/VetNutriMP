<?php

declare(strict_types=1);

namespace VetNutri\Sync;

use RuntimeException;

/**
 * Refus d'UNE modification d'un envoi de synchronisation (les autres
 * modifications du lot continuent). Le statut et le code sont renvoyés au
 * client dans le résultat de la modification ; le message est en français et
 * ne cite jamais de donnée d'un autre espace.
 */
final class ChangeRejected extends RuntimeException
{
    public const REJECTED = 'rejected';
    public const FORBIDDEN = 'forbidden';
    public const READ_ONLY = 'read_only';

    public function __construct(
        public readonly string $status,
        public readonly string $errorCode,
        string $message,
    ) {
        parent::__construct($message);
    }

    public static function rejected(string $code, string $message): self
    {
        return new self(self::REJECTED, $code, $message);
    }

    public static function forbidden(string $code, string $message): self
    {
        return new self(self::FORBIDDEN, $code, $message);
    }

    public static function readOnly(): self
    {
        return new self(
            self::READ_ONLY,
            'shared_row',
            'Cette fiche appartient à la base partagée : elle ne se modifie pas par la synchronisation.'
        );
    }
}
