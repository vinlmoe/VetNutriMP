# Étude d'ergonomie et de design — cas pour avis et référés

Date : 15 décembre 2026. Étude faite par lecture du code (commit `fb2b577f`), sans exécution de
l'application : les nombres d'actions sont comptés sur le code, et ce qui n'a pas été vérifié à l'écran
est signalé « à vérifier ». Chemins abrégés : `View/` = `composeApp/src/commonMain/kotlin/fr/vetbrain/vetnutri_mp/View/`
(de même `ViewModel/`, `Cas/`, `Data/`, `Navigation/`) ; `strings` = `composeApp/src/commonMain/resources/strings_fr.json`.

---

## 1. Parcours principaux

### (a) Praticien qui adresse un cas à un référent de l'annuaire — environ 11 à 13 actions

1. Liste des animaux → ouvrir la fiche (1).
2. Sous 900 dp, ouvrir le tiroir (1) ; bouton « Envoyer pour avis ou correction » en bas du menu des
   sections, entre « Rendre ma copie » et « Retour » (`View/AnimalDetailView.kt:679-686`) (1).
3. Dialogue d'envoi : « Choisir dans l'annuaire » (1) → second dialogue (`View/AnnuaireCasView.kt:260`) :
   saisir un nom (1), « Chercher » (1) (la saisie ne filtre pas seule, alors que les boutons de type
   relancent la recherche aussitôt, `AnnuaireCasView.kt:114-123`), éventuellement un domaine (2),
   « Adresser » (1), « Terminé » (1).
4. Retour au premier dialogue : le délai souhaité n'apparaît qu'à ce moment (`CasView.kt:731`) ; le titre
   est prérempli avec **le nom de l'animal** (`CasView.kt:636`) ; message (1) ; « Adresser le cas » (1).
5. Écran de résultat : un lien est montré et à copier, alors que le référent a déjà reçu le cas
   (`CasView.kt:667-680`) ; « Fermer » (1).

Frictions : le bouton d'entrée est loin dans le menu ; dialogue dans un dialogue ; le titre dévoile
le nom de l'animal malgré « anonymiser » coché ; un lien de dépôt utilisé plus tôt reste prérempli
(voir problème B1).

### (b) Étudiant qui envoie son cas à son enseignant — 6 à 10 actions

Deux voies dans le même dialogue :
- **Boîte de dépôt** : coller le lien (champ placé tout en bas, `CasView.kt:772-788`) (1-2), « Vérifier »
  (1), « Déposer » (1). Le lien collé dans « Lien reçu » de la boîte de réception est aussi retenu
  (`CasViewModel.kt:188-194`), ce qui est utile mais invisible.
- **Annuaire** : les enseignants sont proposés d'abord à un compte non inscriptible (`Cas/Annuaire.kt:77`),
  puis même suite qu'en (a).

Frictions : « Rendre ma copie » (examen) et « Envoyer pour avis ou correction » sont côte à côte dans
le menu (`AnimalDetailView.kt:662-686`) ; un étudiant en examen peut se tromper de bouton. Trois façons
d'atteindre un enseignant (annuaire, adresse, dépôt) sont dispersées dans le dialogue.

### (c) Envoi à une adresse sans compte — 4 à 5 actions côté expéditeur

1. Saisir l'adresse (1) ; « Ajouter » (1, facultatif : une adresse valide non ajoutée part quand même,
   `CasView.kt:802` — bien, mais rien ne le dit).
2. Délai (1), « Adresser le cas » (1).
3. Message de résultat : « Cas adressé à x@y : il l'a déjà reçu, un courriel l'en a prévenu »
   (`strings` `cas.adresse.fait`, alimenté par les adresses saisies, `CasViewModel.kt:268`) : **faux** pour
   une adresse sans compte.
