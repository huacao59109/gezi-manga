package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.children
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.viewpager.widget.ViewPager
import eu.kanade.presentation.reader.PanelEnhancementMark
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import tachiyomi.core.common.preference.toggle
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.injectLazy
import kotlin.math.min

/**
 * Implementation of a [Viewer] to display pages with a [ViewPager].
 */
@Suppress("LeakingThis")
abstract class PagerViewer(val activity: ReaderActivity) : Viewer {

    val downloadManager: DownloadManager by injectLazy()

    private val scope = MainScope()

    /**
     * View pager used by this viewer. It's abstract to implement L2R, R2L and vertical pagers on
     * top of this class.
     */
    val pager = createPager()

    /**
     * Configuration used by the pager, like allow taps, scale mode on images, page transitions...
     */
    val config = PagerConfig(this, scope)

    /**
     * Adapter of the pager.
     */
    internal val adapter = PagerViewerAdapter(this)

    /**
     * Currently active item. It can be a chapter page or a chapter transition.
     */
    private var currentPage: Any? = null
    private var forwardEntry = true
    private var reportedLastPanel = false

    private var enhancements: PanelEnhancements? = null
    internal var panelMark by mutableStateOf<PanelEnhancementMark?>(null)
        private set
    private var indicatorItem: Any? = null

    internal fun reportPanelMark(item: Any, mark: PanelEnhancementMark?) {
        if (item == adapter.items.getOrNull(pager.currentItem)) panelMark = mark
    }

    internal fun onPanelImageReady(item: Any) {
        if (item == adapter.items.getOrNull(pager.currentItem)) activity.syncHohemRotation()
    }

    // Unknown while paging or decoding. Keep the last target until the selected image is visible.
    internal fun displayedRotation(): Boolean? {
        if (!config.panelNavigation || !config.dualPageRotateToFit) return false
        if (!pager.isVisible || !isIdle) return null
        val item = adapter.items.getOrNull(pager.currentItem) ?: return null
        val page = item.readerPage() ?: return false
        if (waitingForPanels()) return null
        return getPageHolder(page)?.visibleRotation()
    }

    internal fun updateEnhancements() {
        if (!scope.isActive) return
        if (!config.panelEnhancement) {
            panelMark = null
            enhancements?.close()
            enhancements = null
            return
        }
        if (!config.panelNavigation) {
            panelMark = null
            enhancements?.stop()
            return
        }
        if (enhancements?.variant != config.panelUpscaleModel) {
            panelMark = null
            enhancements?.close()
            enhancements = PanelEnhancements(this, scope, config.panelUpscaleModel)
        }
        val controller = requireNotNull(enhancements)
        controller.schedule()
    }

    private var displayedPanelMode = config.panelNavigation
    private val volumeGesture = VolumeKeyGesture(
        timeout = ViewConfiguration.getLongPressTimeout().toLong(),
        schedule = { task, delay -> pager.postDelayed(task, delay) },
        unschedule = { pager.removeCallbacks(it) },
        onHold = {
            if (volumeKeysActive()) togglePanelMode()
        },
        onTap = { key ->
            if ((key == KeyEvent.KEYCODE_VOLUME_DOWN) != config.volumeKeysInverted) moveDown() else moveUp()
        },
    )

    internal fun cancelVolumePress() = volumeGesture.cancel()

    internal fun togglePanelMode() {
        if (adapter.items.getOrNull(pager.currentItem).readerPage() != null) {
            activity.viewModel.readerPreferences.panelNavigation.toggle()
        }
    }

    private fun volumeKeysActive() = config.volumeKeysEnabled && !activity.viewModel.state.value.menuVisible

    internal var pendingPanel: PanelPosition? = null

    internal fun panelPosition(): PanelPosition? {
        if (!config.panelNavigation) return null
        pendingPanel?.let { return it }
        val item = adapter.items.getOrNull(pager.currentItem) ?: return null
        val page = item.readerPage() ?: return null
        val index = adapter.panelIndex(page, item) ?: if (enteredBackward(page)) Int.MAX_VALUE else 0
        return page.panelPosition(index)
    }

