package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.Os
import com.bitlakelab.iagallery.platform.Platform
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

class TestPlatform(
    override val totalRamBytes: Long = 8L * 1024 * 1024 * 1024,
    override val defaultSourceUrl: String = "http://127.0.0.1:8787",
) : Platform {
    override val os = Os.Desktop
    override val description = "test"
    override val isEmulator = false
    override val dataDir: String = Files.join(
        SystemTemporaryDirectory.toString(), "iag-test-" + Random.nextLong().toULong().toString(16),
    ).also { Files.mkdirs(it) }
}
