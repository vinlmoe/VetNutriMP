# Changelog

Toutes les modifications notables de ce projet seront documentées dans ce fichier.

## Non publié

Données initiales **3.4.2.2** (3.4.2, numéro aligné sur celui de l'application, plus les doses de deux recettes) : à publier en même temps que le catalogue du serveur (`bin/import-catalog.php` avec
`--allow-in-place-update`). **Les analyses des rations qui citent les aliments corrigés changent.** Vérification complète,
valeurs corrigées et points à décider : `docs/VERIFICATION_FONCTIONS_ET_BASE_2026-12-23.tex`.

### Ajouté

- **Valeurs et graphiques dans LaTeX, Word, PowerPoint et R** : paquet R `vetnutriR`, qui lit la base de l'application de bureau
  en lecture seule. Une fenêtre fait choisir l'animal, la consultation, puis le graphique, la valeur ou le tableau à placer dans le
  document. Un module LaTeX (`\vnvaleur{poids}`, `\vnfigure{poids}`) et des macros Word et PowerPoint les insèrent et les mettent à
  jour ; modèles à repères et comptes rendus complets. Des rations se comparent par groupes, avec des boîtes à moustaches. Le calcul
  est comparé à celui de l'application. Mode d'emploi : `docs/PAQUET_R_LATEX_WORD.tex`.

### Modifié

- **Retour** : le Retour d'un téléphone Android et la flèche du navigateur font la même chose que la flèche de l'écran. Ils
  quittaient l'application ou la page ; ils ferment maintenant la fenêtre ou le menu ouvert, puis ramènent à l'écran précédent.
- **Échelle de l'interface** : elle agrandit tout l'écran (textes, boutons, champs, fenêtres), et non quelques marges et icônes,
  et se retrouve à l'ouverture suivante.
- Création d'un animal : le sexe est « Non précisé » tant qu'il n'est pas choisi, au lieu de « Mâle entier ». Une version
  antérieure de l'application affiche encore « Mâle entier » pour ces fiches.
- Liste des animaux : toute la ligne ouvre la fiche ; la suppression est dans un menu, loin de ce geste.
- Ration sur téléphone : actions d'une ration dans un menu, boutons assez grands pour le doigt, en-tête de l'analyse sans
  débordement.
- Liste d'animaux ou rations vides : l'écran dit quoi faire et porte le bouton pour le faire.

### Corrigé

