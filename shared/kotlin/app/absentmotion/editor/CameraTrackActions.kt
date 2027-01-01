package app.absentmotion.editor

import android.content.Context
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.media.CameraPath
import app.absentmotion.media.CameraSolver
import app.absentmotion.media.FrameReader
import app.absentmotion.media.PointFlow
import app.absentmotion.media.Sight
import app.absentmotion.media.luma
import app.absentmotion.media.trackFactor
import app.absentmotion.model.CameraFov
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatFloats
import app.absentmotion.model.withKeyframes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class CameraTrackSpot(val u: Float, val v: Float, val x: Float, val y: Float, val z: Float)

internal class CameraTrackResult(
    val videoId: Long, val frames: List<Int>, val index: IntArray, val path: CameraPath, val focal: Float, val size: Float,
    val spots: List<CameraTrackSpot>, val picture: ByteArray, val width: Int, val height: Int, val drift: Float,
)

internal const val CAMERA_TRACK_FRAMES = 1800

internal fun Scene.sceneSights(video: Layer, frames: List<Int>, index: IntArray, sights: List<Sight>, width: Int, height: Int, mediaWidth: Int, mediaHeight: Int): Triple<List<Sight>, Pair<Int, Int>, Float>? {
    val shown = HashMap<Int, Int>()
    index.forEachIndexed { i, at -> if (at !in shown) shown[at] = frames[i] }
    val kx = mediaWidth / width.toFloat()
    val ky = mediaHeight / height.toFloat()
    val maps = HashMap<Int, Affine>()
    for ((at, frame) in shown) maps[at] = videoToScene(video, frame, mediaWidth, mediaHeight) ?: return null
    fun put(at: Int, x: Float, y: Float) = maps.getValue(at).map(Pt((x + 0.5f) * kx - 0.5f, (y + 0.5f) * ky - 0.5f))
    val a = put(0, 0f, 0f)
    val b = put(0, 100f, 0f)
    val unit = hypot(b.x - a.x, b.y - a.y) / 100f
    if (!(unit > 1e-4f)) return null
    val w = (this.width / unit).roundToInt().coerceAtLeast(16)
    val h = (this.height / unit).roundToInt().coerceAtLeast(16)
    val moved = sights.map { s ->
        Sight(s.first).also { out ->
            for (k in s.x.indices) put(s.first + k, s.x[k], s.y[k]).let { p ->
                out.x += (p.x - this.width / 2f) / unit + (w - 1) / 2f
                out.y += (p.y - this.height / 2f) / unit + (h - 1) / 2f
            }
        }
    }
    return Triple(moved, w to h, unit)
}

internal suspend fun trackCamera(context: Context, document: Scene, video: Layer, progress: suspend (Float) -> Unit): CameraTrackResult = withContext(Dispatchers.Default) {
    val uri = checkNotNull(video.mediaFill?.uri)
    val media = checkNotNull(document.media(uri))
    val first = document.firstShownFrame(video.startTime)
    val frames = (first..document.lastShownFrame(video.endTime)).toList()
    check(frames.size >= 8) { AppText.get(R.string.camera_track_short) }
    check(frames.size <= CAMERA_TRACK_FRAMES) { AppText.get(R.string.camera_track_long) }
    val flow = PointFlow()
    var picture = ByteArray(0)
    val index = IntArray(frames.size)
    withContext(Dispatchers.IO) {
        FrameReader(context, uri).use { reader ->
            val pts = document.framePts(video, frames, reader.timestamps)
            val order = ArrayList<Long>()
            pts.forEachIndexed { i, p -> if (order.isEmpty() || order.last() != p) order += p; index[i] = order.size - 1 }
            check(order.size >= 8) { AppText.get(R.string.camera_track_short) }
            var at = 0
            for (batch in order.chunked(48)) {
                coroutineContext.ensureActive()
                reader.read(batch) { _, yuv ->
                    val luma = yuv.luma(trackFactor(yuv.width, yuv.height))
                    if (at == 0) picture = luma.pixels
                    flow.add(luma)
                    at++
                    if (at % 4 == 0) progress(0.65f * at / order.size)
                }
            }
            check(flow.frames == order.size) { AppText.get(R.string.camera_track_failed) }
        }
    }
    val (sights, size, unit) = checkNotNull(document.sceneSights(video, frames, index, flow.sights, flow.width, flow.height, media.width, media.height)) { AppText.get(R.string.camera_track_failed) }
    coroutineContext.ensureActive()
    val path = checkNotNull(CameraSolver(sights, flow.frames, size.first, size.second).solve()) { AppText.get(R.string.camera_track_failed) }
    progress(1f)
    val depths = path.points.map { it.z }.filter { it > 0 }.sorted()
    check(depths.size >= 6) { AppText.get(R.string.camera_track_failed) }
    val focal = (path.focal * unit).toFloat()
    val scale = (focal / depths[depths.size / 2]).toFloat()
    val spots = path.points.mapNotNull { p ->
        val seen = flow.sights[p.sight]
        if (!seen.has(0) || p.z <= 0 || p.error > 1.2) null
        else CameraTrackSpot(
            (seen.x[0] + 0.5f) / flow.width, (seen.y[0] + 0.5f) / flow.height,
            (p.x * scale).toFloat() + document.width / 2f, (p.y * scale).toFloat() + document.height / 2f, (p.z * scale).toFloat() - focal,
        )
    }
    CameraTrackResult(video.id, frames, index, path, focal, scale, spots, picture, flow.width, flow.height, path.error.toFloat())
}

