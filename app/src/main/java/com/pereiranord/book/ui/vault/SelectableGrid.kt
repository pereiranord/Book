package com.pereiranord.book.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.snapshotFlow
import com.pereiranord.book.core.session.Resume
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
    /** Cabeçalho do dia; [keys] são os itens daquele dia (para marcar o dia inteiro). */
    data class Header(val key: String, val label: String, val keys: List<String>) : GridEntry<Nothing>
    data class Item<T>(val value: T, val key: String) : GridEntry<T>
}

/**
 * Grade com seleção no estilo Google Fotos:
 * - segure um item e, sem soltar, arraste: marca tudo entre o primeiro e o item sob o dedo;
 *   voltando o dedo, os que saíram do intervalo voltam ao que eram antes;
 * - segurar um item JÁ marcado e arrastar desmarca o intervalo;
 * - perto da borda de cima/baixo a grade rola sozinha enquanto você arrasta;
 * - no modo seleção, o círculo ao lado da data marca/desmarca o dia inteiro;
 * - toque marca/desmarca um por um; pinça muda o número de colunas (2 a 5); modo lista.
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
    selectable: Boolean = true,
    /** Identifica esta grade para voltar à mesma rolagem depois de um bloqueio (ver [Resume]). */
    resumeKey: String? = null,
    cell: @Composable (T, Boolean, Boolean) -> Unit,
    row: @Composable (T, Boolean, Boolean) -> Unit,
) {
    val restored = remember(resumeKey) { resumeKey?.let { Resume.takeScroll(it) } }
    val gridState = rememberLazyGridState(restored?.first ?: 0, restored?.second ?: 0)
    if (resumeKey != null) {
        LaunchedEffect(gridState, resumeKey) {
            snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                .collect { Resume.trackScroll(resumeKey, it.first, it.second) }
        }
    }
    val haptic = LocalHapticFeedback.current
    val entries = remember(items, groupByDate) {
        val out = ArrayList<GridEntry<T>>(items.size + 16)
        var lastDay: String? = null
        var dayKeys: MutableList<String>? = null
        for (it in items) {
            val k = key(it)
            if (groupByDate) {
                val d = date(it)
                if (d != null) {
                    val dk = Fmt.dayKey(d)
                    if (dk != lastDay) {
                        dayKeys = ArrayList()
                        out += GridEntry.Header("h-$dk", Fmt.dayHeader(d), dayKeys)
                        lastDay = dk
                    }
                    dayKeys?.add(k)
                }
            }
            out += GridEntry.Item(it, k)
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
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }

    LaunchedEffect(autoScroll.floatValue) {
        if (autoScroll.floatValue != 0f) {
            while (isActive) {
                gridState.scrollBy(autoScroll.floatValue / 3f)
                delay(10)
            }
        }
    }

    val selectionMode = selectable && selected.isNotEmpty()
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
                .then(
                    if (!selectable) Modifier else Modifier.dragSelect(
                        gridState, haptic, threshold, autoScroll,
                        selected = { currentSelected },
                        onSelected = { currentOnSelected(it) },
                        order = { currentOrder },
                        indexOf = { currentIndex },
                    ),
                ),
        ) {
            for (e in entries) {
                when (e) {
                    is GridEntry.Header -> item(key = e.key, span = { GridItemSpan(maxLineSpan) }, contentType = "h") {
                        val all = selectionMode && e.keys.isNotEmpty() && selected.containsAll(e.keys)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .then(
                                    if (selectionMode) Modifier.clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectedChange(if (all) selected - e.keys.toSet() else selected + e.keys)
                                    } else Modifier,
                                )
                                .padding(start = 12.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selectionMode) {
                                Icon(
                                    if (all) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                                    if (all) "Desmarcar o dia" else "Marcar o dia inteiro",
                                    tint = if (all) BookColors.Blue else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(e.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    is GridEntry.Item -> item(key = e.key, contentType = if (listView) "r" else "c") {
                        val isSel = selectable && e.key in selected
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

/** Como o arraste vai mudar a seleção. */
internal object DragSelection {
    /**
     * Seleção depois de arrastar de [start] até [current], partindo do que estava marcado
     * ANTES do toque longo ([base]). Marcando: base + intervalo. Desmarcando: base - intervalo.
     */
    fun apply(base: Set<String>, order: List<String>, indexOf: Map<String, Int>, start: String, current: String, deselect: Boolean): Set<String> {
        val i = indexOf[start] ?: return base
        val j = indexOf[current] ?: return base
        val range = order.subList(minOf(i, j), maxOf(i, j) + 1)
        return if (deselect) base - range.toSet() else base + range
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

    // Depois do toque longo, os movimentos são capturados na passagem "Initial" (antes da rolagem
    // da grade), para que arrastar selecione em vez de rolar.
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        val start = keyAt(longPress.position) ?: return@awaitEachGesture
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val base = selected()
        // Começou num item já marcado (com a seleção aberta): o arraste desmarca.
        val deselect = start in base
        if (!deselect) onSelected(base + start)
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
                        onSelected(DragSelection.apply(base, order(), indexOf(), start, k, deselect))
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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

/**
 * Moldura da miniatura no estilo Google Fotos: o item marcado encolhe um pouco, fica com cantos
 * arredondados e mostra o círculo azul marcado (canto de cima à direita; o coração do favorito fica à
 * esquerda); no modo seleção os outros mostram um círculo vazio.
 */
@Composable
fun SelectableCell(selected: Boolean, selectionMode: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val inset by animateDpAsState(if (selected) 10.dp else 0.dp, label = "inset")
    val corner by animateDpAsState(if (selected) 10.dp else 0.dp, label = "corner")
    Box(modifier.fillMaxSize().background(if (selected) BookColors.BlueDeep.copy(alpha = 0.35f) else Color.Transparent)) {
        Box(Modifier.fillMaxSize().padding(inset).clip(RoundedCornerShape(corner)), content = content)
        SelectionBadge(selected, selectionMode, Modifier.align(Alignment.TopEnd))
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
