package app.stickersearch.ui.kds

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stickersearch.ui.kds.theme.Kds
import app.stickersearch.ui.kds.theme.KdsMotion
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A draggable handle on the right edge of a long grid. Dragging jumps through the list; while held,
 * a bubble shows [label] for the item under the handle (e.g. the month). Shown only for long lists.
 */
@Composable
fun KdsFastScroller(
    state: LazyGridState,
    itemCount: Int,
    modifier: Modifier = Modifier,
    topInset: androidx.compose.ui.unit.Dp = 0.dp,
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
    label: (Int) -> String? = { null },
) {
    if (itemCount < 60) return
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val scrolled by remember(state, itemCount) {
        derivedStateOf { (state.firstVisibleItemIndex.toFloat() / (itemCount - 1).coerceAtLeast(1)).coerceIn(0f, 1f) }
    }
    val fraction = if (dragging) dragFraction else scrolled
    // A slim handle at the edge, shown while the grid moves (and briefly after), like Android's own.
    var recentlyMoved by remember { mutableStateOf(false) }
    LaunchedEffect(state.isScrollInProgress, dragging) {
        if (state.isScrollInProgress || dragging) recentlyMoved = true
        else { kotlinx.coroutines.delay(1200); recentlyMoved = false }
    }
    val shown by androidx.compose.animation.core.animateFloatAsState(if (recentlyMoved) 1f else 0f, tween(KdsMotion.STANDARD), label = "shown")
    val handleW by animateDpAsState(if (dragging) 8.dp else 5.dp, tween(KdsMotion.QUICK), label = "handleW")
    val handleH = 44.dp
    BoxWithConstraints(modifier.fillMaxHeight().width(160.dp).padding(top = topInset, bottom = bottomInset)) {
        val density = LocalDensity.current
        val trackPx = with(density) { (maxHeight - handleH).toPx() }.coerceAtLeast(1f)
        fun jump(f: Float) {
            dragFraction = f.coerceIn(0f, 1f)
            val target = (dragFraction * (itemCount - 1)).roundToInt()
            scope.launch { state.scrollToItem(target) }
        }
        val y = (fraction * trackPx).roundToInt()
        // 28dp touch strip along the edge (only while the handle shows, so it never steals taps on stickers).
        Box(
            Modifier.align(Alignment.TopEnd).fillMaxHeight().width(28.dp)
                .then(if (shown > 0.5f) Modifier.pointerInput(itemCount, trackPx) {
                    detectVerticalDragGestures(
                        onDragStart = { o -> dragging = true; jump((o.y - handleH.toPx() / 2) / trackPx) },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onVerticalDrag = { change, _ -> change.consume(); jump((change.position.y - handleH.toPx() / 2) / trackPx) },
                    )
                } else Modifier)
                .semantics { contentDescription = "Fast scroll" },
        ) {
            Box(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(0, y) }.padding(end = 4.dp)
                    .graphicsLayer { alpha = shown }
                    .width(handleW).height(handleH)
                    .background(if (dragging) Kds.colors.brand else Kds.colors.mutedForeground.copy(alpha = 0.7f), CircleShape),
            )
        }
        AnimatedVisibility(
            visible = dragging,
            enter = fadeIn(tween(KdsMotion.QUICK)), exit = fadeOut(tween(KdsMotion.STANDARD)),
            // Beside the handle, vertically centred on it, clear of the thumb.
            modifier = Modifier.align(Alignment.TopEnd).offset {
                IntOffset(-with(density) { 44.dp.roundToPx() }, y + with(density) { (handleH / 2 - 16.dp).roundToPx() })
            },
        ) {
            val text = label((dragFraction * (itemCount - 1)).roundToInt()) ?: "${(dragFraction * 100).roundToInt()}%"
            Text(
                text, style = Kds.type.bodyStrong.copy(fontFeatureSettings = "tnum"), color = Kds.colors.background,
                modifier = Modifier.background(Kds.colors.foreground.copy(alpha = 0.92f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
