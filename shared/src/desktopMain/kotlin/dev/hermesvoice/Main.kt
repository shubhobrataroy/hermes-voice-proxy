package dev.hermesvoice

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Hermes Voice",
        state = rememberWindowState(width = 412.dp, height = 892.dp),
    ) {
        App()
    }
}
