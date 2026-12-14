package mihon.data.panel

import android.graphics.Rect
import kotlin.math.roundToInt

internal data class CropBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    constructor(rect: Rect) : this(rect.left, rect.top, rect.right, rect.bottom)

    val area: Long get() = (right - left).coerceAtLeast(0).toLong() * (bottom - top).coerceAtLeast(0)

    fun intersect(other: CropBox) = CropBox(
        maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom),
    )

    fun including(other: CropBox) = CropBox(
        minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom),
    )

    fun outside(other: CropBox): List<CropBox> {
        val cut = intersect(other)
        if (cut.area == 0L) return listOf(this)
        return listOf(
            copy(bottom = cut.top), copy(top = cut.bottom),
            CropBox(left, cut.top, cut.left, cut.bottom), CropBox(cut.right, cut.top, right, cut.bottom),
        ).filter { it.area > 0 }
    }

    fun padded(pad: Int, width: Int, height: Int) = CropBox(
        maxOf(0, left - pad), maxOf(0, top - pad),
        right + minOf(pad, width - right), bottom + minOf(pad, height - bottom),
    )
}

internal data class DialogueBox(val box: CropBox, val confidence: Float)
internal data class BubbleCrop(
    val frame: CropBox,
    val patches: List<CropBox> = emptyList(),
    val frameMask: List<CropBox> = emptyList(),
) {
    val bounds = patches.fold(frame, CropBox::including)
}

internal const val MIN_DIALOGUE_CONFIDENCE = 0.30f
private const val NORMAL_CONFIDENCE = 0.40f

internal fun bubbleAwareCrops(
    panels: List<CropBox>,
    bubbles: List<DialogueBox>,
    width: Int,
    height: Int,
    outline: (CropBox) -> List<CropBox>,
    sharedOwners: Map<CropBox, Int> = emptyMap(),
): List<BubbleCrop> {
    val crops = panels.map(::BubbleCrop).toMutableList()
    // Prefer the most confident text if several patches compete for the same panel's area budget.
    for ((box, confidence) in bubbles.sortedByDescending { it.confidence }) {
        if (confidence < MIN_DIALOGUE_CONFIDENCE || box.area == 0L) continue
        var owner = -1
        var best = 0L
        var second = 0L
        for ((i, frame) in panels.withIndex()) {
            val cover = frame.intersect(box).area
            if (cover > best) {
                second = best
                best = cover
                owner = i
            } else {
                second = maxOf(second, cover)
            }
        }
        val uncertain = confidence < NORMAL_CONFIDENCE
        val sharedOwner = sharedOwners[box]
        if (sharedOwner != null) {
            owner = sharedOwner
        } else {
            if (owner < 0 || best == box.area || best - second < box.area * 0.20) continue
            if (uncertain && (best < box.area * 0.65 || best - second < box.area * 0.30)) continue
            if (best < box.area * 0.60 && (best < box.area * 0.40 || second > box.area * 0.08)) continue
        }

        val current = crops[owner]
        val traced = outline(box)
        val pad = (minOf(box.right - box.left, box.bottom - box.top) * 0.03).roundToInt()
        val text = box.padded(pad, width, height)
        // A weak detection needs visible paper. Strong text on a dark or textured background
        // can still use its own tight rectangle when the paper contour is unavailable.
        val candidates = if (uncertain) {
            listOf(traced)
        } else {
            // Retain edge strokes when the paper trace only shaved the tips off a strong text box.
            val missing = traced.fold(box.outside(current.frame)) { pieces, band ->
                pieces.flatMap { it.outside(band) }
            }
            val protected = if (missing.sumOf { it.area } <= box.area * 0.06) traced + missing else traced
            listOf(protected, listOf(text))
        }
        for (candidate in candidates) {
            val extra = candidate.filter { it.area > current.frame.intersect(it).area }
            if (extra.isEmpty()) continue
            val proposed = BubbleCrop(current.frame, current.patches + extra)
            if (withinPatchBudget(proposed, panels, owner)) {
                crops[owner] = proposed
                break
            }
        }
    }
    return crops
}

private fun withinPatchBudget(crop: BubbleCrop, panels: List<CropBox>, owner: Int): Boolean {
    // Bound the region decoded by SSIV / super-resolution separately from the pixels displayed.
    if (crop.bounds.area > crop.frame.area * 1.35) return false
    var intrusion = 0L
    for ((i, neighbor) in panels.withIndex()) {
        if (i == owner) continue
        // Bands within one outline are disjoint. Overlapping patches from separate bubbles
        // are counted conservatively so they cannot bypass the cumulative limit.
        val added = crop.patches.sumOf { band ->
            val inNeighbor = band.intersect(neighbor)
            inNeighbor.area - inNeighbor.intersect(crop.frame).area
        }
        if (added > neighbor.area * 0.12) return false
        intrusion += added
    }
    return intrusion <= crop.frame.area * 0.06
}
