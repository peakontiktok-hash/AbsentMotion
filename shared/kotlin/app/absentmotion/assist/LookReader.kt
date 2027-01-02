package app.absentmotion.assist

import android.content.Context
import app.absentmotion.ai.argb
import app.absentmotion.media.FrameReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

const val LOOK_W = 96
const val LOOK_H = 54
private const val LOOK_FRAMES = 900
private const val LOOK_US = 45_000_000L

class LookFrame(val time: Float, val pixels: IntArray)

class Look(
    val seconds: Float, val cuts: List<Float>, val flashes: List<Float>, val punches: List<Float>, val shake: Float, val black: Float, val middle: Float, val white: Float,
    val color: Float, val shadow: FloatArray, val light: FloatArray, val edge: Float, val grain: Float, val bars: Float,
)

object LookMath {
    private fun luma(p: Int): Float = (((p shr 16) and 255) * 0.2126f + ((p shr 8) and 255) * 0.7152f + (p and 255) * 0.0722f) / 255f

    fun read(frames: List<LookFrame>): Look? {
        if (frames.isEmpty()) return null
        val n = LOOK_W * LOOK_H
        val lumas = frames.map { f -> FloatArray(n) { luma(f.pixels[it]) } }
        val means = lumas.map { it.average().toFloat() }
        val cuts = ArrayList<Float>()
        val flashes = ArrayList<Float>()
        val punches = ArrayList<Float>()
        val moves = ArrayList<FloatArray>()
        val changes = lumas.zipWithNext { a, b -> histogramGap(a, b) * 0.5f + pixelGap(a, b) }
        for (i in 1 until frames.size) {
            val around = (max(0, i - 7) until min(changes.size, i + 6)).filter { it != i - 1 }.map { changes[it] }.sorted()
            val usual = around.getOrElse(around.size / 2) { 0f }
            val now = changes[i - 1]
            val before = means[i - 1]
            val jump = means[i] - before
            val back = (i + 1..min(means.lastIndex, i + 5)).any { means[it] < before + jump * 0.45f }
            val t = frames[i].time
            val flash = jump > 0.16f && means[i] > 0.5f && back
            if (flash && (flashes.isEmpty() || t - flashes.last() > 0.12f)) flashes += t
            val settled = lumas.getOrNull(min(lumas.lastIndex, i + 3))?.let { histogramGap(lumas[i - 1], it) * 0.5f + pixelGap(lumas[i - 1], it) } ?: now
            if (now > 0.17f && now > usual * 3.2f + 0.05f && settled > 0.14f && (cuts.isEmpty() || t - cuts.last() > 0.1f) && !(flashes.isNotEmpty() && t - flashes.last() < 0.4f && calm(lumas, i, flashes.last(), frames))) { cuts += t; moves += floatArrayOf(Float.NaN, 0f, 1f) } else moves += motion(lumas[i - 1], lumas[i])
        }
        var i = 0
        while (i < moves.size) {
            var grow = 1f
            var end = i
            while (end < moves.size && moves[end][2] > 1.012f && end - i < 8) { grow *= moves[end][2]; end++ }
            if (grow > 1.07f) punches += frames[i + 1].time
            i = max(end, i + 1)
        }
        val turns = moves.zipWithNext().filter { (a, b) -> !a[0].isNaN() && !b[0].isNaN() }.map { (a, b) ->
            val dot = a[0] * b[0] + a[1] * b[1]
            if (dot < 0) min(hypot(a[0], a[1]), hypot(b[0], b[1])) else 0f
        }
        val shake = if (turns.isEmpty()) 0f else (turns.average().toFloat() / LOOK_W * 60f).coerceIn(0f, 1f)
        val chosen = frames.indices.filter { k -> flashes.none { abs(it - frames[k].time) < 0.15f } }.let { list -> if (list.size <= 60) list else List(60) { list[it * list.size / 60] } }.ifEmpty { frames.indices.toList() }
        val bars = barsOf(chosen.map { lumas[it] })
        val inner = (bars * LOOK_H).roundToInt() until LOOK_H - (bars * LOOK_H).roundToInt()
        val all = ArrayList<Float>(chosen.size * n)
        var saturation = 0.0
        val dark = FloatArray(4)
        val bright = FloatArray(4)
        var centre = 0.0
        var centreCount = 0
        var corner = 0.0
        var cornerCount = 0
        for (k in chosen) for (y in inner) for (x in 0 until LOOK_W) {
            val p = frames[k].pixels[y * LOOK_W + x]
            val r = ((p shr 16) and 255) / 255f
            val g = ((p shr 8) and 255) / 255f
            val b = (p and 255) / 255f
            val l = lumas[k][y * LOOK_W + x]
            all += l
            saturation += max(r, max(g, b)) - min(r, min(g, b))
            val side = if (l < 0.33f) dark else if (l > 0.62f) bright else null
            if (side != null) { side[0] += r - l; side[1] += g - l; side[2] += b - l; side[3]++ }
            val u = (x + 0.5f) / LOOK_W * 2 - 1
            val v = ((y - inner.first) + 0.5f) / max(1, inner.count()) * 2 - 1
            val d = sqrt(u * u + v * v)
            if (d < 0.5f) { centre += l; centreCount++ } else if (d > 1.15f) { corner += l; cornerCount++ }
        }
        all.sort()
        fun part(q: Float) = all[((all.size - 1) * q).roundToInt()]
        fun tint(side: FloatArray) = if (side[3] < n * 0.01f) FloatArray(3) else FloatArray(3) { side[it] / side[3] }
        val still = chosen.filter { it > 0 && it - 1 < moves.size && !moves[it - 1][0].isNaN() && hypot(moves[it - 1][0], moves[it - 1][1]) < 0.3f }
        val grain = if (still.isEmpty()) 0f else still.map { k -> (0 until n).map { abs(lumas[k][it] - lumas[k - 1][it]) }.sorted()[n / 2] }.average().toFloat()
        return Look(
            frames.last().time - frames.first().time, cuts, flashes, punches, shake, part(0.03f), part(0.5f), part(0.97f), (saturation / all.size).toFloat(), tint(dark), tint(bright),
            if (cornerCount == 0 || centreCount == 0) 1f else ((corner / cornerCount) / (centre / centreCount).coerceAtLeast(0.02)).toFloat(), grain, bars,
        )
    }

