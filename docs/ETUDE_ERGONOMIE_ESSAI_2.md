# Second essai d'ergonomie : auteurs des consultations, choix des destinataires, référé (16 décembre 2026)

Essai réel de la version web (commit `ba704d67`), sur un serveur local monté pour l'occasion, avec des comptes
fictifs. Il fait suite au premier essai (`docs/ETUDE_ERGONOMIE_ESSAI.md`) et vérifie les corrections du commit
`ba704d67`. Aucun code de l'application n'a été modifié.
Captures : `docs/ergonomie-captures-2/`. La lettre donne le parcours : a et e = auteur (Dr Durand),
p = collègue (Dr Petit), d = référente (Dr Martin), b = école, c = invitation par courriel, f = petit écran.

## Montage

- **Serveur** : MariaDB 13 et PHP 8.6 (Homebrew). Base neuve `vetnutri2`, 23 migrations jouées.
  - Configuration tirée de `server/config/config.sample.php`, avec une clé maître locale créée par
    `bin/genkey.php`, les courriels écrits en fichiers, `registration.challenge` à faux et `http.rate_*` à 0.
  - Servi par `php -S localhost:8080` et un petit routeur : `/api/` va à `server/public/index.php`, le reste
    à `composeApp/build/siteWeb`.
  - Site construit par `./gradlew :composeApp:siteWeb`. Catalogue publié par `exportCatalogRows` puis
    `bin/import-catalog.php` (version 1, 521 762 lignes).
  - Aucune requête vers vetnutri.fr.
- **Comptes fictifs** (`@example.org`) :
  - un administrateur avec TOTP ;
  - « Clinique des Tilleuls » : Dr Anne Durand (responsable) et Dr Paul Petit (vétérinaire, entré par une
    clé d'invitation) ;
  - Dr Claire Martin, référente inscrite à l'annuaire (nutrition, néphrologie) ;
  - Pr Sophie Bernard, responsable de l'« École vétérinaire d'essai », inscrite à l'annuaire ;
  - Lucas Leroy, étudiant inscrit à l'école ;
  - Dr Lea Roux, confrère sans compte, invitée par courriel pendant l'essai puis inscrite par l'interface.
- **Données** :
  - Filou (chien, insuffisance rénale chronique) et Pacha (chat) dans la clinique. La 1ʳᵉ consultation de
    Filou a été créée par Durand (amorcée par l'API, sous son compte).
  - **Petit** a ajouté par l'interface une consultation de contrôle, puis modifié celle de Durand, puis
    dupliqué la sienne. Filou compte alors 3 consultations de deux auteurs.
  - Rex est dans l'espace personnel de l'étudiant ; Vanille, dans celui de Martin.
- **Navigateur** : Chromium sans interface (Playwright), un contexte par personne, en 1280×800 et 400×800.
- **Artefacts de l'automate** (à ne pas compter comme défauts) :
  - **Frappe tout de suite après un clic.** Les caractères tapés dans la seconde qui suit le clic sur un champ
    arrivent dans le désordre (« Bonour », « controledeDr Petit », « confirme)R »). Avec une pause d'une
    seconde après le clic, la saisie est exacte, même à 70 ms par caractère. Artefact probable. À vérifier
    une fois à la main avec une frappe rapide dans un champ multiligne (commentaire, message).
  - **Pré-tri.** Il signale « envoyée par un outil automatique » pour l'inscription de Dr Roux (`c04`).
  - **Pastille absente** sur la liste de Martin au premier passage. Le script avait déjà lu le cas par l'API,
    ce qui l'a marqué comme lu.
  - **Fiche « Animal anonyme » restée dans la liste de Martin** (`d22`). Le pilote a été relancé alors
    qu'elle lisait un cas, ce qui revient à fermer l'onglet. Le défaut est réel (problème G5) ; seule la
    manière de le provoquer vient de l'essai.

## Tableau des parcours

| | Parcours | Actions | Résultat |
|---|---|---|---|
| p | Petit (clinique) ajoute une consultation à Filou, modifie celle de Durand | ~12 | Fait ; « Créée par / modifiée par » exact sur les cartes (`p01`, `p02`) |
| a | Durand adresse Filou à Martin par l'annuaire (1280) | **4 clics** + nom tapé (facultatif) | Envoyé, mais **sans la consultation de Petit** : page de Durand périmée (`a01`) |
| a′ | Durand veut l'adresser à son collègue Petit | impossible par l'annuaire ; par adresse : 3 actions + l'adresse | « Aucune inscription ne correspond » (`a04`) |
| d | Martin ouvre (12 à 15 s, indicateur présent), commente, duplique, renvoie un retour, rend son avis | ~11 | Fait ; aucun moyen de savoir qui a fait quelle consultation |
| e | Durand lit l'avis, les commentaires et le retour | 3 clics (icône, onglet, « Retour reçu de … ») | Fait ; le retour arrive anonymisé, sans auteurs, sans différence avec sa fiche |
| e′ | Second envoi du même animal à Martin **et** Pr Bernard (fiche vivante, non anonymisée, lecture seule) | 5 clics (Martin n'est pas proposée d'office) | Envoyé ; second cas sans lien avec le premier (`d11`) |
| b′ | Pr Bernard ouvre ce cas, déjà ouvert par Martin | 1 clic | **Refusé** : « Cet identifiant n'est pas disponible » (`b03`) |
| f | Durand (400 px) adresse Pacha à Martin (annuaire) + Petit et Roux (adresses) | 2 (tiroir) + 3 + 2×(clic, adresse, Ajouter) + 1 | Envoyé aux trois (`f05`) |
| c | Dr Roux : courriel → `/#inscription` → confirmation → validation par l'admin → ouverture | ~12 (Roux) + 5 (admin) | Fait ; « Un cas vous attend » ; l'écran d'attente reste « Choisissez un espace » (`c03`) |
| c′ | Martin ouvre le cas de Pacha, déjà ouvert par Roux | 1 clic | **Refusé**, même erreur (`d21`) |
| b | Leroy (400 px) envoie Rex à Pr Bernard | 5 clics | Reçu ; enseignants proposés d'abord (`b01`) |
| g | Durand clôt le premier cas | 2 clics + confirmation | « Clos par l'auteur » chez Martin, carte gardée (`d20`) |

## Problèmes

### Bloquants

**B1. Un cas ne s'ouvre que pour le premier destinataire.**
- Vu :
  - Pr Bernard ne peut pas ouvrir « Filou · … » après Martin (`b03`) ;
  - Martin ne peut pas ouvrir « Pacha » après Dr Roux (`d21`) ;
  - message affiché : « Enregistrement impossible : Cet identifiant n'est pas disponible : créez la ligne sous
    un nouvel identifiant. »
- Conséquence : l'envoi à plusieurs destinataires (jusqu'à 5, mis en avant par le dialogue) et le cas
  annoncé par courriel à plusieurs personnes ne marchent que pour le premier qui ouvre.
