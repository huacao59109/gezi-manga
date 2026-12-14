package tachiyomi.core.common.util.system

import android.graphics.Rect

/** rect is the decoder viewport. An empty visibleParts list displays the entire rectangle. */
data class Panel(val rect: Rect, val visibleParts: List<Rect> = emptyList())

enum class ReadingDirection {
    RTL,
    LTR,
    VERTICAL,
}
