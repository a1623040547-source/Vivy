package app.vivy.android

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// A bounded penumbra avoids the Android spot shadow's screen-position-dependent offset.
// Only paint narrow contours around the edge, never blur the text or allocate a bitmap.
internal fun Modifier.softEdge(radius: Dp, floating: Boolean = false) = drawWithCache {
    val depth = (if (floating) 7.dp else 5.dp).toPx()
    val steps = depth.toInt().coerceAtLeast(1)
    val step = depth / steps
    val stroke = Stroke(step)
    val corner = minOf(radius.toPx(), size.minDimension / 2)
    val tint = Color(0xff10141a)
    val strength = if (floating) .105f else .055f
    onDrawBehind {
        for (i in 0 until steps) {
            val spread = (i + .5f) * step
            val weight = 1f - spread / depth
            drawRoundRect(tint, Offset(-spread, -spread * .77f),
                Size(size.width + spread * 2, size.height + spread * 2),
                CornerRadius(corner + spread), alpha = strength * weight * weight, style = stroke)
        }
    }
}

@Composable
internal fun AnchoredMenu(
    expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    paper: Color = MaterialTheme.colorScheme.surface, focusable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    // Keep the entire falloff inside the popup window and outside its scrolling clip.
    val radius = 20.dp
    val shape = RoundedCornerShape(radius)
    DropdownMenu(
        expanded = expanded, onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.PopupProperties(focusable = focusable, dismissOnClickOutside = focusable),
        modifier = Modifier.padding(9.dp).then(modifier).softEdge(radius, floating = true)
            .background(paper, shape).border(1.dp, Color(0x1710141a), shape).clip(shape),
        shape = RectangleShape, containerColor = Color.Transparent,
        tonalElevation = 0.dp, shadowElevation = 0.dp, content = content
    )
}

@Composable
internal fun Modifier.disclosureRotation(expanded: Boolean): Modifier {
    val angle = animateFloatAsState(if (expanded) 180f else 0f,
        tween(if (expanded) 190 else 155), label = "Disclosure direction")
    return graphicsLayer { rotationZ = angle.value }
}

@Composable
internal fun CollapseBody(expanded: Boolean, content: @Composable () -> Unit) {
    // Keep the first line next to its trigger. Shrink the bottom edge on reversal,
    // and smoothly remeasure data that arrives after the section is already open.
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(tween(190), expandFrom = Alignment.Top) + fadeIn(tween(145)),
        exit = shrinkVertically(tween(155), shrinkTowards = Alignment.Top) + fadeOut(tween(120))
    ) {
        Box(Modifier.fillMaxWidth().animateContentSize(tween(160), alignment = Alignment.TopStart)) {
            content()
        }
    }
}
