package dev.hermesvoice.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import dev.hermesvoice.connection.normalizeServerUrl
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.OutlineAmberButton
import dev.hermesvoice.ui.components.PrimaryButton
import dev.hermesvoice.ui.components.SectionLabel
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.ui.theme.AppTypeScale
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val fieldHeight = 48.dp
private val fieldPadding = 14.dp
private val checkIconSize = 18.dp
private const val checkIconStroke = 2.2f

/**
 * First-run screen: enter the server, test it, then start a voice session. [onConnected] is
 * called when "Start voice session" is tapped, which is only possible while the last successful
 * test still describes what is typed. [onChooseModels] opens the Models tab from the
 * "Choose models" link.
 */
@Composable
fun ConnectScreen(
    connection: ConnectionController,
    onConnected: () -> Unit,
    modifier: Modifier = Modifier,
    onChooseModels: () -> Unit = {},
) {
    val conn by connection.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    var url by rememberSaveable { mutableStateOf(connection.state.value.serverUrl ?: "") }
    var key by rememberSaveable { mutableStateOf("") }

    // Key used by the last test (or loaded from storage); null = unknown.
    var testedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var testedWithKey by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(connection) {
        val stored = connection.storedApiKey()
        if (stored == null || key.isNotEmpty()) return@LaunchedEffect
        key = stored
        testedKey = stored
        testedWithKey = true
    }

    val checking = conn.status == ConnectionStatus.checking
    val canStart = conn.status == ConnectionStatus.connected &&
        normalizeServerUrl(url).let { it != null && it == conn.serverUrl } &&
        key.trim() == (testedKey ?: "")

    fun test() {
        focus.clearFocus()
        val trimmed = key.trim()
        testedKey = trimmed
        testedWithKey = trimmed.isNotEmpty()
        val typedUrl = url
        // The probe outlives this screen: leaving mid-test must not strand the state at "checking".
        scope.launch { withContext(NonCancellable) { connection.connect(url = typedUrl, apiKey = trimmed) } }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, top = 36.dp, end = 20.dp, bottom = 12.dp),
        ) {
            Header()
            Spacer(Modifier.height(22.dp))
            Field(
                label = "Server URL",
                value = url,
                onValueChange = { url = it },
                hint = "http://192.168.1.10:8642",
                semanticLabel = "Server URL",
                tag = "connect-url",
                keyboardType = KeyboardType.Uri,
                obscure = false,
            )
            Spacer(Modifier.height(14.dp))
            Field(
                label = "API key",
                optional = true,
                value = key,
                onValueChange = { key = it },
                hint = "Paste key",
                semanticLabel = "API key, optional",
                tag = "connect-key",
                keyboardType = KeyboardType.Password,
                obscure = true,
                helper = "Stored in the phone's secure keystore.",
                onDone = { focus.clearFocus() },
            )
            Spacer(Modifier.height(14.dp))
            OutlineAmberButton(
                label = "Test connection",
                busy = checking,
                onPressed = if (checking) null else ::test,
                modifier = Modifier.testTag("connect-test"),
            )
            Spacer(Modifier.height(22.dp))
            ServerCheckCard(conn = conn, keyEntered = testedWithKey, onChooseModels = onChooseModels)
        }
        // Pinned: always reachable without scrolling.
        Box(Modifier.padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 24.dp)) {
            PrimaryButton(
                label = "Start voice session",
                trailingIcon = AppIcons.arrowRight(),
                onPressed = if (canStart) onConnected else null,
                modifier = Modifier.testTag("connect-start"),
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
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(AppRadius.outlineButton)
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
            style = AppText.body.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
        )
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = AppText.mono(14.sp),
            cursorBrush = SolidColor(AppColors.amber),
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
                .background(AppColors.surface, shape)
                .border(AppSizes.borderWidth, if (focused) AppColors.amber else AppColors.line, shape),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = fieldPadding),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) Text(hint, style = AppText.mono(14.sp, color = AppColors.muted))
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
        Text("HERMES VOICE PROXY", style = AppText.eyebrow.copy(color = AppColors.amber))
        Spacer(Modifier.height(8.dp))
        Text(
            "Connect to your Hermes server",
            style = AppText.h1.copy(lineHeight = AppTypeScale.h1 * 1.15f),
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "The app checks what the server can do, then picks the voice route for you.",
            style = AppText.bodyMuted.copy(lineHeight = AppTypeScale.bodyMuted * 1.5f),
        )
    }
}

private enum class RowTone { good, neutral, bad }

@Composable
private fun ServerCheckCard(conn: ServerConnectionState, keyEntered: Boolean, onChooseModels: () -> Unit) {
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
        padding = PaddingValues(0.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 6.dp)) {
                SectionLabel("Server check")
            }
            CheckRow("Reachable", reachText, reachTone, "check-reachable")
            CheckRow("Agent chat", chatText, chatTone, "check-chat")
            CheckRow("Native voice model", voiceText, voiceTone, "check-voice")
            if (checked) {
                Outcome(conn, onChooseModels)
            } else {
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, value: String, tone: RowTone, tag: String) {
    val (icon, color) = when (tone) {
        RowTone.good -> AppIcons.check(checkIconStroke) to AppColors.amber
        RowTone.neutral -> AppIcons.dash(checkIconStroke) to AppColors.muted
        RowTone.bad -> AppIcons.close(checkIconStroke) to AppColors.danger
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $value" }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconView(icon, size = checkIconSize, color = color)
        Spacer(Modifier.width(12.dp))
        Text(label, style = AppText.body, modifier = Modifier.weight(1f))
        Text(
            value,
            style = AppText.body.copy(
                fontSize = 13.sp,
                color = if (tone == RowTone.bad) AppColors.danger else AppColors.muted,
            ),
        )
    }
}

@Composable
private fun Outcome(conn: ServerConnectionState, onChooseModels: () -> Unit) {
    val failed = conn.status == ConnectionStatus.failed
    val native = conn.capabilities?.hasNativeVoice ?: false

    val color: Color
    val title: String
    val caption: String
    if (failed) {
        color = AppColors.danger
        title = "Could not connect"
        caption = conn.error ?: "Something went wrong."
    } else if (native) {
        color = AppColors.amber
        title = "Hermes native voice is available"
        caption = "Audio can stream straight to the server's voice model."
    } else {
        color = AppColors.teal
        title = "On-device voice will be used"
        caption = "Speech recognition and speech output run on this phone."
    }

    val shape = RoundedCornerShape(AppRadius.outlineButton)
    Column(
        modifier = Modifier
            .padding(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 12.dp)
            .fillMaxWidth()
            .testTag("connect-outcome")
            .border(AppSizes.borderWidth, color, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            title,
            style = AppText.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(Modifier.height(4.dp))
        Text(caption, style = AppText.caption.copy(lineHeight = AppTypeScale.caption * 1.45f))
        if (!failed && !native) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("connect-choose-models")
                    .semantics(mergeDescendants = true) { contentDescription = "Choose models" }
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onChooseModels,
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    "Choose models",
                    style = AppText.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.amber),
                )
            }
        }
    }
}
