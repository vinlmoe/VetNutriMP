# Synchronisation côté application (jalon 4)

Moteur de synchronisation des applications installées (Android, iOS, desktop) avec le serveur web
(`server/`, API décrite dans `server/README.md` ; étude : `docs/ETUDE_HEBERGEMENT_WEB_2026-12-13.tex`).
Code commun dans `composeApp/src/commonMain/.../Sync/` et `DataBase/` ; interface décrite dans « Interface » ci-dessous.

## Pièces

| Fichier | Rôle |
|---------|------|
| `Sync/TablesSynchronisees.kt` | Les 29 tables échangées (ordre du serveur, clé, catalogue, versionnée, lien parent, unité) |
| `DataBase/SuiviSynchronisation.kt` | Tables locales `SYNC_*` et triggers de suivi (87 = 29 × insertion/modification/suppression) |
| `DataBase/RoomSyncLocalStore.kt` | Implémentation Room de `SyncLocalStore` (SQL générique, seul à connaître Room) |
| `Sync/SyncApiClient.kt` | Client Ktor de l'API : session, CSRF, erreurs, instantané en flux |
| `Sync/SessionSync.kt` | Session (jeton du cookie, jeton CSRF) hors préférences : `FichierSessionStore` |
| `Sync/CatalogueSync.kt` | Application de l'instantané du catalogue partagé, conversion des fiches standard modifiées |
| `Sync/SyncEngine.kt` | Un passage : catalogue → fiches de groupe → envoi → réception |
| `Sync/SyncManager.kt` | API pour l'interface : état, connexion, espace, déclenchement, anti-rebond, annulation |
| `Sync/SynchronisationService.kt` | Interface vue par les écrans (statut d'une fiche, remplacements, duplication, propositions) |

## Suivi local

- Base en version 44 : cinq tables locales, préfixe `SYNC_`, jamais envoyées et ignorées par le
  générateur du schéma serveur (`DataSchema::isLocalOnly`). `SYNC_STATE` (une ligne : serveur, compte,
  espace, révision reçue, version du catalogue, drapeaux), `SYNC_PENDING` (une ligne par ligne
  modifiée : table, clé JSON, opération, date ; refus du serveur gardé avec son code),
  `SYNC_ROW_META` (version de ligne connue du serveur, portée `workspace` / `shared` / `group`, ou
  `former_workspace` / `former_group` avec l'id de l'espace quitté dans `workspaceId`, dernière ligne
  serveur pour restaurer), `SYNC_CONFLICTS` (version écartée, type, vu ou non), `SYNC_INBOX` (lignes
  reçues pas encore applicables, réessayées).
- Les triggers sont créés par la migration 43→44, à la création de la base et à chaque ouverture
  (`IF NOT EXISTS`) : aucune écriture des DAO n'est modifiée. Ils n'enregistrent rien tant
  qu'aucun espace n'est choisi (`trackingEnabled`) ni pendant l'application de lignes reçues
  (`applyingRemote`, posé dans la même transaction). Les suppressions en cascade de Room sont
  suivies ligne par ligne ; un changement de clé enregistre la suppression de l'ancienne.
- Clé d'une ligne : tableau JSON de ses valeurs de clé (même texte que `json_array` de SQLite).
- Les lignes du catalogue partagé ne reçoivent pas de méta par ligne (500 000 valeurs nutritionnelles) :
  seule la fiche racine (FOOD, REFERENCE_EV…) porte la portée `shared` ou `group`.
- Écriture générique : `INSERT … ON CONFLICT(clé) DO UPDATE`, jamais `INSERT OR REPLACE` (qui
  supprimerait les lignes enfants en cascade). `ESPECES_ALIMENTS.id` (local) est ignoré et échangé à null.
- Les lignes échangées gardent le format du schéma Room 43 (`SYNC_ROOM_SCHEMA_VERSION`), celui que le
  serveur importe ; les tables locales n'en changent pas le contenu.

## Session et sécurité

- HTTPS obligatoire, sauf `http://127.0.0.1`, `localhost` et `::1` (serveur de test) ; pas de
  redirection suivie ; `/api/v1` ajouté par le client.
- Le cookie `__Host-vn_session` est lu et renvoyé par le client lui-même : le module de cookies de
  Ktor ne renverrait pas un cookie `Secure` sur le serveur local en http. Le jeton CSRF vient de la
  connexion ou de `/auth/me` et accompagne chaque écriture.
- Session gardée dans `sync_session.json` (créé vide en 600 avant d'y écrire le jeton, dossier en 700,
  sur desktop, à côté de la base ;
  `noBackupFilesDir` sur Android, donc hors sauvegarde cloud ; dossier Caches sur iOS), jamais dans
  les préférences ni dans la base. Limite connue : fichier non chiffré par le trousseau du système ;
  la session expire de toute façon (30 min d'inactivité, 12 h au plus) et un 401 l'oublie : l'état
  passe à `reconnexionRequise`, les modifications restent en attente. Le mot de passe et le code TOTP
  ne sont jamais conservés. Le champ du code accepte un code de secours (lettres, chiffres, tiret :
  `SyncViewModel.normaliserCodeDoubleAuthentification`).

## Un passage

1. Catalogue partagé : `/catalog/version` ; si la version ou l'empreinte a changé, instantané gzip
   téléchargé en flux dans un fichier temporaire (ETag, 304), lu ligne à ligne et appliqué par lots
   de 2000 lignes (catalogue complet de démonstration : 11 471 aliments, environ 23 s sur desktop).
   Une fiche partagée disparue est gardée (dépréciée) si une ligne locale la cite, supprimée sinon.
2. Fiches de groupe visibles (`/catalog/visible`, empreinte) : copie locale en portée `group` ; une
   fiche qui n'est plus visible est supprimée sauf si elle est citée.
3. Envoi des modifications en attente, par lots de 500 au plus (et 4 Mo) : une ligne et ses lignes
   « même unité » (valeurs nutritionnelles d'un aliment, variables d'une consultation…) partent dans le
   même lot ; créations dans l'ordre des tables (parents d'abord), suppressions dans l'ordre inverse.
   503 : nouvel essai après `Retry-After` ; 413 : lot coupé en deux. Refus `parent_missing`,
   `reference_missing`, `still_referenced`, `unique_violation` : nouvel essai dans le même passage
   (quatre tours), puis modification **bloquée** (`SyncManager.refus()`, `reessayerRefus()`) ; une
   modification bloquée n'est plus envoyée et une version reçue du serveur la remplace (gardée dans les
   conflits). `row_missing` : renvoyée comme création.
