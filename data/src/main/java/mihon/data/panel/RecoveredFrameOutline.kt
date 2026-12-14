package mihon.data.panel

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Follow the artwork inside a recovered frame when it is separated by dark gutters. */
internal class RecoveredFrameOutline(
    private val width: Int,
    private val height: Int,
    private val sampledWidth: Int,
    private val sampledHeight: Int,
    private val readPixels: (Int, Int, Int, Int) -> IntArray,
) {
    fun trace(frame: CropBox, text: List<CropBox>): List<CropBox> {
        val x0 = (frame.left.toDouble() * sampledWidth / width).toInt()
        val y0 = (frame.top.toDouble() * sampledHeight / height).toInt()
        val w = ceil(frame.right.toDouble() * sampledWidth / width).toInt() - x0
        val h = ceil(frame.bottom.toDouble() * sampledHeight / height).toInt() - y0
        if (w < 3 || h < 3) return emptyList()
        val pixels = readPixels(x0, y0, w, h)
        var light = BooleanArray(w * h) {
            val rgb = pixels[it]
            val luminance = 299 * ((rgb ushr 16) and 255) + 587 * ((rgb ushr 8) and 255) + 114 * (rgb and 255)
            luminance > 32_000
        }
        // Close breaks from thin black strokes before selecting the artwork component.
        // Replicate the boundary so a frame touching the page edge is not eroded there.
        var scratch = BooleanArray(light.size)
        repeat(4) { pass ->
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * w + x
                    val l = light[if (x > 0) i - 1 else i]
                    val r = light[if (x + 1 < w) i + 1 else i]
                    val t = light[if (y > 0) i - w else i]
                    val b = light[if (y + 1 < h) i + w else i]
                    scratch[i] = if (pass < 2) light[i] || l || r || t || b else light[i] && l && r && t && b
                }
            }
            val previous = light
            light = scratch
            scratch = previous
        }
        val queue = IntArray(light.size)
        var largest = 0
        val left = IntArray(h)
        val right = IntArray(h)
        for (start in light.indices) {
            if (!light[start]) continue
            var count = 0
            fun visit(i: Int) {
                if (light[i]) {
                    light[i] = false
                    queue[count++] = i
                }
            }
            visit(start)
            var head = 0
            while (head < count) {
                val i = queue[head++]
                val x = i % w
                if (x > 0) visit(i - 1)
                if (x + 1 < w) visit(i + 1)
                if (i >= w) visit(i - w)
                if (i + w < light.size) visit(i + w)
            }
            if (count <= largest || count < light.size * 0.40) continue
            largest = count
            left.fill(w)
            right.fill(0)
            for (j in 0 until count) {
                val i = queue[j]
                val y = i / w
                left[y] = minOf(left[y], i % w)
                right[y] = maxOf(right[y], i % w + 1)
            }
        }
        if (largest == 0) return emptyList()
        val rows = left.indices.filter { left[it] < right[it] }
        fillEnvelope(left, rows, true)
        fillEnvelope(right, rows, false)
        val bands = mutableListOf<CropBox>()
        for (y in rows.first()..rows.last()) {
            val band = CropBox(
                ((x0 + left[y]) * width.toDouble() / sampledWidth).roundToInt(),
                ((y0 + y) * height.toDouble() / sampledHeight).roundToInt(),
                ((x0 + right[y]) * width.toDouble() / sampledWidth).roundToInt(),
                ((y0 + y + 1) * height.toDouble() / sampledHeight).roundToInt(),
            ).intersect(frame)
            if (band.area == 0L) continue
            val last = bands.lastOrNull()
            if (last != null && last.left == band.left && last.right == band.right && last.bottom == band.top) {
                bands[bands.lastIndex] = last.copy(bottom = band.bottom)
            } else {
                bands.add(band)
            }
        }
        // Use the original rectangle whenever the contour would cost a supporting word
        // or does not follow a substantial frame near the candidate's edges.
        val bounds = bands.reduceOrNull(CropBox::including) ?: return emptyList()
        if (bounds.iou(frame) < 0.80 || text.any { b -> bands.sumOf { it.intersect(b).area } != b.area }) {
            return emptyList()
        }
        return bands
    }

    // The outer convex envelope bridges dark ink and holes inside artwork, without adding
    // the triangles above or below a diagonal gutter.
    private fun fillEnvelope(edge: IntArray, rows: List<Int>, left: Boolean) {
        val hull = mutableListOf<Int>()
        for (y in rows) {
            while (hull.size >= 2) {
                val b = hull.last()
                val a = hull[hull.lastIndex - 1]
                val turn = (edge[y] - edge[b]).toLong() * (b - a) - (edge[b] - edge[a]).toLong() * (y - b)
                if ((left && turn > 0) || (!left && turn < 0)) break
                hull.removeAt(hull.lastIndex)
            }
            hull.add(y)
        }
        for (i in 1 until hull.size) {
            val a = hull[i - 1]
            val b = hull[i]
            for (y in a + 1 until b) {
                val x = edge[a] + (edge[b] - edge[a]).toDouble() * (y - a) / (b - a)
                edge[y] = if (left) floor(x).toInt() else ceil(x).toInt()
            }
        }
    }
}
