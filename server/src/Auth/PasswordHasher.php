<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use VetNutri\Http\ApiException;

/**
 * Hachage des mots de passe : Argon2id si PHP le propose, sinon bcrypt.
 * Jamais de mot de passe en clair, ni stocké ni journalisé.
 */
final class PasswordHasher
{
    public const MIN_LENGTH = 12;
    /** bcrypt ignore au-delà de 72 octets ; borne haute contre les abus. */
    public const MAX_BYTES = 1024;

    private readonly string|int $algo;

    /**
     * Empreinte factice : vérifiée quand le compte n'existe pas (temps constant).
     * Construite sans hacher (voir empreinteFactice()) : l'App, donc ce service,
     * est recréée à chaque requête, et un hachage ici doublerait la durée d'une
     * connexion à une adresse inconnue.
     */
    private ?string $empreinteFactice = null;

    /** @param array<string, int> $options options de password_hash (coût) */
    public function __construct(?string $algo = null, private readonly array $options = [])
    {
        $this->algo = $algo ?? (defined('PASSWORD_ARGON2ID') ? PASSWORD_ARGON2ID : PASSWORD_BCRYPT);
    }

    /**
     * Vérifie les règles (12 caractères au moins) ; 422 sinon.
     */
    public function validate(string $motDePasse, string $champ = 'password'): void
    {
        if (mb_strlen($motDePasse, 'UTF-8') < self::MIN_LENGTH) {
            throw ApiException::validation(
                sprintf('Le mot de passe doit contenir au moins %d caractères.', self::MIN_LENGTH),
                $champ
            );
        }
        if (strlen($motDePasse) > self::MAX_BYTES) {
            throw ApiException::validation('Le mot de passe est trop long.', $champ);
        }
    }

    public function hash(string $motDePasse): string
    {
        return password_hash($motDePasse, $this->algo, $this->options);
    }

    /**
     * Vérifie un mot de passe. Avec $empreinte null (compte inconnu), compare
     * à une empreinte factice pour que la durée ne révèle pas l'existence du compte.
     */
    public function verify(string $motDePasse, ?string $empreinte): bool
    {
        if ($empreinte === null) {
            password_verify($motDePasse, $this->empreinteFactice());
            return false;
        }
        return password_verify($motDePasse, $empreinte);
    }

    /**
     * Empreinte factice avec l'algorithme et les paramètres (coût) de ce
     * service, assemblée directement au format de password_hash : sel et
     * condensat fixes, qu'aucun mot de passe ne vérifie en pratique.
     * password_verify() relit les paramètres dans la chaîne : la vérifier coûte
     * exactement une vérification réelle, et la construire ne coûte rien.
     */
    public function empreinteFactice(): string
    {
        if ($this->empreinteFactice !== null) {
            return $this->empreinteFactice;
        }
        $algo = (string) $this->algo;
        $empreinte = null;
        $sel = rtrim(base64_encode(str_repeat("\x5a", 16)), '=');
        $condensat = rtrim(base64_encode(str_repeat("\xa5", 32)), '=');
        if ($algo === 'argon2id' || $algo === 'argon2i') {
            $empreinte = sprintf(
                '$%s$v=19$m=%d,t=%d,p=%d$%s$%s',
                $algo,
                (int) ($this->options['memory_cost'] ?? PASSWORD_ARGON2_DEFAULT_MEMORY_COST),
                (int) ($this->options['time_cost'] ?? PASSWORD_ARGON2_DEFAULT_TIME_COST),
                (int) ($this->options['threads'] ?? PASSWORD_ARGON2_DEFAULT_THREADS),
                $sel,
                $condensat
            );
        } elseif ($algo === '2y') {
            $cout = (int) ($this->options['cost'] ?? PASSWORD_BCRYPT_DEFAULT_COST);
            $empreinte = sprintf('$2y$%02d$%s', $cout, str_repeat('a', 21) . 'u' . str_repeat('b', 31));
        }
        if ($empreinte === null || $this->needsRehash($empreinte)) {
            // Algorithme ou paramètres non reconnus : vraie empreinte, calculée une fois par instance.
            $empreinte = $this->hash(bin2hex(random_bytes(16)));
        }
        return $this->empreinteFactice = $empreinte;
    }

    /** À appeler après une connexion réussie : vrai s'il faut réenregistrer l'empreinte. */
    public function needsRehash(string $empreinte): bool
    {
        return password_needs_rehash($empreinte, $this->algo, $this->options);
    }
}
