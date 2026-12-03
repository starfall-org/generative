package org.starfall.generative.shared.ui.layout

import org.starfall.generative.shared.ui.inputs.hapticClick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.starfall.generative.shared.ui.icons.Icons
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.shared.ui.lists.FadingLazyColumn

data class ExtendableSelectionItem<T>(
    val key: String,
    val value: T,
    val title: String,
    val icon: ImageVector,
    val subtitle: String? = null,
    val label: String? = null,
    val testTag: String = ""
)

/** Inline single selection. The host owns selection and expansion; the component owns scrolling and dismissal. */
@Composable
fun <T> ExtendableSelection(
    title: String,
    placeholder: String,
    icon: ImageVector,
    items: List<ExtendableSelectionItem<T>>,
    selectedKey: String?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (T) -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    headerTag: String = "",
    listMaxHeight: Dp = 256.dp,
    emptyMessage: String? = null,
    headerActions: @Composable RowScope.() -> Unit = {},
    status: @Composable () -> Unit = {}
) {
    val selectedIndex = items.indexOfFirst { it.key == selectedKey }
    val selected = items.getOrNull(selectedIndex)
    ExtendableContainer(
        title = title,
        subtitle = selected?.title ?: placeholder,
        icon = selected?.icon ?: icon,
        expanded = expanded,
        onToggle = { onExpandedChange(!expanded) },
        shape = shape,
        modifier = modifier,
        headerTag = headerTag,
        maxContentHeight = listMaxHeight,
        headerActions = headerActions,
        status = status
    ) {
        if (items.isEmpty()) {
            emptyMessage?.let {
                Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex.coerceAtLeast(0))
            LaunchedEffect(expanded, selectedKey, selectedIndex) {
                if (expanded) listState.scrollToItem(selectedIndex.coerceAtLeast(0))
            }
            FadingLazyColumn(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(items, key = { it.key }) { item ->
                    val active = item.key == selectedKey
                    val itemShape = RoundedCornerShape(12.dp)
                    Surface(
                        modifier = Modifier.fillMaxWidth().clip(itemShape)
                            .then(if (item.testTag.isEmpty()) Modifier else Modifier.testTag(item.testTag))
                            .selectable(selected = active, role = Role.RadioButton, onClick = hapticClick {
                                onExpandedChange(false)
                                onSelect(item.value)
                            }),
                        shape = itemShape,
                        color = if (active) MaterialTheme.colorScheme.secondaryContainer else prominentContainerColor(),
                        border = prominentContainerBorder()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SharedIcon(item.icon, null, Modifier.size(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                item.subtitle?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            item.label?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                            if (active) SharedIcon(Icons.Outlined.Check, null, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
