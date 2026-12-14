package eu.kanade.tachiyomi.ui.reader.viewer.pager

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VolumeKeyGestureTest {
    private var pending: Runnable? = null
    private var delay = -1L
    private var holds = 0
    private val taps = mutableListOf<Int>()
    private val gesture = VolumeKeyGesture(
        timeout = 500,
        schedule = { task, wait ->
            pending = task
            delay = wait
        },
        unschedule = { pending = null },
        onHold = { holds++ },
        onTap = { taps.add(it) },
    )

    @Test
    fun `each short press turns once on release`() {
        for (code in listOf(24, 25)) {
            gesture.down(code, 100, 106)
            assertEquals(494L, delay)
            gesture.up(code, 100, 599, false)
            gesture.up(code, 100, 599, false)
            assertNull(pending)
        }
        assertEquals(listOf(24, 25), taps)
        assertEquals(0, holds)
    }

    @Test
    fun `either key toggles once before release even with repeats`() {
        for (code in listOf(25, 24)) {
            gesture.down(code, 100, 100)
            pending!!.run()
            gesture.down(code, 100, 700)
            pending!!.run()
            gesture.up(code, 100, 1200, false)
        }
        assertEquals(2, holds)
        assertEquals(emptyList<Int>(), taps)
    }

    @Test
    fun `delayed timer still treats release at the threshold as a hold`() {
        gesture.down(25, 0, 0)
        gesture.up(25, 0, 500, false)
        assertNull(pending)
        assertEquals(1, holds)
        assertEquals(emptyList<Int>(), taps)
    }

    @Test
    fun `cancellation and overlapping keys cannot produce a stray turn`() {
        gesture.down(25, 0, 0)
        gesture.down(24, 10, 10)
        gesture.up(24, 10, 100, false)
        gesture.up(25, 0, 700, true)
        gesture.down(24, 900, 900)
        gesture.cancel()
        gesture.up(24, 900, 1600, false)
        assertNull(pending)
        assertEquals(0, holds)
        assertEquals(emptyList<Int>(), taps)
    }
}
