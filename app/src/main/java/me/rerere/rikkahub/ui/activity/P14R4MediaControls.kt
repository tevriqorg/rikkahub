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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import me.rerere.rikkahub.data.remote.p14.P14R4Attachment
import me.rerere.rikkahub.data.remote.p14.P14R4MediaState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/** System photo/file pickers, system camera scan and native AAC/m4a. No conversation required. */
@Composable
internal fun P14R4MediaControls(owner: String, enabled: Boolean, compact: Boolean = false, requestVoice: Boolean = false, onVoiceRequestConsumed: () -> Unit = {}, onSource: (Uri, String, Long?, String) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    var photoOwner by rememberSaveable { mutableStateOf(owner) }
    var fileOwner by rememberSaveable { mutableStateOf(owner) }
    var scanOwner by rememberSaveable { mutableStateOf(owner) }
    var voiceOwner by rememberSaveable { mutableStateOf(owner) }
    val profile = remember { me.rerere.rikkahub.data.remote.p14.P14ProfileStore(context) }
    var scanPath by rememberSaveable { mutableStateOf<String?>(null) }
    var recordingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var recordingStart by remember { mutableLongStateOf(0L) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> onSource(uri, "IMAGE", null, photoOwner) } }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> onSource(uri, "FILE", null, fileOwner) } }
    val scan = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        scanPath?.let { path -> if (ok && File(path).length() > 0) onSource(Uri.fromFile(File(path)), "SCAN", null, scanOwner) }
        scanPath = null
    }
    fun takeScan() {
        try {
            val target = File(context.filesDir, "p14_r4_scan_${UUID.randomUUID()}.jpg")
            scanPath = target.path
            scan.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target))
        } catch (_: Exception) { onError("无法打开系统相机，请检查是否安装了相机应用") }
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
            next.prepare(); next.start()
            recorder = next; recordingPath = target.path; recordingStart = SystemClock.elapsedRealtime()
        } catch (_: Exception) { runCatching { created?.release() }; onError("无法开始录音，请检查麦克风权限") }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) takeScan() else onError("未获得相机权限") }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startRecording() else onError("未获得麦克风权限") }
    fun stopRecording() {
        val active = recorder ?: return
        val path = recordingPath
        val duration = SystemClock.elapsedRealtime() - recordingStart
        val good = runCatching { active.stop() }.isSuccess
        runCatching { active.release() }; recorder = null
        if (good && path != null && File(path).length() > 0 && duration >= 300) {
            onSource(Uri.fromFile(File(path)), "VOICE", duration, voiceOwner)
            recordingPath = null
        } else onError("录音未完成；本机源文件仍保留")
    }
    LaunchedEffect(requestVoice, enabled, owner) {
        if (requestVoice && enabled) {
            onVoiceRequestConsumed()
            if (!profile.captureEnabled("voice")) onError("录音入口已在 Profile 中关闭")
            else if (recorder == null) {
                voiceOwner = owner
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
    // Finalize before backgrounding or disposal; no background microphone service is started.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && recorder != null) stopRecording() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); if (recorder != null) stopRecording() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = enabled && profile.captureEnabled("photo"), onClick = { photoOwner = owner; runCatching { photo.launch(arrayOf("image/*")) }.onFailure { onError("没有可用的系统照片选择器") } }) { Text("照片") }
            TextButton(enabled = enabled && profile.captureEnabled("scan"), onClick = {
                scanOwner = owner
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) takeScan()
                else cameraPermission.launch(Manifest.permission.CAMERA)
            }) { Text("扫描") }
            TextButton(enabled = enabled && profile.captureEnabled("file"), onClick = { fileOwner = owner; runCatching { file.launch(arrayOf("*/*")) }.onFailure { onError("没有可用的系统文件选择器") } }) { Text("文件") }
            TextButton(enabled = recorder != null || (enabled && profile.captureEnabled("voice")), onClick = {
                if (recorder == null) voiceOwner = owner
                if (recorder != null) stopRecording()
                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text(if (recorder == null) "录音" else "停止录音") }
        }
        if (recorder != null) Text("正在录制 AAC / m4a", style = MaterialTheme.typography.labelSmall)
        if (!compact) Text("照片和文件使用系统选择器；扫描使用系统相机拍摄，暂不自动裁边。不可用入口可在 Profile 中启用。", style = MaterialTheme.typography.labelSmall)
    }
}

internal fun openP14R4LocalMedia(context: android.content.Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

@Composable
internal fun P14R4MediaSection(
    owner: String, state: P14R4MediaState?, remote: List<P14R4Attachment>, enabled: Boolean, compact: Boolean,
    requestVoice: Boolean = false, onVoiceRequestConsumed: () -> Unit = {},
    onSource: (Uri, String, Long?, String) -> Unit, onError: (String) -> Unit,
    onOpen: (String, String?, String) -> Unit, onRemove: (String?, String, P14R4Attachment?) -> Unit,
) {
    P14R4MediaControls(owner = owner, enabled = enabled, compact = compact, requestVoice = requestVoice, onVoiceRequestConsumed = onVoiceRequestConsumed, onSource = onSource, onError = onError)
    val locals = state?.items.orEmpty().filter {
        (if (owner.startsWith("draft:")) it.draftId == owner.removePrefix("draft:") else it.entryId == owner) &&
            it.phase != "REMOVED" && (it.wanted || it.phase == "BOUND")
    }
    val remaining = remote.filter { server -> state?.items.orEmpty().none { it.id == server.id } }
    Column(Modifier.fillMaxWidth().heightIn(max = if (compact || (locals.isEmpty() && remaining.isEmpty())) 0.dp else 150.dp)) {
        LazyColumn {
            items(locals, key = { it.id }) { attachment ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { onOpen(attachment.id, attachment.locator, attachment.mime) }, modifier = Modifier.weight(1f)) {
                        Text(attachment.name + if (!attachment.wanted) " · 待移除" else if (attachment.phase == "BOUND") "" else " · 本机草稿/${attachment.phase}", maxLines = 2)
                    }
                    TextButton(enabled = attachment.wanted && enabled, onClick = { onRemove(attachment.entryId, attachment.id, null) }) { Text("移除") }
                }
            }
            items(remaining, key = { "remote-${it.id}" }) { attachment ->
                Row(Modifier.fillMaxWidth()) {
                    TextButton(onClick = { onOpen(attachment.id, null, attachment.mimeType) }, modifier = Modifier.weight(1f)) { Text(attachment.fileName, maxLines = 2) }
                    TextButton(enabled = enabled, onClick = { onRemove(owner, attachment.id, attachment) }) { Text("移除") }
                }
            }
        }
    }
}
