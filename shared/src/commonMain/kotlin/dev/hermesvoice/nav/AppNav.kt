package dev.hermesvoice.nav

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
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

/** The Servers screen, full screen above the screen it was opened from. */
@Serializable
data object ServersKey : NavKey

@Serializable
data class ProfilesKey(val serverId: String) : NavKey

@Serializable
data class ProfileDetailKey(val serverId: String, val route: String) : NavKey

/** "How Hermes sounds", full screen above the screen it was opened from. */
@Serializable
data object VoicePickerKey : NavKey

/**
 * Connect opened from Servers. [serverId] edits that saved server; without it a new one is
 * added, prefilled with [url] and [name] when it was found on the network.
 */
@Serializable
data class ServerEditKey(val serverId: String? = null, val url: String? = null, val name: String? = null) : NavKey

/** The steps of "Find the right model". */
enum class FinderStep { device, use, voice, results, compare }

/**
 * One step of "Find the right model", shown full screen above the Models tab. [compareId] is
 * the model compared with the best match on the [FinderStep.compare] step.
 */
@Serializable
data class FinderKey(val step: FinderStep, val compareId: String? = null) : NavKey

/** What a "Find the right model" step can ask the navigation to do. */
class FinderNavigator(
    /** Opens [step] on top of this one; back returns here. */
    val go: (step: FinderStep, compareId: String?) -> Unit,
    /** Back one step; from the first step, back to Models. */
    val back: () -> Unit,
    /** Leaves the journey and shows the Models tab. */
    val done: () -> Unit,
    /** Goes back to [step] if it is below on the stack, else opens it. */
    val backTo: (step: FinderStep) -> Unit = {},
)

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
            subclass(FinderKey::class)
            subclass(ServersKey::class)
            subclass(ProfilesKey::class)
            subclass(ProfileDetailKey::class)
            subclass(ServerEditKey::class)
            subclass(VoicePickerKey::class)
        }
    }
}

/** What the Servers screen can ask the navigation to do. */
class ServersNavigator(
    /** Back to the screen Servers was opened from. */
    val back: () -> Unit,
    /** Opens Connect for a saved server or a new one; saving returns to Servers. */
    val edit: (ServerEditKey) -> Unit,
    val openProfiles: (String) -> Unit = {},
)

/** What a screen shown by [AppNav] can ask the navigation to do. */
class AppNavigator(
    /** Opens Connect on top of the current screen; back returns to it. */
    val openConnect: () -> Unit,
    val openVoice: () -> Unit,
    val openChat: () -> Unit,
    val openModels: () -> Unit,
    /** Starts "Find the right model" above the Models tab. */
    val openFinder: () -> Unit = {},
    /** Opens Servers on top of the current screen; back returns to it. */
    val openServers: () -> Unit = {},
    val openProfiles: (String) -> Unit = {},
    /** Opens "How Hermes sounds" on top of the current screen; back returns to it. */
    val openVoicePicker: () -> Unit = {},
    val openSettings: () -> Unit = {},
)

/** The navigator of the enclosing [AppNav]. Outside one, every action does nothing. */
val LocalAppNavigator = staticCompositionLocalOf { AppNavigator({}, {}, {}, {}) }

