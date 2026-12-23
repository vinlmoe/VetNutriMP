<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * Transport par les flux de PHP (aucune dépendance : l'hébergement mutualisé n'a pas toujours
 * cURL). Le certificat du fournisseur est vérifié (réglages par défaut de PHP) : c'est lui qui
 * garantit que le jeton d'identité vient bien du fournisseur (voir IdToken).
 */
final class StreamHttpTransport implements HttpTransport
{
    public function __construct(private readonly int $delai = 10)
    {
    }

    public function postForm(string $url, array $formulaire): array
    {
        if (!str_starts_with($url, 'https://')) {
            throw new \RuntimeException('Fournisseur d\'identité : HTTPS obligatoire.');
        }
        $contexte = stream_context_create([
            'http' => [
                'method' => 'POST',
                'header' => "Content-Type: application/x-www-form-urlencoded\r\nAccept: application/json\r\nUser-Agent: VetNutri\r\n",
                'content' => http_build_query($formulaire, '', '&', PHP_QUERY_RFC3986),
                'timeout' => $this->delai,
                'ignore_errors' => true,
                'follow_location' => 0,
            ],
            'ssl' => ['verify_peer' => true, 'verify_peer_name' => true],
        ]);
        $corps = @file_get_contents($url, false, $contexte);
        /** @var list<string> $entetes */
        $entetes = function_exists('http_get_last_response_headers')
            ? (http_get_last_response_headers() ?? [])
            : ($http_response_header ?? []);
        if ($corps === false || $entetes === []) {
            throw new \RuntimeException('Fournisseur d\'identité injoignable.');
        }
        $statut = preg_match('#^HTTP/\S+\s+(\d{3})#', $entetes[0], $m) ? (int) $m[1] : 0;
        return ['status' => $statut, 'body' => $corps];
    }
}
