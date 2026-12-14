package mihon.data.panel

internal data class SharedDialogueLayout(val pages: List<BubbleCrop>, val owners: Map<CropBox, Int>)

/** Shared text may join exactly two consecutive original frames. Never grow a chain through a third frame. */
internal fun groupSharedDialogue(
    pages: List<BubbleCrop>,
    originalFrames: Set<CropBox>,
    bubbles: List<DialogueBox>,
): SharedDialogueLayout {
    val mergeAt = mutableSetOf<Int>()
    val owners = mutableMapOf<CropBox, Int>()
    for ((text, score) in bubbles.sortedByDescending { it.confidence }) {
        if (score < 0.40f) continue
        val hits = pages.indices.filter { pages[it].frame.intersect(text).area > 0 }
        if (hits.size != 2 || hits[1] != hits[0] + 1) continue
        val first = hits[0]
        val a = pages[first].frame
        val b = pages[first + 1].frame
        if (a !in originalFrames || b !in originalFrames || !shareEdge(a, b)) continue
        val joined = a.including(b)
        val shared = a.intersect(b).intersect(text).area
        val inA = a.intersect(text).area
        val inB = b.intersect(text).area
        if (minOf(inA, inB) - shared < text.area * 0.15 || joined.intersect(text).area < text.area * 0.95) continue
        owners[text] = if (inA >= inB) first else first + 1
        if (first - 1 in mergeAt || first + 1 in mergeAt) continue
        // Count only newly revealed pixels in the gap or corners; the original frames can overlap.
        val extra = joined.outside(a).flatMap { it.outside(b) }
        if (pages.indices.any { i -> i !in first..first + 1 && extra.any { it.intersect(pages[i].frame).area > 0 } }) continue
        mergeAt += first
    }

    if (mergeAt.isEmpty()) return SharedDialogueLayout(pages, owners)
    val grouped = mutableListOf<BubbleCrop>()
    val indexMap = IntArray(pages.size)
    var i = 0
    while (i < pages.size) {
        indexMap[i] = grouped.size
        if (i in mergeAt) {
            indexMap[i + 1] = grouped.size
            grouped += BubbleCrop(pages[i].frame.including(pages[i + 1].frame))
            i += 2
        } else {
            grouped += pages[i++]
        }
    }
    return SharedDialogueLayout(grouped, owners.mapValues { indexMap[it.value] })
}

private fun shareEdge(a: CropBox, b: CropBox): Boolean {
    val x = minOf(a.right, b.right) - maxOf(a.left, b.left)
    val y = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
    val w = minOf(a.right - a.left, b.right - b.left)
    val h = minOf(a.bottom - a.top, b.bottom - b.top)
    return (y >= h * 0.75 && kotlin.math.abs(x) <= w * 0.12) ||
        (x >= w * 0.75 && kotlin.math.abs(y) <= h * 0.12)
}
