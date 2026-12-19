import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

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
val sdkVersion = providers.gradleProperty("cavchat.sdk.version").getOrElse("0.1.9")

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

// The app's resources. No model catalog is bundled: it comes from the model hub (on desktop through
// the shared runtime), and the copy fetched last is kept in the app's data.
val mergeAppResources = tasks.register<Sync>("mergeAppResources") {
    from("src/commonMain/composeResources")
    into(layout.buildDirectory.dir("generated/appResources/commonMain"))
}

// The desktop app talks to the computer's shared model runtime over HTTP (cavchat-cloud
// docs/MODELS.md §6): it keeps the SDK's types but not the runtime library the SDK's jar carries.
interface ArchiveServices {
    @get:javax.inject.Inject val archives: ArchiveOperations
}
if (sdkMode == "maven") {
    val meshJvm = configurations.detachedConfiguration(dependencies.create("com.bitlakelab.cavs:mesh-jvm:$sdkVersion"))
        .apply { isTransitive = false }
    val archives = objects.newInstance<ArchiveServices>().archives
    val meshJvmWithoutNatives = tasks.register<Jar>("meshJvmWithoutNatives") {
        from(meshJvm.elements.map { files -> files.map { archives.zipTree(it.asFile) } }) { exclude("natives/**", "META-INF/MANIFEST.MF") }
        archiveFileName.set("mesh-jvm-$sdkVersion-without-natives.jar")
        destinationDirectory.set(layout.buildDirectory.dir("meshJvm"))
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
    configurations.matching { it.name == "desktopRuntimeClasspath" || it.name == "desktopTestRuntimeClasspath" }.configureEach {
        exclude(group = "com.bitlakelab.cavs", module = "mesh-jvm")
    }
    kotlin.sourceSets.getByName("desktopMain").dependencies { runtimeOnly(files(meshJvmWithoutNatives)) }
    kotlin.sourceSets.getByName("desktopTest").dependencies { runtimeOnly(files(meshJvmWithoutNatives)) }
}

/**
 * The `cavs-mesh` binary the desktop app starts as the computer's shared model runtime
 * (cavchat-cloud docs/MODELS.md §4), pinned in `mesh.json` as CavCode pins its own: the binary for
 * this OS, from `<cavchat.mesh.dist>/<commit>/<file>`, checked against its sha256 and put in the
 * app's resources with `cavs-mesh.json` (its version and API level) beside it.
 */
abstract class PrepareMeshBinary : DefaultTask() {
    @get:InputFile abstract val pin: RegularFileProperty
    @get:Input abstract val dist: Property<String>
    @get:Input abstract val target: Property<String>
    @get:Input abstract val resourceDir: Property<String>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun prepare() {
        @Suppress("UNCHECKED_CAST")
        val json = groovy.json.JsonSlurper().parse(pin.get().asFile) as Map<String, Any?>
        val commit = json["commit"] as String
        @Suppress("UNCHECKED_CAST")
        val t = (json["targets"] as Map<String, Map<String, Any?>>)[target.get()]
            ?: throw GradleException("mesh.json pins no cavs-mesh for ${target.get()}")
        val binary = File(dist.get(), "$commit/${t["file"]}")
        if (!binary.isFile) throw GradleException("cavs-mesh $commit for ${target.get()} is not at $binary (set -Pcavchat.mesh.dist)")
        val digest = MessageDigest.getInstance("SHA-256")
        binary.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (sha != t["sha256"]) throw GradleException("$binary: sha256 $sha, mesh.json pins ${t["sha256"]}")
        val out = output.get().asFile
        out.deleteRecursively()
        val dir = File(out, resourceDir.get()).apply { mkdirs() }
        val dest = File(dir, binary.name)
        binary.copyTo(dest, overwrite = true)
        dest.setExecutable(true, false)
        File(dir, "cavs-mesh.json").writeText(
            groovy.json.JsonOutput.toJson(mapOf("version" to json["version"], "commit" to commit, "api" to json["api"])) + "\n",
        )
    }
}

val prepareMeshBinary = tasks.register<PrepareMeshBinary>("prepareMeshBinary") {
    val os = System.getProperty("os.name").lowercase()
    val arch = if (System.getProperty("os.arch").lowercase() in setOf("aarch64", "arm64")) "arm64" else "x64"
    val (pinOs, composeOs) = when {
        os.startsWith("mac") -> "darwin" to "macos"
        os.startsWith("windows") -> "windows" to "windows"
        else -> "linux" to "linux"
    }
    pin.set(layout.projectDirectory.file("mesh.json"))
    dist.set(providers.gradleProperty("cavchat.mesh.dist").orElse("/Volumes/Data/cavcode-dist/mesh"))
    target.set("$pinOs-$arch")
    resourceDir.set("$composeOs-$arch")
    output.set(layout.buildDirectory.dir("meshResources"))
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
            // the shared model runtime's binary for this OS (prepareMeshBinary)
            appResourcesRootDir.set(prepareMeshBinary.flatMap { it.output })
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

// The packaging copies the app's resources without their mode: give the model runtime's binary
// back its executable bit in the app image, which the installers are made from (the app also
// copies it beside the shared runtime when it cannot run it in place).
// The app image does not see a change in the resources alone: the pinned binary is an input of
// its own.
afterEvaluate {
    tasks.matching { it.name.matches(Regex("create(Release)?Distributable(Impl)?")) }.configureEach {
        inputs.files(prepareMeshBinary.flatMap { it.output }).withPropertyName("meshBinary")
        doLast {
            outputs.files.asFileTree.matching { include("**/resources/cavs-mesh", "**/resources/cavs-mesh.exe") }
                .forEach { it.setExecutable(true, false) }
        }
    }
}