- Cause :
  - la fiche de lecture est importée sous `copie-<cas>-0-<id d'origine>` (`Data/CasEnvoye.kt:110`,
    `NUMERO_LECTURE = 0` ; `Data/CopieExamenEnLigne.kt:32`). Ce préfixe est le même pour tous les lecteurs ;
  - côté serveur, la clé d'une ligne est globale. Une clé déjà prise par un autre espace, même supprimée,
    est refusée (`server/src/Sync/SyncService.php:488-490`, `identifiantIndisponible`) ;
  - vérifié en base : `copie-f1e908ee-…-0-…` existe dans l'espace de Martin (supprimée au retour),
    `copie-faee45fe-…-0-…` y est encore.
- Le duplicata (`…-1-`) est sans doute touché de la même façon (non essayé).
- Correction :
  - faire entrer le lecteur dans le préfixe (`copie-<cas>-<espace ou compte>-0-`, ou une empreinte courte
    des deux) ;
  - même chose pour le duplicata ;
  - test : deux destinataires ouvrent puis dupliquent le même cas
    (`ExamensEnLigneTest.ficheDeLectureDUnCasImporteePuisRetiree` avec un second compte).

**B2. Le cas part avec la fiche de la page, périmée : les consultations du collègue manquent, sans
avertissement.**
- Vu :
  - Durand a ouvert la clinique avant que Petit n'ajoute son contrôle. Sa fiche Filou n'en montre qu'une,
    avec l'ancien objectif. La ligne d'auteur de la même carte, relue sur le serveur, dit pourtant
    « modifiée par Dr Paul Petit » (`a01`) ;
  - le cas envoyé contient 1 consultation au lieu de 2 (vérifié dans le contenu du cas). La référente demande
    « Qui a vu le chien ? Je ne vois pas le contrôle annoncé » (`d09`) ;
  - la **fiche vivante** ne suit pas davantage les modifications du collègue. Après le doublon de Petit, Durand
    ouvre puis quitte Filou : le cas reste à 2 consultations (`e10`). Il ne passe à 3 qu'après « Actualiser »,
    caché dans le menu du compte (`e11`).
