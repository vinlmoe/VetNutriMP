<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

use VetNutri\Config;

/**
 * Fournisseurs configurés (external_auth.* de la configuration ; absents : pas de bouton).
 */
final class Providers
{
    public const TOUS = ['google', 'apple'];

    /** @var array<string, Provider|null> */
    private array $cache = [];

    public function __construct(private readonly Config $config, private readonly HttpTransport $http)
    {
    }

    /** @return list<string> */
    public function configured(): array
    {
        return array_values(array_filter(self::TOUS, fn (string $p): bool => $this->get($p) !== null));
    }

    public function get(string $id): ?Provider
    {
        if (!in_array($id, self::TOUS, true)) {
            return null;
        }
        if (!array_key_exists($id, $this->cache)) {
            $this->cache[$id] = $this->creer($id);
        }
        return $this->cache[$id];
    }

    /** Adresse de retour déclarée chez le fournisseur. */
    public function redirectUri(string $id): string
    {
        return $this->config->baseUrl() . rtrim($this->config->string('api_prefix', '/api/v1'), '/') . '/auth/external/' . $id . '/callback';
    }

    private function creer(string $id): ?Provider
    {
        $c = static fn (string $cle): string => trim((string) $cle);
        $clientId = $c($this->config->string('external_auth.' . $id . '.client_id'));
        if ($clientId === '') {
            return null;
        }
        if ($id === 'google') {
            $secret = $this->config->string('external_auth.google.client_secret');
            return $secret === '' ? null : new GoogleProvider($clientId, $secret, $this->http);
        }
        $equipe = $this->config->string('external_auth.apple.team_id');
        $cle = $this->config->string('external_auth.apple.key_id');
        $pem = $this->config->string('external_auth.apple.private_key');
        $fichier = $this->config->string('external_auth.apple.private_key_file');
        if ($pem === '' && $fichier !== '' && is_readable($fichier)) {
            $pem = (string) file_get_contents($fichier);
        }
        if ($equipe === '' || $cle === '' || $pem === '') {
            return null;
        }
        return new AppleProvider($clientId, $equipe, $cle, $pem, $this->http);
    }
}
