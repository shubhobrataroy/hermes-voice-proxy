package dev.hermesvoice.platform

import android.view.WindowManager
import androidx.activity.ComponentActivity

/** Keeps the screen on while a conversation is running. [set] can be called from any thread. */
class KeepAwake(private val activity: ComponentActivity) {
    fun set(on: Boolean) {
        activity.runOnUiThread {
            val window = activity.window
            if (on) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }
}
