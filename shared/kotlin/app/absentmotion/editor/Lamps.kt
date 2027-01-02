package app.absentmotion.editor

import app.absentmotion.R
import app.absentmotion.ai.DepthMap
import app.absentmotion.ai.aiFile
import app.absentmotion.ai.aiMedia
import app.absentmotion.ui.editor.panels.withMediaFill
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.exportVideo
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effects
import app.absentmotion.model.formatFloats
import app.absentmotion.model.effectProperty
import app.absentmotion.platform.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.RandomAccessFile
import kotlin.math.min

const val LAMP_EFFECT = "absent.lamp"

enum class LampKind(val label: Int) { Point(R.string.lamp_point), Sun(R.string.lamp_sun), Spot(R.string.lamp_spot), Area(R.string.lamp_area) }

private fun XmlNode.put(name: String, type: String, value: String): XmlNode {
    val old = effectProperty(name)
    val next = XmlNode("property", mapOf("name" to name, "type" to (old?.get("type") ?: type), "value" to value))
    return copy(children = if (old == null) children + next else children.map { if (it === old) next else it })
}

internal fun isLamp(layer: Layer): Boolean = layer.effects.any { it["id"] == LAMP_EFFECT }

internal fun lampSheet(attrs: Map<String, String>, width: Int, height: Int, lamp: XmlNode) = XmlNode("shape", attrs + mapOf("fillType" to "color", "mediaFillMode" to "fill", "s" to ".rect"), listOf(
    XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(width / 2f, height / 2f, 0f)))))),
    XmlNode("fillColor", mapOf("value" to "#ffffffff")),
    XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to formatFloats(floatArrayOf(width / 2f, height / 2f)))),
    lamp,
))

internal fun EditorState.addLamp(catalog: EffectCatalog, kind: LampKind): Long? {
    var lamp = catalog.find(LAMP_EFFECT)?.instance() ?: return null
    fun set(name: String, type: String, value: String) { lamp = lamp.put(name, type, value) }
    set("kind", "float", formatFloats(floatArrayOf(kind.ordinal.toFloat())))
    val others = scene.layers.count(::isLamp)
    if (others > 0) { set("ambient", "float", "1"); set("ambientColor", "color", "#ffffffff"); set("light", "vec2", if (others % 2 == 1) "0.72,0.3" else "0.5,0.75") }
    if (kind == LampKind.Spot) set("power", "float", "2.6")
    val attrs = newLayerAttrs(numbered(AppText.get(R.string.lamp_layer)))
    if (scene.totalTime > 0) { attrs["startTime"] = "0"; attrs["endTime"] = "${scene.totalTime}" }
    addAndSelect(lampSheet(attrs, scene.width, scene.height, lamp))
    val id = scene.layers.lastOrNull { isLamp(it) }?.id ?: return null
    edit { now -> if (now.layers.last().id == id) now else now.reorder(id, now.layers.lastIndex) }
    selectedId = id
    panel = EditorPanel.Effects
    effectIndex = 0
    return id
}

private val Layer.movesInside: Boolean get() = !hidden && (mediaFill?.video == true || nested != null || node.child("transform")?.children?.any { c -> c.children.isNotEmpty() } == true)

internal fun EditorState.movesBelow(lampId: Long): Boolean { val at = scene.layers.indexOfFirst { it.id == lampId }; return scene.layers.take(at.coerceAtLeast(0)).any { it.movesInside } }

internal suspend fun EditorState.readLampDepth(context: Context, lampId: Long, progress: (Float) -> Unit): Boolean {
    val lamp = scene.layer(lampId)?.takeIf(::isLamp) ?: return false
    val at = scene.layers.indexOfFirst { it.id == lampId }
    val hidden = scene.layers.filterIndexed { i, l -> i >= at || isLamp(l) }.map { it.id }.toSet()
    val below = Scene(scene.node.copy(children = scene.node.children.map { if (it.name in Scene.LAYER_TAGS && it["id"]?.toLongOrNull() in hidden) it.with("hidden", "true") else it }))
    val moves = below.layers.any { it.movesInside }
    val film = aiFile(context, if (moves) "mp4" else "png")
    try {
        val k = min(1f, 720f / maxOf(scene.width, scene.height))
        val w = ((scene.width * k).toInt() + 1) / 2 * 2
        val h = ((scene.height * k).toInt() + 1) / 2 * 2
        if (moves) withContext(Dispatchers.Default) { RandomAccessFile(film, "rw").use { f -> exportVideo(engine, below, ExportSettings(min(w, h), min(30, scene.fps)), f.fd, null) { progress(it * 0.3f) } } }
        else check(engine.stillPng(below, timeMs, w, h, film)) { AppText.get(R.string.ai_model_failed) }
        val sized = if (moves) checkNotNull(app.absentmotion.media.videoDeclaration(context, android.net.Uri.fromFile(film))) { AppText.get(R.string.ai_model_failed) }
            else aiMedia(context, film, "image/png", mapOf("width" to "$w", "height" to "$h")).declaration
        val source = lamp.withMediaFill(sized).let { it.copy(node = it.node.with("inTime", null).with("startTime", "0").with("endTime", "${scene.totalTime}")) }
        val depth = DepthMap.run(context, source, sized, soft = true) { done, _ -> progress(0.3f + done * 0.65f) }
        val kept = keepCopy(context, depth.declaration, always = true).takeIf { store.inMediaFolder(it.uri) } ?: return false
        edit { now ->
            now.withMedia(kept).update(lampId) { l ->
                val filled = l.withMediaFill(kept).let { if (moves) it.copy(node = it.node.with("inTime", "${l.startTime}").let { n -> n.copy(children = n.children.filterNot { c -> c.name == "gain" } + XmlNode("gain", mapOf("value" to "0"))) }) else it }
                filled.copy(node = filled.node.copy(children = filled.node.children.map { if (it.name == "effect" && it["id"] == LAMP_EFFECT) it.put("source", "float", "1") else it }))
            }
        }
        return true
    } finally { withContext(Dispatchers.IO) { film.delete() } }
}
