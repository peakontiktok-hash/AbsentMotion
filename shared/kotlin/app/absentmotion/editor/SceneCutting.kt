package app.absentmotion.editor

import android.content.Context
import app.absentmotion.media.CUT_H
import app.absentmotion.media.CUT_W
import app.absentmotion.media.CutFrame
import app.absentmotion.media.FrameReader
import app.absentmotion.media.SceneCut
import app.absentmotion.media.SceneCuts
import app.absentmotion.ai.argb
import app.absentmotion.model.Layer
import app.absentmotion.model.VideoTiming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class CutScan(val key: String, val frames: List<CutFrame>)

private var lastScan: CutScan? = null

internal suspend fun scanScenes(context: Context, layer: Layer, progress: (Float) -> Unit): List<CutFrame> {
    val fill = layer.mediaFill?.takeIf { it.video } ?: return emptyList()
    val timing = VideoTiming(layer)
    val ends = listOf(timing.mediaMs(0.0), timing.mediaMs((layer.endTime - layer.startTime).toDouble()))
    val key = "${fill.uri}|${ends[0].toLong()}|${ends[1].toLong()}"
    lastScan?.takeIf { it.key == key }?.let { return it.frames }
    val frames = withContext(Dispatchers.Default) {
        FrameReader(context, fill.uri).use { reader ->
            val all = reader.timestamps.sorted()
            if (all.isEmpty()) return@withContext emptyList()
            val zero = all.first()
            val low = (min(ends[0], ends[1]) * 1000).toLong() - 50_000
            val high = (max(ends[0], ends[1]) * 1000).toLong() + 50_000
            val out = ArrayList<CutFrame>()
            val wanted = ArrayList<Long>()
            for (stamp in all) if (stamp - zero in low..high && (wanted.isEmpty() || stamp - wanted.last() >= 15_000)) wanted += stamp
            for (batch in wanted.chunked(48)) {
                reader.read(batch) { pts, yuv ->
                    coroutineContext.ensureActive()
                    out += CutFrame((pts - zero) / 1e6, yuv.argb(CUT_W, CUT_H, reader.colorStandard, reader.fullRange))
                    if (out.size % 8 == 0) progress(out.size / wanted.size.toFloat())
                }
            }
            out.sortedBy { it.time }
        }
    }
    lastScan = CutScan(key, frames)
    return frames
}

internal fun sceneTimes(layer: Layer, cuts: List<SceneCut>): List<Int> {
    val timing = VideoTiming(layer)
    return cuts.map { layer.startTime + timing.localMs(it.time * 1000).roundToInt() }.filter { it > layer.startTime && it < layer.endTime }.distinct().sorted()
}

internal suspend fun EditorState.cutScenes(context: Context, id: Long, sensitivity: Float, soft: Boolean = true, shortest: Double = 0.2, marksOnly: Boolean = false, progress: (Float) -> Unit): Int {
    val layer = scene.layer(id) ?: return 0
    val frames = scanScenes(context, layer, progress)
    val now = scene.layer(id) ?: return 0
    val times = sceneTimes(now, withContext(Dispatchers.Default) { SceneCuts.find(frames, sensitivity, soft, shortest) })
    if (times.isEmpty()) return 0
    if (marksOnly) { edit { it.withBookmarks(times) }; return times.size }
    var next = scene
    var done = 0
    var piece = id
    for (ms in times) {
        val frame = next.frameAt(ms)
        val known = next.layers.mapTo(HashSet()) { it.id }
        next = next.withSplits(listOf(piece), frame, next.frameStart(frame)) ?: continue
        done++
        piece = next.layers.filter { it.id !in known || it.id == piece }.maxByOrNull { it.startTime }?.id ?: piece
    }
    if (done > 0) edit { next }
    return done
}
