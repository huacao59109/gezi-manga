package mihon.data.panel

import kotlin.math.abs

internal data class PanelCandidate(val box: CropBox, val confidence: Float)

internal const val MIN_RECOVERY_SCORE = 0.15f

internal fun readerPanelCrops(
    orderedFrames: List<CropBox>,
    weakPanels: List<PanelCandidate>,
    bubbles: List<DialogueBox>,
    width: Int,
    height: Int,
    rightToLeft: Boolean,
    traceBubble: (CropBox) -> List<CropBox>,
    traceFrame: (CropBox, List<CropBox>) -> List<CropBox>,
): List<BubbleCrop> {
    val frames = resolveNestedDialogueFrames(orderedFrames, weakPanels, bubbles)
    val restored = restoreDialoguePanels(frames.map(::BubbleCrop), weakPanels, bubbles, rightToLeft, traceFrame)
    val layout = groupSharedDialogue(restored, frames.toSet(), bubbles)
    return bubbleAwareCrops(layout.pages.map { it.frame }, bubbles, width, height, traceBubble, layout.owners)
        .mapIndexed { index, crop -> crop.copy(frameMask = layout.pages[index].frameMask) }
}

internal fun CropBox.iou(other: CropBox): Double {
    val shared = intersect(other).area
    val union = area + other.area - shared
    return if (union == 0L) 0.0 else shared.toDouble() / union
}

/** Insert into the already sorted reader sequence. Never re-sort its established panels. */
internal fun restoreDialoguePanels(
    ordered: List<BubbleCrop>,
    candidates: List<PanelCandidate>,
    bubbles: List<DialogueBox>,
    rightToLeft: Boolean,
    trace: (CropBox, List<CropBox>) -> List<CropBox>,
): List<BubbleCrop> {
    if (ordered.isEmpty() || candidates.isEmpty()) return ordered
    val available = bubbles.filter { it.confidence >= 0.70f && it.box.area > 0 }.map { it.box }.toMutableList()
    if (available.size < 2) return ordered

    val result = ordered.toMutableList()
    for ((box, _) in candidates.sortedByDescending { it.confidence }) {
        if (result.any { it.frame.iou(box) > 0.20 }) continue
        val support = available.filter { text ->
            box.intersect(text).area >= text.area * 0.95 && result.none { crop ->
                crop.frame.intersect(text).area > text.area * 0.10 || crop.patches.any { it.intersect(text).area > 0 }
            }
        }
        if (!supportsSamePanel(support, box)) continue
        val slot = insertionSlot(result, box, rightToLeft) ?: continue
        val frame = support.fold(box, CropBox::including)
        result.add(slot, BubbleCrop(frame = frame, frameMask = trace(frame, support)))
        available.removeAll(support.toSet())
        if (available.size < 2) break
    }
    return result
}

private fun supportsSamePanel(texts: List<CropBox>, frame: CropBox): Boolean {
    for ((i, a) in texts.withIndex()) {
        for (j in 0 until i) {
            val b = texts[j]
            val dx = abs(a.centerX - b.centerX)
            val dy = abs(a.centerY - b.centerY)
            if (a.iou(b) < 0.10 && (dx > (frame.right - frame.left) * 0.25 || dy > (frame.bottom - frame.top) * 0.25)) {
                return true
            }
        }
    }
    return false
}

private val CropBox.centerX get() = left + (right - left) * 0.5
private val CropBox.centerY get() = top + (bottom - top) * 0.5

private fun insertionSlot(ordered: List<BubbleCrop>, frame: CropBox, rtl: Boolean): Int? {
    var after = 0
    var before = ordered.size
    for ((i, crop) in ordered.withIndex()) {
        val other = crop.frame
        val comesFirst = when {
            other.centerY < frame.top -> true
            other.centerY >= frame.bottom -> false
            other.centerX < frame.left -> !rtl
            other.centerX >= frame.right -> rtl
            else -> return null
        }
        if (comesFirst) after = i + 1 else before = minOf(before, i)
    }
    return after.takeIf { it <= before }
}
