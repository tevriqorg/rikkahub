package me.rerere.rikkahub.data.remote.p14

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantRuntimeMode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.service.ChatService
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.uuid.Uuid

/** Run A and B on separate clean synthetic app installations against the same host fixture. */
@RunWith(AndroidJUnit4::class)
class P14NativeGenerationInstrumentedTest {
    @Test fun nativeSendCompletesExistingEntryAndFreeConversationWithoutForks() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val device = args.getString("p14SyntheticDevice")
        assertTrue("Requires explicit isolated synthetic device A or B", device in setOf("A", "B"))
        val label = requireNotNull(device)
        val port = (args.getString("p14SyntheticPort") ?: "18514").toInt()
        require(port in 1024..65535)
        // The fixture address is fixed to loopback. A private service URL is never accepted.
        val base = "http://127.0.0.1:$port/v1"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val credentials = P14RuntimeCredentialStore(context)
        val database = P14ProductDatabase.get(context)
        val dao = database.dao()
        assertNull("Use a fresh synthetic installation; never clear an existing user's data", credentials.activeConnection())
        assertTrue("Use a fresh synthetic P14 database", dao.localConversations().isEmpty())
        val koin = GlobalContext.get()
        val settingsStore = koin.get<SettingsStore>()
        val native = koin.get<ConversationRepository>()
        val chat = koin.get<ChatService>()
        val original = settingsStore.awaitLoaded()
        val providerId = Uuid.random()
        val model = Model(modelId = "p14-hermes")
        val assistant = Assistant(name = "Synthetic native device $label", chatModelId = model.id,
            runtimeMode = AssistantRuntimeMode.REMOTE, streamOutput = true)
        val provider = ProviderSetting.OpenAI(id = providerId, models = listOf(model),
            baseUrl = base, apiKey = p14DeviceCredentialMarker(providerId.toString()))
        val settings = original.copy(providers = listOf(provider), assistants = listOf(assistant),
            assistantId = assistant.id, chatModelId = model.id)
        val http = OkHttpClient()
        val product = P14ProductRepository(context, http)
        val acquired = mutableListOf<Uuid>()
        try {
            settingsStore.update { settings }
            credentials.save(providerId.toString(), base, "synthetic-device-$label")
            credentials.markActive(providerId.toString(), base)
            val connection = requireNotNull(credentials.activeConnection())
            val api = P14R4EntryApi(http, base, connection.bearerToken)
            assertTrue(P14R4CapabilityGate.open(context, connection).resolve { api.probe() })
            for ((serverId, entryId) in listOf("existing-entry-chat" to "existing-entry", "existing-free-chat" to null)) {
                val localId = product.adoptR4Conversation(serverId, settings, native)
                acquired += localId
                chat.addConversationReference(localId)
                chat.initializeConversation(localId)
                assertEquals(serverId, product.nativeResumeId(localId.toString(), providerId.toString()))
                chat.clearAllErrors()
                val question = "$label:$serverId:native-send"
                val expected = "deterministic final:$question"
                // This is the app's production text-send queue and generation loop. No fake ChatService.
                val drain = launch(Dispatchers.IO) {
                    while (isActive) {
                        product.syncAndFlushActive()
                        delay(250)
                    }
                }
                try {
                    chat.sendMessage(localId, listOf(UIMessagePart.Text(question)))
                    withTimeout(60_000) {
                        for (draft in listOf("synthetic initial draft:$question", "synthetic rewritten draft:$question")) {
                            chat.getConversationFlow(localId).first { conversation ->
                                conversation.currentMessages.any { it.role == MessageRole.ASSISTANT && it.toText() == draft }
                            }
                        }
                        chat.getConversationFlow(localId).first { conversation ->
                            conversation.currentMessages.any { it.role == MessageRole.ASSISTANT && it.toText() == expected }
                        }
                        while (dao.pendingOutbox().any { it.conversationId == serverId }) delay(100)
                    }
                } finally { drain.cancelAndJoin() }
                product.replayActive()
                chat.getP14RemoteActivityStatusLines(localId)
                val projected = chat.getConversationFlow(localId).value.currentMessages
                assertEquals(1, projected.count { it.role == MessageRole.USER && it.toText() == question })
                assertEquals(1, projected.count { it.role == MessageRole.ASSISTANT && it.toText() == expected })
                assertTrue("Provisional snapshots must not survive finalization", projected.none {
                    it.role == MessageRole.ASSISTANT && it.toText().startsWith("synthetic ") && it.toText().endsWith(question)
                })
                val generatedBodies = projected.filter { it.role == MessageRole.ASSISTANT && it.toText().startsWith("deterministic final:") }.map { it.toText() }
                assertEquals("Replay must not duplicate an earlier device's final", generatedBodies.size, generatedBodies.distinct().size)
                assertEquals(1, dao.listMessages(serverId).count { it.role == "user" && it.bodyText == question })
                assertEquals(1, dao.listMessages(serverId).count { it.role == "assistant" && it.bodyText == expected })
                assertTrue(chat.errors.value.none { it.conversationId == localId })
                val binding = requireNotNull(dao.conversationByLocalId(localId.toString()))
                assertEquals(serverId, binding.conversationId)
                assertEquals(entryId.orEmpty(), binding.entryId)
                android.util.Log.i("P14_NATIVE_GENERATION", "device=$label conversation=$serverId native SSE/final/outbox PASS")
            }
            val evidence = withContext(Dispatchers.IO) {
                http.newCall(Request.Builder().url("http://127.0.0.1:$port/__evidence")
                    .header("X-Synthetic-Fixture", "p14-native-generation").build()).execute().use {
                    check(it.isSuccessful); Json.parseToJsonElement(it.body.string()).jsonObject
                }
            }
            assertEquals(listOf("existing-entry"), evidence.getValue("entry_ids").jsonArray.map { it.jsonPrimitive.content })
            assertEquals(setOf("existing-entry-chat", "existing-free-chat"), evidence.getValue("conversation_ids").jsonArray.map { it.jsonPrimitive.content }.toSet())
            assertTrue(evidence.getValue("violations").jsonArray.isEmpty())
            val turns = evidence.getValue("turns").jsonArray.map { it.jsonObject }.filter { it.getValue("device").jsonPrimitive.content == label }
            assertEquals(2, turns.size)
            for (turn in turns) {
                assertEquals(1, turn.getValue("completion_attempts").jsonPrimitive.int)
                assertEquals(1, turn.getValue("operation_ids").jsonArray.size)
                val order = turn.getValue("accepted_order").jsonArray.map { it.jsonPrimitive.content }
                assertEquals(if (label == "A") listOf("completion", "rest") else listOf("rest", "completion"), order)
                assertTrue(turn.getValue("rest_attempts").jsonPrimitive.int >= if (label == "B") 2 else 1)
            }
            assertEquals(setOf("existing-entry"), dao.observeEntries().first().map { it.entryId }.toSet())
            assertEquals(setOf("existing-entry-chat", "existing-free-chat"), dao.localConversations().map { it.conversationId }.toSet())
        } finally {
            acquired.forEach { chat.removeConversationReference(it) }
            credentials.clear(providerId.toString())
            settingsStore.update { original }
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }
}
