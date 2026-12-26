package app.vivy.android

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Xml
import androidx.core.graphics.PathParser
import androidx.core.graphics.toColorInt
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import kotlin.math.abs

/** Both project verification and drawing consume exactly this static SVG subset. */
internal object SkillSvg {
    private const val NS = "http://www.w3.org/2000/svg"
    private val presentation = setOf("fill", "stroke", "fill-opacity", "stroke-opacity", "stroke-width",
        "stroke-linecap", "stroke-linejoin", "fill-rule")
    private val attributes = mapOf(
        "svg" to setOf("viewBox", "width", "height", "version"),
        "g" to emptySet(),
        "path" to setOf("d"),
        "circle" to setOf("cx", "cy", "r"),
        "ellipse" to setOf("cx", "cy", "rx", "ry"),
        "rect" to setOf("x", "y", "width", "height", "rx", "ry"),
        "line" to setOf("x1", "y1", "x2", "y2"),
        "polyline" to setOf("points"),
        "polygon" to setOf("points")
    )
    private val hex = Regex("#(?:[a-fA-F0-9]{3}|[a-fA-F0-9]{6})")
    private val decimal = Regex("""[+-]?(?:[0-9]+\.?[0-9]*|\.[0-9]+)(?:[Ee][+-]?[0-9]+)?""")
    private val separator = Regex("""\s*,\s*|\s+""")

    @JvmStatic fun valid(svg: String?, icon: Boolean): Boolean = decode(svg, square = icon) != null

