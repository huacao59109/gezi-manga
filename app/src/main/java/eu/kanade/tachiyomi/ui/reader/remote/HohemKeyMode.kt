package eu.kanade.tachiyomi.ui.reader.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hohem Joy sends 0x4A on foreground/background transitions. The Q still reports
 * clicks on FFE2, but suppresses the multi-click HID shortcuts that can launch
 * the system camera before Android dispatches them to the reader.
 */
internal class HohemKeyMode(private val write: (ByteArray) -> Boolean) {
    private var result: CompletableDeferred<Boolean>? = null

    fun written(success: Boolean) {
        result?.complete(success)
    }

    suspend fun setReading(reading: Boolean): Boolean = transitions.withLock {
        val value = if (reading) 1 else 2
        val frame = byteArrayOf(-86, 85, 7, 0, 18, 0x4a, value.toByte(), (99 + value).toByte(), -1)
        try {
            // GATT may still be completing the previous write. Only retry this
            // idempotent mode setting, never a rotation.
            repeat(3) { attempt ->
                if (attempt > 0) delay(80)
                val ack = CompletableDeferred<Boolean>()
                result = ack
                if (write(frame) && withTimeoutOrNull(400) { ack.await() } == true) return@withLock true
            }
            false
        } finally {
            result = null
        }
    }

    private companion object {
        // An old reader may still be restoring the key mode when a new one starts.
        val transitions = Mutex()
    }
}
