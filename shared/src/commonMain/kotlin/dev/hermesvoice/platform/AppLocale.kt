package dev.hermesvoice.platform

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The app languages the language pill offers, as BCP-47 tags. */
val appLanguages: List<String> = listOf("en", "bn")

/**
 * The app's own language, separate from the system's (Android's per-app language). Null
 * follows the system.
 */
interface AppLocale {
    val current: StateFlow<String?>

    /** Switches the app to [tag] (null: the system language) and remembers the choice. */
    fun set(tag: String?)
}

/**
 * Remembers the choice in the platform preferences and hands it to [apply]. Desktop applies it
 * to the JVM default locale. iOS only remembers it for now.
 */
class StoredAppLocale(
    private val settings: Settings,
    private val apply: (String?) -> Unit = {},
) : AppLocale {
    private val _current = MutableStateFlow(settings.getStringOrNull(KEY))
    override val current: StateFlow<String?> = _current.asStateFlow()

    init {
        _current.value?.let(apply)
    }

    override fun set(tag: String?) {
        if (tag == null) settings.remove(KEY) else settings.putString(KEY, tag)
        _current.value = tag
        apply(tag)
    }

    companion object {
        const val KEY = "app_locale_v1"
    }
}