    internal fun decode(svg: String?, square:Boolean = true): Icon? {
        if (svg == null || svg.length !in 1..16384 || "<!" in svg || '&' in svg) return null
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(StringReader(svg))
            read(parser, square)
        } catch (_: Exception) {
            null
        }
    }

    private fun read(xml: XmlPullParser, square:Boolean): Icon {
        val parents = mutableListOf<Style>()
        val layers = mutableListOf<Pair<Path, Paint>>()
        var view: RectF? = null
        var shapes = 0
        while (true) {
            when (xml.nextToken()) {
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.TEXT, XmlPullParser.IGNORABLE_WHITESPACE -> require(xml.isWhitespace)
                XmlPullParser.END_TAG -> if (xml.depth == parents.size) parents.removeAt(parents.lastIndex)
                XmlPullParser.START_TAG -> {
                    val tag = xml.name
                    require(xml.depth == parents.size + 1 && xml.depth <= 8)
                    require(xml.namespace.isEmpty() || xml.namespace == NS)
                    for (i in xml.getNamespaceCount(xml.depth - 1) until xml.getNamespaceCount(xml.depth))
                        require(xml.getNamespaceUri(i) == NS)
                    require((tag == "svg") == (xml.depth == 1 && view == null))
                    val allowed = attributes.getValue(tag)
                    val values = mutableMapOf<String, String>()
                    for (i in 0 until xml.attributeCount) {
                        val key = xml.getAttributeName(i)
                        require(xml.getAttributeNamespace(i).isEmpty() && (key in allowed || key in presentation))
                        require(values.put(key, xml.getAttributeValue(i).trim()) == null)
                    }
                    if (tag == "svg") {
                        val box = numbers(values.getValue("viewBox"))
                        require(box.size == 4 && (!square || box[2] == box[3]) && box[2] in 1f..8192f && box[3] in 1f..8192f)
                        view = RectF(box[0], box[1], box[0] + box[2], box[1] + box[3])
                        for (key in listOf("width", "height"))
                            values[key]?.let { require(number(it.removeSuffix("px")) > 0f) }
                        require(values["version"] in setOf(null, "1.0", "1.1", "2.0"))
                    }
                    val viewport = requireNotNull(view)
                    val style = (parents.lastOrNull() ?: Style()).updated(values, viewport.width())
                    if (tag == "svg" || tag == "g") parents.add(style)
                    else {
                        require(++shapes <= 64)
                        val path = shape(tag, values)
                        style.append(path, viewport, layers)
                    }
                }
                else -> error("Unsupported SVG token")
            }
        }
        require(parents.isEmpty() && layers.isNotEmpty())
        return Icon(requireNotNull(view), layers)
    }

    internal class Icon(private val view: RectF, private val layers: List<Pair<Path, Paint>>) {
        val ratio get() = view.width() / view.height()
        fun draw(canvas: Canvas, side: Float): Boolean {
            val saved = canvas.save()
            return try {
                val scale = side / view.width()
                canvas.scale(scale, scale)
                canvas.translate(-view.left, -view.top)
                for ((path, paint) in layers) canvas.drawPath(path, paint)
                true
            } catch (_: RuntimeException) {
                false
            } finally {
                canvas.restoreToCount(saved)
            }
        }
    }

    private fun number(text: String): Float {
        require(text.length <= 32 && decimal.matches(text))
        return text.toFloat().also { require(abs(it) <= 65536f) }
    }

    private fun numbers(text: String) = text.split(separator).map(::number)

    private fun color(text: String): Int = when (text) {
        "none", "transparent" -> Color.TRANSPARENT
        "white" -> Color.WHITE
        "black", "currentColor" -> Color.BLACK
        else -> {
            require(hex.matches(text))
            (if (text.length == 4) "#" + text.drop(1).map { "$it$it" }.joinToString("") else text).toColorInt()
        }
    }

    private data class Style(
        val fill: Int = Color.BLACK,
        val stroke: Int = Color.TRANSPARENT,
        val fillOpacity: Float = 1f,
        val strokeOpacity: Float = 1f,
        val width: Float = 1f,
        val cap: Paint.Cap = Paint.Cap.BUTT,
        val join: Paint.Join = Paint.Join.MITER,
        val rule: Path.FillType = Path.FillType.WINDING
    ) {
        fun updated(attrs: Map<String, String>, side: Float) = Style(
            attrs["fill"]?.let(::color) ?: fill,
            attrs["stroke"]?.let(::color) ?: stroke,
            attrs["fill-opacity"]?.let(::number)?.also { require(it in 0f..1f) } ?: fillOpacity,
            attrs["stroke-opacity"]?.let(::number)?.also { require(it in 0f..1f) } ?: strokeOpacity,
            attrs["stroke-width"]?.let(::number)?.also { require(it in 0f..side) } ?: width,
            attrs["stroke-linecap"]?.let { Paint.Cap.valueOf(it.uppercase()) } ?: cap,
            attrs["stroke-linejoin"]?.let { Paint.Join.valueOf(it.uppercase()) } ?: join,
            when (attrs["fill-rule"]) {
                null -> rule
                "evenodd" -> Path.FillType.EVEN_ODD
                "nonzero" -> Path.FillType.WINDING
                else -> error("Invalid fill rule")
            }
        )

        @Suppress("DEPRECATION")
        fun append(path: Path, view: RectF, layers: MutableList<Pair<Path, Paint>>) {
            require(!path.isEmpty)
            val bounds = RectF()
            path.computeBounds(bounds, true)
            val limit = RectF(view).apply { inset(-view.width(), -view.height()) }
            require(limit.contains(bounds))
            path.fillType = rule
            if (fill != Color.TRANSPARENT && fillOpacity > 0 && RectF.intersects(view, bounds) && !bounds.isEmpty) {
                layers.add(path to Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = fill
                    alpha = (255 * fillOpacity).toInt()
                })
            }
            if (stroke != Color.TRANSPARENT && strokeOpacity > 0 && width > 0) {
                bounds.inset(-width / 2, -width / 2)
                if (RectF.intersects(view, bounds)) layers.add(path to Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = stroke
                    strokeWidth = width
                    strokeCap = cap
                    strokeJoin = join
                    alpha = (255 * strokeOpacity).toInt()
                })
            }
        }
    }

    private fun shape(tag: String, a: Map<String, String>): Path {
        fun n(key: String) = a[key]?.let(::number) ?: 0f
        fun positive(key: String) = n(key).also { require(it > 0) }
        val path = Path()
        when (tag) {
            "path" -> commands(path, a.getValue("d"))
            "line" -> {
                path.moveTo(n("x1"), n("y1"))
                path.lineTo(n("x2"), n("y2"))
            }
            "circle" -> path.addCircle(n("cx"), n("cy"), positive("r"), Path.Direction.CW)
            "ellipse" -> {
                val x = n("cx")
                val y = n("cy")
                val w = positive("rx")
                val h = positive("ry")
                path.addOval(x - w, y - h, x + w, y + h, Path.Direction.CW)
            }
            "rect" -> {
                val x = n("x")
                val y = n("y")
                val w = positive("width")
                val h = positive("height")
                val rx = if ("rx" in a) n("rx") else n("ry")
                val ry = if ("ry" in a) n("ry") else rx
                require(rx >= 0 && ry >= 0)
                path.addRoundRect(x, y, x + w, y + h, minOf(rx, w / 2), minOf(ry, h / 2), Path.Direction.CW)
            }
            "polygon", "polyline" -> {
                val p = numbers(a.getValue("points"))
                require(p.size % 2 == 0 && p.size in (if (tag == "polygon") 6 else 4)..1024)
                path.moveTo(p[0], p[1])
                for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
                if (tag == "polygon") path.close()
            }
        }
        return path
    }

    private fun commands(path: Path, data: String) {
        require(data.length in 1..8192 && data.first() in "Mm")
        require(data.all { it in "MmLlHhVvQqTtSsCcAaZzEe0123456789.,+- \n\r\t" })
        require(!Regex("""[zZ]\s*[0-9.,+Ee-]""").containsMatchIn(data))
        val nodes = PathParser.createNodesFromPathData(data)
        var steps = 0
        for (node in nodes) {
            val p = node.params
            val count = when (node.type.uppercaseChar()) {
                'M', 'L', 'T' -> 2
                'H', 'V' -> 1
                'S', 'Q' -> 4
                'C' -> 6
                'A' -> 7
                'Z' -> { require(p.isEmpty()); continue }
                else -> error("Invalid path command")
            }
            require(p.isNotEmpty() && p.size % count == 0 && p.all { abs(it) <= 65536f })
            steps += p.size / count
            require(steps <= 512)
            if (count == 7) for (i in p.indices step count) {
                require(p[i] >= .01f && p[i + 1] >= .01f)
                for (flag in i + 3..i + 4) require(p[flag] == 0f || p[flag] == 1f)
            }
        }
        PathParser.nodesToPath(nodes, path)
    }
}