    internal fun rememberCurrentPanel() {
        if (!displayedPanelMode || !pager.isVisible || pendingPanel != null) return
        val item = adapter.items.getOrNull(pager.currentItem) ?: return
        val page = item.readerPage() ?: return
        if (currentPage !== page || adapter.regionFor(page, item) == null) return
        val index = adapter.panelIndex(page, item) ?: return
        page.panelPosition(index)?.let(activity.viewModel.panelHistory::remember)
    }

    internal val pagerIdle get() = isIdle

    internal fun enteredBackward(page: ReaderPage): Boolean {
        if (page === currentPage) return !forwardEntry
        val position = adapter.items.indexOf(page)
        return if (this is R2LPagerViewer) position > pager.currentItem else position < pager.currentItem
    }

    private fun waitingForPanels(): Boolean {
        val page = adapter.items.getOrNull(pager.currentItem).readerPage() ?: return false
        return config.panelNavigation && (!adapter.hasLayout(page) || adapter.pendingExpansion) &&
            page.status !is Page.State.Error && getPageHolder(page)?.loadFailed != true
    }

    /**
     * Viewer chapters to set when the pager enters idle mode. Otherwise, if the view was settling
     * or dragging, there'd be a noticeable and annoying jump.
     */
    private var awaitingIdleViewerChapters: ViewerChapters? = null

    /**
     * Whether the view pager is currently in idle mode. It sets the awaiting chapters if setting
     * this field to true.
     */
    private var isIdle = true
        set(value) {
            field = value
            if (value) {
                adapter.applyPendingExpansion()
                awaitingIdleViewerChapters?.let { viewerChapters ->
                    setChaptersInternal(viewerChapters)
                    awaitingIdleViewerChapters = null
                    if (viewerChapters.currChapter.pages?.size == 1) {
                        adapter.nextTransition?.to?.let(activity::requestPreloadChapter)
                    }
                }
            }
        }

    private val pagerListener = object : ViewPager.SimpleOnPageChangeListener() {
        override fun onPageSelected(position: Int) {
            if (!activity.isScrollingThroughPages) {
                activity.hideMenu()
            }
            onPageChange(position)
        }

        override fun onPageScrollStateChanged(state: Int) {
            isIdle = state == ViewPager.SCROLL_STATE_IDLE
            activity.syncHohemRotation()
            updateEnhancements()
        }
    }

    init {
        pager.isVisible = false // Don't layout the pager yet
        pager.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        pager.isFocusable = false
        pager.offscreenPageLimit = 1
        pager.id = R.id.reader_pager
        // Expanded pager offsets change as neighboring pages finish detection.
        pager.isSaveEnabled = !config.panelNavigation
        pager.adapter = adapter
        pager.addOnPageChangeListener(pagerListener)
        pager.canStartPaging = { !waitingForPanels() }
        pager.tapListener = { event ->
            val viewPosition = IntArray(2)
            pager.getLocationOnScreen(viewPosition)
            val viewPositionRelativeToWindow = IntArray(2)
            pager.getLocationInWindow(viewPositionRelativeToWindow)
            val pos = PointF(
                (event.rawX - viewPosition[0] + viewPositionRelativeToWindow[0]) / pager.width,
                (event.rawY - viewPosition[1] + viewPositionRelativeToWindow[1]) / pager.height,
            )
            when (config.navigator.getAction(pos)) {
                NavigationRegion.MENU -> activity.toggleMenu()
                NavigationRegion.NEXT -> moveToNext()
                NavigationRegion.PREV -> moveToPrevious()
                NavigationRegion.RIGHT -> moveRight()
                NavigationRegion.LEFT -> moveLeft()
            }
        }
        pager.longTapListener = f@{
            if (activity.viewModel.state.value.menuVisible || config.longTapEnabled) {
                val item = adapter.items.getOrNull(pager.currentItem).readerPage()
                if (item != null) {
                    activity.onPageLongTap(item)
                    return@f true
                }
            }
            false
        }

        config.dualPageSplitChangedListener = { enabled ->
            if (!enabled) {
                cleanupPageSplit()
            }
        }

        config.panelEnhancementChangedListener = ::updateEnhancements

        config.imagePropertyChangedListener = {
            refreshAdapter()
        }

        config.navigationModeChangedListener = {
            val showOnStart = config.navigationOverlayOnStart || config.forceNavigationOverlay
            activity.binding.navigationOverlay.setNavigation(config.navigator, showOnStart)
        }
    }

