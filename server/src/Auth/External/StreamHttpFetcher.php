<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

use RuntimeException;

/**
 * HttpFetcher sans dépendance (hébergement mutualisé) : flux HTTPS de PHP, certificat vérifié,
 * délai court, taille bornée.
 */
final class StreamHttpFetcher implements HttpFetcher
{
    private const TAILLE_MAX = 262144;

    public function __construct(private readonly int $delai = 5)
    {
    }

    public function get(string $url): string
    {
        if (!str_starts_with($url, 'https://')) {
            throw new RuntimeException('Adresse refusée (HTTPS seulement).');
        }
        $contexte = stream_context_create([
            'http' => [
                'method' => 'GET',
                'timeout' => $this->delai,
                'ignore_errors' => true,
                'follow_location' => 0,
                'header' => "Accept: application/json\r\nUser-Agent: VetNutri\r\n",
            ],
            'ssl' => ['verify_peer' => true, 'verify_peer_name' => true],
        ]);
        $flux = @fopen($url, 'r', false, $contexte);
        if ($flux === false) {
            throw new RuntimeException('Fournisseur d\'identité injoignable.');
        }
        try {
            $corps = stream_get_contents($flux, self::TAILLE_MAX + 1);
            $meta = stream_get_meta_data($flux);
        } finally {
            fclose($flux);
        }
        $statut = 0;
        foreach ((array) ($meta['wrapper_data'] ?? []) as $ligne) {
            if (is_string($ligne) && preg_match('#^HTTP/\S+\s+(\d{3})#', $ligne, $m)) {
                $statut = (int) $m[1];
            }
        }
        if ($statut !== 200 || !is_string($corps) || strlen($corps) > self::TAILLE_MAX) {
            throw new RuntimeException('Réponse inattendue du fournisseur d\'identité (' . $statut . ').');
        }
        return $corps;
    }
}