/**
 * The app's navigation. Connect has no bottom bar; Voice, Chat, Models and Settings share one
 * scaffold with [AppBottomNav]. Nothing here paints a background: the page wash is drawn once
 * by the app root, behind every screen.
 *
 * The back stack holds Voice at the bottom and at most one other tab above it, so system back
 * from any other tab goes to Voice and back from Voice leaves the app. A tab switch replaces
 * the tab entry; the UI state of each tab (`rememberSaveable` values such as typed text and
 * scroll positions) is kept in a [androidx.compose.runtime.saveable.SaveableStateHolder] that
 * lives above the back stack, so it survives the tab being removed from composition.
 *
 * Screens come in as slots. [connect] reports a successful connect through its first callback
 * and a tap on "Choose models" through its second. [settings] gets "change server" (opens
 * Servers on top, back returns to Settings) and "open the Models tab". [servers] and
 * [serverEditor] are full screen with no bottom bar; saving in the editor returns to Servers.
 * [voicePicker] ("How Hermes sounds") is full screen too, opened from Settings or Models; its
 * second callback opens the Settings tab for the route choice. [finder] draws one step
 * of "Find the right model"; its steps have no bottom bar and sit above the Models tab, so
 * leaving the journey lands there.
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
    finder: @Composable (key: FinderKey, navigator: FinderNavigator) -> Unit = { _, _ -> },
    servers: @Composable (navigator: ServersNavigator) -> Unit = {},
    serverEditor: @Composable (key: ServerEditKey, done: () -> Unit) -> Unit = { _, _ -> },
    canLeaveServers: () -> Boolean = { true },
    profiles: @Composable (key: ProfilesKey, back: () -> Unit, detail: (String) -> Unit) -> Unit = { _, _, _ -> },
    profileDetail: @Composable (key: ProfileDetailKey, back: () -> Unit) -> Unit = { _, _ -> },
    voicePicker: @Composable (back: () -> Unit, openSettings: () -> Unit) -> Unit = { _, _ -> },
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

    /** A screen with no bottom bar, inside the safe area. */
    @Composable
    fun FullScreen(content: @Composable () -> Unit) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            content()
        }
    }

    fun leaveFinder() {
        while (backStack.lastOrNull() is FinderKey) backStack.removeLastOrNull()
        if (backStack.lastOrNull() != ModelsKey) selectTab(ModelsKey)
    }

    val finderNavigator = remember(backStack) {
        FinderNavigator(
            go = { step, id -> backStack.add(FinderKey(step, id)) },
            back = { if (backStack.size > 1) backStack.removeLastOrNull() },
            done = { leaveFinder() },
            backTo = { step ->
                val at = backStack.indexOfLast { it is FinderKey && it.step == step }
                if (at >= 0) {
                    while (backStack.lastIndex > at) backStack.removeLastOrNull()
                } else {
                    backStack.add(FinderKey(step))
                }
            },
        )
    }

    fun openServers() {
        if (backStack.lastOrNull() != ServersKey) backStack.add(ServersKey)
    }

    fun openProfiles(serverId: String) {
        val key = ProfilesKey(serverId)
        if (backStack.lastOrNull() != key) backStack.add(key)
    }

    fun back() {
        if (backStack.size > 1) backStack.removeLastOrNull()
    }

    fun openVoicePicker() {
        if (backStack.lastOrNull() != VoicePickerKey) backStack.add(VoicePickerKey)
    }

    fun leaveVoicePicker() {
        if (backStack.lastOrNull() == VoicePickerKey && backStack.size > 1) backStack.removeLastOrNull()
    }

    val serversNavigator = remember(backStack) {
        ServersNavigator(
            back = ::back,
            edit = { key -> backStack.add(key) },
            openProfiles = ::openProfiles,
        )
    }

    val navigator = remember(backStack) {
        AppNavigator(
            openConnect = { if (backStack.lastOrNull() != ConnectKey) backStack.add(ConnectKey) },
            openVoice = { selectTab(VoiceKey) },
            openChat = { selectTab(ChatKey) },
            openModels = { selectTab(ModelsKey) },
            openFinder = {
                if (backStack.lastOrNull() != ModelsKey) selectTab(ModelsKey)
                backStack.add(FinderKey(FinderStep.device))
            },
            openServers = ::openServers,
            openProfiles = ::openProfiles,
            openVoicePicker = ::openVoicePicker,
            openSettings = { selectTab(SettingsKey) },
        )
    }

    CompositionLocalProvider(LocalAppNavigator provides navigator) {
    NavDisplay(
        backStack = backStack,
        modifier = modifier,
        onBack = {
            val top = backStack.lastOrNull()
            if ((top != ServersKey && top !is ProfilesKey && top !is ProfileDetailKey) || canLeaveServers()) back()
        },
        transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        popTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        predictivePopTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        entryProvider = entryProvider {
            entry<ConnectKey> { connect({ goHome() }, { goHome(ModelsKey) }) }
            entry<VoiceKey> { Tab(VoiceKey, voice) }
            entry<ChatKey> { Tab(ChatKey, chat) }
            entry<ModelsKey> { Tab(ModelsKey, models) }
            entry<FinderKey> { key ->
                FullScreen { finder(key, finderNavigator) }
            }
            entry<SettingsKey> {
                Tab(SettingsKey) {
                    settings({ openServers() }, { selectTab(ModelsKey) })
                }
            }
            entry<ServersKey> {
                FullScreen { servers(serversNavigator) }
            }
            entry<ProfilesKey> { key ->
                FullScreen { profiles(key, ::back) { route -> backStack.add(ProfileDetailKey(key.serverId, route)) } }
            }
            entry<ProfileDetailKey> { key ->
                FullScreen { profileDetail(key, ::back) }
            }
            entry<VoicePickerKey> {
                FullScreen {
                    voicePicker(::leaveVoicePicker) {
                        leaveVoicePicker()
                        selectTab(SettingsKey)
                    }
                }
            }
            entry<ServerEditKey> { key ->
                FullScreen {
                    serverEditor(key) {
                        // Back to Servers, below the form.
                        if (backStack.lastOrNull() is ServerEditKey) backStack.removeLastOrNull()
                    }
                }
            }
        },
    )    }
}
