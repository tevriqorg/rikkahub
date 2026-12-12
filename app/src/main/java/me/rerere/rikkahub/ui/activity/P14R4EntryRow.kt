package me.rerere.rikkahub.ui.activity

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.remote.p14.P14R4LocalEntry

/** Gestures invoke the same durable actions as the detail menu; rows are never dismissed. */
@Composable
internal fun P14R4EntryRow(
    row: P14R4LocalEntry, bodyPreview: Boolean, enabled: Boolean, selecting: Boolean,
    selected: Boolean, onOpen: () -> Unit, onSelect: () -> Unit,
    onPin: () -> Unit, onComplete: (Boolean) -> Unit,
    onTags: () -> Unit, onArchive: () -> Unit, onTrash: () -> Unit,
) {
    var menu by remember(row.server.id) { mutableStateOf(false) }
    val swipe = rememberSwipeToDismissBoxState()
    val canSwipe = enabled && !selecting && !menu
    LaunchedEffect(swipe.settledValue) {
        when (swipe.settledValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                if (canSwipe) onPin()
                swipe.snapTo(SwipeToDismissBoxValue.Settled)
            }
            SwipeToDismissBoxValue.EndToStart -> {
                if (canSwipe) menu = true
                swipe.snapTo(SwipeToDismissBoxValue.Settled)
            }
            else -> Unit
        }
    }
    SwipeToDismissBox(
        state = swipe,
        modifier = if (canSwipe && swipe.settledValue == SwipeToDismissBoxValue.Settled)
            Modifier.testTag("p14-r4-swipe-ready-${row.server.id}") else Modifier,
        // Keep both anchors stable across optimistic persistence/ack. Removing anchors
        // during a write retargets the draggable and can swallow the next touch.
        gesturesEnabled = canSwipe,
        backgroundContent = {
            Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (row.pinned) "取消置顶" else "置顶")
                Text("快捷操作")
            }
        },
    ) {
        Surface {
            Row(Modifier.fillMaxWidth().testTag("p14-r4-row-${row.server.id}").combinedClickable(
                onClick = { if (selecting) onSelect() else onOpen() },
                onLongClick = { if (enabled) onSelect() },
                onLongClickLabel = "批量选择记录",
            ).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = if (selecting) selected else row.completed,
                    enabled = if (selecting) enabled else enabled && !row.trashed,
                    onCheckedChange = { if (selecting) onSelect() else onComplete(it) })
                Column(Modifier.weight(1f)) {
                    Text((if (row.pinned) "↑ " else "") + row.draftTitle, style = MaterialTheme.typography.titleMedium)
                    if (bodyPreview) Text(row.draftBody.take(120), maxLines = 2)
                    Text(row.effectiveTags.joinToString(" ") { "#${it.name}" }, style = MaterialTheme.typography.labelSmall)
                    if (row.conflict) Text("本机草稿有冲突，未覆盖云端", style = MaterialTheme.typography.labelSmall)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("打标签") }, onClick = { menu = false; onTags() })
                    DropdownMenuItem(text = { Text(if (row.archived) "取消归档" else "归档") }, onClick = { menu = false; onArchive() })
                    DropdownMenuItem(text = { Text("移到回收站") }, onClick = { menu = false; onTrash() })
                }
            }
        }
    }
}