    private fun calm(lumas: List<FloatArray>, at: Int, flash: Float, frames: List<LookFrame>): Boolean {
        val before = lumas[max(0, frames.indexOfFirst { it.time >= flash } - 1)]
        val after = lumas[min(lumas.lastIndex, at + 2)]
        return histogramGap(before, after) < 0.3f
    }

    private fun barsOf(frames: List<FloatArray>): Float {
        var rows = 0
        while (rows < LOOK_H / 3 && frames.all { f -> (0 until LOOK_W).all { x -> f[rows * LOOK_W + x] < 0.035f && f[(LOOK_H - 1 - rows) * LOOK_W + x] < 0.035f } }) rows++
        return if (rows >= LOOK_H / 3 || rows < 2) 0f else rows.toFloat() / LOOK_H
    }

    private fun histogramGap(a: FloatArray, b: FloatArray): Float {
        val ha = IntArray(16)
        val hb = IntArray(16)
        for (i in a.indices) { ha[(a[i] * 15.99f).toInt().coerceIn(0, 15)]++; hb[(b[i] * 15.99f).toInt().coerceIn(0, 15)]++ }
        return ha.indices.sumOf { abs(ha[it] - hb[it]) } / (2f * a.size)
    }

    private fun pixelGap(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum / a.size
    }

    fun motion(a: FloatArray, b: FloatArray): FloatArray {
        val mean = b.average().toFloat() - a.average().toFloat()
        fun cost(dx: Int, dy: Int, zoom: Float): Float {
            var sum = 0f
            var count = 0
            for (y in 6 until LOOK_H - 6 step 2) for (x in 8 until LOOK_W - 8 step 2) {
                val sx = ((x - LOOK_W / 2f - dx) / zoom + LOOK_W / 2f).roundToInt()
                val sy = ((y - LOOK_H / 2f - dy) / zoom + LOOK_H / 2f).roundToInt()
                if (sx !in 0 until LOOK_W || sy !in 0 until LOOK_H) continue
                sum += abs(b[y * LOOK_W + x] - a[sy * LOOK_W + sx] - mean)
                count++
            }
            return if (count == 0) Float.MAX_VALUE else sum / count
        }
        val still = cost(0, 0, 1f)
        var best = still
        var out = floatArrayOf(0f, 0f, 1f)
        if (still < 0.004f) return out
        for (dy in -5..5) for (dx in -7..7) { val c = cost(dx, dy, 1f); if (c < best * 0.985f) { best = c; out = floatArrayOf(dx.toFloat(), dy.toFloat(), 1f) } }
        for (zoom in listOf(0.94f, 0.97f, 1.03f, 1.06f, 1.1f)) { val c = cost(0, 0, zoom); if (c < best * 0.93f) { best = c; out = floatArrayOf(0f, 0f, zoom) } }
        return out
    }

