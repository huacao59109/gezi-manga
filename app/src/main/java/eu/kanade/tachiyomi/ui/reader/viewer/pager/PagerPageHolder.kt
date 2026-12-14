package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import androidx.core.view.children
import androidx.core.view.isVisible
import com.davemorrissey.labs.subscaleview.ImageRotation
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.databinding.ReaderErrorBinding
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderProgressIndicator
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.widget.ViewPagerAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import logcat.LogPriority
import mihon.domain.panel.interactor.DetectPanels
import okio.Buffer
import okio.BufferedSource
import okio.ByteString
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.Panel
import tachiyomi.core.common.util.system.ReadingDirection
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * View of the ViewPager that contains a page of a chapter.
 */
@SuppressLint("ViewConstructor")
class PagerPageHolder(
    readerThemedContext: Context,
    val viewer: PagerViewer,
    val page: ReaderPage,
    override val item: Any = page,
) : ReaderPageImageView(readerThemedContext), ViewPagerAdapter.PositionableView {

    private val detectPanels: DetectPanels by lazy { Injekt.get() }

    internal var loadFailed = false
        private set

    /**
     * Loading progress bar to indicate the current progress.
     */
    private var progressIndicator: ReaderProgressIndicator? = null // = ReaderProgressIndicator(readerThemedContext)

    /**
     * Error layout to show when the image fails to load.
     */
    private var errorLayout: ReaderErrorBinding? = null

    private val scope = MainScope()

    init {
        scope.launch { loadPageAndProcessStatus() }
    }

    /**
     * Called when this view is detached from the window. Unsubscribes any active subscription.
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onDetachedFromWindow() {
        enhancedPanel = null
        super.onDetachedFromWindow()
        scope.cancel()
        recycle()
    }

    private fun initProgressIndicator() {
        if (progressIndicator == null) {
            progressIndicator = ReaderProgressIndicator(context)
            addView(progressIndicator)
        }
    }

    /**
     * Loads the page and processes changes to the page's status.
     *
     * Returns immediately if the page has no PageLoader.
     * Otherwise, this function does not return. It will continue to process status changes until
     * the Job is cancelled.
     */
    private suspend fun loadPageAndProcessStatus() {
        val loader = page.chapter.pageLoader ?: return

        supervisorScope {
            launchIO {
                loader.loadPage(page)
            }
            page.statusFlow.collectLatest { state ->
                when (state) {
                    Page.State.Queue -> setQueued()
                    Page.State.LoadPage -> setLoading()
                    Page.State.DownloadImage -> {
                        setDownloading()
                        page.progressFlow.collectLatest { value ->
                            progressIndicator?.setProgress(value)
                        }
                    }
                    Page.State.Ready -> setImage()
                    is Page.State.Error -> setError(state.error)
                }
            }
        }
    }

    /**
     * Called when the page is queued.
     */
    private fun setQueued() {
        initProgressIndicator()
        progressIndicator?.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is loading.
     */
    private fun setLoading() {
        initProgressIndicator()
        progressIndicator?.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is downloading.
     */
    private fun setDownloading() {
        initProgressIndicator()
        progressIndicator?.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is ready.
     */
    private suspend fun setImage() {
        progressIndicator?.setProgress(0)
        loadFailed = false
        enhancedPanel = null
        enhancementFailed = false
        enhancementChecked = false
        val adapter = viewer.adapter
        val panelMode = viewer.config.panelNavigation
        val detect = panelMode && !adapter.hasLayout(page)
        if (detect) {
            initProgressIndicator()
            progressIndicator?.show()
        }
        val knownRegion = adapter.regionFor(page, item)
        val cachedBytes = if (panelMode) adapter.panelSources.get(page) else null
        try {
            val result = withIOContext {
                val source = cachedBytes?.let { Buffer().write(it) } ?: run {
                    val stream = requireNotNull(page.stream) { "Missing image stream for page ${page.number}" }
                    stream().use { process(page, Buffer().readFrom(it)) }
                }
                val animated = ImageUtil.isAnimatedAndSupported(source)
                val panels = if (detect && !animated) detectPagePanels(source) else emptyList()
                val crop = if (!animated && viewer.config.imageCropBorders &&
                    panels.isEmpty() && knownRegion == null
                ) {
                    ImageUtil.detectBorderCrop(source)
                } else {
                    null
                }
                val background = if (!animated && viewer.config.automaticBackground) {
                    ImageUtil.chooseBackground(context, source.peek().inputStream())
                } else {
                    null
                }
                val bytes = if (panels.size > 1 && source.buffer.size <= adapter.panelSources.maxSize()) {
                    source.peek().readByteString()
                } else {
                    null
                }
                val rotateWholeFallback = panelMode && viewer.config.dualPageRotateToFit && !animated &&
                    panels.isEmpty() && knownRegion == null &&
                    (crop?.let { it.width() > it.height() } ?: ImageUtil.isWideImage(source))
                LoadResult(source, animated, background, panels, bytes, rotateWholeFallback)
            }
            result.bytes?.let { adapter.panelSources.put(page, it) }
            if (detect) adapter.setPanels(page, result.panels)
            currentCoroutineContext().ensureActive()

            val panel = adapter.panelFor(page, item)
            val region = panel?.rect
            fileMask = panel?.takeIf { it.visibleParts.isNotEmpty() }?.let { shape ->
                Path().apply {
                    for (part in shape.visibleParts) {
                        addRect(
                            (part.left - shape.rect.left).toFloat(), (part.top - shape.rect.top).toFloat(),
                            (part.right - shape.rect.left).toFloat(), (part.bottom - shape.rect.top).toFloat(),
                            Path.Direction.CW,
                        )
                    }
                }
            }
            val rotation = panelRotation(
                wide = region?.let { it.width() > it.height() } ?: result.rotateWholeFallback,
                enabled = panelMode && viewer.config.dualPageRotateToFit,
                inverted = viewer.config.dualPageRotateToFitInvert,
            )
            val imageConfig = if (region != null) {
                Config(
                    zoomDuration = viewer.config.doubleTapAnimDuration,
                    minimumScaleType = SCALE_TYPE_CENTER_INSIDE,
                    sourceRegion = region,
                    rotation = rotation,
                )
            } else {
                Config(
                    zoomDuration = viewer.config.doubleTapAnimDuration,
                    minimumScaleType = viewer.config.imageScaleType,
                    cropBorders = viewer.config.imageCropBorders,
                    zoomStartPosition = viewer.config.imageZoomType,
                    landscapeZoom = viewer.config.landscapeZoom && rotation == ImageRotation.ROTATION_0,
                    rotation = rotation,
                )
            }
            pageBackground = result.background
            setImage(result.source, result.isAnimated, imageConfig)
            viewer.updateEnhancements()
            removeErrorLayout()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
            setError(e)
        }
    }

    private suspend fun detectPagePanels(source: BufferedSource): List<Panel> {
        return try {
            val decoded = decodePanelBitmap(source) ?: return emptyList()
            try {
                detectPanels.await(
                    cacheKey = panelDetectionCacheKey(),
                    image = decoded.bitmap,
                    originalWidth = decoded.originalWidth,
                    originalHeight = decoded.originalHeight,
                    direction = readingDirection(),
                ).panels
            } finally {
                decoded.bitmap.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Could not detect panels on page ${page.number}" }
            emptyList()
        }
    }

    private fun decodePanelBitmap(source: BufferedSource): DecodedPanelBitmap? {
        val bounds = source.peek().inputStream().use(::decodeImageDecoderBounds)
        if (bounds == null) {
            logcat(LogPriority.VERBOSE) { "Panel nav decodeBitmap failed: bounds unavailable" }
            return null
        }

        val largestDimension = maxOf(bounds.width, bounds.height)
        if (largestDimension <= 0) {
            logcat(LogPriority.VERBOSE) { "Panel nav decodeBitmap failed: dimensions <= 0" }
            return null
        }

        val sampleSize = generateSequence(1) { it * 2 }
            .first { largestDimension / it <= 800 }

        val bitmap = source.peek().inputStream().use {
            decodeImageDecoderBitmap(it, sampleSize)
        }

        if (bitmap == null) {
            logcat(LogPriority.VERBOSE) {
                "Panel nav decodeBitmap failed: bitmap null after decode with sampleSize=$sampleSize"
            }
            return null
        }

        logcat(LogPriority.VERBOSE) {
            "Panel nav decodeBitmap success sampleSize=$sampleSize " +
                "bitmapSize=${bitmap.width}x${bitmap.height} " +
                "originalSize=${bounds.width}x${bounds.height} " +
                "config=${bitmap.config}"
        }

        return DecodedPanelBitmap(
            bitmap = bitmap,
            originalWidth = bounds.width,
            originalHeight = bounds.height,
        )
    }

    private fun readingDirection(): ReadingDirection {
        return when (viewer) {
            is R2LPagerViewer -> ReadingDirection.RTL
            is VerticalPagerViewer -> ReadingDirection.VERTICAL
            else -> ReadingDirection.LTR
        }
    }

    private fun panelDetectionCacheKey(): String {
        val pageType = if (page is InsertPage) "insert" else "page"
        return buildString {
            append(page.chapter.chapter.id)
            append(':')
            append(page.index)
            append(':')
            append(pageType)
            append(':')
            append(viewer.config.dualPageSplit)
            append(':')
            append(viewer.config.dualPageInvert)
            append(':')
            append(viewer.config.dualPageRotateToFit)
            append(':')
            append(viewer.config.dualPageRotateToFitInvert)
            append(':')
            append(page.url)
            append(':')
            append(page.imageUrl ?: "")
        }
    }

    private fun process(page: ReaderPage, imageSource: BufferedSource): BufferedSource {
        if (viewer.config.dualPageRotateToFit) {
            // Detection and ordering use the unrotated source. The tile viewer rotates the selected crop.
            return if (viewer.config.panelNavigation) imageSource else rotateDualPage(imageSource)
        }

        if (!viewer.config.dualPageSplit) {
            return imageSource
        }

        if (page is InsertPage) {
            return splitInHalf(imageSource)
        }

        val isDoublePage = ImageUtil.isWideImage(imageSource)
        if (!isDoublePage) {
            return imageSource
        }

        onPageSplit(page)

        return splitInHalf(imageSource)
    }

    private fun rotateDualPage(imageSource: BufferedSource): BufferedSource {
        val isDoublePage = ImageUtil.isWideImage(imageSource)
        return if (isDoublePage) {
            val rotation = if (viewer.config.dualPageRotateToFitInvert) -90f else 90f
            ImageUtil.rotateImage(imageSource, rotation)
        } else {
            imageSource
        }
    }

    private fun splitInHalf(imageSource: BufferedSource): BufferedSource {
        var side = when {
            viewer is L2RPagerViewer && page is InsertPage -> ImageUtil.Side.RIGHT
            viewer !is L2RPagerViewer && page is InsertPage -> ImageUtil.Side.LEFT
            viewer is L2RPagerViewer && page !is InsertPage -> ImageUtil.Side.LEFT
            viewer !is L2RPagerViewer && page !is InsertPage -> ImageUtil.Side.RIGHT
            else -> error("We should choose a side!")
        }

        if (viewer.config.dualPageInvert) {
            side = when (side) {
                ImageUtil.Side.RIGHT -> ImageUtil.Side.LEFT
                ImageUtil.Side.LEFT -> ImageUtil.Side.RIGHT
            }
        }

        return ImageUtil.splitInHalf(imageSource, side)
    }

    private fun onPageSplit(page: ReaderPage) {
        val newPage = InsertPage(page)
        viewer.onPageSplit(page, newPage)
    }

    /**
     * Called when the page has an error.
     */
    private fun setError(error: Throwable?) {
        loadFailed = true
        viewer.reportPanelMark(item, null)
        enhancedPanel = null
        viewer.updateEnhancements()
        progressIndicator?.hide()
        showErrorLayout(error)
    }

    internal var enhancedPanel: Bitmap? = null
        set(value) {
            if (field !== value) {
                field = value
                invalidate()
            }
        }

    internal var enhancementFailed = false
    internal var enhancementChecked = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    internal var enhancementRunning = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val imageOrigin = PointF()
    private val enhancementPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var fileMask: Path? = null
    private val viewMask = Path()
    private val panelTransform = Matrix()

    internal fun needsEnhancement(region: Rect, preloading: Boolean): Boolean {
        if (loadFailed || enhancementFailed || panelSource == null) return false
        val image = children.filterIsInstance<SubsamplingScaleImageView>().firstOrNull() ?: return false
        if (image.isReady && image.scale > 0f) return image.scale > 1f
        // An off-screen child may not have drawn its base tiles yet.
        val rotated = image.imageRotation == ImageRotation.ROTATION_90 || image.imageRotation == ImageRotation.ROTATION_270
        return preloading && panelNeedsFitUpscale(
            region.width(), region.height(), viewer.pager.width, viewer.pager.height, rotated,
        )
    }

    internal fun visibleRotation(): Boolean? {
        if (loadFailed) return false
        val image = children.filterIsInstance<SubsamplingScaleImageView>().firstOrNull() ?: return null
        if (!image.isReady) return null
        return image.imageRotation == ImageRotation.ROTATION_90 || image.imageRotation == ImageRotation.ROTATION_270
    }

    // Draw in the original crop's coordinate system. Zoom and rotation keep using the original view.
    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child !is SubsamplingScaleImageView) return super.drawChild(canvas, child, drawingTime)
        val mask = fileMask
        val enhance = viewer.config.panelNavigation && viewer.config.panelEnhancement && !loadFailed
        if (mask == null && !enhance) return super.drawChild(canvas, child, drawingTime)
        val layer = if (mask != null) canvas.saveLayer(null, null) else 0
        val more = super.drawChild(canvas, child, drawingTime)
        // SSIV consumes pending pan/zoom during its draw. Use the resulting transform for both layers.
        val mapped = child.isReady && child.scale > 0f && child.sourceToViewCoord(0f, 0f, imageOrigin) != null
        if (mapped && (mask != null || enhancedPanel != null)) {
            panelTransform.setRotate(child.imageRotation.rotation.toFloat())
            when (child.imageRotation) {
                ImageRotation.ROTATION_90 -> panelTransform.postTranslate(child.sHeight.toFloat(), 0f)
                ImageRotation.ROTATION_180 -> panelTransform.postTranslate(child.sWidth.toFloat(), child.sHeight.toFloat())
                ImageRotation.ROTATION_270 -> panelTransform.postTranslate(0f, child.sWidth.toFloat())
                else -> {}
            }
            panelTransform.postScale(child.scale, child.scale)
            panelTransform.postTranslate(child.left + imageOrigin.x, child.top + imageOrigin.y)
        }
        if (mapped && enhance) {
            val drawn = enhancedPanel?.let { drawEnhancedPanel(canvas, child, it) } == true
            viewer.reportPanelMark(item, if (enhancementChecked) panelEnhancementMark(drawn, enhancementRunning, child.scale) else null)
        }
        if (mask != null) {
            if (mapped) {
                mask.transform(panelTransform, viewMask)
                canvas.clipOutPath(viewMask)
            }
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.restoreToCount(layer)
        }
        return more
    }

    private fun drawEnhancedPanel(canvas: Canvas, child: SubsamplingScaleImageView, bitmap: Bitmap): Boolean {
        if (bitmap.width > canvas.maximumBitmapWidth || bitmap.height > canvas.maximumBitmapHeight) return false
        val save = canvas.save()
        canvas.concat(panelTransform)
        bitmapBounds.set(0, 0, child.sWidth, child.sHeight)
        canvas.drawBitmap(bitmap, null, bitmapBounds, enhancementPaint)
        canvas.restoreToCount(save)
        return true
    }

    private val bitmapBounds = Rect()

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val image = if (changed && viewer.config.panelNavigation) {
            children.filterIsInstance<SubsamplingScaleImageView>().firstOrNull()
        } else {
            null
        }
        val oldWidth = image?.width ?: 0
        val oldHeight = image?.height ?: 0
        super.onLayout(changed, left, top, right, bottom)
        if (image == null || !image.isReady || oldWidth == 0 || oldHeight == 0 ||
            image.width == 0 || image.height == 0 || (oldWidth == image.width && oldHeight == image.height)
        ) return

        // SSIV normally carries the previous zoom across a resize. Fit its existing tiles
        // to the new viewport before the next draw, including when the panel itself is rotated.
        image.setZoomLimitsForFit(image.minScale)
        image.resetScaleAndCenter()
        viewer.updateEnhancements()
    }

    override fun onImageLoaded() {
        super.onImageLoaded()
        viewer.onPanelImageReady(item)
        viewer.updateEnhancements()
        progressIndicator?.hide()
    }

    /**
     * Called when an image fails to decode.
     */
    override fun onImageLoadError(error: Throwable?) {
        super.onImageLoadError(error)
        setError(error)
    }

    /**
     * Called when an image is zoomed in/out.
     */
    override fun onScaleChanged(newScale: Float) {
        super.onScaleChanged(newScale)
        viewer.updateEnhancements()
        viewer.activity.hideMenu()
    }

    private fun showErrorLayout(error: Throwable?): ReaderErrorBinding {
        if (errorLayout == null) {
            errorLayout = ReaderErrorBinding.inflate(LayoutInflater.from(context), this, true)
            errorLayout?.actionRetry?.viewer = viewer
            errorLayout?.actionRetry?.setOnClickListener {
                page.chapter.pageLoader?.retryPage(page)
            }
        }

        val imageUrl = page.imageUrl
        errorLayout?.actionOpenInWebView?.isVisible = imageUrl != null
        if (imageUrl != null) {
            if (imageUrl.startsWith("http", true)) {
                errorLayout?.actionOpenInWebView?.viewer = viewer
                errorLayout?.actionOpenInWebView?.setOnClickListener {
                    val sourceId = viewer.activity.viewModel.manga?.source

                    val intent = WebViewActivity.newIntent(context, imageUrl, sourceId)
                    context.startActivity(intent)
                }
            }
        }

        errorLayout?.errorMessage?.text = with(context) { error?.formattedMessage }
            ?: context.stringResource(MR.strings.decode_image_error)

        errorLayout?.root?.isVisible = true
        return errorLayout!!
    }

    /**
     * Removes the decode error layout from the holder, if found.
     */
    private fun removeErrorLayout() {
        errorLayout?.root?.isVisible = false
        errorLayout = null
    }
}

private data class LoadResult(
    val source: BufferedSource,
    val isAnimated: Boolean,
    val background: Drawable?,
    val panels: List<Panel>,
    val bytes: ByteString?,
    val rotateWholeFallback: Boolean,
)

private data class DecodedPanelBitmap(
    val bitmap: Bitmap,
    val originalWidth: Int,
    val originalHeight: Int,
)
