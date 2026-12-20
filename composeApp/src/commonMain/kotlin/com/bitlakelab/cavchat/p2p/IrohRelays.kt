package com.bitlakelab.cavchat.p2p

/** The iroh relays an engine runs with (ENGINE_API.md `start`). */
sealed interface RelayMode {
    /** `no_relays`: direct addresses only. Local sessions need nothing more (DIRECT.md §5). */
    data object None : RelayMode

    /** `relays`: the relay's `iroh_relays` (DIRECT.md §2.1); empty means iroh's own. */
    data class Listed(val urls: List<String>) : RelayMode
}

/**
 * The relay's `iroh_relays` as the engine takes them: absolute `https://` URLs with a host and no
 * credentials, no duplicates, at most [P2pEngine.MAX_RELAYS]. `http://` only where allowed (a
 * debug build pointed at a development API, for a local test relay; only a debug engine takes it).
 * Anything else is dropped: the list comes from the relay, and one bad entry must neither stop the
 * engine nor, through the engine's refusal, cost the device its key.
 */
object IrohRelays {
    /** The longest URL kept. */
    const val MAX_URL = 512

    fun usable(urls: List<String>, allowHttp: Boolean = false): List<String> {
        val list = ArrayList<String>()
        for (url in urls) {
            if (list.size == P2pEngine.MAX_RELAYS) break
            if (isUsable(url, allowHttp) && url !in list) list += url
        }
        return list
    }

    fun isUsable(url: String, allowHttp: Boolean = false): Boolean {
        if (url.isEmpty() || url.length > MAX_URL || url.any { it <= ' ' || it.code >= 0x7f }) return false
        val rest = when {
            url.startsWith("https://") -> url.substring("https://".length)
            allowHttp && url.startsWith("http://") -> url.substring("http://".length)
            else -> return false
        }
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || '@' in authority) return false
        val port: String?
        if (authority.startsWith('[')) {
            val close = authority.indexOf(']')
            if (close < 2) return false
            val host = authority.substring(1, close)
            if (!host.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) return false
            val after = authority.substring(close + 1)
            if (after.isNotEmpty() && !after.startsWith(':')) return false
            port = if (after.isEmpty()) null else after.substring(1)
        } else {
            val host = authority.substringBefore(':')
            if (host.isEmpty() || !host.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-' }) return false
            port = if (':' in authority) authority.substringAfter(':') else null
        }
        if (port != null && (port.isEmpty() || port.length > 5 || !port.all { it in '0'..'9' } || port.toInt() !in 1..65535)) return false
        return true
    }
}
