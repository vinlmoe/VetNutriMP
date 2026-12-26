import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.jvm.tasks.Jar
import java.util.Properties

// Lecture des secrets depuis local.properties (ignoré par git)
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) load(f.inputStream())
}
val jsonbinCreateKey: String = localProps.getProperty("jsonbin.create.key")
    ?: System.getenv("JSONBIN_CREATE_KEY")
    ?: ""
val jsonbinReadKey: String = localProps.getProperty("jsonbin.read.key")
    ?: System.getenv("JSONBIN_READ_KEY")
    ?: ""

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    // Source set intermédiaire « local » : code des applications installées (Room, SQLite,
    // fichiers, moteur de synchronisation), partagé par Android, iOS et desktop. commonMain n'a
    // que les annotations Room (entités, DAO) pour compiler aussi la version web (wasmJs),
    // entièrement en ligne.
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("local") {
                withAndroidTarget()
                withJvm()
                group("ios") { withIos() }
            }
            // « documents » : valeurs, tableaux et graphiques à mettre dans Word, PowerPoint, LaTeX ou R
            // (bureau : reliés au document ; web : copiés), absents des applications mobiles.
            group("documents") {
                withJvm()
                withWasmJs()
            }
        }
    }

    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
            // Optimisations sélectives pour réduire la complexité sans tout désactiver
            freeCompilerArgs.addAll(
                    "-jvm-default=no-compatibility",
                    "-Xno-param-assertions",
                    "-Xno-call-assertions",
                    "-Xno-receiver-assertions",
                    "-Xoptimization-phase-step=15", // Réduire les étapes d'optimisation
                    "-Xinline-max-instruction-count=150", // Limiter l'inlining sélectif
                    "-Xdisable-phases=DevirtualizationAnalysis" // Désactiver seulement l'analyse
                    // problématique
                    )
        }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            linkerOpts.add("-lsqlite3")
            binaryOption("bundleId", "fr.vetbrain.vetnutri")
        }
        // Configuration iOS - Configuration basique uniquement
        iosTarget.compilerOptions {
            freeCompilerArgs.addAll(
                    // C'est l'argument qui désactive la phase gourmande en mémoire
                    "-Xdisable-phases=DevirtualizationAnalysis,DCEPhase,StaticInitializersOptimization,RemoveRedundantCallsToStaticInitializersPhase"
            )
        }
    }

    jvm("desktop")

    // Version web : site statique (index.html, .js, .wasm) servi à côté de l'API PHP.
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("vetnutri")
        browser {
            commonWebpackConfig { outputFileName = "vetnutri.js" }
        }
        binaries.executable()
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.android)
            implementation(libs.qr.kit)
            
            // Forcer la mise à jour de androidx.graphics pour compatibilité 16KB
            // Cette dépendance est transitive de androidx.compose.ui:ui-graphics-android
            // Les versions récentes devraient être compatibles 16KB
            implementation(libs.androidx.graphics.path)
        }

        commonMain.dependencies {
            implementation(libs.koalaPlot.core)
            implementation(libs.compose.material.icons.extended)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.ui.util)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.components.ui.tooling.preview)
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.okio)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.core)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.serialization.kotlinx.json)
            // Annotations Room seulement (publiées aussi en wasmJs) : entités, DAO et dépôts sont
            // communs ; la version web les sert depuis l'espace en ligne (EnLigne/DaosEnLigne).
            implementation(libs.androidx.room.common)
        }

        // Applications installées seulement (voir applyDefaultHierarchyTemplate) : Room et SQLite
        // n'existent pas en wasmJs.
        getByName("localMain") {
            dependencies {
                implementation(libs.androidx.room.runtime)
                implementation(libs.androidx.sqlite.bundled)
            }
        }

        getByName("wasmJsMain") {
            dependencies {
                implementation(libs.ktor.client.js)
                // Le Retour du navigateur ferme d'abord le dialogue ou le menu ouvert (RetourSysteme.wasmJs.kt)
                implementation(libs.androidx.navigationevent.compose)
            }
        }

        getByName("desktopMain") {
            dependencies {
                // Compose publie un seul artefact desktop pour tous les systèmes (Skiko compris) ;
                // l'empaquetage retire les binaires des autres systèmes.
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.coroutines.swing)

                implementation(libs.xerial.sqlite.jdbc)
                implementation(libs.openhtmltopdf.core)
                implementation(libs.openhtmltopdf.pdfbox)
                implementation(libs.openhtmltopdf.svg.support)
                implementation(libs.ktor.client.okhttp)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.slf4j.simple)
                implementation(libs.qrcode.kotlin)
            }
        }

        getByName("iosMain") {
            dependencies {
                implementation(libs.sqliter.driver)
                implementation(libs.ktor.client.darwin)
                implementation(libs.qr.kit)
            }
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        getByName("androidUnitTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.junit)
            }
        }

        getByName("desktopTest") {
            dependencies {
                implementation(libs.compose.ui.test.junit4)
                implementation(libs.kotlin.test)
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.junit)
                implementation(libs.ktor.client.mock)
            }
        }
    }
}

