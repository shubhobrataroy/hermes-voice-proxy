package dev.hermesvoice

import androidx.compose.ui.unit.dp
import dev.hermesvoice.app.AppGraphLoader
import dev.hermesvoice.platform.DesktopPlatformServices
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() {
    val loader = AppGraphLoader(DesktopPlatformServices())
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Hermes Voice",
            state = rememberWindowState(width = 412.dp, height = 892.dp),
        ) {
            App(loader)
        }
    }
}
