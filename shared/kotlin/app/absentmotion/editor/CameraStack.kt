package app.absentmotion.editor

import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Easing
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.flowed
import app.absentmotion.model.formatFloats
import app.absentmotion.model.glided
import app.absentmotion.model.keyframes
import app.absentmotion.model.lookAt
import app.absentmotion.model.withKeyframes
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal class StackNames(val path: String, val turn: String, val drift: String)

private const val TURN_LAG_MS = 70f
private const val DRIFT_STEP_MS = 650f

internal fun Scene.canStack(camera: Layer): Boolean = camera.kind == "camera" && camera.lookAt == null && !camera.locked

internal fun Scene.withCameraStack(id: Long, names: StackNames, flow: Boolean, drift: Boolean): Pair<Scene, List<Long>>? {
    val camera = layer(id)?.takeIf { canStack(it) } ?: return null
    val transform = camera.node.child("transform") ?: XmlNode("transform")
    val seconds = (camera.endTime - camera.startTime).coerceAtLeast(1) / 1000f
    val lag = TURN_LAG_MS / 1000f / seconds

    fun smooth(element: XmlNode, late: Boolean): XmlNode {
        val keys = element.keyframes
        if (!flow || keys.size < 2) return element
        val shifted = if (!late || keys.size < 3) keys else keys.mapIndexed { i, key ->
            val next = keys.getOrNull(i + 1)
            if (i == 0 || next == null) key else key.copy(t = key.t + minOf(lag, (next.t - key.t) * 0.3f))
        }
        return element.withKeyframes(shifted.flowed(seconds))
    }

    fun holder(name: String, parent: String?, parts: List<XmlNode>) = Layer(XmlNode(
        "nullobj", linkedMapOf("id" to "${Layer.newId()}", "label" to name, "startTime" to "${camera.startTime}", "endTime" to "${camera.endTime}"),
        listOf(XmlNode("transform", children = parts)),
    )).let { if (parent == null) it else it.copy(node = it.node.with("parent", parent)) }

    fun still(name: String, size: Int) = XmlNode(name, mapOf("value" to formatFloats(FloatArray(size))))
    val place = transform.child("location") ?: still("location", 3)
    val path = holder(names.path, camera.node["parent"], listOf(smooth(place, false)))
    val turn = holder(names.turn, "${path.id}", listOf(still("location", 3), smooth(transform.child("rotation") ?: still("rotation", 1), true), smooth(transform.child("tilt") ?: still("tilt", 2), true)))
    val made = arrayListOf(path, turn)
    if (drift) {
        val count = (seconds * 1000f / DRIFT_STEP_MS).roundToInt().coerceIn(2, 400)
        val reach = max(width, height) * 0.006f
        fun sway(u: Float, a: Float, b: Float) = (sin(2 * PI * u * seconds / a) * 0.65 + sin(2 * PI * u * seconds / b + 1.3) * 0.35).toFloat() * minOf(1f, u * seconds, (1f - u) * seconds)
        fun keyed(name: String, value: (Float) -> FloatArray) = XmlNode(name).withKeyframes(List(count + 1) { i -> (i.toFloat() / count).let { Keyframe(it, formatFloats(value(it)), Easing.Linear.toString()) } }.glided())
        made += holder(names.drift, "${turn.id}", listOf(
            keyed("location") { u -> floatArrayOf(reach * sway(u, 5.3f, 3.1f), reach * sway(u, 4.1f, 2.7f), 0f) },
            keyed("rotation") { u -> floatArrayOf(0.25f * sway(u, 6.1f, 3.7f)) },
            keyed("tilt") { u -> floatArrayOf(0.22f * sway(u, 4.7f, 2.9f), 0.28f * sway(u, 5.9f, 3.3f)) },
        ))
    }
    val rest = transform.copy(children = transform.children.filter { it.name !in Carried } + listOf(still("location", 3), still("rotation", 1), still("tilt", 2)))
    var next = update(id) { it.copy(node = it.node.withChild("transform", rest).with("parent", "${made.last().id}")) }
    for (holder in made) next = next.add(holder)
    return next to made.map { it.id }
}

private val Carried = setOf("location", "rotation", "tilt")

internal fun EditorState.stackCamera(id: Long, flow: Boolean, drift: Boolean): Boolean {
    val names = StackNames(AppText.get(R.string.camera_stack_path), AppText.get(R.string.camera_stack_turn), AppText.get(R.string.camera_stack_drift))
    val (next, made) = scene.withCameraStack(id, names, flow, drift) ?: return false
    edit { next }
    selectedId = made.first()
    return true
}
