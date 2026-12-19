package com.bitlakelab.cavchat.engine.serve

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line

/** One server-sent event: its name (`message` when none was given) and its data. */
data class SseEvent(val event: String, val data: String)

/**
 * Reads server-sent events from [channel] until it ends, calling [onEvent] for each. Comments
 * (`: keep-alive`) are skipped; several `data:` lines are joined with newlines.
 */
suspend fun readSse(channel: ByteReadChannel, onEvent: suspend (SseEvent) -> Unit) {
    var name: String? = null
    val data = StringBuilder()
    var hasData = false
    while (true) {
        val line = channel.readUTF8Line() ?: break
        when {
            line.isEmpty() -> {
                if (hasData || name != null) onEvent(SseEvent(name ?: "message", data.toString()))
                name = null
                data.setLength(0)
                hasData = false
            }
            line.startsWith(":") -> Unit
            else -> {
                val field = line.substringBefore(':')
                val value = if (':' in line) line.substringAfter(':').removePrefix(" ") else ""
                when (field) {
                    "event" -> name = value
                    "data" -> {
                        if (hasData) data.append('\n')
                        data.append(value)
                        hasData = true
                    }
                }
            }
        }
    }
    if (hasData) onEvent(SseEvent(name ?: "message", data.toString()))
}
