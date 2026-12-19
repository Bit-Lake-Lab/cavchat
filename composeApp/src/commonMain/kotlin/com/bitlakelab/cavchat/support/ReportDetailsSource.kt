package com.bitlakelab.cavchat.support

import kotlin.math.roundToLong

/** The device, as the report names it. */
data class DeviceFacts(
    /** `android`, `ios`, `macos`, `windows` or `linux`. */
    val platform: String,
    /** As people read it: "Android 15", "macOS 26.2". */
    val osVersion: String?,
    /** The hardware model: "Google Pixel 9", "Mac16,7", "iPhone17,1". */
    val model: String?,
    val memoryBytes: Long,
)

/** The app's state that helps reproduce a problem. */
data class AppFacts(
    /** The model runtime and its version: "cavs-mesh 0.6.0". */
    val runtime: String?,
    /** The chat model picked last, by catalog id. */
    val model: String?,
    /** Where that model computes: `cpu`, `gpu`, or `auto` while the runtime has not said. */
    val backend: String?,
    /** The runtime's GPU, when it has one. */
    val gpu: String?,
    val signedIn: Boolean,
    /** How many of the account's computers have CavCode's remote on. */
    val cavcodeComputers: Int,
)

/** Gathers [ReportDetails] when the form opens, from wherever the app keeps each fact. */
fun interface ReportDetailsSource {
    suspend fun collect(screen: String): ReportDetails
}

object ReportDetailsBuilder {
    /** `CavChat/0.1.0 (android 15; Google Pixel 9)`. */
    fun userAgent(appName: String, appVersion: String, device: DeviceFacts): String {
        val version = device.osVersion?.let(::versionNumber)?.takeIf { it.isNotBlank() }
        val system = listOfNotNull(device.platform, version).joinToString(" ")
        val parts = listOfNotNull(system, device.model?.takeIf { it.isNotBlank() }).joinToString("; ")
        return "$appName/$appVersion ($parts)"
    }

    fun build(appName: String, appVersion: String, device: DeviceFacts, app: AppFacts, locale: String, screen: String): ReportDetails =
        ReportDetails(
            appVersion = appVersion,
            userAgent = userAgent(appName, appVersion, device),
            metadata = TicketPayload.clamp(
                linkedMapOf(
                    "app_version" to appVersion,
                    "platform" to device.platform,
                    "os_version" to device.osVersion.orEmpty(),
                    "device" to device.model.orEmpty(),
                    "locale" to locale,
                    "runtime" to app.runtime.orEmpty(),
                    "model" to app.model.orEmpty(),
                    "backend" to app.backend.orEmpty(),
                    "gpu" to app.gpu.orEmpty(),
                    "memory_gb" to gigabytes(device.memoryBytes),
                    "signed_in" to app.signedIn.toString(),
                    "screen" to screen,
                    "cavcode_computers" to app.cavcodeComputers.toString(),
                ),
            ),
        )

    /** "15" of "Android 15", "26.2" of "macOS 26.2": the OS's name is the platform already. */
    fun versionNumber(osVersion: String): String {
        val words = osVersion.trim().split(' ', limit = 2)
        return if (words.size == 2 && words[0].lowercase() in OS_NAMES) words[1].trim() else osVersion.trim()
    }

    /** Memory in GiB with one decimal ("7.6"), whole numbers without it ("16"); empty when unknown. */
    fun gigabytes(bytes: Long): String {
        if (bytes <= 0) return ""
        val tenths = (bytes.toDouble() / (1L shl 30) * 10).roundToLong()
        return if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
    }

    private val OS_NAMES = setOf("android", "ios", "ipados", "macos", "windows", "linux")
}
