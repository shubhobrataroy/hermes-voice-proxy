package dev.hermesvoice.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText

private class NavTab(val label: String, val icon: ImageVector)

/**
 * Bottom navigation with Voice, Chat, Models and Settings tabs. The selected tab's icon sits
 * in a dark pill. The bar has no fill of its own, so the page wash shows through, and it
 * leaves room for the system navigation bar.
 */
@Composable
fun AppBottomNav(
    currentIndex: Int,
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tabs = remember {
        listOf(
            NavTab("Voice", AppIcons.mic()),
            NavTab("Chat", AppIcons.chat()),
            NavTab("Models", AppIcons.models()),
            NavTab("Settings", AppIcons.settings()),
        )
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("app-bottom-nav")
            .padding(
                start = AppSpacing.navHorizontal,
                top = AppSpacing.navTop,
                end = AppSpacing.navHorizontal,
                bottom = AppSpacing.navBottom + bottomInset,
            ),
    ) {
        tabs.forEachIndexed { index, tab ->
            NavItem(
                label = tab.label,
                icon = tab.icon,
                selected = index == currentIndex,
                onTap = { onTap(index) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pill by animateColorAsState(if (selected) AppColors.primary else AppColors.transparent)
    val glyph by animateColorAsState(if (selected) AppColors.onPrimary else AppColors.muted)
    Column(
        modifier = modifier
            .testTag("nav-${label.lowercase()}")
            .heightIn(min = AppSizes.navItemMinHeight)
            .semantics(mergeDescendants = true) {
                this.selected = selected
            }
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(AppSizes.navPillWidth, AppSizes.navPillHeight)
                .background(pill, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AppIconView(icon = icon, size = AppSizes.navIcon, color = glyph)
        }
        Spacer(Modifier.height(AppSpacing.navIconGap))
        Text(
            text = label,
            style = AppText.navLabel.copy(
                color = if (selected) AppColors.text else AppColors.muted,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
        )
    }
}
