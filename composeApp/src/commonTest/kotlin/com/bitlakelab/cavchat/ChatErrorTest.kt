package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.ui.chat.mayBeTheGpu
import com.bitlakelab.cavs.mesh.CavsMeshException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Switch to CPU" under a failed answer: only for errors the GPU may have caused. */
class ChatErrorTest {
    private fun described(code: String, message: String) = ModelManager.describe(CavsMeshException(code, message))

    @Test
    fun theCpuIsOfferedOnlyWhenTheGpuMayHaveFailed() {
        assertTrue(mayBeTheGpu(described("MESH-E-INTERNAL", "the runtime panicked")))
        assertTrue(mayBeTheGpu(described("MESH-E-ENGINE", "the GPU failed: shader validation")))
        assertFalse(mayBeTheGpu(described("MESH-E-NOT-FOUND", "'smollm2-135m-instruct' is not ready here; ensure() it first")))
        assertFalse(mayBeTheGpu("connection refused"))
    }
}
