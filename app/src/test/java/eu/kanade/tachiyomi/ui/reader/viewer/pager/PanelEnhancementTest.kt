package eu.kanade.tachiyomi.ui.reader.viewer.pager

import eu.kanade.presentation.reader.PanelEnhancementMark
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PanelEnhancementTest {
    @Test
    fun `a reused enhanced bitmap stays complete after rotating to a smaller scale`() {
        assertEquals(PanelEnhancementMark.Complete, panelEnhancementMark(drawn = true, running = false, scale = 0.7f))
        assertEquals(PanelEnhancementMark.Complete, panelEnhancementMark(drawn = true, running = true, scale = 1.4f))
    }

    @Test
    fun `processing and native resolution have distinct marks while an unavailable result has none`() {
        assertEquals(PanelEnhancementMark.Processing, panelEnhancementMark(drawn = false, running = true, scale = 1.4f))
        assertEquals(PanelEnhancementMark.Unnecessary, panelEnhancementMark(drawn = false, running = false, scale = 1f))
        assertNull(panelEnhancementMark(drawn = false, running = false, scale = 1.4f))
    }

    @Test
    fun `preload small panels only if center-inside fit actually magnifies them`() {
        assertTrue(panelNeedsFitUpscale(450, 600, 900, 1600, false))
        assertFalse(panelNeedsFitUpscale(900, 400, 900, 1600, false))
        assertFalse(panelNeedsFitUpscale(800, 1800, 900, 1600, false))
        assertFalse(panelNeedsFitUpscale(450, 600, 0, 0, false))
    }

    @Test
    fun `preload uses rotated dimensions for a wide panel`() {
        assertFalse(panelNeedsFitUpscale(1100, 500, 900, 1600, false))
        assertTrue(panelNeedsFitUpscale(1100, 500, 900, 1600, true))
    }
}
