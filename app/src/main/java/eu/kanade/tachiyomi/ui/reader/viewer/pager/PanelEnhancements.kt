package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.LruCache
import androidx.core.view.children
import eu.kanade.presentation.reader.PanelEnhancementMark
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.data.panel.PanelUpscaleModel
import mihon.data.panel.PanelUpscaler
import tachiyomi.core.common.util.system.logcat
import java.io.Closeable

internal data class PanelBitmapKey(
    val chapterId: Long?,
    val chapterUrl: String,
    val pageIndex: Int,
    val inserted: Boolean,
    val region: Rect,
    val split: Boolean,
    val invert: Boolean,
    val variant: PanelUpscaleModel,
)

internal class PanelBitmapCache : LruCache<PanelBitmapKey, Bitmap>(
    minOf(Runtime.getRuntime().maxMemory() / 8, 48L * 1024 * 1024).toInt(),
) {
    override fun sizeOf(key: PanelBitmapKey, value: Bitmap) = value.allocationByteCount
}

/** Only the current panel and the following reading-order panel are eligible. All scheduling runs on main. */
internal class PanelEnhancements(
    private val viewer: PagerViewer,
    private val scope: CoroutineScope,
    val variant: PanelUpscaleModel,
) : Closeable {
    private val worker = PanelUpscaler(viewer.activity, variant)
    private val cache = viewer.activity.viewModel.panelBitmapCache
    private var active: PagerPageHolder? = null
    private var job: Job? = null
    private var scheduled = false
    private var closed = false
    private val refresh = Runnable {
        scheduled = false
        update()
    }

    fun schedule() {
        if (closed || scheduled) return
        scheduled = true
        viewer.pager.postOnAnimation(refresh)
    }

    private fun update() {
        val pager = viewer.pager
        val index = pager.currentItem
        val step = if (viewer is R2LPagerViewer) -1 else 1
        val holders = pager.children.filterIsInstance<PagerPageHolder>().associateBy { it.item }
        val current = holders[viewer.adapter.items.getOrNull(index)]
        val next = holders[viewer.adapter.items.getOrNull(index + step)]
        var candidate: PagerPageHolder? = null
        var key: PanelBitmapKey? = null
        for (holder in listOfNotNull(current, next)) {
            if (holder.panelSource == null) continue
            val region = viewer.adapter.regionFor(holder.page, holder.item)
            holder.enhancementChecked = true
            if (region == null) continue
            val page = holder.page
            val id = PanelBitmapKey(
                page.chapter.chapter.id, page.chapter.chapter.url, page.index, page is InsertPage, region,
                split = viewer.config.dualPageSplit && !viewer.config.dualPageRotateToFit,
                invert = viewer.config.dualPageInvert,
                variant = variant,
            )
            val displayed = holder.enhancedPanel
            if (displayed != null) {
                if (holder === current && cache.get(id) !== displayed) cache.put(id, displayed)
                continue
            }
            val cached = cache.get(id)
            val processingCurrent = holder === current && holder === active
            if (cached != null) {
                holder.enhancedPanel = cached
            } else if (candidate == null &&
                (processingCurrent || holder.needsEnhancement(region, preloading = holder !== current)) &&
                region.width().toLong() * region.height() * 16 <= cache.maxSize()
            ) {
                candidate = holder
                key = id
            }
        }
        if (active === candidate) return
        job?.cancel()
        active?.enhancementRunning = false
        active = null
        if (!viewer.pagerIdle || candidate == null || key == null) return
        start(candidate, key)
    }

    private fun start(target: PagerPageHolder, targetKey: PanelBitmapKey) {
        val input = target.panelSource ?: return
        active = target
        target.enhancementRunning = true
        job = scope.launch {
            try {
                val original = input.openBitmapRegion(targetKey.region)
                if (original == null) {
                    target.enhancementFailed = true
                    return@launch
                }
                val enhanced = try {
                    check(original.width == targetKey.region.width() && original.height == targetKey.region.height())
                    worker.upscale(original)
                } finally {
                    original.recycle()
                }
                if (!closed && target.isAttachedToWindow && target.panelSource === input) {
                    // Preloading may use free space but must not evict the panel the reader is rotating.
                    if (viewer.adapter.items.getOrNull(viewer.pager.currentItem) == target.item ||
                        enhanced.allocationByteCount <= cache.maxSize() - cache.size()
                    ) {
                        cache.put(targetKey, enhanced)
                    }
                    target.enhancedPanel = enhanced
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!closed) target.enhancementFailed = true
                logcat(LogPriority.WARN, e) { "Could not enhance panel" }
            } catch (_: OutOfMemoryError) {
                if (!closed) {
                    cache.evictAll()
                    target.enhancementFailed = true
                }
            } finally {
                if (job === coroutineContext[Job]) {
                    target.enhancementRunning = false
                    active = null
                    schedule()
                }
            }
        }
    }

    fun stop() {
        viewer.pager.removeCallbacks(refresh)
        scheduled = false
        job?.cancel()
        job = null
        active?.enhancementRunning = false
        active = null
        viewer.pager.children.filterIsInstance<PagerPageHolder>().forEach {
            it.enhancementFailed = false
            it.enhancementChecked = false
            it.enhancedPanel = null
        }
    }

    override fun close() {
        closed = true
        stop()
        worker.close()
    }
}

internal fun panelEnhancementMark(drawn: Boolean, running: Boolean, scale: Float): PanelEnhancementMark? = when {
    drawn -> PanelEnhancementMark.Complete
    running -> PanelEnhancementMark.Processing
    scale > 0f && scale <= 1f -> PanelEnhancementMark.Unnecessary
    else -> null
}

internal fun panelNeedsFitUpscale(
    width: Int,
    height: Int,
    viewportWidth: Int,
    viewportHeight: Int,
    rotated: Boolean,
): Boolean {
    val displayedWidth = if (rotated) height else width
    val displayedHeight = if (rotated) width else height
    return width > 0 && height > 0 && displayedWidth < viewportWidth && displayedHeight < viewportHeight
}
