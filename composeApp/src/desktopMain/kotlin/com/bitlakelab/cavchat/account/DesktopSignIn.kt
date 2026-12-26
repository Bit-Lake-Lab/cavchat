package com.bitlakelab.cavchat.account

import androidx.compose.runtime.Composable
import com.mmk.kmpauth.core.KMPAuth
import com.mmk.kmpauth.core.SignInState
import com.mmk.kmpauth.core.auth.KMPAuthUser
import com.mmk.kmpauth.core.auth.rememberOAuthState
import com.mmk.kmpauth.firebase.firebase
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions

/** The Firebase web app the desktop signs in as (public values, the same the website uses). */
object DesktopFirebase {
    const val API_KEY = DesktopAccountPlatform.WEB_API_KEY
    const val PROJECT_ID = "cavchat-2a2ed"
    const val APP_ID = "1:69703539012:web:a259f72e4cf7d2b43bdf11"
}

internal actual fun configureSignIn() {
    KmpAuthFolder.protect()
    KMPAuth.initialize {
        firebase(apiKey = DesktopFirebase.API_KEY, projectId = DesktopFirebase.PROJECT_ID, applicationId = DesktopFirebase.APP_ID)
    }
}

/**
 * Google through Firebase's own sign-in page, opened in the browser from a page on this
 * computer (localhost is one of the project's authorized domains), so no redirect address has
 * to be registered with Google for the desktop.
 */
@Composable
actual fun rememberGoogleSignIn(onResult: (Result<KMPAuthUser>) -> Unit): SignInState =
    rememberOAuthState(provider = "google.com", requestScopes = listOf("email", "profile"), onResult = onResult)

actual val signInOpensBrowser: Boolean = true

/**
 * Where KMPAuth keeps the desktop's Firebase session: `~/.kmpauth/firebase-session-<key>.json`,
 * holding the refresh token. KMPAuth does not let the app choose the place, so CavChat makes
 * the folder and what is in it its owner's alone (mode 700/600, an owner-only ACL on Windows)
 * before KMPAuth writes there.
 */
object KmpAuthFolder {
    val dir: File get() = File(System.getProperty("user.home"), ".kmpauth")

    fun protect() {
        runCatching {
            val d = dir
            d.mkdirs()
            ownerOnly(d, directory = true)
            d.listFiles()?.forEach { ownerOnly(it, directory = false) }
        }
    }

    private fun ownerOnly(f: File, directory: Boolean) {
        val path = f.toPath()
        if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(if (directory) "rwx------" else "rw-------"))
            return
        }
        val view = Files.getFileAttributeView(path, AclFileAttributeView::class.java) ?: return
        val entry = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(Files.getOwner(path))
            .setPermissions(*AclEntryPermission.entries.toTypedArray())
        // what KMPAuth creates in the folder later takes the same
        if (directory) entry.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
        view.acl = listOf(entry.build())
    }
}

/** Apple accounts are made on iOS; the desktop has no native Sign in with Apple sheet to confirm with. */
@Composable
actual fun rememberAppleConfirmation(): AppleConfirmation? = null
