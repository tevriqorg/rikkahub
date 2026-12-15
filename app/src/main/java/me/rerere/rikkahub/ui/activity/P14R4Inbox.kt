package me.rerere.rikkahub.ui.activity

import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.data.remote.p14.P14CaptureDraftStore
import me.rerere.rikkahub.data.remote.p14.P14ChatOpenFailure
import me.rerere.rikkahub.data.remote.p14.P14R4HttpFailure
import me.rerere.rikkahub.data.remote.p14.P14ProfileStore
import me.rerere.rikkahub.data.remote.p14.P14R4Attachment
import me.rerere.rikkahub.data.remote.p14.P14R4BatchAction
import me.rerere.rikkahub.data.remote.p14.P14R4EditWriter
import me.rerere.rikkahub.data.remote.p14.P14R4EntryApi
import me.rerere.rikkahub.data.remote.p14.P14R4EntryReplay
import me.rerere.rikkahub.data.remote.p14.P14R4EntryStore
import me.rerere.rikkahub.data.remote.p14.P14R4LocalEntry
import me.rerere.rikkahub.data.remote.p14.P14R4MediaItem
import me.rerere.rikkahub.data.remote.p14.P14R4MediaState
import me.rerere.rikkahub.data.remote.p14.P14R4MediaStore
import me.rerere.rikkahub.data.remote.p14.P14RemoteWork
import me.rerere.rikkahub.data.remote.p14.P14RuntimeConnection
import me.rerere.rikkahub.data.remote.p14.p14R4BatchEntry
import me.rerere.rikkahub.data.remote.p14.p14R4OutboxSummary
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID

