package me.rerere.rikkahub.ui.activity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import me.rerere.rikkahub.data.remote.p14.P14ProfileStore
import me.rerere.rikkahub.data.remote.p14.P14R4Attachment
import me.rerere.rikkahub.data.remote.p14.P14R4MediaItem
import me.rerere.rikkahub.data.remote.p14.P14R4MediaState
import java.io.File
import java.util.UUID

@Stable
internal class P14R4MediaCaptureController(
    val isRecording: Boolean,
    val recordingElapsedMs: Long,
    val photoEnabled: Boolean,
    val scanEnabled: Boolean,
    val fileEnabled: Boolean,
    val voiceEnabled: Boolean,
    val pickPhoto: () -> Unit,
    val takeScan: () -> Unit,
    val pickFile: () -> Unit,
    val toggleVoice: () -> Unit,
)

/** System photo/file pickers, system camera scan and native AAC/m4a. No conversation required. */
@Composable
internal fun rememberP14R4MediaCaptureController(
    owner: String,
    enabled: Boolean,
    requestVoice: Boolean = false,
    onVoiceRequestConsumed: () -> Unit = {},
    onSource: (Uri, String, Long?, String) -> Unit,
    onError: (String) -> Unit,
): P14R4MediaCaptureController {
    val context = LocalContext.current
    var photoOwner by rememberSaveable { mutableStateOf(owner) }
    var fileOwner by rememberSaveable { mutableStateOf(owner) }
    var scanOwner by rememberSaveable { mutableStateOf(owner) }
    var voiceOwner by rememberSaveable { mutableStateOf(owner) }
    val profile = remember(context) { P14ProfileStore(context) }
    var scanPath by rememberSaveable { mutableStateOf<String?>(null) }
    var recordingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var recordingStart by remember { mutableLongStateOf(0L) }
    var recordingElapsedMs by remember { mutableLongStateOf(0L) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }

    val photo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> onSource(uri, "IMAGE", null, photoOwner) }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> onSource(uri, "FILE", null, fileOwner) }
    }
    val scan = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        scanPath?.let { path ->
            if (ok && File(path).length() > 0) onSource(Uri.fromFile(File(path)), "SCAN", null, scanOwner)
        }
        scanPath = null
    }

    fun launchScanCamera() {
        try {
            val target = File(context.filesDir, "p14_r4_scan_${UUID.randomUUID()}.jpg")
            scanPath = target.path
            scan.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target))
        } catch (_: Exception) {
            onError("无法打开系统相机，请检查是否安装了相机应用")
        }
    }

    fun startRecording() {
        var created: MediaRecorder? = null
        try {
            val target = File(context.filesDir, "p14_r4_voice_${UUID.randomUUID()}.m4a")
            @Suppress("DEPRECATION")
            val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            created = next
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioSamplingRate(44_100)
            next.setAudioEncodingBitRate(128_000)
            next.setOutputFile(target.path)
            next.prepare()
            next.start()
            recorder = next
            recordingPath = target.path
            recordingStart = SystemClock.elapsedRealtime()
            recordingElapsedMs = 0L
        } catch (_: Exception) {
            runCatching { created?.release() }
            onError("无法开始录音，请检查麦克风权限")
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) launchScanCamera() else onError("未获得相机权限")
    }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startRecording() else onError("未获得麦克风权限")
    }

    fun stopRecording() {
        val active = recorder ?: return
        val path = recordingPath
        val duration = SystemClock.elapsedRealtime() - recordingStart
        val good = runCatching { active.stop() }.isSuccess
        runCatching { active.release() }
        recorder = null
        recordingElapsedMs = 0L
        if (good && path != null && File(path).length() > 0 && duration >= 300) {
            onSource(Uri.fromFile(File(path)), "VOICE", duration, voiceOwner)
            recordingPath = null
        } else {
            onError("录音未完成；本机源文件仍保留")
        }
    }

    LaunchedEffect(recorder) {
        while (recorder != null) {
            recordingElapsedMs = (SystemClock.elapsedRealtime() - recordingStart).coerceAtLeast(0L)
            delay(250)
        }
    }

    LaunchedEffect(requestVoice, enabled, owner) {
        if (requestVoice && enabled) {
            onVoiceRequestConsumed()
            if (!profile.captureEnabled("voice")) {
                onError("录音入口已在 Profile 中关闭")
            } else if (recorder == null) {
                voiceOwner = owner
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startRecording()
                } else {
                    microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }

    // Finalize before backgrounding or disposal; no background microphone service is started.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && recorder != null) stopRecording()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (recorder != null) stopRecording()
        }
    }

    val photoCap = enabled && profile.captureEnabled("photo")
    val scanCap = enabled && profile.captureEnabled("scan")
    val fileCap = enabled && profile.captureEnabled("file")
    val voiceCap = recorder != null || (enabled && profile.captureEnabled("voice"))

    return P14R4MediaCaptureController(
        isRecording = recorder != null,
        recordingElapsedMs = recordingElapsedMs,
        photoEnabled = photoCap,
        scanEnabled = scanCap,
        fileEnabled = fileCap,
        voiceEnabled = voiceCap,
        pickPhoto = {
            photoOwner = owner
            runCatching { photo.launch(arrayOf("image/*")) }
                .onFailure { onError("没有可用的系统照片选择器") }
        },
        takeScan = {
            scanOwner = owner
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                launchScanCamera()
            } else {
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        },
        pickFile = {
            fileOwner = owner
            runCatching { file.launch(arrayOf("*/*")) }
                .onFailure { onError("没有可用的系统文件选择器") }
        },
        toggleVoice = {
            if (recorder == null) voiceOwner = owner
            if (recorder != null) {
                stopRecording()
            } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startRecording()
            } else {
                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
    )
}

