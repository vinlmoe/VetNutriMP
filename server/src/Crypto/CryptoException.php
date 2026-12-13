<?php

declare(strict_types=1);

namespace VetNutri\Crypto;

use RuntimeException;

/**
 * Échec cryptographique (clé absente, valeur altérée ou copiée d'une autre
 * ligne). Jamais montré au client : le Kernel répond 500 sans détail.
 */
final class CryptoException extends RuntimeException
{
}
