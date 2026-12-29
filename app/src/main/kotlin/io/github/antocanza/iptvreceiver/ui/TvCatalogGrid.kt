package io.github.antocanza.iptvreceiver.ui

import android.view.KeyEvent.KEYCODE_CHANNEL_DOWN
import android.view.KeyEvent.KEYCODE_CHANNEL_UP
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.antocanza.iptvreceiver.R
import kotlinx.coroutines.flow.first

// Up from the top row leaves the grid for the toolbar. Down never wraps to a different column
// unless the last row is shorter, in which case the nearest available card wins.
internal enum class TvCatalogMove { UP, DOWN, PREVIOUS, NEXT }

internal fun tvCatalogPage(index: Int, columns: Int, count: Int, visible: Int, forward: Boolean): Int {
    val page = maxOf(1, visible / columns) * columns
    val column = index % columns
    val lastRow = (count - 1) / columns * columns
    val row = (index - column + if (forward) page else -page).coerceIn(0, lastRow)
    return minOf(row + column, count - 1)
}

private data class FocusTarget(val key: String?, val index: Int)

internal fun tvCatalogStep(index: Int, columns: Int, count: Int, move: TvCatalogMove): Int? {
    val column = index % columns
    return when (move) {
        TvCatalogMove.UP -> (index - columns).takeIf { it >= 0 }
        TvCatalogMove.DOWN -> if (index - column + columns >= count) index else minOf(index + columns, count - 1)
        TvCatalogMove.PREVIOUS -> if (column == 0) index else index - 1
        TvCatalogMove.NEXT -> if (column == columns - 1 || index == count - 1) index else index + 1
    }
}

internal fun tvCatalogRestore(key: String?, index: Int, count: Int, keyAt: (Int) -> String): Int? {
    if (count == 0) return null
    if (key == null) return 0
    if (index in 0 until count && keyAt(index) == key) return index
    return (0 until count).firstOrNull { keyAt(it) == key } ?: index.coerceIn(0, count - 1)
}

/**
 * Keep tools outside the grid so that rows have a fixed number of cells. Compose's geometric
 * focus search can otherwise land in column one when the target row hasn't been composed yet.
 * Only the last item's key and index belong to the navigation entry. Search text stays in memory.
 */
@Composable
internal fun TvCatalogGrid(
    grid: LazyGridState,
    columns: Int,
    count: Int,
    allowSideExit: Boolean = false,
    parent: (() -> Unit)? = null,
    hasTitles: Boolean,
    keyAt: (Int) -> String,
    tools: @Composable ColumnScope.(enterResults: Modifier) -> Unit,
    card: @Composable (index: Int, modifier: Modifier, visible: Boolean) -> Unit,
) {
    var lastKey by rememberSaveable(grid) { mutableStateOf<String?>(null) }
    var lastIndex by rememberSaveable(grid) { mutableIntStateOf(0) }
    // Restore on entry and when a live preview changes the column count, never on a search edit.
    // Retain the identity while waiting for results. A different catalog may finish loading
    // during the return transition and insert items ahead of the selected card.
    var pending by remember(columns) {
        mutableStateOf(if (lastKey != null || count > 0) FocusTarget(lastKey, lastIndex) else null)
    }
    val visibleKeys by remember(grid) { derivedStateOf {
        grid.layoutInfo.visibleItemsInfo.filter {
            it.offset.y < grid.layoutInfo.viewportEndOffset && it.offset.y + it.size.height > grid.layoutInfo.viewportStartOffset
        }.mapTo(mutableSetOf()) { it.key }
    } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val inputMode = LocalInputModeManager.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val request = pending
    val target = request?.let { tvCatalogRestore(it.key, it.index, count, keyAt) }
    LaunchedEffect(grid, target, count) {
        if (target == null) return@LaunchedEffect
        snapshotFlow { grid.layoutInfo.totalItemsCount }.first { it == count }
        if (keyAt(target) !in visibleKeys) grid.scrollToItem(target)
    }
    val enterResults = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && count > 0) {
            pending = FocusTarget(lastKey, lastIndex)
            true
        } else false
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 24.dp)) {
        tools(enterResults)
        if (hasTitles && LocalPersonalLibrary.current != null) {
            Text(stringResource(R.string.library_hold), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyVerticalGrid(columns = GridCells.Fixed(columns), state = grid,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(count, key = keyAt) { index ->
                val key = keyAt(index)
                val visible = key in visibleKeys
                val requester = remember { FocusRequester() }
                if (visible && target == index) LaunchedEffect(key, index, request) {
                    lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
                    if (pending == request) {
                        if (inputMode.inputMode == InputMode.Touch) inputMode.requestInputMode(InputMode.Keyboard)
                        requester.requestFocus()
                        pending = null
                    }
                }
                val modifier = Modifier.focusRequester(requester).onFocusChanged {
                    if (it.isFocused) {
                        lastKey = key
                        lastIndex = index
                    }
                }.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val origin = pending?.index?.takeIf { it in 0 until count } ?: index
                    val code = event.nativeKeyEvent.keyCode
                    if (code == KEYCODE_CHANNEL_DOWN || code == KEYCODE_CHANNEL_UP) {
                        val next = tvCatalogPage(origin, columns, count, visibleKeys.size, code == KEYCODE_CHANNEL_DOWN)
                        if (next != origin) pending = FocusTarget(keyAt(next), next)
                        return@onPreviewKeyEvent true
                    }
                    val move = when (event.key) {
                        Key.DirectionDown -> TvCatalogMove.DOWN
                        Key.DirectionUp -> TvCatalogMove.UP
                        Key.DirectionLeft -> if (rtl) TvCatalogMove.NEXT else TvCatalogMove.PREVIOUS
                        Key.DirectionRight -> if (rtl) TvCatalogMove.PREVIOUS else TvCatalogMove.NEXT
                        else -> return@onPreviewKeyEvent false
                    }
                    val next = tvCatalogStep(origin, columns, count, move) ?: return@onPreviewKeyEvent false
                    if (next == origin && allowSideExit && move == TvCatalogMove.NEXT) return@onPreviewKeyEvent false
                    if (next == origin && move == TvCatalogMove.PREVIOUS && event.nativeKeyEvent.repeatCount == 0) parent?.invoke()
                    if (next != origin) pending = FocusTarget(keyAt(next), next)
                    true
                }.tvFocus()
                card(index, modifier, visible)
            }
        }
    }
}