internal fun openP14R4LocalMedia(context: android.content.Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    context.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
}

internal data class P14R4DisplayMedia(
    val id: String,
    val entryId: String?,
    val locator: String?,
    val kind: String,
    val mime: String,
    val name: String,
    val bytes: Long,
    val durationMs: Long?,
    val wanted: Boolean,
    val statusNote: String?,
    val remoteAttachment: P14R4Attachment?,
) {
    val isImage: Boolean get() = kind.equals("IMAGE", true) || kind.equals("SCAN", true) || mime.startsWith("image/", true)
    val isScan: Boolean get() = kind.equals("SCAN", true)
    val isVoice: Boolean get() = kind.equals("VOICE", true) || mime.startsWith("audio/", true)
}

internal fun p14R4CollectMedia(
    owner: String,
    state: P14R4MediaState?,
    remote: List<P14R4Attachment>,
): List<P14R4DisplayMedia> {
    val locals = state?.items.orEmpty().filter {
        (if (owner.startsWith("draft:")) it.draftId == owner.removePrefix("draft:") else it.entryId == owner) &&
            it.phase != "REMOVED" && (it.wanted || it.phase == "BOUND")
    }
    val localIds = state?.items.orEmpty().map { it.id }.toSet()
    val fromLocal = locals.map { item ->
        val note = when {
            !item.wanted -> "待移除"
            item.phase == "CONFLICT" -> "同步冲突"
            item.phase == "BOUND" -> null
            else -> "待同步"
        }
        P14R4DisplayMedia(
            id = item.id,
            entryId = item.entryId,
            locator = item.locator,
            kind = item.kind,
            mime = item.mime,
            name = item.name,
            bytes = item.bytes,
            durationMs = item.durationMs,
            wanted = item.wanted,
            statusNote = note,
            remoteAttachment = null,
        )
    }
    val fromRemote = remote.filter { it.id !in localIds }.map { att ->
        P14R4DisplayMedia(
            id = att.id,
            entryId = owner.takeIf { !it.startsWith("draft:") },
            locator = null,
            kind = att.kind,
            mime = att.mimeType,
            name = att.fileName,
            bytes = att.byteSize,
            durationMs = att.durationMs,
            wanted = true,
            statusNote = null,
            remoteAttachment = att,
        )
    }
    return fromLocal + fromRemote
}

@Composable
internal fun P14R4RecordingBanner(
    elapsedMs: Long,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = p14R4Colors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(p.redSoft)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(p.red))
            Text(
                text = "正在录制 AAC / m4a · ${p14R4FormatDuration(elapsedMs)}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = p.red,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(p.red)
                .clickable(role = Role.Button, onClick = onStop)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text("停止录音", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
    }
}

