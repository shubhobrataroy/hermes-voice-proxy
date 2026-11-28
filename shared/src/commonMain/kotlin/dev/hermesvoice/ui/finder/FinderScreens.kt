package dev.hermesvoice.ui.finder

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.models.finder.Depth
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.models.finder.DeviceTier
import dev.hermesvoice.models.finder.FinderAnswers
import dev.hermesvoice.models.finder.FinderLanguage
import dev.hermesvoice.models.finder.FinderMatch
import dev.hermesvoice.models.finder.FinderResult
import dev.hermesvoice.models.finder.Priority
import dev.hermesvoice.models.finder.SpaceLimit
import dev.hermesvoice.models.finder.UseCase
import dev.hermesvoice.models.finder.languageName
import dev.hermesvoice.models.finder.mainLanguages
import dev.hermesvoice.models.finder.memorySizesGb
import dev.hermesvoice.models.finder.moreLanguages
import dev.hermesvoice.models.finder.nominalMemoryGb
import dev.hermesvoice.models.finder.tierFor
import dev.hermesvoice.models.finder.tierSentence
import dev.hermesvoice.models.finder.understands
import dev.hermesvoice.models.finder.LanguageVoices
import dev.hermesvoice.models.finder.VoiceOption
import dev.hermesvoice.models.finder.VoicePriority
import dev.hermesvoice.models.finder.voicePickKey
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.AppSwitch
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.components.PrimaryButton
import dev.hermesvoice.ui.components.SecondaryButton
import dev.hermesvoice.ui.components.SectionLabel
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.models.formatBytes
import dev.hermesvoice.ui.theme.AppBrushes
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppText

private val TILE_SHAPE = RoundedCornerShape(16.dp)
private val FACT_SHAPE = RoundedCornerShape(14.dp)

// ---------------------------------------------------------------- step 1

/**
 * Step 1, "Your phone": what the app read about the phone, which model sizes it runs, and
 * what the person cares about (speed or quality, space, offline).
 *
 * @param freeBytes free storage, or null when unknown.
 */
@Composable
fun FinderDeviceScreen(
    device: DeviceProfile,
    freeBytes: Long?,
    answers: FinderAnswers,
    onAnswers: (FinderAnswers) -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    val memory = answers.memoryOverride ?: device.memoryBytes
    val tier = tierFor(memory)

    FinderScaffold(
        stepLabel = "Step 1 of 4 · Your phone",
        filledSteps = 1,
        backLabel = "Back to models",
        onBack = onBack,
        action = "Skip" to onSkip,
        bottom = {
            PrimaryButton(
                "Next: how you'll use it",
                onPressed = onNext,
                trailingIcon = AppIcons.arrowRight(AppIconStroke.bold),
                modifier = Modifier.testTag("finder-next"),
            )
        },
    ) {
        StepTitle("Let's find the right model", "We checked this phone. Fix anything that looks off.")

        AppCard(radius = AppRadius.cardSmall, modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconDisc(AppIcons.phone(AppIconStroke.bold), AppColors.accentSoft, AppColors.onAccentSoft)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.name ?: "This phone", style = AppText.title, modifier = Modifier.testTag("finder-device-name"))
                        Text(
                            if (answers.memoryOverride != null) "Memory set by you" else "Checked just now",
                            style = finderCaption(13),
                        )
                    }
                    TextAction("Edit", { editing = true })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fact("Memory", memory?.let { "${nominalMemoryGb(it)} GB" } ?: "Unknown", Modifier.weight(1f).testTag("finder-memory"))
                    Fact("Free space", freeBytes?.let(::formatBytes) ?: "Unknown", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fact("Chip", device.chip ?: "Unknown", Modifier.weight(1f))
                    Fact("Speeds up AI", device.accelerator ?: "Unknown", Modifier.weight(1f))
                }
                SizeBar(tier)
                Text(
                    tierSentence(tier),
                    style = finderCaption(13).copy(color = AppColors.text),
                    modifier = Modifier.testTag("finder-tier"),
                )
            }
        }

        Section("What matters most?") {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in Priority.entries) {
                    PriorityTile(
                        priority = p,
                        selected = answers.priority == p,
                        onClick = { onAnswers(answers.copy(priority = p)) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Section("Space you can give it") {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (s in SpaceLimit.entries) {
                    val selected = answers.space == s
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .background(if (selected) AppColors.primary else AppColors.surface, CircleShape)
                            .then(if (selected) Modifier else Modifier.border(AppSizes.borderWidth, AppColors.line, CircleShape))
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onAnswers(answers.copy(space = s)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            s.label,
                            maxLines = 1,
                            style = finderLabel(13).copy(color = if (selected) AppColors.onPrimary else AppColors.text),
                        )
                    }
                }
            }
        }

        AppCard(
            radius = AppRadius.cardSmall,
            padding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, top = 6.dp, end = 12.dp, bottom = 6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Offline only", style = finderLabel(15))
                    Text("Keep your voice on this phone, never on the Hermes server", style = finderCaption(13))
                }
                Spacer(Modifier.width(12.dp))
                AppSwitch(
                    value = answers.offlineOnly,
                    onChanged = { onAnswers(answers.copy(offlineOnly = it)) },
                    semanticLabel = "Offline only",
                )
            }
        }
    }

    if (editing) {
        MemoryDialog(
            read = device.memoryBytes,
            current = answers.memoryOverride,
            onPick = { onAnswers(answers.copy(memoryOverride = it)) },
            onDismiss = { editing = false },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title)
        content()
    }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(AppColors.surface2, FACT_SHAPE)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = finderCaption(12))
        Text(value, maxLines = 1, style = AppText.mono(15.sp).copy(fontWeight = FontWeight.Medium))
    }
}

