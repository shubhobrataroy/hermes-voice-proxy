package dev.hermesvoice

import androidx.compose.ui.window.ComposeUIViewController
import dev.hermesvoice.app.AppGraphLoader
import dev.hermesvoice.platform.IosPlatformServices
import platform.UIKit.UIViewController

private val loader by lazy { AppGraphLoader(IosPlatformServices()) }

/** Entry point for the iOS app: `MainViewControllerKt.MainViewController()` from Swift. */
fun MainViewController(): UIViewController = ComposeUIViewController { App(loader) }