- Cause :
  - `CasViewModel.envoyer` → `preparerCasAEnvoyer(exporter(), …)` (`ViewModel/CasViewModel.kt:282`) et
    `actualiserCasVivants` (`:303`) exportent l'animal du magasin de la page ;
  - ce magasin est lu une fois à l'ouverture de l'espace (`EnLigne/MagasinEnLigne.kt:91`, `charger`), puis à la
    demande ;
  - les auteurs, eux, sont relus à chaque ouverture (`View/ConsultationsView.kt:44-53`).
- Correction :
  - relire l'animal sur le serveur (`GET …/sync?since=` de l'espace) juste avant d'exporter un cas, à l'envoi
    comme à la mise à jour d'une fiche vivante ;
  - si des lignes ont changé depuis l'affichage, le dire dans le dialogue : « La fiche a été modifiée par
    Dr Petit depuis son ouverture : elle a été relue » ;
  - plus largement, relire l'animal à l'ouverture de sa fiche en web.

### Gênants

**G1. Lecture seule : l'onglet Consultations reste modifiable en apparence.**
- Vu (`d05`, `d06`, `d07`, `d12`, `d13`) :
  - dans une fiche de lecture, le crayon ouvre le formulaire complet, les champs acceptent la saisie et ✓ ne
    fait rien, sans message ;
  - « Dupliquer » et le bouton + sont présents ;
  - la corbeille propose « Supprimer la consultation ? », la confirmation ne fait rien.
- Les écritures sont bien bloquées (la correction du commit tient). L'écran laisse croire le contraire, et la
  référente perd sa saisie.
- Cause : `View/ConsultationsView.kt:225` (`onEdit`), `:232` (`onDuplicate`), `:308` (FAB). Aucune lecture de
  `viewModel.lectureSeule`, alors que `RationsGrille.kt:104` et `RationsEnTete.kt:110` la lisent.
- Correction : masquer crayon, duplication, corbeille et bouton + quand `lectureSeule` ; un clic sur la carte
  ouvre le détail en lecture.

**G2. Le destinataire ne sait jamais qui a fait quelle consultation.** Voir la section « Auteur des
consultations ».

**G3. Choisir un destinataire : pas de collègues, pas de contacts récents.** Voir la section « Choix des
destinataires ».

**G4. Les commentaires d'un cas sont vus de tous ses destinataires, sans que personne le sache ; le co-auteur
en est exclu.**
- Vu :
  - Pr Bernard voit « 1 nouveau commentaire » : c'est celui de Martin (`b02`, lu aussi par l'API) ;
  - rien dans le dialogue d'envoi ni dans le panneau ne dit que les destinataires se lisent entre eux, ni qui
    ils sont (`recipients` est nul côté destinataire) ;
  - Petit, auteur de la consultation commentée, n'a aucun accès au cas : `GET /cases` vide pour lui.
- Correction :
  - dans le dialogue, à partir de 2 destinataires : « Les destinataires voient les commentaires les uns des
    autres » ;
  - dans le panneau : « Lu aussi par : … » ;
  - voir C2 pour le collègue.

**G5. Fiches de lecture : restes et espace partagé.**
- Une fiche de lecture n'est retirée qu'au retour de la fiche (`ExamGradingViewModel.retirerFichesDeLecture`,
  `ViewModel/ExamGradingViewModel.kt:854`). Fermer l'onglet en lisant la laisse dans la base, sous le nom
  « Animal anonyme » (`d22`). C'est aussi elle qui provoque B1 chez les autres destinataires.
- Le retour de référé ouvert par Durand a été importé dans **l'espace de la clinique**, celui qui était ouvert.
  Vu en base : `copie-116403d1-…-0-…` dans l'espace `a8e103ca`, supprimée ensuite. Pendant la lecture, Petit
  peut voir passer cette fiche dans la liste commune.
