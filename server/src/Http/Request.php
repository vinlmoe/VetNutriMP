<?php

declare(strict_types=1);

namespace VetNutri\Http;

use VetNutri\Auth\Session;
use VetNutri\User\User;

/**
 * Requête HTTP. Construite depuis les superglobales (production) ou à la main
 * (tests). Le Kernel y attache les paramètres de route, la session et
 * l'utilisateur connecté : un contrôleur ne lit jamais l'identité ailleurs.
 */
final class Request
{
    /** @var array<string, string> en-têtes, noms en minuscules */
    private array $headers = [];

    /** @var array<string, string> */
    private array $params = [];

    private ?Session $session = null;
    private ?User $user = null;

    /** @var array<string, mixed>|null */
    private ?array $json = null;

    /**
     * @param array<string, mixed> $query
     * @param array<string, string> $headers
     * @param array<string, string> $cookies
     */
    public function __construct(
        private readonly string $method,
        private readonly string $path,
        private readonly array $query = [],
        array $headers = [],
        private readonly string $body = '',
        private readonly array $cookies = [],
        private readonly string $ip = '',
    ) {
        foreach ($headers as $nom => $valeur) {
            $this->headers[strtolower($nom)] = $valeur;
        }
    }

    /**
     * @param string|null $enTeteProxy en-tête portant la chaîne des IP (ex. X-Forwarded-For) ; null : REMOTE_ADDR
     * @param list<string> $mandataires IP ou plages CIDR des mandataires de confiance (voir ipCliente())
     * @param int|null $corpsMax taille maximale lue du corps : au-delà, le corps n'est pas lu en entier
     *                           (Kernel répond 413) ; null : sans limite
     */
    public static function fromGlobals(?string $enTeteProxy = null, array $mandataires = [], ?int $corpsMax = null): self
    {
        $headers = [];
        foreach ($_SERVER as $cle => $valeur) {
            if (str_starts_with($cle, 'HTTP_')) {
                $headers[str_replace('_', '-', strtolower(substr($cle, 5)))] = (string) $valeur;
            }
        }
        foreach (['CONTENT_TYPE' => 'content-type', 'CONTENT_LENGTH' => 'content-length'] as $cle => $nom) {
            if (isset($_SERVER[$cle])) {
                $headers[$nom] = (string) $_SERVER[$cle];
            }
        }
        $chemin = parse_url((string) ($_SERVER['REQUEST_URI'] ?? '/'), PHP_URL_PATH);
        $ip = self::ipCliente(
            (string) ($_SERVER['REMOTE_ADDR'] ?? ''),
            $enTeteProxy !== null && $enTeteProxy !== '' ? ($headers[strtolower($enTeteProxy)] ?? null) : null,
            $mandataires,
        );
        $cookies = [];
        foreach ($_COOKIE as $nom => $valeur) {
            if (is_string($valeur)) {
                $cookies[(string) $nom] = $valeur;
            }
        }
        return new self(
            strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? 'GET')),
            is_string($chemin) && $chemin !== '' ? $chemin : '/',
            $_GET,
            $headers,
            self::lireCorps($headers['content-length'] ?? null, $corpsMax),
            $cookies,
            $ip,
        );
    }

    /**
     * Corps de la requête, lu au plus jusqu'à $corpsMax + 1 octets (de quoi
     * savoir qu'il dépasse la limite sans le charger en entier).
     */
    private static function lireCorps(?string $longueurAnnoncee, ?int $corpsMax): string
    {
        if ($corpsMax === null) {
            return (string) file_get_contents('php://input');
        }
        if ($longueurAnnoncee !== null && ctype_digit($longueurAnnoncee) && (strlen($longueurAnnoncee) > 18 || (int) $longueurAnnoncee > $corpsMax)) {
            return '';
        }
        return (string) file_get_contents('php://input', false, null, 0, $corpsMax + 1);
    }

    /**
     * IP du client pour la limitation des tentatives.
     *
     * L'en-tête du mandataire n'est lu que si la connexion vient d'un
     * mandataire de confiance (REMOTE_ADDR dans $mandataires) : sinon le
     * client l'écrirait lui-même. La liste « client, mandataire1, … » est
     * remontée de droite à gauche (chaque mandataire AJOUTE l'adresse de son
     * correspondant en fin de liste) ; la première adresse qui n'est pas un
     * mandataire de confiance est celle du client. Les valeurs de gauche,
     * fournies par le client, ne sont jamais retenues.
     *
     * @param list<string> $mandataires IP ou plages CIDR (« 10.0.0.0/8 », « 2001:db8::/32 »)
     */
    public static function ipCliente(string $remoteAddr, ?string $valeurEnTete, array $mandataires): string
    {
        if ($valeurEnTete === null || $mandataires === [] || !self::estMandataire($remoteAddr, $mandataires)) {
            return $remoteAddr;
        }
        $ip = $remoteAddr;
        foreach (array_reverse(explode(',', $valeurEnTete)) as $valeur) {
            $valeur = trim($valeur);
            if (filter_var($valeur, FILTER_VALIDATE_IP) === false) {
                // Valeur illisible : on s'arrête au dernier maillon sûr.
                break;
            }
            $ip = $valeur;
            if (!self::estMandataire($valeur, $mandataires)) {
                break;
            }
        }
        return $ip;
    }

    /** @param list<string> $mandataires */
    private static function estMandataire(string $ip, array $mandataires): bool
    {
        if (filter_var($ip, FILTER_VALIDATE_IP) === false) {
            return false;
        }
        $binaire = (string) inet_pton($ip);
        foreach ($mandataires as $plage) {
            [$reseau, $bits] = array_pad(explode('/', trim((string) $plage), 2), 2, null);
            if (filter_var($reseau, FILTER_VALIDATE_IP) === false) {
                continue;
            }
            $reseauBinaire = (string) inet_pton((string) $reseau);
            if (strlen($reseauBinaire) !== strlen($binaire)) {
                continue;
            }
            if ($bits !== null && !ctype_digit($bits)) {
                continue;
            }
            $bits = $bits === null ? strlen($binaire) * 8 : (int) $bits;
            if ($bits > strlen($binaire) * 8) {
                continue;
            }
            $octets = intdiv($bits, 8);
            $reste = $bits % 8;
            if (substr($binaire, 0, $octets) !== substr($reseauBinaire, 0, $octets)) {
                continue;
            }
            if ($reste !== 0) {
                $masque = (0xFF << (8 - $reste)) & 0xFF;
                if ((ord($binaire[$octets]) & $masque) !== (ord($reseauBinaire[$octets]) & $masque)) {
                    continue;
                }
            }
            return true;
        }
        return false;
    }

    public function method(): string
    {
        return $this->method;
    }

    public function path(): string
    {
        return $this->path;
    }

    public function ip(): string
    {
        return $this->ip;
    }

    public function header(string $nom): ?string
    {
        return $this->headers[strtolower($nom)] ?? null;
    }

    public function cookie(string $nom): ?string
    {
        return $this->cookies[$nom] ?? null;
    }

    public function body(): string
    {
        return $this->body;
    }

    /** Paramètre de la chaîne de requête (?status=…), chaîne ou null. */
    public function query(string $nom): ?string
    {
        $valeur = $this->query[$nom] ?? null;
        return is_scalar($valeur) ? (string) $valeur : null;
    }

    /** Paramètre de route ({id} dans le motif). */
    public function param(string $nom): string
    {
        return $this->params[$nom] ?? '';
    }

    /** @return array<string, string> */
    public function params(): array
    {
        return $this->params;
    }

    /**
     * Champs d'un formulaire posté (application/x-www-form-urlencoded) : retour d'un fournisseur
     * d'identité. Valeurs non textuelles ignorées.
     *
     * @return array<string, string>
     */
    public function form(): array
    {
        $type = strtolower(trim(explode(';', (string) $this->header('Content-Type'))[0]));
        if ($type !== 'application/x-www-form-urlencoded') {
            return [];
        }
        parse_str($this->body, $champs);
        return array_filter($champs, static fn (mixed $v, mixed $k): bool => is_string($v) && is_string($k), ARRAY_FILTER_USE_BOTH);
    }

    /**
     * Corps JSON décodé (objet). Corps vide : tableau vide. Corps invalide : 400.
     *
     * @return array<string, mixed>
     */
    public function json(): array
    {
        if ($this->json !== null) {
            return $this->json;
        }
        if (trim($this->body) === '') {
            return $this->json = [];
        }
        try {
            $valeur = json_decode($this->body, true, 64, JSON_THROW_ON_ERROR);
        } catch (\JsonException) {
            throw ApiException::badRequest('invalid_json', 'Le corps de la requête n\'est pas un JSON valide.');
        }
        if (!is_array($valeur) || (array_is_list($valeur) && $valeur !== [])) {
            throw ApiException::badRequest('invalid_json', 'Le corps de la requête doit être un objet JSON.');
        }
        return $this->json = $valeur;
    }

    /**
     * Champ texte du corps JSON, espaces de bord retirés.
     * Obligatoire et absent/vide, trop long ou de mauvais type : 422 validation_error.
     */
    public function string(string $champ, bool $obligatoire = true, int $longueurMax = 1000): ?string
    {
        $valeur = $this->json()[$champ] ?? null;
        if ($valeur === null || (is_string($valeur) && trim($valeur) === '')) {
            if ($obligatoire) {
                throw ApiException::validation(sprintf('Le champ « %s » est obligatoire.', $champ), $champ);
            }
            return null;
        }
        if (!is_string($valeur)) {
            throw ApiException::validation(sprintf('Le champ « %s » doit être un texte.', $champ), $champ);
        }
        $valeur = trim($valeur);
        if (mb_strlen($valeur) > $longueurMax) {
            throw ApiException::validation(sprintf('Le champ « %s » est trop long (%d caractères au plus).', $champ, $longueurMax), $champ);
        }
        return $valeur;
    }

    /** Texte du corps JSON pris tel quel (mot de passe : pas de trim). */
    public function rawString(string $champ, bool $obligatoire = true, int $longueurMax = 4096): ?string
    {
        $valeur = $this->json()[$champ] ?? null;
        if ($valeur === null || $valeur === '') {
            if ($obligatoire) {
                throw ApiException::validation(sprintf('Le champ « %s » est obligatoire.', $champ), $champ);
            }
            return null;
        }
        if (!is_string($valeur) || strlen($valeur) > $longueurMax) {
            throw ApiException::validation(sprintf('Le champ « %s » est invalide.', $champ), $champ);
        }
        return $valeur;
    }

    public function int(string $champ, bool $obligatoire = true, ?int $min = null, ?int $max = null): ?int
    {
        $valeur = $this->json()[$champ] ?? null;
        if ($valeur === null) {
            if ($obligatoire) {
                throw ApiException::validation(sprintf('Le champ « %s » est obligatoire.', $champ), $champ);
            }
            return null;
        }
        if (!is_int($valeur) || ($min !== null && $valeur < $min) || ($max !== null && $valeur > $max)) {
            throw ApiException::validation(sprintf('Le champ « %s » doit être un entier valide.', $champ), $champ);
        }
        return $valeur;
    }

    /**
     * Valeur parmi une liste fermée.
     *
     * @param list<string> $permises
     */
    public function enum(string $champ, array $permises, bool $obligatoire = true): ?string
    {
        $valeur = $this->string($champ, $obligatoire, 64);
        if ($valeur !== null && !in_array($valeur, $permises, true)) {
            throw ApiException::validation(sprintf('Valeur non permise pour « %s ».', $champ), $champ);
        }
        return $valeur;
    }

    // --- Attributs posés par le Kernel -------------------------------------

    /** @param array<string, string> $params */
    public function withRouting(array $params, ?Session $session, ?User $user): self
    {
        $copie = clone $this;
        $copie->params = $params;
        $copie->session = $session;
        $copie->user = $user;
        return $copie;
    }

    public function session(): ?Session
    {
        return $this->session;
    }

    public function user(): ?User
    {
        return $this->user;
    }

    /** Utilisateur connecté ; 401 si aucun (routes publiques qui l'exigent malgré tout). */
    public function requireUser(): User
    {
        return $this->user ?? throw ApiException::unauthorized();
    }

    public function requireSession(): Session
    {
        return $this->session ?? throw ApiException::unauthorized();
    }
}
