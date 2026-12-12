package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class P14R4CompatibilityTest {
    @Test fun pairingAuthErrorsOfflineAndOldEndpointsNeverGrantCapability() = runTest {
        for (code in listOf(401, 403, 404, 405, 500, 503)) {
            var confirmed = false
            val gate = P14R4CapabilityGate({ confirmed }, { confirmed = it })
            assertFalse(gate.resolve { throw P14R4HttpFailure(code) })
            assertFalse(confirmed)
        }
        val unknown = P14R4CapabilityGate({ false }, { fail("Offline cannot establish support") })
        assertFalse(unknown.resolve { throw IOException("offline") })
    }
    @Test fun positiveEvidenceSurvivesRestartOfflineButExplicitUnsupportedRevokes() = runTest {
        var persisted = false
        P14R4CapabilityGate({ persisted }, { persisted = it }).resolve { }
        val reopened = P14R4CapabilityGate({ persisted }, { persisted = it })
        assertTrue(reopened.resolve { throw IOException("offline") })
        assertFalse(reopened.resolve { throw P14R4HttpFailure(405) })
        assertFalse(persisted)
        assertFalse(reopened.resolve { throw IOException("offline again") })
    }
    @Test fun strictTransportOrMalformedEvidenceCannotEnableR4() = runTest {
        var persisted = true
        val gate = P14R4CapabilityGate({ persisted }, { persisted = it })
        assertFalse(gate.resolve { throw IllegalArgumentException("TLS required") })
        assertFalse(persisted)
    }
    @Test fun optionalR4FailuresNeverPreventLegacyReplayAndOutbox() = runTest {
        for (error in listOf(IOException("offline"), P14R4HttpFailure(401), IllegalArgumentException("TLS"))) {
            val calls = mutableListOf<String>()
            p14WithOptionalR4(legacy = { calls += "replay"; calls += "outbox" }, r4 = { calls += "r4"; throw error })
            assertEquals(listOf("replay", "outbox", "r4"), calls)
        }
        assertTrue(runCatching { p14WithOptionalR4({}, { throw CancellationException() }) }.exceptionOrNull() is CancellationException)
    }
    @Test fun writerSerializesEditsAndBarrierMakesReopenObserveLastAcceptedDraft() = runTest {
        var disk: String? = null
        val store = P14R4EntryStore({ disk }, { disk = it })
        store.ingest(P14R4Entry("e", "title", "body", "server-version"))
        val writer = P14R4EditWriter(backgroundScope)
        writer.submit { store.edit("e", "one", "first") }
        val last = writer.submit { store.edit("e", "two", "last") }
        runCurrent()
        last.await(); writer.awaitPersisted()
        assertEquals("last", P14R4EntryStore({ disk }, { disk = it }).entries().single().draftBody)
    }
    @Test fun failedWriteBlocksExitBarrierAndRetriedDraftSurvivesReopen() = runTest {
        val writer = P14R4EditWriter(backgroundScope)
        val failed = writer.submit { throw IOException("disk full") }
        runCurrent()
        assertTrue(runCatching { failed.await() }.exceptionOrNull() is IOException)
        assertTrue(runCatching { writer.awaitPersisted() }.exceptionOrNull() is IOException)
        var disk = ""
        val retry = writer.submit { disk = "latest draft" }
        runCurrent(); retry.await(); writer.awaitPersisted()
        assertEquals("latest draft", disk)
    }
}
