package mihon.data.panel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RestoreDialoguePanelsTest {
    private val top = BubbleCrop(CropBox(0, 0, 100, 45))
    private val bottom = BubbleCrop(CropBox(0, 80, 100, 125))
    private val weak = PanelCandidate(CropBox(0, 40, 100, 85), 0.223f)
    private val left = DialogueBox(CropBox(6, 50, 18, 66), 0.89f)
    private val right = DialogueBox(CropBox(76, 52, 90, 70), 0.84f)

    private fun recover(
        crops: List<BubbleCrop> = listOf(top, bottom),
        candidates: List<PanelCandidate> = listOf(weak),
        bubbles: List<DialogueBox> = listOf(left, right),
        rtl: Boolean = true,
    ) = restoreDialoguePanels(crops, candidates, bubbles, rtl) { _, _ -> emptyList() }

    @Test
    fun twoSeparatedUnownedBoxesInsertOnePanelWithoutReordering() {
        val candidates = listOf(weak.copy(confidence = 0.19f), weak)
        assertEquals(listOf(top, BubbleCrop(weak.box), bottom), recover(candidates = candidates))
    }

    @Test
    fun grazingAnExistingPanelAllowsUpToTenPercentOfTheTextArea() {
        fun recoverWithOverlap(rows: Int): List<BubbleCrop> {
            val y = top.frame.bottom - rows
            val grazing = left.copy(box = CropBox(6, y, 18, y + 20))
            return recover(bubbles = listOf(grazing, right))
        }
        val restored = listOf(top, BubbleCrop(weak.box), bottom)
        assertEquals(restored, recoverWithOverlap(1))
        assertEquals(restored, recoverWithOverlap(2))
        assertEquals(listOf(top, bottom), recoverWithOverlap(3))
    }

    @Test
    fun sharedDialogueAcrossTwoFramesMergesWithoutRecoveringAGutterPanel() {
        val lower = CropBox(0, 48, 100, 100)
        val gutter = PanelCandidate(CropBox(0, 38, 100, 55), 0.22f)
        val shared = listOf(left.copy(box = CropBox(6, 39, 18, 54)), right.copy(box = CropBox(76, 39, 90, 54)))
        val crops = readerPanelCrops(
            listOf(top.frame, lower), listOf(gutter), shared, 100, 100, true, { listOf(it) },
            { _, _ -> error("Shared text must not recover the gutter") },
        )
        assertEquals(listOf(BubbleCrop(top.frame.including(lower))), crops)
    }

    @Test
    fun consecutiveMissingPanelsKeepTheirOwnSupportingDialogueInEitherScoreOrder() {
        val last = BubbleCrop(CropBox(0, 128, 100, 170))
        val second = PanelCandidate(CropBox(0, 83, 100, 127), 0.21f)
        val grazing = left.copy(box = CropBox(6, 84, 18, 104))
        val lowerRight = right.copy(box = CropBox(76, 90, 90, 110))
        val words = listOf(left, right, grazing, lowerRight)
        val expected = listOf(top, BubbleCrop(weak.box), BubbleCrop(second.box), last)
        for (score in listOf(0.21f, 0.24f)) {
            assertEquals(expected, recover(listOf(top, last), listOf(weak, second.copy(confidence = score)), words))
        }
    }

    @Test
    fun refusesOwnedWeakOrDuplicateEvidence() {
        val ordered = listOf(top, bottom)
        assertEquals(ordered, recover(bubbles = listOf(left)))
        assertEquals(ordered, recover(bubbles = listOf(left, right.copy(confidence = 0.65f))))
        assertEquals(ordered, recover(bubbles = listOf(left, left)))
        val patched = listOf(top.copy(patches = listOf(left.box)), bottom)
        assertEquals(patched, recover(crops = patched))
    }

    @Test
    fun conflictsDoNotChangeExistingOrderOrReplaceAWholePageFallback() {
        assertEquals(listOf(bottom, top), recover(crops = listOf(bottom, top)))
        assertTrue(recover(crops = emptyList()).isEmpty())
    }

    @Test
    fun sameRowInsertionRespectsReadingDirection() {
        val other = BubbleCrop(CropBox(105, 45, 180, 80))
        assertEquals(listOf(other, BubbleCrop(weak.box)), recover(crops = listOf(other)))
        assertEquals(listOf(BubbleCrop(weak.box), other), recover(crops = listOf(other), rtl = false))
    }

    @Test
    fun followsSlantedGuttersWhileKeepingAllSupportingText() {
        val outline = RecoveredFrameOutline(100, 100, 100, 100) { x, y, w, h ->
            IntArray(w * h) {
                val offset = (x + it % w) / 8
                if (y + it / w in (30 - offset)..(68 - offset)) 0xffffff else 0
            }
        }
        val frame = CropBox(0, 18, 100, 69)
        val words = listOf(CropBox(5, 40, 15, 60), CropBox(75, 30, 85, 50))
        val mask = outline.trace(frame, words)
        assertTrue(mask.isNotEmpty())
        assertTrue(mask.sumOf { it.area } < frame.area * 0.90)
        assertTrue(words.all { b -> mask.sumOf { b.intersect(it).area } == b.area })
        assertTrue(outline.trace(frame, words + CropBox(1, 19, 10, 27)).isEmpty())
    }
}
