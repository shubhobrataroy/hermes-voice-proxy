package dev.hermesvoice.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerConnectionState
import dev.hermesvoice.connection.ServerTester
import dev.hermesvoice.hermes.normalizeServerUrl
import dev.hermesvoice.hermes.parseServerUrl
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.PrimaryButton
import dev.hermesvoice.ui.components.SecondaryButton
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val fieldHeight = 48.dp
private val fieldPadding = 14.dp
private val checkIconSize = 18.dp
private const val checkIconStroke = 2.2f

/**
 * First-run screen: enter the server, test it, then start a voice session. [onConnected] is
 * called when "Start talking" is tapped, which is only possible while the last successful
 * test still describes what is typed. [onChooseModels] opens the Models tab from the
 * "Choose models" link.
 */
@Composable
fun ConnectScreen(
    connection: ConnectionController,
    onConnected: () -> Unit,
    modifier: Modifier = Modifier,
    onChooseModels: () -> Unit = {},
    connect: suspend (String, String) -> Boolean = { url, key -> connection.connect(url, key) },
) {
    val conn by connection.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    var url by rememberSaveable { mutableStateOf(connection.state.value.serverUrl ?: "") }
    var key by remember { mutableStateOf("") }

    // Key used by the last test (or loaded from storage); null = unknown.
    var testedKey by remember { mutableStateOf<String?>(null) }
    var testedWithKey by rememberSaveable { mutableStateOf(false) }

    var inputRevision by remember { mutableStateOf(0) }
    LaunchedEffect(connection) {
        val initialRevision = inputRevision
        val initialBinding = parseServerUrl(connection.state.value.serverUrl.orEmpty())
        val stored = connection.storedApiKey()
        if (stored == null || initialBinding == null || key.isNotEmpty() || inputRevision != initialRevision ||
            parseServerUrl(url) != initialBinding
        ) return@LaunchedEffect
        key = stored
        testedKey = stored
        testedWithKey = true
    }

    val checking = conn.status == ConnectionStatus.checking
    val canStart = conn.status == ConnectionStatus.connected &&
        normalizeServerUrl(url).let { it != null && it == conn.serverUrl } &&
        testedKey != null && key.trim() == testedKey

    fun test() {
        focus.clearFocus()
        val trimmed = key.trim()
        testedKey = trimmed
        testedWithKey = trimmed.isNotEmpty()
        val typedUrl = url
        // The probe outlives this screen: leaving mid-test must not strand the state at "checking".
        scope.launch { withContext(NonCancellable) { connect(typedUrl, trimmed) } }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = AppSpacing.screen, top = 28.dp, end = AppSpacing.screen, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Header()
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field(
                        label = "Server address",
                        value = url,
                        onValueChange = {
                            inputRevision++
                            if (bindingChanged(url, it)) {
                                key = ""
                                testedKey = null
                                testedWithKey = false
                            }
                            url = it
                        },
                        hint = "http://192.168.1.10:8642",
                        semanticLabel = "Server address",
                        tag = "connect-url",
                        keyboardType = KeyboardType.Uri,
                        obscure = false,
                    )
                    parseServerUrl(url)?.route?.takeIf { it.isNotEmpty() }?.let { route ->
                        Text("Profile route: $route", style = AppText.caption, modifier = Modifier.testTag("connect-profile-route"))
                    }
                    Field(
                        label = "API key",
                        optional = true,
                        value = key,
                        onValueChange = { inputRevision++; key = it },
                        hint = "Paste key",
                        semanticLabel = "API key, optional",
                        tag = "connect-key",
                        keyboardType = KeyboardType.Password,
                        obscure = true,
                        helper = "Kept in the phone's secure keystore.",
                        onDone = { focus.clearFocus() },
                    )
                    SecondaryButton(
                        label = "Test connection",
                        busy = checking,
                        onPressed = if (checking) null else ::test,
                        modifier = Modifier.testTag("connect-test"),
                    )
                }
            }
            ServerCheckCard(conn = conn, keyEntered = testedWithKey, onChooseModels = onChooseModels)
        }
        // Pinned: always reachable without scrolling.
        Box(Modifier.padding(start = AppSpacing.screen, top = 10.dp, end = AppSpacing.screen, bottom = 24.dp)) {
            PrimaryButton(
                label = "Start talking",
                trailingIcon = AppIcons.arrowRight(),
                onPressed = if (canStart) onConnected else null,
                modifier = Modifier.testTag("connect-start"),
            )
        }
    }
}

/**
 * Connect opened from Servers: add a server, or edit one ([title] says which). Testing only
 * probes the address through [tester]; it never changes the server in use. "Save server"
 * hands the form to [onSave], which returns an error to show or null when saved; [onSaved]
 * then goes back to Servers. [loadKey] supplies the stored key of the server being edited.
 */
