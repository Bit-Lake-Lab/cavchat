package com.bitlakelab.cavchat.account

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The Android app to the account. */
class AndroidAccountPlatform(private val context: Context) : AccountPlatform {
    override val client: String = "android"

    override val firebaseApiKey: String = API_KEY

    /** What an Android-restricted API key checks: the package and its signing certificate. */
    override val firebaseHeaders: Map<String, String> by lazy {
        buildMap {
            put("X-Android-Package", context.packageName)
            signingCertSha1()?.let { put("X-Android-Cert", it) }
        }
    }

    // Only a debuggable build takes other servers from its launch options.
    override val allowsEndpointOverride: Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override val secureStore: SecureStore = KeystoreFileStore(File(context.noBackupFilesDir, "account.bin"))

    override fun secureStore(name: String): SecureStore = KeystoreFileStore(File(context.noBackupFilesDir, "$name.bin"), alias = "cavchat.$name")

    override fun device(installationId: String, appVersion: String): DeviceInfo {
        val name = runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        val model = if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"
        return DeviceInfo(
            installationId = installationId,
            platform = client,
            name = name?.takeIf { it.isNotBlank() } ?: Build.MODEL,
            model = model,
            osVersion = "Android ${Build.VERSION.RELEASE}",
            appVersion = appVersion,
        )
    }

    @Suppress("DEPRECATION")
    private fun signingCertSha1(): String? = runCatching {
        val pm = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val cert = signatures?.firstOrNull()?.toByteArray() ?: return null
        MessageDigest.getInstance("SHA-1").digest(cert).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    companion object {
        const val API_KEY = "AIzaSyD59e52fE1rlcUllOJoT3ZPt1daEXPxwTQ"
    }
}

/**
 * A file encrypted with AES-GCM under a key that lives in the Android Keystore (it never leaves
 * it). The key is made on the first write and removed with the file; out of backups.
 */
class KeystoreFileStore(private val file: File, private val alias: String = "cavchat.account") : SecureStore {
    override fun read(): String? {
        if (!file.isFile) return null
        return runCatching {
            val bytes = file.readBytes()
            val key = key(create = false) ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_SIZE))
            cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).decodeToString()
        }.getOrNull()
    }

    override fun write(value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val iv = cipher.iv
        check(iv.size == IV_SIZE)
        val out = iv + cipher.doFinal(value.encodeToByteArray())
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "could not write ${file.name}" }
        }
    }

    override fun clear() {
        file.delete()
        runCatching { keyStore().deleteEntry(alias) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
