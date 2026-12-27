rootProject.name = "CavChat"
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

// The cavs-kmp SDK: built from source next to this repository, or taken from a Maven repository.
val sdkMode = providers.gradleProperty("cavchat.sdk").getOrElse("shim")
if (sdkMode == "composite") {
    val path = providers.gradleProperty("cavchat.sdk.path").getOrElse("../cavs/cavs-kmp")
    includeBuild(path)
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
        if (sdkMode == "maven") {
            // Maven Central above has every release from 0.2.0; mavenLocal is for an SDK built
            // and published locally (cavs-kmp scripts/publish.sh).
            mavenLocal { content { includeGroupAndSubgroups("com.bitlakelab") } }
        }
    }
}

include(":composeApp")