- Correction :
  - au chargement de l'écran des cas, retirer les fiches `copie-<cas>-0-` qui traînent ;
  - importer les fiches de lecture dans l'espace personnel du lecteur, ou les garder en mémoire sans les
    écrire.

**G6. Deux envois du même animal ne se rattachent pas, et l'auteur peut commenter ce que le destinataire n'a
pas.**
- Chez Martin : « Cas pour avis · Chien · Insuffisance rénale… » et « Filou · Chien · Contrôle… », sans lien
  entre les deux (`d11`).
- Chez l'auteur, le panneau du cas affiche sa fiche du moment. On peut y commenter la consultation du 16/12,
  absente de la copie figée (`e04`), sans avertissement.
- Une copie figée n'a pas « Mettre à jour » : l'auteur doit refaire un envoi.
- Correction :
  - « Envoyer une version à jour à Dr Martin » sur la carte d'un cas figé (nouveau contenu, même fil de
    commentaires) ;
  - dans le panneau, griser et marquer « absent de la copie envoyée » ce qui n'est pas dans le contenu du cas.

**G7. Le filtre « À traiter » se vide au premier commentaire** (point 5 du premier essai, non corrigé).
- Après son commentaire, la référente revient sur « À traiter (0) – Aucun cas ici » (`d10`).
- Un cas « En cours » qui reçoit une réponse de l'auteur reste dans « En cours ».
- Cause : `Cas/SuiviCas.kt:44-45`.
- Correction : « À traiter » = nouveaux et en cours, ou nouveaux plus tout cas qui a du nouveau ; ou ouvrir
  l'onglet sur « Tous ».

**G8. Invitation : l'attente de validation reste « Choisissez un espace / En attente de confirmation ».**
- Point 14 du premier essai, en partie corrigé (`c03`).
- Le formulaire et la page de connexion disent bien « Un cas vous attend » (`c01`). L'écran d'après la
  connexion garde le titre « Choisissez un espace », sans espace, et parle de « confirmation » pour une
  validation (`strings_fr.json:2876`, `compte.attente.validation`).
- Correction : titre « Inscription en attente de validation », « confirmation » remplacé par « validation »,
  rappel « Un cas vous attend » quand le compte a une invitation.

**G9. Petit écran (400 px).**
- Carte de suivi : le titre se réduit à une colonne d'un mot par ligne (« Filou · Chien · Contr ole a 6
  semai nes ») quand les pastilles occupent la ligne (`f06`). Correction : pastilles sous le titre
  (`FlowRow`).
- Barre du haut :
  - le bouton ⋮ est écrasé en un point (`f02`) ;
  - son menu ne propose que « Exploration multiration » et « Analyses croisées », sans Paramètres (`f03`).
  - Le menu ajouté par le commit est donc à moitié efficace. Correction : réserver la largeur du ⋮ et y mettre
    Paramètres.
- Dialogue d'envoi : « Urgent » est coupé (`f04`).

### Mineurs

1. Un rechargement de la page redemande l'espace (`f01`) : retenir le dernier choisi.
2. Retour de référé reçu : il reste « À traiter » chez l'auteur, sans action pour le classer (`e09`). Ajouter
   « Lu » ou « Classer ».
3. Message d'après l'envoi :
   - le même pour un cas adressé par l'annuaire ou un retour : « une adresse sans compte reçoit une
     invitation » (`d17`, `strings_fr.json:3221`) ;
   - le lien reste affiché, ce que le premier essai avait déjà relevé (G7 de l'étude sur le code).
4. Suivi, destinataire par adresse :
   - la ligne porte « (compte existant : reçu dans l'application ; sinon invitation à s'inscrire) »
     (`strings_fr.json:3213`) ;
   - elle s'affiche même pour Dr Petit, membre de la clinique (`f06`) ;
   - écrire « courriel envoyé le … », puis « ouvert le … » quand c'est le cas.
5. Le message libre n'est pas anonymisé : « avis sur la ration de Filou » part dans un cas « propriétaire
   anonymisé » (`d04`). Ajouter une phrase sous le champ : « Le message part tel quel : n'y mettez pas de nom ».
6. Textes :
   - « Dr Anne Durand en est prévenu » (`strings_fr.json:3193`) ;
   - « Espace personnel · Espace personnel · responsable » dans le menu du compte de l'admin ;
   - « Modifier consultation » pour une nouvelle consultation (p) ;
   - « Fiche vivante : le lien suit vos modifications » pour un cas adressé sans lien (`strings_fr.json:3172`) ;
   - « Ces courriels se règlent dans l'écran des cas, onglet Annuaire » (courriels).
7. « Créée par … le 16/12/2026 08:08 » donne la date d'écriture sur le serveur, pas celle de la consultation
   (02/11). C'est ambigu quand une consultation est saisie après coup (`p01`). Préciser « saisie le ».
8. Le détail d'une consultation (panneau de droite) ne reprend pas « Créée par / modifiée par ».
9. « Dupliquer la consultation » crée la copie d'un clic, sans confirmation, à la même date.
10. Cas clos chez la référente : « Ouvrir mon duplicata » disparaît alors que le duplicata existe (`d20`).
11. Ouverture d'un cas : 12 à 15 s. L'indicateur « Ouverture du cas… » est là (`d03`), mais c'est long.
12. Inscription depuis l'invitation : l'adresse n'est pas préremplie (le lien du courriel n'en porte pas).

