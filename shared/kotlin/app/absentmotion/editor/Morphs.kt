package app.absentmotion.editor

import android.content.Context
import android.graphics.BitmapFactory
import app.absentmotion.R
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.formatFloats
import app.absentmotion.model.trimmedTo
import app.absentmotion.model.withKeyframes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal const val MORPH_EFFECT = "absent.morph"

internal class MorphBox(val x: Float, val y: Float, val w: Float, val h: Float, val edge: Float)

internal fun morphBox(argb: IntArray, width: Int, height: Int, sigma: Float): MorphBox? {
    val ink = FloatArray(argb.size) { (argb[it] ushr 24) / 255f }
    var x0 = width; var x1 = -1; var y0 = height; var y1 = -1
    for (y in 0 until height) for (x in 0 until width) if (ink[y * width + x] > 0.3f) { x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
    if (x1 < x0) return null
    var now = ink
    val reach = max(1, (sigma * 1.02f).roundToInt())
    fun pass(from: FloatArray, count: Int, lines: Int, step: Int, skip: Int): FloatArray {
        val out = FloatArray(from.size)
        for (l in 0 until lines) {
            var sum = 0f
            for (i in 0 until min(reach, count)) sum += from[l * skip + i * step]
            for (i in 0 until count) {
                if (i + reach < count) sum += from[l * skip + (i + reach) * step]
                if (i - reach - 1 >= 0) sum -= from[l * skip + (i - reach - 1) * step]
                out[l * skip + i * step] = sum / (2 * reach + 1)
            }
        }
        return out
    }
    repeat(3) { now = pass(pass(now, width, height, 1, width), height, width, width, 1) }
    val area = ink.sum().roundToInt().coerceIn(1, ink.size)
    val edge = now.sortedArray()[ink.size - area].coerceIn(0.02f, 0.5f)
    return MorphBox((x0 + x1 + 1) / 2f / width, (y0 + y1 + 1) / 2f / height, (x1 - x0 + 1f) / width, (y1 - y0 + 1f) / height, edge)
}

internal enum class MorphStyle(val label: Int, val blur: Float, val wave: Float, val swirl: Float, val turn: Float, val pop: Float, val rim: Float) {
    Smooth(R.string.morph_smooth, 70f, 0f, 0f, 0f, 0f, 0f),
    Liquid(R.string.morph_liquid, 110f, 0.9f, 0.35f, 0f, 0.1f, 0f),
    Spin(R.string.morph_spin, 70f, 0f, 0.3f, 360f, 0.1f, 0f),
    Pop(R.string.morph_pop, 50f, 0f, 0f, 0f, 0.55f, 0f),
    Energy(R.string.morph_energy, 90f, 0.25f, 0.9f, 0f, 0.2f, 0.9f),
    Direct(R.string.morph_direct, 0f, 0f, 0f, 0f, 0f, 0f),
}

internal val Layer.morph: XmlNode? get() = effects.firstOrNull { it["id"] == MORPH_EFFECT }

private fun XmlNode.morphed(name: String, change: XmlNode.() -> XmlNode): XmlNode { val old = effectProperty(name) ?: return this; return copy(children = children.map { if (it === old) old.change() else it }) }

private fun XmlNode.styled(style: MorphStyle): XmlNode {
    var out = this
    for ((name, value) in listOf("blur" to style.blur, "wave" to style.wave, "swirl" to style.swirl, "turn" to style.turn, "pop" to style.pop, "rim" to style.rim)) out = out.morphed(name) { copy(attrs = attrs + ("value" to formatFloats(floatArrayOf(value))), children = emptyList()) }
    return out
}

internal fun morphStyle(effect: XmlNode): MorphStyle? = MorphStyle.entries.firstOrNull { s -> listOf("blur" to s.blur, "wave" to s.wave, "swirl" to s.swirl, "turn" to s.turn, "pop" to s.pop, "rim" to s.rim).all { (name, value) -> kotlin.math.abs((effect.effectProperty(name)?.get("value")?.toFloatOrNull() ?: 0f) - value) < 0.01f } }

internal fun EditorState.styleMorph(id: Long, style: MorphStyle) = edit { s -> s.update(id) { l -> l.copy(node = l.node.copy(children = l.node.children.map { if (it.name == "effect" && it["id"] == MORPH_EFFECT) it.styled(style) else it })) } }

internal fun EditorState.timeMorph(id: Long, atMs: Int, lengthMs: Int) = edit { s ->
    s.update(id) { l ->
        val whole = (l.endTime - l.startTime).coerceAtLeast(1)
        val length = lengthMs.coerceIn(50, whole)
        val from = (atMs - l.startTime - length / 2).coerceIn(0, whole - length)
        l.copy(node = l.node.copy(children = l.node.children.map { e ->
            if (e.name == "effect" && e["id"] == MORPH_EFFECT) e.morphed("progress") { withKeyframes(listOf(Keyframe(from / whole.toFloat(), "0"), Keyframe((from + length) / whole.toFloat(), "1", "cubicBezier 0.65 0.0 0.35 1.0"))) } else e
        }))
    }
}

internal fun EditorState.undoMorph(id: Long) {
    val morph = scene.layer(id)?.takeIf { it.morph != null } ?: return
    val sides = morph.node["absentMorph"].orEmpty().split(",").mapNotNull { it.toLongOrNull() }.filter { scene.layer(it) != null }
    if (sides.isEmpty()) return
    edit { s -> sides.fold(s) { now, side -> now.update(side) { it.withHidden(false) } }.remove(id) }
    selectedId = sides.first()
}

internal val Layer.canMorph: Boolean get() = kind != "audio" && kind != "camera" && kind != "light" && kind != "nullobj" && !locked && !isLamp(this) && node["adjustment"] != "true"

internal suspend fun EditorState.addMorph(context: Context, effects: EffectCatalog, fromId: Long, toId: Long?, shape: Layer?, atMs: Int, lengthMs: Int, style: MorphStyle = MorphStyle.Smooth): Long? {
    val now = scene
    val base = now.parented(listOfNotNull(fromId, toId), null, atMs).first
    val first = base.layer(fromId)?.takeIf { it.canMorph } ?: return null
    val second = (if (toId != null) base.layer(toId) else shape)?.takeIf { it.canMorph && it.id != fromId } ?: return null
    val start = if (toId != null) min(first.startTime, second.startTime) else first.startTime
    val end = max(first.endTime, if (toId != null) second.endTime else first.endTime)
    val whole = end - start
    if (whole < 200) return null
    fun settled(layer: Layer): Layer {
        val shown = layer.withHidden(false).let { it.copy(node = it.node.copy(attrs = it.node.attrs - setOf("parent", "blending"))) }
        val still = shown.mediaFill?.video != true
        val placed = base.movedClip(shown, if (still) 0 else (shown.startTime - start).coerceAtLeast(0))
        return if (still) placed.trimmedTo(0, whole) else placed
    }
    val w = now.width
    val h = now.height
    val sides = listOf(settled(first), settled(second))
    val small = min(1f, 480f / max(w, h))
    val sw = max(2, (w * small).roundToInt())
    val sh = max(2, (h * small).roundToInt())
    val length = lengthMs.coerceIn(50, whole)
    val from = (atMs - start - length / 2).coerceIn(0, whole - length)
    val moment = listOf(from, (from + length).coerceAtMost(whole - 1))
    val melt = max(style.blur, 1f)
    val boxes = sides.mapIndexed { i, layer ->
        val alone = Scene(now.node.with("bgcolor", "#00000000").with("totalTime", "$whole").let { n -> n.copy(children = n.children.filter { it.name == "media" } + layer.node) })
        val file = File(context.cacheDir, "morph-$i.png")
        val seen = if (layer.endTime > layer.startTime) moment[i].coerceIn(layer.startTime, layer.endTime - 1) else moment[i]
        if (!engine.stillPng(alone, seen, sw, sh, file)) return null
        withContext(Dispatchers.Default) {
            val picture = BitmapFactory.decodeFile(file.path) ?: return@withContext null
            val pixels = IntArray(sw * sh).also { picture.getPixels(it, 0, sw, 0, 0, sw, sh) }
            picture.recycle()
            file.delete()
            morphBox(pixels, sw, sh, melt / 3 * small)
        } ?: return null
    }
    fun side(i: Int): XmlNode {
        val node = now.groupNode(linkedMapOf("id" to "${i + 1}", "label" to AppText.get(if (i == 0) R.string.morph_first else R.string.morph_second), "startTime" to "0", "endTime" to "$whole"), listOf(sides[i].withId(1).node), whole)
        return Layer(node).withTransform("location", w / 2f + i * w, h / 2f, 0f).node
    }
    var morph = effects.find(MORPH_EFFECT)?.instance()?.styled(style) ?: return null
    fun put(name: String, value: XmlNode.() -> XmlNode) { morph.effectProperty(name)?.let { old -> morph = morph.copy(children = morph.children.map { if (it === old) old.value() else it }) } }
    fun pair(name: String, x: Float, y: Float) = put(name) { with("value", formatFloats(floatArrayOf(x, y))) }
    val (a, b) = boxes
    pair("fromCenter", a.x / 2, a.y); pair("fromSize", a.w / 2, a.h); pair("toCenter", 0.5f + b.x / 2, b.y); pair("toSize", b.w / 2, b.h)
    put("fromEdge") { with("value", formatFloats(floatArrayOf(a.edge))) }
    put("toEdge") { with("value", formatFloats(floatArrayOf(b.edge))) }
    val k0 = moment[0] / whole.toFloat()
    val k1 = max(moment[1] / whole.toFloat(), k0 + 0.01f).coerceAtMost(1f)
    put("progress") { withKeyframes(listOf(Keyframe(k0, "0"), Keyframe(k1, "1", "cubicBezier 0.65 0.0 0.35 1.0"))) }
    val id = now.freeLayerId()
    val wide = Scene(now.node.with("width", "${w * 2}"))
    val frame = XmlNode("shape", linkedMapOf("id" to "3", "label" to AppText.get(R.string.morph_frame), "startTime" to "0", "endTime" to "$whole", "fillType" to "color", "s" to ".rect", "lock" to "all"), listOf(
        XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(w.toFloat(), h / 2f, 0f)))))),
        XmlNode("fillColor", mapOf("value" to "#01000000")),
        XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to formatFloats(floatArrayOf(w.toFloat(), h / 2f)))),
    ))
    val group = Layer(wide.groupNode(linkedMapOf("id" to "$id", "label" to AppText.get(R.string.morph_title), "startTime" to "$start", "endTime" to "$end", "absentMorph" to listOfNotNull(fromId, toId).joinToString(",")), listOf(frame, side(0), side(1)), whole)).withTransform("location", w / 2f, h / 2f, 0f).let { g -> g.copy(node = g.node.copy(children = g.node.children.map { if (it.name == "scene") it.with("precompose", "fixedResolution") else it })) }
    val node = group.node.copy(children = group.node.children + morph)
    edit { s -> s.addAbove(Layer(node), fromId).update(fromId) { it.withHidden(true) }.let { if (toId != null) it.update(toId) { l -> l.withHidden(true) } else it } }
    selectedId = id
    panel = EditorPanel.Effects
    effectIndex = 0
    return id
}
