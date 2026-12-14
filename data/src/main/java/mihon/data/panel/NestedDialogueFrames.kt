package mihon.data.panel

import kotlin.math.abs

/** Pick one detector boundary when extending a single edge restores clipped dialogue. */
internal fun resolveNestedDialogueFrames(
    frames: List<CropBox>,
    weakPanels: List<PanelCandidate>,
    bubbles: List<DialogueBox>,
): List<CropBox> {
    val texts = bubbles.filter { it.confidence >= 0.70f && it.box.area > 0 }.map { it.box }
    if (texts.isEmpty()) return frames
    val result = frames.toMutableList()
    val used = mutableSetOf<CropBox>()
    // Prefer an accepted detection before considering a lower-confidence alternative.
    val outers = frames + weakPanels.sortedByDescending { it.confidence }.map { it.box }
    for (outer in outers) {
        if (outer in used) continue
        val inner = frames.singleOrNull { isSingleEdgeExtension(it, outer) } ?: continue
        if (inner in used) continue
        val innerIndex = result.indexOf(inner)
        val outerIndex = result.indexOf(outer)
        if (outerIndex >= 0 && abs(outerIndex - innerIndex) != 1) continue
        val restoresText = texts.any { text ->
            val inside = inner.intersect(text).area
            inside >= text.area * 0.10 && inside <= text.area * 0.85 && outer.intersect(text).area == text.area
        }
        if (!restoresText) continue
        val chosen = outer.including(inner)
        val added = chosen.outside(inner)
        if (result.any { other -> other != inner && other != outer && added.any { it.intersect(other).area > 0 } }) continue

        result[innerIndex] = chosen
        if (outerIndex >= 0) result.removeAt(outerIndex)
        used += inner
        used += outer
        used += chosen
    }
    return result
}

private fun isSingleEdgeExtension(inner: CropBox, outer: CropBox): Boolean {
    if (inner.area >= outer.area || inner.area < outer.area * 0.50 ||
        inner.intersect(outer).area < inner.area * 0.98
    ) return false
    val dx = (inner.right - inner.left) * 0.05
    val dy = (inner.bottom - inner.top) * 0.05
    val aligned = listOf(
        abs(inner.left - outer.left) <= dx, abs(inner.right - outer.right) <= dx,
        abs(inner.top - outer.top) <= dy, abs(inner.bottom - outer.bottom) <= dy,
    )
    return aligned.count { it } == 3
}
