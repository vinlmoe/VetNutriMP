<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;

/**
 * Défi anti-robot de l'inscription.
 *
 * Pas d'énigme à lire ou à cliquer : un programme qui « voit » les résout
 * aujourd'hui mieux qu'une personne, et elles gênent surtout les personnes.
 * Le défi rend chaque inscription COÛTEUSE et LENTE pour qui en envoie
 * beaucoup, sans rien demander à la personne :
 *
 *  - preuve de calcul : la page doit trouver une valeur `solution` telle que
 *    SHA-256(« défi:solution ») commence par `bits` bits à zéro. Une fraction
 *    de seconde pour une inscription, des heures de calcul pour des milliers ;
 *  - difficulté adaptative : elle monte avec les inscriptions récentes de la
 *    même adresse réseau et de tout le site (attaque répartie) ;
 *  - délai minimal entre la remise du défi et l'inscription (le temps de
 *    remplir le formulaire) : un script ne gagne rien à calculer plus vite ;
 *  - usage unique, durée limitée, lié au réseau qui l'a demandé : une
 *    solution ne se revend pas et ne se rejoue pas.
 *
 * Le défi est signé (HMAC), le serveur ne garde rien avant son usage ; seul
 * le défi consommé est noté (login_attempts, purgé comme les autres essais).
 * Le reste de la défense est ailleurs : plafond d'inscriptions par adresse
 * réseau, confirmation du courriel et, si elle est activée, validation par un
 * administrateur.
 */
final class RegistrationChallenge
{
    public const BUCKET_USED = 'register_challenge_used';
    public const BUCKET_ISSUED_IP = 'register_challenge_ip';
    /** Inscriptions abouties de tout le site (sujet unique). */
    public const BUCKET_REGISTER_ALL = 'register_all';
    private const SUJET_SITE = 'site';

    /** Durée de validité d'un défi (secondes). */
    public const TTL = 1800;
    /** Défis remis par adresse réseau et par heure. */
    public const MAX_PAR_IP = 40;
    private const HEURE = 3600;
    private const BITS_MIN = 8;
    private const BITS_PLAFOND = 30;

    public function __construct(
        private readonly RateLimiter $limiteur,
        private readonly BlindIndex $blindIndex,
        private readonly Clock $clock,
        private readonly int $bitsDeBase = 20,
        private readonly int $bitsMax = 24,
        private readonly int $delaiMinimal = 4,
        private readonly int $seuilSite = 30,
    ) {
    }

    /**
     * Nouveau défi pour cette adresse réseau.
     *
     * @return array{challenge: string, difficulty: int, minDelay: int, expiresIn: int}
     */
    public function issue(string $ip): array
    {
        if (!$this->limiteur->reserve(self::BUCKET_ISSUED_IP, $ip, self::MAX_PAR_IP, self::HEURE)) {
            throw ApiException::tooManyRequests(self::HEURE, 'Trop de demandes depuis cette adresse réseau. Réessayez plus tard.');
        }
        $bits = $this->difficulty($ip);
        $corps = sprintf('v1.%d.%d.%s', $this->clock->now()->getTimestamp(), $bits, bin2hex(random_bytes(16)));
        return [
            'challenge' => $corps . '.' . $this->signature($corps, $ip),
            'difficulty' => $bits,
            'minDelay' => $this->delaiMinimal,
            'expiresIn' => self::TTL,
        ];
    }

    /**
     * Difficulté (bits à zéro exigés) : base, +1 par inscription de cette
     * adresse réseau dans l'heure (4 au plus), +2 quand le site entier reçoit
     * plus d'inscriptions que d'ordinaire, +2 encore au triple.
     */
    public function difficulty(string $ip): int
    {
        $bits = $this->bitsDeBase + min(4, $this->limiteur->count('register_ip', $ip, self::HEURE));
        $site = $this->limiteur->count(self::BUCKET_REGISTER_ALL, self::SUJET_SITE, self::HEURE);
        if ($this->seuilSite > 0) {
            $bits += ($site >= $this->seuilSite ? 2 : 0) + ($site >= 3 * $this->seuilSite ? 2 : 0);
        }
        return max(self::BITS_MIN, min($bits, max($this->bitsDeBase, min($this->bitsMax, self::BITS_PLAFOND))));
    }

