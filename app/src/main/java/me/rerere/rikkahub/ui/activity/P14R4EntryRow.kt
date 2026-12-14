package me.rerere.rikkahub.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.data.remote.p14.P14R4CreateEntry
import me.rerere.rikkahub.data.remote.p14.P14R4LocalEntry
import me.rerere.rikkahub.data.remote.p14.P14R4MediaItem

/** Gestures invoke the same durable actions as the detail menu; rows are never dismissed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun P14R4EntryRow(
    row: P14R4LocalEntry,
    localMedia: List<P14R4MediaItem>,
    bodyPreview: Boolean,
    enabled: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
    onPin: () -> Unit,
    onComplete: (Boolean) -> Unit,
    onTags: () -> Unit,
    onFilterTag: (String) -> Unit,
    onArchive: () -> Unit,
    onTrash: () -> Unit,
    onRestore: () -> Unit,
) {
    val p = p14R4Colors()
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

    val dueBadge = p14R4DueBadge(row.dueAt)
    val dueColor = when {
        row.completed -> p.ink3
        dueBadge?.kind == P14R4DueKind.OVERDUE -> p.red
        dueBadge?.kind == P14R4DueKind.TODAY -> p.blue
        else -> p.ink3
    }
    val hasVoice = p14R4HasVoiceAttachment(row, localMedia)
    val hasOtherAtt = p14R4HasNonVoiceAttachment(row, localMedia)
    val isPending = !row.conflict && (row.dirty || row.pending != null || row.pendingTags != null)
    val subDone = row.subtasks.count { it.done }
    val subTotal = row.subtasks.size
    val preview = if (bodyPreview) p14R4BodyPreviewLine(row.draftBody) else ""

    Box(modifier = Modifier.fillMaxWidth()) {
        SwipeToDismissBox(
            state = swipe,
            modifier = if (canSwipe && swipe.settledValue == SwipeToDismissBoxValue.Settled) {
                Modifier.testTag("p14-r4-swipe-ready-${row.server.id}")
            } else {
                Modifier
            },
            // Keep both anchors stable across optimistic persistence/ack. Removing anchors
            // during a write retargets the draggable and can swallow the next touch.
            gesturesEnabled = canSwipe,
            backgroundContent = {
                val direction = swipe.dismissDirection
                val bgColor = when (direction) {
                    SwipeToDismissBoxValue.StartToEnd -> p.blue
                    SwipeToDismissBoxValue.EndToStart -> p.slate
                    else -> p.surfaceMuted
                }
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgColor)
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        P14R4Glyph(P14R4Icon.PIN, Modifier.size(16.dp), tint = Color.White)
                        Text(
                            text = if (row.pinned) "取消置顶" else "置顶",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "标签 · 归档 · 删除",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                        )
                        P14R4Glyph(P14R4Icon.MORE_V, Modifier.size(16.dp), tint = Color.White)
                    }
                }
            },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (selected) p.blueSoft else p.surface)
                    .testTag("p14-r4-row-${row.server.id}")
                    .combinedClickable(
                        onClick = { if (selecting) onSelect() else onOpen() },
                        onLongClick = { if (enabled) onSelect() },
                        onLongClickLabel = "批量选择记录",
                    )
                    .padding(start = 6.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                P14R4CheckBox(
                    checked = if (selecting) selected else row.completed,
                    enabled = if (selecting) enabled else enabled && !row.trashed,
                    circular = selecting,
                    contentDescription = if (selecting) "选择记录" else if (row.completed) "取消完成" else "标记完成",
                    onCheckedChange = { if (selecting) onSelect() else onComplete(it) },
                )

                Column(
                    modifier = Modifier.weight(1f).padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (row.pinned && !row.completed) {
                                P14R4Glyph(
                                    icon = P14R4Icon.PIN,
                                    modifier = Modifier.size(13.dp),
                                    tint = p.blue,
                                    contentDescription = "已置顶",
                                )
                            }
                            Text(
                                text = row.draftTitle.ifBlank { "未命名记录" },
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                fontWeight = if (row.pinned && !row.completed) FontWeight.Medium else FontWeight.Normal,
                                color = if (row.completed) p.ink3 else p.ink,
                                textDecoration = if (row.completed) TextDecoration.LineThrough else TextDecoration.None,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (isPending || row.server.conversationId != null || hasVoice || hasOtherAtt || dueBadge != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (isPending) {
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(p.amber))
                                }
                                if (row.server.conversationId != null) {
                                    P14R4Glyph(
                                        icon = P14R4Icon.SPARKLE,
                                        modifier = Modifier.size(13.dp),
                                        tint = p.blue,
                                        filled = true,
                                        contentDescription = "已有 AI 对话",
                                    )
                                }
                                if (hasVoice) {
                                    P14R4Glyph(P14R4Icon.MIC, Modifier.size(13.dp), tint = p.ink3)
                                }
                                if (hasOtherAtt) {
                                    P14R4Glyph(P14R4Icon.ATTACH, Modifier.size(13.dp), tint = p.ink3)
                                }
                                if (dueBadge != null) {
                                    Text(
                                        text = dueBadge.label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = dueColor,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    if (preview.isNotBlank()) {
                        Text(
                            text = preview,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = p.ink2,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (subTotal > 0 || row.effectiveTags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (subTotal > 0) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.padding(vertical = 1.dp),
                                ) {
                                    P14R4Glyph(P14R4Icon.CHECKLIST, Modifier.size(12.dp), tint = p.ink3)
                                    Text(
                                        text = "$subDone/$subTotal",
                                        fontSize = 11.sp,
                                        color = p.ink3,
                                    )
                                }
                            }
                            row.effectiveTags.take(3).forEach { tag ->
                                val isAi = tag.source == "ai"
                                Text(
                                    text = (if (isAi) "AI " else "") + "#${tag.name}",
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isAi) p.blue else p.ink2,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isAi) p.blueSoft else p.surfaceMuted)
                                        .clickable(enabled = !selecting) { onFilterTag(tag.name) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }

                    if (row.conflict) {
                        Text(
                            text = "本机草稿有冲突，未覆盖云端",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.red,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(p.redSoft)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }

                    if (row.trashed) {
                        Text(
                            text = "恢复到收集箱",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.blue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !selecting) { onRestore() }
                                .padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }

        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            containerColor = p.surface,
        ) {
            DropdownMenuItem(
                text = { Text("打标签", color = p.ink) },
                leadingIcon = { P14R4Glyph(P14R4Icon.TAG, Modifier.size(17.dp), tint = p.ink2) },
                onClick = { menu = false; onTags() },
            )
            DropdownMenuItem(
                text = { Text(if (row.archived) "取消归档" else "归档", color = p.ink) },
                leadingIcon = { P14R4Glyph(P14R4Icon.ARCHIVE, Modifier.size(17.dp), tint = p.ink2) },
                onClick = { menu = false; onArchive() },
            )
            DropdownMenuItem(
                text = { Text("移到回收站", color = p.red) },
                leadingIcon = { P14R4Glyph(P14R4Icon.TRASH, Modifier.size(17.dp), tint = p.red) },
                onClick = { menu = false; onTrash() },
            )
        }
    }
}

@Composable
internal fun P14R4PendingEntryRow(
    pending: P14R4CreateEntry,
    onOpen: () -> Unit,
) {
    val p = p14R4Colors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.surface)
            .clickable(onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (pending.conflict) p.redSoft else p.amberSoft),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (pending.conflict) p.red else p.amber),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = pending.title.ifBlank { "待同步记录" },
                fontSize = 15.sp,
                color = p.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (pending.conflict) "提交冲突，本机内容已保留" else "已保存在本机，等待同步",
                fontSize = 11.sp,
                color = if (pending.conflict) p.red else p.amber,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (pending.conflict) p.redSoft else p.amberSoft)
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                text = if (pending.conflict) "冲突" else "待同步",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = if (pending.conflict) p.red else p.amber,
            )
        }
    }
}
