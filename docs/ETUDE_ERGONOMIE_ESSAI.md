# Essai d'ergonomie — cas référés, annuaire, domaines validés (15 décembre 2026)

Essai réel de la version web, en local, avec des comptes fictifs. Il complète l'étude faite sur le code
(`docs/ETUDE_ERGONOMIE_CAS_REFERES.md`). Aucun code de l'application n'a été modifié.
Captures : `docs/ergonomie-captures/` (lettre = parcours).

## Montage

- **Serveur** : MariaDB et PHP 8.6 (Homebrew), 23 migrations jouées.
  - Configuration tirée de `config.sample.php` : clé maître locale, courriels écrits en fichiers,
    `registration.challenge` à faux, `http.rate_*` à 0.
  - Servi par `php -S localhost:8080` avec un petit routeur : `/api/` va à `server/public/index.php`, le reste
    à `composeApp/build/siteWeb`.
  - Catalogue publié par `exportCatalogRows` puis `import-catalog.php` (521 762 lignes).
  - `/api/v1/health` répond `ok`.
- **Comptes fictifs** (tous en `@example.org` ou `@vetagro-sup.test`) :
  - un administrateur avec TOTP ;
  - Dr Martin, référente inscrite à l'annuaire (nutrition, néphrologie) ;
  - Dr Durand, responsable de la « Clinique des Tilleuls » ;
  - Pr Bernard, enseignante, responsable de l'« École vétérinaire d'essai », inscrite à l'annuaire ;
  - Lucas Leroy, étudiant inscrit à l'école ;
  - Dr Roux, inscrite pendant l'essai après une invitation par courriel ;
  - Camille Dupont (étudiante) et Dr Morel (enseignant), inscrits par le domaine validé.
