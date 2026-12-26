# VetNutri MP

**Application multiplateforme de gestion nutritionnelle vétérinaire**

VetNutri MP permet aux vétérinaires et nutritionnistes de calculer et d'analyser les rations alimentaires des animaux de compagnie. Elle couvre la sélection des aliments, le calcul des besoins énergétiques, l'analyse nutritionnelle détaillée et l'export de rapports.

> Version actuelle : **3.4.2** (2026-12-23)

---

## Plateformes

| Plateforme | Minimum | Détail |
|------------|---------|--------|
| Android | API 28 (Android 9) | arm64-v8a · armeabi-v7a · x86_64 · 16 KB page size |
| iOS | — | iosArm64 · iosSimulatorArm64 |
| Desktop | JVM 11 | DMG (macOS) · EXE (Windows) · DEB (Linux) |
| Web | Navigateur récent (Chrome, Firefox, Safari) | WebAssembly (wasmJs), entièrement en ligne |
| Serveur | PHP 8.2+ · MySQL 8 ou MariaDB | API de la version web et de la synchronisation (`server/`) |

---

## Nouveautés 3.4.2

- **Base d'aliments corrigée** (données 3.3.20) : fer, DHA, folates, ENA et vitamine A étaient faux pour une partie des
  aliments ; les analyses des rations existantes changent.
- **Fabrication d'un aliment** : formule, procédé, pertes à la chaleur et réduction des bactéries (usage pédagogique,
  `docs/FABRICATION_ALIMENT_COMPLET.tex`).
- **Cas envoyés pour avis**, annuaire des référents et des enseignants, retour de référé.
- **Organisations** (cliniques et écoles) : membres, invitations, étudiants, en-tête des documents.
- **Connexion** avec Google, Apple ou le navigateur ; une base locale par espace.
- **Parcours clinique** : saisies jamais perdues, annulation, consultation de suivi.
- Versions Android, iOS et Desktop en **3.4.2 (342)**. Détail et mise en ligne : `CHANGELOG.md`.

## Nouveautés 3.4.1

- Version de sécurité : corrections de l'audit du 14 décembre 2026 (serveur, version web, exports), détaillées
  dans `CHANGELOG.md` et `docs/AUDIT_SECURITE_WEB_2026-12-14.tex`.
- Performances de la version web et des listes (instantané allégé, valeurs nutritionnelles à la demande).
- Versions Android, iOS et Desktop en **3.4.1 (341)**.

## Nouveautés 3.4.0

- **Compte facultatif et synchronisation** : les applications installées peuvent s'associer à un espace
  (personnel, cabinet ou école) sur un serveur VetNutri ; les données restent utilisables hors ligne.
- **Version web** : la même application dans le navigateur, sans aucune donnée sur le poste.
- **Base partagée versionnée**, propositions et partage de fiches par groupes.
- **Examens en ligne** pour les écoles : remise des copies par les étudiants, notes publiées après la
  clôture.
- **Recherche sur données anonymisées** : accord facultatif de l'espace, opposition du client par animal.
- **Mon compte** : export de toutes ses données et suppression du compte ; politique de confidentialité
  et conditions générales d'utilisation (`docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex`, pages
  `server/public/confidentialite.html` et `cgu.html`).
- Versions Android, iOS et Desktop en **3.4.0 (340)** ; catalogue initial inchangé (données 3.3.19).
- Recette avant publication : `docs/RECETTE_3.4.0.tex`.

## Nouveautés 3.3.19

- Classement des aliments revu : 47 aliments non diététiques (gammes animalerie, élevage, « Light »…)
  repassés en physiologique, 13 vrais diététiques reçoivent leur indication.
- Aliments humides La Normandise ajoutés au catalogue initial.
- Versions Android, iOS, Desktop et jeux de données harmonisées en **3.3.19 (319)**.

## Nouveautés 3.3.18

- Mise à jour de 12 fiches alimentaires Royal Canin, Hill’s et Osalia, avec références sources.
- Vérification des unités et comparaison des produits proches ; les écarts non résolus sont
  documentés dans le [rapport de cohérence](docs/audit_nutrition_3.3.18.md).
- Police des cartes de ration et d’ingrédients réduite de 10 %.
- Versions Android, iOS, Desktop et jeux de données harmonisées en **3.3.18 (318)**.

## Nouveautés 3.3.15

- **Plans évolutifs par ration** : déclinez une ration en étapes au poids et aux variables
  énergétiques propres, puis comparez-les dans une synthèse et une ordonnance communes.
- **Analyse plus fiable** : comparez les rations actuelles et proposées avec une moyenne
  pondérée, et visualisez la couverture des objectifs nutritionnels par référence.
- **Ajustement optimisé** : conservez, si nécessaire, une part cible d'énergie issue des
  aliments complets lors de l'ajustement automatique des quantités.

---

## Stack technique

| Domaine | Bibliothèque | Version |
|---------|-------------|---------|
| UI | Compose Multiplatform | 1.13.0 |
| Langage | Kotlin Multiplatform | 2.5.0 |
| UI Material | Material 1 + Material 3 | 1.13.0 / 1.13.0 |
| Base de données | Room + SQLite Bundled | 2.8.5 / 2.6.2 |
| Préférences | DataStore | 1.1.2 |
| Réseau | Ktor Client | 3.6.2 |
| Sérialisation | Kotlin Serialization JSON | 1.13.0 |
| Coroutines | kotlinx.coroutines | 1.11.0 |
| ViewModel | AndroidX Lifecycle | 2.11.0 |
| Graphiques | KoalaPlot | 0.8.0 |
| QR Code | QR-Kit | 3.0.0 |
| PDF (Desktop) | OpenHTML to PDF | 1.0.10 |
| Tests | Kotlin Test · JUnit 5 · AssertK | — |

