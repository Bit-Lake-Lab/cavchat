package com.bitlakelab.cavchat.account

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A secret that belongs to one CavChat session: kept in [inner] with the session id it was made
 * under, and read back only while [session] is that same session. Signed out, revoked or signed in
 * again, it reads as absent and the next write replaces it, however the old session ended (a
 * revocation found at start, a crash between sign-out and cleanup).
 */
class SessionBoundStore(private val inner: SecureStore, private val session: () -> String?) : SecureStore {
    @Serializable
    private data class Bound(val sid: String, val value: String)

    override fun read(): String? {
        val sid = session() ?: return null
        val bound = inner.read()?.let { runCatching { json.decodeFromString<Bound>(it) }.getOrNull() } ?: return null
        return bound.value.takeIf { bound.sid == sid }
    }

    /** Keeps [value] under the current session; signed out, nothing is kept. */
    override fun write(value: String) {
        val sid = session() ?: return
        inner.write(json.encodeToString(Bound(sid, value)))
    }

    override fun clear() = inner.clear()

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
