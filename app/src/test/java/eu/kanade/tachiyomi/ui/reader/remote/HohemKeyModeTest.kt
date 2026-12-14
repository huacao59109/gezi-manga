package eu.kanade.tachiyomi.ui.reader.remote

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HohemKeyModeTest {
    @Test
    fun enterAndLeaveUseOfficialForegroundSetting() = runTest {
        val frames = mutableListOf<String>()
        lateinit var keys: HohemKeyMode
        keys = HohemKeyMode { bytes ->
            frames.add(bytes.joinToString("") { "%02X".format(it) })
            keys.written(true)
            true
        }
        assertTrue(keys.setReading(true))
        assertTrue(keys.setReading(false))
        assertEquals(listOf("AA550700124A0164FF", "AA550700124A0265FF"), frames)
    }

    @Test
    fun busyGattAndLostAckRetryOnlyTheRestoreFrame() = runTest {
        var count = 0
        lateinit var keys: HohemKeyMode
        keys = HohemKeyMode { bytes ->
            assertEquals(0x4a, bytes[5].toInt())
            assertEquals(2, bytes[6].toInt())
            count++
            if (count == 3) keys.written(true)
            count != 1
        }
        assertTrue(keys.setReading(false))
        assertEquals(3, count)
    }
}
