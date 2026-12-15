package me.rerere.rikkahub.ui.activity

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.remote.p14.P14RuntimeCredentialStore
import me.rerere.rikkahub.data.remote.p14.P14EntryEntity
import me.rerere.rikkahub.data.remote.p14.P14ProductConversationEntity
import me.rerere.rikkahub.data.remote.p14.P14ProductDatabase
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Synthetic HTTP loopback only; launches the actual inbox Activity, never an AI endpoint. */
@RunWith(AndroidJUnit4::class)
class P14R4EntryInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun actualStartAndContinueAiButtonsOpenSameNativeChat() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture(supportsResume = true, supportsEntryChat = true)
        val settingsStore = org.koin.core.context.GlobalContext.get().get<me.rerere.rikkahub.data.datastore.SettingsStore>()
        val credentials = P14RuntimeCredentialStore(context)
        val providerId = kotlin.uuid.Uuid.random()
        val model = me.rerere.ai.provider.Model(modelId = "p14-hermes", displayName = "Synthetic Hermes")
        val original = kotlinx.coroutines.runBlocking { settingsStore.awaitLoaded() }
        val assistant = original.assistants.first { it.id == original.assistantId }.copy(chatModelId = model.id)
        try {
            kotlinx.coroutines.runBlocking {
                settingsStore.update { settings ->
                    settings.copy(providers = listOf(me.rerere.ai.provider.ProviderSetting.OpenAI(
                        id = providerId, models = listOf(model), baseUrl = server.url, apiKey = "synthetic-device")),
                        assistants = settings.assistants.map { if (it.id == assistant.id) assistant else it })
                }
            }
            credentials.save(providerId.toString(), server.url, "synthetic-device")
            credentials.markActive(providerId.toString(), server.url)
            verifyLegacyNotificationReplayIsSilent(context, settingsStore)
            ActivityScenario.launch<P14EntryActivity>(Intent(context, P14EntryActivity::class.java)).use {
                waitText("合成记录")
                compose.onNodeWithText("合成记录").performClick()
                compose.onNodeWithText("开始和 AI 聊").performClick()
                val bubble = hasTestTag("native-chat-message") and hasAnyDescendant(hasText("合成会话回复"))
                compose.waitUntil(30_000) {
                    compose.onAllNodes(bubble, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                }
                compose.onNode(bubble, useUnmergedTree = true).assertIsDisplayed()
                assertEquals(1, server.conversationCreates.size)
                assertTrue(server.resumeReads.get() >= 1)
                pressSystemBack()
                waitText("继续和 AI 聊")
                compose.onNodeWithText("继续和 AI 聊").performClick()
                compose.waitUntil(30_000) {
                    compose.onAllNodes(bubble, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                }
                compose.onNode(bubble, useUnmergedTree = true).assertIsDisplayed()
                assertEquals(1, server.conversationCreates.size)
                assertTrue(server.resumeReads.get() >= 2)
            }
        } finally {
            kotlinx.coroutines.runBlocking { settingsStore.update { original } }
            credentials.clear(providerId.toString())
            server.close()
        }
    }
    private fun verifyLegacyNotificationReplayIsSilent(
        context: android.content.Context,
        settings: me.rerere.rikkahub.data.datastore.SettingsStore,
    ) {
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val legacyChannel = "p14_remote_notifications"
        val otherChannel = "synthetic-r4-unrelated"
        nm.createNotificationChannel(android.app.NotificationChannel(legacyChannel, "Legacy", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(android.app.NotificationChannel(otherChannel, "Unrelated", android.app.NotificationManager.IMPORTANCE_LOW))
        val notificationId = "r4-legacy-replay".hashCode()
        val otherId = 12345678
        val chatId = 12345679
        val chatChannel = me.rerere.rikkahub.CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID
        fun post(channel: String, id: Int) {
            nm.notify(id, androidx.core.app.NotificationCompat.Builder(context, channel)
                .setSmallIcon(me.rerere.rikkahub.R.mipmap.ic_launcher_foreground)
                .setContentTitle("Synthetic").build())
        }
        try {
            post(legacyChannel, notificationId)
            post(otherChannel, otherId)
            post(chatChannel, chatId)
            compose.waitUntil(10_000) {
                nm.activeNotifications.map { it.id }.containsAll(listOf(notificationId, otherId, chatId))
            }
            val repo = me.rerere.rikkahub.data.remote.p14.P14RemoteRepository(context, settings, okhttp3.OkHttpClient())
            kotlinx.coroutines.runBlocking {
                repeat(2) {
                    assertTrue(repo.refreshActive())
                    assertNotNull(repo.notification("r4-legacy-replay"))
                }
            }
            val deadline = SystemClock.elapsedRealtime() + 3000
            while (SystemClock.elapsedRealtime() < deadline &&
                (nm.activeNotifications.any { it.notification.channelId == legacyChannel } ||
                    nm.activeNotifications.none { it.id == otherId })) Thread.sleep(50)
            assertFalse("Legacy P14 alerts must not reappear after repeated refresh",
                nm.activeNotifications.any { it.notification.channelId == legacyChannel })
            assertTrue("Chat completion must remain", nm.activeNotifications.any { it.id == chatId && it.notification.channelId == chatChannel })
            assertTrue("Unrelated app notifications must remain", nm.activeNotifications.any { it.id == otherId })
        } finally {
            nm.cancel(notificationId)
            nm.cancel(otherId)
            nm.cancel(chatId)
        }
    }

    @Test fun actualInboxOpensUnboundEntryAndPreservesConflictDraftAcrossRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(Intent(context, P14EntryActivity::class.java))
        try {
            waitText("合成记录")
            compose.onNodeWithText("合成记录").performClick()
            compose.onNodeWithText("开始和 AI 聊").assertIsDisplayed()
            compose.onNodeWithTag("p14-r4-detail-title").performTextReplacement("本机标题")
            compose.waitUntil(30_000) { server.requests.any { it["title"]?.jsonPrimitive?.content == "本机标题" } }
            assertEquals("2026-12-12T04:00:00.123456Z", server.requests.first()["expected_updated_at"]!!.jsonPrimitive.content)
            waitTag("p14-r4-detail-back")
            // A concurrent server update rejects the next save; the client must retain its local edit.
            server.conflict = true
            compose.onNodeWithTag("p14-r4-detail-body").performTextReplacement("冲突草稿")
            waitText("其他设备已修改此记录。本机草稿已保留，未覆盖云端。")
            scenario.recreate()
            waitText("本机标题")
            // Saveable selected identity restores the detail; no conversation is required.
            compose.onNodeWithText("冲突草稿").assertIsDisplayed()
            compose.onNodeWithText("其他设备已修改此记录。本机草稿已保留，未覆盖云端。").assertIsDisplayed()
            assertEquals("合成正文", server.body)
            assertTrue(server.requests.all { it["client_operation_id"]!!.jsonPrimitive.content.isNotBlank() })
        } finally { scenario.close(); credentials.clear(provider); server.close() }
    }
    @Test fun quickAddSurvivesReopenWithoutCreatingChat() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-quick-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        try {
            repeat(3) { cycle ->
                ActivityScenario.launch<P14EntryActivity>(P14WorkspaceNavigation.inboxIntent(context)).use {
                    waitText("合成记录")
                    if (cycle == 0) {
                        compose.onNodeWithTag("p14-r4-add").performClick()
                        waitTag("p14-r4-quick-input")
                        compose.onNodeWithTag("p14-r4-quick-input").performTextInput("新增合成记录")
                        compose.onNodeWithTag("p14-r4-quick-submit").performClick()
                        compose.waitUntil(30_000) { server.createdId != null }
                    }
                    waitTag("p14-r4-row-${server.createdId}")
                    assertEquals(provider, credentials.activeConnection()?.providerId)
                }
            }
            assertTrue(server.conversationCreates.isEmpty())
        } finally { credentials.clear(provider); server.close() }
    }

    @Test fun pairedOldServiceAndAuthOrTemporaryFailuresKeepExistingInbox() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dao = P14ProductDatabase.get(context).dao()
        kotlinx.coroutines.runBlocking {
            dao.upsertEntry(P14EntryEntity("legacy", "兼容记录", 123L))
            dao.upsertConversation(P14ProductConversationEntity("old-chat", "legacy", "legacy-session", null, 123L))
        }
        for (code in listOf(405, 401, 403, 503)) {
            val server = Fixture(r4Failure = code)
            val credentials = P14RuntimeCredentialStore(context)
            val provider = "r4-legacy-$code"
            credentials.save(provider, server.url, "synthetic-device")
            credentials.markActive(provider, server.url)
            val scenario = ActivityScenario.launch<P14EntryActivity>(Intent(context, P14EntryActivity::class.java))
            try {
                waitText("查看旧版本机记录（兼容入口）")
                compose.onNodeWithTag("p14-inbox-add").assertDoesNotExist()
                compose.onNodeWithText("查看旧版本机记录（兼容入口）").performClick()
                waitTag("p14-inbox-item-legacy")
                compose.onNodeWithTag("p14-inbox-item-legacy").performClick()
                waitTag("p14-entry-back")
                compose.onNodeWithTag("p14-entry-back").performClick()
                waitTag("p14-inbox-item-legacy")
                compose.onNodeWithTag("p14-inbox-add").assertIsDisplayed()
            } finally { scenario.close(); credentials.clear(provider); server.close() }
        }
    }
    @Test fun confirmedProfileKeepsItsCachedR4EntryWhenOffline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val provider = "r4-offline-synthetic"
        val credentials = P14RuntimeCredentialStore(context)
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val connection = requireNotNull(credentials.activeConnection())
        kotlinx.coroutines.runBlocking {
            val api = me.rerere.rikkahub.data.remote.p14.P14R4EntryApi(okhttp3.OkHttpClient(), server.url, "synthetic-device")
            assertTrue(me.rerere.rikkahub.data.remote.p14.P14R4CapabilityGate.open(context, connection).resolve { api.probe() })
            me.rerere.rikkahub.data.remote.p14.P14R4EntryStore.open(context, connection).ingest(api.entry("synthetic-unbound"))
        }
        server.close()
        val scenario = ActivityScenario.launch<P14EntryActivity>(Intent(context, P14EntryActivity::class.java))
        try {
            waitText("合成记录")
            compose.onNodeWithText("合成记录").performClick()
            compose.onNodeWithText("开始和 AI 聊").assertIsDisplayed()
        } finally { scenario.close(); credentials.clear(provider) }
    }
    @Test fun pairedR4InboxUsesNativeDrawerAndNativeSettingsGroup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-navigation-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(P14WorkspaceNavigation.inboxIntent(context))
        val oldPreview = P14R4ListPreferences(context).bodyPreview()
        P14R4ListPreferences(context).setBodyPreview(true)
        var stage = "open Inbox"
        var primary: Throwable? = null
        try {
            waitText("合成记录")
            compose.onNodeWithTag("p14-tab-inbox").assertIsSelected()
            stage = "open and dismiss native drawer"
            compose.onNodeWithContentDescription("打开会话抽屉").performClick()
            waitText(context.getString(me.rerere.rikkahub.R.string.chat_page_history))
            compose.onNodeWithText("通知").assertDoesNotExist()
            pressSystemBack()
            waitTextHidden(context.getString(me.rerere.rikkahub.R.string.chat_page_history))
            waitTag("p14-tab-ai")
            compose.onNodeWithTag("p14-tab-ai").assertIsSelected()

            stage = "return from native AI to original Inbox"
            compose.onNodeWithTag("p14-tab-inbox").performClick()
            waitText("合成记录")
            stage = "open native Settings and find P14 group"
            compose.onNodeWithContentDescription("收集箱菜单").performClick()
            compose.onNodeWithText("设置").performClick()
            waitTag("settings-page-list")
            compose.onNodeWithTag("settings-page-list").performScrollToNode(hasText("收集箱（P14）"))
            compose.onNodeWithText("收集箱（P14）").assertIsDisplayed()
            stage = "disable list body preview through native P14 settings"
            compose.onNodeWithTag("settings-page-list").performScrollToNode(hasText("列表正文预览"))
            compose.onNodeWithText("列表正文预览").performClick()
            compose.waitUntil(10_000) { !P14R4ListPreferences(context).bodyPreview() }
            stage = "inspect real R4 Outbox snapshot"
            compose.onNodeWithTag("settings-page-list").performScrollToNode(hasText("同步与重试"))
            waitText("R4 待同步：条目 0 · 新建 0 · 附件 0")
            compose.onNodeWithText("仅统计 R4 本机队列，不含旧版聊天队列").assertIsDisplayed()

            // ActivityScenario owns Inbox, not the Settings Activity on top of it.
            // Return to its resumed state before close() attempts to finish it.
            stage = "leave Settings and resume the Inbox scenario"
            pressSystemBack()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("settings-page-list").fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
            }
            waitTag("p14-tab-ai")
            compose.onNodeWithTag("p14-tab-inbox").performClick()
            waitText("合成记录")
            compose.onNodeWithTag("p14-tab-inbox").assertIsSelected()
            compose.onNodeWithText("合成正文").assertDoesNotExist()
            scenario.recreate()
            waitText("合成记录")
            compose.onNodeWithText("合成正文").assertDoesNotExist()
            compose.onNodeWithText("合成记录").performClick()
            // Presentation preference must never hide or clear the editable source.
            waitText("合成正文")
            compose.onNodeWithTag("p14-r4-detail-body").assertIsDisplayed()
        } catch (error: Throwable) {
            throw AssertionError("P14 native navigation failed at: $stage", error).also { primary = it }
        } finally {
            try {
                scenario.close()
            } catch (cleanup: Throwable) {
                val failure = primary
                if (failure == null) throw cleanup
                failure.addSuppressed(cleanup)
            } finally {
                try { credentials.clear(provider); P14R4ListPreferences(context).setBodyPreview(oldPreview) } finally { server.close() }
            }
        }
    }

    @Test fun actualInboxSwipesAndLongPressUseDurableEntryMutations() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-gestures-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(P14WorkspaceNavigation.inboxIntent(context))
        try {
            val row = "p14-r4-row-synthetic-unbound"
            val ready = "p14-r4-swipe-ready-synthetic-unbound"
            waitTag(ready)
            compose.onNodeWithTag(row).performTouchInput { swipeRight(startX = width * 0.18f, endX = width * 0.82f) }
            compose.waitUntil(30_000) { server.pinned }
            // The fixture records receipt before the client has finished its durable update.
            // Wait for the rendered pin and for the row to re-arm before the next real touch.
            waitText("已置顶")
            waitTag(ready)
            // Left swipe opens actions, it never silently trashes the row.
            compose.onNodeWithTag(row).performTouchInput { swipeLeft(startX = width * 0.82f, endX = width * 0.18f) }
            waitText("打标签")
            assertFalse(server.trashed)
            pressSystemBack()
            waitTextHidden("打标签")
            waitTag(ready)
            compose.onNodeWithTag(row).performTouchInput { longClick() }
            waitText("已选 1 项")
            compose.onNodeWithText("批量完成").performClick()
            compose.waitUntil(30_000) { server.completed }
            waitTag(ready)
            compose.onNodeWithTag(row).performTouchInput { longClick() }
            waitText("已选 1 项")
            compose.onNodeWithText("批量归档").performClick()
            compose.waitUntil(30_000) { server.archived }
            assertFalse(server.trashed)
            assertTrue(server.requests.all { it["client_operation_id"]?.jsonPrimitive?.content?.isNotBlank() == true })
            assertTrue(server.conversationCreates.isEmpty())
        } finally { scenario.close(); credentials.clear(provider); server.close() }
    }

    @Test fun actualEntryDatePickerQuietlyPersistsAndClearsDeadline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-date-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(P14WorkspaceNavigation.inboxIntent(context))
        try {
            waitText("合成记录")
            compose.onNodeWithText("合成记录").performClick()
            waitText("设置日期")
            compose.onNodeWithTag("p14-r4-due-button").performClick()
            tapPlatformDateConfirmation()
            compose.waitUntil(30_000) { server.dueAt != null }
            val savedDate = server.dueAt
            scenario.recreate()
            waitTag("p14-r4-due-clear")
            assertEquals(savedDate, server.dueAt)
            compose.onNodeWithTag("p14-r4-due-clear").performClick()
            compose.waitUntil(30_000) { server.dueAt == null }
            waitText("设置日期")
            assertTrue(server.requests.any { it["clear_due_at"]?.jsonPrimitive?.boolean == true })
            assertTrue(server.conversationCreates.isEmpty())
        } finally { scenario.close(); credentials.clear(provider); server.close() }
    }

    @Test fun longPressAddUsesVoiceEntryAndRespectsDisabledProfile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("p14-native-profile", android.content.Context.MODE_PRIVATE)
        val oldProfile = preferences.getString("active_profile", null)
        val profileStore = me.rerere.rikkahub.data.remote.p14.P14ProfileStore(context)
        val profile = profileStore.exportProfile()
        val disabledProfile = profile.replace("voice: {enabled: true}", "voice: {enabled: false}")
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-voice-entry-synthetic"
        try {
            assertTrue(preferences.edit().putString("active_profile", disabledProfile).commit())
            assertFalse("Synthetic Profile must disable the microphone entry", profileStore.captureEnabled("voice"))
            credentials.save(provider, server.url, "synthetic-device")
            credentials.markActive(provider, server.url)
            ActivityScenario.launch<P14EntryActivity>(P14WorkspaceNavigation.inboxIntent(context)).use {
                val add = hasTestTag("p14-r4-add") and isEnabled()
                compose.waitUntil(30_000) {
                    compose.onAllNodes(add).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
                }
                compose.onNode(add).performTouchInput { longClick() }
                waitTag("p14-r4-quick-sheet")
                val disabled = "录音入口已在 Profile 中关闭"
                waitText(disabled)
                compose.onNodeWithText(disabled).assertIsDisplayed()
                compose.onNodeWithTag("p14-r4-quick-voice").assertIsNotEnabled()
                compose.onNodeWithText("正在录制 AAC / m4a", substring = true).assertDoesNotExist()
                val observedSyncs = server.replayReads.get()
                compose.waitUntil(30_000) { server.replayReads.get() > observedSyncs }
                compose.onNodeWithText(disabled).assertIsDisplayed()
                assertTrue(server.conversationCreates.isEmpty())
            }
        } finally {
            try { credentials.clear(provider); server.close() }
            finally {
                assertTrue(preferences.edit().apply {
                    if (oldProfile == null) remove("active_profile") else putString("active_profile", oldProfile)
                }.commit())
            }
        }
    }

    @Test fun nativeSettingsArchiveAndTrashLinksReuseInboxScopes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-settings-scopes-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(P14WorkspaceNavigation.inboxIntent(context))
        try {
            waitText("合成记录")
            compose.onNodeWithContentDescription("收集箱菜单").performClick()
            compose.onNodeWithText("设置").performClick()
            waitTag("settings-page-list")
            compose.onNodeWithTag("settings-page-list").performScrollToNode(hasText("已归档"))
            compose.onNodeWithText("已归档").performClick()
            waitTag("p14-tab-inbox")
            waitText("已归档")
            compose.onNodeWithText("合成记录").assertDoesNotExist()
            compose.onNodeWithContentDescription("收集箱菜单").performClick()
            compose.onNodeWithText("设置").performClick()
            waitTag("settings-page-list")
            compose.onNodeWithTag("settings-page-list").performScrollToNode(hasText("回收站"))
            compose.onNodeWithText("回收站").performClick()
            waitTag("p14-tab-inbox")
            waitText("回收站")
            compose.onNodeWithText("合成记录").assertDoesNotExist()
            assertTrue(server.conversationCreates.isEmpty())
        } finally { scenario.close(); credentials.clear(provider); server.close() }
    }

    private fun waitTag(tag: String) = compose.waitUntil(30_000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }

    @Test fun nativeFreeAcceptanceDoesNotInsertEntryAndCreatesConversationBeforeFacade() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-free-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, me.rerere.rikkahub.data.remote.p14.P14ProductDatabase::class.java).build()
        try { kotlinx.coroutines.runBlocking {
            val connection = requireNotNull(credentials.activeConnection())
            val api = me.rerere.rikkahub.data.remote.p14.P14R4EntryApi(okhttp3.OkHttpClient(), server.url, "synthetic-device")
            assertTrue(me.rerere.rikkahub.data.remote.p14.P14R4CapabilityGate.open(context, connection).resolve { api.probe() })
            val product = me.rerere.rikkahub.data.remote.p14.P14ProductRepository(context, okhttp3.OkHttpClient(), db)
            val external = java.util.UUID.randomUUID().toString()
            val accepted = product.acceptRikkaMessage(external, external,
                me.rerere.ai.ui.UIMessage(role = me.rerere.ai.core.MessageRole.USER, parts = listOf(me.rerere.ai.ui.UIMessagePart.Text("合成自由对话"))), null, null)
            assertEquals("", accepted.entryId)
            assertEquals("CREATE_FREE_CONVERSATION_WITH_MESSAGE", db.dao().pendingOutbox().single().operationType)
            assertNull(db.dao().entry(accepted.entryId))
            assertTrue(db.dao().observeEntries().first().isEmpty())
            product.ensureR4NativeConversation(external)
            assertEquals(accepted.conversationId, server.conversationCreates.single()["conversation_id"]!!.jsonPrimitive.content)
            assertFalse(server.conversationCreates.single().containsKey("entry_id"))
            assertTrue(server.requests.isEmpty())
        } } finally { db.close(); credentials.clear(provider); server.close() }
    }
    @Test fun quickAddAndUnboundDetailExposePhotoScanFileAndVoiceContracts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture()
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-media-controls-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(Intent(context, P14EntryActivity::class.java))
        try {
            waitText("合成记录")
            compose.onNodeWithText("合成记录").performClick()
            listOf("照片", "扫描", "文件", "录音").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
            compose.onNodeWithText("开始和 AI 聊").assertIsDisplayed()
            compose.onNodeWithContentDescription("返回收集箱").performClick()
            compose.onNodeWithTag("p14-r4-add").performClick()
            waitTag("p14-r4-quick-sheet")
            listOf("p14-r4-quick-photo", "p14-r4-quick-scan", "p14-r4-quick-file", "p14-r4-quick-voice")
                .forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
            compose.onNodeWithTag("p14-r4-quick-input").performTextInput("离线附件草稿")
            scenario.recreate()
            waitTag("p14-r4-quick-sheet")
            compose.onNodeWithText("离线附件草稿").assertIsDisplayed()
            assertTrue(server.conversationCreates.isEmpty())
        } finally { scenario.close(); credentials.clear(provider); server.close() }
    }

    @Test fun nativeDrawerReadsRemoteFreeHistoryWithoutCreatingAnEntryOrConversation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture(withRemoteHistory = true)
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-remote-history-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(Intent(context, P14EntryActivity::class.java))
        try {
            waitText("合成记录")
            compose.onNodeWithContentDescription("打开会话抽屉").performClick()
            waitText("P14 同步历史")
            compose.onNodeWithText("自由").performClick()
            waitText("来自另一台设备的自由对话")
            compose.onNodeWithText("来自另一台设备的自由对话").performClick()
            waitText("异设备合成回复")
            compose.onNodeWithText("自由对话 · 同步历史").assertIsDisplayed()
            compose.onNodeWithText("异设备合成回复").assertIsDisplayed()
            assertTrue(server.remoteHistoryReads.any { it == "/v1/conversations/free-remote/messages" })
            assertTrue(server.remoteHistoryWrites.isEmpty())
            assertTrue(server.conversationCreates.isEmpty())
            // An older paired endpoint must not turn Continue into a newly created chat.
            val dao = me.rerere.rikkahub.data.remote.p14.P14ProductDatabase.get(context).dao()
            val before = kotlinx.coroutines.runBlocking { dao.localConversations().map { it.conversationId }.toSet() }
            compose.onNodeWithText("继续和 AI 聊").performClick()
            waitText("暂时无法安全续聊，请检查连接和 P14 助手后重试")
            val after = kotlinx.coroutines.runBlocking { dao.localConversations().map { it.conversationId }.toSet() }
            assertEquals(before, after)
            assertTrue(server.remoteHistoryWrites.isEmpty())
            assertTrue(server.conversationCreates.isEmpty())
            compose.onNodeWithText("关闭").performClick()
            waitTextHidden("自由对话 · 同步历史")
            pressSystemBack()
            waitTextHidden("P14 同步历史")
            waitTag("p14-tab-ai")
        } finally { scenario.close(); credentials.clear(provider); server.close() }
    }

    @Test fun verifiedRemoteFreeHistoryProjectsIntoNativeActivityAndPreservesServerIdentity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture(withRemoteHistory = true, supportsResume = true)
        val store = org.koin.core.context.GlobalContext.get().get<me.rerere.rikkahub.data.datastore.SettingsStore>()
        val native = org.koin.core.context.GlobalContext.get().get<me.rerere.rikkahub.data.repository.ConversationRepository>()
        val credentials = P14RuntimeCredentialStore(context)
        val providerId = kotlin.uuid.Uuid.random()
        val model = me.rerere.ai.provider.Model(modelId = "p14-hermes")
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, me.rerere.rikkahub.data.remote.p14.P14ProductDatabase::class.java).build()
        var nativeId: kotlin.uuid.Uuid? = null
        val original = kotlinx.coroutines.runBlocking { store.awaitLoaded() }
        try {
            val assistant = original.assistants.first { it.id == original.assistantId }.copy(chatModelId = model.id)
            val settings = original.copy(providers = listOf(me.rerere.ai.provider.ProviderSetting.OpenAI(
                id = providerId, models = listOf(model), baseUrl = server.url, apiKey = "synthetic-device")),
                assistants = original.assistants.map { if (it.id == assistant.id) assistant else it })
            credentials.save(providerId.toString(), server.url, "synthetic-device")
            credentials.markActive(providerId.toString(), server.url)
            kotlinx.coroutines.runBlocking {
                store.update { settings }
                val connection = requireNotNull(credentials.activeConnection())
                val api = me.rerere.rikkahub.data.remote.p14.P14R4EntryApi(okhttp3.OkHttpClient(), server.url, "synthetic-device")
                assertTrue(me.rerere.rikkahub.data.remote.p14.P14R4CapabilityGate.open(context, connection).resolve { api.probe() })
                val product = me.rerere.rikkahub.data.remote.p14.P14ProductRepository(context, okhttp3.OkHttpClient(), db)
                nativeId = product.adoptR4Conversation("free-remote", settings, native)
                val id = requireNotNull(nativeId)
                assertEquals("free-remote", product.nativeResumeId(id.toString(), providerId.toString()))
                val projected = requireNotNull(native.getConversationById(id))
                native.updateConversation(projected.copy(messageNodes = projected.messageNodes.map { node ->
                    node.copy(messages = node.messages.map { message -> message.copy(
                        translation = "synthetic retained metadata",
                        parts = message.parts + me.rerere.ai.ui.UIMessagePart.Reasoning("synthetic retained reasoning"),
                    ) })
                }))
                assertEquals(id, product.adoptR4Conversation("free-remote", settings, native))
                val refreshed = requireNotNull(native.getConversationById(id)).messageNodes.single().currentMessage
                assertEquals("synthetic retained metadata", refreshed.translation)
                assertTrue(refreshed.parts.any { it is me.rerere.ai.ui.UIMessagePart.Reasoning })
                assertEquals("remote-assistant", product.historicalMessageTarget(id.toString(), refreshed.id)?.messageId)
                val attachmentKey = me.rerere.rikkahub.data.remote.p14.p14HistoryAttachmentKey("remote-assistant", "fixture-audio")
                val locator = product.materializeHistoricalAttachment(id.toString(), refreshed.id, attachmentKey)
                assertEquals("P14 sample", java.io.File(requireNotNull(locator.path)).readText())
                assertEquals(listOf("/v1/attachments/fixture-audio", "/v1/attachments/fixture-audio/content"), server.historyMediaReads)
                assertTrue(runCatching {
                    product.materializeHistoricalAttachment(id.toString(), kotlin.uuid.Uuid.random(), attachmentKey)
                }.isFailure)
                server.resumeOffline = true
                val accepted = product.acceptRikkaMessage(id.toString(), id.toString(),
                    me.rerere.ai.ui.UIMessage(role = me.rerere.ai.core.MessageRole.USER,
                        parts = listOf(me.rerere.ai.ui.UIMessagePart.Text("同一会话的合成后续"))), assistant.id.toString(), model.id.toString())
                assertEquals("free-remote", accepted.conversationId)
                assertEquals("", accepted.entryId)
                assertEquals("free-remote", db.dao().pendingOutbox().single().conversationId)
                assertEquals("SEND_MESSAGE", db.dao().pendingOutbox().single().operationType)
                assertTrue(db.dao().observeEntries().first().isEmpty())
                assertTrue(server.conversationCreates.isEmpty())
            }
            ActivityScenario.launch<me.rerere.rikkahub.RouteActivity>(Intent(context, me.rerere.rikkahub.RouteActivity::class.java)
                .putExtra("conversationId", requireNotNull(nativeId).toString())).use {
                val messageBubble = hasTestTag("native-chat-message") and
                    hasAnyDescendant(hasText("异设备合成回复"))
                compose.waitUntil(30_000) {
                    compose.onAllNodes(messageBubble, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                // Match one actual message row, not multiple nested semantics for its text.
                compose.onNode(messageBubble, useUnmergedTree = true).assertIsDisplayed()
                compose.onNode(hasText("合成旧录音.m4a") and hasAnyAncestor(messageBubble),
                    useUnmergedTree = true).assertIsDisplayed()
            }
        } finally {
            kotlinx.coroutines.runBlocking {
                nativeId?.let { native.getConversationById(it)?.let { conversation -> native.deleteConversation(conversation) } }
                store.update { original }
            }
            db.close(); credentials.clear(providerId.toString()); server.close()
        }
    }

    @Test fun actualTagEditorUsesGuardedWriteAndKeepsDraftAfterConflict() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = Fixture(withGuardedTags = true)
        val credentials = P14RuntimeCredentialStore(context)
        val provider = "r4-guarded-tags-synthetic"
        credentials.save(provider, server.url, "synthetic-device")
        credentials.markActive(provider, server.url)
        val scenario = ActivityScenario.launch<P14EntryActivity>(Intent(context, P14EntryActivity::class.java))
        try {
            waitText("合成记录")
            compose.onNodeWithText("合成记录").performClick()
            compose.onNodeWithTag("p14-r4-detail-more").performClick()
            compose.onNodeWithText("编辑标签").performClick()
            waitTag("p14-r4-tag-sheet")
            compose.onNodeWithTag("p14-r4-tag-input").performTextReplacement("人工")
            compose.onNodeWithTag("p14-r4-tag-apply").performClick()
            compose.waitUntil(30_000) { server.tagWrites.any { it["tags"]?.jsonArray?.singleOrNull()?.jsonPrimitive?.content == "人工" } }
            assertEquals(
                "2026-12-12T04:00:00.123456Z",
                server.tagWrites.first()["expected_updated_at"]?.jsonPrimitive?.content,
            )
            waitText("AI #合成")
            waitText("#人工")
            server.tagConflict = true
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("p14-r4-detail-more") and isEnabled()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            compose.onNodeWithTag("p14-r4-detail-more").performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasText("编辑标签") and isEnabled())
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            compose.onNodeWithText("编辑标签").performSemanticsAction(SemanticsActions.OnClick) { it.invoke() }
            waitTag("p14-r4-tag-sheet")
            compose.onNodeWithText("✓ #人工").performClick()
            compose.onNodeWithTag("p14-r4-tag-input").performTextReplacement("本机保留")
            compose.onNodeWithTag("p14-r4-tag-apply").performClick()
            waitText("其他设备已修改此记录。本机草稿已保留，未覆盖云端。")
            waitText("AI #合成")
            waitText("#本机保留")
            assertEquals(listOf("人工"), server.acceptedManualTags)
            assertTrue(server.legacyTagWrites.isEmpty())
            assertTrue(server.conversationCreates.isEmpty())
        } finally { scenario.close(); credentials.clear(provider); server.close() }
    }

    /** Send the user-visible Android Back action without binding it to Espresso's chosen View root. */
    private fun pressSystemBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        compose.waitUntil(15_000) {
            automation.rootInActiveWindow?.packageName?.toString() == instrumentation.targetContext.packageName
        }
        val down = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            assertTrue("System Back input was not delivered", automation.injectInputEvent(
                KeyEvent(down, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_BACK, 0), true))
        }
    }

    /** Locate the actual platform dialog button, then tap its visible target; no fixed coordinates. */
    private fun tapPlatformDateConfirmation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val packageName = instrumentation.targetContext.packageName
        val serviceInfo = automation.serviceInfo
        val originalFlags = serviceInfo.flags
        serviceInfo.flags = originalFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = serviceInfo
        try {
            var target: Rect? = null
            compose.waitUntil(15_000) {
                target = automation.windows.asSequence()
                    .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .mapNotNull { it.root }
                    .flatMap { it.findAccessibilityNodeInfosByViewId("android:id/button1").asSequence() }
                    .filter { it.packageName?.toString() == packageName && it.isVisibleToUser && it.isEnabled && it.isClickable }
                    .map { node -> Rect().also { node.getBoundsInScreen(it) } }
                    .filterNot { it.isEmpty }
                    .singleOrNull()
                target != null
            }
            val bounds = requireNotNull(target)
            val down = SystemClock.uptimeMillis()
            for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try {
                    assertTrue("Date confirmation input was not delivered", automation.injectInputEvent(event, true))
                } finally { event.recycle() }
            }
        } finally {
            serviceInfo.flags = originalFlags
            automation.serviceInfo = serviceInfo
        }
    }

    private fun waitTextHidden(text: String) = compose.waitUntil(15_000) {
        compose.onNodeWithText(text).isNotDisplayed()
    }

    private fun waitText(text: String) = compose.waitUntil(30_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }
    private class Fixture(
        private val r4Failure: Int? = null,
        private val withRemoteHistory: Boolean = false,
        private val withGuardedTags: Boolean = false,
        private val supportsResume: Boolean = false,
        private val supportsEntryChat: Boolean = false,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/v1"
        val requests = CopyOnWriteArrayList<JsonObject>()
        val conversationCreates = CopyOnWriteArrayList<JsonObject>()
        val remoteHistoryReads = CopyOnWriteArrayList<String>()
        val remoteHistoryWrites = CopyOnWriteArrayList<String>()
        val historyMediaReads = CopyOnWriteArrayList<String>()
        val replayReads = java.util.concurrent.atomic.AtomicInteger(0)
        val resumeReads = java.util.concurrent.atomic.AtomicInteger(0)
        @Volatile private var entryBound = false
        @Volatile var createdId: String? = null
        private var createdEntry: JsonObject? = null
        val tagWrites = CopyOnWriteArrayList<JsonObject>()
        val legacyTagWrites = CopyOnWriteArrayList<String>()
        @Volatile var resumeOffline = false
        @Volatile var tagConflict = false
        @Volatile var acceptedManualTags = emptyList<String>()
        @Volatile var conflict = false
        @Volatile var body = "合成正文"
        @Volatile private var title = "合成记录"
        @Volatile var completed = false
        @Volatile var pinned = false
        @Volatile var archived = false
        @Volatile var trashed = false
        @Volatile var dueAt: String? = null
        @Volatile private var version = "2026-12-12T04:00:00.123456Z"
        @Volatile private var open = true
        init { thread(isDaemon = true) { while (open) try { val client = socket.accept(); thread(isDaemon = true) {
            try { client.use(::handle) } catch (_: java.io.IOException) { /* Activity teardown can close an in-flight socket. */ }
        } } catch (_: Exception) { } } }
        private fun entry() = buildJsonObject {
            put("entry_id", "synthetic-unbound"); put("title", title); put("body_text", body)
            put("updated_at", version); put("conversation_id", if (entryBound) JsonPrimitive("entry-chat") else JsonNull)
            put("due_at", dueAt?.let(::JsonPrimitive) ?: JsonNull)
            put("completed", completed); put("pinned", pinned); put("archived", archived); put("trashed", trashed)
            put("tags", if (withGuardedTags) JsonArray(
                listOf(buildJsonObject { put("name", "合成"); put("source", "ai") }) +
                    acceptedManualTags.map { tag -> buildJsonObject { put("name", tag); put("source", "manual") } },
            ) else JsonArray(emptyList()))
            put("subtasks", JsonArray(emptyList())); put("attachments", JsonArray(emptyList()))
        }.toString()
        @Synchronized private fun response(method: String, path: String, payload: String, authorization: String?): Pair<Int, String> {
            val route = path.substringBefore('?')
            if (method == "POST" && route == "/v1/corpus/entries") {
                val request = Json.parseToJsonElement(payload).jsonObject
                if (request["client_operation_id"]?.jsonPrimitive?.content.isNullOrBlank() ||
                    request["body_text"]?.jsonPrimitive?.content != "新增合成记录") return 400 to "{}"
                val id = request.getValue("entry_id").jsonPrimitive.content
                createdEntry = JsonObject(Json.parseToJsonElement(entry()).jsonObject + request)
                createdId = id
                return 200 to createdEntry.toString()
            }
            if (method == "GET" && route == "/v1/notifications")
                return 200 to """[{"notification_id":"r4-legacy-replay","producer_id":"fixture","producer_event_id":"fixture-event","title":"Old alert","body":"Old body","severity":"INFO","state":"UNREAD","revision":1,"created_at":"2026-12-12T00:00:00Z","updated_at":"2026-12-12T00:00:00Z"}]"""
            if (method == "GET" && route == "/v1/remote-runtime/session" && resumeOffline) return 503 to "{}"
            if (method == "GET" && route == "/v1/remote-runtime/session" && supportsResume) {
                resumeReads.incrementAndGet()
                if (supportsEntryChat && entryBound) return 200 to """{"conversation_id":"entry-chat","entry_id":"synthetic-unbound"}"""
                return 200 to """{"conversation_id":"free-remote","entry_id":null}"""
            }
            if (method == "GET" && route == "/v1/conversations/entry-chat/messages" && supportsEntryChat)
                return 200 to """{"conversation_id":"entry-chat","entry_id":"synthetic-unbound","title":"合成记录","items":[{"message_id":"entry-chat-response","conversation_id":"entry-chat","role":"assistant","body_text":"合成会话回复","tombstone":false,"attachments":[]}],"has_more":false,"next_offset":1}"""
            if (route == "/v1/entries/synthetic-unbound/tags") {
                if (method == "PUT") legacyTagWrites.add(route)
                if (method != "PATCH" || !withGuardedTags) return 405 to "{}"
                val tags = Json.parseToJsonElement(payload).jsonObject
                tagWrites.add(tags)
                if (tagConflict || tags["expected_updated_at"]?.jsonPrimitive?.content != version) return 409 to "{}"
                acceptedManualTags = tags.getValue("tags").jsonArray.map { it.jsonPrimitive.content }
                version = "2026-12-12T06:00:00.123457Z"
                return 200 to entry()
            }
            if (method == "GET" && route in listOf("/v1/attachments/fixture-audio", "/v1/attachments/fixture-audio/content")) {
                if (!supportsResume || authorization != "Bearer synthetic-device") return 401 to "{}"
                historyMediaReads.add(route)
                if (route.endsWith("/content")) return 200 to "P14 sample"
                return 200 to """{"attachment_id":"fixture-audio","state":"READY","byte_size":10}"""
            }
            if (route == "/v1/conversations/free-remote/messages") {
                if (method != "GET") {
                    remoteHistoryWrites.add(route)
                    return 405 to "{}"
                }
                remoteHistoryReads.add(route)
                if (!withRemoteHistory) return 404 to "{}"
                return 200 to """{"conversation_id":"free-remote","entry_id":null,"items":[{"message_id":"remote-assistant","conversation_id":"free-remote","role":"assistant","body_text":"异设备合成回复","tombstone":false,"attachments":${if (supportsResume) """[{"attachment_id":"fixture-audio","kind":"VOICE","mime_type":"audio/mp4","file_name":"合成旧录音.m4a","byte_size":10,"content_url":"https://p14.invalid/must-not-use"}]""" else "[]"}}],"has_more":false,"next_offset":1}"""
            }
            if (method == "GET" && route == "/v1/conversations") {
                if (withRemoteHistory && path.contains("folder=free")) {
                    return 200 to """{"items":[{"conversation_id":"free-remote","entry_id":null,"folder":"free","title":"来自另一台设备的自由对话","pinned":false,"archived":false,"message_count":1,"updated_at":"2026-12-12T04:00:00.123456Z"}]}"""
                }
                return 200 to """{"items":[]}"""
            }
            if (method == "POST" && path == "/v1/conversations") {
                val create = Json.parseToJsonElement(payload).jsonObject
                conversationCreates.add(create)
                if (supportsEntryChat && create["entry_id"]?.jsonPrimitive?.contentOrNull == "synthetic-unbound") {
                    entryBound = true
                    return 200 to """{"conversation_id":"entry-chat","entry_id":"synthetic-unbound"}"""
                }
                return 200 to buildJsonObject { put("conversation_id", create["conversation_id"]!!); put("entry_id", JsonNull) }.toString()
            }
            if (method == "GET" && path.substringBefore('?') == "/v1/entries" && r4Failure != null) return r4Failure to "{}"
            if (method == "GET" && path.substringBefore('?') == "/v1/entries") return 200 to """{"items":[${entry()}${createdEntry?.let { ",$it" }.orEmpty()}],"has_more":false,"offset":0,"total":${if (createdEntry == null) 1 else 2},"limit":${if (path.contains("limit=1&") || path.endsWith("limit=1")) 1 else 100}}"""
            if (method == "GET" && path.substringBefore('?') == "/v1/sync/events") {
                replayReads.incrementAndGet()
                return 200 to """{"events":[],"next_after":0,"watermark":0,"has_more":false}"""
            }
            if (method == "GET" && path == "/v1/entries/synthetic-unbound") return 200 to entry()
            if (method == "PATCH" && path == "/v1/entries/synthetic-unbound") {
                val patch = Json.parseToJsonElement(payload).jsonObject
                requests.add(patch)
                if (conflict) return 409 to "{}"
                if (patch["expected_updated_at"]?.jsonPrimitive?.content != version) return 409 to "{}"
                patch["title"]?.jsonPrimitive?.content?.let { title = it }
                patch["body_text"]?.jsonPrimitive?.content?.let { body = it }
                patch["completed"]?.jsonPrimitive?.boolean?.let { completed = it }
                patch["pinned"]?.jsonPrimitive?.boolean?.let { pinned = it }
                patch["archived"]?.jsonPrimitive?.boolean?.let { archived = it }
                patch["trashed"]?.jsonPrimitive?.boolean?.let { trashed = it }
                if (patch["clear_due_at"]?.jsonPrimitive?.boolean == true) dueAt = null
                else patch["due_at"]?.jsonPrimitive?.contentOrNull?.let { dueAt = it }
                version = java.time.Instant.parse(version).plusNanos(1000).toString()
                return 200 to entry()
            }
            return 404 to "{}"
        }
        private fun handle(client: Socket) {
            client.soTimeout = 10_000
            val input = client.getInputStream().buffered()
            val header = java.io.ByteArrayOutputStream()
            while (true) {
                val byte = input.read(); if (byte < 0) return
                header.write(byte)
                val bytes = header.toByteArray()
                if (bytes.size >= 4 && bytes.takeLast(4) == listOf<Byte>(13, 10, 13, 10)) break
                check(bytes.size < 65_536)
            }
            val lines = header.toString(Charsets.US_ASCII.name()).split("\r\n")
            val first = lines.first().split(' ')
            val length = lines.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
            val bytes = ByteArray(length)
            var count = 0
            while (count < length) { val n = input.read(bytes, count, length - count); if (n < 0) return; count += n }
            val authorization = lines.firstOrNull { it.startsWith("Authorization:", true) }?.substringAfter(':')?.trim()
            val (code, json) = response(first[0], first[1], bytes.toString(Charsets.UTF_8), authorization)
            val data = json.toByteArray(Charsets.UTF_8)
            client.getOutputStream().apply {
                write("HTTP/1.1 $code Synthetic\r\nContent-Type: application/json\r\n${if (supportsResume) "X-P14-Conversation-Resume: 1\r\n" else ""}Content-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(data); flush()
            }
        }
        override fun close() { open = false; socket.close() }
    }
}
