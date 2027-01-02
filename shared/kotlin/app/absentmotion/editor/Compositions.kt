package app.absentmotion.editor

import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.canAnimate
import app.absentmotion.model.copyLayers
import app.absentmotion.model.formatColor
import app.absentmotion.model.formatFloats
import kotlin.math.max

enum class CompAsk { List, New, Precompose, Settings }

internal const val COMP = "comp"

internal class CompPlan(val name: String, val width: Int, val height: Int, val fps: Int, val seconds: Float, val color: Int?)

internal class CompEntry(val id: String, val name: String, val scene: Scene, val uses: List<Long>)

private val OuterAttributes = setOf("id", "label", "startTime", "endTime", "blending", "parent", "hidden", "lock", "clippingMask", "scaleLinked", "genIn", "genOut", "genLoop", "lookAt", "space", "threeD", "ignoreCamera", "tag")

internal val Layer.comp: String? get() = node[COMP]?.takeIf { kind == "embedScene" && it.isNotEmpty() }

private fun newComp(): String = java.lang.Long.toString(Layer.newId(), 36)

internal fun Scene.compositions(): List<CompEntry> {
    val found = LinkedHashMap<String, CompEntry>()
    fun visit(scene: Scene, top: Boolean) {
        for (l in scene.layers) {
            val inner = l.nested ?: continue
            l.comp?.let { id -> found[id] = found[id]?.let { CompEntry(id, it.name, it.scene, if (top) it.uses + l.id else it.uses) } ?: CompEntry(id, l.label, inner, if (top) listOf(l.id) else emptyList()) }
            visit(inner, false)
        }
    }
    visit(this, true)
    return found.values.toList()
}

internal fun solidNode(attrs: Map<String, String>, width: Int, height: Int, color: Int) = XmlNode("shape", attrs + mapOf("fillType" to "color", "s" to ".rect"), listOf(
    XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(width / 2f, height / 2f, 0f)))))),
    XmlNode("fillColor", mapOf("value" to formatColor(color))),
    XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to formatFloats(floatArrayOf(width / 2f, height / 2f)))),
))

private fun Layer.withInner(change: (Scene) -> Scene): Layer = nested?.let { inner -> copy(node = node.withChild("scene", change(inner).node)) } ?: this

internal fun Scene.freshInner(inner: Scene): Scene {
    val copies = copyLayers(inner.layers, preserveOutsideParents = false)
    var at = 0
    return Scene(inner.node.copy(children = inner.node.children.map { if (it.name in Scene.LAYER_TAGS) copies[at++].node else it }))
}

internal fun Scene.syncedComp(comp: String, from: Long, source: Scene): Scene {
    fun visit(scene: Scene): Scene = scene.copyChildren { node ->
        if (node.name != "embedScene") return@copyChildren node
        val layer = Layer(node)
        val inner = layer.nested ?: return@copyChildren node
        if (layer.comp == comp && layer.id != from) node.withChild("scene", freshInner(source).node)
        else visit(inner).let { next -> if (next.node === inner.node) node else node.withChild("scene", next.node) }
    }
    return visit(this)
}

private fun Scene.copyChildren(change: (XmlNode) -> XmlNode): Scene {
    var changed = false
    val next = node.children.map { child -> change(child).also { if (it !== child) changed = true } }
    return if (changed) Scene(node.copy(children = next)) else this
}

internal fun Scene.compHolds(id: Long, comp: String): Boolean = layer(id)?.nested?.let { inner -> inner.layers.any { it.comp == comp || inner.compHolds(it.id, comp) } } == true

internal fun Scene.newComposition(plan: CompPlan, attrs: Map<String, String>): XmlNode {
    val ms = max(1, (plan.seconds * 1000).toInt())
    val inner = Scene.create("", plan.width, plan.height, plan.fps, 0)
    val solid = plan.color?.let { solidNode(linkedMapOf("id" to "${Layer.newId()}", "label" to AppText.get(R.string.comp_background), "startTime" to "0", "endTime" to "$ms"), plan.width, plan.height, it) }
    val start = attrs["startTime"]?.toIntOrNull() ?: 0
    val base = groupNode(attrs + (COMP to newComp()) + ("endTime" to "${start + ms}"), emptyList(), ms)
    val scene = base.child("scene")!!.copy(children = listOfNotNull(solid)).with("width", "${plan.width}").with("height", "${plan.height}").with("exportWidth", "${plan.width}").with("exportHeight", "${plan.height}").with("fps", "${plan.fps}").with("depthOrder", inner.node["depthOrder"])
    return base.withChild("scene", scene)
}

