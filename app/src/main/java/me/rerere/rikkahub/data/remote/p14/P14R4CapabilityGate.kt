package me.rerere.rikkahub.data.remote.p14

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest

/** Positive evidence is scoped to endpoint, provider and credential identity, never just pairing. */
internal class P14R4CapabilityGate(private val read: () -> Boolean, private val write: (Boolean) -> Unit) {
    fun confirmed(): Boolean = read()
    suspend fun resolve(probe: suspend () -> Unit): Boolean {
        val previous = confirmed()
        return try {
            probe()
            write(true)
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: P14R4HttpFailure) {
            if (failure.status in setOf(404, 405, 410)) { write(false); false } else previous
        } catch (_: IllegalArgumentException) { write(false); false } // Invalid transport/schema is never capability evidence.
        catch (_: Exception) { previous } // Offline only preserves a previously confirmed profile.
    }
    companion object {
        fun open(context: Context, connection: P14RuntimeConnection): P14R4CapabilityGate {
            val prefs = context.getSharedPreferences("p14-r4-capability-v1", Context.MODE_PRIVATE)
            val key = MessageDigest.getInstance("SHA-256").digest(
                (connection.baseUrl + "\n" + connection.providerId + "\n" + connection.bearerToken).toByteArray()
            ).joinToString("") { "%02x".format(it) }
            return P14R4CapabilityGate({ prefs.getBoolean(key, false) }, { check(prefs.edit().putBoolean(key, it).commit()) })
        }
    }
}

/** Optional R4 work cannot block or fail the established replay/outbox path. */
internal suspend fun p14WithOptionalR4(legacy: suspend () -> Unit, r4: suspend () -> Unit) {
    legacy()
    try { r4() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { /* R4 queue remains durable; retry on a later worker pass. */ }
}
