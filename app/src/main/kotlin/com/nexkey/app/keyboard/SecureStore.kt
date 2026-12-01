package com.nexkey.app.keyboard

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore ke saath AES-GCM. Format aur key alias purane code jaise hain,
 * taaki pehle se saved data padha ja sake. Fail hone par plaintext kabhi save nahi hota.
 */
object SecureStore {
    private const val ALIAS = "nexkey_local_data_v1"

    private fun key(): SecretKey? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String? = try {
        key()?.let { secret ->
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            val iv = cipher.iv
            val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(byteArrayOf(iv.size.toByte()) + iv + data, Base64.NO_WRAP)
        }
    } catch (error: Exception) {
        Log.e("NEXKEY", "Encryption failed", error)
        null
    }

    fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrBlank()) return null
        return try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLength = payload[0].toInt() and 0xFF
            if (ivLength !in 12..16 || payload.size <= 1 + ivLength) return null
            val secret = key() ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, secret,
                GCMParameterSpec(128, payload.copyOfRange(1, 1 + ivLength)))
            String(cipher.doFinal(payload.copyOfRange(1 + ivLength, payload.size)),
                Charsets.UTF_8)
        } catch (error: Exception) {
            Log.e("NEXKEY", "Decryption failed", error)
            null
        }
    }
}
