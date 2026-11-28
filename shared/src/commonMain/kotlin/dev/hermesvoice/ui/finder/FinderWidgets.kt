package dev.hermesvoice.ui.finder

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText

/** Number of question steps in the journey; the results are the last. */
internal const val FINDER_STEPS = 4

/**
 * The frame of every "Find the right model" step: a back button, the step name with a bar of
 * [FINDER_STEPS] segments ([filledSteps] of them filled; null hides the bar), an optional text
 * [action] at the right, the scrolling [content], and the [bottom] call to action.
 */
@Composable
internal fun FinderScaffold(
    stepLabel: String,
    filledSteps: Int?,
    backLabel: String,
    onBack: () -> Unit,
    action: Pair<String, () -> Unit>?,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, end = AppSpacing.screen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(
                icon = AppIcons.chevronLeft(AppIconStroke.bold),
                semanticLabel = backLabel,
                onPressed = onBack,
                raised = true,
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stepLabel, style = AppText.sectionLabel)
                if (filledSteps != null) StepBar(filledSteps)
            }
            if (action != null) {
                Spacer(Modifier.width(8.dp))
                TextAction(action.first, action.second)
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = AppSpacing.screen, top = 18.dp, end = AppSpacing.screen, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = AppSpacing.screen, top = 8.dp, end = AppSpacing.screen, bottom = 20.dp),
            content = bottom,
        )
    }
}

@Composable
private fun StepBar(filled: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(FINDER_STEPS) { i ->
            Box(
                Modifier
                    .weight(1f)
                    .height(4.dp)
                    .background(if (i < filled) AppColors.accent else AppColors.track, CircleShape),
            )
        }
    }
}

/** An accent text button, at least 48 dp tall. */
@Composable
internal fun TextAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .heightIn(min = AppSizes.minTouchTarget)
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = finderLabel(14).copy(color = AppColors.onAccentSoft))
    }
}

/** The light headline of a step, with an optional line under it. */
@Composable
internal fun StepTitle(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = AppText.bodyMuted)
    }
}

/** Inter semibold at [size] sp in the text colour. */
@Composable
internal fun finderLabel(size: Int) =
    AppText.body.copy(fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = FontWeight.SemiBold)

/** Inter regular at [size] sp, muted. */
@Composable
internal fun finderCaption(size: Int) =
    AppText.caption.copy(fontSize = size.sp, lineHeight = (size * 1.35f).sp)

/** An icon on a round tinted disc. */
@Composable
internal fun IconDisc(icon: ImageVector, disc: Color, tint: Color, size: Int = 40, glyph: Int = 18) {
    Box(
        Modifier
            .size(size.dp)
            .background(disc, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        AppIconView(icon = icon, size = glyph.dp, color = tint)
    }
}

/** A line with a leading glyph: a green tick for a reason, an amber mark for a caveat. */
@Composable
internal fun ReasonLine(text: String, caveat: Boolean = false) {
    Row(verticalAlignment = Alignment.Top) {
        AppIconView(
            icon = if (caveat) AppIcons.info(2.2f) else AppIcons.check(2.6f),
            size = 16.dp,
            color = if (caveat) AppColors.warning else AppColors.device,
            modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            style = AppText.body.copy(
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = if (caveat) AppColors.onWarningSoft else AppColors.text,
            ),
        )
    }
}

/** An amber note box. */
@Composable
internal fun WarningNote(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(AppColors.warningSoft, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AppIconView(
            icon = AppIcons.info(AppIconStroke.bold),
            size = 16.dp,
            color = AppColors.warning,
            modifier = Modifier.padding(top = 1.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = finderCaption(13).copy(color = AppColors.onWarningSoft))
    }
}

/** A white pill chip that is either chosen (dark) or not (outlined). */
@Composable
internal fun ChoiceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
) {
    val shape = CircleShape
    Row(
        modifier = modifier
            .height(40.dp)
            .background(if (selected) AppColors.primary else AppColors.surface, shape)
            .then(if (selected) Modifier else Modifier.border(AppSizes.borderWidth, AppColors.line, shape))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (selected) AppColors.onPrimary else AppColors.text
        val icon = if (selected) AppIcons.check(3f) else leading
        if (icon != null) {
            AppIconView(icon = icon, size = 12.dp, color = if (selected) color else AppColors.onAccentSoft)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, maxLines = 1, style = finderLabel(14).copy(color = if (!selected && leading != null) AppColors.onAccentSoft else color))
    }
}
