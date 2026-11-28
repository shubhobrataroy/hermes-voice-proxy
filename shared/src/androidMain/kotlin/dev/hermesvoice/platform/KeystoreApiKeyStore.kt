package dev.hermesvoice.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.hermesvoice.servers.ServerKeyStore
import dev.hermesvoice.settings.ApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secrets encrypted with an AES-256-GCM key that never leaves the Android Keystore (alias
 * `hermes_api_key`). IV and ciphertext live in a private preferences file, one entry per
 * name. Can be called from any thread; the work runs on the IO dispatcher.
 */
internal class KeystoreSecrets(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    suspend fun read(name: String): String? = withContext(Dispatchers.IO) {
        try {
            val stored = prefs.getString(name, null)
            if (stored.isNullOrEmpty()) return@withContext null
            val packed = Base64.decode(stored, Base64.NO_WRAP)
            if (packed.size <= IV_BYTES) return@withContext null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(create = false) ?: return@withContext null,
                GCMParameterSpec(TAG_BITS, packed, 0, IV_BYTES),
            )
            val plain = cipher.doFinal(packed, IV_BYTES, packed.size - IV_BYTES)
            String(plain, Charsets.UTF_8).ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun write(name: String, value: String?) {
        withContext(Dispatchers.IO) {
            if (value.isNullOrEmpty()) {
                prefs.edit().remove(name).commit()
                return@withContext
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey(create = true))
            val packed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(name, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()
        }
    }

    private fun secretKey(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "hermes_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val PREFS_FILE = "hermes_api_key_store"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** The key of the server in use, as saved before there was a list of servers. */
class KeystoreApiKeyStore(context: Context) : ApiKeyStore {
    private val secrets = KeystoreSecrets(context)

    override suspend fun read(): String? = secrets.read(VALUE_KEY)

    override suspend fun write(key: String?) = secrets.write(VALUE_KEY, key)

    private companion object {
        const val VALUE_KEY = "hermes_api_key"
    }
}

/** Each saved server's API key, encrypted with the same Keystore key. */
class KeystoreServerKeyStore(context: Context) : ServerKeyStore {
    private val secrets = KeystoreSecrets(context)

    override suspend fun read(serverId: String): String? = secrets.read(PREFIX + serverId)

    override suspend fun write(serverId: String, key: String?) = secrets.write(PREFIX + serverId, key)

    private companion object {
        const val PREFIX = "server_key_"
    }
}
