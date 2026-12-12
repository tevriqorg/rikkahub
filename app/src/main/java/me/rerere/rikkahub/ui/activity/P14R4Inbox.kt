package me.rerere.rikkahub.ui.activity

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.remote.p14.*
import okhttp3.OkHttpClient
import java.util.UUID
import java.io.File
import android.net.Uri
import android.media.MediaPlayer
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage

/** R4 vertical slice at the existing P14 inbox entry point; old Capture and native chat remain shared. */
@Composable
internal fun P14R4Inbox(connection: P14RuntimeConnection, onChat: (String) -> Unit, onAi: () -> Unit, onLocalRecords: () -> Unit, onBack: () -> Unit, initialBucket: String? = null) {
    val context = LocalContext.current
    val bodyPreview by rememberP14R4BodyPreview()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val scope = rememberCoroutineScope()
    val store = remember(connection) { P14R4EntryStore.open(context, connection) }
    val api = remember(connection) { P14R4EntryApi(OkHttpClient(), connection.baseUrl, connection.bearerToken) }
    val replay = remember(connection) { P14R4EntryReplay(store, api::replay, api::entry) }
    val mediaStore = remember(connection) { P14R4MediaStore.open(context, connection) }
    val replayWakeups = remember(connection) { Channel<Unit>(Channel.CONFLATED) }
    var mediaState by remember(connection) { mutableStateOf<P14R4MediaState?>(null) }
    var quickAdd by rememberSaveable { mutableStateOf(false) }
    var quickVoice by rememberSaveable { mutableStateOf(false) }
    // Capture/permission feedback belongs to Quick Add, not the polling sync status.
    var quickCaptureFeedback by rememberSaveable { mutableStateOf<String?>(null) }
    fun openQuickAdd(voice: Boolean = false) {
        quickCaptureFeedback = null
        quickVoice = voice
        quickAdd = true
    }
    fun closeQuickAdd() {
        quickVoice = false
        quickCaptureFeedback = null
        quickAdd = false
    }
    var selection by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var quickText by rememberSaveable { mutableStateOf<String?>(null) }
    var importsPending by remember { mutableIntStateOf(0) }
    var previewImage by remember { mutableStateOf<File?>(null) }
    var audioPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(Unit) { onDispose { audioPlayer?.release() } }
    var rows by remember(connection) { mutableStateOf(emptyList<P14R4LocalEntry>()) }
    val writer = remember(connection) { P14R4EditWriter.forConnection(connection) }
    var unsavedId by rememberSaveable { mutableStateOf<String?>(null) }
    var unsavedTitle by rememberSaveable { mutableStateOf("") }
    var unsavedBody by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var bucket by rememberSaveable { mutableStateOf(initialBucket?.takeIf { it in setOf("inbox", "archive", "trash") } ?: "inbox") }
    val bucketRequest by P14EntryBucketRequest.pending.collectAsState()
    var listMenu by remember { mutableStateOf(false) }
    var entryMenu by remember { mutableStateOf(false) }
    var subtaskDialog by rememberSaveable { mutableStateOf(false) }
    var tagDialog by rememberSaveable { mutableStateOf(false) }
    var manualTagText by rememberSaveable { mutableStateOf("") }
    var newSubtask by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    suspend fun sync() {
        try {
            writer.awaitPersisted()
            withContext(Dispatchers.IO) {
            store.flushTags(api::patchTags)
            store.flush(api::patch)
            mediaStore.flush(api, store::ingest)
            if (store.needsDirectory()) {
                var offset = 0
                do {
                    val page = api.listEntries(offset, allStates = true)
                    require(!page.hasMore || page.items.isNotEmpty())
                    page.items.forEach(store::ingest)
                    offset += page.items.size
                } while (page.hasMore)
                store.markDirectoryLoaded()
            }
            replay.catchUp()
            selected?.let { store.ingest(api.entry(it)) }
            }
            status = null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { status = "暂时无法同步，本机修改已保留" }
        rows = withContext(Dispatchers.IO) { runCatching { store.entries() }.getOrDefault(rows) }
        mediaState = withContext(Dispatchers.IO) { runCatching { mediaStore.state() }.getOrNull() }
    }
    // The existing WorkManager path also drains the same durable queue after process restart.
    LaunchedEffect(connection) {
        // Restore acknowledged local content before waiting for any network request.
        rows = withContext(Dispatchers.IO) { runCatching { store.entries() }.getOrDefault(emptyList()) }
        mediaState = withContext(Dispatchers.IO) { runCatching { mediaStore.state() }.getOrNull() }
        while (isActive) {
            sync()
            // HTTP polling also catches changes after a dropped or rejected socket.
            withTimeoutOrNull(5_000) { replayWakeups.receive() }
        }
    }
    LaunchedEffect(connection) {
        var backoff = 500L
        while (isActive) {
            try {
                val after = withContext(Dispatchers.IO) { store.replayCursor() }
                api.liveWakeups(after).collect {
                    replayWakeups.trySend(Unit)
                    backoff = 500L
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Foreground HTTP replay remains available. */ }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(8_000L)
        }
    }
    val item = rows.firstOrNull { it.server.id == selected }?.let {
        if (unsavedId == it.server.id) it.copy(draftTitle = unsavedTitle, draftBody = unsavedBody) else it
    }
    LaunchedEffect(selected, item?.draftTitle, item?.draftBody) {
        if (item?.dirty == true && !item.conflict) {
            delay(600)
            P14RemoteWork.enqueue(context)
            sync()
        }
    }
    fun navigate(action: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (unsavedId != null) {
                    val id = unsavedId!!; val title = unsavedTitle; val body = unsavedBody
                    writer.submit { store.edit(id, title, body) }.await()
                    unsavedId = null
                }
                quickText?.let { text -> writer.submit { mediaStore.text(text) }.await(); quickText = null }
                writer.awaitPersisted()
                P14RemoteWork.enqueue(context)
                action()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "本机写入失败，草稿仍保留在页面，请重试后退出" }
            finally { busy = false }
        }
    }
    fun updateEntry(id: String, onPersisted: () -> Unit = {}, transform: (P14R4LocalEntry) -> P14R4LocalEntry) {
        if (busy) return
        busy = true
        val write = writer.submit { store.update(id, transform) }
        scope.launch {
            try {
                write.await()
                onPersisted()
                rows = withContext(Dispatchers.IO) { store.entries() }
                P14RemoteWork.enqueue(context)
                sync()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "未能保存本机修改，请重试" }
            finally { busy = false }
        }
    }
    fun batch(action: P14R4BatchAction) {
        if (busy || selection.isEmpty()) return
        busy = true
        val ids = selection.toSet()
        val completion = writer.submit {
            // Each item is durably accepted independently; a failure retains selection for retry.
            val candidates = store.entries().filter { it.server.id in ids }
            check(candidates.size == ids.size && candidates.none { it.conflict || it.trashed })
            for (id in ids) store.update(id) { current ->
                p14R4BatchEntry(current, action)
            }
            check(store.entries().filter { it.server.id in ids }.all { row ->
                !row.conflict && when (action) {
                    P14R4BatchAction.COMPLETE -> row.completed
                    P14R4BatchAction.ARCHIVE -> row.archived
                    P14R4BatchAction.TRASH -> row.trashed
                }
            })
            P14RemoteWork.enqueue(context)
        }
        scope.launch {
            try { completion.await(); selection = emptyList(); sync() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "部分整理可能已保存在本机；选择已保留，请检查后重试" }
            finally { rows = withContext(Dispatchers.IO) { store.entries() }; busy = false }
        }
    }
    fun updateDueDate(id: String, due: String?) {
        // A result from the system picker must not be dropped because a sync is in progress.
        val completion = writer.submit {
            store.editDueDate(id, due)
            P14RemoteWork.enqueue(context)
        }
        scope.launch {
            try {
                completion.await()
                rows = withContext(Dispatchers.IO) { store.entries() }
                sync()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "未能保存截止日期，请重试" }
        }
    }
    fun leave() { navigate { selected = null; subtaskDialog = false; tagDialog = false; newSubtask = "" } }
    LaunchedEffect(bucketRequest, busy) {
        val requested = bucketRequest ?: return@LaunchedEffect
        if (!busy && requested in setOf("inbox", "archive", "trash")) navigate {
            selected = null
            selection = emptyList()
            tag = null
            bucket = requested
            P14EntryBucketRequest.pending.value = null
        }
    }
    fun importMedia(uri: Uri, kind: String, duration: Long?, owner: String) {
        importsPending++
        val completion = writer.submit {
            val capability = when (kind) { "IMAGE" -> "photo"; "SCAN" -> "scan"; "VOICE" -> "voice"; else -> "file" }
            check(P14ProfileStore(context).captureEnabled(capability)) { "Profile disabled $capability" }
            val source = P14CaptureDraftStore(context, "p14_r4_media_sources").import(uri, scan = kind == "SCAN", voiceDurationMs = duration)
            val file = File(java.net.URI(source.locator))
            require(file.length() in 1..(2L * 1024 * 1024 * 1024))
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val buffer = ByteArray(1024 * 1024); while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) } }
            mediaStore.add(P14R4MediaItem(
                entryId = owner.takeIf { !it.startsWith("draft:") },
                draftId = owner.takeIf { it.startsWith("draft:") }?.removePrefix("draft:"),
                locator = source.locator, kind = kind, mime = source.mime,
                name = if (kind == "VOICE") "recording-${UUID.randomUUID()}.m4a" else source.originalName.takeIf { it.isNotBlank() && it !in setOf(".", "..") } ?: "attachment",
                bytes = file.length(), sha256 = digest.digest().joinToString("") { "%02x".format(it) }, durationMs = duration,
            ))
            P14RemoteWork.enqueue(context)
        }
        scope.launch {
            try { completion.await(); mediaState = withContext(Dispatchers.IO) { mediaStore.state() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "附件未写入队列、未提交服务器，请重新选择或重试" }
            finally { importsPending-- }
        }
    }
    fun openMedia(id: String, locator: String?, mime: String) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    locator?.let { File(java.net.URI(it)) }?.takeIf { it.isFile }
                        ?: api.download(id, File(context.cacheDir, "p14_r4_preview_${UUID.randomUUID()}"))
                }
                when {
                    mime.startsWith("image/") -> previewImage = file
                    mime.startsWith("audio/") -> {
                        audioPlayer?.release()
                        val player = MediaPlayer()
                        audioPlayer = player
                        player.setDataSource(file.path)
                        player.setOnPreparedListener { it.start() }
                        player.setOnCompletionListener { it.release(); if (audioPlayer == it) audioPlayer = null }
                        player.setOnErrorListener { failed, _, _ -> failed.release(); if (audioPlayer == failed) audioPlayer = null; status = "音频无法播放，本机文件仍保留"; true }
                        player.prepareAsync()
                    }
                    else -> openP14R4LocalMedia(context, file, mime)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "暂时无法打开附件；未删除本机资料" }
        }
    }
    fun removeMedia(entryId: String?, id: String, attachment: P14R4Attachment? = null) {
        val completion = writer.submit {
            if (attachment != null && entryId != null) mediaStore.removeRemote(entryId, attachment) else mediaStore.remove(id)
            P14RemoteWork.enqueue(context)
        }
        scope.launch {
            try { completion.await(); mediaState = withContext(Dispatchers.IO) { mediaStore.state() }; sync() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "移除未同步，本机资料仍保留" }
        }
    }
    if (previewImage != null) Dialog(onDismissRequest = { previewImage = null }) {
        Surface { Column { AsyncImage(model = previewImage, contentDescription = "附件图片预览", modifier = Modifier.fillMaxWidth().height(320.dp)); TextButton(onClick = { previewImage = null }) { Text("关闭") } } }
    }
    BackHandler { if (selection.isNotEmpty()) selection = emptyList() else if (quickAdd) navigate { closeQuickAdd() } else if (selected != null) leave() else navigate(onBack) }
    Column(Modifier.fillMaxSize().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val pendingEntry = mediaState?.creates?.firstOrNull { it.id == selected }
        if (quickAdd) {
            TextButton(onClick = { navigate { closeQuickAdd() } }) { Text("返回收集箱") }
            Text("Quick Add", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(enabled = !busy && mediaState != null, value = quickText ?: mediaState?.draftText.orEmpty(), onValueChange = { value ->
                quickText = value
                mediaState = mediaState?.copy(draftText = value)
                val completion = writer.submit { mediaStore.text(value) }
                scope.launch {
                    try { completion.await(); mediaState = withContext(Dispatchers.IO) { mediaStore.state() }; if (quickText == value) quickText = null }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { status = "草稿写入失败，请保留页面并重试" }
                }
            }, label = { Text("记录内容") }, modifier = Modifier.fillMaxWidth().weight(1f))
            mediaState?.let { P14R4MediaSection(owner = "draft:${it.draftId}", state = mediaState, remote = emptyList(), enabled = !busy && mediaState != null, compact = keyboardVisible, requestVoice = quickVoice, onVoiceRequestConsumed = { quickVoice = false }, onSource = ::importMedia, onError = { quickCaptureFeedback = it }, onOpen = ::openMedia, onRemove = ::removeMedia) }
            quickCaptureFeedback?.let { message ->
                Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error)
            }
            Button(enabled = !busy && importsPending == 0 && mediaState != null && ((quickText ?: mediaState?.draftText.orEmpty()).isNotBlank() || mediaState?.items.orEmpty().any { it.draftId == mediaState?.draftId && it.wanted }), onClick = {
                if (busy || importsPending > 0) return@Button
                busy = true
                scope.launch {
                    try {
                        quickText?.let { text -> writer.submit { mediaStore.text(text) }.await(); quickText = null }
                        writer.awaitPersisted()
                        writer.submit { mediaStore.accept(); P14RemoteWork.enqueue(context) }.await()
                        closeQuickAdd()
                        sync()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { status = "记录未提交，本机草稿已保留" }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("保存到收集箱") }
        } else if (item == null && pendingEntry != null) {
            TextButton(onClick = { leave() }) { Text("返回收集箱") }
            Text(pendingEntry.title, style = MaterialTheme.typography.titleLarge)
            Text(pendingEntry.body, modifier = Modifier.weight(1f))
            Text(if (pendingEntry.conflict) "提交冲突，本机内容保留" else "已保存在本机，等待同步")
            P14R4MediaSection(owner = pendingEntry.id, state = mediaState, remote = emptyList(), enabled = !busy && mediaState != null, compact = keyboardVisible, onSource = ::importMedia, onError = { status = it }, onOpen = ::openMedia, onRemove = ::removeMedia)
        } else if (item == null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { navigate { P14WorkspaceNavigation.openNativeDrawer(context) } }) { Text("≡ 会话") }
                Text("收集箱", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = { navigate(onLocalRecords) }) { Text("本机记录与草稿") }
            }
            val visibleRows = rows.filter { row ->
                when (bucket) {
                    "trash" -> row.trashed
                    "archive" -> row.archived && !row.trashed
                    else -> !row.archived && !row.trashed
                }
            }
            Box {
                TextButton(onClick = { listMenu = true }) {
                    Text(tag?.let { "#$it" } ?: when (bucket) {
                        "trash" -> "回收站"
                        "archive" -> "已归档"
                        else -> "标签与归档"
                    })
                }
                DropdownMenu(expanded = listMenu, onDismissRequest = { listMenu = false }) {
                    listOf("inbox" to "收集箱", "archive" to "已归档", "trash" to "回收站").forEach { (key, name) ->
                        DropdownMenuItem(text = { Text(name) }, onClick = { bucket = key; tag = null; selection = emptyList(); listMenu = false })
                    }
                    if (tag != null) DropdownMenuItem(text = { Text("清除标签筛选") }, onClick = { tag = null; listMenu = false })
                    visibleRows.flatMap { it.effectiveTags }.map { it.name }.distinct().sorted().forEach { name ->
                        DropdownMenuItem(text = { Text("#$name") }, onClick = { tag = name; selection = emptyList(); listMenu = false })
                    }
                }
            }
            if (selection.isNotEmpty()) {
                Text("已选 ${selection.size} 项")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !busy, onClick = { batch(P14R4BatchAction.COMPLETE) }) { Text("批量完成") }
                    TextButton(enabled = !busy, onClick = { batch(P14R4BatchAction.ARCHIVE) }) { Text("批量归档") }
                    TextButton(enabled = !busy, onClick = { batch(P14R4BatchAction.TRASH) }) { Text("批量移到回收站") }
                    TextButton(onClick = { selection = emptyList() }) { Text("取消选择") }
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                if (bucket == "inbox" && tag == null) {
                    items(mediaState?.creates.orEmpty(), key = { "pending-${it.id}" }) { pending ->
                        TextButton(onClick = { selected = pending.id }) { Text(pending.title + " · 待同步") }
                    }
                }
                items(visibleRows.filter { row -> tag == null || row.effectiveTags.any { it.name == tag } }.sortedByDescending { it.pinned }, key = { it.server.id }) { row ->
                    P14R4EntryRow(row, bodyPreview, enabled = !busy && !row.conflict && !row.trashed,
                        selecting = selection.isNotEmpty(), selected = row.server.id in selection,
                        onOpen = { selected = row.server.id },
                        onSelect = { selection = if (row.server.id in selection) selection - row.server.id else selection + row.server.id },
                        onPin = { updateEntry(row.server.id) { it.copy(pinned = !it.pinned) } },
                        onComplete = { done -> updateEntry(row.server.id) { it.copy(completed = done) } },
                        onTags = {
                            selected = row.server.id
                            if (row.manualTags.none { '\n' in it || '\r' in it }) {
                                manualTagText = row.manualTags.joinToString("\n"); tagDialog = true
                            } else status = "已有跨行标签，本机没有改动"
                        },
                        onArchive = { updateEntry(row.server.id) { it.copy(archived = !it.archived) } },
                        onTrash = { updateEntry(row.server.id) { it.copy(trashed = true, pinned = false) } },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { navigate { P14WorkspaceNavigation.openNativeSettings(context) } }) { Text("设置") }
                Spacer(Modifier.weight(1f))
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                    Box(Modifier.testTag("p14-r4-add").combinedClickable(
                        enabled = mediaState != null && !busy,
                        onClick = { openQuickAdd() },
                        onLongClick = { openQuickAdd(voice = true) },
                        onLongClickLabel = "语音速记",
                    ).padding(horizontal = 20.dp, vertical = 16.dp)) { Text("添加记录") }
                }
            }
            P14WorkspaceTabs(aiSelected = false, onInbox = {}, onAi = { navigate(onAi) })
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { leave() }) { Text("返回收集箱") }
                Box {
                    TextButton(enabled = !busy && !item.conflict, onClick = { entryMenu = true }) { Text("更多") }
                    DropdownMenu(expanded = entryMenu, onDismissRequest = { entryMenu = false }) {
                        if (item.trashed) {
                            DropdownMenuItem(text = { Text("恢复记录") }, onClick = {
                                entryMenu = false; updateEntry(item.server.id) { it.copy(trashed = false) }
                            })
                        } else {
                            DropdownMenuItem(text = { Text(if (item.completed) "取消完成" else "标记完成") }, onClick = {
                                entryMenu = false; updateEntry(item.server.id) { it.copy(completed = !item.completed) }
                            })
                            DropdownMenuItem(text = { Text(if (item.pinned) "取消置顶" else "置顶") }, onClick = {
                                entryMenu = false; updateEntry(item.server.id) { it.copy(pinned = !item.pinned) }
                            })
                            DropdownMenuItem(text = { Text(if (item.archived) "取消归档" else "归档") }, onClick = {
                                entryMenu = false; updateEntry(item.server.id) { it.copy(archived = !item.archived) }
                            })
                            DropdownMenuItem(text = { Text("编辑标签") }, onClick = {
                                entryMenu = false
                                if (item.manualTags.any { '\n' in it || '\r' in it }) {
                                    status = "已有跨行标签，本机没有改动"
                                } else {
                                    manualTagText = item.manualTags.joinToString("\n")
                                    tagDialog = true
                                }
                            })
                            DropdownMenuItem(text = { Text("子任务（${item.subtasks.count { it.done }}/${item.subtasks.size}）") }, onClick = {
                                entryMenu = false; subtaskDialog = true
                            })
                            DropdownMenuItem(text = { Text("移到回收站") }, onClick = {
                                entryMenu = false; updateEntry(item.server.id) { it.copy(trashed = true, pinned = false) }
                            })
                        }
                    }
                }
            }
            if (tagDialog && !item.trashed) {
                val manual = runCatching { p14R4ManualTags(manualTagText) }.getOrNull()
                AlertDialog(
                    onDismissRequest = { if (!busy) tagDialog = false },
                    title = { Text("编辑标签") },
                    text = {
                        Column {
                            val ai = item.server.tags.filter { it.source == "ai" }
                            if (ai.isNotEmpty()) Text("AI 标签：" + ai.joinToString(" ") { "#${it.name}" })
                            OutlinedTextField(
                                value = manualTagText,
                                onValueChange = { manualTagText = it.take(8192) },
                                label = { Text("手动标签，每行一个") },
                                maxLines = 5,
                                isError = manual == null,
                            )
                            if (manual == null) Text("最多 32 个标签，每个最多 64 个字符")
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = !busy && !item.conflict && manual != null, onClick = {
                            val tags = manual ?: return@TextButton
                            updateEntry(item.server.id, onPersisted = { tagDialog = false }) {
                                it.copy(manualTags = tags, tagGuardUnavailable = false)
                            }
                        }) { Text("应用") }
                    },
                    dismissButton = { TextButton(enabled = !busy, onClick = { tagDialog = false }) { Text("取消") } },
                )
            }
            if (subtaskDialog && !item.trashed) AlertDialog(
                onDismissRequest = { subtaskDialog = false },
                title = { Text("子任务") },
                text = {
                    Column {
                        LazyColumn(Modifier.heightIn(max = 230.dp)) {
                            items(item.subtasks, key = { it.id }) { task ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(checked = task.done, enabled = !busy && !item.conflict, onCheckedChange = { done ->
                                        updateEntry(item.server.id) { current ->
                                            current.copy(subtasks = current.subtasks.map { if (it.id == task.id) it.copy(done = done) else it })
                                        }
                                    })
                                    Text(task.text, modifier = Modifier.weight(1f))
                                    TextButton(enabled = !busy && !item.conflict, onClick = {
                                        updateEntry(item.server.id) { current -> current.copy(subtasks = current.subtasks.filterNot { it.id == task.id }) }
                                    }) { Text("移除") }
                                }
                            }
                        }
                        OutlinedTextField(value = newSubtask, onValueChange = { newSubtask = it.take(500) }, singleLine = true, label = { Text("新子任务") })
                        TextButton(enabled = !busy && !item.conflict && newSubtask.isNotBlank() && item.subtasks.size < 200, onClick = {
                            val text = newSubtask.trim()
                            updateEntry(item.server.id, onPersisted = { if (newSubtask.trim() == text) newSubtask = "" }) { current ->
                                current.copy(subtasks = current.subtasks + P14R4Subtask(
                                    UUID.randomUUID().toString(), text, order = (current.subtasks.maxOfOrNull { it.order } ?: -1) + 1,
                                ))
                            }
                        }) { Text("添加") }
                    }
                },
                confirmButton = { TextButton(onClick = { subtaskDialog = false }) { Text("关闭") } },
            )
            fun edit(title: String, body: String) {
                unsavedId = item.server.id; unsavedTitle = title; unsavedBody = body
                rows = rows.map { if (it.server.id == item.server.id) it.copy(draftTitle = title, draftBody = body) else it }
                val completion = writer.submit { store.edit(item.server.id, title, body) }
                scope.launch {
                    try {
                        completion.await()
                        if (unsavedId == item.server.id && unsavedTitle == title && unsavedBody == body) unsavedId = null
                        P14RemoteWork.enqueue(context)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { status = "本机写入失败，请保留页面内容并重试" }
                }
            }
            OutlinedTextField(enabled = !busy && !item.trashed, value = item.draftTitle, onValueChange = { edit(it, item.draftBody) }, label = { Text("标题") }, modifier = Modifier.fillMaxWidth())
            P14R4DueDateControl(item.dueAt, !busy && !item.conflict && !item.trashed) { due ->
                updateDueDate(item.server.id, due)
            }
            OutlinedTextField(enabled = !busy && !item.trashed, value = item.draftBody, onValueChange = { edit(item.draftTitle, it) }, label = { Text("正文") }, modifier = Modifier.fillMaxWidth().weight(1f))
            P14R4MediaSection(owner = item.server.id, state = mediaState, remote = item.server.attachments, enabled = !busy && mediaState != null && !item.trashed, compact = keyboardVisible, onSource = ::importMedia, onError = { status = it }, onOpen = ::openMedia, onRemove = ::removeMedia)
            if (item.effectiveTags.isNotEmpty()) Text(item.effectiveTags.joinToString(" ") { "#${it.name}" })
            if (item.tagGuardUnavailable && item.tagsDirty) Text("服务器暂不支持安全保存标签；本机修改已保留")
            if (item.conflict) Text("其他设备已修改此记录。本机草稿已保留，未覆盖云端。", color = MaterialTheme.colorScheme.error)
            if (!keyboardVisible) Button(enabled = !busy && !item.conflict && !item.trashed, onClick = {
                busy = true
                scope.launch {
                    try {
                        writer.awaitPersisted()
                        check(unsavedId == null) { "Draft is not durable" }
                        val current = withContext(Dispatchers.IO) {
                            store.flushTags(api::patchTags)
                            store.flush(api::patch)
                            store.entries().first { it.server.id == item.server.id }
                        }
                        check(!current.entryDirty && current.pending == null && !current.conflict)
                        val id = current.server.conversationId ?: api.bindConversation(current.server.id, UUID.randomUUID().toString())
                        P14RemoteWork.enqueue(context)
                        onChat(id)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { status = "暂时无法打开对话，草稿已保留" }
                    finally { busy = false; rows = withContext(Dispatchers.IO) { store.entries() } }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (item.server.conversationId == null) "开始和 AI 聊" else "继续和 AI 聊") }
        }
        if (importsPending > 0) Text("正在保存附件到本机…")
        if (unsavedId != null || quickText != null) Text("正在保存本机草稿…")
        status?.let { Text(it) }
        TextButton(onClick = { scope.launch { sync() } }) { Text("重试同步") }
    }
}
