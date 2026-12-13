<?php

declare(strict_types=1);

namespace VetNutri\Mail;

/**
 * Textes des courriels (français). Les liens pointent vers le site
 * (base_url) ; le jeton est placé dans le fragment (#jeton=…), que le
 * navigateur n'envoie pas au serveur : il n'apparaît dans aucun journal
 * d'accès. La page lit le fragment et appelle l'API.
 *
 * Nom du destinataire : null donne « Bonjour, ». Le courriel de confirmation
 * d'adresse n'en met jamais : il part vers une adresse dont rien ne prouve
 * encore qu'elle appartient à la personne qui a saisi le nom.
 */
final class MailTemplates
{
    private const SIGNATURE = "\n\n-- \nVetNutri\nCe message est envoyé automatiquement, merci de ne pas y répondre.\n";

    public function __construct(private readonly string $baseUrl)
    {
    }

    public function emailVerification(string $to, string $jeton): Message
    {
        return new Message($to, 'Confirmez votre adresse — VetNutri', sprintf(
            "%s\n\nPour confirmer votre adresse et finaliser votre inscription à VetNutri, ouvrez ce lien (valable 48 heures) :\n\n%s\n\nSi vous n'êtes pas à l'origine de cette inscription, ignorez ce message : le compte sera supprimé automatiquement.",
            self::salutation(null),
            $this->lien('/confirmer-adresse', $jeton)
        ) . self::SIGNATURE);
    }

    /** Envoyé quand quelqu'un tente de s'inscrire avec une adresse déjà enregistrée. */
    public function accountAlreadyExists(string $to, ?string $nom): Message
    {
        return new Message($to, 'Tentative d\'inscription avec votre adresse — VetNutri', sprintf(
            "%s\n\nUne inscription à VetNutri vient d'être demandée avec votre adresse, qui correspond déjà à un compte.\n\nSi c'est vous, connectez-vous avec votre mot de passe ou utilisez « Mot de passe oublié » :\n\n%s\n\nSinon, vous pouvez ignorer ce message : votre compte n'a pas été modifié.",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    public function passwordReset(string $to, ?string $nom, string $jeton): Message
    {
        return new Message($to, 'Réinitialisation du mot de passe — VetNutri', sprintf(
            "%s\n\nPour choisir un nouveau mot de passe, ouvrez ce lien (valable 1 heure, utilisable une seule fois) :\n\n%s\n\nToutes vos sessions ouvertes seront fermées. Si vous n'avez rien demandé, ignorez ce message.",
            self::salutation($nom),
            $this->lien('/nouveau-mot-de-passe', $jeton)
        ) . self::SIGNATURE);
    }

    public function accountValidated(string $to, ?string $nom): Message
    {
        return new Message($to, 'Votre compte est validé — VetNutri', sprintf(
            "%s\n\nVotre compte VetNutri a été validé. Vous pouvez vous connecter :\n\n%s",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    public function accountRefused(string $to, ?string $nom, string $motif): Message
    {
        return new Message($to, 'Votre inscription n\'a pas été validée — VetNutri', sprintf(
            "%s\n\nVotre demande d'inscription à VetNutri n'a pas été validée.\n\nMotif : %s",
            self::salutation($nom),
            $motif
        ) . self::SIGNATURE);
    }

    public function passwordChanged(string $to, ?string $nom): Message
    {
        return new Message($to, 'Mot de passe modifié — VetNutri', sprintf(
            "%s\n\nLe mot de passe de votre compte VetNutri vient d'être modifié et toutes vos sessions ont été fermées.\n\nSi vous n'êtes pas à l'origine de ce changement, utilisez « Mot de passe oublié » sans attendre :\n\n%s",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    /** Courriel d'information : double authentification activée. */
    public function totpEnabled(string $to, ?string $nom): Message
    {
        return new Message($to, 'Double authentification activée — VetNutri', sprintf(
            "%s\n\nLa double authentification vient d'être activée sur votre compte VetNutri : chaque connexion demandera désormais un code de votre application d'authentification.\n\nSi vous n'êtes pas à l'origine de ce changement, changez votre mot de passe (« Mot de passe oublié ») et prévenez l'administrateur du site :\n\n%s",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    /** Courriel d'information : double authentification désactivée par le titulaire. */
    public function totpDisabled(string $to, ?string $nom): Message
    {
        return new Message($to, 'Double authentification désactivée — VetNutri', sprintf(
            "%s\n\nLa double authentification vient d'être désactivée sur votre compte VetNutri.\n\nSi vous n'êtes pas à l'origine de ce changement, changez votre mot de passe sans attendre (« Mot de passe oublié ») :\n\n%s",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    /** Courriel d'information : double authentification réinitialisée par un administrateur. */
    public function totpReset(string $to, ?string $nom): Message
    {
        return new Message($to, 'Double authentification réinitialisée — VetNutri', sprintf(
            "%s\n\nUn administrateur de VetNutri a réinitialisé la double authentification de votre compte, et vos sessions ont été fermées. Vous vous connectez désormais avec votre seul mot de passe ; vous pouvez réactiver la double authentification dans votre profil.\n\nSi vous n'avez rien demandé, changez votre mot de passe (« Mot de passe oublié ») :\n\n%s",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    private static function salutation(?string $nom): string
    {
        return $nom === null || $nom === '' ? 'Bonjour,' : 'Bonjour ' . $nom . ',';
    }

    private function lien(string $chemin, string $jeton): string
    {
        return $this->baseUrl . $chemin . '#jeton=' . rawurlencode($jeton);
    }
}
