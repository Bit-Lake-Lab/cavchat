package com.bitlakelab.cavchat.p2p

import com.bitlakelab.cavchat.account.AccountProfile
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.account.SessionBoundStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The engine and this device's key follow the account (DIRECT.md §5.1). */
class P2pAccountBindingTest {
    @Test
    fun signingOutStopsTheEngineAndForgetsTheKey() = runTest {
        val store = MemoryStore()
        val backends = mutableListOf<FakeEngineBackend>()
        val engine = P2pEngine(P2pBackendFactory { FakeEngineBackend(backgroundScope).also(backends::add) }, store, backgroundScope, StandardTestDispatcher(testScheduler))
        val states = MutableStateFlow<AccountState>(AccountState.SignedOut())
        backgroundScope.stopP2pOnSignOut(engine, states)
        runCurrent()

        // the app starts signed out until the stored account loads: nothing happens
        states.value = AccountState.SignedIn(AccountProfile(null, null, null))
        runCurrent()
        engine.start()
        assertEquals(0, store.clears)

        states.value = AccountState.SignedOut()
        runCurrent()
        assertFalse(engine.isRunning)
        assertNull(store.value)
        assertTrue(backends.single().closed)
    }

    @Test
    fun theKeyIsReadOnlyUnderTheSessionItWasMadeIn() {
        val inner = MemoryStore()
        var session: String? = "s1"
        val store = SessionBoundStore(inner) { session }
        store.write("key-1")
        assertEquals("key-1", store.read())

        // another session (signed in again, or revoked and replaced): absent, then replaced
        session = "s2"
        assertNull(store.read())
        store.write("key-2")
        assertEquals("key-2", store.read())

        // signed out: nothing is read or kept
        session = null
        assertNull(store.read())
        store.write("key-3")
        session = "s2"
        assertEquals("key-2", store.read())

        // something that is not a bound key reads as absent
        inner.value = "not json"
        assertNull(store.read())
        store.clear()
        assertNull(inner.value)
    }
}
