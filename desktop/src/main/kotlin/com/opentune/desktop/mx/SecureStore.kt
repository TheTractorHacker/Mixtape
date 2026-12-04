package com.opentune.data.ma

import android.content.Context
import android.util.Base64
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The desktop's version of the phone's SecureStore: the Music Assistant token is never written in
 * the clear. On Windows it is sealed with the Windows Data Protection API (so only this Windows
 * user can open it); elsewhere with an AES key kept in a file only the user can read.
 */
internal class SecureStore(context: Context, private val file: String = "mixtape_secure") {
    private val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
    private val keyFile = File(context.filesDir, "$file.key")
    private val windows = System.getProperty("os.name").lowercase().contains("win")

    fun put(name: String, value: String?) {
        if (value == null) { prefs.edit().remove(name).apply(); return }
        val sealed = if (windows) dpapi(true, value.toByteArray(Charsets.UTF_8)) else aes(true, value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? {
        val raw = prefs.getString(name, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            String(if (windows) dpapi(false, bytes) else aes(false, bytes), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun dpapi(seal: Boolean, data: ByteArray): ByteArray =
        if (seal) com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(data) else com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(data)

    private fun aes(seal: Boolean, data: ByteArray): ByteArray {
        val key = SecretKeySpec(key(), "AES")
        return if (seal) {
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }
            iv + cipher.doFinal(data)
        } else {
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, IV_BYTES)) }
            cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
        }
    }

    private fun key(): ByteArray {
        if (keyFile.exists()) return keyFile.readBytes()
        val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
        keyFile.parentFile?.mkdirs()
        keyFile.writeBytes(fresh)
        runCatching {
            keyFile.setReadable(false, false); keyFile.setReadable(true, true)
            keyFile.setWritable(false, false); keyFile.setWritable(true, true)
        }
        return fresh
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
