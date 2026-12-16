package app.stickersearch.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Where each sticker tile is on screen, so a finger's position can be turned into a sticker. */
class TileBounds {
    internal val map = HashMap<Any, Pair<Long, Rect>>()
    fun at(rootPos: Offset): Long? = map.values.firstOrNull { it.second.contains(rootPos) }?.first
}

/** Registers a tile's place on screen (and forgets it when the tile leaves the grid). */
@Composable
fun Modifier.trackTile(bounds: TileBounds?, key: Any, id: Long): Modifier {
    if (bounds == null) return this
    DisposableEffect(bounds, key) { onDispose { bounds.map.remove(key) } }
    return onGloballyPositioned { bounds.map[key] = id to it.boundsInRoot() }
}

/**
 * Long-press a sticker and, without lifting, slide over others to select them all (the range from
 * the first to the one under the finger, in grid order). Near the top or bottom edge the grid
 * scrolls. A long press that doesn't move does [onLongPress] (send it), as before.
 */
@Composable
fun Modifier.dragSelect(
    grid: LazyGridState,
    bounds: TileBounds,
    order: List<Long>,
    selected: Set<Long>,
    onLongPress: (Long) -> Unit,
    onSelect: (List<Long>) -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val edge = with(LocalDensity.current) { 72.dp.toPx() }
    val maxStep = with(LocalDensity.current) { 18.dp.toPx() }
    val currentOrder by rememberUpdatedState(order)
    val currentSelected by rememberUpdatedState(selected)
    val longPress by rememberUpdatedState(onLongPress)
    val select by rememberUpdatedState(onSelect)
    val holder = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onGloballyPositioned { holder[0] = it }.pointerInput(grid, bounds) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // Wait out the long-press time; lifting or moving first makes it an ordinary tap or scroll.
            val stillDown = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                    if (!c.pressed || c.isConsumed || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull false
                }
            }
            if (stillDown != null) return@awaitEachGesture
            val coords = holder[0] ?: return@awaitEachGesture
            fun idAt(p: Offset) = bounds.at(coords.localToRoot(p))
            val anchor = idAt(down.position) ?: return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            val base = currentSelected
            var last = anchor
            var moved = false
            var pos = down.position
            fun update() {
                val id = idAt(pos) ?: return
                if (id == last && moved) return
                if (id != anchor) moved = true
                if (!moved) return
                last = id
                val o = currentOrder
                val a = o.indexOf(anchor)
                val b = o.indexOf(id)
                if (a < 0 || b < 0) return
                // From the first sticker outwards, so the limit keeps the ones nearest where you started.
                val range = if (a <= b) o.subList(a, b + 1) else o.subList(b, a + 1).reversed()
                select((base.toList() + range).distinct())
            }
            var scroller: Job? = null
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                // Ours from here: no tap on the tile underneath, no scrolling the grid by hand.
                e.changes.forEach { it.consume() }
                if (!c.pressed) break
                pos = c.position
                update()
                if (moved && scroller == null) {
                    scroller = scope.launch {
                        while (isActive) {
                            val h = size.height.toFloat()
                            val step = when {
                                pos.y < edge -> -maxStep * (1f - pos.y.coerceAtLeast(0f) / edge)
                                pos.y > h - edge -> maxStep * (1f - (h - pos.y).coerceAtLeast(0f) / edge)
                                else -> 0f
                            }
                            if (step != 0f) { grid.scrollBy(step); update() }
                            delay(16)
                        }
                    }
                }
            }
            scroller?.cancel()
            if (!moved) longPress(anchor)
        }
    }
}
