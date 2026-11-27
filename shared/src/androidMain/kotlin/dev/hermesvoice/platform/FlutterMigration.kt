package dev.hermesvoice.platform

import android.content.Context
import android.content.SharedPreferences

private const val FLUTTER_PREFS_FILE = "FlutterSharedPreferences"

/** The shared_preferences plugin prefixes every key with `flutter.`; strings are stored as is. */
private val migratedKeys = listOf("app_settings_v1", "conversation_v1")

/**
 * One-time copy of the Flutter build's settings and chat history into [target], so a user
 * updating from the Flutter build keeps them. Values already in [target] are never replaced.
 * The API key is not migrated. Never throws.
 */
fun migrateFlutterPreferences(context: Context, target: SharedPreferences) {
    try {
        val source = context.getSharedPreferences(FLUTTER_PREFS_FILE, Context.MODE_PRIVATE)
        val edit = target.edit()
        var changed = false
        for (key in migratedKeys) {
            if (target.contains(key)) continue
            val value = source.all["flutter.$key"] as? String ?: continue
            edit.putString(key, value)
            changed = true
        }
        if (changed) edit.commit()
    } catch (_: Throwable) {
    }
}
