package eu.kanade.tachiyomi.ui.reader.viewer.pager

import com.davemorrissey.labs.subscaleview.ImageRotation
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import tachiyomi.core.common.util.system.Panel

internal data class PanelPosition(
    val chapterId: Long,
    val pageIndex: Int,
    val secondHalf: Boolean,
    val panelIndex: Int,
) : java.io.Serializable {
    val historyKey get() = "$chapterId/$pageIndex/${if (secondHalf) 1 else 0}"

    fun isSource(page: ReaderPage) = chapterId == page.chapter.chapter.id && pageIndex == page.index
    fun matches(page: ReaderPage) = isSource(page) && secondHalf == (page is InsertPage)
}

internal fun ReaderPage.panelPosition(index: Int): PanelPosition? {
    val chapterId = chapter.chapter.id ?: return null
    return PanelPosition(chapterId, this.index, this is InsertPage, index)
}

internal data class PanelPage(val page: ReaderPage, val index: Int)

internal fun Any?.readerPage(): ReaderPage? = when (this) {
    is ReaderPage -> this
    is PanelPage -> page
    else -> null
}

/** The source page remains a stable pager item when its detection finishes. */
internal class PanelLayout(private val panels: List<Panel>, backward: Boolean, restoredIndex: Int? = null) {
    val count = panels.size.coerceAtLeast(1)
    private val anchor = restoredIndex?.coerceIn(0, count - 1) ?: if (backward) count - 1 else 0

    fun itemAt(page: ReaderPage, index: Int): Any = if (index == anchor) page else PanelPage(page, index)

    fun indexOf(item: Any) = (item as? PanelPage)?.index ?: anchor

    fun panelFor(item: Any) = panels.getOrNull(indexOf(item))

    fun regionFor(item: Any) = panelFor(item)?.rect

    fun isLast(item: Any) = indexOf(item) == count - 1
}

internal fun expandPanelPages(
    sources: List<Any>,
    splits: Map<ReaderPage, InsertPage>,
    layouts: Map<ReaderPage, PanelLayout>,
    reverse: Boolean,
): List<Any> {
    val items = mutableListOf<Any>()
    fun appendPage(page: ReaderPage) {
        val layout = layouts[page]
        if (layout == null) {
            items.add(page)
        } else {
            repeat(layout.count) { items.add(layout.itemAt(page, it)) }
        }
    }

    for (source in sources) {
        if (source is ReaderPage) {
            appendPage(source)
            splits[source]?.let(::appendPage)
        } else {
            items.add(source)
        }
    }
    return if (reverse) items.asReversed() else items
}

internal fun panelRotation(wide: Boolean, enabled: Boolean, inverted: Boolean): ImageRotation = when {
    !enabled || !wide -> ImageRotation.ROTATION_0
    inverted -> ImageRotation.ROTATION_270
    else -> ImageRotation.ROTATION_90
}
