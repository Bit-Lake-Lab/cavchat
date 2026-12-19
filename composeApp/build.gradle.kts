import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    // Reads google-services.json (the Firebase Android app) for the Firebase SDK that signs in.
    alias(libs.plugins.google.services)
}

val appVersion = "0.1.0"

// Where the cavs-kmp SDK comes from: gradle.properties `cavchat.sdk` (shim | composite | maven).
// This is the only place that changes when the SDK does.
val sdkMode = providers.gradleProperty("cavchat.sdk").getOrElse("shim")
val sdkVersion = providers.gradleProperty("cavchat.sdk.version").getOrElse("0.1.7")

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
    }
    // iOS tests run on the simulator named by -Pcavchat.ios.testDevice (a UDID), else Gradle's default.
    providers.gradleProperty("cavchat.ios.testDevice").orNull?.let { device ->
        iosSimulatorArm64().testRuns.getByName("test").deviceId = device
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        optIn.add("kotlin.time.ExperimentalTime")
    }

    sourceSets {
        val desktopMain by getting
        val desktopTest by getting
        commonMain {
            if (sdkMode == "shim") kotlin.srcDir("src/sdkShim/kotlin")
            dependencies {
                implementation(libs.compose.runtime)
                implementation(libs.compose.foundation)
                implementation(libs.compose.ui)
                implementation(libs.compose.material3)
                implementation(libs.compose.material.icons.extended)
                implementation(libs.compose.components.resources)
                implementation(libs.compose.nav3)
                implementation(libs.androidx.lifecycle.viewmodelCompose)
                implementation(libs.androidx.lifecycle.runtimeCompose)
                implementation(libs.androidx.lifecycle.viewmodelNavigation3)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.datetime)
                implementation(libs.kotlinx.io.core)
                implementation(libs.ktor.client.core)
                implementation(libs.koin.core)
                implementation(libs.koin.compose)
                implementation(libs.koin.compose.viewmodel)
                // Signing in with Google and Apple through Firebase: native on Android and iOS,
                // the browser and Firebase's REST API on desktop.
                implementation(libs.kmpauth.google)
                implementation(libs.kmpauth.apple)
                implementation(libs.kmpauth.firebase)
                implementation(libs.kmpauth.uihelper)
                implementation(libs.cryptography.core)
                if (sdkMode != "shim") {
                    implementation("com.bitlakelab.cavs:mesh:$sdkVersion")
                    implementation("com.bitlakelab.cavs:models:$sdkVersion")
                }
            }
        }
        androidMain.dependencies {
            implementation(libs.androidx.activityCompose)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.exifinterface)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.koin.android)
            implementation(libs.cryptography.provider.jdk)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.cryptography.provider.cryptokit)
        }
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.cryptography.provider.jdk)
        }
        commonTest {
            // the CavCode remote-session crypto vectors, also run on an Android device (below)
            kotlin.srcDir("src/remoteVectorsTest/kotlin")
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.ktor.client.mock)
            }
        }
        val androidInstrumentedTest by getting {
            kotlin.srcDir("src/remoteVectorsTest/kotlin")
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.androidx.test.runner)
                implementation(libs.androidx.test.junit)
            }
        }
        desktopTest.dependencies {
            implementation(compose.desktop.uiTestJUnit4)
            implementation(compose.desktop.currentOs)
        }
        matching { it.name.startsWith("ios") }.configureEach {
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
            languageSettings.optIn("kotlinx.cinterop.BetaInteropApi")
        }
    }
}

// The app's resources plus the model catalog it ships: the models track's models/catalog.json when
// the repository has it, the development catalog otherwise.
val bundledCatalog = rootProject.layout.projectDirectory.file("models/catalog.json").asFile
    .takeIf { it.exists() } ?: layout.projectDirectory.file("catalog/dev-catalog.json").asFile
val mergeAppResources = tasks.register<Sync>("mergeAppResources") {
    from("src/commonMain/composeResources")
    from(bundledCatalog) {
        into("files")
        rename { "catalog.json" }
    }
    into(layout.buildDirectory.dir("generated/appResources/commonMain"))
}

compose.resources {
    packageOfResClass = "com.bitlakelab.cavchat.resources"
    generateResClass = always
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = layout.dir(mergeAppResources.map { it.destinationDir }),
    )
}

android {
    namespace = "com.bitlakelab.cavchat"
    compileSdk {
        // "37.1": API level and minor level (Compose 1.13 compiles against the 37.1 APIs)
        val (major, minor) = libs.versions.android.compileSdk.get().split(".").map { it.toInt() } + 0
        version = release(major) { minorApiLevel = minor }
    }
    defaultConfig {
        applicationId = "com.bitlakelab.cavchat"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = appVersion
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        jniLibs { useLegacyPackaging = true }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true }
}

compose.desktop {
    application {
        mainClass = "com.bitlakelab.cavchat.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            // The packaged app carries its own Java runtime, made of only the modules listed here
            // (`gradle run` uses the full JDK, so a missing one only shows in the packaged app).
            // The list is what `./gradlew :composeApp:suggestRuntimeModules` reports, among them
            // jdk.httpserver (the sign-in's browser flow answers on a loopback server) and
            // jdk.management (the device's RAM, read at start-up), plus jdk.crypto.ec, which jdeps
            // cannot see: Java 21 loads its elliptic-curve provider at run time, and TLS and the
            // CavCode remote sessions' P-256 key exchange need it.
            modules(
                "java.compiler", "java.instrument", "java.naming", "java.net.http", "java.sql",
                "jdk.httpserver", "jdk.management", "jdk.unsupported", "jdk.crypto.ec",
            )
            packageName = "CavChat"
            packageVersion = appVersion
            vendor = "BitLake Lab"
            // Icons made by icons/generate.sh from the masters in icons/ (see icons/README.md).
            macOS {
                bundleID = "com.bitlakelab.cavchat"
                // jpackage refuses a macOS bundle whose version starts with 0: until the
                // app reaches 1.0, 0.MINOR.PATCH is packaged as 1.MINOR.PATCH on macOS.
                packageVersion = appVersion.split('.').let { v ->
                    if (v[0] == "0") (listOf("1") + v.drop(1)).joinToString(".") else appVersion
                }
                iconFile.set(project.file("icons/cavchat.icns"))
            }
            windows { iconFile.set(project.file("icons/cavchat.ico")) }
            linux { iconFile.set(project.file("icons/cavchat-desktop.png")) }
        }
    }
}

// Renders screens without a window: ./gradlew :composeApp:snapshot --args="OUT_DIR 1100x820 home settings"
tasks.register<JavaExec>("snapshot") {
    val desktop = kotlin.targets.getByName("desktop").compilations.getByName("main")
    dependsOn(desktop.compileTaskProvider)
    classpath = files(desktop.output.allOutputs, desktop.runtimeDependencyFiles)
    mainClass.set("com.bitlakelab.cavchat.tools.SnapshotKt")
}

// A fake CavCode host on the real relay, with a throwaway user, to try the CavCode screens end to
// end (see LiveFakeHost.kt): CAVCHAT_SA_B64=… CAVCHAT_API_KEY=… ./gradlew :composeApp:fakeCavCodeHost
tasks.register<JavaExec>("fakeCavCodeHost") {
    val tests = kotlin.targets.getByName("desktop").compilations.getByName("test")
    dependsOn(tests.compileTaskProvider)
    classpath = files(tests.output.allOutputs, tests.runtimeDependencyFiles)
    mainClass.set("com.bitlakelab.cavchat.cavcode.LiveFakeHostKt")
}
