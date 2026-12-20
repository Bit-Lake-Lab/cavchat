package com.bitlakelab.cavchat.account

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSProcessInfo
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.UIKit.UIDevice
import platform.posix.uname
import platform.posix.utsname

/** The iOS app to the account. */
class IosAccountPlatform : AccountPlatform {
    override val client: String = "ios"

    override val firebaseApiKey: String = API_KEY

    /** What an iOS-restricted API key checks: the bundle id. */
    override val firebaseHeaders: Map<String, String> =
        NSBundle.mainBundle.bundleIdentifier?.let { mapOf("X-Ios-Bundle-Identifier" to it) } ?: emptyMap()

    // Only a debug build takes other servers, or a test token, from its launch arguments, as on
    // Android: the app built in Xcode's Debug configuration (`CavChatTestOverrides`, set from
    // Config.xcconfig) with a Kotlin framework built for debugging. Either alone is not enough.
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    override val allowsEndpointOverride: Boolean = kotlin.native.Platform.isDebugBinary &&
        NSBundle.mainBundle.objectForInfoDictionaryKey(TEST_OVERRIDES_KEY) as? String == "YES"

    override val secureStore: SecureStore = KeychainStore()

    override fun secureStore(name: String): SecureStore = KeychainStore(service = "com.bitlakelab.cavchat.$name", account = name)

    override fun device(installationId: String, appVersion: String): DeviceInfo = DeviceInfo(
        installationId = installationId,
        platform = client,
        name = UIDevice.currentDevice.name,
        model = machine(),
        osVersion = "iOS ${UIDevice.currentDevice.systemVersion}",
        appVersion = appVersion,
    )

    /** The hardware model (`iPhone17,1`); the simulated one on the simulator. */
    @OptIn(ExperimentalForeignApi::class)
    private fun machine(): String? =
        (NSProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] as? String)
            ?: memScoped {
                val u = alloc<utsname>()
                if (uname(u.ptr) == 0) u.machine.toKString() else null
            }

    companion object {
        /** Info.plist: `YES` only in the Debug configuration (iosApp/Configuration/Config.xcconfig). */
        const val TEST_OVERRIDES_KEY = "CavChatTestOverrides"

        const val API_KEY = "AIzaSyBY_liZPeD8iBS8i47CJbrEj1zdcdN-WUg"
    }
}

/** One generic-password item in the Keychain, readable after the first unlock, this device only. */
@OptIn(ExperimentalForeignApi::class)
class KeychainStore(
    private val service: String = "com.bitlakelab.cavchat.account",
    private val account: String = "session",
) : SecureStore {
    override fun read(): String? = memScoped {
        val query = query(kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        if (status != errSecSuccess) return null
        val data = CFBridgingRelease(result.value) as? NSData ?: return null
        val bytes = data.bytes?.readBytes(data.length.toInt()) ?: return null
        bytes.decodeToString()
    }

    override fun write(value: String) {
        clear()
        val bytes = value.encodeToByteArray()
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.convert()) }
        val dataRef = CFBridgingRetain(data)
        val query = query(kSecValueData to dataRef, kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        val status = SecItemAdd(query, null)
        CFRelease(query)
        CFRelease(dataRef)
        check(status == errSecSuccess) { "Keychain refused the account (OSStatus $status)" }
    }

    override fun clear() {
        val query = query()
        SecItemDelete(query)
        CFRelease(query)
    }

    /** The item's class, service and account, plus [extra]; the caller releases it. */
    private fun query(vararg extra: Pair<CFStringRef?, CPointer<*>?>): CFMutableDictionaryRef? {
        val d = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(d, kSecClass, kSecClassGenericPassword)
        val serviceRef = CFBridgingRetain(service)
        val accountRef = CFBridgingRetain(account)
        CFDictionaryAddValue(d, kSecAttrService, serviceRef)
        CFDictionaryAddValue(d, kSecAttrAccount, accountRef)
        CFRelease(serviceRef)
        CFRelease(accountRef)
        extra.forEach { (k, v) -> CFDictionaryAddValue(d, k, v) }
        return d
    }
}
