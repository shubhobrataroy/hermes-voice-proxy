package dev.hermesvoice.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hermesvoice.chat.a2ui.ReplyComponent
import dev.hermesvoice.chat.a2ui.ReplySurface
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppText

/** Renders only the validated, bounded component tree; no server-provided code is executed. */
@Composable
internal fun ReplySurfaceCard(surface: ReplySurface, choicesEnabled: Boolean, onChoice: (String) -> Unit) {
    val components = surface.components.associateBy { it.id }
    @Composable
    fun Render(id: String) {
        when (val component = components[id]) {
            is ReplyComponent.Card -> Column(
                Modifier.fillMaxWidth().background(AppColors.surface2, RoundedCornerShape(AppRadius.field))
                    .padding(12.dp),
            ) { Render(component.child) }
            is ReplyComponent.Column -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                component.children.forEach { Render(it) }
            }
            is ReplyComponent.Text -> Text(component.text, style = AppText.body)
            is ReplyComponent.Button -> {
                val shape = RoundedCornerShape(AppRadius.field)
                val click = if (choicesEnabled) Modifier.clickable(role = Role.Button) { onChoice(component.id) }
                    else Modifier
                Column(
                    Modifier.fillMaxWidth().alpha(if (choicesEnabled) 1f else 0.55f).then(click).testTag("a2ui-choice-${component.id}")
                        .heightIn(min = 48.dp).border(1.dp, AppColors.line, shape)
                        .background(AppColors.surface, shape).padding(horizontal = 12.dp, vertical = 10.dp),
                ) { Render(component.child) }
            }
            null -> Unit
        }
    }
    Render("root")
}