// Génère AppSecretsGenerated.kt dans build/ (ignoré par git) depuis local.properties.
// Dans localMain (applications installées) et jamais dans commonMain : commonMain est aussi compilé
// pour la version web, dont le .wasm est public (les clés jsonbin y seraient lisibles par tous).
val generateSecrets = tasks.register("generateSecrets") {
    val outputDir = layout.buildDirectory.dir("generated/secrets/localMain/fr/vetbrain/vetnutri_mp/Utils")
    outputs.dir(outputDir)
    inputs.property("createKey", jsonbinCreateKey)
    inputs.property("readKey", jsonbinReadKey)
    doLast {
        fun escapeKotlinString(value: String): String =
            value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("$", "\\$")
                .replace("\n", "\\n")
                .replace("\r", "\\r")

        val escapedCreateKey = escapeKotlinString(jsonbinCreateKey)
        val escapedReadKey = escapeKotlinString(jsonbinReadKey)

        outputDir.get().asFile.mkdirs()
        File(outputDir.get().asFile, "AppSecretsGenerated.kt").writeText(
            """
            package fr.vetbrain.vetnutri_mp.Utils

            internal const val JSONBIN_CREATE_KEY_VALUE: String = "$escapedCreateKey"
            internal const val JSONBIN_READ_KEY_VALUE: String   = "$escapedReadKey"
            """.trimIndent()
        )
    }
}
kotlin.sourceSets["localMain"].kotlin
    .srcDir(generateSecrets.map { it.outputs.files })

// ---------------------------------------------------------------------------
// Données initiales et traductions : source unique dans src/commonMain/resources.
// Android les lit dans ses assets, iOS dans le bundle Xcode : les copies sont
// produites ici au build au lieu d'être maintenues à la main.
// ---------------------------------------------------------------------------
val commonResourcesDir = layout.projectDirectory.dir("src/commonMain/resources")
val initialDataFile = commonResourcesDir.file("data/vetnutri_export_init.json")
val initialDataAndroidAssetsDir = layout.buildDirectory.dir("generated/initialDataAssets").get().asFile

val syncInitialDataAndroidAssets = tasks.register<Sync>("syncInitialDataAndroidAssets") {
    from(initialDataFile) { into("data") }
    from(commonResourcesDir) { include("strings_*.json") }
    into(initialDataAndroidAssetsDir)
}

// Langues proposées par l'application et référencées dans le projet Xcode
val iosStringsFiles = listOf("strings_fr.json", "strings_en.json", "strings_zh.json")

val syncInitialDataIos = tasks.register<Copy>("syncInitialDataIos") {
    description = "Copie vetnutri_export_init.json et les traductions dans le bundle de l'app iOS (iosApp/iosApp)."
    from(initialDataFile)
    from(commonResourcesDir) { include(iosStringsFiles) }
    into(rootProject.layout.projectDirectory.dir("iosApp/iosApp"))
}

tasks.matching {
    it.name == "preBuild" || (it.name.startsWith("merge") && it.name.endsWith("Assets")) ||
        (it.name.startsWith("lint") && it.name != "lint")
}.configureEach { dependsOn(syncInitialDataAndroidAssets) }

tasks.matching { it.name == "embedAndSignAppleFrameworkForXcode" }
    .configureEach { dependsOn(syncInitialDataIos) }

// ---------------------------------------------------------------------------
// Version web (wasmJs) : site statique à poser à côté de l'API (server/README.md, « Version web »).
// Seules les traductions sont servies : les données initiales (20 Mo) et les icônes de bureau
// restent hors du site (la version web lit la base partagée du serveur).
// ./gradlew :composeApp:siteWeb → composeApp/build/siteWeb/
// ---------------------------------------------------------------------------
tasks.named<ProcessResources>("wasmJsProcessResources") {
    exclude("data/**", "icons/**")
}

