package mihon.data.panel

import kotlin.math.roundToInt

/** Trace light balloon paper on the detector's sampled page. Store horizontal bands in file coordinates. */
internal class BalloonOutline(
    private val width: Int,
    private val height: Int,
    private val sampledWidth: Int,
    private val sampledHeight: Int,
    private val readPixels: (Int, Int, Int, Int) -> IntArray,
) {
    fun trace(text: CropBox): List<CropBox> {
        val pad = (minOf(text.right - text.left, text.bottom - text.top) * 0.18).roundToInt().coerceAtLeast(2)
        val search = text.padded(pad, width, height)
        fun sampleX(x: Int) = (x * sampledWidth.toDouble() / width).roundToInt()
        fun sampleY(y: Int) = (y * sampledHeight.toDouble() / height).roundToInt()
        val x0 = sampleX(search.left)
        val y0 = sampleY(search.top)
        val w = sampleX(search.right) - x0
        val h = sampleY(search.bottom) - y0
        if (w < 3 || h < 3) return emptyList()

        val pixels = readPixels(x0, y0, w, h)
        val paper = BooleanArray(w * h) { i ->
            val rgb = pixels[i]
            minOf((rgb ushr 16) and 255, (rgb ushr 8) and 255, rgb and 255) >= 210
        }
        val inkBox = CropBox(
            sampleX(text.left) - x0, sampleY(text.top) - y0,
            sampleX(text.right) - x0, sampleY(text.bottom) - y0,
        )
        val queue = IntArray(paper.size)
        val left = IntArray(h) { w }
        val right = IntArray(h)
        for (start in paper.indices) {
            if (!paper[start]) continue
            var count = 0
            var inside = 0
            fun visit(i: Int) {
                if (paper[i]) {
                    paper[i] = false
                    queue[count++] = i
                }
            }
            visit(start)
            var head = 0
            while (head < count) {
                val i = queue[head++]
                val x = i % w
                val y = i / w
                if (x in inkBox.left until inkBox.right && y in inkBox.top until inkBox.bottom) inside++
                if (x > 0) visit(i - 1)
                if (x + 1 < w) visit(i + 1)
                if (y > 0) visit(i - w)
                if (y + 1 < h) visit(i + w)
            }
            // A merged text detection can cover two touching balloons. Keep both substantial
            // paper components; discard isolated white dots and background outside the text.
            if (inside < maxOf(4.0, inkBox.area * 0.12)) continue
            for (j in 0 until count) {
                val i = queue[j]
                val y = i / w
                left[y] = minOf(left[y], i % w)
                right[y] = maxOf(right[y], i % w + 1)
            }
        }

        val bands = mutableListOf<CropBox>()
        for (y in 0 until h) {
            // One sample of allowance keeps antialiased ink at the edge of the paper.
            val prev = (y - 1).coerceAtLeast(0)
            val next = (y + 1).coerceAtMost(h - 1)
            val l = minOf(left[prev], left[y], left[next])
            val r = maxOf(right[prev], right[y], right[next])
            if (l >= r) continue
            fun fileX(x: Int) = ((x0 + x) * width.toDouble() / sampledWidth).roundToInt()
            fun fileY(row: Int) = ((y0 + row) * height.toDouble() / sampledHeight).roundToInt()
            val band = CropBox(fileX(maxOf(0, l - 1)), fileY(y), fileX(minOf(w, r + 1)), fileY(y + 1))
            val last = bands.lastOrNull()
            if (last != null && last.left == band.left && last.right == band.right && last.bottom == band.top) {
                bands[bands.lastIndex] = last.copy(bottom = band.bottom)
            } else {
                bands.add(band)
            }
        }
        // Reject partial contours instead of clipping a separate line of type off the balloon.
        val bounds = bands.reduceOrNull(CropBox::including)?.intersect(text) ?: return emptyList()
        if (bounds.area < text.area * 0.96 || bands.sumOf { it.intersect(text).area } < text.area * 0.60) {
            return emptyList()
        }
        return bands
    }
}
