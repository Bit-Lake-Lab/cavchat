package com.bitlakelab.cavchat.update

import java.io.File

/**
 * What an update replaces, found from the launcher the app runs from (`jpackage.app-path`, which
 * jpackage sets in installed apps): where the installer puts the new version, the folder whose
 * processes belong to this installation ([root]), and how the app starts again.
 */
sealed interface InstallTarget {
    /** The folder everything of this installation is in; null when not installed. */
    val root: File?

    /** `…/CavChat.app`: replaced by the bundle in the release's DMG. */
    data class MacBundle(val bundle: File) : InstallTarget {
        override val root: File get() = bundle
    }

    /** `C:\Program Files\CavChat\CavChat.exe`: upgraded in place by the release's MSI. */
    data class WindowsMsi(val exe: File) : InstallTarget {
        override val root: File get() = File(parentOf(exe.path))
    }

    /** `/opt/cavchat/bin/CavChat`, installed by the `cavchat` .deb: upgraded by the release's .deb. */
    data class LinuxDeb(val launcher: File) : InstallTarget {
        override val root: File get() = launcher.parentFile.parentFile
    }

    /** Not an installation the app can update itself (run from Gradle, a copied app image): the website it is. */
    data class Manual(val why: String) : InstallTarget {
        override val root: File? get() = null
    }

    companion object {
        /** Where the .deb installs the app, and the package dpkg knows it by. */
        const val LINUX_DIR = "/opt/cavchat"
        const val LINUX_PACKAGE = "cavchat"

        /** [path] without its last part, with either separator (Windows paths are read on any OS in the tests). */
        internal fun parentOf(path: String): String = path.substring(0, maxOf(path.lastIndexOf('\\'), path.lastIndexOf('/')).coerceAtLeast(0))

        fun detect(
            osName: String = System.getProperty("os.name").orEmpty(),
            appPath: String? = System.getProperty("jpackage.app-path"),
            env: (String) -> String? = System::getenv,
            exists: (String) -> Boolean = { File(it).exists() },
        ): InstallTarget {
            val launcher = appPath?.takeIf { it.isNotBlank() }?.let(::File) ?: return Manual("not an installed app")
            return when {
                osName.startsWith("Mac") -> {
                    // <bundle>.app/Contents/MacOS/<launcher>
                    val macos = launcher.parentFile
                    val contents = macos?.parentFile
                    val bundle = contents?.parentFile
                    if (macos?.name == "MacOS" && contents?.name == "Contents" && bundle != null && bundle.name.endsWith(".app")) {
                        MacBundle(bundle)
                    } else {
                        Manual("not in an app bundle: $launcher")
                    }
                }
                osName.startsWith("Windows") -> {
                    // the MSI installs into Program Files\<name> (jpackage: no folder chooser)
                    val dir = parentOf(parentOf(launcher.path))
                    val programFiles = listOfNotNull(env("ProgramFiles"), env("ProgramW6432")).filter { it.isNotBlank() }
                    if (launcher.path.endsWith(".exe", ignoreCase = true) && dir.isNotEmpty() &&
                        programFiles.any { it.trimEnd('\\', '/').equals(dir.trimEnd('\\', '/'), ignoreCase = true) }
                    ) {
                        WindowsMsi(launcher)
                    } else {
                        Manual("not installed by the MSI: $launcher")
                    }
                }
                else -> {
                    if (launcher.parentFile?.parentFile?.path == LINUX_DIR && exists("/var/lib/dpkg/info/$LINUX_PACKAGE.list")) {
                        LinuxDeb(launcher)
                    } else {
                        Manual("not installed by the .deb: $launcher")
                    }
                }
            }
        }
    }
}