// Politique de sécurité du site (même texte que server/public/.htaccess, sans frame-ancestors que
// la balise meta ne prend pas) : posée aussi dans la page, elle reste active si l'hébergement
// n'envoie pas l'en-tête (mod_headers absent, autre serveur). Seulement dans le site construit :
// le serveur de développement de webpack en a besoin d'une plus large.
val cspSiteWeb = "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; " +
    "img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self' https://fonts.gstatic.com; " +
    "object-src 'none'; base-uri 'none'; form-action 'none'"

// Safari 27.2 : webpack réécrit skiko.mjs par le chargeur webpack/skiko-sans-appel-terminal.cjs
// (branché par webpack.config.d/skiko-safari.js). Le chargeur est une entrée de la tâche : le
// modifier relance l'assemblage.
tasks.matching { it.name.startsWith("wasmJsBrowser") && it.name.endsWith("Webpack") }.configureEach {
    inputs.file(layout.projectDirectory.file("webpack/skiko-sans-appel-terminal.cjs"))
}

tasks.register<Sync>("siteWeb") {
    group = "vetnutri"
    description = "Construit la version web (wasmJs, production) dans composeApp/build/siteWeb."
    from(tasks.named("wasmJsBrowserDistribution")) { exclude("**/*.map") }
    // Guide d'utilisation : docs/ reste la source unique (adresses de PagesLegales.guide).
    from(rootProject.layout.projectDirectory.dir("docs/guide_utilisateur")) {
        include("guide_utilisateur.pdf", "user_guide_en.pdf")
        rename("guide_utilisateur.pdf", "guide-utilisateur.pdf")
        rename("user_guide_en.pdf", "user-guide.pdf")
    }
    into(layout.buildDirectory.dir("siteWeb"))
    val csp = cspSiteWeb
    inputs.property("csp", csp)
    filesMatching("index.html") {
        filter { ligne ->
            ligne.replace("<!-- csp-site -->", "<meta http-equiv=\"Content-Security-Policy\" content=\"$csp\">")
        }
    }
    // Garde-fou : aucune clé jsonbin dans un fichier du site (le .wasm est public). Les clés ne
    // sont compilées que pour les applications installées (localMain) ; si une modification les
    // ramenait dans le code commun, la construction du site échoue ici.
    val cles = listOf(jsonbinCreateKey, jsonbinReadKey).filter { it.length >= 8 }
    val dossierSite = layout.buildDirectory.dir("siteWeb")
    doLast {
        val octetsCles = cles.map { it.toByteArray(Charsets.UTF_8) }
        dossierSite.get().asFile.walkTopDown().filter { it.isFile }.forEach { fichier ->
            val contenu = fichier.readBytes()
            octetsCles.forEach { cle ->
                var i = 0
                while (i <= contenu.size - cle.size) {
                    var j = 0
                    while (j < cle.size && contenu[i + j] == cle[j]) j++
                    if (j == cle.size) {
                        throw GradleException("Une clé jsonbin figure dans ${fichier.name} : le site ne doit contenir aucun secret.")
                    }
                    i++
                }
            }
        }
    }
}

// Lignes Room du catalogue partagé (format des tables, pour la base du serveur) :
// ./gradlew :composeApp:exportCatalogRows [-Psortie=<chemin, relatif à la racine du dépôt>]
tasks.register<JavaExec>("exportCatalogRows") {
    group = "vetnutri"
    description = "Importe vetnutri_export_init.json dans une base Room temporaire et en exporte les lignes du catalogue."
    dependsOn("desktopJar")
    mainClass.set("fr.vetbrain.vetnutri_mp.Outils.ExportLignesCatalogueKt")
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8")
    classpath = files(
        tasks.named<Jar>("desktopJar").flatMap { it.archiveFile },
        configurations.getByName("desktopRuntimeClasspath")
    )
    // Valeurs locales : les lambdas ne capturent ni le projet ni le script (cache de configuration).
    val racine = rootProject.layout.projectDirectory
    val source = initialDataFile
    val sortie = providers.gradleProperty("sortie")
        .map { racine.file(it).asFile }
        .orElse(layout.buildDirectory.file("catalog/catalog-rows.json").map { it.asFile })
    inputs.file(source)
    outputs.file(sortie)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(source.asFile.absolutePath, sortie.get().absolutePath)
    })
}

