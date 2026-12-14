package mihon.data.panel

import android.content.Context
import android.graphics.Bitmap
import android.os.Process
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.LiteRtException
import com.google.ai.edge.litert.TensorBuffer
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

enum class PanelUpscaleModel(
    val label: String,
    val asset: String,
    val core: Int,
    val halo: Int,
    val cacheKey: String,
) {
    WAIFU2X("waifu2x", "waifu2x/art-scale2x.tflite", 96, 7, "waifu2x-art-96-v1"),
    CUGAN_SE("Real-CUGAN SE", "realcugan/se-conservative.tflite", 128, 18, "cugan-se-conservative-128-v1"),
    CUGAN_PRO("Real-CUGAN Pro", "realcugan/pro-denoise3.tflite", 128, 18, "cugan-pro-denoise3-128-v1"),
}

/** Serial GPU inference with a bounded CPU fallback. The native model and its buffers belong to the worker, including during teardown. */
class PanelUpscaler(context: Context, private val variant: PanelUpscaleModel = PanelUpscaleModel.WAIFU2X) : Closeable {
    private val app = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "panel-upscale")
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private var engine: Engine? = null

    private var accelerator = Accelerator.GPU

    suspend fun upscale(source: Bitmap): Bitmap = withContext(dispatcher) {
        try {
            runPanel(source)
        } catch (error: LiteRtException) {
            if (accelerator == Accelerator.CPU) throw error
            Log.w("PanelUpscaler", "GPU unavailable, switching to CPU", error)
            accelerator = Accelerator.CPU
            engine?.close()
            engine = null
            ensureActive()
            runPanel(source)
        }
    }

    private suspend fun runPanel(source: Bitmap): Bitmap {
        val current = engine ?: Engine.create(app, accelerator, variant).also {
            engine = it
            Log.i("PanelUpscaler", "Using ${accelerator.name} for ${variant.label}")
        }
        return current.run(source)
    }

    override fun close() {
        executor.execute { engine?.close() }
        dispatcher.close()
    }

    private class Engine(
        private val model: CompiledModel,
        private val variant: PanelUpscaleModel,
        private val inputBuffers: List<TensorBuffer>,
        private val outputBuffers: List<TensorBuffer>,
    ) : Closeable {
        companion object {
            fun create(context: Context, accelerator: Accelerator, variant: PanelUpscaleModel): Engine {
                val options = CompiledModel.Options(accelerator).apply {
                    if (accelerator == Accelerator.GPU) {
                        gpuOptions = CompiledModel.GpuOptions(
                            precision = CompiledModel.GpuOptions.Precision.FP16,
                            serializationDir = context.codeCacheDir.absolutePath,
                            modelCacheKey = variant.cacheKey,
                            serializeProgramCache = true,
                        )
                    } else {
                        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 3)
                        cpuOptions = CompiledModel.CpuOptions(threads, null, null)
                    }
                }
                val model = CompiledModel.create(context.assets, variant.asset, options)
                var inputs = emptyList<TensorBuffer>()
                var outputs = emptyList<TensorBuffer>()
                try {
                    inputs = model.createInputBuffers()
                    outputs = model.createOutputBuffers()
                    return Engine(model, variant, inputs, outputs)
                } catch (e: Throwable) {
                    inputs.forEach { it.close() }
                    outputs.forEach { it.close() }
                    model.close()
                    throw e
                }
            }
        }

        private val core = variant.core
        private val halo = variant.halo
        private val inputSize = core + 2 * halo
        private val outputSize = core * 2
        private val tile = IntArray(inputSize * inputSize)
        private val rgb = FloatArray(tile.size * 3)
        private val colors = IntArray(outputSize * outputSize)
        private val columns = IntArray(inputSize)
        private val rows = IntArray(inputSize)
        private val gates = if (variant == PanelUpscaleModel.CUGAN_SE || variant == PanelUpscaleModel.CUGAN_PRO) {
            FloatArray(385)
        } else {
            null
        }

        suspend fun run(source: Bitmap): Bitmap {
            val result = Bitmap.createBitmap(source.width * 2, source.height * 2, Bitmap.Config.ARGB_8888)
            try {
                val nx = (source.width + core - 1) / core
                val ny = (source.height + core - 1) / core
                val monochrome = gates != null && preparePanel(source, gates)
                for (index in 0 until nx * ny) {
                    val x = index % nx * core
                    val y = index / nx * core
                    coroutineContext.ensureActive()
                    fillInput(source, x, y)
                    inputBuffers[0].writeFloat(rgb)
                    model.run(inputBuffers, outputBuffers)
                    val values = outputBuffers[0].readFloat()
                    val width = minOf(core, source.width - x) * 2
                    val height = minOf(core, source.height - y) * 2
                    for (row in 0 until height) {
                        for (col in 0 until width) {
                            val i = row * outputSize + col
                            val r = (values[3 * i] * 255).roundToInt()
                            val g = (values[3 * i + 1] * 255).roundToInt()
                            val b = (values[3 * i + 2] * 255).roundToInt()
                            colors[i] = if (monochrome) {
                                val gray = (54 * r + 183 * g + 19 * b + 128) shr 8
                                android.graphics.Color.rgb(gray, gray, gray)
                            } else {
                                android.graphics.Color.rgb(r, g, b)
                            }
                        }
                    }
                    result.setPixels(colors, 0, outputSize, x * 2, y * 2, width, height)
                }
                coroutineContext.ensureActive()
                result.prepareToDraw()
                return result
            } catch (e: Throwable) {
                result.recycle()
                throw e
            }
        }

        // Estimate CUGAN's four global attention vectors from the entire panel. A patch of
        // regular screentone alone can give extreme gains and introduce false colors elsewhere.
        private suspend fun preparePanel(source: Bitmap, gates: FloatArray): Boolean {
            val w = minOf(source.width, core)
            val h = minOf(source.height, core)
            val bins = IntArray(w * h * 4)
            val row = IntArray(source.width)
            val columnBins = IntArray(source.width) { (it.toLong() * w / source.width).toInt() }
            var monochrome = true
            for (y in 0 until source.height) {
                coroutineContext.ensureActive()
                source.getPixels(row, 0, source.width, 0, y, source.width, 1)
                val base = (y.toLong() * h / source.height).toInt() * w
                for (x in row.indices) {
                    val pixel = row[x]
                    val r = (pixel shr 16) and 255
                    val g = (pixel shr 8) and 255
                    val b = pixel and 255
                    if (r != g || g != b) {
                        monochrome = false
                    }
                    val i = 4 * (base + columnBins[x])
                    bins[i] += r
                    bins[i + 1] += g
                    bins[i + 2] += b
                    bins[i + 3]++
                }
            }
            val pixels = IntArray(w * h) { i ->
                val j = 4 * i
                val n = bins[j + 3]
                android.graphics.Color.rgb(
                    (bins[j] + n / 2) / n, (bins[j + 1] + n / 2) / n, (bins[j + 2] + n / 2) / n,
                )
            }
            val preview = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
            try {
                fillInput(preview, 0, 0)
            } finally {
                preview.recycle()
            }
            gates.fill(0f)
            inputBuffers[0].writeFloat(rgb)
            inputBuffers[1].writeFloat(gates)
            model.run(inputBuffers, outputBuffers)
            outputBuffers[1].readFloat().copyInto(gates)
            gates[gates.lastIndex] = 1f
            inputBuffers[1].writeFloat(gates)
            return monochrome
        }

        private fun fillInput(source: Bitmap, x: Int, y: Int) {
            pixelsForAxis(columns, x, source.width)
            pixelsForAxis(rows, y, source.height)
            val left = columns.min()
            val top = rows.min()
            source.getPixels(tile, 0, inputSize, left, top, columns.max() - left + 1, rows.max() - top + 1)
            var dest = 0
            for (row in rows) {
                val rowOffset = (row - top) * inputSize
                for (column in columns) {
                    val color = tile[rowOffset + column - left]
                    rgb[dest++] = ((color shr 16) and 255) / 255f
                    rgb[dest++] = ((color shr 8) and 255) / 255f
                    rgb[dest++] = (color and 255) / 255f
                }
            }
        }

        private fun pixelsForAxis(indices: IntArray, origin: Int, length: Int) {
            for (i in indices.indices) {
                val p = origin + i - halo
                indices[i] = if (variant == PanelUpscaleModel.WAIFU2X || length == 1 || p in 0 until length) {
                    p.coerceIn(0, length - 1)
                } else {
                    val period = 2 * (length - 1)
                    val reflected = Math.floorMod(p, period)
                    minOf(reflected, period - reflected)
                }
            }
        }

        override fun close() {
            inputBuffers.forEach { it.close() }
            outputBuffers.forEach { it.close() }
            model.close()
        }
    }
}
