package com.example.online

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Simple key/value backing store interface so [ApiKeyVault] can be tested cleanly on the JVM.
 */
interface VaultBackingStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/**
 * Cipher abstraction backed on Android by Keystore AES-256-GCM.
 */
interface VaultCipher {
    fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> // (iv, ciphertext)
    fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray
    fun deleteKey()
}

interface Base64Codec {
    fun encode(bytes: ByteArray): String
    fun decode(encoded: String): ByteArray
}

object AndroidBase64Codec : Base64Codec {
    override fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    override fun decode(encoded: String): ByteArray = Base64.decode(encoded, Base64.NO_WRAP)
}

class SharedPrefsVaultStore(context: Context) : VaultBackingStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    companion object {
        const val PREFS_NAME = "palm_secure_api_vault"
    }
}

/**
 * Android Keystore AES-256-GCM cipher provider.
 * The symmetric key never leaves the Keystore hardware/secure environment.
 */
class AndroidKeystoreCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : VaultCipher {

    override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return iv to ciphertext
    }

    override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        val key = getExistingSecretKey()
            ?: throw IllegalStateException("Encryption key not found in Android Keystore.")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    override fun deleteKey() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }
    }

    private fun getExistingSecretKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return (ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "palm_online_api_key_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}

/**
 * Encrypted storage vault for user-entered online API keys.
 * API keys are NEVER stored in plaintext, Room preferences, logs, exports, or memory.
 */
class ApiKeyVault(
    private val store: VaultBackingStore,
    private val cipher: VaultCipher,
    private val base64: Base64Codec = AndroidBase64Codec,
) {
    fun saveApiKey(rawKey: String, keySlot: String = DEFAULT_SLOT): Boolean {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            deleteApiKey(keySlot)
            return false
        }
        val plainBytes = trimmed.toByteArray(Charsets.UTF_8)
        return try {
            val (iv, ciphertext) = cipher.encrypt(plainBytes)
            store.putString(slotIvKey(keySlot), base64.encode(iv))
            store.putString(slotCtKey(keySlot), base64.encode(ciphertext))
            true
        } finally {
            plainBytes.fill(0)
        }
    }

    fun hasApiKey(keySlot: String = DEFAULT_SLOT): Boolean =
        !store.getString(slotIvKey(keySlot)).isNullOrBlank() && !store.getString(slotCtKey(keySlot)).isNullOrBlank()

    fun loadApiKey(keySlot: String = DEFAULT_SLOT): String? {
        val ivB64 = store.getString(slotIvKey(keySlot)) ?: return null
        val ctB64 = store.getString(slotCtKey(keySlot)) ?: return null
        if (ivB64.isBlank() || ctB64.isBlank()) return null
        return runCatching {
            val iv = base64.decode(ivB64)
            val ct = base64.decode(ctB64)
            val plain = cipher.decrypt(iv, ct)
            try {
                String(plain, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
            } finally {
                plain.fill(0)
            }
        }.getOrNull()
    }

    fun deleteApiKey(keySlot: String = DEFAULT_SLOT) {
        store.remove(slotIvKey(keySlot))
        store.remove(slotCtKey(keySlot))
        if (keySlot == DEFAULT_SLOT) {
            cipher.deleteKey()
        }
    }

    fun getMaskedKey(keySlot: String = DEFAULT_SLOT): String? {
        val key = loadApiKey(keySlot) ?: return null
        return if (key.length > 8) {
            "${key.take(3)}...${key.takeLast(4)}"
        } else {
            "••••••••"
        }
    }

    companion object {
        const val DEFAULT_SLOT = "default"
        const val IMAGE_SLOT = "image_generation"
        const val TTS_SLOT = "online_tts"
        private const val KEY_IV = "api_key_iv"
        private const val KEY_CIPHERTEXT = "api_key_ct"

        fun slotIvKey(slot: String): String =
            if (slot == DEFAULT_SLOT) KEY_IV else "${KEY_IV}_$slot"

        fun slotCtKey(slot: String): String =
            if (slot == DEFAULT_SLOT) KEY_CIPHERTEXT else "${KEY_CIPHERTEXT}_$slot"

        fun createDefault(context: Context): ApiKeyVault = ApiKeyVault(
            store = SharedPrefsVaultStore(context.applicationContext),
            cipher = AndroidKeystoreCipher(),
            base64 = AndroidBase64Codec,
        )
    }
}
