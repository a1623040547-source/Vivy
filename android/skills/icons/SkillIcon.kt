package app.vivy.android

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

@Composable
internal fun SkillIcon(svg: String?, fallback: String, modifier: Modifier) {
    val icon = remember(svg) { SkillSvg.decode(svg) }
    val initial = remember(fallback) {
        val name = fallback.trim().ifEmpty { "?" }
        String(Character.toChars(name.codePointAt(0))).uppercase()
    }
    val lettering = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff202124.toInt()
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
    }
    Canvas(modifier) {
        val side = size.minDimension
        if (side <= 0f) return@Canvas
        drawIntoCanvas { target ->
            val canvas = target.nativeCanvas
            val saved = canvas.save()
            try {
                canvas.translate((size.width - side) / 2, (size.height - side) / 2)
                canvas.clipRect(0f, 0f, side, side)
                if (icon == null || !icon.draw(canvas, side)) {
                    lettering.textSize = side * .68f
                    val y = (side - lettering.ascent() - lettering.descent()) / 2
                    canvas.drawText(initial, side / 2, y, lettering)
                }
            } finally {
                canvas.restoreToCount(saved)
            }
        }
    }
}

@Composable internal fun SkillIllustration(svg: String?) {
    val art = remember(svg) { SkillSvg.decode(svg, square = false) } ?: return
    Canvas(Modifier.fillMaxWidth().aspectRatio(art.ratio)) {
        drawIntoCanvas { art.draw(it.nativeCanvas, size.width) }
    }
}
