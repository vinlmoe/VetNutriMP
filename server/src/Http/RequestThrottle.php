<?php

declare(strict_types=1);

namespace VetNutri\Http;

use VetNutri\Auth\RateLimiter;
use VetNutri\Crypto\BlindIndex;
use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Plafond du nombre de requêtes (table request_counters).
 *
 * Une application installée qui boucle, un script ou une page défaillante ne
 * doit pas occuper le serveur (hébergement mutualisé) aux dépens des autres :
 *  - avec une session : plafond par COMPTE, tous appareils confondus ;
 *  - sans session : plafond par adresse réseau (IPv6 par /64), plus bas, car
 *    personne n'a grand-chose à demander avant de se connecter.
 *
 * Fenêtres fixes (60 s par défaut) : un compteur par sujet et par fenêtre,
 * mis à jour en une requête SQL. Au-delà du plafond, le noyau répond 429
 * rate_limited avec Retry-After = secondes jusqu'à la fenêtre suivante ; la
 * requête refusée n'a rien fait, elle se renvoie telle quelle.
 *
 * Ce plafond ne remplace pas les limites propres aux essais de secrets
 * (RateLimiter : connexion, inscription, codes), bien plus basses.
 */
final class RequestThrottle
{
    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
        private readonly BlindIndex $blindIndex,
        private readonly int $fenetre = 60,
        private readonly int $maxCompte = 600,
        private readonly int $maxReseau = 300,
    ) {
    }

    /**
     * Compte la requête. Rend null si elle passe, sinon le nombre de secondes
     * à attendre.
     */
    public function admit(?string $userId, string $ip): ?int
    {
        $max = $userId !== null ? $this->maxCompte : $this->maxReseau;
        if ($max <= 0 || $this->fenetre <= 0) {
            return null;
        }
        $sujet = $this->blindIndex->compute(
            'request_throttle',
            $userId !== null ? 'u:' . $userId : 'ip:' . RateLimiter::reseau($ip)
        );
        $maintenant = $this->clock->now()->getTimestamp();
        $debut = $maintenant - ($maintenant % $this->fenetre);
        $fenetre = Dates::toDb($this->clock->now()->setTimestamp($debut));
        // Une seule instruction : LAST_INSERT_ID(expr) rend le compteur mis à jour (0 pour une
        // ligne neuve, qui vaut donc 1), sans relecture.
        $this->db->execute(
            'INSERT INTO request_counters (subject_hash, window_start, hits) VALUES (?, ?, 1)
             ON DUPLICATE KEY UPDATE hits = LAST_INSERT_ID(hits + 1)',
            [$sujet, $fenetre]
        );
        $vus = max(1, (int) $this->db->lastInsertId());
        return $vus > $max ? max(1, $debut + $this->fenetre - $maintenant) : null;
    }

    /** Efface les compteurs des fenêtres passées depuis plus d'une heure. */
    public function purge(): int
    {
        return $this->db->execute(
            'DELETE FROM request_counters WHERE window_start < ?',
            [Dates::toDb($this->clock->now()->modify('-1 hour'))]
        );
    }
}
