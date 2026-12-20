package com.bitlakelab.cavchat.account

import kotlin.random.Random

/**
 * Where the signed-in session is kept: one small secret (the session and who it is, as JSON).
 * Android: a file encrypted with an AES key in the Android Keystore; iOS: the Keychain;
 * desktop: a file in the app's data folder that only its owner can read.
 */
interface SecureStore {
    fun read(): String?
    fun write(value: String)
    fun clear()
}

/** What each platform gives the account: who it is to the API and to Firebase, and the device. */
interface AccountPlatform {
    /** `android`, `ios`, `macos`, `windows` or `linux`: the API's `client` and `platform`. */
    val client: String

    /**
     * The public Firebase API key of this platform's app in project cavchat-2a2ed: what ends an
     * earlier version's sign-in over REST (KMPAuth has its own configuration).
     */
    val firebaseApiKey: String

    /** Sent with every Firebase call: what the API key's app restriction checks. */
    val firebaseHeaders: Map<String, String> get() = emptyMap()

    /**
     * Whether launch options may point the account at other servers (a local mock in tests) or
     * sign in with a test token: debug builds on Android and iOS, always on the desktop.
     */
    val allowsEndpointOverride: Boolean

    val secureStore: SecureStore

    /**
     * Another secret of this installation, kept like the account and apart from it: [name] is a
     * short ASCII name (`p2p-key` …). Deleted with [SecureStore.clear].
     */
    fun secureStore(name: String): SecureStore

    /** The device object for [installationId]; may take a moment (it asks the OS for its name). */
    fun device(installationId: String, appVersion: String): DeviceInfo
}

/** The servers the account talks to. */
data class AccountEndpoints(
    val api: String = API,
    val web: String = WEB,
    val identityToolkit: String = IDENTITY_TOOLKIT,
    val secureToken: String = SECURE_TOKEN,
) {
    /** Where the user sees and manages their devices and sessions. */
    val manageUrl: String get() = web.trimEnd('/') + "/account"

    /**
     * A development or test environment: another account API than CavChat's, which only a
     * debuggable build can be pointed at ([resolve]). Loopback direct connections (a phone over
     * `adb reverse`, an emulator, a host on this computer) are allowed only here. The URLs are
     * compared normalised: CavChat's API with a trailing slash or in capitals is still CavChat's.
     */
    val isDevelopment: Boolean get() = normalized(api) != API

    companion object {
        const val API = "https://cavchat-api.bitlakelab.com"
        const val WEB = "https://cavchat.bitlakelab.com"
        const val IDENTITY_TOOLKIT = "https://identitytoolkit.googleapis.com"
        const val SECURE_TOKEN = "https://securetoken.googleapis.com"

        /**
         * The defaults, or the launch options `account-api`, `account-web` and
         * `account-firebase` (one base for Identity Toolkit and Secure Token) where allowed.
         */
        /** [url] without surrounding spaces or trailing slashes, its scheme and host in lower case. */
        fun normalized(url: String): String {
            val u = url.trim().trimEnd('/')
            val scheme = u.indexOf("://")
            if (scheme < 0) return u
            val pathAt = u.indexOf('/', scheme + 3).let { if (it < 0) u.length else it }
            return u.substring(0, pathAt).lowercase() + u.substring(pathAt)
        }

        fun resolve(allowOverride: Boolean, values: Map<String, String>): AccountEndpoints {
            if (!allowOverride) return AccountEndpoints()
            val firebase = values["account-firebase"]?.takeIf { it.isNotBlank() }
            return AccountEndpoints(
                api = values["account-api"]?.let(::normalized)?.takeIf { it.isNotBlank() } ?: API,
                web = values["account-web"]?.takeIf { it.isNotBlank() } ?: WEB,
                identityToolkit = firebase ?: IDENTITY_TOOLKIT,
                secureToken = firebase ?: SECURE_TOKEN,
            )
        }
    }
}

/** A random (version 4) UUID: the installation id, made once and kept with the settings. */
fun newInstallationId(random: Random = Random.Default): String {
    val b = random.nextBytes(16)
    b[6] = ((b[6].toInt() and 0x0F) or 0x40).toByte()
    b[8] = ((b[8].toInt() and 0x3F) or 0x80).toByte()
    val hex = b.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
}