@Composable
internal fun P14R4QuickAddMediaStrip(
    items: List<P14R4DisplayMedia>,
    enabled: Boolean,
    onOpen: (String, String?, String) -> Unit,
    onRemove: (String?, String, P14R4Attachment?) -> Unit,
) {
    if (items.isEmpty()) return
    val p = p14R4Colors()
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(items, key = { it.id }) { media ->
            if (media.isImage) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.surfaceMuted)
                        .border(1.dp, p.divider, RoundedCornerShape(12.dp))
                        .clickable { onOpen(media.id, media.locator, media.mime) },
                ) {
                    if (media.locator != null) {
                        AsyncImage(
                            model = Uri.parse(media.locator),
                            contentDescription = media.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        P14R4Glyph(
                            icon = P14R4Icon.IMAGE,
                            modifier = Modifier.size(20.dp).align(Alignment.Center),
                            tint = p.ink3,
                        )
                    }
                    if (media.isScan) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(3.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text("扫描", fontSize = 9.sp, color = Color.White, lineHeight = 11.sp)
                        }
                    }
                    if (media.wanted && enabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(3.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.65f))
                                .semantics { contentDescription = "移除附件" }
                                .clickable(role = Role.Button) { onRemove(media.entryId, media.id, media.remoteAttachment) },
                            contentAlignment = Alignment.Center,
                        ) {
                            P14R4Glyph(P14R4Icon.CLOSE, Modifier.size(11.dp), tint = Color.White, strokeWidth = 2.2f)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.surfaceMuted)
                        .clickable { onOpen(media.id, media.locator, media.mime) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    P14R4Glyph(
                        icon = if (media.isVoice) P14R4Icon.MIC else P14R4Icon.FILE,
                        modifier = Modifier.size(14.dp),
                        tint = p.blue,
                    )
                    Text(
                        text = if (media.isVoice && media.durationMs != null) {
                            "语音 ${p14R4FormatDuration(media.durationMs)}"
                        } else {
                            media.name
                        },
                        fontSize = 12.sp,
                        color = p.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 120.dp),
                    )
                    if (media.wanted && enabled) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .semantics { contentDescription = "移除附件" }
                                .clickable(role = Role.Button) { onRemove(media.entryId, media.id, media.remoteAttachment) },
                            contentAlignment = Alignment.Center,
                        ) {
                            P14R4Glyph(P14R4Icon.CLOSE, Modifier.size(11.dp), tint = p.ink3)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun P14R4DetailMediaSection(
    items: List<P14R4DisplayMedia>,
    controller: P14R4MediaCaptureController,
    enabled: Boolean,
    playingAudioId: String?,
    audioProgress: Float,
    onOpen: (String, String?, String) -> Unit,
    onRemove: (String?, String, P14R4Attachment?) -> Unit,
) {
    val p = p14R4Colors()
    val images = items.filter { it.isImage }
    val voices = items.filter { it.isVoice && !it.isImage }
    val files = items.filter { !it.isImage && !it.isVoice }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "附件与素材 (${items.size})",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = p.ink2,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                P14R4MediaActionPill(
                    icon = P14R4Icon.IMAGE,
                    label = "照片",
                    enabled = controller.photoEnabled,
                    active = false,
                    onClick = controller.pickPhoto,
                )
                P14R4MediaActionPill(
                    icon = P14R4Icon.SCAN,
                    label = "扫描",
                    enabled = controller.scanEnabled,
                    active = false,
                    onClick = controller.takeScan,
                )
                P14R4MediaActionPill(
                    icon = P14R4Icon.FILE,
                    label = "文件",
                    enabled = controller.fileEnabled,
                    active = false,
                    onClick = controller.pickFile,
                )
                P14R4MediaActionPill(
                    icon = if (controller.isRecording) P14R4Icon.STOP else P14R4Icon.MIC,
                    label = if (controller.isRecording) "停止录音" else "录音",
                    enabled = controller.voiceEnabled,
                    active = controller.isRecording,
                    onClick = controller.toggleVoice,
                )
            }
        }

        if (controller.isRecording) {
            P14R4RecordingBanner(
                elapsedMs = controller.recordingElapsedMs,
                onStop = controller.toggleVoice,
            )
        }

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.surfaceMuted)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无附件，点击上方 照片 / 扫描 / 文件 / 录音 随时补充素材",
                    fontSize = 12.sp,
                    color = p.ink3,
                )
            }
        }

        if (images.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(images, key = { it.id }) { img ->
                    Box(
                        modifier = Modifier
                            .size(82.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(p.surfaceMuted)
                            .border(1.dp, p.divider, RoundedCornerShape(12.dp))
                            .clickable { onOpen(img.id, img.locator, img.mime) },
                    ) {
                        if (img.locator != null) {
                            AsyncImage(
                                model = Uri.parse(img.locator),
                                contentDescription = img.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(6.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                P14R4Glyph(P14R4Icon.IMAGE, Modifier.size(22.dp), tint = p.ink3)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = img.name,
                                    fontSize = 9.sp,
                                    color = p.ink3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (img.isScan || img.statusNote != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = img.statusNote ?: "扫描",
                                    fontSize = 9.sp,
                                    color = Color.White,
                                    lineHeight = 12.sp,
                                )
                            }
                        }
                        if (img.wanted && enabled) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .semantics { contentDescription = "移除图片" }
                                    .clickable(role = Role.Button) {
                                        onRemove(img.entryId, img.id, img.remoteAttachment)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                P14R4Glyph(P14R4Icon.CLOSE, Modifier.size(11.dp), tint = Color.White, strokeWidth = 2.2f)
                            }
                        }
                    }
                }
            }
        }

        if (voices.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                voices.forEach { voice ->
                    val isPlaying = playingAudioId == voice.id
                    val fraction = if (isPlaying) audioProgress.coerceIn(0f, 1f) else 0f
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.surfaceMuted)
                            .clickable { onOpen(voice.id, voice.locator, voice.mime) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(p.blue),
                            contentAlignment = Alignment.Center,
                        ) {
                            P14R4Glyph(
                                icon = if (isPlaying) P14R4Icon.PAUSE else P14R4Icon.PLAY,
                                modifier = Modifier.size(16.dp),
                                tint = Color.White,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = voice.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                val meta = buildList {
                                    voice.durationMs?.let { add(p14R4FormatDuration(it)) }
                                    voice.statusNote?.let { add(it) }
                                }.joinToString(" · ")
                                if (meta.isNotEmpty()) {
                                    Text(
                                        text = meta,
                                        fontSize = 11.sp,
                                        color = if (voice.statusNote != null) p.amber else p.ink3,
                                        modifier = Modifier.padding(start = 8.dp),
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(p.divider),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(if (isPlaying) fraction.coerceAtLeast(0.06f) else 0f)
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(p.blue),
                                )
                            }
                        }
                        if (voice.wanted && enabled) {
                            P14R4IconButton(
                                icon = P14R4Icon.CLOSE,
                                contentDescription = "移除录音",
                                onClick = { onRemove(voice.entryId, voice.id, voice.remoteAttachment) },
                                tint = p.ink3,
                                iconSize = 15.dp,
                            )
                        }
                    }
                }
            }
        }

        if (files.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                files.forEach { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.surfaceMuted)
                            .clickable { onOpen(file.id, file.locator, file.mime) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.blueSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            P14R4Glyph(P14R4Icon.FILE, Modifier.size(18.dp), tint = p.blue)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = buildList {
                                if (file.bytes > 0) add(p14R4FormatBytes(file.bytes))
                                add(file.statusNote ?: "点击查看")
                            }.joinToString(" · ")
                            Text(
                                text = sub,
                                fontSize = 11.sp,
                                color = if (file.statusNote != null) p.amber else p.ink3,
                            )
                        }
                        if (file.wanted && enabled) {
                            P14R4IconButton(
                                icon = P14R4Icon.CLOSE,
                                contentDescription = "移除文件",
                                onClick = { onRemove(file.entryId, file.id, file.remoteAttachment) },
                                tint = p.ink3,
                                iconSize = 15.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun P14R4MediaActionPill(
    icon: P14R4Icon,
    label: String,
    enabled: Boolean,
    active: Boolean,
    onClick: () -> Unit,
) {
    val p = p14R4Colors()
    val bg = when {
        active -> p.redSoft
        else -> p.surfaceMuted
    }
    val tint = when {
        active -> p.red
        enabled -> p.ink2
        else -> p.ink3.copy(alpha = 0.4f)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        P14R4Glyph(icon = icon, modifier = Modifier.size(13.dp), tint = tint)
        Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = tint)
    }
}
