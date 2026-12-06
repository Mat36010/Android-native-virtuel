package com.vortex.droid.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp

private val ScrollbarWidth = 5.dp
private val ScrollbarEndPadding = 3.dp
private val MinThumbHeight = 48f

/** Barre de défilement verticale pour une `Column` avec `verticalScroll`.
 *  Dessinée en surimpression à droite : `Modifier.matchParentSize()` dans
 *  un `Box` englobant. Invisible quand il n'y a rien à faire défiler. */
@Composable
fun VerticalScrollbar(state: ScrollState, modifier: Modifier = Modifier) {
    if (state.maxValue <= 0) return
    val color = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val w = ScrollbarWidth.toPx()
        val pad = ScrollbarEndPadding.toPx()
        val thumbHeight = (size.height * size.height / (size.height + state.maxValue))
            .coerceIn(MinThumbHeight, size.height)
        val y = state.value.toFloat() / state.maxValue * (size.height - thumbHeight)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width - w - pad, y),
            size = Size(w, thumbHeight),
            cornerRadius = CornerRadius(w / 2f),
        )
    }
}

/** Barre de défilement verticale pour une `LazyColumn` (position et taille
 *  de pouce approximées à partir des éléments visibles). */
@Composable
fun LazyVerticalScrollbar(state: LazyListState, modifier: Modifier = Modifier) {
    val info = state.layoutInfo
    val total = info.totalItemsCount
    val visible = info.visibleItemsInfo.size
    if (total <= 0 || visible >= total) return
    val color = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val w = ScrollbarWidth.toPx()
        val pad = ScrollbarEndPadding.toPx()
        val thumbHeight = (size.height * visible / total.toFloat())
            .coerceIn(MinThumbHeight, size.height)
        val firstIndex = info.visibleItemsInfo.firstOrNull()?.index ?: 0
        val progress = firstIndex.toFloat() / (total - visible).coerceAtLeast(1)
        val y = progress * (size.height - thumbHeight)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width - w - pad, y),
            size = Size(w, thumbHeight),
            cornerRadius = CornerRadius(w / 2f),
        )
    }
}
