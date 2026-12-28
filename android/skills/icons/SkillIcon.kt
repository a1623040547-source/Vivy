package app.vivy.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

// Keep the String artwork API used by native modules. The sampling tag never enters source or tool output.
private const val PIXEL = "nearest:"
private val filename = Regex("[a-zA-Z0-9_-]{1,48}[.](svg|png)")

internal fun skillArtwork(root: String, read: (String) -> String?): String? {
    val manifest = read(root+"skill.json")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    val name = manifest.optString("icon").takeIf(filename::matches) ?: return null
    val body = read(root+name)?.takeIf { it.isNotEmpty() } ?: return null
    if (name.endsWith(".svg")) return body.takeUnless { it.startsWith("base64:") || it.startsWith(PIXEL) }
    if (!body.startsWith("base64:")) return null
    return if (manifest.optString("iconSampling") == "nearest") PIXEL+body else body
}

private object SkillBitmaps : LruCache<String, Bitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount + 2 * key.length
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val decoder = Dispatchers.Default.limitedParallelism(2)
    suspend fun load(source: String): Bitmap? = withContext(decoder) {
        get(source) ?: try {
            val bytes = SkillPng.bytes(source)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })?.also { put(source, it) }
        } catch (_: java.io.IOException) { null }
    }
}

@Composable
internal fun SkillIcon(svg: String?, fallback: String, modifier: Modifier) {
    val nearest = svg?.startsWith(PIXEL) == true
    val png = remember(svg) { svg?.removePrefix(PIXEL)?.takeIf { it.startsWith("base64:") } }
    val icon = remember(svg) { if (png == null) SkillSvg.decode(svg) else null }
    var failed by remember(png) { mutableStateOf(false) }
    val pixels = if (png != null) key(png) {
        val cached = remember { SkillBitmaps.get(png) }
        val loaded by produceState(cached) { if (cached == null) { value = SkillBitmaps.load(png); failed = value == null } }
        loaded
    } else null
    val paint = remember(nearest) { Paint().apply { isFilterBitmap = !nearest } }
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
                if (pixels != null) {
                    val scale = side / maxOf(pixels.width, pixels.height)
                    val w = pixels.width * scale
                    val h = pixels.height * scale
                    val x = (side-w)/2
                    val y = (side-h)/2
                    canvas.drawBitmap(pixels, null, RectF(x, y, x+w, y+h), paint)
                } else if ((png == null || failed) && (icon == null || !icon.draw(canvas, side))) {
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
