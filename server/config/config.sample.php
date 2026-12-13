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
    'base_url' => 'https://app.vetbrain.fr',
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
        // Secondes : 30 min d'inactivité, 12 h au plus.
        'idle_timeout' => 1800,
        'absolute_timeout' => 43200,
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
        // Connexion : échecs tolérés dans la fenêtre (secondes) par IP et par
        // couple (adresse de compte, IP)…
        'login_max_failures' => 5,
        'login_window' => 900,
        // …et plafond global par compte, toutes IP confondues (attaque
        // répartie). Au-delà, seul un compte à double authentification qui
        // présente le bon mot de passe et le bon code, depuis une IP sans
        // échec récent, peut encore se connecter.
        'login_account_max_failures' => 50,
    ],

    'maintenance' => [
        // Migrations par HTTP (hébergement sans SSH), désactivées si null.
        // Mettre l'empreinte SHA-256 d'un jeton aléatoire le temps de
        // l'opération : php -r 'echo hash("sha256", "JETON"), "\n";'
        'migrate_token_sha256' => null,
    ],
];
