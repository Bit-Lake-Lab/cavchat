package com.bitlakelab.cavchat.p2p

import com.bitlakelab.cavchat.cavcode.local.FeedRecords
import com.bitlakelab.cavchat.cavcode.local.LocalBrowser
import com.bitlakelab.cavchat.cavcode.local.PrivateAddresses
import com.bitlakelab.cavchat.cavcode.remote.monotonicMillis
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import platform.Network.nw_browse_descriptor_create_bonjour_service
import platform.Network.nw_browse_descriptor_set_include_txt_record
import platform.Network.nw_browse_result_change_result_added
import platform.Network.nw_browse_result_change_result_removed
import platform.Network.nw_browse_result_change_txt_record_changed
import platform.Network.nw_browse_result_copy_endpoint
import platform.Network.nw_browse_result_copy_txt_record_object
import platform.Network.nw_browse_result_get_changes
import platform.Network.nw_browser_cancel
import platform.Network.nw_browser_create
import platform.Network.nw_browser_set_browse_results_changed_handler
import platform.Network.nw_browser_set_queue
import platform.Network.nw_browser_start
import platform.Network.nw_endpoint_get_bonjour_service_name
import platform.Network.nw_parameters_copy_default_protocol_stack
import platform.Network.nw_parameters_create
import platform.Network.nw_protocol_stack_set_transport_protocol
import platform.Network.nw_txt_record_apply
import platform.Network.nw_udp_create_options
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue

/**
 * Browsing on iOS (DIRECT.md §5.3): raw multicast needs an Apple entitlement, so Network.framework
 * browses `_cavcode._udp` (listed in `NSBonjourServices`) with its TXT records, the system's
 * DNS-SD resolves each record to an IPv4 address and port ([DnsSdResolver]), and the engine gets
 * it with `discovery_feed`; a record that goes away, with `discovery_lost`. The engine opens the
 * records and keeps only this account's; [FeedRecords] counts only those toward the 32 a client
 * takes and keeps the others from being resolved again for a while. Network.framework and DNS-SD
 * answer on the main queue, and every field here is used there.
 */
@OptIn(ExperimentalForeignApi::class)
class BonjourFeedBrowser(private val scope: CoroutineScope) : LocalBrowser {
    private var browser: NSObject? = null
    private var engine: P2pEngine? = null
    private val resolving = HashMap<String, () -> Unit>()
    private val records = FeedRecords(monotonicMillis())

    override suspend fun start(engine: P2pEngine): Unit = withContext(Dispatchers.Main) {
        if (browser != null) return@withContext
        this@BonjourFeedBrowser.engine = engine
        val descriptor = nw_browse_descriptor_create_bonjour_service(SERVICE, DOMAIN)
        nw_browse_descriptor_set_include_txt_record(descriptor, true)
        val b = nw_browser_create(descriptor, udp())
        nw_browser_set_queue(b, dispatch_get_main_queue())
        nw_browser_set_browse_results_changed_handler(b) { old, new, _ ->
            val changes = nw_browse_result_get_changes(old, new)
            if (changes and nw_browse_result_change_result_removed.toULong() != 0uL) old?.let(::lost)
            val changed = nw_browse_result_change_result_added.toULong() or nw_browse_result_change_txt_record_changed.toULong()
            if (changes and changed != 0uL) new?.let(::resolve)
        }
        nw_browser_start(b)
        browser = b
    }

    override suspend fun stop(engine: P2pEngine): Unit = withContext(Dispatchers.Main) {
        browser?.let(::nw_browser_cancel)
        browser = null
        resolving.values.forEach { cancel -> cancel() }
        resolving.clear()
        val gone = records.clear()
        this@BonjourFeedBrowser.engine = null
        if (engine.isRunning) for (instance in gone) runCatching { engine.call("discovery_lost", buildJsonObject { put("instance", instance) }) }
    }

    /**
     * Plain UDP parameters for the browser. Built from an empty stack: `NW_PARAMETERS_DISABLE_PROTOCOL`
     * is a sentinel block that loses its identity crossing from Kotlin, which would leave DTLS on.
     */
    private fun udp(): NSObject? {
        val parameters = nw_parameters_create()
        nw_protocol_stack_set_transport_protocol(nw_parameters_copy_default_protocol_stack(parameters), nw_udp_create_options())
        return parameters
    }

    /** Reads the record's TXT and resolves its instance to an address. */
    private fun resolve(result: NSObject) {
        val endpoint = nw_browse_result_copy_endpoint(result) ?: return
        val instance = nw_endpoint_get_bonjour_service_name(endpoint)?.toKString() ?: return
        // a record the engine refused a moment ago, or no room for another: not resolved
        if (!records.wanted(instance)) return
        if (instance !in resolving && resolving.size >= FeedRecords.MAX_RESOLVING) return
        val txt = HashMap<String, String>()
        nw_browse_result_copy_txt_record_object(result)?.let { record ->
            nw_txt_record_apply(record) { key, _, value, length ->
                val k = key?.toKString()
                if (k != null && txt.size < MAX_TXT_KEYS) txt[k] = value?.readBytes(length.toInt())?.decodeToString().orEmpty()
                true
            }
        }
        resolving.remove(instance)?.invoke()
        var cancel: (() -> Unit)? = null
        cancel = DnsSdResolver.resolve(instance, SERVICE, DOMAIN) { address, port ->
            if (resolving[instance] === cancel) resolving.remove(instance)
            if (PrivateAddresses.isPrivate(address)) feed(instance, txt, address, port) else records.judged(instance, found = false)
        }
        resolving[instance] = cancel
        // a record that never resolves stops trying
        scope.launch(Dispatchers.Main) {
            delay(RESOLVE_TIMEOUT)
            if (resolving[instance] === cancel) resolving.remove(instance)?.invoke()
        }
    }

    private fun lost(result: NSObject) {
        val instance = nw_browse_result_copy_endpoint(result)?.let { nw_endpoint_get_bonjour_service_name(it)?.toKString() } ?: return
        resolving.remove(instance)?.invoke()
        if (!records.lost(instance)) return
        val e = engine ?: return
        sendLost(e, instance)
    }

    private fun sendLost(e: P2pEngine, instance: String) {
        scope.launch { runCatching { e.call("discovery_lost", buildJsonObject { put("instance", instance) }) } }
    }

    /** Hands a resolved record to the engine; its `found` says whether it opened, which [records] keeps. */
    private fun feed(instance: String, txt: Map<String, String>, address: String, port: Int) {
        val e = engine ?: return
        if (!records.feeding(instance)) return
        val params = buildJsonObject {
            put("instance", instance)
            put("txt", buildJsonObject { txt.forEach { (k, v) -> put(k, v) } })
            put("addrs", buildJsonArray { add(JsonPrimitive(address)) })
            put("port", port)
        }
        scope.launch {
            val reply = runCatching { e.call("discovery_feed", params) }.getOrNull()
            val found = reply?.get("found")?.let { it !is JsonNull } == true
            withContext(Dispatchers.Main) {
                // browsing stopped (or moved to another engine) meanwhile: nothing to keep
                if (engine !== e) return@withContext
                if (records.judged(instance, found)) sendLost(e, instance)
            }
        }
    }

    companion object {
        const val SERVICE = "_cavcode._udp"
        const val DOMAIN = "local."
        const val RESOLVE_TIMEOUT = 10_000L

        /** `v`, `n` and its three continuations, with room for unknown keys. */
        private const val MAX_TXT_KEYS = 16
    }
}
