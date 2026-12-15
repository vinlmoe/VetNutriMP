<?php

declare(strict_types=1);

namespace VetNutri\Auth;

/**
 * Pré-tri des inscriptions : signaux d'une inscription étrange ou faite par
 * un programme, relevés au moment de l'inscription et montrés à
 * l'administrateur qui valide le compte.
 *
 * Le pré-tri ne refuse rien et ne répond rien à la personne (une réponse
 * différente dirait à un robot ce qui l'a trahi) : il classe. Chaque signal a
 * un poids ; la somme donne un niveau : rien à signaler, à vérifier, suspect.
 * Seuls les CODES des signaux sont gardés (users.signup_flags), jamais la
 * donnée qui les a produits ; les poids se règlent ici sans toucher aux
 * comptes déjà inscrits.
 *
 * Calcul pur : aucune base, aucun réseau (une règle = un cas de test).
 */
final class SignupScreening
{
    public const LEVEL_OK = 'ok';
    public const LEVEL_CHECK = 'check';
    public const LEVEL_SUSPECT = 'suspect';

    private const SEUIL_A_VERIFIER = 20;
    private const SEUIL_SUSPECT = 50;

    /** Poids de chaque signal (code => points). */
    public const POIDS = [
        // La page d'inscription est une page web : un navigateur envoie toujours Origin ou Sec-Fetch-Site.
        'hors_navigateur' => 40,
        // Agent déclaré absent, ou celui d'un outil (curl, bibliothèque HTTP, navigateur piloté).
        'agent_script' => 30,
        // Aucune langue préférée annoncée (tout navigateur en annonce une).
        'sans_langue' => 10,
        // Formulaire envoyé quelques secondes après son ouverture.
        'saisie_rapide' => 25,
        // Adresse d'un service de courriel jetable.
        'courriel_jetable' => 40,
        // Partie locale de l'adresse faite de chiffres ou de lettres sans voyelle.
        'courriel_aleatoire' => 15,
        // Nom contenant une adresse web.
        'nom_lien' => 40,
        // Nom sans lettre, avec beaucoup de chiffres, ou imprononçable.
        'nom_incoherent' => 20,
        // Nom recopié de l'adresse.
        'nom_egal_courriel' => 10,
        // Plusieurs inscriptions de la même adresse réseau dans l'heure.
        'reseau_actif' => 20,
        // Beaucoup d'inscriptions sur tout le site dans l'heure.
        'site_sollicite' => 10,
        // Vétérinaire sans numéro d'ordre (facultatif : simple information).
        'veterinaire_sans_numero' => 10,
    ];

    /** Formulaire envoyé en moins de tant de secondes : saisie_rapide. */
    public const SAISIE_RAPIDE = 12;
    /** Inscriptions de la même adresse réseau dans l'heure (avant celle-ci) : reseau_actif. */
    public const RESEAU_ACTIF = 3;

    private const AGENTS_OUTILS = '/curl|wget|python|httpclient|http-client|go-http|okhttp|java\/|node|axios|libwww|scrapy|headless|phantom|selenium|playwright|puppeteer|postman|insomnia|bot|spider|crawl/i';

    /** Services de courriel jetable les plus courants (domaine exact ou sous-domaine). */
    private const DOMAINES_JETABLES = [
        'mailinator.com', 'guerrillamail.com', 'guerrillamail.net', 'guerrillamail.org', 'sharklasers.com',
        'grr.la', 'yopmail.com', 'yopmail.fr', 'yopmail.net', '10minutemail.com', '10minutemail.net',
        'tempmail.com', 'temp-mail.org', 'temp-mail.io', 'tempmailo.com', 'tempmail.net', 'throwawaymail.com',
        'trashmail.com', 'trashmail.net', 'trashmail.de', 'getnada.com', 'nada.email', 'maildrop.cc',
        'dispostable.com', 'fakeinbox.com', 'mailnesia.com', 'mintemail.com', 'mohmal.com', 'emailondeck.com',
        'spamgourmet.com', 'mytemp.email', 'tempr.email', 'discard.email', 'mailcatch.com', 'moakt.com',
        'burnermail.io', 'inboxkitten.com', 'jetable.org', 'mail-temporaire.fr', 'tmpmail.org', 'tmpmail.net',
        'tempinbox.com', 'mailpoof.com', 'spam4.me', 'anonaddy.me', '33mail.com', 'luxusmail.org',
    ];

