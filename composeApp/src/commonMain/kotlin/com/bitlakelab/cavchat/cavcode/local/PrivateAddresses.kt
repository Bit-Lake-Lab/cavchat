package com.bitlakelab.cavchat.cavcode.local

/**
 * The private address rule of local sessions (DIRECT.md §5.4 step 2, the engine's
 * `network: private`): loopback, RFC 1918, IPv4 link-local, CGNAT `100.64.0.0/10`, IPv6 ULA
 * `fc00::/7`, link-local `fe80::/10` and the deprecated site-local `fec0::/10`; an IPv4-mapped
 * IPv6 address counts as its IPv4 address. The engine applies it too; the app applies it to what it
 * dials and to what it hands the engine from the system's browser.
 */
object PrivateAddresses {
    /** Whether [ip] (an IP address, no port) is private; false for anything that does not parse. */
    fun isPrivate(ip: String): Boolean {
        parseV4(ip)?.let { return privateV4(it) }
        val v6 = parseV6(ip) ?: return false
        mappedV4(v6)?.let { return privateV4(it) }
        if (v6.all { it == 0 }) return false
        if (v6.dropLast(1).all { it == 0 } && v6[15] == 1) return true // ::1
        val first = v6[0]
        return first and 0xfe == 0xfc || // fc00::/7
            first == 0xfe && v6[1] and 0x80 == 0x80 // fe80::/10 and fec0::/10
    }

    /**
     * What a local session may dial from a record's `ip:port` strings (§5.3 "Reading"): private
     * addresses only, without IPv6 link-local ones (they need a scope id), IPv4 first, at most [max].
     */
    fun forDial(addrs: List<String>, max: Int = 8): List<String> = addrs
        .mapNotNull { a -> hostOf(a)?.let { a to it } }
        .filter { (_, host) -> isPrivate(host) && !linkLocalV6(host) }
        .sortedBy { (_, host) -> if (parseV4(host) != null) 0 else 1 }
        .map { it.first }
        .distinct()
        .take(max)

    /** The IP of `ip:port`, `[v6]:port` or a bare IP. */
    fun hostOf(address: String): String? {
        val a = address.trim()
        if (a.startsWith("[")) return a.substringAfter('[').substringBefore(']').takeIf { a.contains(']') }
        if (a.count { it == ':' } == 1) return a.substringBefore(':')
        return a.takeIf { it.isNotEmpty() }
    }

    private fun privateV4(b: IntArray): Boolean = when {
        b[0] == 127 -> true
        b[0] == 10 -> true
        b[0] == 172 && b[1] in 16..31 -> true
        b[0] == 192 && b[1] == 168 -> true
        b[0] == 169 && b[1] == 254 -> true
        b[0] == 100 && b[1] in 64..127 -> true
        else -> false
    }

    private fun linkLocalV6(ip: String): Boolean {
        val v6 = parseV6(ip) ?: return false
        return mappedV4(v6) == null && v6[0] == 0xfe && v6[1] and 0xc0 == 0x80
    }

    private fun parseV4(ip: String): IntArray? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        return IntArray(4) { i ->
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all(Char::isDigit)) return null
            p.toInt().takeIf { it <= 255 } ?: return null
        }
    }

    private fun mappedV4(v6: IntArray): IntArray? =
        if ((0 until 10).all { v6[it] == 0 } && v6[10] == 0xff && v6[11] == 0xff) intArrayOf(v6[12], v6[13], v6[14], v6[15]) else null

    /** 16 bytes, or null; accepts `::` and a trailing dotted IPv4 part, and drops a `%scope`. */
    private fun parseV6(ip: String): IntArray? {
        val text = ip.substringBefore('%')
        if (!text.contains(':')) return null
        val groups = text.split("::")
        if (groups.size > 2) return null
        fun words(part: String): List<Int>? {
            if (part.isEmpty()) return emptyList()
            val out = ArrayList<Int>()
            val pieces = part.split(':')
            for ((i, piece) in pieces.withIndex()) {
                if (i == pieces.lastIndex && piece.contains('.')) {
                    val v4 = parseV4(piece) ?: return null
                    out += (v4[0] shl 8) or v4[1]
                    out += (v4[2] shl 8) or v4[3]
                } else {
                    if (piece.isEmpty() || piece.length > 4) return null
                    out += piece.toIntOrNull(16) ?: return null
                }
            }
            return out
        }
        val head = words(groups[0]) ?: return null
        val tail = if (groups.size == 2) words(groups[1]) ?: return null else emptyList()
        val all = if (groups.size == 2) {
            if (head.size + tail.size > 7) return null
            head + List(8 - head.size - tail.size) { 0 } + tail
        } else {
            head
        }
        if (all.size != 8) return null
        return IntArray(16) { i -> if (i % 2 == 0) all[i / 2] shr 8 else all[i / 2] and 0xff }
    }
}
