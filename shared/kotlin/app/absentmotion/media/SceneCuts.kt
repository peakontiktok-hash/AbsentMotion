package app.absentmotion.media

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

const val CUT_W = 64
const val CUT_H = 36
private const val GRID_W = 16
private const val GRID_H = 9

class CutFrame(val time: Double, pixels: IntArray) {
    internal val bins = FloatArray(64)
    internal val grid = FloatArray(GRID_W * GRID_H)
    internal val tone = FloatArray(GRID_W * GRID_H * 3)
    internal val mean: Float

    init {
        val share = 1f / pixels.size
        var sum = 0f
        val each = pixels.size / grid.size.toFloat()
        for (y in 0 until CUT_H) for (x in 0 until CUT_W) {
            val p = pixels[y * CUT_W + x]
            val r = (p shr 16) and 255
            val g = (p shr 8) and 255
            val b = p and 255
            bins[(r shr 6 shl 4) or (g shr 6 shl 2) or (b shr 6)] += share
            val l = (r * 0.2126f + g * 0.7152f + b * 0.0722f) / 255f
            val at = (y * GRID_H / CUT_H) * GRID_W + x * GRID_W / CUT_W
            grid[at] += l / each
            tone[at * 3] += r / 255f / each
            tone[at * 3 + 1] += g / 255f / each
            tone[at * 3 + 2] += b / 255f / each
            sum += l
        }
        mean = sum * share
    }
}

class SceneCut(val time: Double, val soft: Boolean, val strength: Float)

object SceneCuts {
    private fun colors(a: CutFrame, b: CutFrame): Float { var s = 0f; for (i in a.bins.indices) s += abs(a.bins[i] - b.bins[i]); return s / 2 }

    private fun places(a: CutFrame, b: CutFrame): Float {
        var best = Float.MAX_VALUE
        val lift = a.mean - b.mean
        for (dy in -1..1) for (dx in -2..2) {
            var s = 0f
            var n = 0
            for (y in max(0, dy) until min(GRID_H, GRID_H + dy)) for (x in max(0, dx) until min(GRID_W, GRID_W + dx)) { s += abs(a.grid[y * GRID_W + x] - b.grid[(y - dy) * GRID_W + x - dx] - lift * 0.7f); n++ }
            best = min(best, s / n)
        }
        return best
    }

    internal fun gap(a: CutFrame, b: CutFrame): Float = min(1f, colors(a, b) * 0.55f + places(a, b) * 2.4f)

    fun find(frames: List<CutFrame>, sensitivity: Float = 0.5f, soft: Boolean = true, shortest: Double = 0.2): List<SceneCut> {
        if (frames.size < 3) return emptyList()
        val s = sensitivity.coerceIn(0f, 1f)
        val least = 0.46f - 0.3f * s
        val times = 4.2f - 2.4f * s
        val steps = FloatArray(frames.size - 1) { gap(frames[it], frames[it + 1]) }
        val out = ArrayList<SceneCut>()
        for (i in steps.indices) {
            val now = steps[i]
            if (now < least) continue
            val around = (max(0, i - 8)..min(steps.lastIndex, i + 8)).filter { it != i }.map { steps[it] }.sorted()
            val usual = around.getOrElse(around.size / 2) { 0f }
            if (now < usual * times + 0.04f) continue
            if (i > 0 && steps[i - 1] > now || i < steps.lastIndex && steps[i + 1] >= now && steps[i + 1] > least) { if (around.maxOrNull()!! > now) continue }
            val before = frames[i]
            val back = (i + 2..min(frames.lastIndex, i + 7)).any { gap(before, frames[it]) < now * 0.45f }
            val wasFlash = (max(0, i - 6) until i).any { gap(frames[it], frames[i + 1]) < now * 0.4f }
            if (back || wasFlash) continue
            out += SceneCut(frames[i + 1].time, false, now)
        }
        if (soft) fades(frames, steps, least, out)
        val kept = ArrayList<SceneCut>()
        for (cut in out.sortedBy { it.time }) {
            val last = kept.lastOrNull()
            if (last != null && cut.time - last.time < shortest) { if (cut.strength > last.strength) kept[kept.lastIndex] = cut } else kept += cut
        }
        return kept.filter { it.time - frames.first().time >= shortest / 2 && frames.last().time - it.time >= shortest / 2 }
    }

    private fun fades(frames: List<CutFrame>, steps: FloatArray, least: Float, out: MutableList<SceneCut>) {
        val rate = (frames.size - 1) / (frames.last().time - frames.first().time).coerceAtLeast(0.01)
        for (half in listOf(0.2, 0.4, 0.7)) {
            val w = (half * rate).toInt()
            if (w < 2 || frames.size < 2 * w + 1) continue
            val wide = FloatArray(frames.size) { i -> if (i < w || i + w > frames.lastIndex) 0f else gap(frames[i - w], frames[i + w]) }
            for (i in w..frames.lastIndex - w) {
                val now = wide[i]
                if (now < least + 0.1f || (i - w..i + w).any { it in wide.indices && (wide[it] > now || wide[it] == now && it < i) }) continue
                if (out.any { abs(it.time - frames[i].time) < half + 0.15 }) continue
                if ((i - w until i + w).any { steps[it] > now * 0.6f }) continue
                val a = frames[i - w].tone
                val b = frames[i + w].tone
                val m = frames[i].tone
                var miss = 0f
                var size = 0f
                for (k in a.indices) { miss += abs(m[k] - (a[k] + b[k]) / 2); size += abs(a[k] - b[k]) }
                if (size <= 0f || miss / size > 0.34f) continue
                out += SceneCut(frames[i].time, true, now)
            }
        }
    }
}
