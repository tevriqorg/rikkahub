package me.rerere.rikkahub.ui.activity

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.remote.p14.*
import okhttp3.OkHttpClient
import java.util.UUID

/** R4 vertical slice at the existing P14 inbox entry point; old Capture and native chat remain shared. */
@Composable
internal fun P14R4Inbox(connection: P14RuntimeConnection, onCapture: () -> Unit, onChat: (String) -> Unit, onAi: () -> Unit, onLocalRecords: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(connection) { P14R4EntryStore.open(context, connection) }
    val api = remember(connection) { P14R4EntryApi(OkHttpClient(), connection.baseUrl, connection.bearerToken) }
    var rows by remember(connection) { mutableStateOf(store.entries()) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    suspend fun sync() {
        try {
            store.flush(api::patch)
            var offset = 0
            do {
                val page = api.listEntries(offset)
                page.items.forEach(store::ingest)
                offset += page.items.size
            } while (page.hasMore && page.items.isNotEmpty())
            selected?.let { store.ingest(api.entry(it)) }
            status = null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { status = "暂时无法同步，本机修改已保留" }
        rows = store.entries()
    }
    // The existing WorkManager path also drains the same durable queue after process restart.
    LaunchedEffect(connection) { while (true) { sync(); delay(5_000) } }
    val item = rows.firstOrNull { it.server.id == selected }
    LaunchedEffect(selected, item?.draftTitle, item?.draftBody) {
        if (item?.dirty == true && !item.conflict) {
            delay(600)
            P14RemoteWork.enqueue(context)
            sync()
        }
    }
    fun leave() {
        P14RemoteWork.enqueue(context)
        selected = null
    }
    BackHandler { if (selected != null) leave() else onBack() }
    Column(Modifier.fillMaxSize().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (item == null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("收集箱", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = onLocalRecords) { Text("本机记录与草稿") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { tag = null }) { Text("全部") }
                rows.flatMap { it.server.tags }.distinctBy { it.name }.take(4).forEach { label ->
                    TextButton(onClick = { tag = label.name }) { Text("#${label.name}") }
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(rows.filter { row -> tag == null || row.server.tags.any { it.name == tag } }, key = { it.server.id }) { row ->
                    Column(Modifier.fillMaxWidth().clickable { selected = row.server.id }.padding(vertical = 12.dp)) {
                        Text(row.draftTitle, style = MaterialTheme.typography.titleMedium)
                        Text(row.draftBody.take(120), maxLines = 2)
                        Text(row.server.tags.joinToString(" ") { "#${it.name}" }, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onCapture) { Text("添加记录") }
                TextButton(onClick = onAi) { Text("AI") }
            }
        } else {
            TextButton(onClick = { leave() }) { Text("返回收集箱") }
            fun edit(title: String, body: String) {
                try {
                    store.edit(item.server.id, title, body)
                    rows = store.entries()
                    P14RemoteWork.enqueue(context)
                } catch (_: Exception) { status = "本机写入失败，请保留页面内容并重试" }
            }
            OutlinedTextField(value = item.draftTitle, onValueChange = { edit(it, item.draftBody) }, label = { Text("标题") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = item.draftBody, onValueChange = { edit(item.draftTitle, it) }, label = { Text("正文") }, modifier = Modifier.fillMaxWidth().weight(1f))
            if (item.conflict) Text("其他设备已修改此记录。本机草稿已保留，未覆盖云端。", color = MaterialTheme.colorScheme.error)
            Button(enabled = !busy && !item.conflict, onClick = {
                busy = true
                scope.launch {
                    try {
                        store.flush(api::patch)
                        val current = store.entries().first { it.server.id == item.server.id }
                        check(!current.dirty && current.pending == null && !current.conflict)
                        val id = current.server.conversationId ?: api.bindConversation(current.server.id, UUID.randomUUID().toString())
                        P14RemoteWork.enqueue(context)
                        onChat(id)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { status = "暂时无法打开对话，草稿已保留" }
                    finally { busy = false; rows = store.entries() }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (item.server.conversationId == null) "开始和 AI 聊" else "继续和 AI 聊") }
        }
        status?.let { Text(it) }
        TextButton(onClick = { scope.launch { sync() } }) { Text("重试同步") }
    }
}
