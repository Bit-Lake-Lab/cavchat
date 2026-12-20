package com.bitlakelab.cavchat.p2p

import com.bitlakelab.cavchat.account.AccountState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Ties the engine to the account (DIRECT.md §5.1): signing out — by the user, or a revoked
 * session — stops it, closing every direct connection, and deletes this device's key. Only a
 * signed-in → signed-out change counts: the app starts signed out until the stored account loads.
 */
fun CoroutineScope.stopP2pOnSignOut(engine: P2pEngine, states: Flow<AccountState>): Job = launch {
    var signedIn = false
    states.collect { state ->
        when (state) {
            is AccountState.SignedIn -> signedIn = true
            is AccountState.SignedOut -> if (signedIn) {
                signedIn = false
                engine.stop(forgetKey = true)
            }
            AccountState.Finishing -> Unit
        }
    }
}
