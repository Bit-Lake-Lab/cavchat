package com.bitlakelab.iagallery.engine

import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.iagallery.catalog.CatalogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the runtime has said it cannot do with a model, although the catalog lists the capability
 * (image or audio input before the runtime has it). Learned from the runtime's answers, for the
 * life of the app, so a feature can say "not supported by this model yet" instead of failing on
 * every message.
 */
class RuntimeSupport {
    private val _unsupported = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val unsupported: StateFlow<Map<String, Set<String>>> = _unsupported.asStateFlow()

    fun supports(entry: CatalogEntry, capability: String): Boolean =
        entry.has(capability) && capability !in _unsupported.value[entry.id].orEmpty()

    fun markUnsupported(modelId: String, capability: String) =
        _unsupported.update { it + (modelId to (it[modelId].orEmpty() + capability)) }

    fun forget() {
        _unsupported.value = emptyMap()
    }

    companion object {
        // cavs-mesh 650b48c answers a request with image or audio parts with MESH-E-INVALID
        // "invalid type: sequence, expected a string": its request has no parts yet.
        private val UNSUPPORTED = Regex(
            "unsupported|not supported|does not (take|accept|support)|no (vision|audio|image)|sequence, expected a string",
            RegexOption.IGNORE_CASE,
        )

        /** Whether [t] says the runtime or the model cannot do what was asked (rather than failing at it). */
        fun isUnsupported(t: Throwable): Boolean =
            (t is CavsMeshException && t.code == "MESH-E-UNSUPPORTED") || UNSUPPORTED.containsMatchIn(t.message.orEmpty())
    }
}
