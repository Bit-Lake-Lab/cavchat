package com.bitlakelab.iagallery.catalog

import kotlin.math.roundToInt

/** Whether a catalog entry fits a device, and why not (the same rule as cavs-kmp's `DeviceFit`). */
object DeviceFit {
    sealed interface Result {
        data object Fits : Result
        data object Unknown : Result
        data class TooLittleRam(val needGb: Double, val haveGb: Double) : Result
    }

    fun check(entry: CatalogEntry, deviceRamBytes: Long): Result {
        val need = entry.minRamGb ?: return Result.Fits
        if (deviceRamBytes <= 0) return Result.Unknown
        // Devices report a little less than their marketing size (an "8 GB" phone shows 7.4 GB).
        val have = deviceRamBytes / GIB
        return if (have + SLACK_GB >= need) Result.Fits else Result.TooLittleRam(need, have)
    }

    fun describe(result: Result): String? = when (result) {
        Result.Fits -> null
        Result.Unknown -> "Device memory unknown"
        is Result.TooLittleRam ->
            "Needs ${result.needGb.oneDecimal()} GB of RAM; this device has ${result.haveGb.oneDecimal()} GB"
    }

    private const val GIB = 1024.0 * 1024.0 * 1024.0
    private const val SLACK_GB = 1.0
}

internal fun Double.oneDecimal(): String {
    val r = (this * 10).roundToInt()
    return if (r % 10 == 0) "${r / 10}" else "${r / 10}.${r % 10}"
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "—"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024; i++
    }
    return if (i == 0) "$bytes B" else "${v.oneDecimal()} ${units[i]}"
}