internal fun Scene.precomposedKeeping(id: Long, name: String): Scene {
    val layer = layer(id) ?: return this
    if (!layer.canAnimate || layer.kind == "embedScene" && layer.link != null) return this
    val outer = layer.node.attrs.filterKeys { it in OuterAttributes }
    val plain = layer.node.attrs - (OuterAttributes - setOf("threeD", "scaleLinked"))
    val length = layer.endTime - layer.startTime
    val inner = XmlNode(layer.node.name, linkedMapOf("id" to "${Layer.newId()}", "label" to layer.label, "startTime" to "0", "endTime" to "$length") + plain,
        listOf(XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(width / 2f, height / 2f, 0f))))))) + layer.node.children.filter { it.name != "transform" && it.name != "effect" })
    val made = groupNode(outer + (COMP to newComp()) + ("label" to name), listOf(inner), length)
    val node = made.copy(children = layer.node.children.filter { it.name == "transform" } + layer.node.children.filter { it.name == "effect" } + made.children.filter { it.name == "scene" })
    return copyChildren { if (it.name in Scene.LAYER_TAGS && Layer(it).id == id) node else it }
}

internal fun Scene.precomposed(ids: Set<Long>, id: Long, name: String): Scene = grouped(ids, null, id, name).let { s -> if (s.node === node) s else s.update(id) { it.copy(node = it.node.with(COMP, newComp())) } }

internal fun EditorState.newComposition(plan: CompPlan, open: Boolean) {
    val node = scene.newComposition(plan, newLayerAttrs(plan.name))
    addAndSelect(node)
    if (open) selectedId?.let(::enterGroup)
}

internal fun EditorState.precompose(name: String, moveAll: Boolean, open: Boolean) {
    val ids = chosenForAssist
    if (ids.isEmpty()) return
    val id: Long
    if (!moveAll && ids.size == 1) { id = ids.first(); edit { it.precomposedKeeping(id, name) } } else { id = Layer.newId(); edit { it.precomposed(ids, id, name) } }
    if (scene.layer(id) == null) return
    MultiSelect.clear()
    selectedId = id
    panel = EditorPanel.Tools
    if (open) enterGroup(id)
}

internal fun EditorState.placeComp(entry: CompEntry, linked: Boolean) {
    val name = if (linked) entry.name else AppText.get(R.string.edit_layer_copy_name, entry.name)
    val attrs = newLayerAttrs(name) + (COMP to if (linked) entry.id else newComp())
    val length = max(1, entry.scene.totalTime)
    val start = attrs.getValue("startTime").toInt()
    val fresh = scene.freshInner(entry.scene)
    addAndSelect(scene.groupNode(attrs + ("endTime" to "${start + length}"), emptyList(), length).withChild("scene", fresh.node))
}

internal fun EditorState.changeComp(id: Long, plan: CompPlan) {
    val comp = scene.layer(id)?.comp
    edit { s ->
        val next = s.update(id) { l ->
            val ms = max(1, (plan.seconds * 1000).toInt())
            l.copy(node = l.node.with("label", plan.name)).withInner { inner ->
                inner.resizedAroundCentre(plan.width, plan.height).let { Scene(it.node.with("fps", "${plan.fps}").with("totalTime", "$ms").with("exportWidth", "${plan.width}").with("exportHeight", "${plan.height}")) }
            }
        }
        val inner = next.layer(id)?.nested
        if (comp == null || inner == null) next else next.syncedComp(comp, id, inner)
    }
}

internal fun EditorState.addSolid(color: Int) {
    val number = scene.layers.count { it.label.startsWith(AppText.get(R.string.comp_solid)) } + 1
    val attrs = newLayerAttrs("${AppText.get(R.string.comp_solid)} $number")
    if (scene.totalTime > 0) { attrs["startTime"] = "0"; attrs["endTime"] = "${scene.totalTime}" }
    addAndSelect(solidNode(attrs, scene.width, scene.height, color))
}
