package eu.kanade.tachiyomi.ui.reader.remote

import eu.kanade.tachiyomi.ui.reader.remote.HohemGesture.Action
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HohemGestureTest {
    private val input = HohemGesture()
    private val up = frame("AA55070000A503AFFF")
    private val down = frame("AA55070000A504B0FF")
    private val rotate = frame("AA55070012B001CAFF")
    private val stop = frame("AA55070012B002CBFF")
    private val shutter = frame("AA55070000A501ADFF")

    private fun frame(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun shortPressTurnsOnceOnRelease() {
        assertNull(input.accept(up, 0))
        assertNull(input.accept(up, 60))
        assertEquals(Action.PREVIOUS, input.accept(stop, 180))
        assertNull(input.accept(stop, 182))
        assertNull(input.accept(down, 800))
        assertEquals(Action.NEXT, input.accept(frame("AA55070000A505B1FF"), 1100))
    }

    @Test
    fun noMinimumPressTimeOrCooldownBetweenCompleteTaps() {
        val taps = listOf(up, up, down, down, up)
        val actual = taps.mapIndexed { index, packet ->
            val t = index * 90L
            assertNull(input.accept(packet, t))
            input.accept(stop, t + if (index % 2 == 0) 0L else 25L)
        }
        assertEquals(
            listOf(Action.PREVIOUS, Action.PREVIOUS, Action.NEXT, Action.NEXT, Action.PREVIOUS),
            actual,
        )
    }

    @Test
    fun realQuickTapsAndSingleShutterTurnOnceEach() {
        val events = listOf(
            518756223L to up, 518756331L to stop,
            518757111L to down, 518757157L to stop,
            518757921L to up, 518757966L to stop,
            518760578L to down, 518760743L to stop,
            518766490L to frame("AA55070000A501ADFF"),
            518766523L to frame("AA55070000A505B1FF"),
            518767656L to frame("AA55070000A502AEFF"),
        )
        assertEquals(
            listOf(Action.PREVIOUS, Action.NEXT, Action.PREVIOUS, Action.NEXT, Action.NEXT),
            events.mapNotNull { (time, packet) -> input.accept(packet, time) },
        )
    }

    @Test
    fun shutterReplacesAnUnfinishedDirectionWithoutTriggeringItsRelease() {
        assertNull(input.accept(up, 0))
        assertEquals(Action.NEXT, input.accept(shutter, 300))
        assertNull(input.accept(frame("AA55070000A505B1FF"), 333))
        assertNull(input.accept(down, 400))
        assertNull(input.accept(frame("AA55070000A502AEFF"), 1550))
        assertNull(input.accept(stop, 1583))
        assertNull(input.accept(down, 1600))
        assertEquals(Action.NEXT, input.accept(stop, 1645))
    }

    @Test
    fun oneClickWithBothReportsTurnsImmediatelyInEitherOrder() {
        assertEquals(Action.NEXT, input.shutterKey(100))
        assertNull(input.accept(shutter, 120))
        assertNull(input.accept(stop, 130))
        assertEquals(Action.NEXT, input.accept(shutter, 210))
        assertNull(input.shutterKey(245))
    }

    @Test
    fun eitherChannelAloneCanTurnRepeatedlyWithoutWaiting() {
        assertEquals(Action.NEXT, input.shutterKey(0))
        assertEquals(Action.NEXT, input.shutterKey(130))
        assertEquals(Action.NEXT, input.accept(shutter, 900))
        assertEquals(Action.NEXT, input.accept(shutter, 1010))
    }

    @Test
    fun shutterNeverTogglesPanelsOrCompletesAPendingHold() {
        assertNull(input.accept(up, 0))
        assertEquals(Action.NEXT, input.shutterKey(1250))
        assertNull(input.accept(stop, 1280))
        assertNull(input.accept(frame("AA55070000A502AEFF"), 1350))
        input.cancel()
        assertEquals(Action.NEXT, input.accept(shutter, 1400))
        assertNull(input.accept(down, 1500))
        assertEquals(Action.TOGGLE_PANELS, input.accept(stop, 2700))
    }

    @Test
    fun realShortPressesAndLongPressesUseSeparateActions() {
        val events = listOf(
            517233668L to up, 517233705L to stop,
            517239459L to up, 517240619L to stop,
            517242981L to down, 517244065L to stop,
            517285424L to down, 517286344L to stop,
            517288623L to down, 517289340L to stop,
        )
        assertEquals(
            listOf(Action.PREVIOUS, Action.TOGGLE_PANELS, Action.TOGGLE_PANELS, Action.NEXT, Action.NEXT),
            events.mapNotNull { (time, packet) -> input.accept(packet, time) },
        )
    }

    @Test
    fun realDownDownUpTraceDoesNotTurnOnHoldOrMissingRelease() {
        // realme log, 20:05:17.446 to 20:05:28.371
        val events = listOf(0L to down, 4682L to down, 6188L to stop, 9458L to up, 10925L to stop)
        val actions = events.mapNotNull { (time, value) -> input.accept(value, time) }
        assertEquals(listOf(Action.TOGGLE_PANELS, Action.TOGGLE_PANELS), actions)
    }

    @Test
    fun ignoresRotationsCorruptPacketsAndOrphanStops() {
        assertNull(input.accept(up, 10))
        assertNull(input.accept(rotate, 50))
        assertNull(input.accept(stop, 100))
        assertNull(input.accept(down.copyOf(7), 150))
        assertNull(input.accept(frame("AA55070000A503B0FF"), 160))
        assertNull(input.accept(stop, 200))
        assertNull(input.accept(up, 300))
        assertNull(input.accept(stop, 5000))
        assertNull(input.accept(down, 5100))
        input.cancel()
        assertNull(input.accept(stop, 5500))
    }
}
