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

    /** À la nouvelle adresse : rien ne prouve encore à qui elle est, donc aucun nom. */
    public function emailChangeConfirm(string $to, string $jeton): Message
    {
        return new Message($to, 'Confirmez votre nouvelle adresse — VetNutri', self::salutation(null) . sprintf(
            "\n\nCette adresse vient d'être demandée comme adresse de connexion d'un compte VetNutri. Pour la confirmer, ouvrez ce lien (valable %d heures) :\n\n%s\n\nToutes les sessions du compte seront fermées : reconnectez-vous ensuite avec cette adresse.\n\nSi vous n'avez rien demandé, ignorez ce message : rien ne changera.",
            \VetNutri\User\EmailChanges::DUREE_HEURES,
            $this->lien('/confirmer-changement', $jeton)
        ) . self::SIGNATURE);
    }

    /** L'adresse demandée a déjà un compte : dit seulement ici, jamais au demandeur. */
    public function emailChangeTaken(string $to): Message
    {
        return new Message($to, 'Adresse déjà utilisée — VetNutri', self::salutation(null)
            . "\n\nUn compte VetNutri a demandé à utiliser cette adresse pour se connecter, mais elle appartient déjà à un compte : rien n'a changé.\n\nSi c'est vous, connectez-vous avec cette adresse, ou supprimez d'abord le compte qui l'utilise :\n\n"
            . $this->baseUrl . "/connexion\n\nSinon, ignorez ce message." . self::SIGNATURE);
    }

    /** À l'adresse actuelle, dès la demande : le titulaire peut encore l'arrêter. */
    public function emailChangeRequested(string $to, ?string $nom): Message
    {
        return new Message($to, 'Changement d\'adresse demandé — VetNutri', self::salutation($nom)
            . "\n\nUne nouvelle adresse de connexion vient d'être demandée pour votre compte VetNutri. Elle remplacera celle-ci quand le lien envoyé à la nouvelle adresse aura été ouvert.\n\nSi ce n'est pas vous, changez votre mot de passe sans attendre (« Mot de passe oublié ») : la demande est alors annulée et toutes les sessions sont fermées.\n\n"
            . $this->baseUrl . '/connexion' . self::SIGNATURE);
    }

    /** À l'ancienne adresse, une fois le changement fait. */
    public function emailChanged(string $to, ?string $nom): Message
    {
        return new Message($to, 'Adresse de connexion modifiée — VetNutri', self::salutation($nom)
            . "\n\nVotre compte VetNutri ne se connecte plus avec cette adresse : la nouvelle vient d'être confirmée, et toutes les sessions ont été fermées.\n\nSi vous n'êtes pas à l'origine de ce changement, prévenez sans attendre l'administrateur de VetNutri, à l'adresse de contact indiquée dans la politique de confidentialité :\n\n"
            . $this->baseUrl . '/confidentialite.html' . self::SIGNATURE);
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
    public function accountDeleted(string $to, ?string $nom): Message
    {
        return new Message($to, 'Compte supprimé — VetNutri', sprintf(
            "%s\n\nVotre compte VetNutri vient d'être supprimé à votre demande, avec votre espace personnel et ses données. Les cliniques et écoles dont vous étiez membre gardent leurs données ; votre nom n'y figure plus comme auteur des modifications.\n\nLes sauvegardes du service sont effacées au fil de leur rotation (voir la politique de confidentialité) :\n\n%s\n\nSi vous n'êtes pas à l'origine de cette suppression, répondez à l'adresse de contact indiquée dans cette politique.",
            self::salutation($nom),
            $this->baseUrl . '/confidentialite.html'
        ) . self::SIGNATURE);
    }

    /** Nom d'un expéditeur pour un courriel envoyé à un tiers sans compte (voir caseInvitation). */
    private static function nomSansMessage(string $nom): string
    {
        $nom = trim((string) preg_replace('/\s+/u', ' ', $nom));
        if ($nom === '' || mb_strlen($nom) > 60 || preg_match('~://|www\.|@|\.[a-z]{2,}(/|$|\s)~iu', $nom) === 1) {
            return 'Un confrère';
        }
        return $nom;
    }

    /** Courriel d'information : un compte Google ou Apple est désormais lié au compte. */
    public function externalIdentityLinked(string $to, ?string $nom, string $fournisseur): Message
    {
        return new Message($to, 'Connexion avec ' . $fournisseur . ' activée — VetNutri', sprintf(
            "%s\n\nVotre compte VetNutri vient d'être relié à votre compte %s, qui utilise la même adresse : vous pouvez désormais vous connecter avec « Continuer avec %s ». Votre mot de passe et votre double authentification restent valables.\n\nSi vous n'êtes pas à l'origine de cette connexion, sécurisez votre compte %s et changez votre mot de passe VetNutri (« Mot de passe oublié ») : ce changement retire la liaison et ferme toutes les sessions. Vous pouvez aussi la retirer dans « Mon compte ».\n\n%s",
            self::salutation($nom),
            $fournisseur,
            $fournisseur,
            $fournisseur,
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    public function appLinked(string $to, ?string $nom): Message
    {
        return new Message($to, 'Application connectée à votre compte — VetNutri', sprintf(
            "%s\n\nUne application VetNutri vient d'être connectée à votre compte depuis votre navigateur, avec le code qu'elle affichait.\n\nSi ce n'est pas vous, changez votre mot de passe (« Mot de passe oublié ») : toutes les sessions sont alors fermées.\n\n%s",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    public function totpReset(string $to, ?string $nom): Message
    {
        return new Message($to, 'Double authentification réinitialisée — VetNutri', sprintf(
            "%s\n\nUn administrateur de VetNutri a réinitialisé la double authentification de votre compte, et vos sessions ont été fermées. Vous vous connectez désormais avec votre seul mot de passe ; vous pouvez réactiver la double authentification dans votre profil.\n\nSi vous n'avez rien demandé, changez votre mot de passe (« Mot de passe oublié ») :\n\n%s",
            self::salutation($nom),
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    /**
     * Changement d'état d'une proposition pour la base partagée, décidé par un
     * administrateur : accepted, refused, needs_info, ou pending (acceptation
     * annulée avant publication). $reponse : réponse de l'administrateur.
     * $nouvelleFiche : la proposition a été retouchée, elle sera publiée sous
     * un nouvel identifiant (la fiche d'origine reste telle quelle).
     */
    public function proposalStatusChanged(string $to, ?string $nom, string $etat, string $fiche, ?string $reponse, bool $nouvelleFiche = false): Message
    {
        [$sujet, $texte] = match ($etat) {
            'accepted' => [
                'Proposition acceptée',
                "Votre proposition pour la base partagée (" . $fiche . ") a été acceptée. Elle sera visible par tous à la prochaine publication de la base partagée ; un courriel vous le confirmera."
                . ($nouvelleFiche
                    ? "\n\nL'administrateur l'a retouchée avant de l'accepter : elle sera publiée comme une nouvelle fiche. Vos rations et consultations déjà faites gardent la fiche d'origine et ses valeurs."
                    : ''),
            ],
            'refused' => ['Proposition refusée', "Votre proposition pour la base partagée (" . $fiche . ") n'a pas été retenue."],
            'needs_info' => [
                'Complément demandé sur votre proposition',
                "L'administrateur demande un complément sur votre proposition pour la base partagée (" . $fiche . "). Vous pouvez la modifier depuis « Mes propositions » ; elle repassera alors en attente.",
            ],
            default => [
                'Proposition remise en attente',
                "L'acceptation de votre proposition pour la base partagée (" . $fiche . ") a été annulée avant sa publication : la proposition est de nouveau en attente d'une décision.",
            ],
        };
        $corps = self::salutation($nom) . "\n\n" . $texte;
        if ($reponse !== null && $reponse !== '') {
            $corps .= "\n\nRéponse de l'administrateur :\n" . $reponse;
        }
        $corps .= "\n\nVos propositions : " . $this->baseUrl . '/mes-propositions';
        return new Message($to, $sujet . ' — VetNutri', $corps . self::SIGNATURE);
    }

    /** Proposition acceptée publiée dans une version de la base partagée. */
    public function proposalPublished(string $to, ?string $nom, string $fiche, int $version): Message
    {
        return new Message($to, 'Proposition publiée dans la base partagée — VetNutri', sprintf(
            "%s\n\nVotre proposition (%s) est publiée dans la version %d de la base partagée. Les applications la recevront à leur prochaine mise à jour de la base partagée.\n\nVos propositions : %s",
            self::salutation($nom),
            $fiche,
            $version,
            $this->baseUrl . '/mes-propositions'
        ) . self::SIGNATURE);
    }

    /**
     * Invitation de l'espace personnel du destinataire dans un groupe de
     * partage des bases personnelles (aliments, référentiels).
     */
    public function catalogGroupInvitation(string $to, ?string $nom, string $groupe, string $invitant): Message
    {
        return new Message($to, 'Invitation dans un groupe de partage — VetNutri', sprintf(
            "%s\n\n%s vous invite dans le groupe « %s » pour partager des aliments et des référentiels personnels.\n\nLes membres d'un groupe voient, en lecture seule, ce que chacun choisit d'y partager ; vous ne partagez rien tant que vous ne l'avez pas décidé. Pour accepter ou refuser l'invitation :\n\n%s\n\nSi vous ne connaissez pas cette personne, refusez l'invitation ou ignorez ce message.",
            self::salutation($nom),
            $invitant,
            $groupe,
            $this->baseUrl . '/groupes'
        ) . self::SIGNATURE);
    }

    public function workspaceRequestAccepted(string $to, ?string $nom, string $organisation): Message
    {
        return new Message($to, 'Votre organisation est créée — VetNutri', sprintf(
            "%s\n\nVotre demande de création de l'organisation « %s » a été acceptée. Vous en êtes responsable : elle apparaît dans la liste de vos espaces à la prochaine connexion.\n\n%s",
            self::salutation($nom),
            $organisation,
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    public function workspaceRequestRefused(string $to, ?string $nom, string $organisation, string $motif): Message
    {
        return new Message($to, 'Votre demande d\'organisation n\'a pas été acceptée — VetNutri', sprintf(
            "%s\n\nVotre demande de création de l'organisation « %s » n'a pas été acceptée.\n\nMotif : %s",
            self::salutation($nom),
            $organisation,
            $motif
        ) . self::SIGNATURE);
    }

    /**
     * Clé d'invitation envoyée par le responsable d'une clinique ou d'une école. Les noms (saisis
     * par des comptes) ne doivent pas casser l'en-tête du sujet.
     */
    public function workspaceInvitation(string $to, string $organisation, string $invitant, string $cle, string $expiration): Message
    {
        $sujet = trim((string) preg_replace('/[\r\n]+/', ' ', $organisation));
        return new Message($to, 'Invitation à rejoindre ' . $sujet . ' — VetNutri', sprintf(
            "Bonjour,\n\n%s vous invite à rejoindre « %s » sur VetNutri, logiciel de nutrition vétérinaire.\n\nVotre clé d'invitation, valable une fois et jusqu'au %s :\n\n    %s\n\nSi vous n'avez pas de compte, inscrivez-vous avec cette clé :\n\n%s\n\nSi vous avez déjà un compte, connectez-vous et saisissez la clé dans Paramètres, « Mon compte », « Rejoindre une organisation ».\n\nSi vous ne connaissez pas cette personne, ignorez ce message.",
            $invitant,
            $organisation,
            $expiration,
            $cle,
            $this->baseUrl . '/#inscription'
        ) . self::SIGNATURE);
    }

    /** Transparence : un administrateur du site est intervenu sur les membres d'une organisation. */
    public function workspaceAdminIntervention(string $to, ?string $nom, string $organisation, string $membre, string $action): Message
    {
        return new Message($to, 'Membres de votre organisation modifiés — VetNutri', sprintf(
            "%s\n\nUn administrateur du site est intervenu sur les membres de « %s » : %s (%s).\n\nCette action figure dans le journal de l'organisation, que ses responsables peuvent lire. Si elle vous surprend, vérifiez la liste des membres :\n\n%s",
            self::salutation($nom),
            $organisation,
            $action,
            $membre,
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    /** Responsable retiré ou rétrogradé peu avant la demande : il ne peut plus annuler lui-même. */
    public function workspaceClosingFormerManager(string $to, ?string $nom, string $organisation, string $demandeur, string $date): Message
    {
        return new Message($to, 'Fermeture d\'une organisation dont vous étiez responsable — VetNutri', self::salutation($nom) . sprintf(
            "\n\n%s a demandé la fermeture de « %s » sur VetNutri, dont vous étiez responsable il y a peu. Le %s, l'espace et tout son contenu seront effacés définitivement.\n\nSi cette fermeture n'est pas normale, prévenez sans attendre un responsable de l'organisation ou l'administrateur de VetNutri.",
            $demandeur,
            $organisation,
            $date
        ) . self::SIGNATURE);
    }

    /** Rôle de responsable retiré par un autre responsable. $retire : retiré de l'espace. */
    public function managerRemoved(string $to, ?string $nom, string $organisation, string $auteur, bool $retire): Message
    {
        return new Message($to, 'Vous n\'êtes plus responsable d\'une organisation — VetNutri', self::salutation($nom) . sprintf(
            "\n\n%s %s « %s » sur VetNutri.\n\nSi ce changement n'est pas normal, prévenez un autre responsable de l'organisation ou l'administrateur de VetNutri.",
            $auteur,
            $retire ? 'vous a retiré de l\'organisation' : 'a changé votre rôle : vous n\'êtes plus responsable de',
            $organisation
        ) . self::SIGNATURE);
    }

    /** L'organisation est transmise : le nouveau responsable, puis les autres responsables ($nouveau : son nom). */
    public function workspaceTransferred(string $to, ?string $nom, string $organisation, string $auteur, ?string $nouveau): Message
    {
        return new Message($to, 'Organisation transmise — VetNutri', self::salutation($nom) . sprintf(
            "\n\n%s %s « %s » sur VetNutri.\n\nLes responsables gèrent les membres, les invitations, la sécurité et la fermeture de l'organisation, dans « Organisation » :\n\n%s\n\nSi ce changement n'est pas normal, prévenez un autre responsable de l'organisation ou l'administrateur de VetNutri.",
            $auteur,
            $nouveau === null ? 'vous a transmis la responsabilité de' : 'a transmis à ' . $nouveau . ' la responsabilité de',
            $organisation,
            $this->baseUrl . '/connexion'
        ) . self::SIGNATURE);
    }

    public function workspaceClosingBlocked(string $to, ?string $nom, string $organisation): Message
    {
        return new Message($to, 'Fermeture en attente — VetNutri', self::salutation($nom) . sprintf(
            "\n\n« %s » n'a pas pu être effacée à la date prévue : des fiches qu'elle partage sont encore citées par d'autres espaces, ou elle est seule responsable d'un groupe de partage. L'espace reste utilisable.\n\nUne fois l'obstacle levé, vous recevrez un nouveau rappel avant l'effacement. Vous pouvez aussi annuler la fermeture dans « Organisation », « Vue d'ensemble ».",
            $organisation
        ) . self::SIGNATURE);
    }

    public function workspaceClosing(string $to, ?string $nom, string $organisation, string $demandeur, string $date): Message
    {
        return new Message($to, 'Fermeture d\'une organisation — VetNutri', self::salutation($nom) . sprintf(
            "\n\n%s a demandé la fermeture de « %s » sur VetNutri. Le %s, l'espace et tout son contenu (dossiers, consultations, rations, examens, copies et notes) seront effacés définitivement.\n\nJusque-là, rien ne change : un responsable peut exporter les données ou annuler la fermeture dans « Organisation », « Vue d'ensemble ». Votre compte et votre espace personnel ne sont pas concernés.",
            $demandeur,
            $organisation,
            $date
        ) . self::SIGNATURE);
    }

    public function workspaceClosingSoon(string $to, ?string $nom, string $organisation, string $date): Message
    {
        return new Message($to, 'Rappel : effacement proche d\'une organisation — VetNutri', self::salutation($nom) . sprintf(
            "\n\n« %s » et tout son contenu seront effacés définitivement le %s.\n\nPour garder les données, exportez-les ou annulez la fermeture dans « Organisation », « Vue d'ensemble ».",
            $organisation,
            $date
        ) . self::SIGNATURE);
    }

    public function workspaceReopened(string $to, ?string $nom, string $organisation): Message
    {
        return new Message($to, 'Fermeture annulée — VetNutri', self::salutation($nom) . sprintf(
            "\n\nLa fermeture de « %s » a été annulée par un responsable. Rien n'est effacé.",
            $organisation
        ) . self::SIGNATURE);
    }

    public function workspaceErased(string $to, ?string $nom, string $organisation): Message
    {
        return new Message($to, 'Organisation effacée — VetNutri', self::salutation($nom) . sprintf(
            "\n\nComme un responsable l'avait demandé, « %s » et tout son contenu ont été effacés de VetNutri. Votre compte et votre espace personnel restent.",
            $organisation
        ) . self::SIGNATURE);
    }

    public function workspaceTotpRequired(string $to, ?string $nom, string $organisation, string $date): Message
    {
        return new Message($to, 'Double authentification à activer — VetNutri', self::salutation($nom) . sprintf(
            "\n\n« %s » exige maintenant la double authentification de ses membres. Votre compte ne l'a pas encore : à partir du %s, vous n'aurez plus accès à cette organisation tant qu'elle ne sera pas activée.\n\nPour l'activer, ouvrez Paramètres, « Mon compte », « Double authentification » : une application d'authentification sur votre téléphone suffit.\n\n%s",
            $organisation,
            $date,
            $this->baseUrl . '/'
        ) . self::SIGNATURE);
    }

    /** Essai d'envoi lancé depuis l'administration du site. */
    public function mailTest(string $to, ?string $nom): Message
    {
        return new Message($to, 'Essai d\'envoi — VetNutri', sprintf(
            "%s\n\nCe message confirme que le serveur VetNutri envoie bien ses courriels. Vérifiez qu'il n'est pas arrivé dans les indésirables.",
            self::salutation($nom)
        ) . self::SIGNATURE);
    }

    /**
     * Résumé quotidien d'un administrateur : des nombres et des anciennetés, rien qui désigne
     * quelqu'un.
     *
     * @param list<array{code: string, count: int, days: int}> $files
     * @param list<array{code: string, count: int|null}> $alertes
     */
    public function adminDigest(string $to, ?string $nom, array $files, array $alertes): Message
    {
        $texte = self::salutation($nom);
        if ($files !== []) {
            $texte .= "\n\nEn attente sur VetNutri :\n";
            foreach ($files as $f) {
                $texte .= sprintf("\n- %s : %d", self::FILES[$f['code']] ?? $f['code'], $f['count'])
                    . ($f['days'] > 0 ? sprintf(' (le plus ancien depuis %d jour%s)', $f['days'], $f['days'] > 1 ? 's' : '') : '');
            }
        }
        if ($alertes !== []) {
            $texte .= "\n\nLe serveur demande une intervention :\n";
            foreach ($alertes as $a) {
                $texte .= "\n- " . sprintf(self::ALERTES[$a['code']] ?? $a['code'], $a['count'] ?? 0);
            }
        }
        $total = array_sum(array_column($files, 'count')) + count($alertes);
        return new Message(
            $to,
            sprintf('Administration : %d élément%s à traiter — VetNutri', $total, $total > 1 ? 's' : ''),
            $texte . "\n\nTout se traite dans « Mon compte », « Administration du site » :\n\n" . $this->baseUrl
                . "/\n\nCe résumé part une fois par jour, seulement s'il y a quelque chose à faire. Il se coupe dans l'administration du site, onglet « Serveur »."
                . self::SIGNATURE
        );
    }

    private const FILES = [
        'accounts' => 'inscriptions à valider',
        'professionRequests' => 'changements de type de compte',
        'workspaceRequests' => 'créations d\'organisation',
        'proposals' => 'propositions pour la base partagée',
        'catalogChanges' => 'changements de la base partagée à publier',
    ];

    /** Alertes de ServerStatus::alertes ; %d : leur nombre. */
    private const ALERTES = [
        'migrations_pending' => 'migrations de la base à appliquer : %d',
        'cron_never' => 'la tâche planifiée n\'a jamais tourné',
        'cron_late' => 'la tâche planifiée n\'a pas tourné depuis %d heures',
        'debug_on' => 'le mode de mise au point est actif en production',
        'mail_not_sent' => 'les courriels ne partent pas',
        'single_admin' => 'un seul administrateur actif',
        'organisations_without_manager' => 'organisations sans responsable actif : %d',
        'closure_requested' => 'fermetures d\'organisation demandées, à venir : %d',
        'closure_blocked' => 'organisations à effacer, retenues par un obstacle : %d',
        'restore_test_due' => 'essai de restauration de la sauvegarde à faire',
        'disk_low' => 'espace disque bas : %d Mo libres',
    ];

    public function professionDecision(string $to, ?string $nom, bool $accepte): Message
    {
        return new Message($to, 'Votre type de compte — VetNutri', sprintf(
            "%s\n\n%s",
            self::salutation($nom),
            $accepte
                ? 'Le changement de type de compte que vous avez demandé a été accepté. Il apparaît dans « Mon compte ».'
                : 'Le changement de type de compte que vous avez demandé n\'a pas été accepté. Votre compte garde son type actuel.'
        ) . self::SIGNATURE);
    }

    /**
     * Courriels de suivi des cas : ils ne disent rien du cas (ni titre, ni animal, ni contenu),
     * seulement qu'il y a du nouveau, avec le nom du compte qui l'a fait. $urgence : routine,
     * soon (sous 48 heures), urgent, ou null.
     */
    public function caseAddressed(string $to, ?string $nom, string $auteur, ?string $urgence): Message
    {
        $delai = match ($urgence) {
            'urgent' => ' Il est marqué urgent.',
            'soon' => ' Une réponse est souhaitée sous 48 heures.',
            default => '',
        };
        return new Message($to, ($urgence === 'urgent' ? 'Urgent : un' : 'Un') . ' cas vous est adressé — VetNutri', sprintf(
            "%s\n\n%s vous adresse un cas pour avis.%s\n\nIl vous attend dans VetNutri, rubrique « Cas envoyés pour avis » (boîte de réception) :\n\n%s%s",
            self::salutation($nom),
            $auteur,
            $delai,
            $this->baseUrl . '/',
            self::DESABONNEMENT
        ) . self::SIGNATURE);
    }

    public function caseNewMessage(string $to, ?string $nom, string $auteur): Message
    {
        return new Message($to, 'Nouveau message sur un cas — VetNutri', sprintf(
            "%s\n\n%s a écrit sur un cas que vous suivez dans VetNutri :\n\n%s\n\nVous ne recevrez pas d'autre courriel pour ce cas avant de l'avoir ouvert.%s",
            self::salutation($nom),
            $auteur,
            $this->baseUrl . '/',
            self::DESABONNEMENT
        ) . self::SIGNATURE);
    }

    public function caseAdviceGiven(string $to, ?string $nom, string $referent): Message
    {
        return new Message($to, 'Avis rendu sur votre cas — VetNutri', sprintf(
            "%s\n\n%s a rendu son avis sur un cas que vous lui avez envoyé. Retrouvez-le dans VetNutri, rubrique « Cas envoyés pour avis » (envoyés et suivi) :\n\n%s%s",
            self::salutation($nom),
            $referent,
            $this->baseUrl . '/',
            self::DESABONNEMENT
        ) . self::SIGNATURE);
    }

    /** Retour de référé : le destinataire d'un cas en renvoie un à son auteur. */
    public function caseReturned(string $to, ?string $nom, string $referent): Message
    {
        return new Message($to, 'Retour de référé — VetNutri', sprintf(
            "%s\n\n%s vous renvoie un cas en retour de votre demande d'avis. Il vous attend dans VetNutri, rubrique « Cas envoyés pour avis » (boîte de réception) :\n\n%s%s",
            self::salutation($nom),
            $referent,
            $this->baseUrl . '/',
            self::DESABONNEMENT
        ) . self::SIGNATURE);
    }

    /**
     * Invitation à s'inscrire : un compte adresse un cas à une adresse sans compte. Rien du cas,
     * seulement le nom de l'expéditeur.
     */
    public function caseInvitation(string $to, string $auteur, ?string $urgence, int $jours): Message
    {
        $delai = match ($urgence) {
            'urgent' => ' Il est marqué urgent.',
            'soon' => ' Une réponse est souhaitée sous 48 heures.',
            default => '',
        };
        // Ce courriel part du domaine du site vers une adresse sans compte : le nom, saisi
        // librement par l'expéditeur, n'y entre ni dans le sujet ni sous la forme d'un message
        // (adresse web, courriel, phrase longue), sinon il servirait à de l'hameçonnage.
        $auteur = self::nomSansMessage($auteur);
        return new Message($to, 'Un cas vous est adressé pour avis — VetNutri', sprintf(
            "Bonjour,\n\n%s souhaite vous adresser un cas pour avis par VetNutri, logiciel de nutrition vétérinaire.%s\n\nPour le recevoir, créez votre compte avec cette adresse (%s) dans les %d jours, depuis ce lien qui ouvre directement l'inscription :\n\n%s\n\nSelon votre adresse, le compte est actif dès la confirmation de l'adresse, ou après la validation d'un administrateur (souvent dans la journée). Le cas apparaîtra alors dans votre boîte de réception, sans autre démarche.\n\nSi vous ne connaissez pas %s, ignorez ce message : votre adresse sera effacée à l'échéance.",
            $auteur,
            $delai,
            $to,
            $jours,
            $this->baseUrl . '/#inscription',
            $auteur
        ) . self::SIGNATURE);
    }

    private const DESABONNEMENT = "\n\nCes courriels se règlent dans l'écran des cas, onglet « Annuaire ».";

    private static function salutation(?string $nom): string
    {
        return $nom === null || $nom === '' ? 'Bonjour,' : 'Bonjour ' . $nom . ',';
    }

    private function lien(string $chemin, string $jeton): string
    {
        return $this->baseUrl . $chemin . '#jeton=' . rawurlencode($jeton);
    }
}
