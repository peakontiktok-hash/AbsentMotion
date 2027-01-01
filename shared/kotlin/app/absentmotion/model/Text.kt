package app.absentmotion.model

import kotlin.math.cos
import kotlin.math.sin

val Layer.content: String get() = node.child("content")?.text ?: ""
val Layer.font: String get() = node["font"] ?: ""
val Layer.textSize: Float get() = node["size"]?.finiteFloat() ?: 18f
val Layer.wrapWidth: Int get() = node["wrapWidth"]?.toIntOrNull() ?: 512
val Layer.textAlign: String get() = node["align"] ?: "left"
val Layer.onTextPath: Boolean get() = kind == "text" && effects.any { it["id"] == "absent.textpath" && it["hidden"] != "true" }
private val ControlLineBreaks = Regex("[\u000B\u000C\u0085]")
fun String.withPlainLineBreaks() = replace(ControlLineBreaks, "\n")
fun Layer.withContent(value: String): Layer {
    val next = value.withPlainLineBreaks()
    val inks = letterColors
    return copy(node = node.withChild("content", XmlNode("content", text = next)).let { if (inks.isEmpty()) it else it.with("letterColors", inks.followed(content, next).written()) })
}

data class LetterColor(val from: Int, val to: Int, val argb: Int)

private val LetterColorPart = Regex("(\\d+)-(\\d+):(#[0-9a-fA-F]{8})")
val Layer.letterColors: List<LetterColor> get() = node["letterColors"]?.let { LetterColorPart.findAll(it) }?.mapNotNull { m ->
    val (from, to, color) = m.destructured
    parseColor(color)?.let { LetterColor(from.toIntOrNull() ?: return@mapNotNull null, to.toIntOrNull() ?: return@mapNotNull null, it) }?.takeIf { it.to > it.from }
}?.toList().orEmpty()

private fun List<LetterColor>.written(): String? = filter { it.to > it.from }.sortedBy { it.from }.fold(ArrayList<LetterColor>()) { out, next ->
    val last = out.lastOrNull()
    if (last != null && last.to == next.from && last.argb == next.argb) out[out.lastIndex] = last.copy(to = next.to) else out += next
    out
}.takeIf { it.isNotEmpty() }?.joinToString(";") { "${it.from}-${it.to}:${formatColor(it.argb)}" }

internal fun List<LetterColor>.followed(before: String, after: String): List<LetterColor> {
    val a = before.codePoints().toArray()
    val b = after.codePoints().toArray()
    var head = 0
    while (head < minOf(a.size, b.size) && a[head] == b[head]) head++
    var tail = 0
    while (tail < minOf(a.size, b.size) - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
    val end = a.size - tail
    val grown = b.size - a.size
    return mapNotNull { ink ->
        val from = if (ink.from < head || ink.from < end && ink.from == head && end > head) minOf(ink.from, head) else if (ink.from >= end) ink.from + grown else end + grown
        val to = if (ink.to < head) ink.to else if (ink.to >= end) ink.to + grown else head
        LetterColor(from, to, ink.argb).takeIf { it.to > it.from }
    }
}

fun Layer.letterColorAt(letter: Int): Int = letterColors.lastOrNull { letter in it.from until it.to }?.argb ?: fillColor

fun Layer.withLetterColor(from: Int, to: Int, argb: Int): Layer {
    if (to <= from) return this
    val kept = letterColors.flatMap { listOf(it.copy(to = minOf(it.to, from)), it.copy(from = maxOf(it.from, to))) }.filter { it.to > it.from }
    return copy(node = node.with("letterColors", (if (argb == fillColor) kept else kept + LetterColor(from, to, argb)).written()))
}
fun Layer.withFont(value: String) = copy(node = node.with("font", value))
fun Layer.withTextSize(value: Float) = copy(node = node.with("size", formatFloats(floatArrayOf(value))))
fun Layer.withWrapWidth(value: Int) = copy(node = node.with("wrapWidth", "${value.coerceAtLeast(1)}"))
fun Layer.withTextAlign(value: String) = copy(node = node.with("align", value))
fun Layer.textSpacing(name: String, fallback: Float): Float = node.children
    .firstOrNull { it.name == "effect" && it["id"] in app.absentmotion.engine.TextSpacingEffects && it["hidden"] != "true" }
    ?.children?.firstOrNull { it.name == "property" && it["name"] == name }
    ?.valueAt(t)?.finiteFloat() ?: fallback

val Layer.fontWeight: Float? get() = effects.lastOrNull { it["id"] == app.absentmotion.engine.FONT_WEIGHT_EFFECT && it["hidden"] != "true" }
    ?.let { e -> (e.children.firstOrNull { it.name == "property" && it["name"] == "weight" }?.valueAt(t)?.finiteFloat() ?: 400f).coerceIn(1f, 1000f) }

const val FONT_AXIS = "fontAxis."
fun fontAxisRef(tag: String) = PropRef.shape(FONT_AXIS + tag)
private fun XmlNode.isFontAxis() = name == "property" && this["name"]?.startsWith(FONT_AXIS) == true
val Layer.fontAxes: Map<String, Float> get() = node.children.filter { it.isFontAxis() }.mapNotNull { p ->
    p["name"]!!.removePrefix(FONT_AXIS).takeIf { it.length == 4 }?.let { tag -> p.valueAt(t)?.finiteFloat()?.let { tag to it } }
}.toMap()
val Layer.textWeight: Float? get() = fontWeight ?: fontAxes["wght"]?.coerceIn(1f, 1000f)
val Layer.fontVariation: String? get() = (fontAxes - "wght").entries.takeIf { it.isNotEmpty() }?.joinToString(",") { "${it.key}=${it.value}" }
fun Layer.withFontAxis(tag: String, value: Float) = withProp(FONT_AXIS + tag, "float", value)
fun Layer.withoutStillFontAxes() = copy(node = node.copy(children = node.children.filterNot { it.isFontAxis() && !it.isKeyframed }))

fun Layer.withResizedTextWrap(width: Int): Layer {
    val offset = when (textAlign) { "center" -> 0f; "right" -> -(width - wrapWidth) / 2f; else -> (width - wrapWidth) / 2f }
    if (offset == 0f) return withWrapWidth(width)
    val turn = Math.toRadians(transform("rotation", 0f)[0].toDouble())
    val along = offset * scale[0]
    val transform = node.child("transform") ?: XmlNode("transform")
    val location = transform.child("location") ?: XmlNode("location", mapOf("value" to "0,0,0"))
    fun translated(value: String?): String {
        val parts = value?.split(',')?.map { it.finiteFloat() ?: 0f } ?: emptyList()
        val values = FloatArray(maxOf(3, parts.size)) { parts.getOrElse(it) { 0f } }
        values[0] += (along * cos(turn)).toFloat()
        values[1] += (along * sin(turn)).toFloat()
        return formatFloats(values)
    }
    val moved = location.copy(attrs = if (location["value"] != null) location.attrs + ("value" to translated(location["value"])) else location.attrs,
        children = location.children.map { if (it.name == "kf") it.with("v", translated(it["v"])) else it })
    return copy(node = node.with("wrapWidth", "$width")
        .withChild("transform", transform.withChild("location", moved)))
}
