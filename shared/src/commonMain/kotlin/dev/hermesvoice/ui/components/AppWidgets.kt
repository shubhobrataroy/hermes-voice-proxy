package dev.hermesvoice.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import dev.hermesvoice.ui.theme.AppAlpha
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppMotion
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape

/** Heads a group of controls. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = AppText.sectionLabel,
        modifier = modifier.semantics { heading() },
    )
}

/** The soft shadow every raised surface of the design sits on. */
fun Modifier.cardShadow(shape: Shape, elevation: Dp = AppSizes.cardElevation): Modifier = shadow(
    elevation = elevation,
    shape = shape,
    clip = false,
    ambientColor = AppColors.shadow.copy(alpha = AppAlpha.shadowAmbient),
    spotColor = AppColors.shadow.copy(alpha = AppAlpha.shadowSpot),
)

/**
 * White card on a soft shadow. It has no outline unless [borderColor] is given, which marks
 * the card as the one in use.
 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(AppSpacing.cardPadding),
    radius: Dp = AppRadius.card,
    borderColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Box(
        modifier = modifier
            .cardShadow(shape)
            .background(AppColors.surface, shape)
            .then(
                if (borderColor == null) Modifier
                else Modifier.border(AppSizes.selectedBorderWidth, borderColor, shape),
            )
            .padding(padding),
    ) {
        content()
    }
}

/** Small rounded label: [color] text on a [background] fill. */
@Composable
fun Pill(
    text: String,
    color: Color,
    background: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .background(background, CircleShape)
            .padding(horizontal = AppSpacing.tagHorizontal, vertical = AppSpacing.tagVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            AppIconView(icon = icon, size = AppSizes.pillIcon, color = color)
            Spacer(Modifier.width(AppSpacing.pillIconGap))
        }
        Text(text = text, maxLines = 1, style = AppText.tag.copy(color = color))
    }
}

/**
 * Full-width dark call-to-action, fully rounded. Dimmed when [onPressed] is null. It has no
 * press highlight.
 */
@Composable
fun PrimaryButton(
    label: String,
    modifier: Modifier = Modifier,
    onPressed: (() -> Unit)? = null,
    trailingIcon: ImageVector? = null,
    height: Dp = AppSizes.primaryButtonHeight,
) {
    val enabled = onPressed != null
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .alpha(if (enabled) 1f else AppAlpha.disabled)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                if (!enabled) disabled()
            }
            .background(AppColors.primary, CircleShape)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onPressed?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, style = AppText.buttonPrimary)
            if (trailingIcon != null) {
                Spacer(Modifier.width(AppSpacing.buttonIconGap))
                AppIconView(
                    icon = trailingIcon,
                    size = AppSizes.trailingIcon,
                    color = AppColors.onPrimary,
                )
            }
        }
    }
}

/**
 * White, outlined secondary button, fully rounded. Shows a spinner instead of the label while
 * [busy]. Dimmed when [onPressed] is null and not [busy].
 */
@Composable
fun SecondaryButton(
    label: String,
    modifier: Modifier = Modifier,
    onPressed: (() -> Unit)? = null,
    busy: Boolean = false,
    height: Dp = AppSizes.outlineButtonHeight,
) {
    val enabled = onPressed != null
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .alpha(if (enabled || busy) 1f else AppAlpha.disabled)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                if (!enabled) disabled()
            }
            .background(AppColors.surface, CircleShape)
            .border(AppSizes.borderWidth, AppColors.line, CircleShape)
            .clip(CircleShape)
            .clickable(
                enabled = !busy && enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onPressed?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(AppSizes.spinner),
                color = AppColors.accent,
                strokeWidth = AppSizes.spinnerStroke,
                trackColor = AppColors.transparent,
            )
        } else {
            Text(text = label, style = AppText.buttonOutline)
        }
    }
}

/**
 * Round icon-only button. Dimming for disabled state is left to the caller.
 * The visible circle is [size]; the tap area is at least 48 dp. [raised] puts the circle on
 * the soft shadow that white buttons sit on.
 */
@Composable
fun CircleIconButton(
    icon: ImageVector,
    semanticLabel: String,
    modifier: Modifier = Modifier,
    onPressed: (() -> Unit)? = null,
    size: Dp = AppSizes.circleIconButton,
    iconColor: Color = AppColors.text,
    background: Color = AppColors.surface,
    raised: Boolean = false,
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .semantics {
                contentDescription = semanticLabel
                if (onPressed == null) disabled()
            }
            .clickable(
                enabled = onPressed != null,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onPressed?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .then(
                    if (raised) Modifier.cardShadow(CircleShape, AppSizes.buttonElevation) else Modifier,
                )
                .background(background, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AppIconView(
                icon = icon,
                size = size * AppSizes.circleIconGlyphRatio,
                color = iconColor,
            )
        }
    }
}

/**
 * Settings-style switch. On: accent pill with a white knob on the right.
 * Off: outlined pill with a muted knob on the left. The tap area is at least 48 dp high.
 */
@Composable
fun AppSwitch(
    value: Boolean,
    onChanged: ((Boolean) -> Unit)?,
    semanticLabel: String,
    modifier: Modifier = Modifier,
) {
    val enabled = onChanged != null
    val pillShape = RoundedCornerShape(AppRadius.switch)
    val knobShape = CircleShape
    val easing = AppMotion.switchEasing
    val duration = AppMotion.switchDuration.inWholeMilliseconds.toInt()

    val pillColor by animateColorAsState(
        targetValue = if (value) AppColors.accent else AppColors.surface,
        animationSpec = tween(duration, easing = easing),
    )
    val borderColor by animateColorAsState(
        targetValue = if (value) AppColors.accent else AppColors.muted,
        animationSpec = tween(duration, easing = easing),
    )
    val knobColor by animateColorAsState(
        targetValue = if (value) AppColors.onPrimary else AppColors.muted,
        animationSpec = tween(duration, easing = easing),
    )
    val knobSize by animateDpAsState(
        targetValue = if (value) AppSizes.switchKnobOn else AppSizes.switchKnobOff,
        animationSpec = tween(duration, easing = easing),
    )
    val knobBias by animateFloatAsState(
        targetValue = if (value) 1f else -1f,
        animationSpec = tween(duration, easing = AppMotion.switchKnobEasing),
    )
    val knobInset = if (value) AppSizes.switchInsetOn else AppSizes.switchInsetOff

    Box(
        modifier = modifier
            .size(AppSizes.switchTapWidth, AppSizes.switchTapHeight)
            .semantics {
                contentDescription = semanticLabel
                if (!enabled) disabled()
            }
            .toggleable(
                value = value,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onValueChange = { onChanged?.invoke(it) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(AppSizes.switchWidth, AppSizes.switchHeight)
                .clip(pillShape)
                .background(pillColor, pillShape)
                .border(AppSizes.switchBorder, borderColor, pillShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(AppSizes.switchBorder),
                contentAlignment = BiasAlignment(knobBias, 0f),
            ) {
                Box(modifier = Modifier.padding(knobInset)) {
                    Box(
                        modifier = Modifier
                            .size(knobSize)
                            .background(knobColor, knobShape),
                    )
                }
            }
        }
    }
}
