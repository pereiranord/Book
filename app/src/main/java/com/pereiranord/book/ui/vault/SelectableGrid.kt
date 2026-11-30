package com.pereiranord.book.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private sealed interface GridEntry<out T> {
    data class Header(val key: String, val label: String) : GridEntry<Nothing>
    data class Item<T>(val value: T, val key: String) : GridEntry<T>
}

/**
 * Grade com:
 * - pinça para mudar o número de colunas (2 a 5);
 * - cabeçalhos por dia;
 * - seleção múltipla: segure e arraste o dedo para selecionar vários; toque para marcar/desmarcar;
 * - modo lista.
 */
@Composable
fun <T> SelectableGrid(
    items: List<T>,
    key: (T) -> String,
    date: (T) -> Long?,
    columns: Int,
    onColumnsChange: (Int) -> Unit,
    selected: Set<String>,
    onSelectedChange: (Set<String>) -> Unit,
    onOpen: (T) -> Unit,
    groupByDate: Boolean,
    listView: Boolean,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 120.dp),
    cell: @Composable (T, Boolean, Boolean) -> Unit,
    row: @Composable (T, Boolean, Boolean) -> Unit,
) {
    val gridState = rememberLazyGridState()
    val haptic = LocalHapticFeedback.current
    val entries = remember(items, groupByDate) {
        val out = ArrayList<GridEntry<T>>(items.size + 16)
        var lastDay: String? = null
        for (it in items) {
            if (groupByDate) {
                val d = date(it)
                if (d != null) {
                    val dk = Fmt.dayKey(d)
                    if (dk != lastDay) { out += GridEntry.Header("h-$dk", Fmt.dayHeader(d)); lastDay = dk }
                }
            }
            out += GridEntry.Item(it, key(it))
        }
        out
    }
    val order = remember(items) { items.map(key) }
    val indexOf = remember(order) { order.withIndex().associate { it.value to it.index } }
    val autoScroll = remember { mutableFloatStateOf(0f) }
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelected by rememberUpdatedState(onSelectedChange)
    val currentColumns by rememberUpdatedState(columns)
    val currentOrder by rememberUpdatedState(order)
    val currentIndex by rememberUpdatedState(indexOf)
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }

    LaunchedEffect(autoScroll.floatValue) {
        if (autoScroll.floatValue != 0f) {
            while (isActive) {
                gridState.scrollBy(autoScroll.floatValue / 3f)
                delay(10)
            }
        }
    }

    val selectionMode = selected.isNotEmpty()
    Box(
        modifier
            .fillMaxSize()
            .pointerInput(listView) {
                if (listView) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var acc = 1f
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.count { it.pressed } >= 2) {
                            acc *= ev.calculateZoom()
                            if (acc > 1.3f) { onColumnsChange((currentColumns - 1).coerceAtLeast(2)); acc = 1f }
                            else if (acc < 0.77f) { onColumnsChange((currentColumns + 1).coerceAtMost(5)); acc = 1f }
                            ev.changes.forEach { it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (listView) 1 else columns),
            state = gridState,
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .dragSelect(
                    gridState, haptic, threshold, autoScroll,
                    selected = { currentSelected },
                    onSelected = { currentOnSelected(it) },
                    order = { currentOrder },
                    indexOf = { currentIndex },
                ),
        ) {
            for (e in entries) {
                when (e) {
                    is GridEntry.Header -> item(key = e.key, span = { GridItemSpan(maxLineSpan) }, contentType = "h") {
                        Text(
                            e.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp),
                        )
                    }
                    is GridEntry.Item -> item(key = e.key, contentType = if (listView) "r" else "c") {
                        val isSel = e.key in selected
                        val click = Modifier.clickable {
                            if (selectionMode) onSelectedChange(if (isSel) selected - e.key else selected + e.key)
                            else onOpen(e.value)
                        }
                        if (listView) {
                            Box(click.fillMaxWidth()) { row(e.value, isSel, selectionMode) }
                        } else {
                            Box(Modifier.padding(1.5.dp).aspectRatio(1f).then(click)) { cell(e.value, isSel, selectionMode) }
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.dragSelect(
    state: LazyGridState,
    haptic: HapticFeedback,
    threshold: Float,
    autoScroll: MutableFloatState,
    selected: () -> Set<String>,
    onSelected: (Set<String>) -> Unit,
    order: () -> List<String>,
    indexOf: () -> Map<String, Int>,
): Modifier = pointerInput(Unit) {
    fun keyAt(hit: Offset): String? = state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
        IntRect(info.offset, info.size).contains(hit.round())
    }?.key?.let { it as? String }?.takeIf { !it.startsWith("h-") }

    fun range(a: String, b: String): Set<String> {
        val idx = indexOf()
        val i = idx[a] ?: return emptySet()
        val j = idx[b] ?: return emptySet()
        return order().subList(minOf(i, j), maxOf(i, j) + 1).toSet()
    }

    // Depois do toque longo, os movimentos são capturados na passagem "Initial" (antes da rolagem
    // da grade), para que arrastar selecione em vez de rolar.
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        val start = keyAt(longPress.position) ?: return@awaitEachGesture
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (start !in selected()) onSelected(selected() + start)
        longPress.consume()
        var current = start
        try {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) { ch.consume(); break }
                val h = state.layoutInfo.viewportSize.height
                val fromBottom = h - ch.position.y
                val fromTop = ch.position.y
                autoScroll.floatValue = when {
                    fromBottom < threshold -> threshold - fromBottom
                    fromTop < threshold -> -(threshold - fromTop)
                    else -> 0f
                }
                keyAt(ch.position)?.let { k ->
                    if (k != current) {
                        onSelected(selected() - range(start, current) + range(start, k))
                        current = k
                    }
                }
                ch.consume()
            }
        } finally {
            autoScroll.floatValue = 0f
        }
    }
}

/** Marcador de seleção no canto da miniatura. */
@Composable
fun SelectionBadge(selected: Boolean, visible: Boolean, modifier: Modifier = Modifier) {
    if (!visible) return
    Box(modifier.padding(6.dp)) {
        if (selected) {
            Icon(Icons.Filled.CheckCircle, "Selecionado", tint = BookColors.Blue, modifier = Modifier.size(24.dp).background(Color.White, CircleShape))
        } else {
            Icon(Icons.Outlined.Circle, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(24.dp))
        }
    }
}

fun Modifier.selectedFrame(selected: Boolean) =
    if (selected) this.border(3.dp, BookColors.Blue) else this

