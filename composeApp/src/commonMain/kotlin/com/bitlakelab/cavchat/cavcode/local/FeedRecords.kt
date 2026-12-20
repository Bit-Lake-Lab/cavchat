package com.bitlakelab.cavchat.cavcode.local

/**
 * Which `_cavcode._udp` records a browser that feeds the engine (iOS, ENGINE_API.md
 * `discovery_feed`) hands in. Only records the engine opened — this account's — count toward the
 * [maxAccepted] a client takes (DIRECT.md §5.3), together with those being judged. Records it did
 * not open (other accounts on the network, another hour, broken) are remembered apart, at most
 * [maxRejected] and each for [rejectedFor], and not resolved or fed again meanwhile: other
 * people's computers neither use up the account's places nor cost a resolution each time they are
 * seen.
 *
 * Not thread-safe: the browser uses it from one thread (iOS: the main queue).
 */
class FeedRecords(
    private val now: () -> Long,
    private val maxAccepted: Int = 32,
    private val maxRejected: Int = 128,
    private val rejectedFor: Long = 10L * 60_000,
) {
    private val accepted = LinkedHashSet<String>()
    private val judging = HashSet<String>()

    /** Rejected instances and when, oldest first. */
    private val rejected = LinkedHashMap<String, Long>()

    /** The records the engine holds now. */
    val held: Set<String> get() = accepted

    /** Whether [instance] is worth resolving and feeding: held already, or new while there is room. */
    fun wanted(instance: String): Boolean {
        if (instance in accepted) return true
        if (instance in judging || recentlyRejected(instance)) return false
        return accepted.size + judging.size < maxAccepted
    }

    /** [instance] goes to the engine now: it takes a place until [judged]. False when it is not [wanted]. */
    fun feeding(instance: String): Boolean {
        if (!wanted(instance)) return false
        if (instance !in accepted) judging += instance
        return true
    }

    /**
     * The engine's answer to [instance]: opened ([found]) or not (or no answer). True when the
     * engine held it before and no longer does, so the browser tells it the record went away.
     */
    fun judged(instance: String, found: Boolean): Boolean {
        judging -= instance
        if (found) {
            rejected -= instance
            accepted += instance
            return false
        }
        val held = accepted.remove(instance)
        rejected -= instance
        rejected[instance] = now()
        while (rejected.size > maxRejected) rejected.remove(rejected.keys.first())
        return held
    }

    /** [instance] went away: true when the engine held it (it gets `discovery_lost`). A rejection stays until it ages out. */
    fun lost(instance: String): Boolean {
        judging -= instance
        return accepted.remove(instance)
    }

    /** Browsing stops: everything is forgotten; the records the engine held are returned. */
    fun clear(): List<String> {
        val held = accepted.toList()
        accepted.clear()
        judging.clear()
        rejected.clear()
        return held
    }

    companion object {
        /** The most records a browser resolves at once. */
        const val MAX_RESOLVING = 16
    }

    private fun recentlyRejected(instance: String): Boolean {
        val at = rejected[instance] ?: return false
        if (now() - at < rejectedFor) return true
        rejected -= instance
        return false
    }
}
