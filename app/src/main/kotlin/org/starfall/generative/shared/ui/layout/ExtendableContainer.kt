package org.starfall.generative.shared.ui.layout

import org.starfall.generative.shared.ui.inputs.hapticClick
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.R

/** Owns vertical expansion, optional fading, and the bounded body viewport. */
@Composable
fun ExtendableContainer(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    maxContentHeight: Dp = Dp.Unspecified,
    fade: Boolean = true,
    animateCollapse: Boolean = true,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Column(modifier.fillMaxWidth()) {
        header()
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(expandFrom = Alignment.Top) + (if (fade) fadeIn() else EnterTransition.None),
            exit = if (!animateCollapse) ExitTransition.None else
                shrinkVertically(shrinkTowards = Alignment.Top) + (if (fade) fadeOut() else ExitTransition.None)
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxContentHeight)) { content() }
        }
    }
}

/** Standard expandable card; custom header actions do not toggle the body. */
@Composable
fun ExtendableContainer(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    headerTag: String = "",
    maxContentHeight: Dp = Dp.Unspecified,
    headerActions: @Composable RowScope.() -> Unit = {},
    status: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    val toggleLabel = stringResource(if (expanded) R.string.collapse else R.string.expand)
    Surface(
        shape = shape,
        color = prominentContainerColor(),
        border = prominentContainerBorder(),
        modifier = modifier.fillMaxWidth()
    ) {
        ExtendableContainer(
            expanded = expanded,
            maxContentHeight = maxContentHeight,
            header = {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).clip(shape)
                            .then(if (headerTag.isEmpty()) Modifier else Modifier.testTag(headerTag))
                            .clickable(role = Role.Button, onClickLabel = toggleLabel, onClick = hapticClick(onToggle))
                            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                SharedIcon(icon, null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(22.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            status()
                        }
                    }
                    headerActions()
                    IconButton(onClick = hapticClick(onToggle), modifier = Modifier.size(36.dp)) {
                        SharedIcon(if (expanded) FluentUi.Regular.ChevronUp else FluentUi.Regular.ChevronDown,
                            toggleLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp))
                    }
                }
            }
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(horizontal = 14.dp))
            content()
        }
    }
}
