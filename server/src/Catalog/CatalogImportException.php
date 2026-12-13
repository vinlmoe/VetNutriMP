<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

/**
 * Import du catalogue refusé : fichier invalide, ligne incohérente, import
 * concurrent… Le message (en français) est destiné à l'administrateur qui
 * lance l'import ; rien n'a été écrit (transaction annulée).
 */
final class CatalogImportException extends \RuntimeException
{
}