## Auteur des consultations

**Ce qui marche, dans l'espace partagé.**
- Petit et Durand, chacun dans la clinique, voient sur chaque carte de consultation « Créée par Dr Anne
  Durand le … · modifiée par Dr Paul Petit le … » (`p01`, `p02`, `e02`).
- La ligne est relue sur le serveur à chaque ouverture : elle est juste, même quand le contenu de la page ne
  l'est plus (`a01`).

**Ce qui manque dès que la fiche quitte l'espace.**

| Où | Cas anonymisé | Cas non anonymisé | Pourquoi |
|---|---|---|---|
| Fiche d'origine (auteur) | auteurs visibles | auteurs visibles | lus sur le serveur |
| Fiche de lecture (destinataire) | **rien** (`d05`) | **rien** (`d12`) | `ConsultationsView.kt:221` les masque pour une fiche `copie-…` (voulu depuis le premier essai, qui montrait la lectrice comme auteur) ; le contenu du cas n'en porte aucun |
| Duplicata (destinataire) | rien (`d15`) | rien | même préfixe ; et le serveur dirait « créée par Dr Martin » |
| Retour reçu par l'auteur | rien (`e08`) : son propre Filou lui revient « Cas pour avis · Chien … », sans dire qu'il en est l'auteur ni ce qui a changé | — | idem |
| Commentaires | nom et date de chaque commentaire, pour tous les lecteurs (`d09`, `e04`) | idem | stockés avec leur auteur |
| Carte du cas | « De Dr Anne Durand » (l'envoyeur seulement) | idem | — |

- `ConsultationApi` (`Data/ApiModels.kt:58`) n'a pas de champ d'auteur, et `preparerCasAEnvoyer` n'en ajoute
  pas. La seule trace de Petit est le message libre de Durand.
- La référente a dû demander par commentaire qui avait vu le chien (`d09`). Petit ne voit ni le cas ni le
  commentaire qui le concerne.

**Propositions.**
- **A1.** À l'envoi, joindre au cas, par consultation, « saisie par / modifiée par » (nom affiché et date),
  tiré de `AuteursConsultations` déjà chargé.
  - Le placer dans l'enveloppe du cas (`auteurs: Map<idConsultation, …>`) plutôt que dans `ConsultationApi`.
  - L'afficher dans la fiche de lecture et le duplicata, par `identifiantDansLeCas`, avec une marque : « (dans
    la fiche d'origine) ».
- **A2.** Anonymisation : les praticiens ne sont pas le propriétaire, mais leur nom peut désigner la clinique.
  - Ajouter une case « Montrer les noms des vétérinaires qui ont vu l'animal », cochée hors anonymisation.
  - En cas anonymisé, la laisser décochée et remplacer les noms par « Vétérinaire 1 / 2 », pour garder
    l'information « deux praticiens différents ».
- **A3.** En tête de la fiche de lecture, sous le bandeau, une ligne de résumé : « 3 consultations : Dr Durand
  (1), Dr Petit (2) ».
- **A4.** Retour reçu par l'auteur :
  - « Retour sur votre fiche Filou », avec un lien vers la fiche d'origine ;
  - liste des différences entre la consultation renvoyée et la sienne (moteur `Data/ComparaisonFiche` déjà
    présent pour les révisions du catalogue).
- **A5.** Un commentaire posé sur une consultation d'un collègue de l'espace devrait pouvoir lui être signalé
  (voir C2) : « Signaler à Dr Petit, auteur de cette consultation ».

## Choix des destinataires

**Mesures** (clics, hors frappe et défilement ; 400 px : +2 pour ouvrir le tiroir et le dialogue au lieu
d'un) :

| Destinataire | Actions | Remarques |
|---|---|---|
| Confrère de l'annuaire | 4 (Envoyer, Choisir dans l'annuaire, Adresser, Adresser le cas) | la recherche filtre à la frappe (corrigé) |
| Enseignant de son école (étudiant) | 4 à 5 | filtre « Enseignants » d'office (`b01`) ; l'école de l'étudiant n'est pas signalée |
| Même référent, second cas | 4, identique au premier | rien ne la met en avant (`e05`, `f04`) ; le titre proposé change ; le nouveau cas n'est pas rattaché au premier |
| Collègue de sa clinique | **pas par l'annuaire** (`a04`) ; par adresse : 3 + connaître l'adresse | il reçoit « Adressé à votre adresse électronique » ; le suivi l'affiche avec la mention « sinon invitation à s'inscrire » (`f06`) |
| Adresse électronique (sans compte) | 3 + frappe | invitation avec `/#inscription` (corrigé) |
| Plusieurs destinataires | +1 par personne de l'annuaire, +2 par adresse | marche à l'envoi ; **B1** empêche le 2ᵉ d'ouvrir ; **G4** (commentaires partagés en silence) |
| Retour de référé (depuis le duplicata) | 2 (Envoyer, Envoyer le retour) | présélectionné, titre « Retour : … », anonymisation décochée (corrigé) ; annuaire, adresse et délai restent affichés |

**Ce qui manque.**
- **Contacts récents** : rien ne rappelle « Dr Claire Martin – 2 cas envoyés, dernier il y a 5 min ».
- **Collègues** : les membres de la clinique (déjà listés dans « Organisation », `e12`) ne sont pas proposés.
  Le seul chemin est leur adresse, qu'il faut connaître.
- **Fil par animal** : rien ne dit « Filou a déjà été envoyé à Dr Martin (avis rendu) ».
- **Favoris** : pas de référent marqué comme habituel.
- **Visibilité mutuelle** : un destinataire ne sait pas qui d'autre a reçu le cas.

**Propositions.**
- **C1. Bloc « Récents » en tête du dialogue.**
  - Jusqu'à 5 comptes déjà adressés (annuaire, adresse, retour), lus dans `envoyes[].recipients` et
    `recus[].sender`, déjà chargés par `CasViewModel`.
  - Un clic les ajoute, sans passer par l'annuaire : 2 clics au lieu de 4 pour un référent habituel.
- **C2. Bloc « Collègues de Clinique des Tilleuls ».**
  - Tirés de `ServiceMembres` (`/workspaces/{id}/members`, ouvert à tout membre), pour l'espace ouvert.
  - Envoyés comme un cas adressé (`recipients` accepterait les membres d'un même espace, sans inscription à
    l'annuaire, côté serveur `Cases/SharedCases`).
  - Pour un collègue, proposer plutôt « Demander l'avis de Dr Petit sur cette fiche » : il a déjà la fiche
    dans la clinique. Un fil de commentaires sur la fiche partagée suffit ; ni copie ni anonymisation.
- **C3. Envoi précédent du même animal.**
  - Si l'animal a déjà un cas vers ce destinataire, l'annoncer : « Déjà envoyé à Dr Martin le 16/12 (avis
    rendu) ».
  - Proposer « Envoyer une version à jour dans le même cas » (voir G6) plutôt qu'un nouveau cas.
- **C4. Signaler l'école.** Chez l'étudiant, marquer « Votre école » sur les enseignants de ses écoles
  (`/student/schools`) et les placer en tête.
- **C5. Plusieurs destinataires.**
  - Corriger B1.
  - Ajouter une ligne « Les destinataires voient les commentaires les uns des autres », et une case « Envoyer
    un cas séparé à chacun ».
- **C6. Retour de référé** : masquer annuaire, adresse et délai quand le retour est choisi, pour ne garder que
  titre, message et options.

## Référé complet

Déroulé : Durand adresse → Martin ouvre (12 à 15 s), commente, duplique, renvoie un retour, rend son avis →
Durand lit l'avis et le retour.
- Côté auteur, « Envoyés et suivi » montre bien l'avancement :
  - « reçu, pas encore ouvert » ;
  - « en cours depuis … » ;
  - « avis rendu le … » ;
  - « Retour reçu de Dr Claire Martin », qui ouvre directement le retour (`e07`, `e08`).
- Le retour arrive dans la boîte de réception avec la pastille « Retour de référé », sans actions de
  destinataire (`e09`).
- Second référé au même référent : rien n'est plus court que le premier (voir C1 et C3), et les deux cas ne se
  rattachent pas (G6).

**Corrections de `ba704d67` vérifiées.**

| Point du premier essai | État |
|---|---|
| 1 Anonymisation de l'anamnèse | corrigé : « propriétaire […] » dans le contenu du cas ; seul le message libre garde les noms (mineur 5) |
| 2 Dialogue d'envoi | corrigé : défilement, boutons fixes, plein écran à 400 px (`f04`) ; « Urgent » coupé |
| 3 Lecture seule | partiel : rations, export et duplication bloqués ; onglet Consultations encore modifiable en apparence (G1) |
| 4 Liens vers la production | corrigé : `http://localhost:8080/#cas=…` (`a07`) |
| 5 « À traiter » au premier commentaire | non corrigé (G7) |
| 6 Cas clos | corrigé : « Clos par l'auteur » gardé chez la référente (`d20`), « Cas clos » chez l'auteur (`f08`) |
| 7 « Ouvert par 1 compte » | corrigé : lecteurs réels par destinataire (`e07`) |
| 8 Étiquette « Adressé par l'annuaire » | corrigé : « Adressé à votre adresse électronique » (`c05`) |
| 9 Auteur faux en lecture | corrigé (plus d'auteur faux), mais plus d'auteur du tout (section ci-dessus) |
| 10 Retour de référé | corrigé : replié hors duplicata, présélectionné depuis le duplicata, titre « Retour : … », anonymisation décochée, pastille, lien « Retour reçu » |
| 11 Titres et duplicatas indiscernables | corrigé : titre « espèce · motif », nom en clair si non anonymisé ; duplicata nommé d'après le titre et ouvert ; « Ouvrir mon duplicata » |
| 12 Ouverture sans indicateur | corrigé (indicateur), toujours lent |
| 13 « Rendre ma copie » | corrigé : absent pour un praticien, secondaire pour l'étudiant |
| 14 Invitation | partiel : lien `/#inscription`, « Un cas vous attend », « Invité par un confrère » chez l'admin (`c04`) ; écran d'attente inchangé (G8) |
| 16 Petit écran | partiel : actions en `FlowRow`, panneau des commentaires fermé ; barre du haut et titres de suivi (G9) |
| 18 Annuaire | corrigé : intégré au dialogue, filtre à la frappe |
| 21 / 22 Paramètres, page de confirmation | corrigé : « Compte et synchronisation… » ouvre l'onglet, page aux couleurs de l'application |

## Ce qui marche bien

- **Traçabilité dans la clinique** : la ligne « Créée par / modifiée par » est claire et juste (`p02`).
- **Dialogue d'envoi** :
  - annuaire intégré, recherche à la frappe, filtre « Enseignants » d'office pour un étudiant ;
  - bouton renommé « Adresser le cas » ou « Envoyer le retour » selon le cas ;
  - titre proposé utile, qui reprend le nom de l'animal quand on décoche l'anonymisation ;
  - avertissement rouge « Non anonymisé » (`e06`) ;
  - plein écran sur téléphone.
- **Suivi chez l'auteur** : états par destinataire datés, « 1 nouveau commentaire », lien « Retour reçu ».
  Le courriel « Retour de référé » part bien.
- **Référente** :
  - confirmation avant « Rendre mon avis » ;
  - duplicata ouvert directement, puis « Ouvrir mon duplicata » ;
  - retour présélectionné ;
  - commentaires accrochés à la consultation et aux aliments.
- **Invitation par courriel** : le lien ouvre l'inscription, « Un cas vous attend », l'admin voit « Invité par
  un confrère », et le cas apparaît dès la validation, libellé correctement.
- **Cas clos** : gardé chez la référente en « Clos par l'auteur », sans actions trompeuses.
