package app.vivy.android

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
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

/*
ISC License

Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part of Feather (MIT). All other copyright (c) for Lucide are held by Lucide Contributors 2022.

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.

*/
