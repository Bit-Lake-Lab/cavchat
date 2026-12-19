package com.bitlakelab.cavchat.cavcode

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/** A computer running CavCode with remote on, as the account API lists it. */
@Serializable
data class RemoteHost(
    val id: String,
    val name: String = "",
    /** The project CavCode last had open there (it serves every project on that computer). */
    val project: String? = null,
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String? = null,
    val platform: String = "",
    @SerialName("app_version") val appVersion: String? = null,
    @SerialName("connected_at") val connectedAt: String = "",
    @SerialName("public_key") val publicKey: String = "",
) {
    val connectedSince: Instant? get() = runCatching { Instant.parse(connectedAt) }.getOrNull()

    val platformLabel: String
        get() = when (platform) {
            "macos" -> "macOS"
            "windows" -> "Windows"
            "linux" -> "Linux"
            "" -> "Computer"
            else -> platform.replaceFirstChar { it.uppercase() }
        }
}

@Serializable
internal data class RemoteHostList(val hosts: List<RemoteHost> = emptyList())