4. Réception paginée (`since`, 500 par page) ; 409 `sync_reset_required` (serveur restauré) :
   réception complète depuis 0, puis les lignes que l'appareil croyait sur le serveur et qui ne sont
   pas revenues sont renvoyées. Les échos des lignes envoyées (même version) ne sont pas réécrits
   (après un 409, seulement si leur contenu est le même) ; une version reçue plus ancienne que celle
   que l'appareil connaît ne remplace pas la ligne locale, qui est renvoyée (conflit gardé).
   Chaque ligne s'applique dans un point de reprise (SAVEPOINT) : si elle échoue (consultation reçue
   avant son animal, modifié plus tard), elle est gardée dans `SYNC_INBOX` et réessayée après chaque
   page et à chaque passage, sans bloquer la révision reçue. Une ligne locale d'une autre clé qui a la
   même valeur d'index unique (même aliment ajouté à la même ration sur deux appareils) est retirée
   (`DoublonsSync`, conflit `doublon`). La version du catalogue et l'empreinte des fiches de groupe ne
   sont retenues que si toutes les lignes ont été appliquées (sinon nouvel essai au passage suivant).

Déclenchement : `SyncManager.demarrer()` (au lancement, si l'appareil est associé et la session
ouverte), `synchroniserMaintenant()` (bouton), et 30 s après la dernière modification locale
(anti-rebond sur le flux d'invalidation de `SYNC_PENDING`). Un seul passage à la fois (`Mutex`, un
second appel de même nature retourne le passage en cours ; un envoi initial demandé pendant un passage
ordinaire attend sa fin ; un passage ordinaire sans espace associé ou avant le premier envoi ne fait
rien, et l'anti-rebond est annulé à la dissociation et au changement d'espace) ; `annuler()` interrompt sans rien perdre (une modification
n'est retirée de l'attente qu'après confirmation, et seulement si elle n'a pas changé entre-temps).

