package dev.hermesvoice

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable
data object First : NavKey

@Serializable
data object Second : NavKey

private val navConfig = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(First::class)
            subclass(Second::class)
        }
    }
}

/** Skeleton only: proves Compose and Navigation 3 build on every target. */
@Composable
fun App() {
    MaterialTheme {
        val backStack = rememberNavBackStack(navConfig, First)
        NavDisplay(
            backStack = backStack,
            onBack = { backStack.removeLastOrNull() },
            entryProvider = entryProvider {
                entry<First> {
                    Column {
                        Text("First")
                        Button(onClick = { backStack.add(Second) }) { Text("Next") }
                    }
                }
                entry<Second> { Text("Second") }
            },
        )
    }
}
