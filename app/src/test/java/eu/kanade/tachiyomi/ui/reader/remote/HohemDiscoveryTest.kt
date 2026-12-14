package eu.kanade.tachiyomi.ui.reader.remote

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HohemDiscoveryTest {
    private val q = "iSQ-A"
    private val other = "iSQ-B"

    @Test
    fun hidWithoutGattConnectsDirectlyEvenOnRetry() {
        for (retry in listOf(false, true)) {
            assertEquals(q, selectHohem(emptyList(), listOf("Watch", q), setOf(q), retry) { it })
        }
    }

    @Test
    fun preferCurrentInputOverAnotherBond() {
        assertEquals(q, selectHohem(emptyList(), listOf(other, q), setOf(q), false) { it })
        assertNull(selectHohem(emptyList(), listOf(other, q), emptySet(), false) { it })
    }

    @Test
    fun staleBondAllowsScanOnRetry() {
        assertEquals(q, selectHohem(emptyList(), listOf(q), emptySet(), false) { it })
        assertNull(selectHohem(emptyList(), listOf(q), emptySet(), true) { it })
    }

    @Test
    fun gattAndUnpairedScanStillWork() {
        assertEquals(q, selectHohem(listOf(q), emptyList(), emptySet(), true) { it })
        assertNull(selectHohem(listOf(null, "Phone"), listOf("Keyboard"), setOf("Keyboard"), false) { it })
    }
}