- **Relecture de tous les boutons et de tous les textes.** Boutons :
  - Base illisible sur téléphone ou tablette : « Réinitialiser » répondait « non pris en charge » ; la base est maintenant mise de
    côté à l'ouverture suivante, sans rien effacer.
  - Import d'aliments sur ordinateur : la fenêtre proposait des fichiers Excel (.xlsx) que l'application ne lit pas ; seul le CSV
    est proposé.
  - Fermer la fenêtre de choix d'un fichier n'affiche plus une erreur.
  - Éditeur d'équations : « Tester l'expression » refusait des variables valables (D, CW, BE…) et le menu en proposait sous un faux
    nom (« L - Longueur » pour la taille de la portée) ; la virgule décimale est acceptée dans les valeurs d'essai.
  - Import de référentiels : les nutriments non reconnus sont nommés à l'écran, au lieu de « Voir les logs ».
  - Message d'une recette : sa couleur dépendait de mots français, donc fausse dans une autre langue.
  - PDF d'une ordonnance ou d'un compte rendu sur ordinateur : le nom proposé contenait la date avec des « / », donc un dossier
    inexistant ; rien n'était enregistré, sans message. Un fichier qui ne s'enregistre pas le dit maintenant sur toutes les
    plateformes (au lieu de « annulé »), et remplacer un fichier existant se confirme.
  - Liste des aliments : cliquer sur une ligne ouvre l'aliment (seul le crayon le faisait).
  - Fichier d'un animal exporté : nom lisible (« 250268_Medor_export.json »), sans identifiant technique.
  - Un enregistrement ou une suppression qui échoue le dit (fiche animal, aliment, référentiel, préférences, règle d'examen,
    journal des poids) : une vingtaine de commandes échouaient en silence.
  - Référence bibliographique et référentiel : l'écran ne se ferme qu'une fois l'enregistrement fait (il se fermait au bout d'une
    demi-seconde, saisie perdue en cas d'échec) ; quitter un référentiel sans nom demande confirmation.
  - Appliquer une recette ajoute ses quantités à la ration (elle remplaçait en silence celle d'un aliment déjà présent), nomme les
    aliments absents de la base et se défait par « Annuler ».
  - Confirmation avant de supprimer une recette, une pesée, un commentaire de cas, une annonce ou un logo, et de quitter une école.
  - « Lien copié » et « Informations enregistrées » : ces boutons ne donnaient aucun signe.
  - Ration contenant un aliment dont le nom porte « : » (111 aliments livrés, dont « Melon cantaloup (par ex.: Charentais…) ») :
    PDF, plan évolutif, troupeau, exploration multiration et fabrication échouaient ; corrigé.
  - Recherche dans le graphique des aliments et dans les listes de choix : « oeuf » trouve « Œuf », comme ailleurs.
  - Import de données : les éléments refusés sont nommés sous le résultat, avec la raison ; le message renvoyait à un journal
    technique déjà fermé.
  - Préférences d'une espèce : chaque expression des besoins était écrite trois fois.
  - Détail d'un nutriment, ajustement impossible, édition groupée des référentiels, éditeur de référentiel : noms des nutriments et
    des seuils au lieu de codes (« Détails : CENDRE », « optimumMin(ARGININE) ») ; deux onglets portaient le même nom.
- Textes : comptes rendus, ordonnances, messages d'erreur et exports, toujours en français jusqu'ici, suivent la langue choisie.
  Une soixantaine de textes anglais étaient restés en français ; près de 300 textes chinois étaient faux ou en français (« NEC »
  traduit par le nom d'une entreprise) ; un texte absent d'une langue s'affiche en anglais. Un même geste porte partout le même
  nom : « Enregistrer », « Modifier » ; NEC partout au lieu de BCS. Plus de « null » ni de vocabulaire technique dans les messages.
  Les refus du serveur, écrits en français, sont traduits par l'application (plus de 130 messages). Choix des espèces d'un aliment :
  plus de code entre parenthèses. Unités écrites partout de la même façon (« 4.0 g/dosette », « 198 % »), axes des graphiques compris.
- **Cas envoyés pour avis** : l'écran s'arrêtait dès qu'un cas de la liste n'avait aucune pastille (déjà lu, rien de nouveau). Sur le
  site, un cas déjà lu ne se rouvrait plus après un rechargement de la page (« la copie est introuvable »).
- Version web : un animal supprimé puis réimporté depuis son fichier lors d'une visite suivante ne revenait pas, sans message.
- Base d'aliments : près de 300 aliments industriels avaient des valeurs dans une autre unité que celle du champ. Biotine
  (155 : Hill's, Pro Plan, La Normandise), vitamine B12 (43), acides aminés donnés pour 100 g d'aliment au lieu de 100 g de
  protéines (120, surtout Royal Canin), carnitine (26), choline, folates, taurine. Cinq aliments ont perdu une valeur impossible
  (potassium supérieur aux cendres, oméga supérieurs aux lipides, amidon supérieur à la matière sèche). Accents abîmés de
  50 noms et listes d'ingrédients.
- Ciqual : cendres mesurées de la table 2020 pour 718 aliments, au lieu d'un calcul par différence. FCEN : valine et tyrosine
  inconnues ne sont plus comptées nulles (1 795 aliments), acide oléique d'un fromage fondu, noms de deux groupes.
- Recettes livrées « RM poulet Courgette Vit'i5 » : 12 g de Vit'i5, au lieu de 100 g (bleu) et de 180,2 g (orange), et 2 g de sel
  au lieu de 100 g.
- Référentiels : deux publications inventées, livrées par erreur, retirées ; sept seuils de cellulose les citaient.
  Une base déjà installée les garde dans l'onglet Bibliographie (« Dupont, 2020 » et « Martin, 2021 »), où elles se suppriment.
- Version web : le fichier d'un animal exporté d'un autre compte ou d'un autre espace s'importe (nouveaux identifiants, même
  fiche mise à jour si on le réimporte). « Importer des animaux » reconnaît les exports de l'application.
- Lettres perdues en tapant vite dans certains champs.
- Liste des aliments par ordre alphabétique ; dans une recherche, les noms qui commencent par le mot cherché d'abord.
- Bibliographie : une référence supprimée ou dupliquée se voit aussitôt ; un export ne part plus avec une bibliographie vide.
- Langue du navigateur gardée après la connexion ; première ouverture d'une application installée dans la langue du système
  (français, anglais ou chinois).
- Listes de choix (espèce, sexe, type et groupe d'un aliment, référence d'une équation) ouvertes par tout le champ, libellés des boutons ronds cliquables.
- Champs d'une seule valeur (nutriments d'un aliment, noms, coefficients, recherches) : Tab passe au champ suivant au lieu d'ajouter
  un espace dans le texte. Listes à cocher : le nom coche aussi la case.
- Création d'un aliment : le titre de l'écran dit « Ajouter un aliment ».
- Alertes de l'analyse : « minimum » et « optimum minimum » se distinguent. Comptes rendus : espèce dans la langue choisie.
  Nombre de rations actuelles et proposées, catégorie des conseils de l'ordonnance.
- Serveur : clé `maintenance` écrite deux fois dans l'exemple de configuration ; `genkey.php` refuse un argument qui commence
  par « - ».
- Archive iOS sur Xcode Cloud : Java installé avant la construction, signature automatique, icônes de l'application
  sorties de Git LFS. L'application se compile et s'archive ; Apple refuse encore l'envoi (ITMS-90035, sans doute à cause de
  l'accent du nom du certificat) : publier depuis un Mac en signature manuelle.

## 3.4.2 — 2026-12-23

Versions applicatives **3.4.2 (342)** pour Android, iOS et Desktop ; données initiales **3.3.20**. Aucune migration de la
base locale (schéma 44).

### Mise en ligne

- Serveur : sauvegarder la base, envoyer les fichiers, appliquer les migrations `0013` à `0033` qui manquent
  (`php bin/migrate.php --status`), puis réimporter le catalogue 3.3.20 (`bin/import-catalog.php` avec
  `--allow-in-place-update`, des rations citant déjà les aliments corrigés).
- Version web : `./gradlew :composeApp:siteWeb`, à envoyer avec le serveur.
- Applications : publier en même temps que le catalogue du serveur, sinon une même ration donne des résultats différents
  selon que les aliments viennent du serveur ou de l'application.

### Ajouté

- Cas envoyés pour avis ou correction : la fiche entière d'un animal, figée ou tenue à jour, s'ouvre chez un confrère ou
  un enseignant dans la fiche habituelle, en lecture seule, avec commentaires. Envoi par lien, boîte de dépôt, annuaire ou
  adresse électronique ; anonymisation, boîte de réception et suivi, retour de référé, co-auteurs, duplicata.
- Annuaire des référents et des enseignants, sur inscription volontaire ; courriels de suivi sans rien du cas.
- Organisations (cliniques et écoles) : création sur demande validée, vue d'ensemble, membres et rôles, clés d'invitation,
  journal, double authentification exigée, export, transmission et fermeture. Écoles : invitation d'une promotion, groupes
  d'étudiants, archive des copies d'examen.
- En-tête des comptes rendus et des ordonnances : logo et coordonnées de l'espace.
- Connexion avec un compte Google ou Apple, ou par le navigateur ; connexion retenue par les applications et par le
  gestionnaire de mots de passe du navigateur ; changement d'adresse de connexion ; page de téléchargement.
- Mon compte : profil, type de compte, double authentification avec QR code. Auteur de chaque consultation affiché.
- Administration du site : pilotage, comptes, organisations, base partagée (propositions revues case par case, correction
  directe d'une fiche), extraction pour la recherche, état du serveur, annonces, résumé quotidien.
- Applications installées : une base locale par espace ; changer d'espace ne déplace ni n'envoie les données du précédent.
- Consultation de suivi, qui reprend objectif, référentiels, coefficients et rations de la précédente ; bouton « Annuler »
  après le retrait d'un aliment ou un ajustement ; ajustement de l'énergie proposé hors de 80 à 120 % du besoin.
- Import CSV des aliments : aperçu avant d'écrire, valeurs ignorées signalées.
- Outil « Fabrication d'un aliment », à part de l'exploration multiration (icône de la liste des animaux). Accueil avec les
  types d'aliments et les fabrications enregistrées, puis quatre étapes : animaux, matières premières (en tableau), procédé
  (ligne de fabrication colorée selon la température, courbes à côté des réglages), résultat calculé à l'ouverture. Ce qui
  manque est dit à l'étape où le compléter ; remplacer une saisie non enregistrée se confirme. À partir de matières
  premières, une formule qui convient à toute la grille (référentiels, poids, K) : proche d'une recette, au moindre coût ou recette fixe.
  Procédés types (croquettes, humide stérilisé, frais pasteurisé, granulés), étapes modifiables, diagramme de
  fabrication avec bilan de masse et d'eau, courbes de température du milieu et du produit, F0 et valeur
  pasteurisatrice. Le produit fini s'enregistre comme aliment complet, pertes déduites ; fiche en CSV.
- Destruction des nutriments par la chaleur (D, z, perte à l'extrusion), étape par étape, constantes modifiables.
- Pertes modifiables : perte totale ou par étape saisie à la place du calcul (dosage avant et après), dans les réglages
  ou au crayon dans les résultats, avec recalcul de la formule.
- Export de l'aliment fini : fichier VetNutri (JSON, réimportable avec sa bibliographie), tableur (CSV au format de
  l'import des aliments) ou fiche imprimable (PDF).
- Suivi des publications : chaque constante est reliée à l'article d'où elle vient, avec ce qui en a été lu ;
  constantes sans source signalées, références copiées dans la bibliographie (présentées comme un import par DOI),
  citées dans la fiche et le CSV.
- Une référence bibliographique qui a un DOI ou une adresse web s'ouvre d'un clic : liste des références, fiches des
  aliments, équations, analyse de ration, publications des pertes et fiche PDF.
- Fabrication : inertie et facteur de retard d'une étape estimés d'après l'emballage (boîte, barquette, sachet, boudin)
  ou calés sur des températures relevées au cœur, montrées sur la courbe avec leur écart au calcul.
- Fabrication : pertes au pressage, vitamine K, et avis sur les vitamines B9 et B12, dont les pertes publiées en conserve
  se contredisent. Calcul comparé à des essais publiés (tests et document).
  Modèle, sources et limites : `docs/FABRICATION_ALIMENT_COMPLET.tex`.
- Fabrication, « D'après l'emballage » : propriétés thermiques calculées d'après la recette (Choi et Okos) et échange de
  chaleur selon ce qui entoure le produit (vapeur, eau, air soufflé, air calme), réglé à part pour le refroidissement.
- Fabrication : avis quand un produit pasteurisé refroidit trop lentement (plus de 2 h entre 63 et 10 °C) ou reste tiède,
  et quand l'humidité demandée à la sortie de l'extrudeuse n'est pas possible.
- Fabrication : chaleur utile de chaque étape, en kWh par tonne dans le diagramme et en kWh dans le CSV.
- Fabrication : congélation (temps calculé d'après l'emballage, palier de prise en glace, chaleur de la glace), pertes de
  vitamines pendant la conservation (les minimums sont tenus jusqu'à la fin de la durée choisie) et activité de l'eau des
  aliments secs.
- Fabrication : réduction des salmonelles, de Listeria, d'E. coli O157, de Campylobacter et des spores de C. botulinum,
  face aux objectifs du règlement (UE) n° 142/2011. Lecture uniquement pédagogique, rappelée à l'écran et dans les exports.

### Modifié

- Consultation incomplète : toujours enregistrée, avec « À compléter » dans la liste ; seul « Abandonner », confirmé, perd
  la saisie. Étude et suivi : `docs/ETUDE_ERGONOMIE_PARCOURS_2026-12-22.tex`.
- Création d'un animal : nom obligatoire, date de naissance facultative (elle prenait la date du jour).
- Guide d'utilisation mis à jour, en français et en anglais, et lié depuis le site.
- Conditions d'utilisation (version du 23 décembre 2026, à accepter de nouveau) : outil gratuit et libre d'accès, fourni
  sans garantie ni responsabilité dans la mesure permise par la loi ; calculs de fabrication uniquement pédagogiques.
- Fabrication : le cœur d'un produit épais chauffe avec retard, et les pertes sont la moyenne de tout le contenu, bords
  compris. L'extrusion et le refroidissement évaporent de l'eau. Constantes revues d'après cinq articles lus en entier
  (B2, B5, B6, B9, B12 surtout). Une fabrication déjà enregistrée garde ses étapes et ses constantes.
- Fabrication : à la sortie de l'extrudeuse, l'eau qui s'évapore refroidit le produit. Le séchage part de cette température
  et détruit moins de vitamines (vitamine A : 8 % au lieu de 21 %), y compris dans une fabrication déjà enregistrée.
- Fabrication : les procédés types stérilisé et pasteurisé refroidissent plus lentement, comme dans l'eau.

### Sécurité

- Corrections de l'audit du 20 décembre 2026 (`docs/AUDIT_SECURITE_EFFICACITE_2026-12-20.tex`, qui liste aussi ce qui reste
  ouvert), dont : compte non étudiant d'un domaine d'école validé par un administrateur, second facteur d'une session
  durable limité à 12 h, équations reçues bornées, copies d'examen importées sans réécrire les fiches connues.
- Inscription : défi anti-robot par calcul, pré-tri des inscriptions douteuses ; plafond du nombre de requêtes par compte
  et par réseau.

### Corrigé

- Base d'aliments livrée (données 3.3.20), comparée colonne par colonne au Fichier canadien sur les éléments nutritifs
  (FCEN 2015, Santé Canada). Aliments FCEN : le fer contenait le calcium, le DHA contenait le DPA (EPA + DHA et oméga-3
  faux), la vitamine B9 ne comptait que l'acide folique ajouté, l'ENA comptait les fibres une seconde fois dans l'énergie ;
  trois fiches (deux tofus, un hamburger) avaient leurs colonnes décalées. Vitamine A des aliments FCEN et Ciqual : µg de
  rétinol convertis en UI (1 UI = 0,3 µg ; le bêta-carotène garde sa colonne). Ajoutés aux aliments FCEN depuis la même
  source : thréonine, choline, amidon, glucose, acides linoléique, oléique et arachidonique, total des polyinsaturés.
  Les analyses des rations qui citent ces aliments changent. Serveur : réimporter le catalogue.
- Solveur linéaire (partagé avec l'ajustement d'une ration) : résultats faux ou infinis sur des modèles de plusieurs
  dizaines de contraintes, dus à la pénalité Big-M et aux arrondis accumulés.
- Duplication d'une consultation : plan évolutif, ordonnance et prévision du poids désignent les rations de la copie (les
  copies déjà faites ne sont pas réparées).
- Import CSV des aliments : une ligne vide ou sans nom ne crée plus d'aliment.
- Synchronisation : une ligne dont la fiche parente n'existe plus sur l'appareil n'est plus refusée à chaque passage.
- Version web : lettres déplacées pendant la frappe sur un appareil lent ; camemberts absents.

## 3.4.1 — 2026-12-14

Versions applicatives **3.4.1 (341)** pour Android, iOS et Desktop. Version de sécurité : corrections de
l'audit du 14 décembre 2026 (`docs/AUDIT_SECURITE_WEB_2026-12-14.tex`, qui liste aussi ce qui reste à traiter).

### Sécurité

- Serveur : clés d'invitation d'un membre révoquées à son retrait ; compte entré par une clé sans création
  de cabinet ni d'école avant validation ; appareil connu qui passe le plafond d'échecs de connexion, réponse
  uniforme pour un compte à double authentification sous attaque ; limites réservées avant la vérification ;
  plafonds par compte (espaces, groupes, propositions, invitations) ; une suppression vide le contenu de la
  ligne ; suppression d'un compte refusée tant qu'un autre espace cite une de ses fiches ; export du compte
  aligné sur les vues ; copies d'examen lues par pages.
- Recherche : jeu de données en format 3 (groupes du k-anonymat sur au moins deux espaces, poids arrondis,
  délais ramenés à la semaine, listes fermées).
- Applications : cellules CSV neutralisées dans tous les exports ; HTML brut des conseils assaini dans les
  comptes rendus ; clés jsonbin absentes de la version web ; ouverture d'adresses limitée à https, http et
  mailto ; sauvegarde automatique Android désactivée (`allowBackup`) ; jeton d'appareil connu présenté par les
  applications installées ; cadre d'impression et état de la page oubliés en fin de session web.
- Chaîne de construction : actions GitHub épinglées par empreinte de commit, dépôt de développement de
  Compose limité aux groupes de JetBrains.

### Modifié

- Version web : à l'ouverture d'un espace, la page lit un instantané allégé de la base partagée (sans les
  500 000 valeurs nutritionnelles) ; les valeurs se lisent à la demande, par aliment ou par nutriment
  (`POST` et `GET /catalog/nutrient-values`). Un serveur sans fichier allégé sert l'instantané complet.
- Tri et filtre des aliments par nutriment : seule la colonne du nutriment est lue (applications installées
  comprises).
- Liste des animaux : mots-clés et date de la dernière consultation lus en une requête
  (`ConsultationRepository.getConsultationSummaries`), sans charger les rations ni les aliments de chaque
  consultation. Version web : fiches rattachées (pesées, consultations, rations…) retrouvées par un index
  par fiche parente au lieu d'un parcours de toute la table, et liste chargée une seule fois à l'ouverture
  (300 animaux : plusieurs secondes de blocage auparavant).
- Exploration multiration : barre de progression (scénarios calculés, pourcentage, « Annuler ») affichée aussi
  dans la zone des résultats, seule visible sur petit écran ; l'affichage reprend la main selon le temps écoulé
  (toutes les 40 ms) et non à chaque scénario.
- Liste des aliments : défilement allégé (largeur mesurée une fois pour la liste et non dans chaque ligne,
  lignes identifiées par l'aliment).

### Corrigé

- Suppression de compte : refusée tant qu'un espace effacé est le seul responsable d'un groupe de partage
  du catalogue qui garde d'autres membres (`sole_group_responsible`) ; les groupes supprimés et les partages
  retirés sont annoncés avant la confirmation (`groupBlockers`, `groupsDeleted`, `groupsLeft`).
- Suppression de compte : les anciennes entrées du journal d'administration qui visaient le compte perdent
  leur cible (`target_id` effacé).

## 3.4.0 — 2026-12-14

Versions applicatives **3.4.0 (340)** pour Android, iOS et Desktop ; première version de la version web
et du serveur. Le catalogue initial embarqué ne change pas (données 3.3.19).

### Synthèse

- **Serveur** (`server/`, PHP 8.2 sans dépendance d'exécution, MySQL 8 ou MariaDB, hébergement mutualisé) :
  comptes validés par un administrateur, double authentification (obligatoire pour les administrateurs),
  espaces personnels, cabinets et écoles avec rôles et clés d'invitation, données personnelles chiffrées
  par espace ; synchronisation des espaces et base partagée versionnée (jalon 2) ; propositions,
  publication versionnée et partage par groupes (jalon 3).
- **Synchronisation des applications installées**, compte facultatif (jalon 4) : envoi initial, passages
  automatiques, conflits, refus, fiches du catalogue partagé et des groupes en lecture seule.
- **Version web** (jalon 5) : la même application dans le navigateur, entièrement en ligne (aucune donnée
  sur le poste), écritures concurrentes contrôlées et envois tout ou rien.
- **Notation d'examen en ligne** (jalon 6) : publication d'un examen par l'école, remise des copies par
  les étudiants, notes publiées après la clôture.
- **Recherche sur données anonymisées** (jalon 7) : accord facultatif de l'espace, opposition du client
  par animal, extraction anonymisée réservée à un administrateur.
- **Compte, confidentialité et conditions d'utilisation** (jalon 8) : export de ses données, suppression
  du compte, politique de confidentialité et conditions générales d'utilisation publiées et acceptées à
  l'inscription.

### Compte, confidentialité et conditions d'utilisation (jalon 8)

- « Mon compte » (version web : Paramètres > Compte ; applications installées : Paramètres > Compte et
  synchronisation, une fois connecté) : « Exporter mes données » télécharge un fichier JSON (profil,
  appartenances, espaces détenus seul avec toutes leurs lignes déchiffrées, propositions, accords et
  oppositions de recherche, inscriptions d'étudiant, copies d'examen et notes publiées). « Supprimer mon
  compte » montre d'abord les conséquences (espaces supprimés, espaces quittés, copies d'examen
  supprimées), puis demande le mot de passe et, si la double authentification est active, un code.
  Refusée tant que l'utilisateur est seul responsable d'un cabinet ou d'une école qui a d'autres membres
  (la responsabilité se transfère d'abord) ou s'il est le dernier administrateur. Sans compte, la section
  indique qu'il faut se connecter à un compte pour ces fonctions. Après la suppression, l'application
  installée garde ses données locales et n'est plus associée à aucun espace.
- Serveur : `GET /account/export`, `GET /account/deletion`, `POST /account/delete` (espaces personnels et
  espaces détenus seul supprimés, sessions fermées, auteur des lignes partagées effacé, journal sans
  donnée personnelle, courriel de confirmation), `GET /legal`, `POST /account/terms`. Migration
  `0011_conditions_utilisation.sql` (version et date d'acceptation des conditions).
- Politique de confidentialité et conditions générales d'utilisation (version 2026-12-14) : source
  `docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex`, pages `confidentialite.html`, `cgu.html`, `privacy.html`,
  `terms.html` du site. Liens sur l'écran de connexion de la version web, dans Paramètres (« Mon compte »)
  et dans la fenêtre des conditions générales du démarrage (« Lire et accepter les conditions »). Inscription depuis la version web avec une case d'acceptation (jamais cochée d'avance) ; la
  version acceptée est enregistrée sur le serveur. Un compte qui n'a pas accepté la version en vigueur
  se la voit proposer à la connexion et dans « Mon compte ».
- Recette : `docs/RECETTE_3.4.0.tex` (ce qui a été vérifié, ce qui reste à faire avant publication).

### Détail des changements

- Recherche sur données anonymisées : dans Paramètres (Compte et synchronisation, ou Compte dans la
  version web), section « Recherche sur données anonymisées » avec le texte d'information, l'accord de
  l'espace (facultatif, case jamais cochée d'avance, donné ou retiré par le responsable, lu par les
  autres rôles, historique conservé ; une école n'est jamais extraite) et la mention à remettre aux
  clients. Case « Exclure de la recherche » sur la fiche de l'animal (opposition du client, enregistrée
  sur le serveur : version web et applications associées à un espace). Serveur : migration
  `0010_recherche.sql` (table `research_opt_outs` à la place de la colonne `ANIMALS.research_opt_out` :
  schéma Room et synchronisation inchangés), routes `/workspaces/{id}/research/…`, commande
  `bin/research-export.php` réservée à un administrateur avec double authentification (finalité et
  critères obligatoires ; identifiants et textes libres supprimés, nouveaux identifiants à chaque
  extraction, âges et délais à la place des dates, k-anonymat k ≥ 5 avec races regroupées en classes,
  exclusions comptées par motif ; jeu de données et rapport hors de la racine web, journal avec
  empreinte SHA-256, journal des transmissions avec la référence de l'engagement signé). Note de
  conception : `docs/RECHERCHE_DONNEES_ANONYMISEES.tex`. Après relecture : jeu de données au format 2
  (ni année ni âge par consultation, qui permettaient de retrouver les dates de visite et de naissance :
  délais en jours, année et classe d'âge de la première consultation seulement), k-anonymat sur tous
  les quasi-identifiants publiés (statut stérilisé et année compris, généralisés pas à pas avant
  exclusion), pesées limitées aux années demandées ; l'accord part avec la version du texte affiché par
  l'application (une application ancienne face à une règle plus récente demande sa mise à jour) ; case
  « Exclure de la recherche » désactivée pour le rôle lecture et masquée pour la fiche d'un espace quitté.
- Notation d'examen en ligne (écoles) : un enseignant (vétérinaire ou responsable d'une école) publie
  un examen (identifiants d'examen et d'exercice de la notation, consignes, ouverture, clôture) et
  donne aux étudiants une clé d'inscription « étudiant ». L'étudiant, inscrit sans aucun accès aux
  données de l'école, traite le cas dans son espace puis « Rendre ma copie » depuis la fiche de
  l'animal : la copie (l'animal, la consultation choisie et ses rations) est figée et déposée sur le
  serveur, chiffrée ; une nouvelle remise avant la clôture remplace la précédente, plus aucune après.
  Dans la notation, « Copies remises en ligne » charge les copies sous des identifiants propres à
  chaque remise ; « Notes en ligne » publie ou dépublie les notes et leur détail par critère : chaque
  étudiant ne voit que la sienne, après publication. Écran « Examens en ligne » (icône école de la
  liste des animaux) pour les deux rôles ; version web et applications installées associées à un
  compte. Serveur : migration `0008_examens.sql`, routes `/workspaces/{id}/exams…` et `/student/…`.
- Notation d'examen en ligne, corrections : une copie remise ne réécrit plus aucune fiche de
  l'enseignant (équations, références bibliographiques et conseils de la copie ignorés ; référentiel
  inconnu importé sous un identifiant propre à la copie, avec ses K et ses équations) ; une copie dont
  l'import est partiel est retirée et réessayée au chargement suivant. Chaque note envoyée porte la
  remise réellement notée : une note calculée avant une nouvelle remise de l'étudiant reste signalée
  « porte sur une remise précédente ». Les notes ne se publient qu'après la clôture de l'examen (et
  redeviennent invisibles si l'examen est rouvert). L'identité de l'étudiant est figée sur chaque remise
  (migration `0009_identite_remises.sql`) : la copie garde son auteur après son départ de l'école. Dans
  la notation, l'étudiant est identifié par le courriel de son compte (« numéro (courriel) ») et non par
  le seul numéro qu'il déclare. Les copies ne se chargent que dans l'espace de l'école de l'examen.
  Une clé « étudiant » ne renvoie plus les coordonnées de l'école.
- Version web : « Changer d'espace » et « Actualiser » relisent la liste des espaces du compte (une école
  créée ou rejointe depuis la connexion y apparaît sans se reconnecter).

- Version web complète : après la connexion et le choix de l'espace (liste des espaces avec le rôle,
  changement d'espace), le navigateur ouvre la même application que les versions installées : animaux
  et troupeaux, consultations, rations et analyse, graphiques, ordonnance, aliments, référentiels,
  équations, bibliographie, recettes, conseils, analyses croisées et notation d'examen, exploration
  multiration. Chaque enregistrement part aussitôt sur le serveur. Les fiches de la base partagée et
  des groupes sont en lecture seule (« Dupliquer dans ma base », « Proposer pour la base partagée ») ;
  une fiche personnelle citée par une ration devient une nouvelle version. Fichiers : import JSON et
  CSV choisis dans le navigateur (lot de copies d'examen compris), exports téléchargés, PDF par la
  boîte d'impression du navigateur. Paramètres > « Compte » : session, espace et déconnexion. Non
  proposés en ligne : sauvegardes de la base, reprise de VetNutri 2, import rapide et partage par
  jsonbin ou QR code.
- Base partagée dans le navigateur : lue une seule fois, en index compacts (le texte de l'instantané
  est libéré après lecture).
- Graphiques : Koala Plot 0.12.0 (Compose 1.11 ; la 0.8.0, construite pour Compose 1.7, empêchait
  l'affichage des graphiques dans la version web ; la 0.13.0 exige le SDK Android 37.2).

- Version web : la saisie de texte accentué fonctionne (« Embonpoint léger » n'est plus enregistré
  « Embonpoint lger »), au clavier, avec les touches mortes, les méthodes de saisie et le collage.
  Montée de Compose Multiplatform 1.13.0, Kotlin 2.5.0, Gradle 9.8.1, AGP 9.4.1 (compileSdk 37.1),
  Room 2.8.5, Ktor 3.6.2, lifecycle 2.11.0, kotlinx-serialization 1.13.0, kotlinx-datetime 0.7.1.
  La cible iOS x86_64 (simulateur sur Mac Intel) n'est plus construite : Compose ne la publie plus.
- Version web plus sûre : une modification faite sur une fiche ouverte avant un changement fait
  ailleurs est refusée (conflit) au lieu de l'écraser, même après « Actualiser » ; le formulaire de
  la consultation reprend alors la version du serveur. Modifier l'identité d'un animal ne renvoie
  plus ses consultations ni ses pesées. « Actualiser » relit aussi la fiche ouverte. Un serveur
  injoignable est signalé (la connexion ne reste plus bloquée sur « Connexion… ») et un nouvel essai
  ne crée pas de doublon. Une session expirée ramène à l'écran de connexion. La déconnexion n'est
  affichée que si le serveur l'a faite ; sinon un message prévient que la session reste ouverte.
- Version web, essai complet dans le navigateur : enregistrer deux fois de suite la fiche d'un animal
  ne signale plus de faux conflit ; un aliment personnel s'enregistre avec ses espèces (refus du
  serveur auparavant) et apparaît aussitôt dans l'ajout d'aliments d'une ration, y compris s'il a été
  créé sur un autre poste ; importer des copies d'examen qui citent des aliments de la base partagée
  n'échoue plus ; une erreur n'ouvre plus deux boîtes de message ; un champ de texte ne se bloque plus
  après une sélection (« There is no child at offset ») ; les rôles s'affichent traduits
  (« vétérinaire ») ; l'import par DOI (CrossRef) et l'import du CSV Moodle (liens jsonbin),
  impossibles depuis le navigateur, ne sont plus proposés. Le site autorise `fonts.gstatic.com` :
  les caractères absents de la police de base (chinois, « kg⁰·⁷⁵ ») ne s'affichent plus en carrés.
- Référentiels : l'onglet « Informations » défile (le bouton « Sauvegarder » sortait de l'écran sur
  une fenêtre basse) ; enregistrer un référentiel ouvert depuis « Données de calcul » revient à la
  liste au lieu d'afficher un formulaire « Nouvelle référence » vide. Recettes (Paramètres) :
  quantités affichées sans bruit de calcul (« 104.6 g » au lieu de « 104.60000000000001 g ») et sans
  perdre les petites quantités (« 0.04 g », et non « 0.0 g »).
- Version web, écritures concurrentes : un aliment, un référentiel, une recette, un conseil… ouvert
  avant une modification faite ailleurs est refusé (conflit) à l'enregistrement, même si l'écran a été
  relu entre-temps (auparavant, la modification faite ailleurs était écrasée sans message). Les lignes
  de ration ajoutées ou modifiées ailleurs pendant qu'une consultation est ouverte ne sont plus
  supprimées ni écrasées. Un enregistrement refusé n'enregistre plus rien (avant, une partie de la
  saisie pouvait l'être : refaire la modification créait des rations en double) ; le message le dit.
- Version web : la déconnexion (ou une session expirée, ou la connexion d'un autre compte) oublie les
  préférences de la page : le praticien suivant ne voit plus le nom, le numéro d'ordre ni les
  coordonnées du précédent sur ses ordonnances. L'impression (PDF) se fait dans un cadre isolé où
  aucun script ne s'exécute, et le site porte sa politique de sécurité (CSP) aussi dans la page.
- Serveur : `POST …/sync` accepte `"atomic": true` (tout ou rien, utilisé par la version web). La
  liste des fiches de groupe (`…/catalog/visible`) n'est plus renvoyée en entier à chaque écriture du
  propriétaire sans rapport avec ses fiches partagées (empreinte calculée sur les seules fiches
  visibles) et n'est envoyée qu'après la fin de la transaction de lecture (fichier temporaire : un
  client lent ne retient plus de connexion ni de vue de lecture). `--rebuild-snapshot` prend le verrou
  du catalogue (refusé pendant une publication). La CI compile aussi la version web.
- Un assistant peut créer une consultation (sur le web comme dans les applications) : les listes
  vides de la prescription ne sont plus prises pour une prescription.
- Site web : politique de sécurité du contenu (CSP) compatible wasm, cache adapté (une mise à jour
  n'est plus bloquée par un ancien script gardé en cache, revalidation sans nouveau téléchargement),
  JavaScript compressé quel que soit son type ; procédure de mise à jour précisée (ne pas toucher à
  `index.php` ni à `.htaccess`, garder les anciens `.wasm` quelques jours).

- Version web (premier socle, à servir à côté de l'API du serveur) : connexion avec le code de
  double authentification, choix de l'espace, liste des animaux, création et modification d'un
  animal, fiche (identité, consultations simples, pesées), enregistrées aussitôt sur le serveur, et
  consultation de la base partagée (liste, recherche et valeurs nutritionnelles des aliments). Rien
  n'est gardé sur le poste : tout est relu sur le serveur à chaque ouverture. Construction :
  `./gradlew :composeApp:siteWeb`.
- Enregistrement d'un animal refusé : un message l'indique au lieu d'un échec silencieux.
- Code des applications installées regroupé (base de données, moteur de synchronisation) à part du
  code commun à toutes les cibles ; dépendances inutilisées retirées.
- Paramètres > « Compte et synchronisation » : adresse du serveur, connexion (avec le code de double
  authentification si le serveur le demande), choix de l'espace (changement confirmé), état (compte,
  dernière synchronisation, modifications en attente, erreur), « Synchroniser maintenant »,
  « Se déconnecter », « Dissocier cet appareil », listes des conflits et des envois refusés avec leur
  motif, et suivi de « Mes propositions ». Avant le premier envoi, une fenêtre détaille le nombre de
  fiches par table, annonce la conversion des fiches standard modifiées et permet de rester local.
- Fiches de la base partagée ou d'un groupe (aliments, référentiels, équations, références
  bibliographiques) en lecture seule : bandeau avec la version, « Dupliquer dans ma base »,
  « Demander une révision » ou « Proposer pour la base partagée » (justification obligatoire, source
  facultative) ; suppression refusée avec un message. Dans les rations, « Nouvelle version
  disponible » avec « Mettre à jour » par aliment ou pour toute la ration. Associé à un espace,
  l'application ne propose plus au démarrage la mise à jour du catalogue embarqué.
- Synchronisation des applications installées : un appareil
  associé à un espace du serveur web suit ses modifications locales (base de données en version 44),
  les envoie par lots et reçoit celles des autres appareils, au démarrage, sur demande et 30 secondes
  après chaque modification. Les conflits sont réglés fiche par fiche, la plus récente l'emporte et
  la version écartée est gardée. À la première association, les aliments et référentiels standard
  modifiés deviennent des fiches personnelles et la base partagée est téléchargée. Une fiche
  personnelle déjà utilisée dans une ration et modifiée devient une nouvelle version. Sans compte,
  rien ne change.
- Synchronisation plus robuste : une ligne reçue qui ne peut pas encore être appliquée (fiche
  rattachée arrivée avant son parent, doublon) est gardée et réessayée au lieu d'interrompre la
  réception ; un doublon d'index unique (même aliment ajouté deux fois à la même ration sur deux
  appareils) garde la ligne du serveur et note la ligne locale dans les conflits ; une suppression
  reçue n'efface plus une consultation ou une ration modifiée ici, ni une fiche encore citée ; un
  serveur restauré d'une sauvegarde ne remplace plus une version plus récente de l'appareil ; la
  version de la base partagée n'est retenue que si toutes ses lignes ont été appliquées, et une
  conversion de fiche standard interrompue n'est pas refaite. Un rôle en lecture seule écarte les
  modifications de l'appareil (gardées dans les conflits) au lieu de les refuser à chaque passage.
- Changement d'espace ou dissociation : les données de l'espace quitté (et ses modifications pas
  encore envoyées) ne partent plus vers le nouvel espace ; elles repartent si l'appareil est de
  nouveau associé à cet espace, et Paramètres > « Compte et synchronisation » propose de les retirer
  de l'appareil. Le champ du code de double authentification accepte un code de secours. Le fichier
  de session est créé lisible par le seul utilisateur.
- Associé à un espace, la base partagée (aliments, référentiels, équations, références
  bibliographiques) est gérée par le serveur : l'import automatique et l'effacement de ces tables
  (Administration, « Vider la base et importer ») sont désactivés, et la suppression d'animaux
  prévient qu'elle sera aussi faite dans l'espace. Un référentiel partagé ouvert en lecture seule ne
  peut plus être modifié depuis aucun de ses onglets.
- Serveur web (`server/`, préparation de la 3.4.0) : API PHP pour l'hébergement OVH avec comptes
  validés par un administrateur, double authentification des administrateurs, espaces personnels,
  cabinets et écoles avec rôles et clés d'invitation, chiffrement des données personnelles et schéma
  SQL des données généré depuis la base de l'application. Pas encore relié à l'application.
- Serveur web : transport de courriel `file` pour les serveurs de test (un fichier par courriel) et
  procédure de serveur de test dans `server/README.md`.
- Serveur web : API de synchronisation des données d'un espace (`GET` et `POST
  /workspaces/{id}/sync`) : réception des modifications depuis une révision, par pages qui ne
  coupent jamais une révision ; envoi par lots de 500 modifications au plus, une révision par envoi,
  verrou optimiste par ligne (conflit renvoyé avec la ligne du serveur), droits par rôle (compte
  rendu et prescription réservés aux vétérinaires), suppression logique en cascade et restauration,
  contrôle des clés étrangères, chiffrement des données personnelles. Lignes de la base partagée en
  lecture seule. Métadonnées des tables générées depuis le schéma de l'application.
- Serveur web : base partagée. `bin/import-catalog.php` importe le catalogue exporté par
  l'application (`exportCatalogRows`) et publie une version : lignes validées comme pour la
  synchronisation, historique par fiche (créée, modifiée, dépréciée ou supprimée, lignes liées
  regroupées sous leur fiche, gardé pour les 10 dernières versions), réimport du même fichier
  reconnu à son empreinte sans rien verrouiller ni écrire, fiches retirées dépréciées (jamais
  supprimées), refus d'un retrait massif, lecture en flux (catalogue complet : 38 s, 58 Mo de
  mémoire ; même fichier : 1 s). Identifiants du catalogue réservés avant publication
  (`--reserve`) ; une fiche personnelle créée sous un identifiant du catalogue est reprise par la
  base partagée, avec ses lignes liées, et l'opération est journalisée. Verrou d'import propre à
  chaque base. Instantané gzip
  produit à chaque publication et servi par `GET /catalog/snapshot` (ETag, réponse 304,
  décompression à la volée si le client n'accepte pas gzip), version courante par
  `GET /catalog/version`.
- Serveur web, synchronisation : une clé composée ne peut plus viser la fiche d'un autre espace ; un
  identifiant réservé au catalogue ou déjà porté par une ligne partagée est refusé
  (`id_unavailable`), y compris quand deux envois le créent en même temps ; les index uniques ne
  comptent plus les lignes supprimées (migration 0004) ; une même ligne envoyée deux fois dans un lot
  est refusée (`duplicate_change`) ; les suppressions d'un lot s'appliquent enfants d'abord et les
  modifications refusées pour un ordre défavorable sont rejouées ; la suppression d'une ligne
  supprime aussi les lignes qui la citent en cascade ; la version renvoyée est celle de la ligne
  après tout le lot ; une clé qui finit par une espace est refusée ; écritures en READ COMMITTED,
  nouvel essai sur interblocage et réponse 503 `server_busy` (`Retry-After`) si le serveur reste
  occupé ; ligne (8 Mo) et corps de requête (16 Mo, réponse 413) bornés. `ESPECES_ALIMENTS.id`
  est toujours échangé à `null`.
- Serveur web : propositions pour la base partagée et publication versionnée. Un compte propose la
  révision d'une fiche partagée, une fiche de son espace ou une fiche nouvelle (justification
  obligatoire, chiffrée), la suit, la modifie ou la retire ; les administrateurs (double
  authentification) comparent valeur par valeur, acceptent (avec ou sans retouche), refusent ou
  demandent un complément, créent, modifient ou retirent des fiches, puis publient toutes les
  décisions ensemble en une version (historique, instantané régénéré, courriel aux auteurs ; une
  publication à la fois, jamais pendant un import). Une fiche publiée ne change jamais : la
  modifier crée une nouvelle fiche (`version + 1`), l'ancienne est dépréciée et pointe vers elle,
  les anciennes rations gardent leurs valeurs. Même règle pour les fiches personnelles (route
  `new-version`) : une fiche citée ne se modifie plus en place par la synchronisation
  (`versioned_row_in_use`). Une fiche personnelle acceptée telle quelle passe dans la base partagée
  sous le même identifiant (signalée par `movedToShared` à son espace). Migration 0005.
- Serveur web : partage des bases personnelles par des groupes. Un espace (personnel, cabinet ou
  école) crée un groupe et invite d'autres espaces, par l'adresse d'un compte (réponse identique que
  l'adresse ait un compte ou non) ou parmi ses propres espaces ; l'invité accepte ou refuse ; rôles
  responsable et membre, jamais sans responsable, départ à tout moment. Un espace partage une fiche
  ou toute sa base avec ses groupes ; les membres la voient en lecture seule
  (`GET /workspaces/{id}/catalog/visible`, liste complète avec empreinte, réponse 304), la citent
  dans leurs rations et leurs fiches, ou la dupliquent dans leur base. Après l'arrêt du partage ou un
  départ, une fiche déjà citée reste lisible à travers ces citations ; une fiche citée par un membre
  ne se modifie plus en place et ne se supprime pas ; une nouvelle version reste partagée. Migration
  `0006_visibilite_groupes`.
- Serveur web, corrections de la base partagée et des groupes : une fiche de groupe retirée n'est
  plus rouverte par une nouvelle citation dans une consultation (l'accès noté s'efface avec la
  dernière citation) ; la citation d'un référentiel par un espace qui ne l'a jamais lu ne fige plus
  et ne bloque plus la suppression de la fiche de son propriétaire ; l'étiquette d'un nouveau
  nutriment personnalisé ne dépend plus des bases des autres espaces ; une fiche remplacée ne se
  modifie plus par la synchronisation (`fiche_replaced`) ; un nutriment passé dans la base partagée
  répond `read_only` à son auteur. Décisions des administrateurs : `rowVersion` obligatoire pour
  accepter, refuser ou demander un complément (409 `row_version_mismatch` si l'auteur a modifié la
  proposition entre-temps) ; une fiche d'un cabinet ne passe plus dans la base partagée si son
  auteur a quitté le cabinet (`author_no_longer_member`). Import du catalogue : un retrait décidé
  par un administrateur et les fiches qu'il a publiées tiennent face à un nouveau fichier ; un
  fichier qui modifierait en place une fiche remplacée ou utilisée par des espaces est refusé (option
  `--allow-in-place-update`). Performances et robustesse : citations comptées une fois par fiche et
  par envoi, avec de nouveaux index (migration `0007_index_citations`) ; empreinte des fiches de
  groupe calculée sans lire les lignes (réponse « inchangée » et 304 bon marché) ; verrous pris dans
  le même ordre par la publication et la synchronisation ; citation et suppression simultanées d'une
  fiche de groupe sérialisées ; fichiers temporaires d'instantané abandonnés supprimés.
- Application desktop : la tâche `exportCatalogRows` est compatible avec le cache de configuration de
  Gradle et l'outil d'export construit ses repositories comme l'application (`RoomRepositories`).
- Serveur web : les nombres à virgule sont écrits en base sans arrondi (ils perdaient leurs
  derniers chiffres au-delà de 14 chiffres significatifs).
- Code : les écrans et ViewModels dépendent des interfaces de repository, plus de Room directement ;
  identifiants UUID pour les nouveaux conseils et sections HTML.
- Saisie de la race : suggestions hors ligne de 384 races de chiens (nomenclature FCI, variétés
  courantes, quelques races hors FCI) et de 85 races de chats (LOOF et autres registres), dans la
  langue de l'interface (français, anglais, chinois). Une race se trouve par n'importe lequel de ses
  noms ou synonymes ; la saisie reste libre. Création, modification et groupes d'un troupeau.
- Races traduites à l'affichage : une race reconnue au catalogue s'affiche dans la langue de l'interface
  (liste, fiche, troupeau, comptes rendus), y compris pour les dossiers partagés en JSON et les anciens
  imports. Le texte enregistré n'est pas modifié ; la recherche des animaux trouve la race dans les trois
  langues.

## 3.3.19

- Versions applicatives et données initiales passées en **3.3.19 (319)** pour Android, iOS et Desktop,
  afin que les installations existantes reçoivent le catalogue corrigé.
- Indications des aliments : 47 fiches non diététiques ne portent plus d'indication de pathologie
  (Royal Canin animalerie et élevage, Eukanuba, Hill's Science Plan, gammes « Light », poulet cru),
  13 aliments diététiques reçoivent la leur (Kattovit, Concept for Life, Specific FRD, etc.).
  Le champ gamme, nom donné par le fabricant, reste inchangé.
- Fiches de test `Test`, `kkk` et `dazdaz` retirées du catalogue initial.
- Catalogue initial : aliments humides La Normandise, mots-clés de consultation dédoublonnés,
  cellulose approchée par la fibre totale.

## 3.3.18

- Versions applicatives harmonisées en **3.3.18 (318)** pour Android, iOS et Desktop.
- Fiches GlycoAdvanced corrigées, Metabolic + Mobility chat ajouté, cinq fiches GI Biome
  et quatre fiches OSALIM complétées avec sources et conversions explicites.
- Audit de cohérence et comparaison aux aliments proches : voir
  [le rapport](docs/audit_nutrition_3.3.18.md), notamment les points restant à confirmer.
- Synchronisation des quatre copies du catalogue initial, dont la copie iOS Resources
  auparavant restée en 3.3.15.
- Réduction de 10 % des textes des cartes de ration et d’ingrédients.

## 3.3.15

- Bump de version applicative vers **3.3.15 (315)** sur Android, iOS et Desktop.

### Nouveautés

- **Plans évolutifs par ration** : une ration peut maintenant porter plusieurs étapes, chacune
  avec son poids et ses variables énergétiques propres. Les noms d'étape sont générés
  automatiquement et traduits en français, anglais et chinois.
- **Synthèse et ordonnance de plan** : affichage et export sous forme de tableau
  ingrédients × étapes, pour comparer clairement les quantités à chaque phase.
- **Analyse groupée des rations** : comparaison séparée des rations actuelles et proposées,
  avec une moyenne pondérée par les quantités plutôt qu'une simple somme.
- **Ajustement nutritionnel renforcé** : l'optimiseur peut préserver une part cible d'énergie
  apportée par les aliments complets ; le détail des nutriments affiche aussi le pourcentage
  de couverture par référence.

### Fiabilité

- Les associations entre équations et références nutritionnelles restent éditables après leur
  création et l'interface se rafraîchit après modification.
- Les mises à jour de base de données préservent une base ouverte par une version plus récente ;
  les schémas Room v37 et v38 documentent les migrations des plans évolutifs.

## 3.3.12

- Bump de version applicative vers **3.3.12 (312)** sur Android, iOS et Desktop.

## 3.3.11

- Bump de version applicative vers **3.3.11 (311)** sur Android, iOS et Desktop.
- Mise à jour des trois données initiales intégrées avec `vetnutri_export_init_finv6.json`.

## 3.3.10

- Bump de version applicative vers **3.3.10 (310)** sur Android, iOS et Desktop.
- Mise à jour des trois données initiales intégrées vers la version **3.3.10**.

## 3.3.06

### Changed
- Bump de version applicative vers **3.3.06 (306)** sur Android, iOS et Desktop.
- Mise à jour des données initiales intégrées vers la version **3.3.06**.

## 3.3.05

### Changed
- Bump de version applicative vers **3.3.05 (305)** sur Android, iOS et Desktop.
- Mise à jour des données initiales intégrées vers la version **3.3.05**.

## À publier — changements depuis la 3.2.40

Cette section consolide les changements fonctionnels introduits depuis la version **3.2.40**
(commit `d57ce09` du 27 mars 2026) jusqu'à l'état courant du projet.

### Added
- **Migration complète depuis VetNutri 2** : import des animaux, consultations, rations,
  aliments, références nutritionnelles, équations et bibliographies, avec conversion des
  anciennes équations vers le moteur de calcul actuel et résolution des espèces, stades
  physiologiques, indications, races et unités historiques.
- **Énergie spécifique par espèce** pour les aliments, propagée dans la base de données,
  les calculs et les imports/exports JSON et Excel.
- **Nutriments personnalisés** : création, persistance, affichage, utilisation dans les
  équations et association à plusieurs références.
- **Édition en masse des références nutritionnelles**, avec filtres, sélection multiple et
  opérations groupées.
- **Gestion bibliographique enrichie** : import automatique par DOI, bibliographies liées
  aux aliments et module d'ajout d'une référence à plusieurs aliments.
- Lors de l'import CSV/Excel d'aliments, les références bibliographiques absentes de la
  bibliothèque locale sont désormais créées automatiquement avant d'être liées aux aliments.
- **Ajustement de ration sous contraintes** par programmation linéaire, afin de proposer
  automatiquement des quantités compatibles avec les objectifs nutritionnels sélectionnés.
- **Export PDF de l'analyse de ration**, comprenant la composition, les apports par
  ingrédient et des barres graphiques de comparaison aux repères nutritionnels.
- **Dialogue de composition détaillée des aliments**, accessible depuis les aliments d'une
  ration et depuis leur icône de consultation.
- **Dossiers d'examen** dans la liste des animaux, avec recherche par identifiant étudiant.
- **Import/export CSV des aliments sur iOS**, incluant la sélection et le partage de fichiers.
- Navigation au clavier améliorée dans les formulaires Compose (`Tab`, `Entrée`, `Échap`).
- Compatibilité Android avec les Chromebook et les appareils à grand écran.
- Infrastructure de tests Kotlin Multiplatform couvrant les modèles nutritionnels, les
  repositories, les migrations, les sauvegardes, la persistance et les protections d'import.

### Changed
- Les graphiques d'énergie et de nutriments utilisent désormais des règles de calcul
  cohérentes entre toutes les vues ; les références nutritionnelles constituent l'unique
  source des repères de calcul.
- Les calculs d'origine de l'énergie ont été harmonisés entre la composition des rations,
  les graphiques énergétiques et les analyses nutritionnelles.
- L'export PDF place la composition avant l'analyse, masque les nutriments sans données et
  colore les apports selon les ingrédients de la ration.
- L'import/export Excel des aliments prend en charge l'énergie par espèce et protège les
  retours chariot contenus dans les cellules.
- La vue d'édition d'une consultation a été réorganisée pour rendre les sections plus
  lisibles.
- L'internationalisation a été étendue aux principaux écrans d'administration, d'analyse,
  de références, d'animaux et de rations, avec compléments des traductions françaises,
  anglaises et chinoises.
- Les traitements de base de données et les repositories ont été optimisés : réduction des
  requêtes N+1, requêtes ciblées pour limiter la mémoire et amélioration des caches.
- L'architecture de l'application et de la navigation a été découpée en composants plus
  petits afin d'améliorer la maintenance et les performances.
- Les secrets d'accès aux services externes sont générés lors du build et ne sont plus
  stockés directement dans le code source.
- Le runtime du paquet Linux `.deb` est contrôlé afin de garantir sa compatibilité avec les
  processeurs ciblés.
- À chaque véritable relance de l'application mobile, l'écran de démarrage complet est de
  nouveau présenté pour permettre la mise à jour de la base ou l'activation du mode examen ;
  un simple passage en arrière-plan conserve l'écran courant.

### Fixed
- Correction de plusieurs incohérences dans les graphiques de ration : calcul des valeurs,
  position et libellé des rations, densité énergétique, répartition des nutriments et
  comparaison aux références.
- Les nutriments calculés ne peuvent plus devenir négatifs et la priorité de la valeur
  énergétique définie par équation est respectée.
- Correction de la persistance des nutriments personnalisés dans les aliments.
- Correction de l'édition des coefficients `K` des rations et amélioration de l'identification
  visuelle des ingrédients.
- Correction de la bibliographie absente dans le dialogue de composition d'un aliment.
- Correction des liens bibliographiques aliment ↔ référence lors des imports et exports.
- Protection des données de référence existantes lors d'une migration VetNutri 2 : les
  coefficients et les liens d'équations ne sont plus écrasés.
- Nombreuses corrections de migration VetNutri 2 concernant les quantités, unités, espèces,
  indications, races, rations orphelines, références de consultation et noms de colonnes des
  anciennes bases.
- Correction d'un risque de mémoire insuffisante lors du chargement de grandes bases
  d'aliments.
- Correction des crashs PDF liés au rendu SVG et remplacement des graphiques incompatibles
  avec iOS par un rendu HTML/CSS.
- Correction d'un crash iOS lors du formatage du nom d'un aliment et affichage du véritable
  logo sur l'écran de démarrage.
- Correction de l'encodage de certains onglets et ajout de traductions manquantes dans les
  vues d'analyse nutritionnelle.
- Correction des échanges avec JSONBin à la suite d'un audit de sécurité.

### Security
- Sauvegarde automatique avant migration, rotation des sauvegardes et contrôle d'intégrité
  SQLite afin de prévenir une perte ou un écrasement silencieux de la base.
- Protection anti-écrasement lors des imports : les données locales plus récentes sont
  conservées lorsque l'option correspondante est activée.
- Durcissement du partage JSON et retrait des clés de service du dépôt source.

### Historique Git analysé
- Point de départ réel : `d57ce09` — version 3.2.40 (27 mars 2026).
- Point d'arrivée : `5391d44` (30 juillet 2026).
- **173 commits** analysés, merges compris ; les commits de fusion, messages intermédiaires
  et doublons ont été regroupés par fonctionnalité.
- Le tag `v3.2.40` existant pointe sur un ancien commit (`a758da3`, 13 septembre 2025) et ne
  correspond pas au véritable commit de publication 3.2.40.

## 3.3.01

### Changed
- Bump de version applicative vers **3.3.01 (301)** sur Android, iOS et Desktop.

## 3.2.46

### Changed
- Harmonisation de l'affichage entre les vues **Apport** et **Composition** dans l'analyse de ration.
- Alignement des catégories et de leur ordre d'affichage entre les deux vues, avec prise en charge de la catégorie **Énergie**.
- Alignement de la logique de filtrage des nutriments: en mode filtré, les ratios d'analyse restent visibles même à 0.
- Uniformisation des libellés de catégories via les mêmes clés de traduction.

## 3.2.45

### Added
- Section Ordonnance enrichie avec des champs persistés par consultation : **Anamnèse**, **Examen clinique**, **Facteur nutritionnel clef**.
- Nouveau **Compte rendu (CR)** depuis la section Ordonnance :
  - bouton **Compte rendu** (prévisualisation HTML),
  - bouton **Copier le CR** (copie texte dans le presse-papiers).
- Contenu CR enrichi avec :
  - identification complète de l'animal (ID, nom, propriétaire, sexe, espèce, race, date de naissance, UUID),
  - date et objet de consultation,
  - poids de consultation,
  - coordonnées du vétérinaire,
  - rations actuelles/proposées détaillées (ingrédients + quantités),
  - conseils d'ordonnance détaillés.

### Changed
- Prévisualisation CR retravaillée avec une mise en forme structurée (sections/cartes/tableaux), inspirée de l'ordonnance.
- Export PDF du CR aligné sur la prévisualisation : export du **même HTML** (fidélité visuelle).
- Recherche de la liste des animaux étendue : prise en charge de la recherche par **ID animal**.
- Bloc "Animal" de l'ordonnance enrichi avec l'**ID animal**.
- Mémorisation du dernier dossier d'enregistrement desktop, avec persistance via la couche KMP de préférences (`PreferencesStorage`).
- Affichage des aliments harmonisé dans CR et ordonnance au format : **marque, gamme, nom aliment** (si les champs existent).

### Fixed
- Correction d'un mauvais routage d'export : l'export depuis la prévisualisation CR ne génère plus une analyse de ration.
- Correction d'appels `@Composable` hors contexte dans l'action de copie presse-papiers.
- Correction du rendu des champs de gamme absents : les valeurs `null` textuelles ne sont plus affichées dans le format des aliments.

## 3.2.40

### Changed
- Bump de version applicative vers **3.2.40 (240)** sur Android, iOS et Desktop.
- Alignement des métadonnées de version dans les ressources d'initialisation (`vetnutri_export_init.json`).

## 3.2.25

### Added
- **Analyse transversale (inter-consultations)** : nouvelle fonctionnalité permettant de comparer et d'analyser les résultats nutritionnels sur plusieurs consultations pour un même animal.
- **Analyse détaillée des aliments** : nouveaux écrans d'analyse (Sélection, Graphique, Détail) permettant une étude approfondie des apports nutritionnels des aliments.
- **Visualisations graphiques** : intégration de nouveaux types de graphiques (barres groupées et empilées) via KoalaPlot pour une meilleure lecture des analyses.
- **Curation nutritionnelle** : amélioration du rendu des nutriments avec des cartes dédiées (`cardNutrient`).
- Flux du mode examen avec capture de l'ID d'examen et de l'identifiant étudiant au démarrage.
- Métadonnées d'examen sur les animaux, stockées en base et incluses dans les exports JSON/API.
- Export examen vers jsonbin depuis la liste des animaux avec affichage et copie du BinID.
- Boîte de dialogue d'import rapide dans la liste des animaux (hors mode examen), avec scanner QR sur Android/iOS.
- Ouverture automatique de l'animal importé après un import rapide lorsqu'un seul animal est présent (y compris les imports « mise à jour uniquement »).
- ID d'exercice d'examen sur les animaux (stocké en base et inclus dans les exports JSON/API), requis à la création en mode examen.
- Les filtres d'analyse transversale prennent désormais en charge le couple ID d'examen + ID d'exercice.
- Ajout d'un module de notation d'examen (règles par exercice, notation par lot, corrections manuelles, stockage en base et export CSV).

### Changed
- Mise à jour de la structure de la base de données (version 29).
- Amélioration de la gestion des nutriments dans `NutrientUtils`.
- Optimisation de l'affichage de la liste et du détail des animaux pour intégrer les nouvelles analyses.
- « Import rapide » reste hors mode examen ; « Export examen » est affiché uniquement en mode examen.
- Recettes et conseils personnalisés restreints en mode examen.
- Les résultats d'import rapide affichent désormais le nombre d'animaux (et non le total des éléments importés).
- Import/Export Excel aliments : ajout de la colonne **Date dernière mise à jour** (prise en compte par l'option "importer seulement si plus récent").
- Import Excel aliments : si la date de dernière mise à jour est absente, elle est définie à la date du jour.
- Export Excel aliments : si la date de dernière mise à jour est absente, elle est définie à la date du jour.

### Fixed
- Le mode d'affichage "bullet" de l'analyse nutritionnelle ne revient plus en mode cartes après la mise à jour d'une quantité.
- Le clic sur une ration sélectionne désormais correctement la ration au premier clic même après édition (perte de focus forcée).
