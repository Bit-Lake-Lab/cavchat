package com.bitlakelab.cavchat.support

import com.bitlakelab.cavchat.BuildConfig

/**
 * Where "Report a problem" sends tickets: Bit Lake Lab Support's widget endpoints for the product
 * CavChat, named by its public key (`pk_…`, made to ship in apps; the product's server secret
 * never comes near the app). Without a key the feature is off and its entries are hidden.
 */
data class SupportConfig(val url: String, val publicKey: String) {
    val enabled: Boolean get() = url.isNotBlank() && KEY.matches(publicKey)

    /** `POST` here opens a ticket (JSON, or multipart with images). */
    val ticketsUrl: String get() = url.trimEnd('/') + "/api/widget/v1/tickets"

    /** The reporter's private page of ticket [id], opened with its access key. */
    fun ticketLink(id: String, accessKey: String): String =
        url.trimEnd('/') + "/t/" + encode(id) + "?k=" + encode(accessKey)

    companion object {
        /** The public widget keys Support hands out. */
        private val KEY = Regex("^pk_[A-Za-z0-9_-]{16,64}$")

        /** What the build names (gradle.properties `cavchat.support.url` and `cavchat.support.key`). */
        val BUILT_IN = SupportConfig(BuildConfig.SUPPORT_URL, BuildConfig.SUPPORT_KEY)

        /**
         * The build's, or the launch options `support-url` and `support-key` where the platform
         * allows overrides (desktop, debug builds on phones): a fake server in tests.
         */
        fun resolve(allowOverride: Boolean, values: Map<String, String>, builtIn: SupportConfig = BUILT_IN): SupportConfig {
            if (!allowOverride) return builtIn
            return SupportConfig(
                url = values["support-url"]?.takeIf { it.isNotBlank() } ?: builtIn.url,
                publicKey = values["support-key"] ?: builtIn.publicKey,
            )
        }

        private fun encode(s: String): String = buildString {
            s.encodeToByteArray().forEach { b ->
                val c = b.toInt().toChar()
                if (b >= 0 && (c.isLetterOrDigit() || c in "-_.~")) append(c)
                else append('%').append((b.toInt() and 0xff).toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}
