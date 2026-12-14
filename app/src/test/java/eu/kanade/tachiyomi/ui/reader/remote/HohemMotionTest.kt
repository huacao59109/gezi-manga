package eu.kanade.tachiyomi.ui.reader.remote

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HohemMotionTest {
    private val motor = HohemMotor()
    private var turns = 0

    private fun send(frame: ByteArray): Boolean {
        // Only the native toggle is allowed, including on the very first panel.
        assertArrayEquals(byteArrayOf(-86, 85, 6, 0, 18, 0x48, 0x60, -1), frame)
        turns++
        return true
    }

    @Test
    fun normalStartAndRepeatedOrdinaryPanelsDoNothing() {
        repeat(4) { motor.follow(false, it * 2000L, ::send) }
        assertEquals(0, turns)
    }

    @Test
    fun firstWidePanelSwitchesImmediatelyAndOnlyOnce() {
        assertTrue(motor.follow(true, 0, ::send))
        motor.follow(true, 200, ::send)
        motor.follow(true, 5000, ::send)
        assertEquals(1, turns)
    }

    @Test
    fun switchingBackOrLeavingPanelsReturnsOnlyOnce() {
        listOf(false, true, true, false, false, true, false).forEachIndexed { index, wide ->
            motor.follow(wide, index * 1500L, ::send)
        }
        assertEquals(4, turns)
    }

    @Test
    fun rapidPagingDoesNotReplaySkippedPanels() {
        motor.follow(true, 0, ::send)
        assertEquals(800L, motor.remaining(200))
        assertFalse(motor.follow(false, 200, ::send))
        motor.follow(true, 1000, ::send)
        assertEquals(1, turns)
        assertEquals(0L, motor.remaining(1100))
        motor.follow(false, 1100, ::send)
        assertEquals(2, turns)
    }

    @Test
    fun rejectedWriteDoesNotChangeTheLastSentOrientation() {
        assertFalse(motor.follow(true, 0) { false })
        assertTrue(motor.follow(false, 200, ::send))
        assertTrue(motor.follow(true, 300, ::send))
        assertEquals(1, turns)
    }

    @Test
    fun newReaderStartsFromUserPosition() {
        motor.follow(true, 0, ::send)
        val reopened = HohemMotor()
        reopened.follow(false, 2200, ::send)
        assertEquals(1, turns)
    }
}