4. Suivi : la ligne « courriel envoyé le … (compte existant : reçu dans l'application ; sinon invitation
   à s'inscrire) » (`CasView.kt:265-270`) ne change jamais ; l'ambiguïté protège l'existence des comptes
   (choix volontaire), mais l'expéditeur ne sait pas si son cas a été lu tant que le destinataire
   n'apparaît pas dans la liste des comptes (supposé, à vérifier).

Côté destinataire : courriel d'invitation (`server/src/Mail/MailTemplates.php:272`) → inscription avec la
même adresse → confirmation du courriel → validation par un administrateur (`accounts.require_validation`,
vrai par défaut) → le cas apparaît. Pour un cas marqué « Urgent », ce délai n'est ni maîtrisé ni annoncé
à l'expéditeur.

### (d) Référent : réception, commentaires, avis, retour de référé — 15 à 20 actions

1. Courriel « Un cas vous est adressé » sans lien direct vers le cas (`MailTemplates.php:224-231`).
2. Icône des cas (pastille rouge, `Navigation/AppNavHost.kt:78-95`) → Boîte de réception, filtre
   « À traiter » → carte → « Ouvrir la fiche » (import d'une fiche de lecture, `AppNavHost.kt:515-527`) (2-3).
3. Panneau des commentaires ouvert d'emblée ; à côté de la fiche au-delà de 600 + 360 dp, sinon dans
   un `Dialog` plein écran (`AnimalDetailView.kt:209-212, 270-281`). Chaque commentaire : bouton
   « Commenter » → `AlertDialog` (nature, texte, « Publier ») (3 actions par commentaire).
4. « Retour aux cas » → sur la carte, « Avis rendu » (`CasView.kt:227`) : part tout de suite, sans
   confirmation, et envoie un courriel à l'auteur (`server/src/Cases/SharedCases.php:533`).
5. **Retour de référé** : sur la carte, « Dupliquer dans ma base » (`CasView.kt:234`) → message en haut
   de l'écran « la fiche est dans votre liste d'animaux » ; aucune navigation vers la fiche
   (`AppNavHost.kt:547-556`) → retour à la liste → retrouver l'animal (même nom que chez l'auteur) → l'ouvrir
   → modifier → menu → « Envoyer pour avis ou correction » → la case « Retour de référé à … » apparaît,
   cochée, **après** la relecture silencieuse des cas reçus (`CasView.kt:649-651`) → « Envoyer le retour ».

Ruptures : le retour n'est proposé que si la fiche est un duplicata (`Cas/Annuaire.kt:88-91`) **et** que le
cas est encore dans la liste des cas reçus. Un cas reçu en « lecture seule » ne peut pas être dupliqué
(`CasView.kt:233`) : **aucun retour de référé n'est alors possible**, bien que le serveur l'accepte
(`SharedCases.php:102-108` ne vérifie que l'accès). Un cas « retiré de ma liste » perd aussi le retour.

### (e) Praticien qui lit le retour — 5 à 7 actions, en deux endroits

1. Courriel « Retour de référé » ou « Avis rendu » → icône des cas.
2. Les commentaires du référent sont sur le cas d'origine, onglet « Envoyés et suivi » ; le retour
   (fiche modifiée) est dans la « Boîte de réception », pastille « Retour de référé »
   (`CasView.kt:370`). Il faut ouvrir les deux.
3. La carte du retour porte les boutons d'un destinataire ordinaire : « Marquer en cours », « Avis
   rendu » (`CasView.kt:217-231`) ; ce dernier enverrait un courriel « avis rendu » au référent, sens
   inversé.
4. Pour reprendre la ration proposée, seul « Dupliquer dans ma base » existe : il crée un second animal ;
   rien ne compare la fiche renvoyée à la fiche d'origine ni ne reporte une ration.

---

## 2. Problèmes relevés

### Bloquants

| # | Endroit | Effet | Correction proposée |
|---|---------|-------|---------------------|
| B1 | `CasView.kt:641` (`depot = ecran.dernierDepot`), libellé du bouton `CasView.kt:811-816` | Un lien de dépôt utilisé ou collé une fois reste prérempli dans tout envoi suivant de la session, tout en bas du dialogue. Un praticien qui adresse un cas (ou un référent qui fait un retour) le **dépose aussi** dans la boîte de l'enseignant ; le bouton dit « Adresser le cas » ou « Envoyer le retour », pas « Déposer ». Partage involontaire à un tiers. | Ne préremplir le dépôt que si l'utilisateur choisit « Déposer dans une boîte » ; sinon proposer le dernier lien comme suggestion à cliquer. Récapituler **tous** les destinataires au-dessus du bouton d'envoi. |
| B2 | `CasView.kt:233` + `Cas/Annuaire.kt:88-91` | Cas reçu en lecture seule : ni duplicata ni retour de référé. Le référent ne peut répondre que par commentaires. | Bouton « Préparer un retour de référé » sur la carte et dans `BandeauCas`, indépendant du duplicata (copie de travail créée pour le retour, ou retour sans fiche, avec message seul). |
| B3 | `CasView.kt:117` (`cas.retirerDeMaListe.confirmer`), `SharedCases.php:562` | « Retirer de ma liste » supprime l'accès ; le texte dit « Le lien permet de le rouvrir », mais un cas adressé ou déposé n'a pas de lien pour le destinataire : la perte est définitive. | Texte selon le cas (`addressed` / `dropbox`) ; à terme, archivage côté serveur plutôt que suppression de l'accès. |

### Gênants

| # | Endroit | Effet | Correction proposée |
|---|---------|-------|---------------------|
| G1 | `CasView.kt:657-822` | Dialogue d'envoi : jusqu'à ~18 contrôles dans une `AlertDialog` défilante. Ordre peu logique : destinataires, délai, **titre obligatoire** au milieu, options, puis le dépôt (un autre « à qui ») tout en bas. | Mise en page en trois sections (voir § 3). |
| G2 | `CasView.kt:822`, `AnnuaireCasView.kt:127`, `AnimalDetailView.kt:271` + `CasView.kt:590` | Dialogue dans un dialogue (envoi → annuaire → menu des domaines ; panneau en `Dialog` → `AlertDialog` de commentaire). Sur téléphone : clavier, défilement imbriqué (`heightIn(max = 560.dp)`), retour arrière ambigu. | Choix des destinataires en recherche intégrée (champ avec suggestions) dans la section « À qui » ; commentaire saisi dans le panneau (champ en ligne) plutôt qu'en dialogue. |
| G3 | `strings` `cas.envoi.aide` / `cas.envoi.lectureSeule` / `cas.lectureSeule` / `cas.pastille.lectureSeule` | « Lecture seule » a deux sens : toute fiche reçue se lit en lecture seule, et l'option « Lecture seule » interdit le duplicata. L'aide du dialogue annonce déjà « en lecture seule » avant l'option. | Renommer l'option « Interdire la copie dans sa base » ; pastille « Copie interdite ». |
| G4 | `CasView.kt:227` / `strings` `cas.etat.rendre` = `cas.etat.rendu` | Le bouton et l'état s'écrivent tous deux « Avis rendu » ; un clic envoie un courriel sans confirmation. | Bouton « Rendre mon avis… » avec confirmation (« L'auteur sera prévenu par courriel »), possibilité d'y joindre une synthèse. |
| G5 | `CasView.kt:217-236` | Carte d'un retour de référé ou d'un cas reçu par l'auteur lui-même : boutons d'état inadaptés (cf. parcours e). | Masquer les états pour un `replyTo` ; à la place « Voir l'avis d'origine » et « Comparer avec ma fiche ». |
| G6 | `CasView.kt:254, 764-767` ; `strings` `cas.envoi.limite`, `cas.retirerLien` ; `SharedCases.php:425, 751, 783-789` | « Limiter le lien à 30 jours » et « Retirer le lien » ferment le **cas entier**, y compris pour les destinataires adressés par l'annuaire, qui n'ont pas de lien. | Libellés « Le cas reste lisible 30 jours » et « Retirer l'accès au cas (tous les destinataires) ». |
| G7 | `CasView.kt:667-680` | Après un envoi adressé, l'écran met en avant un lien à transmettre, inutile et qui élargit l'accès (tout compte qui l'a peut ouvrir le cas). | N'afficher le lien que sur demande (« Obtenir aussi un lien ») ou quand aucun destinataire n'est choisi. |
| G8 | `strings` `cas.adresse.fait`, `CasViewModel.kt:268` | Message « il l'a déjà reçu » appliqué aux adresses électroniques, faux sans compte. | Deux phrases : comptes de l'annuaire (« reçu ») et adresses (« courriel envoyé »). |
| G9 | `CasView.kt:383` | Actions de la carte dans une ligne à défilement horizontal : sur téléphone, « Dupliquer » et « Retirer de ma liste » sont hors écran sans indice. | Une action principale visible (« Ouvrir ») + menu « ⋮ » pour le reste. |
| G10 | `CasView.kt:361-379` | Jusqu'à sept pastilles sur la ligne du titre, sans retour à la ligne ; le titre (`weight(1f, fill = false)`) se réduit à quelques lettres sous 600 dp. | Pastilles dans une `FlowRow` sous le titre ; au plus trois, les autres dans le résumé. |
| G11 | `AnnuaireCasView.kt:60-91` | Onglet Annuaire : « Mon inscription » et « Courriels de suivi » sont **sous** la liste des résultats (jusqu'à 100 cartes, `Directory.php` `RESULTATS_MAX`). Or chaque courriel renvoie à cet onglet pour se désabonner (`MailTemplates.php:292`). | Sous-onglets ou en-tête : « Rechercher » / « Mon inscription » / « Courriels » ; les courriels ailleurs aussi (Mon compte). |
| G12 | `AnnuaireCasView.kt:139-150` (`onChoisir = null` hors dialogue) | Dans l'onglet Annuaire, une fiche trouvée n'offre aucune action : il faut repartir d'une fiche animal et refaire la recherche. | Bouton « Adresser un cas » qui garde le destinataire choisi (`ajouterDestinataire`) et invite à choisir l'animal. |
| G13 | `CasView.kt:579`, `CasViewModel.kt:230-235` | Supprimer un commentaire : sans confirmation, réponses comprises. | `ConfirmDialog` quand il y a des réponses, ou annulation possible quelques secondes. |
| G14 | `CasView.kt:112-114`, `193-195`, `AnnuaireCasView.kt:136-138` | Erreurs et messages en tête d'une page défilante (invisibles après défilement) ; « Aucun cas reçu » et « Aucune inscription ne correspond » s'affichent **pendant** le premier chargement (listes vides). | Erreurs en `Snackbar` ; état vide seulement après la première lecture (`listesLues`) ; squelette ou texte « Chargement… ». |
| G15 | `AppNavHost.kt:515-527` | Ouverture d'un cas reçu : après la lecture (barre de progression), l'import de la fiche de lecture se fait dans `ExamGradingViewModel` ; je n'ai pas trouvé d'indicateur pendant cet import (à vérifier à l'écran). Double clic possible. | Garder `chargement` vrai jusqu'à l'ouverture de la fiche. |

### Mineurs

- M1 — `AnnuaireCasView.kt:110-117` : pas d'action clavier (Entrée) sur la recherche ; recherche à la saisie (temporisée) souhaitable.
- M2 — `CasViewModel.kt:386-390` : le dialogue de l'annuaire autorise 5 choix même si des adresses sont déjà saisies ; le serveur refuse ensuite (« Cinq destinataires au plus »). Compter `courriels` dans la limite.
- M3 — `CasView.kt:401-413` : `maxLines = 1` sans `TextOverflow.Ellipsis` dans `BandeauCas` (texte coupé net) ; le libellé « Masquer les commentaires (3, 1 à traiter) » est long pour un bandeau.
- M4 — Cibles tactiles : nombreux `TextButton` en style `caption` (« Commenter », « Répondre », « Marquer traité », `CasView.kt:548-582`) : hauteur Material 2 de 36 dp, sous les 48 dp recommandés.
- M5 — Le bouton d'envoi est masqué sans session (`AnimalDetailView.kt:679`) : la fonction est introuvable pour un utilisateur hors ligne ; un bouton désactivé avec « Connectez-vous… » l'annoncerait.
- M6 — « Marquer en cours » fait double emploi avec le passage automatique au premier commentaire (`SharedCases.php:642`).
- M7 — Titre de l'écran « Cas envoyés pour avis » alors qu'il contient surtout la réception ; « Retour » désigne à la fois le bouton de navigation (« Retour aux cas ») et le retour de référé.

---

## 3. Design visuel

**Hiérarchie et densité.** Les cartes mettent au même niveau titre, sept pastilles, une ligne de résumé
de 6 à 8 segments séparés par « · » (`CasView.kt:337-355`), le message, le suivi des destinataires et
jusqu'à cinq boutons texte. La ligne de résumé, en gris `caption`, porte des informations utiles (auteur,
date, nombre de commentaires à traiter) mais noyées. Proposition : ligne 1 titre + au plus deux pastilles
d'action (Nouveau, Urgent) ; ligne 2 « De Dr X · il y a 2 j · 3 commentaires à traiter » ; ligne 3
message ; pied : « Ouvrir » + menu.

**Couleurs (`Theme/Colors.kt`).** `VetNutriColors.Primary` (#008B8B) sert à cinq pastilles de sens
différents (sous 48 h, retour de référé, nouveau, nouveaux commentaires, mis à jour) ; `Color.Gray` à trois
(lecture seule, en cours, avis rendu) : la couleur ne distingue rien. Contrastes calculés : blanc sur
Primary 4,15:1 et blanc sur gris #888888 3,54:1, sous le seuil AA de 4,5:1 pour du texte de 12 sp ; le gris
#888888 sur blanc (aides, résumés, états vides) est aussi à 3,54:1. Rouge `Error` sur blanc : 7,3:1.
Proposition : pastilles « tonales » (fond à 12 % + texte foncé de la même teinte, ≥ 4,5:1), une couleur
par famille — urgence (rouge / ambre), nouveauté (Primary), état (neutre foncé), nature du cas (contour
seulement) ; remplacer `Color.Gray` par une teinte à au moins 4,5:1 (#6B6B6B ou `onSurface` à 70 %).

**Cohérence des boutons.** Le principal est un `Button` Primary (Ouvrir, Chercher, Adresser), le
secondaire tantôt `OutlinedButton` (Créer une boîte, Choisir dans l'annuaire), tantôt `TextButton`
(Ajouter, Vérifier) pour des rôles équivalents. Les filtres de réception et de l'annuaire sont des
`OutlinedButton` teintés (`CasView.kt:201-207`, `AnnuaireCasView.kt:154-162`) plutôt que des puces de
filtre. Règle proposée : un seul bouton plein par écran ou dialogue ; ajout à une liste = `OutlinedButton` ;
filtres = puces sélectionnables ; actions destructives en rouge, toujours dans un menu ou après confirmation.

**Dialogue d'envoi proposé** (plein écran sous 600 dp, panneau ou dialogue large au-delà) :

```
Envoyer « Titre du cas » pour avis                                 [×]
┌ 1. À qui ──────────────────────────────────────────────────────────┐
│ [ Retour de référé à Dr X (cas « … ») ]      ← seulement si duplicata│
│ [🔍 Nom, structure, domaine, ou adresse électronique… ]             │
│   suggestions de l'annuaire ; une adresse valide → « Inviter x@y »  │
│ Destinataires : (Dr A · Clinique B ×) (x@y.fr — invitation ×)       │
│ ▸ Déposer dans une boîte d'enseignant (lien de dépôt)               │
│ ▸ Aucun destinataire : je transmettrai un lien moi-même             │
│ Délai : (Sans urgence) (Sous 48 h) (Urgent)   ← puces              │
├ 2. Quoi ───────────────────────────────────────────────────────────┤
│ Titre* [ Chien, 8 ans, IRC — ration ]  (proposé sans le nom)       │
│ Message [                                   ]                       │
│ Fiche : (● Copie figée)  (○ Fiche vivante)                          │
├ 3. Confidentialité et accès (replié, résumé sur une ligne) ────────┤
│ « Anonymisé · lisible jusqu'au retrait · copie permise »   [Modifier]│
└────────────────────────────────────────────────────────────────────┘
 Récapitulatif : 2 destinataires, 1 invitation, aucune boîte.
                                   [Annuler]  [Adresser à 3 personnes]
```

Les trois voies d'envoi (annuaire, adresse, dépôt) se lisent dans la même section ; le bouton final
nomme tout ce qui va partir (corrige B1) ; le résultat n'affiche plus de lien quand il y a des destinataires.

**Onglet Annuaire proposé.** En tête, une carte « Mon inscription » repliée (« Vous êtes inscrit comme
vétérinaire · accepte des cas · Modifier ») ou un appel à s'inscrire ; puis la recherche avec puces
(type, domaine en puces défilantes plutôt qu'un menu) et résultats filtrés à la saisie ; chaque carte
porte « Adresser un cas ». Les courriels de suivi passent dans un réglage dédié (icône ⚙ de l'onglet, et
Paramètres > Mon compte). Le formulaire d'inscription (`AnnuaireCasView.kt:188-253`) gagne un aperçu
« Voici ce que les autres verront » (la carte `CarteAnnuaire` elle-même), qui rend concret le texte de
visibilité (`strings` `annuaire.visibilite`).

---

## 4. Confidentialité perçue

- **Anonymisation.** La case dit « Retirer le nom du propriétaire et l'identifiant de l'animal » et la
  fiche reçue affiche « Propriétaire anonymisé » (`CasView.kt:410`). Le code ne remplace que `ownerName` et
  `externalId` (`Data/CasEnvoye.kt:29`) : le **nom de l'animal**, sa date de naissance, le résumé et tous les
  textes libres des consultations (observation, compte rendu, anamnèse, textes d'ordonnance,
  `Data/ApiModels.kt:29-105`) partent tels quels, et le titre proposé est le nom de l'animal. Le mot
  « anonymisé » promet plus que ce qui est fait. Proposition : libellé « Masquer le propriétaire »,
  avertissement « Les textes libres et le nom de l'animal sont envoyés : relisez-les », titre proposé sans
  le nom (espèce, âge, motif).
- **Lecture seule.** Elle n'est qu'une protection de l'application (commentaire serveur,
  `SharedCases.php:30-31`) : le destinataire voit tout et peut recopier. Le libellé actuel laisse croire à
  une garantie. Ajouter : « Le destinataire voit toute la fiche ; cette option empêche seulement la copie
  en un clic. »
- **Annuaire.** Le texte de visibilité est clair (nom + saisie, jamais l'adresse ni le numéro d'ordre) ;
  l'aperçu de la carte le rendrait tangible. Le retrait est confirmé et expliqué (`strings`
  `annuaire.retirer.confirmer`).
- **Courriels.** Ils ne contiennent ni titre ni animal (`MailTemplates.php:217-290`), ce que l'aide dit
  (`annuaire.courriels.aide`, `cas.envoi.courriel.aide`). Contrepartie : aucun lien direct vers le cas, il
  faut chercher dans la boîte de réception ; un lien vers l'écran des cas (sans identifiant du cas)
  suffirait.
- **Adresse saisie.** L'expéditeur ne sait pas si l'adresse avait un compte (volontaire). Le destinataire
  sans compte reçoit le nom de l'expéditeur (texte libre) ; l'aide « Le courriel ne contient rien du cas »
  est exacte. À dire aussi : l'adresse est gardée 30 jours puis effacée (`SharedCases.php:55, 466`).
- **Lien.** Montré une seule fois, mais aussi après un envoi adressé (G7), et sans durée par défaut (case
  « 30 jours » décochée). Un lien qui circule ouvre le cas à tout compte : à expliquer près du lien.

---

## 5. Recommandations priorisées

| Priorité | Recommandation | Problèmes | Effort |
|---------|----------------|-----------|--------|
| 1 | Ne plus préremplir le lien de dépôt ; récapitulatif de tous les destinataires et bouton qui les nomme. | B1 | petit |
| 2 | Retour de référé accessible depuis la carte et le bandeau du cas, même en lecture seule ; ouvrir directement le duplicata créé. | B2, parcours d | moyen |
| 3 | Corriger les textes trompeurs : retrait de la liste (B3), « il l'a déjà reçu » (G8), lien de 30 jours / retrait du lien (G6), anonymisation et lecture seule (§ 4), « Avis rendu » (G4). | B3, G3, G4, G6, G8 | petit |
| 4 | Dialogue d'envoi en trois sections (À qui / Quoi / Confidentialité), recherche de l'annuaire intégrée, plus de dialogue imbriqué ; plein écran sous 600 dp. | G1, G2, G7 | grand |
| 5 | Cartes de cas : pastilles en `FlowRow`, tonales et contrastées ; une action visible + menu. | G9, G10, § 3 | moyen |
| 6 | Retour de référé lu par l'auteur : carte sans boutons d'état, lien vers l'avis d'origine, comparaison avec la fiche d'origine (au moins par ration). | G5, parcours e | moyen à grand |
| 7 | Annuaire réorganisé : inscription en tête, « Adresser un cas » sur chaque carte, recherche à la saisie, courriels aussi dans Mon compte. | G11, G12, M1 | moyen |
| 8 | États de chargement et d'erreur : pas d'état vide avant la première lecture, erreurs en Snackbar, indicateur jusqu'à l'ouverture de la fiche. | G14, G15 | petit |
| 9 | Accessibilité : gris à ≥ 4,5:1, cibles de 48 dp dans le panneau de commentaires, ellipses. | M3, M4, § 3 | petit |
| 10 | Confirmation (ou annulation) de la suppression d'un commentaire et du passage à « avis rendu ». | G4, G13 | petit |