    /**
     * Signaux d'une inscription.
     *
     * @param array{
     *   email: string, displayName: string, profession: string, ordinalNumber: ?string,
     *   userAgent: ?string, acceptLanguage: ?string, origin: ?string, secFetchSite: ?string,
     *   secondsToSubmit: ?int, registrationsFromNetwork: int, siteBusy: bool
     * } $i secondsToSubmit : secondes entre la remise du défi et l'envoi (null sans défi)
     * @return list<string> codes, dans l'ordre de POIDS
     */
    public static function evaluate(array $i): array
    {
        $signaux = [];
        $vide = static fn (?string $v): bool => $v === null || trim($v) === '';

        if ($vide($i['origin']) && $vide($i['secFetchSite'])) {
            $signaux[] = 'hors_navigateur';
        }
        if ($vide($i['userAgent']) || preg_match(self::AGENTS_OUTILS, (string) $i['userAgent']) === 1) {
            $signaux[] = 'agent_script';
        }
        if ($vide($i['acceptLanguage'])) {
            $signaux[] = 'sans_langue';
        }
        if ($i['secondsToSubmit'] !== null && $i['secondsToSubmit'] < self::SAISIE_RAPIDE) {
            $signaux[] = 'saisie_rapide';
        }

        $email = strtolower(trim($i['email']));
        $arobase = strrpos($email, '@');
        $local = $arobase === false ? $email : substr($email, 0, $arobase);
        $domaine = $arobase === false ? '' : substr($email, $arobase + 1);
        foreach (self::DOMAINES_JETABLES as $jetable) {
            if ($domaine === $jetable || str_ends_with($domaine, '.' . $jetable)) {
                $signaux[] = 'courriel_jetable';
                break;
            }
        }
        // Étiquette « +… » ignorée : elle n'a rien d'étrange.
        $base = explode('+', $local)[0];
        if (self::chiffres($base) >= 5 || self::imprononcable($base, 10)) {
            $signaux[] = 'courriel_aleatoire';
        }

        $nom = trim($i['displayName']);
        if (preg_match('#https?://|www\.|\.(com|net|org|ru|cn|xyz|top|info|biz|io|fr)(/|\b)#i', $nom) === 1) {
            $signaux[] = 'nom_lien';
        }
        $lettres = (int) preg_match_all('/\p{L}/u', $nom);
        $incoherent = $lettres < 2
            || self::chiffres($nom) >= 4
            || preg_match('/(.)\1{4,}/u', $nom) === 1;
        if (!$incoherent) {
            foreach (preg_split('/[\s\-\'.]+/u', $nom) ?: [] as $mot) {
                // Écritures non latines : pas de jugement sur les voyelles.
                if (preg_match('/^[A-Za-z]+$/', $mot) === 1 && self::imprononcable($mot, 8)) {
                    $incoherent = true;
                    break;
                }
            }
        }
        if ($incoherent) {
            $signaux[] = 'nom_incoherent';
        }
        if ($nom !== '' && mb_strtolower($nom) === $base) {
            $signaux[] = 'nom_egal_courriel';
        }

        if ($i['registrationsFromNetwork'] >= self::RESEAU_ACTIF) {
            $signaux[] = 'reseau_actif';
        }
        if ($i['siteBusy']) {
            $signaux[] = 'site_sollicite';
        }
        if ($i['profession'] === 'veterinaire' && $vide($i['ordinalNumber'])) {
            $signaux[] = 'veterinaire_sans_numero';
        }
        return $signaux;
    }

    /** @param list<string> $signaux */
    public static function encode(array $signaux): string
    {
        return implode(',', array_values(array_intersect(array_keys(self::POIDS), $signaux)));
    }

    /**
     * Pré-tri d'un compte pour l'administration ; null pour un compte inscrit
     * avant le pré-tri.
     *
     * @return array{level: string, score: int, flags: list<string>}|null
     */
    public static function describe(?string $enregistre): ?array
    {
        if ($enregistre === null) {
            return null;
        }
        $signaux = array_values(array_filter(
            explode(',', $enregistre),
            static fn (string $code): bool => isset(self::POIDS[$code])
        ));
        $score = min(100, array_sum(array_map(static fn (string $code): int => self::POIDS[$code], $signaux)));
        return [
            'level' => match (true) {
                $score >= self::SEUIL_SUSPECT => self::LEVEL_SUSPECT,
                $score >= self::SEUIL_A_VERIFIER => self::LEVEL_CHECK,
                default => self::LEVEL_OK,
            },
            'score' => $score,
            'flags' => $signaux,
        ];
    }

    private static function chiffres(string $texte): int
    {
        return (int) preg_match_all('/[0-9]/', $texte);
    }

    /** Au moins $longueur lettres latines et presque aucune voyelle (« xkqzvbnmtr »). */
    private static function imprononcable(string $texte, int $longueur): bool
    {
        $lettres = (int) preg_match_all('/[a-z]/i', $texte);
        if ($lettres < $longueur) {
            return false;
        }
        $voyelles = (int) preg_match_all('/[aeiouy]/i', $texte);
        return $voyelles * 8 < $lettres;
    }
}
