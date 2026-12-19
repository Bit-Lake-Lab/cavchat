package com.bitlakelab.cavchat.feature.agent

import java.util.zip.Inflater

internal actual fun inflateRaw(data: ByteArray, size: Int): ByteArray? = runCatching {
    val inflater = Inflater(true)
    try {
        // nowrap needs one byte past the end of the data
        inflater.setInput(data + 0.toByte())
        val out = ByteArray(size)
        var n = 0
        while (n < size && !inflater.finished()) {
            val got = inflater.inflate(out, n, size - n)
            if (got == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            n += got
        }
        out.takeIf { n == size }
    } finally {
        inflater.end()
    }
}.getOrNull()
