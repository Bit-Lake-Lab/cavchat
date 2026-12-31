package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavs.mesh.CavsMeshException

/**
 * The steps of an install, in the app's words. Runtimes name them differently: the SDK (and serve
 * before model sources) `resolve`, `fetch`, `verify`, `materialize`; serve with model sources
 * (cavchat-cloud docs/SOURCES.md §5) `resolve`, `download`, `verify`, `convert`, `check`,
 * `cleanup`. [normalize] reads any of them.
 */
object InstallPhase {
    const val RESOLVE = "resolve"
    /** Bytes coming in: from the hub, or from the publisher (Ollama, Hugging Face). */
    const val FETCH = "fetch"
    const val VERIFY = "verify"
    /** The download made into the device's store (catalog v5). */
    const val CONVERT = "convert"
    /** The converted model checked against the catalog (catalog v5). */
    const val CHECK = "check"
    /** The download deleted, the converted model kept (catalog v5). */
    const val CLEANUP = "cleanup"
    const val MATERIALIZE = "materialize"
    const val LOAD = "load"

    /** Every phase of a download, in order (not [LOAD], which readies an installed model). */
    val ALL = listOf(RESOLVE, FETCH, VERIFY, CONVERT, CHECK, CLEANUP, MATERIALIZE)

    /** The steps an install from a publisher shows ("step 2 of 4"). */
    val STEPS = listOf(FETCH, VERIFY, CONVERT, CHECK)

    /**
     * The phases that only an install goes through: an installed model being readied (resolve,
     * load) keeps its status, but an update that downloads or converts shows its progress.
     */
    val INSTALL_ONLY = setOf(FETCH, CONVERT, CHECK, CLEANUP)

    fun normalize(phase: String?): String = when (phase?.lowercase()) {
        null, "", "resolving" -> RESOLVE
        "download", "downloading" -> FETCH
        "verifying" -> VERIFY
        "converting", "import", "importing" -> CONVERT
        "checking" -> CHECK
        "cleaning", "cleaning_up" -> CLEANUP
        // serve before model sources: `ready` was its last step, laying the model out
        "ready" -> MATERIALIZE
        else -> phase.lowercase()
    }

    fun label(phase: String): String = when (normalize(phase)) {
        RESOLVE -> "Preparing"
        FETCH -> "Downloading"
        VERIFY -> "Verifying"
        CONVERT -> "Converting"
        CHECK -> "Checking"
        CLEANUP -> "Cleaning up"
        MATERIALIZE -> "Unpacking"
        LOAD -> "Loading"
        else -> phase.replaceFirstChar { it.uppercase() }
    }

    /** Whether [phase] reports bytes worth a progress bar. */
    fun counted(phase: String): Boolean = phase == FETCH || phase == CONVERT

    /** "Step 2 of 4" for a step of [STEPS], null for the others. */
    fun step(phase: String): Pair<Int, Int>? = STEPS.indexOf(phase).takeIf { it >= 0 }?.let { it + 1 to STEPS.size }
}

/**
 * An install that failed, with what the runtime said beyond its code and message
 * (SOURCES.md §10): the bytes a `MESH-E-NO-SPACE` needs and has, why the engine refuses a model.
 */
class InstallFailure(
    val code: String,
    message: String,
    val bytesNeeded: Long? = null,
    val bytesFree: Long? = null,
    val reason: String? = null,
) : RuntimeException(message)

/** The runtime's error code [this] carries, if any. */
fun Throwable.meshCode(): String? = when (this) {
    is CavsMeshException -> code
    is InstallFailure -> code
    else -> null
}

/** The runtime's install errors in plain words, and what the user can do about each. */
object InstallErrors {
    const val NO_SPACE = "MESH-E-NO-SPACE"
    const val DIGEST = "MESH-E-DIGEST"
    const val CONVERT_MISMATCH = "MESH-E-CONVERT-MISMATCH"
    const val SOURCE_UNREACHABLE = "MESH-E-SOURCE-UNREACHABLE"
    const val SOURCE_GONE = "MESH-E-SOURCE-GONE"
    const val CATALOG_SIGNATURE = "MESH-E-CATALOG-SIGNATURE"
    const val CATALOG_ROLLBACK = "MESH-E-CATALOG-ROLLBACK"
    const val FORMAT_NEWER = "MESH-E-FORMAT-NEWER"
    const val ENGINE_TOO_OLD = "MESH-E-ENGINE-TOO-OLD"
    const val UNSUPPORTED = "MESH-E-UNSUPPORTED"
    /**
     * A load of an installed model whose converted copy is older than its catalog entry's
     * `importer_min`: it is converted again from what is on the device (nothing downloaded).
     */
    const val RECONVERT = "MESH-E-RECONVERT"
    /** serve: a pull of a retired model that is not installed. */
    const val MODEL_RETIRED = "model_retired"

    enum class Action {
        /** Try the install again (it goes on from what is on the device). */
        Retry,
        /** Only a newer CavChat (and its runtime) can install it. */
        UpdateApp,
        /** Nothing to do from here. */
        None,
    }

    data class Problem(val text: String, val action: Action)