internal fun Scene.withTrackedCamera(result: CameraTrackResult, picked: List<Int>, cameraId: Long, cameraName: String, pointName: String): Scene {
    val video = layer(result.videoId) ?: return this
    val start = video.startTime
    val span = (video.endTime - start).coerceAtLeast(1).toFloat()
    val times = FloatArray(result.frames.size) { ((frameStart(result.frames[it]) - start) / span).coerceIn(0f, 1f) }
    val places = ArrayList<FloatArray>()
    val turns = ArrayList<FloatArray>()
    var tilt = floatArrayOf(0f, 0f)
    var rotation = 0f
    for (i in result.frames.indices) {
        val shot = result.path.shots[result.index[i].coerceAtMost(result.path.shots.size - 1)]
        val eye = shot.eye
        places += floatArrayOf((eye[0] * result.size).toFloat() + width / 2f, (eye[1] * result.size).toFloat() + height / 2f, (eye[2] * result.size).toFloat() - result.focal)
        val (x, y, z) = anglesOf(DoubleArray(9) { shot.turn[it % 3 * 3 + it / 3] }, tilt, rotation)
        tilt = floatArrayOf(x, y)
        rotation = z
        turns += floatArrayOf(x, y, z)
    }
    val fine = Math.toDegrees(atan(0.35 / result.focal)).toFloat()
    val turning = simplifyKeys(times, turns, fine)
    val moving = simplifyKeys(times, places, 0.35f)
    fun keyed(name: String, at: List<Int>, value: (Int) -> FloatArray) = XmlNode(name).let { node ->
        if (at.all { value(it).contentEquals(value(at[0])) }) node.with("value", formatFloats(value(at[0]))) else node.withKeyframes(at.map { Keyframe(times[it], formatFloats(value(it))) })
    }
    val fov = Math.toDegrees(2 * atan(max(width, height) / (2.0 * result.focal))).toFloat()
    val camera = Layer(XmlNode("camera", linkedMapOf("id" to "$cameraId", "label" to cameraName, "startTime" to "$start", "endTime" to "${video.endTime}", "type" to "perspective", "space" to "solid"), listOf(
        XmlNode("transform", children = listOf(
            keyed("location", moving) { places[it] },
            keyed("rotation", turning) { floatArrayOf(turns[it][2]) },
            keyed("tilt", turning) { floatArrayOf(turns[it][0], turns[it][1]) },
        )),
        XmlNode(CameraFov.name, mapOf("value" to formatFloats(floatArrayOf(fov)))),
        XmlNode("focus-blur", mapOf("enabled" to "false"), listOf("strength" to 0.5f, "depth-of-field" to result.focal / 10, "distance" to result.focal).map { (name, v) -> XmlNode(name, mapOf("value" to formatFloats(floatArrayOf(v)))) }),
        XmlNode("fog", mapOf("enabled" to "false"), listOf(XmlNode("color", mapOf("value" to "#ffffffff"))) + listOf("near-z" to result.focal, "far-z" to result.focal * 2).map { (name, v) -> XmlNode(name, mapOf("value" to formatFloats(floatArrayOf(v)))) }),
    )))
    var next = update(video.id) { it.copy(node = it.node.with("ignoreCamera", "true")) }
    var count = layers.count { it.kind == "nullobj" && it.label.startsWith("$pointName ") }
    for (i in picked) {
        val spot = result.spots.getOrNull(i) ?: continue
        next = next.add(trackNull(Layer.newId(), video, Pt(spot.x, spot.y), "$pointName ${++count}").withTransform("location", spot.x, spot.y, spot.z))
    }
    return next.add(camera)
}

internal fun CameraTrackResult.middleSpot(): Int? = spots.indices.minByOrNull { i -> val s = spots[i]; sqrt((s.u - 0.5f) * (s.u - 0.5f) + (s.v - 0.55f) * (s.v - 0.55f)) }

internal fun EditorState.addTrackedCamera(result: CameraTrackResult, picked: List<Int>) {
    val id = Layer.newId()
    edit { it.withTrackedCamera(result, picked, id, AppText.get(R.string.camera_track_title), AppText.get(R.string.camera_track_point)) }
    if (scene.layer(id) == null) return
    MultiSelect.clear()
    val point = scene.layers.lastOrNull { it.kind == "nullobj" && it.startTime == scene.layer(id)?.startTime && it.label.startsWith(AppText.get(R.string.camera_track_point)) }
    selectedId = point?.id ?: id
    panel = EditorPanel.Tools
}