// Données de référence du paquet R vetnutriR (dictionnaires, base d'exemple, résultats attendus) :
// ./gradlew :composeApp:exportPaquetR, puis commiter vetnutriR/inst/extdata.
tasks.register<JavaExec>("exportPaquetR") {
    group = "vetnutri"
    description = "Écrit les dictionnaires, la base d'exemple et les résultats attendus du paquet R vetnutriR."
    dependsOn("desktopJar")
    mainClass.set("fr.vetbrain.vetnutri_mp.Outils.ExportPaquetRKt")
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8")
    classpath = files(
        tasks.named<Jar>("desktopJar").flatMap { it.archiveFile },
        configurations.getByName("desktopRuntimeClasspath")
    )
    val source = initialDataFile
    val dossier = rootProject.layout.projectDirectory.dir("vetnutriR/inst/extdata")
    inputs.file(source)
    // Des fichiers écrits à la main peuvent vivre dans ce dossier : pas de sortie déclarée.
    outputs.upToDateWhen { false }
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(source.asFile.absolutePath, dossier.asFile.absolutePath)
    })
}

android {
    namespace = "fr.vetbrain.vetnutri_mp"
    // Compose Multiplatform 1.13 exige compileSdk 37.1 (niveau d'API mineur).
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    buildFeatures {
        buildConfig = true
    }

    sourceSets["main"].manifest.srcFile("src/androidMain/AndroidManifest.xml")
    sourceSets["main"].res.srcDirs("src/androidMain/res")
    sourceSets["main"].resources.srcDirs("src/commonMain/resources")
    sourceSets["main"].assets.srcDirs("src/androidMain/assets", initialDataAndroidAssetsDir)

    defaultConfig {
        applicationId = "fr.vetbrain.vetnutri_mp"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 342
        versionName = "3.4.2"

        // Configuration de Room

        // Configuration pour la compatibilité avec les pages mémoire de 16KB (Android 15+)
        // Référence: https://developer.android.com/guide/practices/page-sizes?hl=fr#compile-16-kb-alignment
        // AGP 8.5.1+ (nous avons AGP 9) applique automatiquement l'alignement 16KB
        // lors du packaging des bibliothèques partagées non compressées
        ndk {
            // Filtrer les ABI pour ne garder que celles compatibles avec 16KB
            // arm64-v8a est compatible avec 16KB pages sur Android 15+
            // IMPORTANT: 
            // - armeabi-v7a réintroduit pour améliorer la compatibilité Chromebook
            //   (certains environnements Android sur ChromeOS restent limités en 32-bit)
            // - x86 exclu (architecture 32-bit legacy)
            // - x86_64 conservé pour la compatibilité Chromebook (Android on ChromeOS)
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    packaging {
        resources {
            // excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // Configuration pour la compatibilité avec les pages mémoire de 16KB
        // Référence: https://developer.android.com/guide/practices/page-sizes?hl=fr#compile-16-kb-alignment
        // AGP 8.5.1+ applique automatiquement l'alignement 16KB pour les bibliothèques non compressées
        jniLibs {
            // useLegacyPackaging = false permet à AGP d'appliquer l'alignement 16KB automatiquement
            useLegacyPackaging = false
            // Préserver les symboles de debug pour faciliter le diagnostic si nécessaire
            keepDebugSymbols += "**/*.so"
            // Exclure la bibliothèque problématique libimage_processing_util_jni.so
            // Cette bibliothèque n'est pas alignée sur 16KB (4096 bytes au lieu de 16384)
            // Elle est utilisée pour optimiser PathEffect.dashPathEffect mais Compose a
            // une implémentation de fallback en Java/Kotlin qui fonctionnera correctement
            // Risque: Légère dégradation de performance pour les lignes pointillées (négligeable)
            excludes += listOf("**/libimage_processing_util_jni.so")
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            versionNameSuffix = rootProject.extra["releaseVersionNameSuffix"] as String
            // AGP 8.5.1+ applique automatiquement l'alignement 16KB lors du packaging
            // Référence: https://developer.android.com/guide/practices/page-sizes?hl=fr#compile-16-kb-alignment
            isDebuggable = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
}

compose.desktop {
    application {
        mainClass = "fr.vetbrain.vetnutri_mp.MainKt"

        buildTypes.release { proguard { isEnabled.set(false) } }

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Exe, TargetFormat.Deb)
            modules(
                "java.instrument",
                "java.management",
                "java.naming",
                "java.sql",
                "jdk.unsupported",
                "jdk.xml.dom"
            )
            // Compose 1.13 retire par défaut les polices du JRE embarqué : on les garde, comme avant
            // la montée de version (export PDF et boîtes Swing sans dépendre des polices du système).
            stripJreFonts = false
            packageName = "VetNutriMP"
            packageVersion = "3.4.2"
            description = "Application de nutrition vétérinaire multiplateforme"
            copyright = "© 2026 VetBrain"
            vendor = "VetBrain"

            // Configuration macOS
            macOS {
                iconFile.set(project.file("src/desktopMain/resources/icon.icns"))
                bundleID = "fr.vetbrain.vetnutri_mp"
                // Note: La signature est effectuée après compilation via le script
                // compile_and_sign_macos.sh
                // Compose Desktop ne supporte pas encore la signature automatique dans Gradle
            }
            windows {
                iconFile.set(project.file("src/desktopMain/resources/icon.ico"))
                // Configuration pour un exécutable portable
                menuGroup = "VetNutriMP"
                upgradeUuid = "18159995-d967-4cd2-8885-77BFA97CFA9F"
            }
            linux { iconFile.set(project.file("src/desktopMain/resources/icon.png")) }
        }
    }
}

dependencies {
    implementation(libs.androidx.sqlite.bundled)
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspDesktop", libs.androidx.room.compiler)
}

room { schemaDirectory("$projectDir/schemas") }
// Force exclude kotlinx-coroutines-android from desktop configurations
configurations.configureEach {
    if (name.lowercase().contains("desktop")) {
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-android")
    }
}
// Une dépendance qui tire une kotlin-stdlib d'une autre version que le compilateur est un simple
// avertissement sur JVM, mais une erreur en Kotlin/Wasm (« The version of the Kotlin/Wasm standard
// library differs from the version of the compiler ») : la bibliothèque standard des configurations
// wasmJs suit la version du compilateur.
val versionKotlin = libs.versions.kotlin.get()
configurations.configureEach {
    if (name.startsWith("wasmJs")) {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin" && requested.name.startsWith("kotlin-stdlib")) {
                useVersion(versionKotlin)
            }
        }
    }
}

// Native Image (GraalVM) - expérimental pour Windows single-file
val desktopMainClass = "fr.vetbrain.vetnutri_mp.MainKt"
val nativeImageConfigDir = layout.buildDirectory.dir("native-image/config")
val nativeImageOutputDir = layout.buildDirectory.dir("native/native-image")
val isWindowsHost = providers.systemProperty("os.name")
    .map { it.lowercase().contains("windows") }
    .orElse(false)

tasks.register<JavaExec>("runDesktopWithNativeAgent") {
    group = "native image"
    description = "Lance l'app desktop avec l'agent Native Image pour générer la config de réflexion/JNI."
    dependsOn("desktopJar")
    mainClass.set(desktopMainClass)
    classpath = files(
        tasks.named<Jar>("desktopJar").flatMap { it.archiveFile },
        configurations.getByName("desktopRuntimeClasspath")
    )
    jvmArgs(
        "-agentlib:native-image-agent=config-output-dir=${nativeImageConfigDir.get().asFile.absolutePath}"
    )
}

tasks.register<Exec>("buildWindowsNativeImage") {
    group = "native image"
    description = "Construit un exe Windows single-file via GraalVM native-image (expérimental)."
    dependsOn("desktopJar")
    onlyIf {
        if (!isWindowsHost.get()) {
            logger.warn("buildWindowsNativeImage ignorée: cette tâche doit être lancée sur Windows.")
            false
        } else {
            true
        }
    }

    doFirst {
        val outputDir = nativeImageOutputDir.get().asFile
        outputDir.mkdirs()

        val desktopJar = tasks.named<Jar>("desktopJar").get().archiveFile.get().asFile
        val runtimeFiles = configurations.getByName("desktopRuntimeClasspath").resolve()
        val classpath = (listOf(desktopJar) + runtimeFiles).joinToString(";") { it.absolutePath }
        val outputExe = outputDir.resolve("VetNutriMP.exe").absolutePath

        val args = mutableListOf(
            "native-image",
            "--no-fallback",
            "--enable-url-protocols=http,https",
            "-H:+AddAllCharsets",
            "-H:+ReportExceptionStackTraces",
            "-Dfile.encoding=UTF-8",
            "-cp",
            classpath,
            desktopMainClass,
            outputExe
        )

        val configDir = nativeImageConfigDir.get().asFile
        if (configDir.exists()) {
            args.add(1, "-H:ConfigurationFileDirectories=${configDir.absolutePath}")
        } else {
            logger.lifecycle(
                "Aucune config agent trouvée dans ${configDir.absolutePath}. " +
                    "Exécute d'abord runDesktopWithNativeAgent pour améliorer les chances de succès."
            )
        }

        commandLine(args)
    }
}
