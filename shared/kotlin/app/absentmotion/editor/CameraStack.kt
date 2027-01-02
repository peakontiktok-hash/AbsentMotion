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

internal class StackNames(val path: String, val turn: String, val drift: String, val move: String = "Move")

internal enum class StackMove(@androidx.annotation.StringRes val label: Int) {
    Float(R.string.stack_float), Handheld(R.string.stack_handheld), Push(R.string.stack_push), Pull(R.string.stack_pull), Orbit(R.string.stack_orbit), Crane(R.string.stack_crane), Whip(R.string.stack_whip), Bounce(R.string.stack_bounce), Keep(R.string.stack_keep),
}

private const val TURN_LAG_MS = 70f
private const val DRIFT_STEP_MS = 650f

internal fun Scene.canStack(camera: Layer): Boolean = (camera.kind == "camera" && camera.lookAt == null || camera.kind == "nullobj") && !camera.locked

internal fun Scene.withCameraStack(id: Long, names: StackNames, flow: Boolean, drift: Boolean, move: StackMove = StackMove.Keep): Pair<Scene, List<Long>>? {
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
    if (move != StackMove.Keep) made += holder(names.move, "${turn.id}", stackMove(move, camera, seconds))
    if (drift) {
        val count = (seconds * 1000f / DRIFT_STEP_MS).roundToInt().coerceIn(2, 400)
        val reach = max(width, height) * 0.006f
        fun sway(u: Float, a: Float, b: Float) = (sin(2 * PI * u * seconds / a) * 0.65 + sin(2 * PI * u * seconds / b + 1.3) * 0.35).toFloat() * minOf(1f, u * seconds, (1f - u) * seconds)
        fun keyed(name: String, value: (Float) -> FloatArray) = XmlNode(name).withKeyframes(List(count + 1) { i -> (i.toFloat() / count).let { Keyframe(it, formatFloats(value(it)), Easing.Linear.toString()) } }.glided())
        made += holder(names.drift, "${made.last().id}", listOf(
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

private fun Scene.stackMove(move: StackMove, target: Layer, seconds: Float): List<XmlNode> {
    val lens = target.kind == "camera"
    val w = width.toFloat()
    val h = height.toFloat()
    val far = cameraZoom
    val parts = ArrayList<XmlNode>()
    fun keyed(name: String, keys: List<Pair<Float, FloatArray>>, ease: Easing = SoftMove) { parts += XmlNode(name).withKeyframes(keys.map { (t, v) -> Keyframe(t, formatFloats(v), ease.toString()) }) }
    fun waves(name: String, size: Int, step: Float, value: (Float) -> FloatArray) {
        val count = (seconds / step).roundToInt().coerceIn(2, 600)
        parts += XmlNode(name).withKeyframes(List(count + 1) { i -> (i.toFloat() / count).let { u -> Keyframe(u, formatFloats(value(u * seconds).copyOf(size)), Easing.Linear.toString()) } }.glided())
    }
    fun s(t: Float, period: Float, shift: Float = 0f) = sin(2 * PI * (t / period + shift)).toFloat()
    when (move) {
        StackMove.Float -> {
            waves("location", 3, 0.35f) { t -> floatArrayOf(w * 0.03f * s(t, 5.3f), h * 0.036f * s(t, 3.9f, 0.2f), if (lens) far * 0.035f * s(t, 7.9f) else 0f) }
            waves("rotation", 1, 0.35f) { t -> floatArrayOf(1.6f * s(t, 6.1f, 0.4f)) }
        }
        StackMove.Handheld -> {
            waves("location", 3, 0.12f) { t -> floatArrayOf(w * (0.011f * s(t, 1.7f) + 0.005f * s(t, 0.61f, 0.3f)), h * (0.013f * s(t, 1.3f, 0.1f) + 0.005f * s(t, 0.53f)), 0f) }
            waves("rotation", 1, 0.12f) { t -> floatArrayOf(0.9f * s(t, 2.1f, 0.2f) + 0.3f * s(t, 0.7f)) }
        }
        StackMove.Push, StackMove.Pull -> {
            val near = move == StackMove.Push
            if (lens) keyed("location", listOf(0f to FloatArray(3), 1f to floatArrayOf(0f, 0f, far * if (near) 0.38f else -0.5f)))
            else keyed("scale", listOf(0f to floatArrayOf(1f, 1f), 1f to FloatArray(2) { if (near) 1.35f else 0.72f }))
        }
        StackMove.Orbit -> {
            keyed("location", listOf(0f to floatArrayOf(-w * 0.16f, 0f, 0f), 0.5f to floatArrayOf(0f, 0f, if (lens) far * 0.05f else 0f), 1f to floatArrayOf(w * 0.16f, 0f, 0f)))
            keyed("tilt", listOf(0f to floatArrayOf(0f, if (lens) -12f else 24f), 1f to floatArrayOf(0f, if (lens) 12f else -24f)))
        }
        StackMove.Crane -> {
            keyed("location", listOf(0f to floatArrayOf(0f, h * 0.22f, 0f), 1f to floatArrayOf(0f, -h * 0.12f, 0f)))
            keyed("tilt", listOf(0f to floatArrayOf(if (lens) 9f else -14f, 0f), 1f to floatArrayOf(if (lens) -5f else 8f, 0f)))
        }
        StackMove.Whip -> {
            val at = (0.5f / seconds).coerceAtMost(0.35f)
            keyed("location", listOf(0f to floatArrayOf(-w * 0.9f, 0f, 0f), at to floatArrayOf(w * 0.03f, 0f, 0f), (at * 1.5f) to FloatArray(3), 1f to FloatArray(3)), FastMove)
            keyed("rotation", listOf(0f to floatArrayOf(-4f), at to floatArrayOf(0.8f), (at * 1.5f) to floatArrayOf(0f), 1f to floatArrayOf(0f)), FastMove)
        }
        StackMove.Bounce -> {
            val step = 0.5f
            val count = (seconds / step).toInt().coerceIn(1, 400)
            val keys = ArrayList<Pair<Float, FloatArray>>()
            for (i in 0 until count) {
                val a = i * step / seconds
                keys += a to if (lens) floatArrayOf(0f, 0f, far * 0.09f) else floatArrayOf(1.09f, 1.09f)
                keys += (a + step * 0.9f / seconds).coerceAtMost(1f) to if (lens) FloatArray(3) else floatArrayOf(1f, 1f)
            }
            keyed(if (lens) "location" else "scale", keys.distinctBy { (it.first * 10000).roundToInt() }, FastMove)
        }
        StackMove.Keep -> Unit
    }
    return parts
}

private val SoftMove = Easing("cubicBezier", listOf(0.45f, 0f, 0.15f, 1f))
private val FastMove = Easing("cubicBezier", listOf(0.1f, 0.8f, 0.2f, 1f))
private val Carried = setOf("location", "rotation", "tilt")

internal fun EditorState.stackCamera(id: Long, flow: Boolean, drift: Boolean, move: StackMove = StackMove.Keep): Boolean {
    val names = StackNames(AppText.get(R.string.camera_stack_path), AppText.get(R.string.camera_stack_turn), AppText.get(R.string.camera_stack_drift), AppText.get(move.label))
    val (next, made) = scene.withCameraStack(id, names, flow, drift, move) ?: return false
    edit { next }
    selectedId = made.first()
    return true
}
