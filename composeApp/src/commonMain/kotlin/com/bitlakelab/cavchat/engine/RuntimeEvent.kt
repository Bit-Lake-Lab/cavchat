package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.onSubscription

/**
 * What changes in the runtime, whoever changed it: on desktop the shared runtime tells every app
 * that uses it (a model CavCode downloads shows here as it downloads); on phones the app's own
 * runtime reports what this app did. Models are named as the app asks for them (the catalog
 * entry's `model`).
 *
 * A subscriber first gets a snapshot ([Installed], then [Status]); after a reconnection it gets a
 * new snapshot, which replaces whatever it knew.
 */
sealed interface RuntimeEvent {
    /** Everything installed now. Sent on (re)connection and whenever the set changes. */
    data class Installed(val models: List<InstalledModel>) : RuntimeEvent

    /**
     * A download's progress, for any app's download. [phase] is one of [InstallPhase.ALL];
     * [done] and [total] are bytes during `fetch` (and `convert`, when the runtime counts it).
     */
    data class Pull(val model: String, val phase: String, val done: Long, val total: Long) : RuntimeEvent

    /** A download finished: the model is installed ([Installed] follows). */
    data class PullDone(val model: String, val version: String?) : RuntimeEvent

    /**
     * A download failed or was cancelled (code `cancelled`). [bytesNeeded], [bytesFree] and
     * [reason] are what the runtime adds to some errors (SOURCES.md §10), when it does.
     */
    data class PullError(
        val model: String,
        val code: String,
        val message: String,
        val bytesNeeded: Long? = null,
        val bytesFree: Long? = null,
        val reason: String? = null,
    ) : RuntimeEvent

    /** The models in memory now, and the one being loaded. */
    data class Status(val resident: List<String>, val loading: String?) : RuntimeEvent

    /** The runtime fetched a catalog that differs from the one before. */
    data object CatalogChanged : RuntimeEvent

    /** The link to the runtime dropped ([connected] false) or is back (a snapshot follows). */
    data class Connection(val connected: Boolean) : RuntimeEvent

    companion object {
        /** The phases a download reports, in order, in the app's words ([InstallPhase]). */
        val PHASES = InstallPhase.ALL
    }
}

/**
 * Events of a runtime that lives in this process (the SDK on phones, the demo engine): the client
 * reports what it does here, and [stream] gives each subscriber a snapshot first.
 */
class LocalRuntimeEvents(
    private val installed: suspend () -> List<InstalledModel>,
) {
    private val events = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)

    fun emit(event: RuntimeEvent) {
        events.tryEmit(event)
    }

    /** Sends a fresh [RuntimeEvent.Installed] to the subscribers (nothing when the runtime cannot say). */
    suspend fun installedChanged() {
        val list = try {
            installed()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            return
        }
        emit(RuntimeEvent.Installed(list))
    }

    /** The snapshot is taken once subscribed, so nothing that happens meanwhile is missed. */
    fun stream(): Flow<RuntimeEvent> = events.asSharedFlow().onSubscription {
        val list = runCatching { installed() }.getOrElse { emptyList() }
        emit(RuntimeEvent.Installed(list))
        emit(RuntimeEvent.Status(list.filter { it.loaded }.map { it.model }, null))
    }
}
