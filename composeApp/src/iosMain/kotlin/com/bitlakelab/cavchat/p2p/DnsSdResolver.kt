package com.bitlakelab.cavchat.p2p

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.darwin.DNSServiceGetAddrInfo
import platform.darwin.DNSServiceRef
import platform.darwin.DNSServiceRefDeallocate
import platform.darwin.DNSServiceRefVar
import platform.darwin.DNSServiceResolve
import platform.darwin.DNSServiceSetDispatchQueue
import platform.darwin.dispatch_get_main_queue
import platform.darwin.kDNSServiceErr_NoError
import platform.darwin.kDNSServiceProtocol_IPv4
import platform.posix.AF_INET
import platform.posix.sockaddr
import platform.posix.sockaddr_in

/**
 * Resolves a DNS-SD instance to an IPv4 address and port with the system's DNS-SD API
 * (`DNSServiceResolve`, then `DNSServiceGetAddrInfo` on the interface it answered on). Callbacks
 * run on the main queue; so must [resolve] and the cancel it returns.
 */
@OptIn(ExperimentalForeignApi::class)
internal object DnsSdResolver {
    /** Starts resolving [instance] of [type]; [onResolved] gets one answer at most. Returns a cancel. */
    fun resolve(instance: String, type: String, domain: String, onResolved: (address: String, port: Int) -> Unit): () -> Unit {
        val pending = PendingResolve(onResolved)
        val error = memScoped {
            val ref = alloc<DNSServiceRefVar>()
            val e = DNSServiceResolve(ref.ptr, 0u, 0u, instance, type, domain, onResolve, pending.context)
            if (e == kDNSServiceErr_NoError) pending.resolving = ref.value
            e
        }
        if (error != kDNSServiceErr_NoError) {
            pending.cancel()
            return {}
        }
        DNSServiceSetDispatchQueue(pending.resolving, dispatch_get_main_queue())
        return pending::cancel
    }
}

/** One resolution in flight: its DNS-SD references, the port once known, and the callback context. */
@OptIn(ExperimentalForeignApi::class)
internal class PendingResolve(val onResolved: (String, Int) -> Unit) {
    var resolving: DNSServiceRef? = null
    var addressing: DNSServiceRef? = null
    var port = 0
    var done = false
    private val self = StableRef.create(this)
    val context: COpaquePointer get() = self.asCPointer()

    /** No callback comes once a reference is deallocated: the context is disposed after both. */
    fun cancel() {
        if (done) return
        done = true
        resolving?.let(::DNSServiceRefDeallocate)
        addressing?.let(::DNSServiceRefDeallocate)
        resolving = null
        addressing = null
        self.dispose()
    }
}

@OptIn(ExperimentalForeignApi::class)
private val onResolve = staticCFunction {
        _: DNSServiceRef?, _: UInt, interfaceIndex: UInt, error: Int, _: CPointer<ByteVar>?, host: CPointer<ByteVar>?,
        port: UShort, _: UShort, _: CPointer<UByteVar>?, context: COpaquePointer? ->
    val pending = context?.asStableRef<PendingResolve>()?.get() ?: return@staticCFunction
    if (pending.done) return@staticCFunction
    val target = host?.toKString()
    if (error != kDNSServiceErr_NoError || target == null) return@staticCFunction pending.cancel()
    // the port comes in network byte order
    pending.port = ((port.toInt() and 0xff) shl 8) or ((port.toInt() shr 8) and 0xff)
    if (pending.addressing != null) return@staticCFunction
    val e = memScoped {
        val ref = alloc<DNSServiceRefVar>()
        val e = DNSServiceGetAddrInfo(ref.ptr, 0u, interfaceIndex, kDNSServiceProtocol_IPv4, target, onAddress, context)
        if (e == kDNSServiceErr_NoError) pending.addressing = ref.value
        e
    }
    if (e != kDNSServiceErr_NoError) return@staticCFunction pending.cancel()
    DNSServiceSetDispatchQueue(pending.addressing, dispatch_get_main_queue())
}

@OptIn(ExperimentalForeignApi::class)
private val onAddress = staticCFunction {
        _: DNSServiceRef?, _: UInt, _: UInt, error: Int, _: CPointer<ByteVar>?, address: CPointer<sockaddr>?, _: UInt, context: COpaquePointer? ->
    val pending = context?.asStableRef<PendingResolve>()?.get() ?: return@staticCFunction
    if (pending.done || error != kDNSServiceErr_NoError || address == null) return@staticCFunction
    if (address.pointed.sa_family.toInt() != AF_INET) return@staticCFunction
    // sin_addr holds the four bytes in network order
    val bytes = address.reinterpret<sockaddr_in>().pointed.sin_addr.ptr.reinterpret<UByteVar>()
    val text = (0 until 4).joinToString(".") { i -> bytes[i].toString() }
    val port = pending.port
    val onResolved = pending.onResolved
    pending.cancel()
    onResolved(text, port)
}
