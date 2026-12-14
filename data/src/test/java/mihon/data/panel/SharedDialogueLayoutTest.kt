package mihon.data.panel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SharedDialogueLayoutTest {
    private val right = CropBox(110, 12, 210, 160)
    private val left = CropBox(0, 12, 104, 160)
    private val next = CropBox(0, 176, 210, 316)
    private val text = DialogueBox(CropBox(94, 40, 129, 127), 0.85f)

    private fun layout(frames: List<CropBox>, textBox: DialogueBox = text) =
        groupSharedDialogue(frames.map(::BubbleCrop), frames.toSet(), listOf(textBox))

    @Test
    fun twoSmallNeighborsSharingDialogueBecomeOneTurn() {
        val plan = layout(listOf(right, left, next))
        assertEquals(listOf(right.including(left), next), plan.pages.map { it.frame })
        assertEquals(0, plan.owners[text.box])
    }

    @Test
    fun sharedDialogueDoesNotJumpOverAnotherReadingStepOrMergeOnWeakText() {
        assertEquals(3, layout(listOf(right, next, left)).pages.size)
        assertEquals(2, layout(listOf(right, left), textBox = text.copy(confidence = 0.32f)).pages.size)
    }

    @Test
    fun verticallyStackedFramesSharingDialogueCanFillThePage() {
        val upper = CropBox(0, 0, 390, 430)
        val lower = CropBox(2, 443, 388, 800)
        val shared = DialogueBox(CropBox(60, 385, 110, 480), 0.85f)
        val crops = readerPanelCrops(listOf(upper, lower), emptyList(), listOf(shared), 390, 800, true,
            { listOf(it) }, { _, _ -> emptyList() })
        assertEquals(listOf(BubbleCrop(upper.including(lower))), crops)
    }

    @Test
    fun dialogueExtendingIntoAnOuterMarginOnlyPatchesItsOwnFrame() {
        val inset = CropBox(0, 40, 104, 160)
        val outer = DialogueBox(CropBox(60, 28, 80, 65), 0.85f)
        val frames = listOf(right, inset, next)
        val crops = readerPanelCrops(frames, emptyList(), listOf(outer), 220, 320, true,
            { listOf(it) }, { _, _ -> emptyList() })
        assertEquals(frames, crops.map { it.frame })
        assertEquals(listOf(outer.box), crops[1].patches)
        assertTrue(crops[0].patches.isEmpty() && crops[2].patches.isEmpty())
    }

    @Test
    fun overlappingBoxesDoNotMistakeContainedDialogueForASharedBalloon() {
        val overlap = CropBox(0, 0, 125, 170)
        val frames = listOf(right, overlap)
        assertEquals(frames, layout(frames, textBox = text.copy(box = CropBox(114, 45, 122, 90))).pages.map { it.frame })
    }
}