    override fun destroy() {
        enhancements?.close()
        enhancements = null
        cancelVolumePress()
        super.destroy()
        scope.cancel()
    }

    /**
     * Creates a new ViewPager.
     */
    abstract fun createPager(): Pager

    /**
     * Returns the view this viewer uses.
     */
    override fun getView(): View {
        return pager
    }

    /**
     * Returns the PagerPageHolder for the provided page
     */
    private fun getPageHolder(page: ReaderPage): PagerPageHolder? =
        pager.children
            .filterIsInstance(PagerPageHolder::class.java)
            .firstOrNull { it.page === page && it.item == adapter.items.getOrNull(pager.currentItem) }

    /**
     * Called when a new page (either a [ReaderPage] or [ChapterTransition]) is marked as active
     */
    private fun onPageChange(position: Int) {
        if (!pager.isVisible) return
        val item = adapter.items.getOrNull(position)
        if (item != indicatorItem) {
            indicatorItem = item
            panelMark = null
            pager.children.filterIsInstance<PagerPageHolder>().firstOrNull { it.item == item }?.invalidate()
        }
        val page = item.readerPage() ?: item
        if (page != null && (page !is ReaderPage || pendingPanel?.isSource(page) == false)) {
            pendingPanel = null
        }
        if (page != null && currentPage != page) {
            val allowPreload = checkAllowPreload(page as? ReaderPage)
            val forward = when {
                currentPage is ReaderPage && page is ReaderPage -> {
                    val previous = currentPage as ReaderPage
                    if (page.chapter !== previous.chapter) {
                        page.chapter === adapter.nextTransition?.to
                    } else if (page.number == previous.number) {
                        page is InsertPage
                    } else {
                        page.number > previous.number
                    }
                }
                currentPage is ChapterTransition && page is ReaderPage -> {
                    val transition = currentPage as ChapterTransition
                    (transition is ChapterTransition.Next) == (transition.to === page.chapter)
                }
                else -> true
            }
            reportedLastPanel = false
            forwardEntry = forward
            currentPage = page
            when (page) {
                is ReaderPage -> onReaderPageSelected(page, allowPreload, forward)
                is ChapterTransition -> onTransitionSelected(page)
            }
        }
        rememberCurrentPanel()
        checkLastPanel()
        activity.syncHohemRotation()
        updateEnhancements()
    }

    internal fun checkLastPanel() {
        if (!config.panelNavigation || reportedLastPanel) return
        val item = adapter.items.getOrNull(pager.currentItem) ?: return
        val page = item.readerPage() ?: return
        if (page !== currentPage || page.index != page.chapter.pages?.lastIndex) return
        if (!adapter.isLastPanel(page, item)) return

        reportedLastPanel = true
        activity.onPageSelected(if (page is InsertPage) page.parent else page)
    }

    private fun checkAllowPreload(page: ReaderPage?): Boolean {
        // Page is transition page - preload allowed
        page ?: return true

        // Initial opening - preload allowed
        currentPage ?: return true

        // Allow preload for
        // 1. Going to next chapter from chapter transition
        // 2. Going between pages of same chapter
        // 3. Next chapter page
        return when (page.chapter) {
            (currentPage as? ChapterTransition.Next)?.to -> true
            (currentPage as? ReaderPage)?.chapter -> true
            adapter.nextTransition?.to -> true
            else -> false
        }
    }

    /**
     * Called when a [ReaderPage] is marked as active. It notifies the
     * activity of the change and requests the preload of the next chapter if this is the last page.
     */
    private fun onReaderPageSelected(page: ReaderPage, allowPreload: Boolean, forward: Boolean) {
        val pages = page.chapter.pages ?: return
        logcat { "onReaderPageSelected: ${page.number}/${pages.size}" }
        activity.onPageSelected(page, allowChapterCompletion = !config.panelNavigation)

        // Notify holder of page change
        getPageHolder(page)?.onPageSelected(forward)

        // Skip preload on inserts it causes unwanted page jumping
        if (page is InsertPage) {
            return
        }

        // Preload next chapter once we're within the last 5 pages of the current chapter
        val inPreloadRange = pages.size - page.number < 5
        if (inPreloadRange && allowPreload && page.chapter == adapter.currentChapter) {
            logcat { "Request preload next chapter because we're at page ${page.number} of ${pages.size}" }
            adapter.nextTransition?.to?.let(activity::requestPreloadChapter)
        }
    }