@Composable
fun ServerEditorScreen(
    tester: ServerTester,
    title: String,
    initialName: String,
    initialUrl: String,
    loadKey: suspend () -> String?,
    onSave: suspend (name: String, url: String, apiKey: String) -> String?,
    onSaved: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val conn by tester.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    var name by rememberSaveable { mutableStateOf(initialName) }
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    var key by remember { mutableStateOf("") }
    var testedWithKey by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    var inputRevision by remember { mutableStateOf(0) }
    LaunchedEffect(tester) {
        tester.reset()
        val initialRevision = inputRevision
        val stored = loadKey()
        if (stored != null && key.isEmpty() && inputRevision == initialRevision &&
            parseServerUrl(url) == parseServerUrl(initialUrl)
        ) key = stored
    }

    val checking = conn.status == ConnectionStatus.checking
    val canSave = normalizeServerUrl(url) != null && !saving

    fun test() {
        focus.clearFocus()
        val trimmed = key.trim()
        testedWithKey = trimmed.isNotEmpty()
        val typedUrl = url
        scope.launch { withContext(NonCancellable) { tester.test(typedUrl, trimmed) } }
    }

    fun save() {
        focus.clearFocus()
        saving = true
        scope.launch {
            val problem = onSave(name, url, key)
            saving = false
            error = problem
            if (problem == null) onSaved()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = AppSpacing.screen, top = 16.dp, end = AppSpacing.screen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(
                icon = AppIcons.chevronLeft(AppIconStroke.bold),
                semanticLabel = "Back to servers",
                onPressed = onBack,
                raised = true,
                modifier = Modifier.testTag("editor-back"),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = AppSpacing.screen, top = 14.dp, end = AppSpacing.screen, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
                Text("Test it, then save it to your servers.", style = AppText.bodyMuted)
            }
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field(
                        label = "Name",
                        optional = true,
                        value = name,
                        onValueChange = { name = it },
                        hint = "Home lab",
                        semanticLabel = "Server name, optional",
                        tag = "editor-name",
                        keyboardType = KeyboardType.Text,
                        obscure = false,
                        mono = false,
                    )
                    Field(
                        label = "Server address",
                        value = url,
                        onValueChange = {
                            inputRevision++
                            if (bindingChanged(url, it)) {
                                key = ""
                                testedWithKey = false
                            }
                            url = it
                            error = null
                        },
                        hint = "http://192.168.1.10:8642",
                        semanticLabel = "Server address",
                        tag = "connect-url",
                        keyboardType = KeyboardType.Uri,
                        obscure = false,
                    )
                    parseServerUrl(url)?.route?.takeIf { it.isNotEmpty() }?.let { route ->
                        Text("Profile route: $route", style = AppText.caption, modifier = Modifier.testTag("connect-profile-route"))
                    }
                    Field(
                        label = "API key",
                        optional = true,
                        value = key,
                        onValueChange = { inputRevision++; key = it },
                        hint = "Paste key",
                        semanticLabel = "API key, optional",
                        tag = "connect-key",
                        keyboardType = KeyboardType.Password,
                        obscure = true,
                        helper = "Kept in the phone's secure keystore.",
                        onDone = { focus.clearFocus() },
                    )
                    SecondaryButton(
                        label = "Test connection",
                        busy = checking,
                        onPressed = if (checking) null else ::test,
                        modifier = Modifier.testTag("connect-test"),
                    )
                }
            }
            if (conn.status != ConnectionStatus.disconnected) {
                ServerCheckCard(conn = conn, keyEntered = testedWithKey, onChooseModels = null)
            }
            error?.let {
                Text(
                    it,
                    style = AppText.caption.copy(color = AppColors.danger),
                    modifier = Modifier.testTag("editor-error").semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        Box(Modifier.padding(start = AppSpacing.screen, top = 10.dp, end = AppSpacing.screen, bottom = 24.dp)) {
            PrimaryButton(
                label = "Save server",
                onPressed = if (canSave) ::save else null,
                modifier = Modifier.testTag("editor-save"),
            )
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    semanticLabel: String,
    tag: String,
    keyboardType: KeyboardType,
    obscure: Boolean,
    optional: Boolean = false,
    helper: String? = null,
    onDone: () -> Unit = {},
    mono: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(AppRadius.field)
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = buildAnnotatedString {
                append(label)
                if (optional) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = AppColors.muted)) {
                        append(" (optional)")
                    }
                }
            },
            style = AppText.caption.copy(fontWeight = FontWeight.SemiBold, color = AppColors.text),
        )
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = if (mono) AppText.mono(14.sp) else AppText.body,
            cursorBrush = SolidColor(AppColors.accent),
            visualTransformation = if (obscure) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = if (obscure) ImeAction.Done else ImeAction.Next,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier
                .fillMaxWidth()
                .height(fieldHeight)
                .testTag(tag)
                .semantics { contentDescription = semanticLabel }
                .onFocusChanged { focused = it.isFocused }
                .background(AppColors.background, shape)
                .border(AppSizes.borderWidth, if (focused) AppColors.accent else AppColors.line, shape),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = fieldPadding),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(hint, style = if (mono) AppText.mono(14.sp, color = AppColors.muted) else AppText.body.copy(color = AppColors.muted))
                    }
                    inner()
                }
            },
        )
        if (helper != null) {
            Spacer(Modifier.height(6.dp))
            Text(helper, style = AppText.caption)
        }
    }
}