/** Small, medium, large: the sizes this phone reaches are coloured, with a knob at the edge. */
@Composable
private fun SizeBar(tier: DeviceTier?) {
    val reach = when (tier) {
        null -> 0
        DeviceTier.small -> 1
        DeviceTier.medium -> 2
        DeviceTier.large -> 3
    }
    val colours = listOf(AppColors.device, AppColors.accent, AppColors.gradientEnd)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp)) {
            Row(
                Modifier.fillMaxWidth().height(8.dp).align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (i in 0 until 3) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(8.dp)
                            .background(if (i < reach) colours[i] else AppColors.line, CircleShape),
                    )
                }
            }
            if (reach > 0) {
                val x = (maxWidth * reach / 3f - 16.dp).coerceAtLeast(0.dp)
                Box(
                    Modifier
                        .offset(x = x)
                        .size(16.dp)
                        .background(AppColors.surface, CircleShape)
                        .border(3.dp, AppColors.text, CircleShape),
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            val style = finderLabel(11).copy(color = AppColors.muted)
            Text("Small", style = style, modifier = Modifier.weight(1f))
            Text("Medium", style = style, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Text("Large", style = style, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun PriorityTile(priority: Priority, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val icon = when (priority) {
        Priority.fast -> AppIcons.bolt()
        Priority.balanced -> AppIcons.scale()
        Priority.best -> AppIcons.star()
    }
    Column(
        modifier = modifier
            .height(76.dp)
            .background(if (selected) AppColors.accentSoft else AppColors.surface, TILE_SHAPE)
            .border(
                if (selected) AppSizes.selectedBorderWidth else AppSizes.borderWidth,
                if (selected) AppColors.accent else AppColors.line,
                TILE_SHAPE,
            )
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppIconView(icon = icon, size = 20.dp, color = if (selected) AppColors.accent else AppColors.text)
        Spacer(Modifier.height(6.dp))
        Text(priority.label, maxLines = 1, style = finderLabel(13))
    }
}

@Composable
private fun MemoryDialog(read: Long?, current: Long?, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.surface,
        title = { Text("How much memory?", style = AppText.title) },
        text = {
            Column(Modifier.selectableGroup()) {
                val options = buildList<Pair<String, Long?>> {
                    add((read?.let { "As checked: ${nominalMemoryGb(it)} GB" } ?: "As checked: unknown") to null)
                    for (gb in memorySizesGb) add("$gb GB" to gb * 1_000_000_000L)
                }
                for ((label, value) in options) {
                    val selected = current == value
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = AppSizes.minTouchTarget)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                onPick(value)
                                onDismiss()
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(20.dp)
                                .border(2.dp, if (selected) AppColors.accent else AppColors.muted, CircleShape)
                                .padding(4.dp)
                                .background(if (selected) AppColors.accent else AppColors.transparent, CircleShape),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(label, style = AppText.body)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

// ---------------------------------------------------------------- step 2

/**
 * Step 2, "Your use": what it is for, the languages spoken, and how hard the questions are.
 *
 * @param languageNote the amber note under the languages, or null.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinderUseScreen(
    answers: FinderAnswers,
    onAnswers: (FinderAnswers) -> Unit,
    languageNote: String?,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
) {
    var showMore by remember { mutableStateOf(answers.languages.any { code -> moreLanguages.any { it.code == code } }) }

    FinderScaffold(
        stepLabel = "Step 2 of 4 · Your use",
        filledSteps = 2,
        backLabel = "Back to step 1",
        onBack = onBack,
        action = "Skip" to onSkip,
        bottom = {
            PrimaryButton(
                "Next: how it sounds",
                onPressed = onNext,
                trailingIcon = AppIcons.arrowRight(AppIconStroke.bold),
                modifier = Modifier.testTag("finder-next-voice"),
            )
        },
    ) {
        StepTitle("What will you use it for?", "Pick all that apply.")

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in UseCase.entries.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (use in row) {
                        UseTile(
                            use = use,
                            selected = use in answers.uses,
                            onToggle = { on ->
                                onAnswers(answers.copy(uses = if (on) answers.uses + use else answers.uses - use))
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Section("Languages you'll speak") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val shown = if (showMore) mainLanguages + moreLanguages else mainLanguages
                for (lang in shown) {
                    val selected = lang.code in answers.languages
                    ChoiceChip(
                        label = chipLabel(lang),
                        selected = selected,
                        modifier = Modifier
                            .toggleable(
                                value = selected,
                                role = Role.Checkbox,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { on ->
                                val next = if (on) answers.languages + lang.code else answers.languages - lang.code
                                // One language at least: the last one can't be switched off.
                                if (next.isNotEmpty()) onAnswers(answers.copy(languages = next))
                            }
                            .testTag("lang-${lang.code}"),
                    )
                }
                ChoiceChip(
                    label = if (showMore) "Fewer" else "More",
                    selected = false,
                    leading = if (showMore) AppIcons.dash(2.4f) else AppIcons.plus(2.4f),
                    modifier = Modifier.clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showMore = !showMore },
                )
            }
            if (languageNote != null) WarningNote(languageNote, Modifier.testTag("finder-language-note"))
        }

        Section("How hard are your questions, usually?") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .cardShadow(RoundedCornerShape(AppRadius.cardSmall))
                    .background(AppColors.surface, RoundedCornerShape(AppRadius.cardSmall))
                    .padding(6.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (d in Depth.entries) {
                    val selected = answers.depth == d
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(60.dp)
                            .background(if (selected) AppColors.accent else AppColors.transparent, FACT_SHAPE)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onAnswers(answers.copy(depth = d)) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        val on = if (selected) AppColors.onPrimary else null
                        Text(d.label, style = finderLabel(14).copy(color = on ?: AppColors.text))
                        Text(d.caption, style = finderCaption(11).copy(color = on ?: AppColors.muted))
                    }
                }
            }
        }
    }
}

private fun chipLabel(lang: FinderLanguage) = if (lang.native != null) "${lang.native} ${lang.name}" else lang.name

@Composable
private fun UseTile(use: UseCase, selected: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(AppRadius.cardSmall)
    val icon = when (use) {
        UseCase.talk -> AppIcons.mic(AppIconStroke.bold)
        UseCase.chat -> AppIcons.chat(AppIconStroke.bold)
        UseCase.commands -> AppIcons.terminal(AppIconStroke.bold)
        UseCase.translate -> AppIcons.translate(AppIconStroke.bold)
    }
    Box(
        modifier = modifier
            .height(104.dp)
            .then(if (selected) Modifier.cardShadow(shape) else Modifier)
            .background(AppColors.surface, shape)
            .border(
                if (selected) AppSizes.selectedBorderWidth else AppSizes.borderWidth,
                if (selected) AppColors.accent else AppColors.line,
                shape,
            )
            .toggleable(
                value = selected,
                role = Role.Checkbox,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onValueChange = onToggle,
            )
            .padding(14.dp)
            .testTag("use-${use.name}"),
    ) {
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth()) {
            IconDisc(
                icon,
                if (selected) AppColors.accentSoft else AppColors.surface2,
                if (selected) AppColors.onAccentSoft else AppColors.text,
                size = 36,
            )
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            Text(use.label, style = finderLabel(15))
            Text(use.caption, style = finderCaption(12))
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(22.dp)
                .then(
                    if (selected) Modifier.background(AppColors.accent, CircleShape)
                    else Modifier.border(1.5.dp, AppColors.idleBar, CircleShape),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) AppIconView(AppIcons.check(3f), size = 12.dp, color = AppColors.onPrimary)
        }
    }
}

// ---------------------------------------------------------------- step 3

/**
 * Step 3, "How it sounds": what matters most in a voice, then the voice for each language
 * spoken, best first, with the others to pick from; and whether a server's own voice should
 * win when it has one.
 *
 * @param choices the voices per language, from [voiceChoices].
 * @param preferServer the current state of "Prefer the server's voice".
 */
@Composable
fun FinderVoiceScreen(
    answers: FinderAnswers,
    onAnswers: (FinderAnswers) -> Unit,
    choices: List<LanguageVoices>,
    preferServer: Boolean,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
) {
    FinderScaffold(
        stepLabel = "Step 3 of 4 · How it sounds",
        filledSteps = 3,
        backLabel = "Back to step 2",
        onBack = onBack,
        action = "Skip" to onSkip,
        bottom = {
            PrimaryButton(
                "Show my matches",
                onPressed = onNext,
                trailingIcon = AppIcons.arrowRight(AppIconStroke.bold),
                modifier = Modifier.testTag("finder-show-matches"),
            )
        },
    ) {
        StepTitle("How should Hermes sound?", "We pick a voice for each language you speak.")

        Section("What matters most in a voice?") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .cardShadow(RoundedCornerShape(AppRadius.cardSmall))
                    .background(AppColors.surface, RoundedCornerShape(AppRadius.cardSmall))
                    .padding(6.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (v in VoicePriority.entries) {
                    val selected = answers.voicePriority == v
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(60.dp)
                            .background(if (selected) AppColors.accent else AppColors.transparent, FACT_SHAPE)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onAnswers(answers.copy(voicePriority = v, voicePicks = emptyMap())) }
                            .testTag("voice-priority-${v.name}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        val on = if (selected) AppColors.onPrimary else null
                        Text(v.label, style = finderLabel(14).copy(color = on ?: AppColors.text))
                        Text(v.caption, style = finderCaption(11).copy(color = on ?: AppColors.muted))
                    }
                }
            }
        }

        for (lang in choices) {
            LanguageVoiceCard(
                lang = lang,
                priority = answers.voicePriority,
                onPick = { option ->
                    onAnswers(answers.copy(voicePicks = answers.voicePicks + (lang.code to voicePickKey(option))))
                },
            )
        }

        val shape = RoundedCornerShape(AppRadius.cardSmall)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .cardShadow(shape)
                .background(AppColors.surface, shape)
                .toggleable(
                    value = preferServer,
                    role = Role.Switch,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { on -> onAnswers(answers.copy(preferServerVoice = on)) }
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("finder-prefer-server"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Prefer the server's voice", style = finderLabel(15))
                Text("When a server has one, use it instead", style = AppText.caption)
            }
            Spacer(Modifier.width(12.dp))
            AppSwitch(value = preferServer, onChanged = null, semanticLabel = "Prefer the server's voice")
        }
    }
}

@Composable
private fun LanguageVoiceCard(lang: LanguageVoices, priority: VoicePriority, onPick: (VoiceOption) -> Unit) {
    val onlyPhone = lang.chosen.id == null && lang.others.isEmpty()
    val neural = lang.chosen.id != null
    val shape = RoundedCornerShape(AppRadius.cardSmall)
    val native = (mainLanguages + moreLanguages).firstOrNull { it.code == lang.code }?.native
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardShadow(shape)
            .background(AppColors.surface, shape)
            .then(if (neural) Modifier.border(AppSizes.selectedBorderWidth, AppColors.accent, shape) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("finder-voice-${lang.code}"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildAnnotatedString {
                    if (native != null) {
                        append(native)
                        append(" · ")
                    }
                    append(lang.language.uppercase())
                },
                style = AppText.overline.copy(color = if (neural) AppColors.onAccentSoft else AppColors.onDeviceSoft),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (lang.bestForPriority) {
                Pill("Best for ${priority.label}", color = AppColors.onAccentSoft, background = AppColors.accentSoft)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconDisc(
                AppIcons.speaker(2.2f),
                if (neural) AppColors.deviceSoft else AppColors.surface2,
                if (neural) AppColors.device else AppColors.muted,
                size = 44,
                glyph = 18,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(lang.chosen.name, style = finderLabel(16))
                Text(lang.chosen.caption, style = AppText.caption)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    onlyPhone -> "Only option"
                    lang.chosen.installed -> "Installed"
                    else -> "To download"
                },
                style = finderLabel(12).copy(
                    color = if (lang.chosen.installed && !onlyPhone) AppColors.onDeviceSoft else AppColors.muted,
                ),
            )
        }
        if (lang.others.isNotEmpty()) {
            Column(
                modifier = Modifier.selectableGroup().semantics { contentDescription = "Other ${lang.language} voices" },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (o in lang.others) {
                    val rowShape = RoundedCornerShape(14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .border(AppSizes.borderWidth, AppColors.line, rowShape)
                            .selectable(
                                selected = false,
                                enabled = !o.overBudget,
                                role = Role.RadioButton,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onPick(o) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("finder-pick-${lang.code}-${voicePickKey(o)}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(o.name, style = finderLabel(14))
                            Text(o.caption, style = finderCaption(12))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (o.overBudget) "Over budget" else "Pick",
                            style = finderLabel(12).copy(
                                color = if (o.overBudget) AppColors.onWarningSoft else AppColors.onAccentSoft,
                            ),
                        )
                    }
                }
            }
        }
        if (onlyPhone) {
            Text(
                "No on-device voice here reads ${lang.language} naturally yet. A server voice " +
                    "would, if your server offered one.",
                style = AppText.caption.copy(fontSize = 12.sp, color = AppColors.subtle),
            )
        }
    }
}

// ---------------------------------------------------------------- step 4

/**
 * Step 3, "Your matches": the best match and why, how each language will be spoken back, and
 * the other models with what keeps them out.
 *
 * @param chooseLabel the main button's words, such as "Download 2.6 GB and use".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinderResultsScreen(
    result: FinderResult,
    offlineOnly: Boolean,
    chooseLabel: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onCompare: (String) -> Unit,
    onChoose: () -> Unit,
    onChangeVoices: (() -> Unit)? = null,
) {
    FinderScaffold(
        stepLabel = "Step 4 of 4 · Your matches",
        filledSteps = 4,
        backLabel = "Back to step 3",
        onBack = onBack,
        action = "Edit" to onEdit,
        bottom = {
            PrimaryButton(
                chooseLabel,
                onPressed = onChoose,
                trailingIcon = if (result.best?.installed == false) AppIcons.download(AppIconStroke.bold) else null,
                modifier = Modifier.testTag("finder-choose"),
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StepTitle(if (result.best != null) "Your best match" else "Nothing to download fits")
            FlowRow(
                modifier = Modifier.semantics { contentDescription = "Based on " + result.basedOn.joinToString(", ") },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (chip in result.basedOn) Pill(chip, color = AppColors.text, background = AppColors.surface)
            }
        }

        BestCard(result.best, offlineOnly)

        AppCard(radius = AppRadius.cardSmall, modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("How Hermes will speak back", Modifier.weight(1f))
                    if (onChangeVoices != null) {
                        TextAction("Change", onChangeVoices, Modifier.testTag("finder-change-voices"))
                    }
                }
                for (v in result.voices) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("voice-${v.language}")) {
                        IconDisc(
                            AppIcons.speaker(2.2f),
                            if (v.neural) AppColors.deviceSoft else AppColors.surface2,
                            if (v.neural) AppColors.device else AppColors.muted,
                            size = 28,
                            glyph = 14,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(v.language) }
                                append(" · ${v.voiceName}")
                            },
                            style = AppText.body.copy(fontSize = 14.sp),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            v.state,
                            style = finderLabel(12).copy(
                                color = if (v.state == "Installed" || v.state == "Comes with it") AppColors.onDeviceSoft else AppColors.muted,
                            ),
                        )
                    }
                }
            }
        }

        if (result.others.isNotEmpty()) {
            Section("Other options") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in result.others) OtherRow(m, if (m.fits && result.best != null) ({ onCompare(m.candidate.id) }) else null)
                }
            }
        }
    }
}

@Composable
private fun BestCard(best: FinderMatch?, offlineOnly: Boolean) {
    AppCard(
        radius = AppRadius.cardSmall,
        borderColor = AppColors.accent,
        modifier = Modifier.fillMaxWidth().testTag("finder-best"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(44.dp).background(AppBrushes.accent, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIconView(
                        if (best == null) AppIcons.phone() else AppIcons.models(),
                        size = 22.dp,
                        color = AppColors.onPrimary,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Pill(
                        if (best == null) "Use what's built in" else "Best match",
                        color = AppColors.onAccentSoft,
                        background = AppColors.accentSoft,
                    )
                    Text(
                        best?.candidate?.name ?: "Phone speech recognition",
                        style = finderLabel(18),
                        modifier = Modifier.padding(top = 2.dp).semantics { heading() },
                    )
                    Text(
                        if (best == null) "Built in · no download"
                        else "${best.candidate.main.languages} · ${formatBytes(best.candidate.downloadBytes)} · " +
                            if (best.installed) "on this phone" else "runs on this phone",
                        style = finderCaption(13),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (best == null) {
                    ReasonLine("Nothing to download")
                    ReasonLine("Every downloadable model is ruled out; the reasons are below.", caveat = true)
                    if (offlineOnly) ReasonLine("Your phone's recogniser may send audio to its maker", caveat = true)
                } else {
                    for (r in best.reasons) ReasonLine(r)
                    for (c in best.caveats) ReasonLine(c, caveat = true)
                }
            }
        }
    }
}

@Composable
private fun OtherRow(match: FinderMatch, onCompare: (() -> Unit)?) {
    val shape = RoundedCornerShape(18.dp)
    val fits = match.fits
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (fits) Modifier.cardShadow(shape).background(AppColors.surface, shape)
                else Modifier.background(AppColors.surface.copy(alpha = 0.55f), shape).border(AppSizes.borderWidth, AppColors.idleBar, shape),
            )
            .then(
                if (onCompare != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onCompare,
                    )
                } else {
                    Modifier
                },
            )
            .heightIn(min = AppSizes.minTouchTarget)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("other-${match.candidate.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(match.candidate.name, style = finderLabel(15).copy(color = if (fits) AppColors.text else AppColors.muted))
            Text(
                match.misfit ?: buildString {
                    append("Also fits · ${formatBytes(match.candidate.downloadBytes)}")
                    if (match.installed) append(" · on this phone")
                },
                style = finderCaption(13),
            )
        }
        Spacer(Modifier.width(8.dp))
        if (onCompare != null) {
            Text("Compare", style = finderLabel(14).copy(color = AppColors.onAccentSoft))
            AppIconView(AppIcons.chevronRight(AppIconStroke.bold), size = 16.dp, color = AppColors.onAccentSoft)
        } else if (!fits) {
            AppIconView(AppIcons.blocked(AppIconStroke.bold), size = 18.dp, color = AppColors.muted)
        }
    }
}

// ---------------------------------------------------------------- compare

/**
 * Compare the best match with one other model, time both on this phone, and pick one.
 *
 * @param languageCode the chosen language that decides most, shown as its own row.
 * @param speeds measured times by model id.
 */
@Composable
fun FinderCompareScreen(
    best: FinderMatch,
    other: FinderMatch,
    languageCode: String,
    speeds: Map<String, String>,
    testing: Boolean,
    onRunTest: () -> Unit,
    onBack: () -> Unit,
    onUse: (FinderMatch) -> Unit,
) {
    FinderScaffold(
        stepLabel = "Your matches · Compare",
        filledSteps = null,
        backLabel = "Back to your matches",
        onBack = onBack,
        action = null,
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(
                    "Use ${shortName(other.candidate.name)}",
                    onPressed = if (other.fits) ({ onUse(other) }) else null,
                    height = AppSizes.primaryButtonHeight,
                    modifier = Modifier.weight(1f).testTag("compare-use-other"),
                )
                PrimaryButton(
                    "Use ${shortName(best.candidate.name)}",
                    onPressed = { onUse(best) },
                    modifier = Modifier.weight(1.3f).testTag("compare-use-best"),
                )
            }
        },
    ) {
        StepTitle("Side by side")

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NameCard(best, "Best match", true, Modifier.weight(1f))
            NameCard(other, if (other.fits) "Also fits" else "Not a fit", false, Modifier.weight(1f))
        }

        val shape = RoundedCornerShape(AppRadius.cardSmall)
        Column(
            Modifier
                .fillMaxWidth()
                .cardShadow(shape)
                .background(AppColors.surface, shape)
                .semantics { contentDescription = "${best.candidate.name} compared with ${other.candidate.name}" },
        ) {
            val code = languageCode
            CompareRow("Download", mono(formatBytes(best.candidate.downloadBytes)), mono(formatBytes(other.candidate.downloadBytes)))
            CompareRow(languageName(code), yesNo(understands(best.candidate.main, code)), yesNo(understands(other.candidate.main, code)))
            CompareRow("Offline", yesNo(true), yesNo(true))
            CompareRow(
                "Reply speed",
                speeds[best.candidate.id]?.let(::plain) ?: notTested(),
                speeds[other.candidate.id]?.let(::plain) ?: notTested(),
                tag = "compare-speed",
            )
            CompareRow("Battery use", notTested(), notTested(), last = true)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(AppColors.primary, shape)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconDisc(AppIcons.timer(AppIconStroke.bold), AppColors.onPrimary.copy(alpha = 0.12f), AppColors.onPrimary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Test on this phone", style = finderLabel(15).copy(color = AppColors.onPrimary))
                Text(
                    "Times a short recording on each downloaded model",
                    style = finderCaption(12).copy(color = AppColors.idleBar),
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .background(AppColors.surface, CircleShape)
                    .clickable(
                        enabled = !testing,
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onRunTest,
                    )
                    .padding(horizontal = 16.dp)
                    .testTag("compare-run"),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (testing) "Testing…" else "Run", style = finderLabel(14))
            }
        }

        Row(verticalAlignment = Alignment.Top) {
            AppIconView(AppIcons.lightbulb(AppIconStroke.bold), size = 16.dp, color = AppColors.onAccentSoft, modifier = Modifier.padding(top = 1.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Room for both? Keep both, and switch between them any time on the Models tab.",
                style = finderCaption(13).copy(color = AppColors.text),
            )
        }
    }
}

/** "Gemma 4 E2B" → "Gemma 4", "LFM3 Omni 2B" → "LFM3": short enough for a half-width button. */
internal fun shortName(name: String): String {
    val words = name.split(' ')
    return if (words.size > 1 && words[1].length <= 2) "${words[0]} ${words[1]}" else words[0]
}

@Composable
private fun NameCard(match: FinderMatch, tag: String, best: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .cardShadow(shape)
            .background(AppColors.surface, shape)
            .border(AppSizes.selectedBorderWidth, if (best) AppColors.accent else AppColors.transparent, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Pill(
            tag,
            color = if (best) AppColors.onAccentSoft else AppColors.text,
            background = if (best) AppColors.accentSoft else AppColors.surface2,
        )
        Text(match.candidate.name, style = finderLabel(16))
    }
}

private sealed interface Cell
private data class MonoCell(val text: String) : Cell
private data class PlainCell(val text: String, val italic: Boolean = false) : Cell
private data class YesNoCell(val yes: Boolean) : Cell

private fun mono(text: String): Cell = MonoCell(text)
private fun plain(text: String): Cell = PlainCell(text)
private fun notTested(): Cell = PlainCell("Not tested", italic = true)
private fun yesNo(yes: Boolean): Cell = YesNoCell(yes)

@Composable
private fun CompareRow(label: String, a: Cell, b: Cell, last: Boolean = false, tag: String? = null) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
                .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = finderLabel(12).copy(color = AppColors.muted), modifier = Modifier.padding(start = 14.dp).width(96.dp))
            Box(Modifier.weight(1f).padding(horizontal = 8.dp)) { CellText(a) }
            Box(Modifier.weight(1f).padding(start = 8.dp, end = 14.dp)) { CellText(b) }
        }
        if (!last) Box(Modifier.fillMaxWidth().height(AppSizes.borderWidth).background(AppColors.surface2))
    }
}

@Composable
private fun CellText(cell: Cell) {
    when (cell) {
        is MonoCell -> Text(cell.text, style = AppText.mono(13.sp))
        is PlainCell -> Text(
            cell.text,
            style = AppText.body.copy(
                fontSize = 14.sp,
                color = if (cell.italic) AppColors.muted else AppColors.text,
                fontStyle = if (cell.italic) FontStyle.Italic else FontStyle.Normal,
            ),
        )
        is YesNoCell -> Row(verticalAlignment = Alignment.CenterVertically) {
            AppIconView(
                if (cell.yes) AppIcons.check(2.8f) else AppIcons.close(2.4f),
                size = 14.dp,
                color = if (cell.yes) AppColors.device else AppColors.danger,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (cell.yes) "Yes" else "No",
                style = finderLabel(14).copy(color = if (cell.yes) AppColors.onDeviceSoft else AppColors.onDangerSoft),
            )
        }
    }
}