    /**
     * Called when a [ChapterTransition] is marked as active. It request the
     * preload of the destination chapter of the transition.
     */
    private fun onTransitionSelected(transition: ChapterTransition) {
        logcat { "onTransitionSelected: $transition" }
        val toChapter = transition.to
        if (toChapter != null) {
            logcat { "Request preload destination chapter because we're on the transition" }
            activity.requestPreloadChapter(toChapter)
        } else if (transition is ChapterTransition.Next) {
            // No more chapters, show menu because the user is probably going to close the reader
            activity.showMenu()
        }
    }

    /**
     * Tells this viewer to set the given [chapters] as active. If the pager is currently idle,
     * it sets the chapters immediately, otherwise they are saved and set when it becomes idle.
     */
    override fun setChapters(chapters: ViewerChapters) {
        if (isIdle) {
            setChaptersInternal(chapters)
        } else {
            awaitingIdleViewerChapters = chapters
        }
    }

    /**
     * Sets the active [chapters] on this pager.
     */
    private fun setChaptersInternal(chapters: ViewerChapters) {
        // Remove listener so the change in item doesn't trigger it
        pager.removeOnPageChangeListener(pagerListener)

        val forceTransition = config.alwaysShowChapterTransition ||
            adapter.items.getOrNull(pager.currentItem) is ChapterTransition
        adapter.setChapters(chapters, forceTransition)

        // Layout the pager once a chapter is being set
        if (pager.isGone) {
            logcat { "Pager first layout" }
            val pages = chapters.currChapter.pages ?: return
            val restoredPage = pendingPanel?.let { saved ->
                adapter.items.filterIsInstance<ReaderPage>().firstOrNull(saved::isSource)
            }
            val page = restoredPage ?: pages[min(chapters.currChapter.requestedPage, pages.lastIndex)]
            if (pendingPanel == null && config.panelNavigation) {
                pendingPanel = page.panelPosition(0)?.let { activity.viewModel.panelHistory.restore(it) }
            }
            pager.setCurrentItem(adapter.firstPosition(page), false)
            pager.isVisible = true
        }

        pager.addOnPageChangeListener(pagerListener)
        // Manually call onPageChange to update the UI
        onPageChange(pager.currentItem)
    }

    /**
     * Tells this viewer to move to the given [page].
     */
    override fun moveToPage(page: ReaderPage) {
        val position = adapter.firstPosition(page)
        if (position != -1) {
            val currentPosition = pager.currentItem
            pager.setCurrentItem(position, true)
            // manually call onPageChange since ViewPager listener is not triggered in this case
            if (currentPosition == position) {
                onPageChange(position)
            }
        } else {
            logcat { "Page $page not found in adapter" }
        }
    }

    /**
     * Moves to the next page.
     */
    open fun moveToNext() {
        moveRight()
    }

    open fun moveToPrevious() {
        moveLeft()
    }

    /**
     * Moves to the page at the right. In L2R this is "next", in R2L this is "previous".
     */
    protected open fun moveRight() {
        if (waitingForPanels()) return
        if (pager.currentItem != adapter.count - 1) {
            val holder = (currentPage as? ReaderPage)?.let(::getPageHolder)
            if (holder != null && !config.panelNavigation && config.navigateToPan && holder.canPanRight()) {
                holder.panRight()
            } else {
                pager.setCurrentItem(pager.currentItem + 1, config.usePageTransitions)
            }
        }
    }