## Conflits : « la dernière modification l'emporte », sans rien perdre

- Ligne modifiée des deux côtés : la date de la modification locale est comparée à `updatedAt` du
  serveur ; la plus récente gagne (égalité : la locale).
- Supprimée d'un côté, modifiée de l'autre : la modification gagne (ligne remise localement, ou
  restaurée sur le serveur avec ses lignes enfants).
- Ligne envoyée sans version de base (envoi initial) déjà présente sur le serveur : le serveur gagne.
- Une ligne reçue n'écrase jamais une modification locale en attente (elle repartira avec la version
  du serveur comme base).
- Suppression reçue d'une ligne dont des lignes rattachées (consultation, ration…) sont modifiées ici,
  ou d'une fiche encore citée par une ligne de l'appareil : la ligne et ses lignes rattachées restent
  et repartent (conflit `suppression`), le serveur les restaure.
- Refus `insufficient_role` (rôle en lecture seule dans l'espace) : la modification est écartée
  (conflit `lecture_seule`), la ligne remise dans son dernier état serveur, ou retirée si le serveur
  ne l'a jamais eue ; pas de refus bloqué qui reviendrait à chaque passage.
- Chaque version écartée est enregistrée dans `SYNC_CONFLICTS` (`SyncManager.conflits()`).

## Envoi initial et fiches du catalogue

- `envoyerDonneesLocales()` : instantané appliqué en mode initial, toutes les lignes locales hors
  catalogue partagé marquées à envoyer, puis un passage complet.
- Un aliment ou un référentiel standard (présent dans l'instantané) qui diffère localement et qui est
  cité, modifié en attente, ou (aliments) plus récent localement est **converti** : copie sous un
  nouvel identifiant (lignes enfants comprises), rations, recettes et consultations recâblées vers la
  copie, fiche d'origine remise dans l'état du catalogue dans la même transaction (une application
  interrompue ne la convertit pas une seconde fois), conflit `conversion` enregistré. Même règle
  après l'association pour une fiche partagée modifiée localement.
- Autres fiches partagées ou de groupe modifiées localement (équations, références, nutriments
  personnalisés…) : modification écartée (conflit `lecture_seule`) et fiche remise dans l'état du
  serveur. Les écrans d'édition les présentent en lecture seule.
- Fiche personnelle versionnée déjà citée et modifiée (refus `versioned_row_in_use`) : nouvelle version
  demandée au serveur (`new-version`, contenu local), fiche d'origine remise dans son état serveur,
  nouvelle fiche reçue au même passage ; les rations existantes gardent l'ancienne.

## Changement d'espace et dissociation

- `store.reinitialiser` : les lignes en attente de l'espace quitté reçoivent une méta
  `former_workspace` (avec son id), les métas `workspace` / `group` passent en `former_workspace` /
  `former_group`. Ces lignes restent sur l'appareil mais ne partent vers aucun autre espace ; une
  modification de l'une d'elles est retirée de l'attente (`estDUnAncienEspace`, parents compris).
- Nouvelle association au même espace : `reprendreAncienEspace` leur rend leur portée (les lignes
  jamais envoyées repartent comme créations, les autres avec leur version connue).
- Paramètres > « Compte et synchronisation » affiche leur nombre et propose de les retirer de
  l'appareil (`supprimerDonneesAnciensEspaces`, fiches encore citées conservées, serveur inchangé).
- Associé à un espace, l'import automatique et l'effacement des tables du catalogue (Administration,
  « Vider la base et importer ») sont refusés : la base partagée est gérée par le serveur.

## Limites connues

- Les équations, références bibliographiques et nutriments personnalisés standard modifiés avant
  l'association ne sont pas convertis : la version du catalogue les remplace (la version locale est
  gardée dans les conflits seulement s'ils étaient en attente). Même chose pour un référentiel
  standard modifié mais non cité.
- Un aliment standard local absent du catalogue du serveur part comme fiche personnelle ; si son
  identifiant est réservé par le catalogue, le serveur le refuse et il apparaît dans les refus.
- Associé à un espace, l'écran de démarrage ne propose plus la mise à jour du catalogue embarqué, ni
  le bouton manuel « Mettre à jour les données ».
- Les valeurs par défaut créées au démarrage (mots-clés de consultation, identifiants aléatoires)
  peuvent être refusées par le serveur (`unique_violation`) quand l'espace ou la base partagée a déjà
  les mêmes libellés : elles apparaissent dans les envois refusés.
- Les messages du moteur (erreurs de passage, motifs de refus) restent en français.
- Le serveur refuse les lignes au format d'un schéma Room autre que 43 : une future migration de
  l'application devra faire évoluer le serveur en même temps (`SYNC_ROOM_SCHEMA_VERSION`).

## Interface

- Paramètres > « Compte et synchronisation » (`CompteSynchronisationSettings`, `SyncViewModel`) :
  serveur, connexion (code TOTP si demandé), espaces, état, premier envoi (`DialoguePremierEnvoi` :
  lignes par table via `apercuEnvoiInitial`, conversion annoncée, « Ne pas envoyer (rester local) »),
  changement d'espace confirmé (`changerEspace` : réinitialise le suivi en gardant la session puis
  rouvre le premier envoi), conflits, refus, propositions (`GET /catalog/proposals?mine=1`).
- Fiches : `statutFiche(table, id)` lit `SYNC_ROW_META` (portée, version, dépréciation). Les écrans
  d'édition d'aliment, de référentiel, d'équation et de référence affichent `BandeauFicheSynchronisee`
  et n'enregistrent pas une fiche partagée ou de groupe (référentiel : aucun onglet modifiable, le
  ViewModel ignore toute écriture) ; les listes refusent sa suppression.
  « Dupliquer dans ma base » appelle `POST /workspaces/{id}/catalog/duplicate` puis un passage ;
  « Demander une révision » / « Proposer pour la base partagée » appelle `POST /catalog/proposals`
  (contenu de la famille de lignes, justification obligatoire, source facultative).
