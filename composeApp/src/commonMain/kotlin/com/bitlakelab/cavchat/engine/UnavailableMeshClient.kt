package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.DeviceInfo
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.cavs.mesh.Speech
import com.bitlakelab.cavs.mesh.Transcript
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * What the app talks to while the runtime cannot be opened (or before it is): every call fails
 * with [reason], so a screen says why instead of answering with something no model wrote.
 */
class UnavailableMeshClient(val reason: String) : MeshClient {
    override val kind = "unavailable"
    override val runtimeVersion = "unavailable"

    private fun fail(): Nothing = throw CavsMeshException("MESH-E-UNAVAILABLE", reason)

    override suspend fun catalog(): List<RemoteModel> = fail()
    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow { fail() }
    override suspend fun installed(): List<InstalledModel> = fail()
    override suspend fun remove(model: String): Long = fail()
    override suspend fun unload(model: String) {}
    override suspend fun chat(model: String, request: ChatRequest): ChatResponse = fail()
    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> = flow { fail() }
    override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean): Transcript = fail()
    override suspend fun speak(model: String, text: String, voice: String?, speed: Float): Speech = fail()
    override suspend fun resetSession(session: String) {}
    override suspend fun deviceInfo(): DeviceInfo = fail()

    override fun events(): Flow<RuntimeEvent> = flow {
        emit(RuntimeEvent.Connection(false))
        awaitCancellation()
    }

    override fun close() {}
}
