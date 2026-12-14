package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Rect
import com.davemorrissey.labs.subscaleview.ImageRotation
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.Panel

class PanelPageLayoutTest {
    private val first = ReaderPage(0)
    private val second = ReaderPage(1)
    private val panels = List(3) { Panel(Rect()) }

    @Test
    fun `each detection becomes a page in both pager directions`() {
        val sources = listOf(first, second, "chapter end")
        val layout = PanelLayout(panels, backward = false)
        val layouts = mapOf(first to layout)
        val expected = listOf(first, PanelPage(first, 1), PanelPage(first, 2), second, "chapter end")

        assertEquals(expected, expandPanelPages(sources, emptyMap(), layouts, reverse = false))
        assertEquals(expected.reversed(), expandPanelPages(sources, emptyMap(), layouts, reverse = true))
        expected.take(3).forEachIndexed { index, item ->
            assertSame(first, item.readerPage())
            assertSame(panels[index].rect, layout.regionFor(item))
        }
        assertFalse(layout.isLast(first))
        assertTrue(layout.isLast(expected[2]))
    }

    @Test
    fun `backward entry stays on final panel when an unresolved page expands`() {
        val layout = PanelLayout(panels, backward = true)
        val sources = listOf(first, second)
        val items = expandPanelPages(sources, emptyMap(), mapOf(first to layout), reverse = false)

        assertEquals(listOf(PanelPage(first, 0), PanelPage(first, 1), first, second), items)
        assertSame(panels.last().rect, layout.regionFor(first))
        assertTrue(layout.isLast(first))
        assertEquals(PanelPage(first, 0), layout.itemAt(first, 0))
    }

    @Test
    fun `empty detection retains one whole page and a single detection retains its crop`() {
        val empty = PanelLayout(emptyList(), backward = true)
        val single = PanelLayout(panels.take(1), backward = false)
        val items = expandPanelPages(
            listOf(first, second),
            emptyMap(),
            mapOf(first to empty, second to single),
            reverse = false,
        )
        assertEquals(listOf(first, second), items)
        assertNull(empty.regionFor(first))
        assertTrue(empty.isLast(first))
        assertSame(panels.first().rect, single.regionFor(second))
    }

    @Test
    fun `rotation restores the middle panel after adjacent pages expand in either direction`() {
        for (reverse in listOf(false, true)) {
            for (backward in listOf(false, true)) {
                val before = PanelLayout(panels, backward)
                val index = before.indexOf(before.itemAt(second, 1))
                val after = PanelLayout(panels, !backward, restoredIndex = index)
                val items = expandPanelPages(
                    listOf(first, second),
                    emptyMap(),
                    mapOf(first to PanelLayout(panels, false), second to after),
                    reverse,
                )
                val restored = items.single { it === second }
                assertEquals(1, after.indexOf(restored))
                assertSame(panels[1].rect, after.regionFor(restored))
                assertSame(panels[0].rect, after.regionFor(items[items.indexOf(restored) + if (reverse) 1 else -1]))
                assertSame(panels[2].rect, after.regionFor(items[items.indexOf(restored) + if (reverse) -1 else 1]))
            }
        }
    }

    @Test
    fun `restored anchor is bounded by the detected panel count`() {
        assertEquals(2, PanelLayout(panels, false, 9).indexOf(first))
        assertEquals(0, PanelLayout(emptyList(), true, 2).indexOf(first))
        assertEquals(0, PanelLayout(panels, true, 0).indexOf(first))
    }

    @Test
    fun `landscape panel follows the rotate and invert settings`() {
        assertEquals(ImageRotation.ROTATION_90, panelRotation(wide = true, enabled = true, inverted = false))
        assertEquals(ImageRotation.ROTATION_270, panelRotation(wide = true, enabled = true, inverted = true))
        assertEquals(ImageRotation.ROTATION_0, panelRotation(wide = false, enabled = true, inverted = true))
        assertEquals(ImageRotation.ROTATION_0, panelRotation(wide = true, enabled = false, inverted = false))
    }
}
