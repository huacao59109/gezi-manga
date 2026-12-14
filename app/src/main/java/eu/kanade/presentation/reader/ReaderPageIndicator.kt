package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

internal enum class PanelEnhancementMark { Unnecessary, Processing, Complete }

@Composable
internal fun ReaderPageIndicator(
    currentPage: Int,
    totalPages: Int,
    modifier: Modifier = Modifier,
    showPageNumber: Boolean = true,
    mark: PanelEnhancementMark? = null,
) {
    val hasNumber = showPageNumber && currentPage > 0 && totalPages > 0
    if (!hasNumber && mark == null) return

    val style = TextStyle(
        color = Color(235, 235, 235),
        fontSize = MaterialTheme.typography.bodySmall.fontSize,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
    )
    val outline = Color(45, 45, 45)
    val outlineWidth = 4f
    val strokeStyle = style.copy(color = outline, drawStyle = Stroke(width = outlineWidth))
    val em = with(LocalDensity.current) { style.fontSize.toDp() }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (hasNumber) 4.dp else 0.dp),
        ) {
            if (hasNumber) {
                val text = "$currentPage / $totalPages"
                Box(contentAlignment = Alignment.Center) {
                    Text(text = text, style = strokeStyle)
                    Text(text = text, style = style)
                }
            } else {
                // Keep the same text metrics and baseline even when the mark appears alone.
                Text(text = "", style = style)
            }
            if (mark != null) {
                val description = stringResource(when (mark) {
                    PanelEnhancementMark.Unnecessary -> MR.strings.panel_mark_unnecessary
                    PanelEnhancementMark.Processing -> MR.strings.panel_mark_processing
                    PanelEnhancementMark.Complete -> MR.strings.panel_mark_complete
                })
                Spacer(
                    Modifier.size(em).semantics { contentDescription = description }.drawWithCache {
                        val w = size.minDimension
                        val path = Path().apply {
                            when (mark) {
                                PanelEnhancementMark.Unnecessary -> {
                                    moveTo(w * 0.5f, w * 0.13f)
                                    lineTo(w * 0.91f, w * 0.84f)
                                    lineTo(w * 0.09f, w * 0.84f)
                                    close()
                                }
                                PanelEnhancementMark.Processing -> addRect(Rect(w * 0.17f, w * 0.17f, w * 0.83f, w * 0.83f))
                                PanelEnhancementMark.Complete -> addOval(Rect(w * 0.13f, w * 0.13f, w * 0.87f, w * 0.87f))
                            }
                        }
                        val line = w * 0.12f
                        val edge = Stroke(width = line + outlineWidth, join = StrokeJoin.Round)
                        val ink = Stroke(width = line, join = StrokeJoin.Round)
                        onDrawBehind {
                            drawPath(path, outline, style = edge)
                            drawPath(path, style.color, style = ink)
                        }
                    },
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun ReaderPageIndicatorPreview() {
    TachiyomiPreviewTheme {
        Surface {
            ReaderPageIndicator(currentPage = 10, totalPages = 69, mark = PanelEnhancementMark.Complete)
        }
    }
}
