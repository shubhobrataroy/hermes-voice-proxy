package dev.hermesvoice.platform

import android.content.Context
import android.net.wifi.WifiManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The per-app language through AppCompat. On Android 13+ it is the system's per-app language
 * (also shown in the system settings, see `locales_config.xml`); on 12 AppCompat stores it
 * itself (`autoStoreLocales` in the manifest). Setting it recreates the activity, so every
 * string resource is read again.
 */
internal class AndroidAppLocale : AppLocale {
    private val _current = MutableStateFlow(read())
    override val current: StateFlow<String?> = _current.asStateFlow()

    override fun set(tag: String?) {
        val locales = if (tag == null) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag)
        AppCompatDelegate.setApplicationLocales(locales)
        _current.value = tag
    }

    private fun read(): String? =
        AppCompatDelegate.getApplicationLocales().takeUnless { it.isEmpty }?.get(0)?.toLanguageTag()
}

/**
 * The Wi‑Fi network name, when Android gives it. Without location access it does not (it
 * answers `<unknown ssid>`), and this app does not ask for location, so this is often null.
 */
@Suppress("DEPRECATION")
internal fun wifiNetworkName(context: Context): String? = try {
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    wifi.connectionInfo?.ssid
        ?.removeSurrounding("\"")
        ?.takeIf { it.isNotBlank() && it != WifiManager.UNKNOWN_SSID && it != "<unknown ssid>" }
} catch (_: Exception) {
    null
}
