package mihon.data.panel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NestedDialogueFramesTest {
    private val inner = CropBox(5, 5, 205, 125)
    private val outer = CropBox(3, 4, 206, 200)
    private val next = CropBox(220, 5, 400, 125)
    private val dialogue = DialogueBox(CropBox(40, 112, 59, 175), 0.82f)
    private val weak = PanelCandidate(outer, 0.22f)

    @Test
    fun strongOrWeakOuterKeepsTheWholeDialogueInOneReadingStep() {
        val expected = listOf(outer, next)
        for (frames in listOf(listOf(inner, outer, next), listOf(outer, inner, next), listOf(inner, next))) {
            val low = if (outer in frames) emptyList() else listOf(weak)
            assertEquals(expected, resolveNestedDialogueFrames(frames, low, listOf(dialogue)))
        }
    }

    @Test
    fun requiresReliableTextCrossingTheInnerBoundary() {
        val frames = listOf(inner, outer)
        val insufficientEvidence = listOf(
            dialogue.copy(confidence = 0.4f),
            dialogue.copy(box = CropBox(40, 130, 59, 180)),
            dialogue.copy(box = CropBox(40, 55, 59, 70)),
            dialogue.copy(box = CropBox(40, 112, 59, 215)),
        )
        for (word in insufficientEvidence) {
            assertEquals(frames, resolveNestedDialogueFrames(frames, emptyList(), listOf(word)))
        }
    }

    @Test
    fun preservesInsetsInterveningStepsAndIndependentFramesInTheExtension() {
        val inset = CropBox(25, 25, 185, 125)
        val layouts = listOf(
            listOf(inset, outer),
            listOf(inner, next, outer),
            listOf(inner, CropBox(140, 160, 200, 195)),
        )
        for (frames in layouts) {
            assertEquals(frames, resolveNestedDialogueFrames(frames, listOf(weak), listOf(dialogue)))
        }
    }
}
