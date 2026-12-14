package me.rerere.rikkahub.ui.activity

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.data.remote.p14.P14R4Attachment
import me.rerere.rikkahub.data.remote.p14.P14R4MediaState

/** TickTick-style bottom sheet for zero-friction capture; persists drafts durably before submission. */
@Composable
internal fun P14R4QuickAddSheet(
    draftText: String,
    mediaState: P14R4MediaState?,
    busy: Boolean,
    importsPending: Int,
    requestVoice: Boolean,
    onVoiceRequestConsumed: () -> Unit,
    captureFeedback: String?,
    onTextChange: (String) -> Unit,
    onClearDraft: () -> Unit,
    onSource: (Uri, String, Long?, String) -> Unit,
    onCaptureError: (String) -> Unit,
    onOpenMedia: (String, String?, String) -> Unit,
    onRemoveMedia: (String?, String, P14R4Attachment?) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = p14R4Colors()
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val focusRequester = remember { FocusRequester() }
    val draftOwner = mediaState?.let { "draft:${it.draftId}" } ?: "draft:pending"
    val attachments = remember(draftOwner, mediaState) {
        p14R4CollectMedia(draftOwner, mediaState, emptyList())
    }
    val hasAttachments = attachments.any { it.wanted }
    val canSave = !busy && importsPending == 0 && mediaState != null && (draftText.isNotBlank() || hasAttachments)
    val restoredDraft = remember(mediaState?.draftId) { draftText.isNotBlank() || hasAttachments }

    val controller = rememberP14R4MediaCaptureController(
        owner = draftOwner,
        enabled = !busy && mediaState != null,
        requestVoice = requestVoice,
        onVoiceRequestConsumed = onVoiceRequestConsumed,
        onSource = onSource,
        onError = onCaptureError,
    )

    LaunchedEffect(Unit) {
        if (!requestVoice) {
            runCatching { focusRequester.requestFocus() }
        }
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
                .testTag("p14-r4-quick-sheet")
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (restoredDraft && (draftText.isNotBlank() || hasAttachments)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.surfaceMuted)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("已恢复未发送草稿", fontSize = 12.sp, color = p.ink2)
                    Text(
                        text = "清空",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.blue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !busy) { onClearDraft() }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp, max = 160.dp),
            ) {
                BasicTextField(
                    value = draftText,
                    onValueChange = onTextChange,
                    enabled = !busy && mediaState != null,
                    textStyle = TextStyle(
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Normal,
                        color = p.ink,
                    ),
                    cursorBrush = SolidColor(p.blue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("p14-r4-quick-input"),
                    decorationBox = { inner ->
                        if (draftText.isEmpty()) {
                            Text(
                                text = "记下想法或待办…（无需分类，AI 会自动归类）",
                                fontSize = 16.sp,
                                lineHeight = 23.sp,
                                color = p.ink3,
                            )
                        }
                        inner()
                    },
                )
            }

            if (attachments.isNotEmpty()) {
                P14R4QuickAddMediaStrip(
                    items = attachments,
                    enabled = !busy && mediaState != null,
                    onOpen = onOpenMedia,
                    onRemove = onRemoveMedia,
                )
            }

            if (controller.isRecording) {
                P14R4RecordingBanner(
                    elapsedMs = controller.recordingElapsedMs,
                    onStop = controller.toggleVoice,
                )
            }

            if (importsPending > 0) {
                Text(
                    text = "正在保存附件到本机…",
                    fontSize = 12.sp,
                    color = p.blue,
                )
            }

            captureFeedback?.let { message ->
                Text(
                    text = message,
                    fontSize = 12.sp,
                    color = p.red,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    P14R4IconButton(
                        icon = P14R4Icon.IMAGE,
                        contentDescription = "照片",
                        enabled = controller.photoEnabled,
                        tint = p.ink2,
                        iconSize = 20.dp,
                        onClick = controller.pickPhoto,
                        modifier = Modifier.testTag("p14-r4-quick-photo"),
                    )
                    P14R4IconButton(
                        icon = P14R4Icon.SCAN,
                        contentDescription = "扫描",
                        enabled = controller.scanEnabled,
                        tint = p.ink2,
                        iconSize = 20.dp,
                        onClick = controller.takeScan,
                        modifier = Modifier.testTag("p14-r4-quick-scan"),
                    )
                    P14R4IconButton(
                        icon = P14R4Icon.FILE,
                        contentDescription = "文件",
                        enabled = controller.fileEnabled,
                        tint = p.ink2,
                        iconSize = 20.dp,
                        onClick = controller.pickFile,
                        modifier = Modifier.testTag("p14-r4-quick-file"),
                    )
                    P14R4IconButton(
                        icon = if (controller.isRecording) P14R4Icon.STOP else P14R4Icon.MIC,
                        contentDescription = if (controller.isRecording) "停止录音" else "录音",
                        enabled = controller.voiceEnabled,
                        tint = if (controller.isRecording) p.red else p.ink2,
                        iconSize = 20.dp,
                        onClick = controller.toggleVoice,
                        modifier = Modifier.testTag("p14-r4-quick-voice"),
                    )
                }

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (canSave) p.blue else p.surfaceMuted)
                        .testTag("p14-r4-quick-submit")
                        .semantics { contentDescription = "保存到收集箱" }
                        .clickable(enabled = canSave, role = Role.Button, onClick = onSubmit),
                    contentAlignment = Alignment.Center,
                ) {
                    P14R4Glyph(
                        icon = P14R4Icon.SEND,
                        modifier = Modifier.size(18.dp),
                        tint = if (canSave) Color.White else p.ink3,
                    )
                }
            }

            Spacer(Modifier.height(2.dp))
        }
    }
}