    /**
     * Vérifie le défi et sa solution, puis le consomme (usage unique). Rend
     * l'âge du défi en secondes (temps passé sur le formulaire, pour le pré-tri).
     * Toute anomalie donne la même erreur 422 challenge_invalid : la page
     * demande un nouveau défi et recommence.
     */
    public function verify(?string $defi, ?string $solution, string $ip): int
    {
        if ($defi === null || $solution === null || $defi === '' || $solution === '') {
            throw new ApiException(422, 'challenge_required', 'Vérification anti-robot manquante : rechargez la page puis réessayez.');
        }
        $parties = explode('.', $defi);
        if (
            count($parties) !== 5 || $parties[0] !== 'v1'
            || !ctype_digit($parties[1]) || strlen($parties[1]) > 12
            || !ctype_digit($parties[2]) || strlen($parties[2]) > 2
            || preg_match('/^[0-9a-f]{32}$/', $parties[3]) !== 1
            || preg_match('/^[0-9a-f]{64}$/', $parties[4]) !== 1
            || preg_match('/^[0-9]{1,20}$/', $solution) !== 1
        ) {
            throw self::invalide();
        }
        $corps = implode('.', array_slice($parties, 0, 4));
        if (!hash_equals($this->signature($corps, $ip), $parties[4])) {
            // Défi fabriqué, modifié, ou demandé depuis un autre réseau.
            throw self::invalide();
        }
        $age = $this->clock->now()->getTimestamp() - (int) $parties[1];
        if ($age < $this->delaiMinimal || $age > self::TTL) {
            throw self::invalide();
        }
        if (!self::aAssezDeZeros(hash('sha256', $defi . ':' . $solution, true), (int) $parties[2])) {
            throw self::invalide();
        }
        // Compté PUIS vérifié : deux envois simultanés du même défi ne passent pas ensemble.
        if (!$this->limiteur->reserve(self::BUCKET_USED, $parties[3], 1, self::TTL + 60)) {
            throw self::invalide();
        }
        return $age;
    }

    /** Le site reçoit-il plus d'inscriptions que d'ordinaire (seuil de la dernière heure) ? */
    public function isSiteBusy(): bool
    {
        return $this->seuilSite > 0
            && $this->limiteur->count(self::BUCKET_REGISTER_ALL, self::SUJET_SITE, self::HEURE) >= $this->seuilSite;
    }

    /** Note une inscription aboutie (pression sur tout le site). */
    public function recordRegistration(): void
    {
        $this->limiteur->hit(self::BUCKET_REGISTER_ALL, self::SUJET_SITE);
    }

    /** Vrai si l'empreinte (binaire) commence par au moins $bits bits à zéro. */
    public static function aAssezDeZeros(string $empreinte, int $bits): bool
    {
        $octets = intdiv($bits, 8);
        if (strlen($empreinte) < $octets + 1) {
            return false;
        }
        for ($i = 0; $i < $octets; $i++) {
            if ($empreinte[$i] !== "\0") {
                return false;
            }
        }
        $reste = $bits % 8;
        return $reste === 0 || (ord($empreinte[$octets]) >> (8 - $reste)) === 0;
    }

    private function signature(string $corps, string $ip): string
    {
        return $this->blindIndex->compute('register_challenge', $corps . '|' . RateLimiter::reseau($ip));
    }

    private static function invalide(): ApiException
    {
        return new ApiException(422, 'challenge_invalid', 'Vérification anti-robot expirée ou invalide : réessayez.');
    }
}