---

## Fonctionnalités

- **Gestion des animaux** — création, édition, suivi multi-espèces (chien, chat, lapin, NAC…)
- **Base d'aliments** — base locale filtrée par espèce, groupe, indication et nutriments
- **Calcul énergétique** — poids métabolique, BEE, besoin total selon références bibliographiques
- **Analyse nutritionnelle** — tableaux détaillés et graphiques (macros, minéraux, vitamines, lipides, ratios)
- **Plans évolutifs** — une ration parent peut décliner plusieurs étapes avec poids, besoins et variables énergétiques propres ; synthèse et ordonnance par étape
- **Analyse groupée** — comparaison pondérée des rations actuelles et proposées
- **Ajustement sous contraintes** — optimisation des quantités nutritionnelles, avec contrôle de la part énergétique des aliments complets
- **Recettes** — création et comparaison de rations
- **Consultations & examens** — suivi des consultations, notation des exercices
- **Export / Import** — JSON (format API), PDF (Desktop), QR Code, backup/restore
- **Localisation** — français par défaut, fichiers JSON extensibles
- **Chromebook** — fenêtrage libre, navigation clavier (Tab/Enter/Escape), indicateurs de focus

---

## Architecture

```
fr.vetbrain.vetnutri_mp/
├── View/            # Écrans Compose (20+ vues)
│   └── components/  # Composants réutilisables (FoodSearchComponent, …)
├── ViewModel/       # ViewModels MVVM + StateFlow
├── Repository/      # Couche d'abstraction données
├── DataBase/        # Room — AppDatabase, DAOs, Entités, Converters
├── Data/            # Modèles métier (AlimentEv, AnimalEv, RationAnalyzer, …)
├── Service/         # Services applicatifs (démarrage, calculs)
├── Components/      # Composants Compose partagés (AppTextField, AutocompleteTextField, …)
├── Enumer/          # Enums domaine (Espece, Sex, FoodKind, AlimIndic, …)
├── Theme/           # Couleurs, tailles, icônes
├── Localization/    # Gestion i18n
├── Utils/           # Utilitaires multiplateforme
└── Export/          # Types et logique d'export
```

---

## Build

### Prérequis

- JDK 11+
- Android SDK API 36
- Xcode (iOS uniquement)
- Gradle via wrapper (`./gradlew`)

### Configuration JsonBin (Android / iOS / Desktop)

Les clés API JsonBin sont injectées au build dans `commonMain`, donc partagées par toutes les plateformes.

1. Créer/éditer `local.properties` (à la racine du repo, fichier ignoré par Git):

```properties
jsonbin.create.key=VOTRE_CLE_ECRITURE
jsonbin.read.key=VOTRE_CLE_LECTURE
```

2. Alternative CI/CD (sans `local.properties`):

```bash
export JSONBIN_CREATE_KEY="VOTRE_CLE_ECRITURE"
export JSONBIN_READ_KEY="VOTRE_CLE_LECTURE"
```

Priorité actuelle:
- `local.properties`
- puis variables d’environnement (`JSONBIN_CREATE_KEY`, `JSONBIN_READ_KEY`)

### Commandes

```bash
# Android
./gradlew :composeApp:assembleDebug
./gradlew :composeApp:assembleRelease

# Desktop (run)
./gradlew :composeApp:run

# Desktop (bundle)
./gradlew :composeApp:packageReleaseDistributable

# iOS (framework pour Xcode)
./gradlew :composeApp:packForXcode

# macOS universel (binaire signé)
./compile_and_sign_macos.sh

# Version web (site statique dans composeApp/build/siteWeb)
./gradlew :composeApp:siteWeb

# Tests
./gradlew :composeApp:testDebugUnitTest
./gradlew :composeApp:desktopTest

# Serveur (base MariaDB ou MySQL de test, voir server/README.md)
cd server && composer install && vendor/bin/phpunit
```

---

## Documentation complémentaire

| Fichier | Contenu |
|---------|---------|
| `CHANGELOG.md` | Historique des versions |
| `server/README.md` | Serveur : installation, déploiement OVH pas à pas, sauvegardes, API |
| `docs/guide_utilisateur/` | Guides utilisateur (LaTeX, français et anglais) |
| `docs/PAQUET_R_LATEX_WORD.tex` | Valeurs et graphiques de la base locale dans LaTeX, Word et R (`vetnutriR/`) |
| `docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex` | Politique de confidentialité et CGU (à faire relire) |
| `docs/RECETTE_3.4.0.tex` | Recette de la version 3.4.0 |
| `docs/SYNCHRONISATION_CLIENT.md` | Décisions de la synchronisation |
| `docs/guides/PERFORMANCE_IMPROVEMENTS.md` | Optimisations runtime et build |
| `docs/guides/GUIDE_BUILD_MACOS_UNIVERSEL.md` | Build universel macOS |
| `docs/guides/GUIDE_SIGNATURE_MACOS.md` | Signature et notarisation |
| `docs/guides/README_APPSTORE_DEPLOYMENT.md` | Déploiement App Store iOS |
| `docs/guides/GUIDE_COMPATIBILITE_16KB.md` | Compatibilité Android 15+ (16 KB pages) |
| `docs/archive/` | Analyses et notes de travail historiques (non maintenues) |

---

## Contribution

1. Créer une branche depuis `develop`
2. Implémenter la fonctionnalité avec tests unitaires
3. Vérifier que `./gradlew :composeApp:testDebugUnitTest` passe
4. Ouvrir une pull request

---

## Licence

Ce projet est la propriété de **VetBrain**. Tous droits réservés.