    /**
     * What to tell the user about an install of [entry] that failed with [code] (the runtime's
     * own [message] when the code says nothing more).
     */
    fun describe(
        code: String?,
        message: String,
        entry: CatalogEntry? = null,
        bytesNeeded: Long? = null,
        bytesFree: Long? = null,
        reason: String? = null,
    ): Problem {
        val from = entry?.sourceName ?: "the model source"
        return when (code) {
            NO_SPACE -> {
                val need = bytesNeeded ?: bytesIn(message)
                val free = bytesFree ?: freeIn(message)
                Problem(
                    if (need != null) {
                        "Not enough free space: installing it needs ${formatBytes(need)} free" +
                            (free?.let { ", and ${formatBytes(it)} is free" } ?: "") + ". Free some space and try again."
                    } else "Not enough free space on this device to install it. Free some space and try again.",
                    Action.Retry,
                )
            }
            SOURCE_UNREACHABLE, "source_unreachable" -> Problem(
                "Could not reach $from. Check the connection and try again: the download goes on from where it stopped.",
                Action.Retry,
            )
            SOURCE_GONE -> if (entry?.link != null) Problem("${from.replaceFirstChar { it.uppercase() }} no longer has this model.", Action.None) else Problem(
                "${from.replaceFirstChar { it.uppercase() }} no longer has this version of the model. It comes back once the catalog points at a new one.",
                Action.None,
            )
            DIGEST, "integrity_error" -> Problem(
                "The download did not match ${if (entry?.link != null) "what its publisher names" else "the catalog"}, so it was deleted. Try again.",
                Action.Retry,
            )
            CONVERT_MISMATCH -> Problem(
                "The converted model did not match the catalog, so it was removed. Try again, or update CavChat.",
                Action.Retry,
            )
            CATALOG_SIGNATURE -> Problem(
                "The model list could not be verified, so nothing was installed. Try again later.",
                Action.Retry,
            )
            CATALOG_ROLLBACK -> Problem(
                "The model list received is older than the one this device has, so it was not used. Try again later.",
                Action.Retry,
            )
            FORMAT_NEWER -> Problem("A newer version of CavChat stored this model. Update CavChat to use it.", Action.UpdateApp)
            ENGINE_TOO_OLD -> Problem("This model needs a newer version of CavChat. Update CavChat to install it.", Action.UpdateApp)
            RECONVERT -> Problem(
                "This model has to be converted again for this version of CavChat before it starts.",
                Action.Retry,
            )
            UNSUPPORTED -> Problem(
                "This model does not run on this device" + (reason ?: message).trim().takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty() + ".",
                Action.None,
            )
            "model_not_found" -> Problem("The catalog no longer has this model.", Action.None)
            MODEL_RETIRED -> Problem("This model is no longer offered, so it cannot be installed.", Action.None)
            else -> Problem(message + (code?.let { " ($it)" } ?: ""), Action.Retry)
        }
    }

    fun describe(t: Throwable, entry: CatalogEntry? = null): Problem = when (t) {
        is InstallFailure -> describe(codeOf(t.code, t.message.orEmpty()), t.message.orEmpty(), entry, t.bytesNeeded, t.bytesFree, t.reason)
        is CavsMeshException -> t.message.orEmpty().let { m ->
            val code = codeOf(t.code, m)
            describe(code, m, entry, reason = if (code == UNSUPPORTED) reasonIn(m) else null)
        }
        else -> Problem(t.message ?: t::class.simpleName ?: "failed", Action.Retry)
    }

    /** SOURCES.md §10's codes. */
    val CODES = setOf(
        NO_SPACE, DIGEST, CONVERT_MISMATCH, SOURCE_UNREACHABLE, SOURCE_GONE, CATALOG_SIGNATURE,
        CATALOG_ROLLBACK, FORMAT_NEWER, ENGINE_TOO_OLD, UNSUPPORTED, RECONVERT,
    )

    /**
     * The §10 code of an error: [code] when it is one, else the one its [message] starts a
     * sentence with (`MESH-E-NO-SPACE: needs …`), as the runtime writes them under a broader code.
     */
    fun codeOf(code: String?, message: String): String? =
        code?.takeIf { it in CODES } ?: CODES.firstOrNull { "$it:" in message } ?: code

    /** Whether an install that failed with [code] should go on by itself the next time the app starts. */
    fun resumable(code: String?): Boolean = code == SOURCE_UNREACHABLE || code == "source_unreachable"

    /** A byte count in a runtime's message ("needs 1234567 bytes"), for runtimes that give no field. */
    internal fun bytesIn(message: String): Long? =
        Regex("""(\d{4,})\s*bytes""").find(message)?.groupValues?.get(1)?.toLongOrNull()

    /** The free bytes a runtime's message gives ("needs N bytes free, M available"). */
    internal fun freeIn(message: String): Long? =
        Regex("""bytes free,\s*(\d+)""").find(message)?.groupValues?.get(1)?.toLongOrNull()

    /** What follows an `MESH-E-UNSUPPORTED:` in a runtime's message: why the engine refuses the model. */
    internal fun reasonIn(message: String): String? =
        message.substringAfter("$UNSUPPORTED:", "").trim().takeIf { it.isNotEmpty() }
}