- **Animaux** : Filou (chien, IRC ; l'anamnèse contient « propriétaire Mme Lefèvre »), Mina, Vanille et Rex.
- **Navigateur** : Chromium sans interface (Playwright), en 1280×800 et 400×800.
- **Artefacts de l'essai** :
  - une frappe rapide perd des caractères dans les champs Compose (« onjour ») ; à vérifier à la main, mais
    sans doute dû à l'automate ;
  - le pré-tri signale « outil automatique » à cause de l'agent du navigateur sans interface.

## Parcours réalisés

| | Parcours | Actions | Résultat |
|---|---|---|---|
| a | Durand adresse Filou à Dr Martin par l'annuaire | ~12 | Envoyé. Dialogue difficile, lien vers la production |
| b | Leroy envoie Rex à Pr Bernard : par l'annuaire, puis par boîte de dépôt | ~6 et ~8 | Reçus tous deux, sous le même titre « Cas pour avis » |
| c | Durand envoie Mina à une adresse sans compte ; inscription, validation, ouverture | ~15 en tout | Reçu, mais étiqueté « Adressé par l'annuaire » |
| d | Martin ouvre, commente, duplique, rend son avis, envoie un retour de référé | ~17 | Fait, avec plusieurs surprises |
| e | Durand lit l'avis, les commentaires et le retour | ~6 | Deux endroits à consulter |
| f | Lecture seule et clôture | ~5 | La lecture seule fuit ; à la clôture, le cas disparaît sans avis |
| g | Administration : domaine `vetagro-sup.test` → école, rôle enseignant ; inscription d'une étudiante et d'un enseignant | ~6 (admin) + ~10 par inscription | **Fonctionne** : étudiante inscrite comme étudiante, enseignant membre « enseignant », actifs dès la confirmation |

Détails des parcours :
- **(a)** Annuaire ouvert dans un dialogue imbriqué. Le lien affiché pointe vers vetnutri.fr.
- **(b)** Enseignants proposés d'abord à l'étudiant (bien).
- **(c)** Courriel d'invitation envoyé, puis inscription par l'interface, validation par l'admin et ouverture
  du cas.
- **(d)** Le cas quitte « À traiter » dès le premier commentaire. La lecture « anonymisée » laisse le nom de la
  propriétaire.
- **(e)** L'avis se lit dans « Envoyés et suivi », les commentaires dans sa fiche, le retour dans la boîte de
  réception.
- **(f)** En lecture seule, une suppression d'aliment est acceptée à l'écran et « Exporter animal » reste
  disponible. À la clôture, le cas disparaît chez la référente, sans avis.
- **(g)** Aucune mise en attente. L'admin ne voit nulle part que ces comptes sont entrés par le domaine.

## Problèmes

### Bloquants

1. **Anonymisation incomplète : le nom de la propriétaire part dans l'anamnèse.**
   - Captures : `d05-anamnese-nom-proprietaire-non-anonymise.png`, `d03-fiche-lecture-anonymisee.png`.
   - Code : `Data/CasEnvoye.kt:124` (`anonymiserAnimal`). Les noms ne sont retirés que du résumé, de l'objectif,
     de l'observation et du compte rendu. Les champs de prescription (anamnèse, examen clinique…) partent tels
     quels.
   - Le dialogue promet pourtant « ces noms dans les textes ».
   - Correction : appliquer le même remplacement à **tous** les champs texte de la consultation et de la
     prescription. Ajouter un test qui parcourt les champs `String` de `ConsultationApi` par réflexion ou par
     liste exhaustive.
2. **Dialogue d'envoi : options inaccessibles.**
   - Captures : `c02-dialogue-options-inaccessibles-1280.png`, `a04-dialogue-envoi-boutons-chevauchent.png`,
     `a10-dialogue-envoi-400-depot-inaccessible.png`, `d12-dialogue-zone-vide-en-haut.png`.
   - En 1280×800, avec une adresse ajoutée et la section du délai affichée, on ne peut plus faire défiler
     jusqu'à « Lecture seule » ni au lien de dépôt ; Tab n'aide pas. En 400×800, les boutons recouvrent le champ
     de dépôt. Après défilement, une zone vide apparaît en haut ; le titre est coupé (`a03`).
   - Code : `View/CasView.kt:696`, `verticalScroll` dans le `text` d'un `AlertDialog`.
   - Correction : dialogue plein écran sous 600 dp ; au-delà, contenu borné en hauteur
     (`heightIn(max = …)` avec `weight`), boutons hors de la zone défilante.
3. **Lecture seule contournable.**
   - Captures : `e03-retour-lecture-seule-icones-actives.png`, `e04-lecture-seule-suppression-acceptee.png`,
     `d07-lecture-seule-champ-modifiable.png`, `f04-lecture-seule-exporter-disponible.png`.
   - Dans une fiche de lecture, la corbeille, le crayon et les champs de l'anamnèse restent actifs. Supprimer
     un aliment modifie l'affichage, l'analyse et les ancres des commentaires.
   - « Exporter animal » reste offert sur un cas « lecture seule » : on duplique par l'export, ce qui annule
     l'option.
   - Code : `ViewModel/AnimalDetailViewModel.kt:1241`, `removeAlimentFromRation` sans `ecritureAutorisee()` ;
     même vérification à faire sur les autres écritures de ration.
   - Correction : contrôle dans chaque action d'écriture ; icônes et champs masqués quand `lectureSeule` ;
     « Exporter » masqué pour un cas `readOnly`.
4. **Liens de cas et de boîte de dépôt toujours vers la production.**
   - Captures : `a07-resultat-envoi-lien-production.png`, `b03-boite-depot-lien-production.png`,
     `b04-depot-verifie.png`.
   - En web, `AppPrincipale.kt:327` construit `site` depuis `synchronisation.etat.adresseServeur`, vide hors
     application installée, donc `PagesLegales.SITE_PAR_DEFAUT`.
   - Sur un serveur de test ou de préproduction, chaque lien envoyé pointe vers vetnutri.fr.
   - Correction : en web, prendre l'origine de la page (`window.location.origin`, via `OptionsApplication`).

### Gênants

5. **Le cas disparaît de « À traiter » au premier commentaire.**
   - Capture : `d08-cas-disparu-du-filtre-a-traiter.png`.
   - Le passage automatique à `in_progress` le range dans « En cours », sans transition visible.
   - Correction : garder « En cours » dans « À traiter », ou annoncer le changement de filtre.
6. **À la clôture, le cas disparaît chez le destinataire, sans avis, avec ses commentaires.**
   - Captures : `f03-cas-clos-disparait-chez-le-referent.png`, `f02-cas-clos-message-lien-retire.png`.
   - Chez l'auteur, le message reste l'ancien « Lien retiré : … » (`CasViewModel.kt:298`, `cas.lienRetire`).
     La carte garde « 2 à traiter » et la pastille « Sous 48 heures ».
   - Correction : chez le destinataire, carte « Clos par l'auteur » en lecture (ou au moins un message).
     Message « Cas clos ». Masquer urgence et compteurs d'un cas clos.
7. **« Ouvert par 1 compte(s) » à côté de « pas encore ouvert ».**
   - Capture : `a08-suivi-ouvert-par-1-pas-encore-ouvert.png`.
   - `server/src/Cases/SharedCases.php:829` compte toutes les lignes `shared_case_access`, adressées comprises.
     Le texte est rendu à `View/CasView.kt:366`.
   - Correction : ne compter que `seen_at` non nul ; sinon retirer la ligne, puisque `recipients` dit déjà
     tout.
8. **Cas reçu par courriel étiqueté « Adressé par l'annuaire ».**
   - Capture : `c07-recu-par-courriel-dit-annuaire-400.png`.
   - Code : `View/CasView.kt:371`, `cas.adresse` (`strings_fr.json:3208`) pour tout `addressed`.
   - Correction : libellé selon `via_email` ou un texte neutre (« Adressé directement »).
9. **Auteur de la consultation faux dans la fiche de lecture.**
   - Capture : `d04-auteur-consultation-faux-et-crayon.png`.
   - La ligne affiche « Créée par Dr Claire Martin » (la lectrice) au lieu de l'auteur.
   - Correction : ne pas afficher `AuteursConsultations` pour une fiche importée (préfixe `copie-`), ou la
     reprendre du cas.
10. **Retour de référé : trop facile à mal rattacher, mal identifié.**
    - Captures : `c01-retour-propose-sur-fiche-sans-rapport.png`, `d11-retour-de-refere-dialogue.png`,
      `d14-retour-envoye-titre-generique.png`, `e02-retour-recu-boutons-destinataire.png`,
      `e01-suivi-avis-rendu.png`, `e05-auteur-lit-commentaires.png`.
    - Le sélecteur est proposé sur toute fiche dès qu'un cas reçu est ouvert (`View/CasView.kt:717`),
      Mina comprise.
    - Le titre reste « Cas pour avis » et les options de délai s'affichent.
    - Chez l'auteur d'origine, le retour arrive anonymisé (son propre animal devient « Animal anonyme »). Il
      porte « Marquer en cours » / « Rendre mon avis » (G5). La carte d'origine ne mentionne pas le retour.
    - Correction :
      - présélectionner le cas d'origine seulement depuis un duplicata (`casRecuDOrigine`), sinon le cacher
        derrière « C'est un retour de référé » ;
      - titre par défaut « Retour : <titre d'origine> » ;
      - anonymisation décochée par défaut pour un retour ;
      - pas d'actions de destinataire sur un retour ;
      - lien « Retour reçu » sur la carte d'origine.
11. **Deux cas, deux duplicatas indiscernables.**
    - Captures : `b06-deux-cas-pour-avis-indistincts-400.png`, `d09-duplicata-sans-navigation.png`,
      `d10-duplicata-animal-anonyme.png`.
    - Le titre par défaut « Cas pour avis » est le même pour tous les cas : l'enseignante reçoit deux
      « Cas pour avis » de Lucas Leroy.
    - Le duplicata s'appelle « Animal anonyme ». « Dupliquer » ne mène pas à la fiche créée et reste
      disponible.
    - Correction : titre par défaut avec espèce et motif (« Chien, IRC — avis nutrition ») ; duplicata nommé
      d'après le titre du cas ; ouvrir le duplicata ; bouton remplacé par « Ouvrir mon duplicata ».
12. **Ouverture d'un cas : environ 6 s sans indicateur** (G15 confirmé).
    - Capture : `d02-ouverture-sans-indicateur.png`.
    - Correction : indicateur sur la carte pendant `importerCasRecu`.
13. **« Rendre ma copie » montré à tout compte connecté, en bouton plein au-dessus d'« Envoyer pour avis ».**
    - Capture : `a02-fiche-praticien-rendre-ma-copie.png`.
    - Code : `View/AnimalDetailView.kt:662`, `sessionExamens && !lectureSeuleExamens`, contrairement au
      commentaire « étudiant inscrit ».
    - Correction : ne le montrer qu'à un compte inscrit dans une école (`/student/schools` non vide).
      « Envoyer pour avis » en bouton principal pour un praticien.
14. **Invitation par courriel puis inscription : le cas attendu n'apparaît nulle part.**
    - Captures : `c03-adresse-confirmee-attente-validation.png`,
      `c04-attente-validation-choisissez-un-espace.png`, `c05-admin-valide-invitee-sans-contexte.png`.
    - Le courriel mène à la racine du site, pas au formulaire d'inscription. Il dit « dès votre compte validé »
      sans délai.
    - En attente, l'écran affiche « Choisissez un espace » sans aucun espace. Il parle de « confirmation » au
      lieu de « validation ».
    - L'administrateur ne voit pas que la personne est invitée par Dr Durand.
    - Correction :
      - lien direct vers l'inscription, adresse préremplie ;
      - écran d'attente dédié (« Un cas vous attend ; il apparaîtra dès la validation ») ;
      - signal « invitée par un cas » dans le pré-tri.
15. **Boîte de dépôt non reprise automatiquement.**
    - Capture : `b05-depot-plus-prerempli.png`.
    - Après un dépôt, le champ est vide à l'envoi suivant ; seul un lien discret « Reprendre mon dernier lien
      de dépôt » le remplit. C'est acceptable (B1 de l'étude précédente en grande partie corrigé), mais
      l'étudiant doit savoir le chercher sous les options repliées.
    - Correction : proposer la dernière boîte en tête du dialogue (« Déposer dans Promo A4 nutrition »).
