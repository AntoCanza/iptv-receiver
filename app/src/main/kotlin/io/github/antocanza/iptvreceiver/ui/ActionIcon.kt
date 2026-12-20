package io.github.antocanza.iptvreceiver.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** One touch target, translated name and long-press help for every utility action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionIcon(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier,
    selected: Boolean? = null, stateLabel: String? = null, onVideo: Boolean = false,
    caption: String? = null, onClick: () -> Unit) {
    TooltipBox(positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState()) {
        val target = modifier.tvFocus().semantics {
            selected?.let { this.selected = it }
            stateLabel?.let { stateDescription = it }
        }
        val tint = if (selected == true) MaterialTheme.colorScheme.primary else LocalContentColor.current
        if (onVideo) {
            Row(target.clip(MaterialTheme.shapes.medium)
                .background(if (selected == true) tint.copy(alpha = 0.14f) else Color.Transparent)
                .clickable(role = Role.Button, onClick = onClick)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(22.dp), tint = tint)
                if (caption != null) Text(caption, Modifier.clearAndSetSemantics { }, color = tint,
                    style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        } else IconButton(onClick = onClick, modifier = target.size(48.dp)) {
            Icon(painterResource(icon), contentDescription = label, tint = tint)
        }
    }
}
