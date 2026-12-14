package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Rect
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.viewer.calculateChapterGap
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import eu.kanade.tachiyomi.widget.ViewPagerAdapter
import okio.ByteString
import tachiyomi.core.common.util.system.Panel
import tachiyomi.core.common.util.system.logcat

/**
 * Pager adapter used by this [viewer] to where [ViewerChapters] updates are posted.
 */
class PagerViewerAdapter(private val viewer: PagerViewer) : ViewPagerAdapter() {

    /**
     * List of currently set items.
     */
    var items: List<Any> = emptyList()
        private set

    private var sourceItems: List<Any> = emptyList()
    private val splits = mutableMapOf<ReaderPage, InsertPage>()
    private val layouts = mutableMapOf<ReaderPage, PanelLayout>()
    internal var pendingExpansion = false
        private set

    // Hold compressed source bytes only. Each neighboring holder decodes its own visible region.
    internal val panelSources = object : LruCache<ReaderPage, ByteString>(12 * 1024 * 1024) {
        override fun sizeOf(key: ReaderPage, value: ByteString): Int = value.size.coerceAtLeast(1)
    }

    var nextTransition: ChapterTransition.Next? = null
        private set

    var currentChapter: ReaderChapter? = null

    /**
     * Context that has been wrapped to use the correct theme values based on the
     * current app theme and reader background color
     */
    private var readerThemedContext = viewer.activity.createReaderThemeContext()

    /**
     * Updates this adapter with the given [chapters]. It handles setting a few pages of the
     * next/previous chapter to allow seamless transitions and inverting the pages if the viewer
     * has R2L direction.
     */
    fun setChapters(chapters: ViewerChapters, forceTransition: Boolean) {
        val newItems = mutableListOf<Any>()

        // Forces chapter transition if there is missing chapters
        val prevHasMissingChapters = calculateChapterGap(chapters.currChapter, chapters.prevChapter) > 0
        val nextHasMissingChapters = calculateChapterGap(chapters.nextChapter, chapters.currChapter) > 0

        // Add previous chapter pages and transition
        chapters.prevChapter?.pages?.let(newItems::addAll)

        // Skip transition page if the chapter is loaded & current page is not a transition page
        if (prevHasMissingChapters || forceTransition || chapters.prevChapter?.state !is ReaderChapter.State.Loaded) {
            newItems.add(ChapterTransition.Prev(chapters.currChapter, chapters.prevChapter))
        }

        chapters.currChapter.pages?.let(newItems::addAll)

        currentChapter = chapters.currChapter

        // Add next chapter transition and pages.
        nextTransition = ChapterTransition.Next(chapters.currChapter, chapters.nextChapter)
            .also {
                if (
                    nextHasMissingChapters ||
                    forceTransition ||
                    chapters.nextChapter?.state !is ReaderChapter.State.Loaded
                ) {
                    newItems.add(it)
                }
            }

        chapters.nextChapter?.pages?.let(newItems::addAll)

        sourceItems = newItems
        val retained = newItems.filterIsInstance<ReaderPage>().toSet()
        splits.keys.retainAll(retained)
        layouts.keys.removeAll { (if (it is InsertPage) it.parent else it) !in retained }
        rebuildItems()
    }

    private fun rebuildItems() {
        items = expandPanelPages(sourceItems, splits, layouts, reverse = viewer is R2LPagerViewer)
        pendingExpansion = false
        notifyDataSetChanged()
    }

    internal fun panelIndex(page: ReaderPage, item: Any) = layouts[page]?.indexOf(item)

    internal fun hasLayout(page: ReaderPage) = page in layouts

    internal fun panelFor(page: ReaderPage, item: Any) = layouts[page]?.panelFor(item)

    internal fun regionFor(page: ReaderPage, item: Any): Rect? = layouts[page]?.regionFor(item)

    internal fun isLastPanel(page: ReaderPage, item: Any): Boolean {
        val layout = layouts[page] ?: return false
        return page !in splits && layout.isLast(item)
    }

    internal fun firstPosition(page: ReaderPage): Int {
        val key = layouts[page]?.itemAt(page, 0) ?: page
        return items.indexOf(key)
    }

    internal fun setPanels(page: ReaderPage, panels: List<Panel>) {
        if (page in layouts || page !in items) return
        // Keep the existing ViewPager item at the entry edge when detection finishes mid-turn.
        val restore = viewer.pendingPanel?.takeIf { it.matches(page) }
        layouts[page] = PanelLayout(panels, viewer.enteredBackward(page), restore?.panelIndex)
        if (restore != null) viewer.pendingPanel = null
        if (panels.size > 1) {
            pendingExpansion = true
            if (viewer.pagerIdle) applyPendingExpansion()
        }
        viewer.rememberCurrentPanel()
        viewer.checkLastPanel()
    }

    internal fun applyPendingExpansion() {
        if (pendingExpansion) rebuildItems()
    }

    /**
     * Returns the amount of items of the adapter.
     */
    override fun getCount(): Int {
        return items.size
    }

    /**
     * Creates a new view for the item at the given [position].
     */
    override fun createView(container: ViewGroup, position: Int): View {
        return when (val item = items[position]) {
            is ReaderPage -> PagerPageHolder(readerThemedContext, viewer, item)
            is PanelPage -> PagerPageHolder(readerThemedContext, viewer, item.page, item)
            is ChapterTransition -> PagerTransitionHolder(readerThemedContext, viewer, item)
            else -> throw NotImplementedError("Holder for ${item.javaClass} not implemented")
        }
    }

    /**
     * Returns the current position of the given [view] on the adapter.
     */
    override fun getItemPosition(view: Any): Int {
        if (view is PositionableView) {
            val position = items.indexOf(view.item)
            if (position != -1) {
                return position
            } else {
                logcat { "Position for ${view.item} not found" }
            }
        }
        return POSITION_NONE
    }

    fun onPageSplit(currentPage: ReaderPage, newPage: InsertPage) {
        if (currentPage !in sourceItems || splits.putIfAbsent(currentPage, newPage) != null) return
        rebuildItems()
    }

    fun cleanupPageSplit() {
        splits.clear()
        rebuildItems()
    }

    fun refresh() {
        readerThemedContext = viewer.activity.createReaderThemeContext()
        if (!viewer.config.dualPageSplit || viewer.config.dualPageRotateToFit) splits.clear()
        layouts.clear()
        panelSources.evictAll()
        rebuildItems()
    }
}