16. **Petit écran (400 px).**
    - Captures : `c06-barre-haut-400-icones-ecrasees.png`, `c07-…`, `c08-commentaires-dialogue-400.png`,
      `c09-bandeau-titre-coupe-400.png`, `b02-enseignant-boite-400-titre-generique.png`.
    - Icônes de la barre écrasées : Paramètres réduit à un point.
    - Actions de carte coupées (« Rendre m »), filtres et onglets coupés.
    - Le panneau de commentaires s'ouvre en dialogue plein écran dès l'arrivée.
    - Correction : menu « ⋮ » au-delà de trois icônes ; actions de carte en `FlowRow` ; panneau fermé par
      défaut sous 960 dp.

### Mineurs

17. Textes périmés : « Il s'ouvre par un lien » (`strings_fr.json:3095`, `cas.aide`), alors que les cas
    adressés n'en ont plus (`d01-boite-reception-referent.png`). Même chose pour `cas.lienRetire`
    (voir le point 6).
18. Annuaire : la recherche ne filtre ni à la frappe ni par Entrée, seulement par « Chercher » (M1 confirmé,
    `a05-annuaire-dialogue-imbrique.png`). Dialogue dans un dialogue. L'école de l'étudiant n'est pas mise en
    avant (`b01-etudiant-enseignants-proposes.png`).