@Composable
private fun Header() {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIconView(AppIcons.spark(1.6f, filled = true), size = 18.dp, color = AppColors.accent)
            Spacer(Modifier.width(8.dp))
            Text(
                "Hermes Voice",
                style = AppText.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = buildAnnotatedString {
                append("Connect to your ")
                withStyle(SpanStyle(color = AppColors.accent)) { append("Hermes server") }
            },
            style = AppText.h1,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Enter where Hermes runs. The app checks what it can do and sets up voice for you.",
            style = AppText.bodyMuted,
        )
    }
}

private enum class RowTone { good, neutral, bad }

@Composable
private fun ServerCheckCard(conn: ServerConnectionState, keyEntered: Boolean, onChooseModels: (() -> Unit)?) {
    val caps = conn.capabilities
    val checked = conn.status == ConnectionStatus.connected || conn.status == ConnectionStatus.failed

    val (reachTone, reachText) = when (conn.reachable) {
        true -> RowTone.good to "Yes"
        false -> RowTone.bad to "No"
        null -> RowTone.neutral to "—"
    }
    val (chatTone, chatText) = when {
        conn.authorized == false -> RowTone.bad to (if (keyEntered) "Key rejected" else "Key required")
        caps == null -> RowTone.neutral to "—"
        caps.chatStreaming -> RowTone.good to "Streaming"
        else -> RowTone.neutral to "No streaming"
    }
    val (voiceTone, voiceText) = when {
        caps == null -> RowTone.neutral to "—"
        caps.hasNativeVoice -> RowTone.good to "Available"
        else -> RowTone.neutral to "Not found"
    }

    AppCard(
        modifier = Modifier.fillMaxWidth().testTag("connect-check-card"),
        padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CheckRow("Server reachable", reachText, reachTone, "check-reachable")
            CheckRow("Agent chat", chatText, chatTone, "check-chat")
            CheckRow("Voice on the server", voiceText, voiceTone, "check-voice")
            if (checked) Outcome(conn, onChooseModels)
        }
    }
}

@Composable
private fun CheckRow(label: String, value: String, tone: RowTone, tag: String) {
    val (icon, color) = when (tone) {
        RowTone.good -> AppIcons.check(checkIconStroke) to AppColors.device
        RowTone.neutral -> AppIcons.dash(checkIconStroke) to AppColors.muted
        RowTone.bad -> AppIcons.close(checkIconStroke) to AppColors.danger
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $value" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconView(icon, size = checkIconSize, color = color)
        Spacer(Modifier.width(12.dp))
        Text(label, style = AppText.body, modifier = Modifier.weight(1f))
        Text(
            value,
            style = AppText.caption.copy(
                color = if (tone == RowTone.bad) AppColors.danger else AppColors.muted,
            ),
        )
    }
}

@Composable
private fun Outcome(conn: ServerConnectionState, onChooseModels: (() -> Unit)?) {
    val failed = conn.status == ConnectionStatus.failed
    val native = conn.capabilities?.hasNativeVoice ?: false
    val link = !failed && !native && onChooseModels != null

    val tint: Color
    val titleColor: Color
    val bodyColor: Color
    val title: String
    val caption: String
    if (failed) {
        tint = AppColors.dangerSoft
        titleColor = AppColors.onDangerSoft
        bodyColor = AppColors.text
        title = "Could not connect"
        caption = conn.error ?: "Something went wrong."
    } else if (native) {
        tint = AppColors.accentSoft
        titleColor = AppColors.onAccentSoft
        bodyColor = AppColors.text
        title = "Hermes native voice is available"
        caption = "Audio can stream straight to the server's voice model."
    } else {
        tint = AppColors.deviceSoft
        titleColor = AppColors.onDeviceSoft
        bodyColor = AppColors.onDeviceSoftBody
        title = "On-device voice will be used"
        caption = "This phone will listen and speak. Only text goes to Hermes."
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("connect-outcome")
            .background(tint, RoundedCornerShape(AppRadius.field))
            .padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = if (link) 0.dp else 12.dp),
    ) {
        Text(
            title,
            style = AppText.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = titleColor),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(Modifier.height(4.dp))
        Text(caption, style = AppText.caption.copy(color = bodyColor))
        if (link && onChooseModels != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AppSizes.minTouchTarget)
                    .testTag("connect-choose-models")
                    .semantics(mergeDescendants = true) { contentDescription = "Choose models" }
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onChooseModels,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Choose models",
                    style = AppText.caption.copy(fontWeight = FontWeight.SemiBold, color = titleColor),
                )
                Spacer(Modifier.width(4.dp))
                AppIconView(AppIcons.chevronRight(AppIconStroke.bold), size = 14.dp, color = titleColor)
            }
        }
    }
}

/** Invalid intermediate input invalidates a credential as well as a changed parsed binding. */
private fun bindingChanged(old: String, new: String): Boolean {
    val previous = parseServerUrl(old)
    val next = parseServerUrl(new)
    return previous != next || (previous == null && old != new)
}
