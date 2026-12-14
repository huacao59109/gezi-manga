package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Rect
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.Panel

class PanelHistoryTest {
    private val history = PanelHistory(null)
    private val page = PanelPosition(10L, 4, false, 0)

    @Test
    fun `each chapter page and split half remembers its own latest selection`() {
        val other = page.copy(pageIndex = 5)
        history.remember(page.copy(panelIndex = 1))
        history.remember(other.copy(panelIndex = 3))
        history.remember(page.copy(panelIndex = 2))
        assertEquals(2, history.restore(page).panelIndex)
        assertEquals(3, history.restore(other).panelIndex)
        assertEquals(0, history.restore(page.copy(chapterId = 11L)).panelIndex)
        assertEquals(0, history.restore(page.copy(secondHalf = true)).panelIndex)
        history.remember(page)
        assertEquals(0, history.restore(page).panelIndex)
    }

    @Test
    fun `return from whole page restores the same source and crop after neighbors expand`() {
        val source = ReaderPage(4)
        val neighbor = ReaderPage(5)
        val panels = List(4) { Panel(Rect()) }
        val layout = PanelLayout(panels, backward = false)
        val selected = layout.itemAt(source, 2)
        history.remember(page.copy(panelIndex = layout.indexOf(selected)))
        assertSame(source, selected.readerPage())
        for (reverse in listOf(false, true)) {
            val restored = PanelLayout(panels, backward = true, restoredIndex = history.restore(page).panelIndex)
            val layouts = mapOf(source to restored, neighbor to PanelLayout(panels, false))
            val items = expandPanelPages(listOf(source, neighbor), emptyMap(), layouts, reverse)
            assertSame(panels[2].rect, restored.regionFor(items.single { it === source }))
            val unseen = history.restore(page.copy(pageIndex = 5))
            val first = PanelLayout(panels, backward = true, restoredIndex = unseen.panelIndex)
            assertSame(panels.first().rect, first.regionFor(neighbor))
        }
    }
}