    fun steps(look: Look, mine: Look?, total: Float, timing: Boolean, grade: Boolean, moves: Boolean): List<AssistStep> {
        val out = ArrayList<AssistStep>()
        fun fx(id: String, vararg values: Pair<String, Any>) = JSONObject().put("id", id).put("values", JSONObject(values.toMap()))
        if (grade) {
            val list = ArrayList<JSONObject>()
            val base = mine ?: Look(0f, emptyList(), emptyList(), emptyList(), 0f, 0.06f, 0.42f, 0.9f, 0.22f, FloatArray(3), FloatArray(3), 0.92f, 0f, 0f)
            val lift = (look.middle - base.middle).coerceIn(-0.3f, 0.3f)
            val stops = (Math.log((look.middle + 0.05) / (base.middle + 0.05)) / Math.log(2.0)).toFloat().coerceIn(-1.6f, 1.6f)
            if (abs(stops) > 0.08f) list += fx("exposure", "stops" to stops, "soft" to (lift > 0))
            val range = ((look.white - look.black) / (base.white - base.black).coerceAtLeast(0.1f) - 1f).coerceIn(-0.5f, 0.9f)
            val rich = (look.color / base.color.coerceAtLeast(0.03f)).coerceIn(0f, 2.2f)
            if (abs(range) > 0.05f || abs(rich - 1f) > 0.06f) list += fx("coloradjust", "contrast" to range * 0.6f, "saturation" to rich)
            val dark = FloatArray(3) { look.shadow[it] - base.shadow[it] }
            val light = FloatArray(3) { look.light[it] - base.light[it] }
            fun tone(t: FloatArray): String = "#" + t.joinToString("") { String.format(java.util.Locale.US, "%02x", (128 + it * 620f).roundToInt().coerceIn(0, 255)) }
            if (dark.maxOf { abs(it) } > 0.012f || light.maxOf { abs(it) } > 0.012f) list += fx("colorbalance", "shadows" to tone(dark), "midtones" to "#808080", "highlights" to tone(light), "amount" to 0.55)
            if (look.edge < 0.8f && look.edge < base.edge - 0.08f) list += fx("vignette", "strength" to ((base.edge - look.edge) * 1.5f).coerceIn(0.2f, 0.95f))
            if (look.grain > max(0.012f, base.grain * 1.6f)) list += fx("filmgrain", "amount" to (look.grain * 9f).coerceIn(0.12f, 0.8f), "grainSize" to 2.2)
            if (list.isNotEmpty()) out += AssistStep.of("do" to "adjust", "name" to "Copied look", "start" to 0, "end" to total, "effects" to JSONArray(list))
            if (look.bars > 0.03f) for (y in listOf(look.bars / 2f, 1f - look.bars / 2f)) out += AssistStep.of("do" to "shape", "shape" to "Rectangle", "x" to 0.5, "y" to y, "w" to 1.02, "h" to look.bars, "color" to "#000000", "start" to 0, "end" to total, "name" to "Cinema bar")
        }
        if (moves) {
            if (look.shake > 0.12f) out += AssistStep.of("do" to "adjust", "name" to "Copied shake", "start" to 0, "end" to total, "effects" to JSONArray(listOf(fx("quickshake"))))
            for ((times, motion, length) in listOf(Triple(look.flashes, "flash-pop", 0.3f), Triple(look.punches, "zoom-in", 0.35f))) for (t in times.take(40)) if (t < total - 0.1f)
                out += AssistStep.of("do" to "adjust", "name" to if (motion == "flash-pop") "Flash" else "Zoom hit", "start" to t, "end" to min(total, t + length), "in" to motion, "in_seconds" to length * 0.9f)
        }
        if (timing) for (t in look.cuts.take(200)) if (t < total) out += AssistStep.of("do" to "marker", "at" to t)
        return out
    }
}

internal suspend fun readLook(context: Context, uri: String, progress: (Float) -> Unit = {}): Look? = withContext(Dispatchers.Default) {
    FrameReader(context, uri).use { reader ->
        val stamps = reader.timestamps.sorted().let { all -> all.filter { it - all.first() <= LOOK_US } }
        if (stamps.isEmpty()) return@withContext null
        val span = (stamps.last() - stamps.first()).coerceAtLeast(1)
        val gap = max(1_000_000L / 31, span / LOOK_FRAMES)
        val wanted = ArrayList<Long>()
        for (s in stamps) if (wanted.isEmpty() || s - wanted.last() >= gap * 9 / 10) wanted += s
        val frames = ArrayList<LookFrame>(wanted.size)
        for (batch in wanted.chunked(24)) {
            reader.read(batch) { pts, yuv ->
                coroutineContext.ensureActive()
                frames += LookFrame((pts - stamps.first()) / 1e6f, yuv.argb(LOOK_W, LOOK_H, reader.colorStandard, reader.fullRange))
                progress(frames.size.toFloat() / wanted.size)
            }
        }
        LookMath.read(frames.sortedBy { it.time })
    }
}