/** R4 TickTick-style unified inbox backed by durable local stores, FIFO edit writer, and WebSocket/HTTP replay. */
@Composable
internal fun P14R4Inbox(
    connection: P14RuntimeConnection,
    onChat: suspend (String) -> Unit,
    onAi: () -> Unit,
    onLocalRecords: () -> Unit,
    onBack: () -> Unit,
    initialBucket: String? = null,
) {
    val context = LocalContext.current
    val p = p14R4Colors()
    val bodyPreview by rememberP14R4BodyPreview()
    val listPrefs = remember(context) { P14R4ListPreferences(context) }
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val scope = rememberCoroutineScope()

    val store = remember(connection) { P14R4EntryStore.open(context, connection) }
    val api = remember(connection) { P14R4EntryApi(OkHttpClient(), connection.baseUrl, connection.bearerToken) }
    val replay = remember(connection) { P14R4EntryReplay(store, api::replay, api::entry) }
    val mediaStore = remember(connection) { P14R4MediaStore.open(context, connection) }
    val replayWakeups = remember(connection) { Channel<Unit>(Channel.CONFLATED) }
    val writer = remember(connection) { P14R4EditWriter.forConnection(connection) }

    var rows by remember(connection) { mutableStateOf(emptyList<P14R4LocalEntry>()) }
    var mediaState by remember(connection) { mutableStateOf<P14R4MediaState?>(null) }

    var quickAdd by rememberSaveable { mutableStateOf(false) }
    var quickVoice by rememberSaveable { mutableStateOf(false) }
    // Capture/permission feedback belongs to Quick Add, not the polling sync status.
    var quickCaptureFeedback by rememberSaveable { mutableStateOf<String?>(null) }
    var quickText by rememberSaveable { mutableStateOf<String?>(null) }

    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var openTagSheetOnDetail by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var multiSelectMode by rememberSaveable { mutableStateOf(false) }

    var bucket by rememberSaveable {
        mutableStateOf(initialBucket?.takeIf { it in setOf("inbox", "archive", "trash") } ?: "inbox")
    }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortName by rememberSaveable { mutableStateOf(P14R4SortMode.UPDATED_DESC.name) }
    val sortMode = remember(sortName) { runCatching { P14R4SortMode.valueOf(sortName) }.getOrDefault(P14R4SortMode.UPDATED_DESC) }
    var collapsedSections by rememberSaveable { mutableStateOf(emptyList<String>()) }

    var inboxMenuOpen by remember { mutableStateOf(false) }
    val bucketRequest by P14EntryBucketRequest.pending.collectAsState()

    var unsavedId by rememberSaveable { mutableStateOf<String?>(null) }
    var unsavedTitle by rememberSaveable { mutableStateOf("") }
    var unsavedBody by rememberSaveable { mutableStateOf("") }
    var importsPending by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var chatOpening by remember { mutableStateOf(false) }
    var chatOpenError by remember { mutableStateOf<String?>(null) }

    var previewImage by remember { mutableStateOf<File?>(null) }
    var audioPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingAudioId by remember { mutableStateOf<String?>(null) }
    var audioProgress by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { audioPlayer?.release() }
            audioPlayer = null
        }
    }

    LaunchedEffect(playingAudioId, audioPlayer) {
        while (playingAudioId != null && audioPlayer != null) {
            val player = audioPlayer ?: break
            val progress = runCatching {
                val dur = player.duration
                if (dur > 0) player.currentPosition.toFloat() / dur.toFloat() else 0f
            }.getOrDefault(0f)
            audioProgress = progress.coerceIn(0f, 1f)
            delay(200)
        }
        if (playingAudioId == null) audioProgress = 0f
    }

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
                selected?.let { id ->
                    if (rows.any { it.server.id == id }) store.ingest(api.entry(id))
                }
            }
            status = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "暂时无法同步，本机修改已保留"
        }
        rows = withContext(Dispatchers.IO) { runCatching { store.entries() }.getOrDefault(rows) }
        mediaState = withContext(Dispatchers.IO) { runCatching { mediaStore.state() }.getOrNull() }
    }

    // Restore acknowledged local content before waiting for any network request.
    LaunchedEffect(connection) {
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
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* Foreground HTTP replay remains available. */
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(8_000L)
        }
    }

    val item = rows.firstOrNull { it.server.id == selected }?.let {
        if (unsavedId == it.server.id) it.copy(draftTitle = unsavedTitle, draftBody = unsavedBody) else it
    }
    val pendingEntry = mediaState?.creates?.firstOrNull { it.id == selected }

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
                    val id = unsavedId!!
                    val title = unsavedTitle
                    val body = unsavedBody
                    writer.submit { store.edit(id, title, body) }.await()
                    unsavedId = null
                }
                quickText?.let { text ->
                    writer.submit { mediaStore.text(text) }.await()
                    quickText = null
                }
                writer.awaitPersisted()
                P14RemoteWork.enqueue(context)
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "本机写入失败，草稿仍保留在页面，请重试后退出"
            } finally {
                busy = false
            }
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
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "未能保存本机修改，请重试"
            } finally {
                busy = false
            }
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
            try {
                completion.await()
                selection = emptyList()
                multiSelectMode = false
                sync()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "部分整理可能已保存在本机；选择已保留，请检查后重试"
            } finally {
                rows = withContext(Dispatchers.IO) { store.entries() }
                busy = false
            }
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
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "未能保存截止日期，请重试"
            }
        }
    }

    fun leaveDetail() {
        navigate {
            selected = null
            openTagSheetOnDetail = false
        }
    }

    LaunchedEffect(bucketRequest, busy) {
        val requested = bucketRequest ?: return@LaunchedEffect
        if (!busy && requested in setOf("inbox", "archive", "trash")) navigate {
            selected = null
            selection = emptyList()
            multiSelectMode = false
            tag = null
            searchOpen = false
            searchQuery = ""
            bucket = requested
            P14EntryBucketRequest.pending.value = null
        }
    }

    fun importMedia(uri: Uri, kind: String, duration: Long?, owner: String) {
        importsPending++
        val completion = writer.submit {
            val capability = when (kind) {
                "IMAGE" -> "photo"
                "SCAN" -> "scan"
                "VOICE" -> "voice"
                else -> "file"
            }
            check(P14ProfileStore(context).captureEnabled(capability)) { "Profile disabled $capability" }
            val source = P14CaptureDraftStore(context, "p14_r4_media_sources").import(
                uri,
                scan = kind == "SCAN",
                voiceDurationMs = duration,
            )
            val file = File(java.net.URI(source.locator))
            require(file.length() in 1..(2L * 1024 * 1024 * 1024))
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            mediaStore.add(
                P14R4MediaItem(
                    entryId = owner.takeIf { !it.startsWith("draft:") },
                    draftId = owner.takeIf { it.startsWith("draft:") }?.removePrefix("draft:"),
                    locator = source.locator,
                    kind = kind,
                    mime = source.mime,
                    name = if (kind == "VOICE") {
                        "recording-${UUID.randomUUID()}.m4a"
                    } else {
                        source.originalName.takeIf { it.isNotBlank() && it !in setOf(".", "..") } ?: "attachment"
                    },
                    bytes = file.length(),
                    sha256 = digest.digest().joinToString("") { "%02x".format(it) },
                    durationMs = duration,
                ),
            )
            P14RemoteWork.enqueue(context)
        }
        scope.launch {
            try {
                completion.await()
                mediaState = withContext(Dispatchers.IO) { mediaStore.state() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "附件未写入队列、未提交服务器，请重新选择或重试"
            } finally {
                importsPending--
            }
        }
    }

    fun openMedia(id: String, locator: String?, mime: String) {
        if (mime.startsWith("audio/") && playingAudioId == id) {
            runCatching { audioPlayer?.stop() }
            runCatching { audioPlayer?.release() }
            audioPlayer = null
            playingAudioId = null
            audioProgress = 0f
            return
        }
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    locator?.let { File(java.net.URI(it)) }?.takeIf { it.isFile }
                        ?: api.download(id, File(context.cacheDir, "p14_r4_preview_${UUID.randomUUID()}"))
                }
                when {
                    mime.startsWith("image/") -> previewImage = file
                    mime.startsWith("audio/") -> {
                        runCatching { audioPlayer?.release() }
                        val player = MediaPlayer()
                        audioPlayer = player
                        playingAudioId = id
                        audioProgress = 0f
                        player.setDataSource(file.path)
                        player.setOnPreparedListener { it.start() }
                        player.setOnCompletionListener {
                            it.release()
                            if (audioPlayer == it) {
                                audioPlayer = null
                                playingAudioId = null
                                audioProgress = 0f
                            }
                        }
                        player.setOnErrorListener { failed, _, _ ->
                            failed.release()
                            if (audioPlayer == failed) {
                                audioPlayer = null
                                playingAudioId = null
                                audioProgress = 0f
                            }
                            status = "音频无法播放，本机文件仍保留"
                            true
                        }
                        player.prepareAsync()
                    }
                    else -> openP14R4LocalMedia(context, file, mime)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "暂时无法打开附件；未删除本机资料"
            }
        }
    }

    fun removeMedia(entryId: String?, id: String, attachment: P14R4Attachment? = null) {
        val completion = writer.submit {
            if (attachment != null && entryId != null) mediaStore.removeRemote(entryId, attachment)
            else mediaStore.remove(id)
            P14RemoteWork.enqueue(context)
        }
        scope.launch {
            try {
                completion.await()
                mediaState = withContext(Dispatchers.IO) { mediaStore.state() }
                sync()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "移除未同步，本机资料仍保留"
            }
        }
    }

    previewImage?.let { file ->
        P14R4ImageLightbox(file = file, onDismiss = { previewImage = null })
    }

    val selecting = multiSelectMode || selection.isNotEmpty()
    val bucketLabel = when (bucket) {
        "archive" -> "已归档"
        "trash" -> "回收站"
        else -> "收集箱"
    }

    BackHandler {
        when {
            previewImage != null -> previewImage = null
            selecting -> {
                selection = emptyList()
                multiSelectMode = false
            }
            quickAdd -> navigate { closeQuickAdd() }
            selected != null -> leaveDetail()
            searchOpen -> {
                searchOpen = false
                searchQuery = ""
            }
            else -> navigate(onBack)
        }
    }

    // Detail screens (synced entry or pending local creation)
    if (item != null) {
        val allExistingTags = remember(rows) {
            rows.flatMap { it.effectiveTags }.map { it.name }.distinct().sorted()
        }
        P14R4DetailScreen(
            item = item,
            bucketLabel = bucketLabel,
            allExistingTags = allExistingTags,
            mediaState = mediaState,
            busy = busy,
            savingDraft = unsavedId != null,
            importsPending = importsPending,
            keyboardVisible = keyboardVisible,
            statusMessage = chatOpenError ?: if (chatOpening) "正在打开 AI 对话…" else status,
            playingAudioId = playingAudioId,
            audioProgress = audioProgress,
            openTagSheetInitially = openTagSheetOnDetail,
            onTagSheetConsumed = { openTagSheetOnDetail = false },
            onBack = ::leaveDetail,
            onEditText = { title, body ->
                unsavedId = item.server.id
                unsavedTitle = title
                unsavedBody = body
                rows = rows.map {
                    if (it.server.id == item.server.id) it.copy(draftTitle = title, draftBody = body) else it
                }
                val completion = writer.submit { store.edit(item.server.id, title, body) }
                scope.launch {
                    try {
                        completion.await()
                        if (unsavedId == item.server.id && unsavedTitle == title && unsavedBody == body) {
                            unsavedId = null
                        }
                        P14RemoteWork.enqueue(context)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        status = "本机写入失败，请保留页面内容并重试"
                    }
                }
            },
            onToggleComplete = { done -> updateEntry(item.server.id) { it.copy(completed = done) } },
            onTogglePin = { updateEntry(item.server.id) { it.copy(pinned = !it.pinned) } },
            onToggleArchive = { updateEntry(item.server.id) { it.copy(archived = !it.archived) } },
            onTrash = { updateEntry(item.server.id) { it.copy(trashed = true, pinned = false) } },
            onRestore = { updateEntry(item.server.id) { it.copy(trashed = false) } },
            onUpdateDueDate = { due -> updateDueDate(item.server.id, due) },
            onUpdateSubtasks = { updated -> updateEntry(item.server.id) { it.copy(subtasks = updated) } },
            onUpdateManualTags = { tags, onDone ->
                updateEntry(item.server.id, onPersisted = onDone) {
                    it.copy(manualTags = tags, tagGuardUnavailable = false)
                }
            },
            onSource = ::importMedia,
            onMediaError = { status = it },
            onOpenMedia = ::openMedia,
            onRemoveMedia = ::removeMedia,
            onChatAi = {
                if (busy || item.conflict || item.trashed) return@P14R4DetailScreen
                busy = true
                chatOpening = true
                chatOpenError = null
                scope.launch {
                    try {
                        if (unsavedId == item.server.id) {
                            val title = unsavedTitle
                            val body = unsavedBody
                            writer.submit { store.edit(item.server.id, title, body) }.await()
                            unsavedId = null
                        }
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
                    } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                        chatOpenError = "打开 AI 对话超时，请重试。记录和会话已保留。"
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        android.util.Log.w("P14ChatOpen", "open failed: " + failure.javaClass.simpleName)
                        chatOpenError = when (failure) {
                            is P14ChatOpenFailure -> failure.userMessage
                            is P14R4HttpFailure -> "打开对话失败（HTTP ${failure.status}），请重试"
                            is java.io.IOException -> "无法连接 AI 对话服务器，请重试"
                            else -> "暂时无法打开对话，记录已保留，请重试"
                        }
                    } finally {
                        chatOpening = false
                        busy = false
                        rows = withContext(Dispatchers.IO) { store.entries() }
                    }
                }
            },
            onStatusInfo = { status = it },
        )
        return
    }

    if (pendingEntry != null) {
        P14R4PendingEntryDetailScreen(
            pending = pendingEntry,
            mediaState = mediaState,
            busy = busy,
            playingAudioId = playingAudioId,
            audioProgress = audioProgress,
            onBack = ::leaveDetail,
            onSource = ::importMedia,
            onMediaError = { status = it },
            onOpenMedia = ::openMedia,
            onRemoveMedia = ::removeMedia,
        )
        return
    }

    // Main TickTick Inbox Surface
    val bucketRows = remember(rows, bucket) {
        rows.filter { row ->
            when (bucket) {
                "trash" -> row.trashed
                "archive" -> row.archived && !row.trashed
                else -> !row.archived && !row.trashed
            }
        }
    }
    val availableTags = remember(bucketRows) {
        bucketRows.flatMap { it.effectiveTags }.map { it.name }.distinct().sorted()
    }
    val filteredEntries = remember(rows, bucket, tag, searchQuery, sortMode) {
        p14R4FilterAndSortEntries(rows, bucket, tag, searchQuery, sortMode)
    }
    val showGrouped = bucket == "inbox" && tag == null && searchQuery.isBlank()
    val groupedSections = remember(filteredEntries, showGrouped) {
        if (showGrouped) p14R4GroupEntries(filteredEntries) else emptyList()
    }
    val pendingCreates = if (showGrouped) mediaState?.creates.orEmpty() else emptyList()
    val localMediaItems = mediaState?.items.orEmpty()
    val outboxSummary = remember(rows, mediaState) {
        mediaState?.let { p14R4OutboxSummary(rows, it) }
    }
    val pendingSyncTotal = (outboxSummary?.entries ?: 0) + (outboxSummary?.creates ?: 0) + (outboxSummary?.attachments ?: 0)

    Scaffold(
        containerColor = p.bg,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Column(modifier = Modifier.fillMaxWidth().background(p.surface).statusBarsPadding()) {
                if (selecting) {
                    val selectableIds = filteredEntries.filterNot { it.conflict || it.trashed }.map { it.server.id }
                    val allSelected = selectableIds.isNotEmpty() && selectableIds.all { it in selection }
                    Row(
                        modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "取消",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.ink2,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    selection = emptyList()
                                    multiSelectMode = false
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                        Text(
                            text = "已选 ${selection.size} 项",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.ink,
                        )
                        Text(
                            text = if (allSelected) "全不选" else "全选",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.blue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = selectableIds.isNotEmpty()) {
                                    selection = if (allSelected) emptyList() else selectableIds
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            P14R4IconButton(
                                icon = P14R4Icon.MENU,
                                contentDescription = "打开会话抽屉",
                                onClick = { navigate { P14WorkspaceNavigation.openNativeDrawer(context) } },
                                tint = p.ink,
                                iconSize = 21.dp,
                                modifier = Modifier.testTag("p14-r4-drawer-btn"),
                            )
                            Text(
                                text = bucketLabel,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (bucket != "inbox") {
                                Spacer(Modifier.size(6.dp))
                                Text(
                                    text = "返回收集箱",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.blue,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(p.blueSoft)
                                        .clickable {
                                            bucket = "inbox"
                                            tag = null
                                            selection = emptyList()
                                            multiSelectMode = false
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                            if (pendingSyncTotal > 0) {
                                Spacer(Modifier.size(6.dp))
                                Text(
                                    text = "$pendingSyncTotal 待同步",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.amber,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(p.amberSoft)
                                        .clickable { scope.launch { sync() } }
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            P14R4IconButton(
                                icon = P14R4Icon.SEARCH,
                                contentDescription = "搜索",
                                tint = if (searchOpen) p.blue else p.ink2,
                                iconSize = 20.dp,
                                onClick = {
                                    searchOpen = !searchOpen
                                    if (!searchOpen) searchQuery = ""
                                },
                                modifier = Modifier.testTag("p14-r4-search-btn"),
                            )
                            Box {
                                P14R4IconButton(
                                    icon = P14R4Icon.MORE_V,
                                    contentDescription = "收集箱菜单",
                                    tint = p.ink2,
                                    iconSize = 20.dp,
                                    onClick = { inboxMenuOpen = true },
                                    modifier = Modifier.testTag("p14-r4-inbox-more"),
                                )
                                DropdownMenu(
                                    expanded = inboxMenuOpen,
                                    onDismissRequest = { inboxMenuOpen = false },
                                    containerColor = p.surface,
                                ) {
                                    if (bucket != "trash") {
                                        DropdownMenuItem(
                                            text = { Text("批量整理", color = p.ink) },
                                            leadingIcon = { P14R4Glyph(P14R4Icon.CHECK_CIRCLE, Modifier.size(17.dp), tint = p.ink2) },
                                            onClick = {
                                                inboxMenuOpen = false
                                                multiSelectMode = true
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text("显示正文预览", color = p.ink)
                                                Text(
                                                    text = if (bodyPreview) "开" else "关",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (bodyPreview) p.blue else p.ink3,
                                                    modifier = Modifier.padding(start = 16.dp),
                                                )
                                            }
                                        },
                                        onClick = {
                                            inboxMenuOpen = false
                                            val next = !bodyPreview
                                            scope.launch(Dispatchers.IO) {
                                                runCatching { listPrefs.setBodyPreview(next) }
                                            }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text("排序方式", color = p.ink)
                                                Text(
                                                    text = sortMode.label,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = p.blue,
                                                    modifier = Modifier.padding(start = 16.dp),
                                                )
                                            }
                                        },
                                        onClick = {
                                            inboxMenuOpen = false
                                            val modes = P14R4SortMode.entries
                                            sortName = modes[(sortMode.ordinal + 1) % modes.size].name
                                        },
                                    )
                                    HorizontalDivider(color = p.divider)
                                    if (bucket != "inbox") {
                                        DropdownMenuItem(
                                            text = { Text("返回收集箱", color = p.ink) },
                                            leadingIcon = { P14R4Glyph(P14R4Icon.INBOX, Modifier.size(17.dp), tint = p.ink2) },
                                            onClick = {
                                                inboxMenuOpen = false
                                                bucket = "inbox"
                                                tag = null
                                                selection = emptyList()
                                            },
                                        )
                                    }
                                    if (bucket != "archive") {
                                        DropdownMenuItem(
                                            text = { Text("查看已归档", color = p.ink) },
                                            leadingIcon = { P14R4Glyph(P14R4Icon.ARCHIVE, Modifier.size(17.dp), tint = p.ink2) },
                                            onClick = {
                                                inboxMenuOpen = false
                                                bucket = "archive"
                                                tag = null
                                                selection = emptyList()
                                            },
                                        )
                                    }
                                    if (bucket != "trash") {
                                        DropdownMenuItem(
                                            text = { Text("查看回收站", color = p.ink) },
                                            leadingIcon = { P14R4Glyph(P14R4Icon.TRASH, Modifier.size(17.dp), tint = p.ink2) },
                                            onClick = {
                                                inboxMenuOpen = false
                                                bucket = "trash"
                                                tag = null
                                                selection = emptyList()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("立即同步", color = p.ink) },
                                        leadingIcon = { P14R4Glyph(P14R4Icon.SYNC, Modifier.size(17.dp), tint = p.ink2) },
                                        onClick = {
                                            inboxMenuOpen = false
                                            scope.launch { sync() }
                                        },
                                    )
                                    HorizontalDivider(color = p.divider)
                                    DropdownMenuItem(
                                        text = { Text("设置", color = p.ink) },
                                        leadingIcon = { P14R4Glyph(P14R4Icon.SETTINGS, Modifier.size(17.dp), tint = p.ink2) },
                                        onClick = {
                                            inboxMenuOpen = false
                                            navigate { P14WorkspaceNavigation.openNativeSettings(context) }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("本机旧记录", color = p.ink2) },
                                        onClick = {
                                            inboxMenuOpen = false
                                            navigate(onLocalRecords)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = p.divider)

                // Expandable inline search strip
                if (searchOpen && !selecting) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.surface)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(p.surfaceMuted)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            P14R4Glyph(P14R4Icon.SEARCH, Modifier.size(16.dp), tint = p.ink3)
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 14.sp, color = p.ink),
                                cursorBrush = SolidColor(p.blue),
                                modifier = Modifier.weight(1f).testTag("p14-r4-search-input"),
                                decorationBox = { inner ->
                                    if (searchQuery.isEmpty()) {
                                        Text("搜索记录或 #标签…", fontSize = 14.sp, color = p.ink3)
                                    }
                                    inner()
                                },
                            )
                            if (searchQuery.isNotEmpty()) {
                                Text(
                                    text = "清除",
                                    fontSize = 12.sp,
                                    color = p.ink3,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { searchQuery = "" }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = p.divider)
                }
            }
        },
        bottomBar = {
            if (selecting) {
                P14R4BulkBottomBar(
                    enabled = !busy && selection.isNotEmpty(),
                    onComplete = { batch(P14R4BatchAction.COMPLETE) },
                    onArchive = { batch(P14R4BatchAction.ARCHIVE) },
                    onTrash = { batch(P14R4BatchAction.TRASH) },
                )
            } else {
                P14WorkspaceTabs(
                    aiSelected = false,
                    onInbox = {},
                    onAi = { navigate(onAi) },
                )
            }
        },
        floatingActionButton = {
            if (!selecting && bucket != "trash") {
                Surface(
                    shape = CircleShape,
                    color = p.blue,
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(56.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("p14-r4-add")
                            .semantics { contentDescription = "快速添加" }
                            .combinedClickable(
                                enabled = mediaState != null && !busy,
                                onClick = { openQuickAdd() },
                                onLongClick = { openQuickAdd(voice = true) },
                                onLongClickLabel = "语音速记",
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        P14R4Glyph(
                            icon = P14R4Icon.PLUS,
                            modifier = Modifier.size(25.dp),
                            tint = Color.White,
                            strokeWidth = 2.2f,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Optional lightweight tag filter strip
            if (availableTags.isNotEmpty() && !selecting) {
                item(key = "tag-filter-strip") {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        item(key = "tag-all") {
                            P14R4TagFilterPill(
                                label = "全部",
                                active = tag == null,
                                onClick = { tag = null },
                            )
                        }
                        items(availableTags, key = { "tag-$it" }) { name ->
                            P14R4TagFilterPill(
                                label = "#$name",
                                active = tag == name,
                                onClick = { tag = if (tag == name) null else name },
                            )
                        }
                    }
                }
            }

            // Transient sync / write status banner (only shown when relevant)
            if (status != null || importsPending > 0) {
                item(key = "status-banner") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(p.surface)
                            .border(1.dp, p.divider, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (importsPending > 0) "正在保存附件到本机…" else status.orEmpty(),
                            fontSize = 12.sp,
                            color = p.amber,
                            modifier = Modifier.weight(1f),
                        )
                        if (status != null) {
                            Text(
                                text = "重试同步",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.blue,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { scope.launch { sync() } }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            // Optimistic newly captured entries waiting for server creation
            if (pendingCreates.isNotEmpty()) {
                item(key = "pending-creates-card") {
                    P14R4GroupCard(
                        title = "待同步新建",
                        count = pendingCreates.size,
                        isPinned = false,
                        collapsed = false,
                        onToggle = null,
                    ) {
                        pendingCreates.forEachIndexed { idx, pending ->
                            if (idx > 0) HorizontalDivider(thickness = 1.dp, color = p.divider)
                            P14R4PendingEntryRow(
                                pending = pending,
                                onOpen = { selected = pending.id },
                            )
                        }
                    }
                }
            }

            if (filteredEntries.isEmpty() && pendingCreates.isEmpty()) {
                item(key = "empty-state") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 72.dp, horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(p.surface)
                                .border(1.dp, p.divider, RoundedCornerShape(16.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            P14R4Glyph(P14R4Icon.TICK_BOX, Modifier.size(26.dp), tint = p.ink3)
                        }
                        Text(
                            text = when {
                                searchQuery.isNotBlank() -> "没有找到匹配的记录"
                                tag != null -> "当前标签下暂无记录"
                                bucket == "archive" -> "还没有已归档的记录"
                                bucket == "trash" -> "回收站是空的"
                                else -> "收集箱还是空的"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.ink2,
                        )
                        Text(
                            text = if (bucket == "inbox") {
                                "点右下角 + 快速记录，或长按 + 语音速记"
                            } else {
                                "可点击左上角返回收集箱"
                            },
                            fontSize = 12.5.sp,
                            color = p.ink3,
                        )
                    }
                }
            } else if (showGrouped) {
                items(groupedSections, key = { "section-${it.key}" }) { section ->
                    val collapsed = section.key in collapsedSections
                    P14R4GroupCard(
                        title = section.title,
                        count = section.entries.size,
                        isPinned = section.isPinned,
                        collapsed = collapsed,
                        onToggle = {
                            collapsedSections = if (collapsed) {
                                collapsedSections - section.key
                            } else {
                                collapsedSections + section.key
                            }
                        },
                    ) {
                        section.entries.forEachIndexed { idx, row ->
                            if (idx > 0) HorizontalDivider(thickness = 1.dp, color = p.divider)
                            P14R4EntryRow(
                                row = row,
                                localMedia = localMediaItems,
                                bodyPreview = bodyPreview,
                                enabled = !busy && !row.conflict && !row.trashed,
                                selecting = selecting,
                                selected = row.server.id in selection,
                                onOpen = { selected = row.server.id },
                                onSelect = {
                                    multiSelectMode = true
                                    selection = if (row.server.id in selection) {
                                        selection - row.server.id
                                    } else {
                                        selection + row.server.id
                                    }
                                    if (selection.isEmpty()) multiSelectMode = false
                                },
                                onPin = { updateEntry(row.server.id) { it.copy(pinned = !it.pinned) } },
                                onComplete = { done -> updateEntry(row.server.id) { it.copy(completed = done) } },
                                onTags = {
                                    selected = row.server.id
                                    openTagSheetOnDetail = true
                                },
                                onFilterTag = { chosen -> tag = if (tag == chosen) null else chosen },
                                onArchive = { updateEntry(row.server.id) { it.copy(archived = !it.archived) } },
                                onTrash = { updateEntry(row.server.id) { it.copy(trashed = true, pinned = false) } },
                                onRestore = { updateEntry(row.server.id) { it.copy(trashed = false) } },
                            )
                        }
                    }
                }
            } else {
                item(key = "flat-results-card") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.surface)
                            .border(1.dp, p.divider, RoundedCornerShape(14.dp)),
                    ) {
                        filteredEntries.forEachIndexed { idx, row ->
                            if (idx > 0) HorizontalDivider(thickness = 1.dp, color = p.divider)
                            P14R4EntryRow(
                                row = row,
                                localMedia = localMediaItems,
                                bodyPreview = bodyPreview,
                                enabled = !busy && !row.conflict && !row.trashed,
                                selecting = selecting,
                                selected = row.server.id in selection,
                                onOpen = { selected = row.server.id },
                                onSelect = {
                                    multiSelectMode = true
                                    selection = if (row.server.id in selection) {
                                        selection - row.server.id
                                    } else {
                                        selection + row.server.id
                                    }
                                    if (selection.isEmpty()) multiSelectMode = false
                                },
                                onPin = { updateEntry(row.server.id) { it.copy(pinned = !it.pinned) } },
                                onComplete = { done -> updateEntry(row.server.id) { it.copy(completed = done) } },
                                onTags = {
                                    selected = row.server.id
                                    openTagSheetOnDetail = true
                                },
                                onFilterTag = { chosen -> tag = if (tag == chosen) null else chosen },
                                onArchive = { updateEntry(row.server.id) { it.copy(archived = !it.archived) } },
                                onTrash = { updateEntry(row.server.id) { it.copy(trashed = true, pinned = false) } },
                                onRestore = { updateEntry(row.server.id) { it.copy(trashed = false) } },
                            )
                        }
                    }
                }
            }
        }
    }

    // TickTick Quick Add Bottom Sheet overlaid on the live Inbox
    if (quickAdd) {
        P14R4QuickAddSheet(
            draftText = quickText ?: mediaState?.draftText.orEmpty(),
            mediaState = mediaState,
            busy = busy,
            importsPending = importsPending,
            requestVoice = quickVoice,
            onVoiceRequestConsumed = { quickVoice = false },
            captureFeedback = quickCaptureFeedback,
            onTextChange = { value ->
                quickText = value
                mediaState = mediaState?.copy(draftText = value)
                val completion = writer.submit { mediaStore.text(value) }
                scope.launch {
                    try {
                        completion.await()
                        mediaState = withContext(Dispatchers.IO) { mediaStore.state() }
                        if (quickText == value) quickText = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        quickCaptureFeedback = "草稿写入失败，请保留页面并重试"
                    }
                }
            },
            onClearDraft = {
                quickText = ""
                val draftId = mediaState?.draftId
                val completion = writer.submit {
                    mediaStore.text("")
                    if (draftId != null) {
                        mediaStore.state().items
                            .filter { it.draftId == draftId && it.wanted }
                            .forEach { mediaStore.remove(it.id) }
                    }
                }
                scope.launch {
                    try {
                        completion.await()
                        mediaState = withContext(Dispatchers.IO) { mediaStore.state() }
                        quickText = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        quickCaptureFeedback = "清空草稿失败，请重试"
                    }
                }
            },
            onSource = ::importMedia,
            onCaptureError = { quickCaptureFeedback = it },
            onOpenMedia = ::openMedia,
            onRemoveMedia = ::removeMedia,
            onSubmit = {
                if (busy || importsPending > 0) return@P14R4QuickAddSheet
                busy = true
                scope.launch {
                    try {
                        quickText?.let { text ->
                            writer.submit { mediaStore.text(text) }.await()
                            quickText = null
                        }
                        writer.awaitPersisted()
                        writer.submit {
                            mediaStore.accept()
                            P14RemoteWork.enqueue(context)
                        }.await()
                        closeQuickAdd()
                        sync()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        quickCaptureFeedback = "记录未提交，本机草稿已保留"
                    } finally {
                        busy = false
                    }
                }
            },
            onDismiss = { navigate { closeQuickAdd() } },
        )
    }
}

@Composable
private fun P14R4GroupCard(
    title: String,
    count: Int,
    isPinned: Boolean,
    collapsed: Boolean,
    onToggle: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val p = p14R4Colors()
    val rotation by animateFloatAsState(targetValue = if (collapsed) -90f else 0f, label = "sectionChevron")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface)
            .border(1.dp, p.divider, RoundedCornerShape(14.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isPinned) {
                    P14R4Glyph(P14R4Icon.PIN, Modifier.size(14.dp), tint = p.blue)
                }
                Text(
                    text = title,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.ink2,
                )
                Text(
                    text = count.toString(),
                    fontSize = 12.sp,
                    color = p.ink3,
                )
            }
            if (onToggle != null) {
                P14R4Glyph(
                    icon = P14R4Icon.CHEVRON_DOWN,
                    modifier = Modifier.size(15.dp).rotate(rotation),
                    tint = p.ink3,
                )
            }
        }
        if (!collapsed) {
            HorizontalDivider(thickness = 1.dp, color = p.divider)
            content()
        }
    }
}

@Composable
private fun P14R4TagFilterPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val p = p14R4Colors()
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color = if (active) Color.White else p.ink2,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) p.blue else p.surface)
            .border(
                width = 1.dp,
                color = if (active) p.blue else p.divider,
                shape = RoundedCornerShape(999.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

@Composable
private fun P14R4BulkBottomBar(
    enabled: Boolean,
    onComplete: () -> Unit,
    onArchive: () -> Unit,
    onTrash: () -> Unit,
) {
    val p = p14R4Colors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.surface)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 1.dp, color = p.divider)
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            P14R4BulkActionButton(
                modifier = Modifier.weight(1f).testTag("p14-r4-bulk-complete"),
                icon = P14R4Icon.CHECK_CIRCLE,
                label = "批量完成",
                tint = p.ink,
                enabled = enabled,
                onClick = onComplete,
            )
            P14R4BulkActionButton(
                modifier = Modifier.weight(1f).testTag("p14-r4-bulk-archive"),
                icon = P14R4Icon.ARCHIVE,
                label = "批量归档",
                tint = p.ink,
                enabled = enabled,
                onClick = onArchive,
            )
            P14R4BulkActionButton(
                modifier = Modifier.weight(1f).testTag("p14-r4-bulk-trash"),
                icon = P14R4Icon.TRASH,
                label = "移到回收站",
                tint = p.red,
                enabled = enabled,
                onClick = onTrash,
            )
        }
    }
}

@Composable
private fun P14R4BulkActionButton(
    modifier: Modifier,
    icon: P14R4Icon,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val effectiveTint = tint.copy(alpha = if (enabled) 1f else 0.38f)
    Column(
        modifier = modifier
            .height(56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        P14R4Glyph(icon = icon, modifier = Modifier.size(19.dp), tint = effectiveTint)
        Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = effectiveTint)
    }
}