    /**
     * Moves to the page at the left. In L2R this is "previous", in R2L this is "next".
     */
    protected open fun moveLeft() {
        if (waitingForPanels()) return
        if (pager.currentItem != 0) {
            val holder = (currentPage as? ReaderPage)?.let(::getPageHolder)
            if (holder != null && !config.panelNavigation && config.navigateToPan && holder.canPanLeft()) {
                holder.panLeft()
            } else {
                pager.setCurrentItem(pager.currentItem - 1, config.usePageTransitions)
            }
        }
    }

    /**
     * Moves to the page at the top (or previous).
     */
    protected open fun moveUp() {
        moveToPrevious()
    }

    /**
     * Moves to the page at the bottom (or next).
     */
    protected open fun moveDown() {
        moveToNext()
    }

    /**
     * Resets the adapter in order to recreate all the views. Used when a image configuration is
     * changed.
     */
    private fun refreshAdapter() {
        val selected = adapter.items.getOrNull(pager.currentItem)
        val oldPage = selected.readerPage()
        if (displayedPanelMode && !config.panelNavigation) rememberCurrentPanel()
        pendingPanel = when {
            !config.panelNavigation -> null
            !displayedPanelMode -> oldPage?.panelPosition(0)?.let { activity.viewModel.panelHistory.restore(it) }
            else -> panelPosition()
        }
        displayedPanelMode = config.panelNavigation
        pager.isSaveEnabled = !config.panelNavigation
        pager.removeOnPageChangeListener(pagerListener)
        pager.adapter = null
        adapter.refresh()
        pager.adapter = adapter
        val target = if (oldPage is InsertPage && oldPage !in adapter.items) oldPage.parent else oldPage ?: selected
        if (target !== oldPage && oldPage is InsertPage) {
            pendingPanel = pendingPanel?.copy(secondHalf = false)
        }
        val position = adapter.items.indexOf(target)
        if (position >= 0) pager.setCurrentItem(position, false)
        pager.addOnPageChangeListener(pagerListener)
        onPageChange(pager.currentItem)
    }

    /**
     * Called from the containing activity when a key [event] is received. It should return true
     * if the event was handled, false otherwise.
     */
    override fun handleKeyEvent(event: KeyEvent): Boolean {
        val isUp = event.action == KeyEvent.ACTION_UP
        val ctrlPressed = event.metaState.and(KeyEvent.META_CTRL_ON) > 0

        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP -> {
                if (!volumeKeysActive()) {
                    cancelVolumePress()
                    return false
                }
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                        volumeGesture.down(event.keyCode, event.downTime, SystemClock.uptimeMillis())
                    }
                    KeyEvent.ACTION_UP -> volumeGesture.up(event.keyCode, event.downTime, event.eventTime, event.isCanceled)
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (isUp) {
                    if (ctrlPressed) moveToNext() else moveRight()
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (isUp) {
                    if (ctrlPressed) moveToPrevious() else moveLeft()
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (isUp) moveDown()
            KeyEvent.KEYCODE_DPAD_UP -> if (isUp) moveUp()
            KeyEvent.KEYCODE_PAGE_DOWN -> if (isUp) moveDown()
            KeyEvent.KEYCODE_PAGE_UP -> if (isUp) moveUp()
            KeyEvent.KEYCODE_MENU -> if (isUp) activity.toggleMenu()
            else -> return false
        }
        return true
    }

    /**
     * Called from the containing activity when a generic motion [event] is received. It should
     * return true if the event was handled, false otherwise.
     */
    override fun handleGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_CLASS_POINTER != 0) {
            when (event.action) {
                MotionEvent.ACTION_SCROLL -> {
                    if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0.0f) {
                        moveDown()
                    } else {
                        moveUp()
                    }
                    return true
                }
            }
        }
        return false
    }

    fun onPageSplit(currentPage: ReaderPage, newPage: InsertPage) {
        activity.runOnUiThread {
            // Need to insert on UI thread else images will go blank
            if (config.dualPageSplit && !config.dualPageRotateToFit) {
                adapter.onPageSplit(currentPage, newPage)
                if (pendingPanel?.matches(newPage) == true) {
                    val position = adapter.firstPosition(newPage)
                    if (position >= 0) pager.setCurrentItem(position, false)
                }
            }
        }
    }

    private fun cleanupPageSplit() {
        adapter.cleanupPageSplit()
    }
}
