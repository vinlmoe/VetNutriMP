<?php

/*
 * Modèle de configuration : copier en config/config.php (ignoré par Git) et
 * compléter. Ce dossier est HORS de la racine web (public/).
 * Le chemin peut aussi être donné par la variable d'environnement VETNUTRI_CONFIG.
 */

return [
    // 'production' ou 'development'. En production, debug reste à false :
    // aucune trace ni message d'exception n'est renvoyé au client.
    'env' => 'production',
    'debug' => false,

    // URL publique du site (liens des courriels), sans barre finale.
    'base_url' => 'https://vetnutri.fr',
    'api_prefix' => '/api/v1',

    'db' => [
        // OVH : nom d'hôte de la base indiqué dans l'espace client.
        'dsn' => 'mysql:host=xxxxxx.mysql.db;port=3306;dbname=vetnutri;charset=utf8mb4',
        'user' => 'vetnutri',
        'password' => 'à-remplacer',
    ],

    'crypto' => [
        // Fichiers de clé maîtresse (bin/genkey.php), HORS de la racine web,
        // droits 0600, avec une copie hors ligne en lieu sûr.
        // Version => chemin. Garder les anciennes versions tant que des clés
        // de données en dépendent (voir README, rotation).
        'master_keys' => [
            1 => '/homez.000/LOGIN/vetnutri-prive/master-1.key',
        ],
        // Version qui enveloppe les nouvelles clés de données.
        'master_key_version' => 1,
        // Version dont dérive l'index aveugle des adresses : ne pas changer
        // sans recalculer users.email_bidx.
        'blind_index_version' => 1,
    ],

    'mail' => [
        // 'mail' : fonction mail() de PHP (OVH) ; 'memory' : aucun envoi (développement) ;
        // 'file' : un fichier par courriel dans 'directory' (serveur de test seulement :
        // les fichiers contiennent des jetons valides ; dossier hors de public/).
        'transport' => 'mail',
        'directory' => null,
        'from' => 'no-reply@vetbrain.fr',
        'from_name' => 'VetNutri',
    ],

    'session' => [
        // Secondes : 24 h d'inactivité, 7 jours au plus.
        'idle_timeout' => 86400,
        'absolute_timeout' => 604800,
    ],

    'security' => [
        // IP du client derrière un mandataire (répartiteur de charge, CDN).
        // L'en-tête n'est lu que si REMOTE_ADDR figure dans trusted_proxies ;
        // la liste est alors remontée de droite à gauche et la première
        // adresse qui n'est pas un mandataire de confiance est retenue (les
        // valeurs de gauche, écrites par le client, sont ignorées). Les deux
        // réglages vont ensemble : un en-tête sans liste de mandataires est
        // ignoré. Sans mandataire (cas de l'hébergement mutualisé) : null et [].
        // Exemple : 'X-Forwarded-For' et ['10.0.0.0/8', '2001:db8::/32'].
        'trusted_proxy_header' => null,
        'trusted_proxies' => [],
        // Connexion : échecs tolérés dans la fenêtre (secondes) par couple
        // (adresse de compte, IP)…
        'login_max_failures' => 5,
        'login_window' => 900,
        // …par IP, tous comptes confondus (plus haut : une école ou un cabinet
        // sort par une seule adresse ; une IPv6 est comptée par réseau /64)…
        'login_ip_max_failures' => 30,
        // …et plafond global par compte, toutes IP confondues (attaque
        // répartie). Au-delà, se connectent encore : un appareil déjà connu du
        // compte (cookie __Host-vn_device) avec le bon mot de passe, et un
        // compte à double authentification qui présente le bon mot de passe
        // et le bon code depuis une IP sans échec récent.
        'login_account_max_failures' => 50,
    ],

    'catalog' => [
        // Instantanés de la base partagée (catalog-<version>.json.gz), produits
        // par bin/import-catalog.php et servis par GET /api/v1/catalog/snapshot.
        // HORS de la racine web. null : dossier var/catalog du serveur.
        'snapshot_dir' => null,
        // Fichier importé par « php bin/import-catalog.php » sans argument
        // (tâche planifiée OVH) : fichier de exportCatalogRows envoyé par SFTP.
        // Réimporter le même fichier ne publie rien.
        'import_file' => null,
        // Historique des modifications (catalog_history) gardé pour les N
        // dernières versions publiées ; le plus ancien est effacé par
        // bin/cron.php. 0 : tout garder.
        'history_versions' => 10,
    ],

    'research' => [
        // Jeux de données anonymisés et rapports produits par
        // « php bin/research-export.php » (administrateur avec double
        // authentification). HORS de la racine web : refusé dans public/.
        // null : dossier var/research du serveur.
        'export_dir' => null,
        // Extraction, transmission et téléchargement depuis l'administration
        // du site (administrateur, session validée par TOTP ET code frais à
        // chaque action). false : ligne de commande seulement.
        'web_export' => true,
    ],

    'sync' => [
        // Taille maximale d'une ligne synchronisée une fois stockée (octets,
        // colonnes chiffrées comprises) : au-delà, refus value_too_long.
        // Rester sous max_allowed_packet de MySQL.
        'max_row_bytes' => 8388608,
    ],

    'invitations' => [
        // Courriels d'invitation d'une promotion par responsable et par jour
        // (l'hébergeur peut limiter les envois d'un site : voir son offre).
        'class_daily_max' => 300,
    ],

    'admin' => [
        // Secondes pendant lesquelles les agrégats du pilotage (nombres de tout le
        // site) sont gardés dans var/cache ; les files d'attente se relisent
        // toujours. 0 : recalculés à chaque ouverture.
        'stats_cache_seconds' => 600,
    ],

    'maintenance' => [
        // Heures entre deux rattrapages des lignes supprimées par la tâche
        // planifiée (balayage de toutes les tables). 0 : à chaque passage.
        'scrub_interval_hours' => 24,
    ],

    'http' => [
        // Taille maximale du corps d'une requête (octets) : au-delà, 413
        // too_large sans lire le corps. Rester sous post_max_size de PHP.
        'max_body_bytes' => 16777216,
        // Plafond du nombre de requêtes par fenêtre (secondes) : par compte
        // connecté (tous ses appareils) et, sans session, par adresse réseau
        // (une IPv6 est comptée par /64). Au-delà : 429 rate_limited avec
        // Retry-After ; les applications attendent puis reprennent seules.
        // 0 : pas de plafond.
        'rate_window' => 60,
        'rate_account_max' => 600,
        // (une école sort par une seule adresse : garder de la marge)
        'rate_ip_max' => 300,
    ],

    'accounts' => [
        // true (défaut) : une inscription sans clé d'invitation attend la
        // validation d'un administrateur (onglet Comptes de l'administration,
        // où le pré-tri signale les inscriptions étranges ou automatiques).
        // false : le compte est actif dès la confirmation de son adresse.
        'require_validation' => true,
    ],

    'registration' => [
        // Défi anti-robot de l'inscription (preuve de calcul, usage unique,
        // délai minimal). false : inscription sans défi.
        'challenge' => true,
        // Bits à zéro exigés : 20 ≈ un million d'essais, une fraction de
        // seconde dans un navigateur. La difficulté monte seule avec les
        // inscriptions récentes de la même adresse réseau et de tout le site
        // (busy_threshold inscriptions par heure), jusqu'à challenge_max_bits.
        'challenge_bits' => 20,
        'challenge_max_bits' => 24,
        // Secondes entre la remise du défi et l'inscription (remplir le formulaire).
        'challenge_min_delay' => 4,
        'busy_threshold' => 30,
    ],

    // Connexion par un compte Google ou Apple (OpenID Connect, sans secret client : le jeton
    // d'identité, signé par le fournisseur, revient directement au serveur). Un fournisseur est
    // proposé dès que son identifiant client est renseigné. Adresse de retour à déclarer chez le
    // fournisseur : <base_url>/api/v1/auth/external/google/callback (…/apple/callback).
    //  - Google : console Google Cloud > Identifiants > ID client OAuth « Application Web » ;
    //  - Apple : Certificates, Identifiers & Profiles > Services ID (« Sign in with Apple »),
    //    domaine du site et adresse de retour déclarés.
    'external_login' => [
        'google' => ['client_id' => null],
        'apple' => ['client_id' => null],
        // Cache des clés publiques des fournisseurs ('' : dossier var/jwks du serveur, hors racine web ;
        // null : aucun). Jamais un dossier que d'autres comptes peuvent écrire.
        'jwks_cache_dir' => '',
    ],

    // Page publique /telecharger. Les magasins ne sont proposés qu'une fois leur adresse
    // renseignée (application publiée) : https://apps.apple.com/…, https://play.google.com/….
    'downloads' => [
        'latest' => 'https://github.com/vinlmoe/VetNutriMP/releases/latest',
        'releases' => 'https://github.com/vinlmoe/VetNutriMP/releases',
        'app_store' => null,
        'google_play' => null,
    ],

    'maintenance' => [
        // Migrations par HTTP (hébergement sans SSH), désactivées si null.
        // Mettre l'empreinte SHA-256 d'un jeton aléatoire le temps de
        // l'opération : php -r 'echo hash("sha256", "JETON"), "\n";'
        'migrate_token_sha256' => null,
    ],
];
