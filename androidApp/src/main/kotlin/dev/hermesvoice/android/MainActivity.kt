package dev.hermesvoice.android

import android.app.Application
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.hermesvoice.App
import dev.hermesvoice.app.AppGraphLoader
import dev.hermesvoice.platform.AndroidPlatformServices

/** Holds what must exist once per process: the native engines and the app graph. */
class HermesVoiceApplication : Application() {
    val platform by lazy { AndroidPlatformServices(this) }
    val loader by lazy { AppGraphLoader(platform) }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as HermesVoiceApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app is always light: dark system-bar icons over its own page wash, and no scrim
        // behind either bar.
        val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        // Registers the permission launcher, which must happen before the activity starts.
        app.platform.attach(this)
        setContent { App(app.loader) }
    }

    override fun onDestroy() {
        app.platform.detach(this)
        super.onDestroy()
    }
}
