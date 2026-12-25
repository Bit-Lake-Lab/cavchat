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
            mavenLocal { content { includeGroupAndSubgroups("com.bitlakelab") } }
            maven("https://maven.pkg.github.com/Bit-Lake-Lab/cavs-kmp") {
                content { includeGroupAndSubgroups("com.bitlakelab") }
                credentials {
                    username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).getOrElse("")
                    password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).getOrElse("")
                }
            }
        }
    }
}

include(":composeApp")
