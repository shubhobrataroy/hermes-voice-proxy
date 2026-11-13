package dev.hermesvoice.nav

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import dev.hermesvoice.ui.components.AppBottomNav
import dev.hermesvoice.ui.theme.AppColors
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable
data object ConnectKey : NavKey

@Serializable
data object VoiceKey : NavKey

@Serializable
data object ChatKey : NavKey

@Serializable
data object ModelsKey : NavKey

@Serializable
data object SettingsKey : NavKey

/** The four tabs in bottom-bar order. */
private val tabKeys: List<NavKey> = listOf(VoiceKey, ChatKey, ModelsKey, SettingsKey)

private val navConfig = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(ConnectKey::class)
            subclass(VoiceKey::class)
            subclass(ChatKey::class)
            subclass(ModelsKey::class)
            subclass(SettingsKey::class)
        }
    }
}

/** What a screen shown by [AppNav] can ask the navigation to do. */
class AppNavigator(
    /** Opens Connect on top of the current screen; back returns to it. */
    val openConnect: () -> Unit,
    val openVoice: () -> Unit,
    val openChat: () -> Unit,
    val openModels: () -> Unit,
)

/** The navigator of the enclosing [AppNav]. Outside one, every action does nothing. */
val LocalAppNavigator = staticCompositionLocalOf { AppNavigator({}, {}, {}, {}) }

/**
 * The app's navigation. Connect has no bottom bar; Voice, Chat, Models and Settings share one
 * scaffold with [AppBottomNav].
 *
 * The back stack holds Voice at the bottom and at most one other tab above it, so system back
 * from any other tab goes to Voice and back from Voice leaves the app. A tab switch replaces
 * the tab entry; the UI state of each tab (`rememberSaveable` values such as typed text and
 * scroll positions) is kept in a [androidx.compose.runtime.saveable.SaveableStateHolder] that
 * lives above the back stack, so it survives the tab being removed from composition, as the
 * indexed stack of the Flutter app did.
 *
 * Screens come in as slots. [connect] reports a successful connect through its first callback
 * and a tap on "Choose models" through its second. [settings] gets "change server" (opens
 * Connect on top, back returns to Settings) and "open the Models tab".
 */
@Composable
fun AppNav(
    startConnected: Boolean,
    connect: @Composable (onConnected: () -> Unit, onChooseModels: () -> Unit) -> Unit,
    voice: @Composable () -> Unit,
    chat: @Composable () -> Unit,
    models: @Composable () -> Unit,
    settings: @Composable (onChangeServer: () -> Unit, onOpenModels: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val backStack = rememberNavBackStack(navConfig, if (startConnected) VoiceKey else ConnectKey)
    val tabState = rememberSaveableStateHolder()

    fun goHome(vararg above: NavKey) {
        backStack.clear()
        backStack.add(VoiceKey)
        backStack.addAll(above)
    }

    fun selectTab(target: NavKey) {
        val top = backStack.lastOrNull()
        when {
            top == target -> Unit
            target == VoiceKey -> goHome()
            top == VoiceKey -> backStack.add(target)
            top in tabKeys -> backStack[backStack.lastIndex] = target
            else -> goHome(target)
        }
    }

    @Composable
    fun Tab(key: NavKey, content: @Composable () -> Unit) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(AppColors.background)
                .imePadding(),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    ),
            ) {
                tabState.SaveableStateProvider(key.toString()) { content() }
            }
            // With the keyboard up the bar would sit behind it anyway; dropping it gives the
            // field the room.
            if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                AppBottomNav(
                    currentIndex = tabKeys.indexOf(key),
                    onTap = { selectTab(tabKeys[it]) },
                )
            }
        }
    }

    val navigator = remember(backStack) {
        AppNavigator(
            openConnect = { if (backStack.lastOrNull() != ConnectKey) backStack.add(ConnectKey) },
            openVoice = { selectTab(VoiceKey) },
            openChat = { selectTab(ChatKey) },
            openModels = { selectTab(ModelsKey) },
        )
    }

    CompositionLocalProvider(LocalAppNavigator provides navigator) {
    NavDisplay(
        backStack = backStack,
        modifier = modifier.background(AppColors.background),
        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
        transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        popTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        predictivePopTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        entryProvider = entryProvider {
            entry<ConnectKey> { connect({ goHome() }, { goHome(ModelsKey) }) }
            entry<VoiceKey> { Tab(VoiceKey, voice) }
            entry<ChatKey> { Tab(ChatKey, chat) }
            entry<ModelsKey> { Tab(ModelsKey, models) }
            entry<SettingsKey> {
                Tab(SettingsKey) {
                    settings({ backStack.add(ConnectKey) }, { selectTab(ModelsKey) })
                }
            }
        },
    )    }
}
