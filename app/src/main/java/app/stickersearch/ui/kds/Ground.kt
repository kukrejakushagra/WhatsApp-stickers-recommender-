package app.stickersearch.ui.kds

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stickersearch.ui.kds.theme.Kds
import app.stickersearch.ui.kds.theme.KdsColors

/**
 * The page ground: plain `background` (Design System 2, calm depth). No glow, no colour field.
 */
@Composable
fun KdsGround(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.background(Kds.colors.background), content = content)
}

/** Surface roles. The names are from the glass era; in calm depth they are solid. */
enum class Glass { PANEL, FLOATING, CONTROL, LENS }

private fun KdsColors.fill(m: Glass) = when (m) {
    Glass.PANEL, Glass.FLOATING -> card
    Glass.CONTROL, Glass.LENS -> background
}

/**
 * Calm depth: a solid fill on a 1px `border` hairline. Resting surfaces (panels, controls) get no
 * shadow; only floating ones (sheets, dialogs, menus, the selection bar) get the one soft
 * shadow-float. [elevation] is kept for callers and ignored on resting surfaces.
 */
@Composable
fun Modifier.glass(material: Glass, shape: Shape, @Suppress("UNUSED_PARAMETER") elevation: Dp = 0.dp): Modifier {
    val c = Kds.colors
    val base = if (material == Glass.FLOATING) this.floatShadow(shape) else this
    return base.background(c.fill(material), shape).border(1.dp, c.border, shape)
}

/** shadow-float: the single shadow for things that sit above the page. */
@Composable
fun Modifier.floatShadow(shape: Shape): Modifier {
    val color = if (Kds.isDark) Color(0x99000000) else Color(0x24000000)
    return this.shadow(8.dp, shape, clip = false, ambientColor = color, spotColor = color)
}

/** A flat, solid fill (primary / brand / destructive); no rim. */
@Composable
fun Modifier.tint(color: Color, shape: Shape): Modifier = this.background(color, shape)
