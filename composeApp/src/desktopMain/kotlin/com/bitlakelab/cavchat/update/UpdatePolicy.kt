package com.bitlakelab.cavchat.update

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** "Later" on [version] at [at]. */
data class Dismissal(val version: String, val at: Instant)

/** When the desktop app looks for a new version and when it offers one. */
object UpdatePolicy {
    /** The first check waits for the app to settle after start-up. */
    val FIRST_CHECK: Duration = 15.seconds

    /** Then one check every so often, for apps that stay open for days. */
    val CHECK_EVERY: Duration = 6.hours

    /** "Later" hides a version until the next start-up, or for this long in an app left open. */
    val REMIND_AFTER: Duration = 24.hours

    /** The launch option that names another manifest (debug builds only). */
    const val MANIFEST_OPTION = "update-manifest"

    /**
     * The manifest to read, or null for no checks: a release build reads ours when it runs
     * installed (jpackage's launcher, [packaged]); a debug build reads only the manifest its launch
     * options name ([override], `--cavchat-update-manifest=<url>`), never ours, so development runs
     * and test builds never offer a real release.
     */
    fun manifestUrl(debug: Boolean, packaged: Boolean, override: String?): String? = when {
        debug -> override?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        packaged -> UpdateManifest.URL
        else -> null
    }

    /**
     * Whether to offer [release] to an app at [current]: only a newer version, and not one the
     * user put off with "Later" less than [REMIND_AFTER] ago (a newer one than that is offered).
     */
    fun shouldOffer(current: String, release: DesktopRelease, dismissed: Dismissal?, now: Instant): Boolean {
        if (!UpdateManifest.isNewer(release.version, current)) return false
        if (dismissed == null || now - dismissed.at >= REMIND_AFTER) return true
        return UpdateManifest.isNewer(release.version, dismissed.version)
    }
}
