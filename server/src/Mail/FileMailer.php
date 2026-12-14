<?php

declare(strict_types=1);

namespace VetNutri\Mail;

/**
 * Écrit chaque courriel dans un fichier texte d'un dossier, sans l'envoyer
 * (serveur de test sans boîte aux lettres : on y lit les liens de
 * vérification et de réinitialisation). Jamais en production : ces fichiers
 * contiennent des jetons valides. Le dossier doit être HORS de la racine web.
 */
final class FileMailer implements Mailer
{
    /**
     * @param string|null $racineWeb dossier public/ : le dossier des courriels ne doit pas s'y trouver
     * @param bool $production vrai en production : le transport est refusé
     */
    public function __construct(private readonly string $directory, ?string $racineWeb = null, bool $production = false)
    {
        if (trim($directory) === '') {
            throw new \InvalidArgumentException("Transport 'file' : mail.directory doit être renseigné.");
        }
        if ($production) {
            throw new \InvalidArgumentException("Transport 'file' refusé en production : ses fichiers contiennent des jetons valides.");
        }
        if ($racineWeb !== null && self::estSous($directory, $racineWeb)) {
            throw new \InvalidArgumentException("Transport 'file' : mail.directory ne doit pas être dans la racine web (public/).");
        }
    }

    /** Vrai si $chemin (existant ou non) est $racine ou l'un de ses sous-dossiers. */
    private static function estSous(string $chemin, string $racine): bool
    {
        $racine = realpath($racine);
        if ($racine === false) {
            return false;
        }
        // Remonte jusqu'au premier dossier existant : le dossier des courriels est créé à l'envoi.
        $reste = '';
        $courant = $chemin;
        while (($reel = realpath($courant)) === false) {
            $parent = dirname($courant);
            if ($parent === $courant) {
                return false;
            }
            $reste = DIRECTORY_SEPARATOR . basename($courant) . $reste;
            $courant = $parent;
        }
        $complet = rtrim($reel, DIRECTORY_SEPARATOR) . $reste;
        return $complet === $racine || str_starts_with($complet, $racine . DIRECTORY_SEPARATOR);
    }

    public function send(Message $message): void
    {
        if (!is_dir($this->directory) && !@mkdir($this->directory, 0700, true) && !is_dir($this->directory)) {
            throw new \RuntimeException('Dossier des courriels impossible à créer.');
        }
        $nom = sprintf('%s-%s.txt', gmdate('Ymd\THis\Z'), bin2hex(random_bytes(4)));
        $contenu = "To: {$message->to}\nSubject: {$message->subject}\n\n{$message->body}\n";
        $chemin = $this->directory . DIRECTORY_SEPARATOR . $nom;
        if (file_put_contents($chemin, $contenu, LOCK_EX) === false) {
            throw new \RuntimeException('Courriel impossible à écrire.');
        }
        @chmod($chemin, 0600);
    }
}
