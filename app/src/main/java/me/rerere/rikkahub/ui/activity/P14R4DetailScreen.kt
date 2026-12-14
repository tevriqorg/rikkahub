package me.rerere.rikkahub.ui.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import me.rerere.rikkahub.data.remote.p14.P14R4Attachment
import me.rerere.rikkahub.data.remote.p14.P14R4CreateEntry
import me.rerere.rikkahub.data.remote.p14.P14R4LocalEntry
import me.rerere.rikkahub.data.remote.p14.P14R4MediaState
import me.rerere.rikkahub.data.remote.p14.P14R4Subtask
import me.rerere.rikkahub.data.remote.p14.p14R4ManualTags
import java.io.File
import java.util.UUID

/** Clean borderless TickTick-style detail canvas with implicit auto-save, inline subtasks/tags/media, and dynamic AI CTA. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun P14R4DetailScreen(
    item: P14R4LocalEntry,
    bucketLabel: String,
    allExistingTags: List<String>,
    mediaState: P14R4MediaState?,
    busy: Boolean,
    savingDraft: Boolean,
    importsPending: Int,
    keyboardVisible: Boolean,
    statusMessage: String?,
    playingAudioId: String?,
    audioProgress: Float,
    openTagSheetInitially: Boolean,
    onTagSheetConsumed: () -> Unit,
    onBack: () -> Unit,
    onEditText: (String, String) -> Unit,
    onToggleComplete: (Boolean) -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onTrash: () -> Unit,
    onRestore: () -> Unit,
    onUpdateDueDate: (String?) -> Unit,
    onUpdateSubtasks: (List<P14R4Subtask>) -> Unit,
    onUpdateManualTags: (List<String>, () -> Unit) -> Unit,
    onSource: (Uri, String, Long?, String) -> Unit,
    onMediaError: (String) -> Unit,
    onOpenMedia: (String, String?, String) -> Unit,
    onRemoveMedia: (String?, String, P14R4Attachment?) -> Unit,
    onChatAi: () -> Unit,
    onStatusInfo: (String) -> Unit,
) {
    val p = p14R4Colors()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var moreMenu by remember { mutableStateOf(false) }
    var tagSheetOpen by rememberSaveable(item.server.id) { mutableStateOf(false) }
    var newSubtask by rememberSaveable(item.server.id) { mutableStateOf("") }

    if (openTagSheetInitially) {
        onTagSheetConsumed()
        if (item.manualTags.any { '\n' in it || '\r' in it }) {
            onStatusInfo("已有跨行标签，本机没有改动")
        } else if (!item.trashed) {
            tagSheetOpen = true
        }
    }

    val editable = !busy && !item.trashed
    val mutableEntry = editable && !item.conflict
    val displayMedia = remember(item.server.id, mediaState, item.server.attachments) {
        p14R4CollectMedia(item.server.id, mediaState, item.server.attachments)
    }
    val captureController = rememberP14R4MediaCaptureController(
        owner = item.server.id,
        enabled = editable && mediaState != null,
        onSource = onSource,
        onError = onMediaError,
    )

    val autoSaveText = when {
        item.conflict -> "本机草稿有冲突"
        savingDraft || importsPending > 0 -> "正在保存…"
        item.dirty || item.pending != null || item.pendingTags != null -> "已本地保存 · 待同步"
        else -> "已自动保存"
    }
    val autoSaveColor = when {
        item.conflict -> p.red
        savingDraft || importsPending > 0 -> p.blue
        item.dirty || item.pending != null || item.pendingTags != null -> p.amber
        else -> p.ink3
    }

    fun openTagsSafely() {
        if (item.manualTags.any { '\n' in it || '\r' in it }) {
            onStatusInfo("已有跨行标签，本机没有改动")
        } else {
            tagSheetOpen = true
        }
    }

    fun addSubtask() {
        val text = newSubtask.trim()
        if (text.isEmpty() || !mutableEntry || item.subtasks.size >= 200) return
        val next = item.subtasks + P14R4Subtask(
            id = UUID.randomUUID().toString(),
            text = text,
            done = false,
            order = (item.subtasks.maxOfOrNull { it.order } ?: -1) + 1,
        )
        newSubtask = ""
        onUpdateSubtasks(next)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.surface)
            .imePadding(),
    ) {
        // Minimal TickTick Detail Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(p.surface)
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                P14R4IconButton(
                    icon = P14R4Icon.BACK,
                    contentDescription = "返回收集箱",
                    onClick = onBack,
                    tint = p.ink,
                    iconSize = 21.dp,
                    modifier = Modifier.testTag("p14-r4-detail-back"),
                )
                Text(
                    text = bucketLabel,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.ink,
                )
            }

            Box {
                P14R4IconButton(
                    icon = P14R4Icon.MORE_V,
                    contentDescription = "更多",
                    enabled = !busy && !item.conflict,
                    onClick = { moreMenu = true },
                    tint = p.ink2,
                    iconSize = 20.dp,
                    modifier = Modifier.testTag("p14-r4-detail-more"),
                )
                DropdownMenu(
                    expanded = moreMenu,
                    onDismissRequest = { moreMenu = false },
                    containerColor = p.surface,
                ) {
                    if (item.trashed) {
                        DropdownMenuItem(
                            text = { Text("恢复记录", color = p.blue) },
                            leadingIcon = { P14R4Glyph(P14R4Icon.RESTORE, Modifier.size(17.dp), tint = p.blue) },
                            onClick = { moreMenu = false; onRestore() },
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(if (item.pinned) "取消置顶" else "置顶", color = p.ink) },
                            leadingIcon = { P14R4Glyph(P14R4Icon.PIN, Modifier.size(17.dp), tint = p.ink2) },
                            onClick = { moreMenu = false; onTogglePin() },
                        )
                        DropdownMenuItem(
                            text = { Text("编辑标签", color = p.ink) },
                            leadingIcon = { P14R4Glyph(P14R4Icon.TAG, Modifier.size(17.dp), tint = p.ink2) },
                            onClick = { moreMenu = false; openTagsSafely() },
                        )
                        DropdownMenuItem(
                            text = { Text("分享文本", color = p.ink) },
                            leadingIcon = { P14R4Glyph(P14R4Icon.SHARE, Modifier.size(17.dp), tint = p.ink2) },
                            onClick = {
                                moreMenu = false
                                val text = listOf(item.draftTitle, item.draftBody).filter { it.isNotBlank() }.joinToString("\n\n")
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                                            "分享记录",
                                        ),
                                    )
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (item.archived) "取消归档" else "归档", color = p.ink) },
                            leadingIcon = { P14R4Glyph(P14R4Icon.ARCHIVE, Modifier.size(17.dp), tint = p.ink2) },
                            onClick = { moreMenu = false; onToggleArchive() },
                        )
                        DropdownMenuItem(
                            text = { Text("移到回收站", color = p.red) },
                            leadingIcon = { P14R4Glyph(P14R4Icon.TRASH, Modifier.size(17.dp), tint = p.red) },
                            onClick = { moreMenu = false; onTrash() },
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = p.divider)

        // Quiet Attribute & Implicit Auto-Save Status Strip (No Save button, no priority)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(p.surface)
                .height(44.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                P14R4CheckBox(
                    checked = item.completed,
                    enabled = mutableEntry,
                    boxSize = 20.dp,
                    touchSize = 36.dp,
                    onCheckedChange = onToggleComplete,
                )
                P14R4DueDateControl(
                    dueAt = item.dueAt,
                    enabled = mutableEntry,
                    onChange = onUpdateDueDate,
                )
            }
            Text(
                text = autoSaveText,
                fontSize = 12.sp,
                color = autoSaveColor,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        HorizontalDivider(thickness = 1.dp, color = p.divider)

        // Scrollable Borderless Paper Canvas
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (item.conflict) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.redSoft)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        P14R4Glyph(P14R4Icon.ALERT, Modifier.size(16.dp), tint = p.red)
                        Text(
                            text = "其他设备已修改此记录。本机草稿已保留，未覆盖云端。",
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.red,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(p.surface)
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val text = listOf(item.draftTitle, item.draftBody).filter { it.isNotBlank() }.joinToString("\n\n")
                                clipboard?.setPrimaryClip(ClipData.newPlainText("P14草稿", text))
                                onStatusInfo("已复制本机草稿到剪贴板")
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        P14R4Glyph(P14R4Icon.COPY, Modifier.size(13.dp), tint = p.ink2)
                        Text("复制本机草稿", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = p.ink2)
                    }
                }
            }

            if (item.trashed) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.surfaceMuted)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("此记录位于回收站，恢复后可继续编辑", fontSize = 12.sp, color = p.ink2)
                    Text(
                        text = "恢复",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.blue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(p.blueSoft)
                            .clickable(enabled = !busy && !item.conflict) { onRestore() }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // Borderless Title
            BasicTextField(
                value = item.draftTitle,
                onValueChange = { onEditText(it, item.draftBody) },
                enabled = editable,
                textStyle = TextStyle(
                    fontSize = 21.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (item.completed) p.ink3 else p.ink,
                    textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None,
                ),
                cursorBrush = SolidColor(p.blue),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("p14-r4-detail-title"),
                decorationBox = { inner ->
                    if (item.draftTitle.isEmpty()) {
                        Text(
                            text = "记录标题",
                            fontSize = 21.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.ink3,
                        )
                    }
                    inner()
                },
            )

            // Borderless Body
            BasicTextField(
                value = item.draftBody,
                onValueChange = { onEditText(item.draftTitle, it) },
                enabled = editable,
                textStyle = TextStyle(
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                    color = p.ink2,
                ),
                cursorBrush = SolidColor(p.blue),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 92.dp)
                    .testTag("p14-r4-detail-body"),
                decorationBox = { inner ->
                    if (item.draftBody.isEmpty()) {
                        Text(
                            text = "点击此处直接记录正文或补充思路（输入时自动保存）…",
                            fontSize = 15.sp,
                            lineHeight = 24.sp,
                            color = p.ink3,
                        )
                    }
                    inner()
                },
            )

            // Lightweight AI / Manual Tags
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item.effectiveTags.forEach { tag ->
                    val isAi = tag.source == "ai"
                    Text(
                        text = (if (isAi) "AI " else "") + "#${tag.name}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isAi) p.blue else p.ink2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isAi) p.blueSoft else p.surfaceMuted)
                            .clickable(enabled = mutableEntry) { openTagsSafely() }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
                if (!item.trashed) {
                    Text(
                        text = "+ 标签",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.ink3,
                        modifier = Modifier
                            .testTag("p14-r4-detail-add-tag")
                            .clip(RoundedCornerShape(999.dp))
                            .background(p.surfaceMuted)
                            .clickable(enabled = mutableEntry) { openTagsSafely() }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
            }

            if (item.tagGuardUnavailable && item.tagsDirty) {
                Text(
                    text = "服务器暂不支持安全保存标签；本机修改已保留",
                    fontSize = 12.sp,
                    color = p.amber,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.amberSoft)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            // Inline Subtasks Section
            HorizontalDivider(thickness = 1.dp, color = p.divider)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.subtasks.isNotEmpty()) {
                    Text(
                        text = "子任务 (${item.subtasks.count { it.done }}/${item.subtasks.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.ink2,
                    )
                    item.subtasks.forEach { task ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            P14R4CheckBox(
                                checked = task.done,
                                enabled = mutableEntry,
                                boxSize = 17.dp,
                                touchSize = 32.dp,
                                contentDescription = if (task.done) "取消完成子任务" else "完成子任务",
                                onCheckedChange = { done ->
                                    onUpdateSubtasks(item.subtasks.map { if (it.id == task.id) it.copy(done = done) else it })
                                },
                            )
                            Text(
                                text = task.text,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = if (task.done) p.ink3 else p.ink,
                                textDecoration = if (task.done) TextDecoration.LineThrough else TextDecoration.None,
                                modifier = Modifier.weight(1f),
                            )
                            if (mutableEntry) {
                                P14R4IconButton(
                                    icon = P14R4Icon.CLOSE,
                                    contentDescription = "删除子任务",
                                    onClick = { onUpdateSubtasks(item.subtasks.filterNot { it.id == task.id }) },
                                    tint = p.ink3,
                                    iconSize = 14.dp,
                                )
                            }
                        }
                    }
                }

                if (!item.trashed) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        P14R4Glyph(P14R4Icon.PLUS, Modifier.size(16.dp), tint = p.ink3)
                        BasicTextField(
                            value = newSubtask,
                            onValueChange = { newSubtask = it.take(500) },
                            enabled = mutableEntry,
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 14.sp, color = p.ink),
                            cursorBrush = SolidColor(p.blue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { addSubtask() }),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("p14-r4-subtask-input"),
                            decorationBox = { inner ->
                                if (newSubtask.isEmpty()) {
                                    Text("添加子任务…", fontSize = 14.sp, color = p.ink3)
                                }
                                inner()
                            },
                        )
                        if (newSubtask.isNotBlank() && mutableEntry && item.subtasks.size < 200) {
                            Text(
                                text = "添加",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.blue,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(p.blueSoft)
                                    .clickable { addSubtask() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            // Inline 4-Type Attachments & Materials Section
            HorizontalDivider(thickness = 1.dp, color = p.divider)
            P14R4DetailMediaSection(
                items = displayMedia,
                controller = captureController,
                enabled = editable && mediaState != null,
                playingAudioId = playingAudioId,
                audioProgress = audioProgress,
                onOpen = onOpenMedia,
                onRemove = onRemoveMedia,
            )

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 12.sp,
                    color = p.amber,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.amberSoft)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            Spacer(Modifier.height(12.dp))
        }

        // Sticky Bottom Bar: Minimal formatting toolbar when editing, or dynamic AI Chat CTA when reading
        if (!item.trashed) {
            HorizontalDivider(thickness = 1.dp, color = p.divider)
            if (keyboardVisible) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.surface)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        P14R4IconButton(
                            icon = P14R4Icon.LIST_BULLET,
                            contentDescription = "插入列表项",
                            enabled = editable,
                            tint = p.ink2,
                            iconSize = 19.dp,
                            onClick = {
                                val next = if (item.draftBody.isBlank() || item.draftBody.endsWith("\n")) {
                                    item.draftBody + "• "
                                } else {
                                    item.draftBody + "\n• "
                                }
                                onEditText(item.draftTitle, next)
                            },
                        )
                        P14R4IconButton(
                            icon = P14R4Icon.IMAGE,
                            contentDescription = "照片",
                            enabled = captureController.photoEnabled,
                            tint = p.ink2,
                            iconSize = 19.dp,
                            onClick = captureController.pickPhoto,
                        )
                        P14R4IconButton(
                            icon = P14R4Icon.FILE,
                            contentDescription = "文件",
                            enabled = captureController.fileEnabled,
                            tint = p.ink2,
                            iconSize = 19.dp,
                            onClick = captureController.pickFile,
                        )
                        P14R4IconButton(
                            icon = if (captureController.isRecording) P14R4Icon.STOP else P14R4Icon.MIC,
                            contentDescription = if (captureController.isRecording) "停止录音" else "录音",
                            enabled = captureController.voiceEnabled,
                            tint = if (captureController.isRecording) p.red else p.ink2,
                            iconSize = 19.dp,
                            onClick = captureController.toggleVoice,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(p.surfaceMuted)
                            .semantics { contentDescription = "收起键盘" }
                            .clickable {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        P14R4Glyph(P14R4Icon.KEYBOARD_HIDE, Modifier.size(18.dp), tint = p.ink2)
                    }
                }
            } else {
                val hasConversation = item.server.conversationId != null
                val ctaEnabled = !busy && !item.conflict && !item.trashed
                val ctaBg = when {
                    !ctaEnabled -> p.surfaceMuted
                    hasConversation -> p.blueSoft
                    else -> p.blue
                }
                val ctaFg = when {
                    !ctaEnabled -> p.ink3
                    hasConversation -> p.blue
                    else -> Color.White
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.surface)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ctaBg)
                            .testTag("p14-r4-detail-ai-cta")
                            .clickable(enabled = ctaEnabled, role = Role.Button, onClick = onChatAi),
                        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        P14R4Glyph(
                            icon = P14R4Icon.SPARKLE,
                            modifier = Modifier.size(16.dp),
                            tint = ctaFg,
                            filled = true,
                        )
                        Text(
                            text = if (hasConversation) "继续和 AI 聊" else "开始和 AI 聊",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ctaFg,
                        )
                    }
                }
            }
        }
    }

    if (tagSheetOpen && !item.trashed) {
        P14R4TagBottomSheet(
            aiTags = item.server.tags.filter { it.source == "ai" }.map { it.name },
            initialManualTags = item.manualTags,
            suggestedTags = (allExistingTags + P14R4_SUGGESTED_TAGS).distinct(),
            busy = busy || item.conflict,
            onDismiss = { if (!busy) tagSheetOpen = false },
            onApply = { updated ->
                onUpdateManualTags(updated) { tagSheetOpen = false }
            },
        )
    }
}

/** Detail view for a newly captured local entry that is queued for server creation. */
@Composable
internal fun P14R4PendingEntryDetailScreen(
    pending: P14R4CreateEntry,
    mediaState: P14R4MediaState?,
    busy: Boolean,
    playingAudioId: String?,
    audioProgress: Float,
    onBack: () -> Unit,
    onSource: (Uri, String, Long?, String) -> Unit,
    onMediaError: (String) -> Unit,
    onOpenMedia: (String, String?, String) -> Unit,
    onRemoveMedia: (String?, String, P14R4Attachment?) -> Unit,
) {
    val p = p14R4Colors()
    val displayMedia = remember(pending.id, mediaState) {
        p14R4CollectMedia(pending.id, mediaState, emptyList())
    }
    val controller = rememberP14R4MediaCaptureController(
        owner = pending.id,
        enabled = !busy && mediaState != null,
        onSource = onSource,
        onError = onMediaError,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.surface)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                P14R4IconButton(
                    icon = P14R4Icon.BACK,
                    contentDescription = "返回收集箱",
                    onClick = onBack,
                    tint = p.ink,
                    iconSize = 21.dp,
                )
                Text("收集箱", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.ink)
            }
            Text(
                text = if (pending.conflict) "提交冲突" else "已本地保存 · 待同步",
                fontSize = 12.sp,
                color = if (pending.conflict) p.red else p.amber,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
        HorizontalDivider(thickness = 1.dp, color = p.divider)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = pending.title.ifBlank { "待同步记录" },
                fontSize = 21.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                color = p.ink,
            )
            if (pending.body.isNotBlank()) {
                Text(
                    text = pending.body,
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                    color = p.ink2,
                )
            }
            HorizontalDivider(thickness = 1.dp, color = p.divider)
            P14R4DetailMediaSection(
                items = displayMedia,
                controller = controller,
                enabled = !busy && mediaState != null,
                playingAudioId = playingAudioId,
                audioProgress = audioProgress,
                onOpen = onOpenMedia,
                onRemove = onRemoveMedia,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun P14R4TagBottomSheet(
    aiTags: List<String>,
    initialManualTags: List<String>,
    suggestedTags: List<String>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onApply: (List<String>) -> Unit,
) {
    val p = p14R4Colors()
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    var draftTags by rememberSaveable(initialManualTags) { mutableStateOf(initialManualTags) }
    var tagInput by rememberSaveable { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }

    fun addFromInput() {
        val raw = tagInput.trim().replace(',', '\n').replace('，', '\n')
        if (raw.isBlank()) return
        val candidate = runCatching {
            p14R4ManualTags((draftTags + raw.lines()).joinToString("\n"))
        }.getOrNull()
        if (candidate == null) {
            inputError = "最多 32 个标签，每个最多 64 个字符"
        } else {
            draftTags = candidate
            tagInput = ""
            inputError = null
        }
    }

    fun toggleTag(name: String) {
        val next = if (name in draftTags) draftTags - name else {
            runCatching { p14R4ManualTags((draftTags + name).joinToString("\n")) }.getOrNull()
        }
        if (next == null) {
            inputError = "最多 32 个标签，每个最多 64 个字符"
        } else {
            draftTags = next
            inputError = null
        }
    }

    val allChips = remember(draftTags, suggestedTags) {
        (draftTags + suggestedTags).distinct()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = p.surface,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(p.divider),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("p14-r4-tag-sheet")
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("管理标签", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.ink)
                    Text("AI 会自动识别标签，也可手动勾选或添加", fontSize = 12.sp, color = p.ink3)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (busy) p.surfaceMuted else p.blue)
                        .testTag("p14-r4-tag-apply")
                        .clickable(enabled = !busy, role = Role.Button) {
                            // Include any typed tag that wasn't explicitly submitted yet.
                            val finalTags = if (tagInput.isNotBlank()) {
                                val merged = runCatching {
                                    p14R4ManualTags((draftTags + tagInput.replace(',', '\n').replace('，', '\n').lines()).joinToString("\n"))
                                }.getOrNull()
                                if (merged == null) {
                                    inputError = "最多 32 个标签，每个最多 64 个字符"
                                    return@clickable
                                }
                                merged
                            } else {
                                draftTags
                            }
                            onApply(finalTags)
                        }
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "应用",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (busy) p.ink3 else Color.White,
                    )
                }
            }

            if (aiTags.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("AI 自动识别：", fontSize = 12.sp, color = p.ink3)
                    Text(
                        text = aiTags.joinToString(" ") { "#$it" },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.blue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Single-line custom tag input
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.surfaceMuted)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                P14R4Glyph(P14R4Icon.TAG, Modifier.size(16.dp), tint = p.ink3)
                BasicTextField(
                    value = tagInput,
                    onValueChange = { tagInput = it.take(256); inputError = null },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 14.sp, color = p.ink),
                    cursorBrush = SolidColor(p.blue),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addFromInput() }),
                    modifier = Modifier.weight(1f).testTag("p14-r4-tag-input"),
                    decorationBox = { inner ->
                        if (tagInput.isEmpty()) {
                            Text("输入新标签，如 深度调研", fontSize = 14.sp, color = p.ink3)
                        }
                        inner()
                    },
                )
                if (tagInput.isNotBlank()) {
                    Text(
                        text = "添加",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.blue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(p.blueSoft)
                            .clickable { addFromInput() }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            inputError?.let {
                Text(it, fontSize = 12.sp, color = p.red)
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                allChips.forEach { tag ->
                    val selected = tag in draftTags
                    Text(
                        text = (if (selected) "✓ " else "") + "#$tag",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (selected) p.blue else p.ink2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) p.blueSoft else p.surfaceMuted)
                            .border(
                                width = 1.dp,
                                color = if (selected) p.blue.copy(alpha = 0.35f) else Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable(enabled = !busy) { toggleTag(tag) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun P14R4ImageLightbox(
    file: File,
    onDismiss: () -> Unit,
) {
    var zoomed by remember { mutableStateOf(false) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = file.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (zoomed) "还原" else "放大",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .clickable { zoomed = !zoomed }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.16f))
                            .semantics { contentDescription = "关闭预览" }
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        P14R4Glyph(P14R4Icon.CLOSE, Modifier.size(18.dp), tint = Color.White)
                    }
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable { zoomed = !zoomed }
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = file,
                    contentDescription = "附件图片预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val scale = if (zoomed) 1.65f else 1f
                            scaleX = scale
                            scaleY = scale
                        },
                )
            }
        }
    }
}
