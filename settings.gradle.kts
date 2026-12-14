rootProject.name = "VetNutriMP"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
         mavenCentral()
        // Dépôt de développement de Compose : limité aux groupes de JetBrains, pour qu'un
        // paquet d'un autre groupe ne puisse jamais en venir (confusion de dépendances).
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev") {
            mavenContent {
                includeGroupAndSubgroups("org.jetbrains.compose")
                includeGroupAndSubgroups("org.jetbrains.androidx")
                includeGroupAndSubgroups("org.jetbrains.skiko")
            }
        }
    }
}

include(":composeApp")