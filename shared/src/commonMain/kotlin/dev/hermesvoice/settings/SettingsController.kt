package dev.hermesvoice.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Holds [AppSettings] in memory and persists every change. */
class SettingsController(
    initial: AppSettings,
    private val store: SettingsStore,
) {
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    /** Applies [change] to the current settings and saves the result. */
    suspend fun update(change: (AppSettings) -> AppSettings) {
        val next = change(_state.value)
        _state.value = next
        store.save(next)
    }
}