19. Les options de délai n'apparaissent qu'après l'ajout d'un destinataire (`a06-dialogue-envoi-rempli.png`) :
    la hauteur du dialogue change sous le curseur.
20. Titre du bandeau coupé sans points de suspension (M3 confirmé, `c09`).
21. Menu du compte → « Compte et synchronisation… » ouvre Paramètres sur l'onglet Interface. L'administration
    du site est à environ 4 actions (`g01-compte-ouvre-onglet-interface.png`).
22. Page de confirmation d'adresse en vert, hors de la charte teal (`c03`, `g05-enseignant-domaine-actif.png`).
23. Panneau de commentaires : 3 à 4 actions par commentaire (`d06-commentaires-panneau.png`).
24. Domaines validés (`g02-domaine-ecole-role.png`, `g03-domaine-ajoute-formulaire-non-reinitialise.png`,
    `g06-comptes-domaine-sans-mention.png`) :
    - après « Ajouter le domaine », l'organisation et le rôle restent sélectionnés (risque d'ajouter un second
      domaine à la même école par mégarde) ;
    - rôles en minuscules et « aucun (étudiants seulement) » peu clair ;
    - la carte d'un compte entré par un domaine ne le dit pas (utile pour un retrait de domaine) ;
    - la confirmation passe par une page intermédiaire « Confirmer mon adresse » (un clic de plus, voulu
      contre les robots de messagerie, mais non expliqué).
    - En revanche, côté étudiante l'écran « Examens en ligne » montre bien l'école
      (`g04-etudiant-domaine-inscrit-ecole-400.png`). L'enseignant est membre « enseignant » de l'école, avec
      un espace personnel à part.

## Ce que l'essai confirme ou contredit de l'étude précédente

- **Corrigé** :
  - G4 : « Rendre mon avis » avec confirmation (`d13`) ;
  - G8 : message neutre après envoi par adresse ;
  - titre par défaut sans nom d'animal ;
  - texte d'anonymisation plus précis ;
  - « Clore le cas après 30 jours ».
- **Partiellement corrigé** :
  - B1 : boîte de dépôt reprise par un lien, pas d'office (point 15) ;
  - B2 : le retour de référé est possible, mais proposé sur n'importe quelle fiche et mal identifié (point 10).
- **Confirmé** :
  - G3 : commentaires, avis et retour à trois endroits ;
  - G5 : actions de destinataire sur un retour ;
  - G7 : lien encore affiché après un envoi adressé ;
  - G9 et G10 : petits écrans ;
  - G15 : ouverture sans indicateur ;
  - M1 : recherche de l'annuaire ;
  - M3 : bandeau coupé.
- **Non vu par l'étude sur le code (trouvé à l'essai)** :
  - fuite d'anonymisation (point 1) ;
  - dialogue d'envoi non défilable (point 2) ;
  - lecture seule contournable (point 3) ;
  - liens vers la production (point 4) ;
  - compteur « Ouvert par » faux (point 7) ;
  - auteur de consultation faux (point 9) ;
  - disparition du cas clos chez le destinataire (point 6).
- **Domaines validés (nouveau)** : le rattachement fonctionne comme prévu ; seulement des remarques mineures
  (point 24).
