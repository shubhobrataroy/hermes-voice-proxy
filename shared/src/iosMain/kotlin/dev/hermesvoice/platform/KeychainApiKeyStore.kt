package dev.hermesvoice.platform

import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import dev.hermesvoice.settings.ApiKeyStore
import kotlinx.cinterop.ExperimentalForeignApi

/** Keeps the Hermes API key in the iOS Keychain. */
@OptIn(ExperimentalSettingsImplementation::class, ExperimentalForeignApi::class)
class KeychainApiKeyStore : ApiKeyStore {
    private val keychain = KeychainSettings(service = SERVICE)

    override suspend fun read(): String? = keychain.getStringOrNull(KEY)?.takeIf { it.isNotEmpty() }

    override suspend fun write(key: String?) {
        if (key.isNullOrEmpty()) {
            keychain.remove(KEY)
        } else {
            keychain.putString(KEY, key)
        }
    }

    private companion object {
        const val SERVICE = "dev.hermesvoice.hermes"
        const val KEY = "hermes_api_key"
    }
}