- Rations : `remplacements(table, ids)` suit la chaîne `remplacePar` jusqu'à la dernière version
  présente sur l'appareil ; `NouvellesVersionsRation` propose « Mettre à jour » par aliment ou pour
  toute la ration.

## Tests

- `SuiviSynchronisationTest`, `Migration43to44Test`, `TablesSynchroniseesTest` : triggers, migration
  43→44 sur une base créée depuis `43.json`, tables comparées au schéma Room et à `RoomTables.php`.
- `SyncEngineTest`, `SyncManagerTest` : faux serveur `FauxServeur` (Ktor MockEngine) qui reproduit
  la sémantique de l'API (sessions, CSRF, révisions, pagination, 409, conflits, cascade, lecture
  seule, `versioned_row_in_use`, `new-version`, instantané, ETag) ; deux bases Room qui convergent.
- `SyncEngineRobustesseTest` : ligne reçue avant son parent (gardée puis appliquée), serveur
  restauré, suppression reçue contre des lignes rattachées modifiées, doublon d'index unique,
  conversion interrompue, changement d'espace et retour, rôle en lecture seule, fichier de session.
- `SyncInterfaceTest` : statut des fiches, duplication, proposition, nouvelles versions dans les
  rations, changement d'espace, premier envoi accepté ou refusé, lecture seule vue par le ViewModel.
- `SyncServeurReelTest` : essai réel, ignoré sans `VETNUTRI_E2E_URL` (et `VETNUTRI_E2E_EMAIL`,
  `VETNUTRI_E2E_PASSWORD` d'un compte validé sans double authentification).
