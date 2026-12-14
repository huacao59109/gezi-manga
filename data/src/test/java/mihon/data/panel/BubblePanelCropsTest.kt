package mihon.data.panel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BubblePanelCropsTest {
    private val frame = CropBox(100, 100, 300, 300)

    private fun plan(
        panels: List<CropBox>,
        vararg text: CropBox,
        confidence: Float = 0.9f,
        trace: (CropBox) -> List<CropBox> = { emptyList() },
    ) = bubbleAwareCrops(panels, text.map { DialogueBox(it, confidence) }, 1100, 1600, trace)

    private fun BubbleCrop.visible(x: Int, y: Int) =
        (patches + frame).any { x in it.left until it.right && y in it.top until it.bottom }

    @Test
    fun onlyTheProtrudingPartIsVisibleInTheDecoderViewport() {
        val other = CropBox(10, 100, 95, 300)
        val (neighbor, crop) = plan(listOf(other, frame), CropBox(94, 170, 124, 215))
        assertEquals(BubbleCrop(other), neighbor)
        assertEquals(CropBox(93, 100, 300, 300), crop.bounds)
        assertTrue(crop.visible(94, 170))
        assertFalse(crop.visible(94, 110))
    }

    @Test
    fun leavesContainedUnownedAndAmbiguousBubblesAlone() {
        val panels = listOf(CropBox(0, 0, 100, 100), CropBox(93, 0, 193, 100))
        val crops = plan(panels, CropBox(10, 10, 30, 60), CropBox(30, 120, 60, 150), CropBox(86, 20, 108, 80))
        assertTrue(crops.all { it.patches.isEmpty() })
    }

    @Test
    fun weakMergedTextRequiresPaperAndKeepsTheGapBetweenTheTwoLobesHidden() {
        val panels = listOf(CropBox(266, 1251, 958, 1600), CropBox(1, 1250, 255, 1600))
        val text = CropBox(230, 1283, 353, 1550)
        assertTrue(plan(panels, text, confidence = 0.399f).all { it.patches.isEmpty() })
        val crops = plan(panels, text, confidence = 0.399f) {
            listOf(CropBox(320, 1278, 360, 1390), CropBox(224, 1390, 350, 1554))
        }
        assertFalse(crops[0].visible(230, 1300))
        assertTrue(crops[0].visible(230, 1480))
        assertTrue(crops[1].patches.isEmpty())
    }

    @Test
    fun countsOnlyTheAddedPartThatActuallyOverlapsTheNeighbor() {
        val panels = listOf(CropBox(0, 0, 200, 200), CropBox(200, 150, 210, 200))
        val crop = plan(panels, CropBox(186, 18, 206, 42)).first()
        assertTrue(crop.visible(205, 25))
        assertFalse(crop.visible(205, 175))
    }

    @Test
    fun rejectsAPatchThatWouldSwallowASmallNeighbor() {
        val panels = listOf(CropBox(0, 0, 200, 200), CropBox(200, 0, 210, 60))
        assertTrue(plan(panels, CropBox(180, 10, 208, 45)).all { it.patches.isEmpty() })
    }

    @Test
    fun pageMarginsAndDecoderGrowthAreBounded() {
        val panel = CropBox(2, 0, 100, 100)
        assertEquals(CropBox(0, 0, 100, 100), plan(listOf(panel), CropBox(0, 10, 50, 60)).single().bounds)
        assertTrue(plan(listOf(panel), CropBox(20, 10, 140, 60)).single().patches.isEmpty())
    }

    @Test
    fun paperContourKeepsInkInsideAnOvalAndExcludesTheSurroundingArtwork() {
        val outline = BalloonOutline(100, 100, 100, 100) { x, y, w, h ->
            IntArray(w * h) { i ->
                val dx = x + i % w - 50
                val dy = y + i / w - 50
                if (dx * dx + dy * dy < 26 * 26 && dx !in -1..1) 0xffffff else 0
            }
        }
        val bands = outline.trace(CropBox(33, 31, 67, 69))
        fun visible(x: Int, y: Int) = bands.any { x in it.left until it.right && y in it.top until it.bottom }
        assertTrue(visible(50, 50))
        assertFalse(visible(29, 28))
    }
}
