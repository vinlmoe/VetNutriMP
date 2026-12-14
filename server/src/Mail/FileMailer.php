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
    public function __construct(private readonly string $directory)
    {
        if (trim($directory) === '') {
            throw new \InvalidArgumentException("Transport 'file' : mail.directory doit être renseigné.");
        }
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
