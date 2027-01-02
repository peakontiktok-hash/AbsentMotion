package app.absentmotion.ai

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val GROW_SIDE = 900
private const val NOTHING = -2

private fun gap(a: Int, b: Int) = max(abs(((a shr 16) and 255) - ((b shr 16) and 255)), max(abs(((a shr 8) and 255) - ((b shr 8) and 255)), abs((a and 255) - (b and 255))))

private fun palette(colors: List<Int>): IntArray {
    if (colors.isEmpty()) return IntArray(0)
    val picks = ArrayList<Int>()
    picks += colors[colors.size / 2]
    while (picks.size < 6) {
        val far = colors.maxBy { c -> picks.minOf { gap(it, c) } }
        if (picks.minOf { gap(it, far) } < 26) break
        picks += far
    }
    repeat(3) {
        val sum = Array(picks.size) { IntArray(4) }
        for (c in colors) { val i = picks.indices.minBy { gap(picks[it], c) }; sum[i][0] += (c shr 16) and 255; sum[i][1] += (c shr 8) and 255; sum[i][2] += c and 255; sum[i][3]++ }
        for (i in picks.indices) if (sum[i][3] > 0) picks[i] = ((sum[i][0] / sum[i][3]) shl 16) or ((sum[i][1] / sum[i][3]) shl 8) or (sum[i][2] / sum[i][3])
        val least = max(1, colors.size / 40)
        if (sum.any { it[3] < least } && picks.size > 1) { val keep = picks.filterIndexed { i, _ -> sum[i][3] >= least }; if (keep.isNotEmpty()) { picks.clear(); picks += keep } }
    }
    return picks.toIntArray()
}

private class Heap(size: Int) {
    private var cost = FloatArray(size)
    private var item = IntArray(size)
    var count = 0
    var last = 0f
    fun add(c: Float, v: Int) {
        if (count == item.size) { cost = cost.copyOf(count * 2); item = item.copyOf(count * 2) }
        var i = count++
        while (i > 0) { val up = (i - 1) / 2; if (cost[up] <= c) break; cost[i] = cost[up]; item[i] = item[up]; i = up }
        cost[i] = c; item[i] = v
    }
    fun take(): Int {
        val out = item[0]; last = cost[0]
        val c = cost[--count]; val v = item[count]
        var i = 0
        while (true) { var k = 2 * i + 1; if (k >= count) break; if (k + 1 < count && cost[k + 1] < cost[k]) k++; if (cost[k] >= c) break; cost[i] = cost[k]; item[i] = item[k]; i = k }
        cost[i] = c; item[i] = v
        return out
    }
}

private fun eachStep(points: List<Pair<Float, Float>>, each: (Int, Int) -> Unit) {
    for (i in points.indices) {
        val (bx, by) = points[i]
        val (ax, ay) = if (i == 0) points[0] else points[i - 1]
        val n = max(1, max(abs(bx - ax), abs(by - ay)).roundToInt())
        for (k in (if (i == 0) n else 1)..n) each((ax + (bx - ax) * k / n).roundToInt(), (ay + (by - ay) * k / n).roundToInt())
    }
}

private fun grow(argb: IntArray, width: Int, height: Int, strokes: List<LimbStroke>, scale: Float): ByteArray {
    val size = width * height
    val labels = IntArray(size) { -1 }
    val owner = IntArray(size) { -1 }
    val best = FloatArray(size) { Float.MAX_VALUE }
    val marks = strokes.filter { it.smart }
    val colors = HashMap<Int, ArrayList<Int>>()
    val heap = Heap(max(1024, size / 4))
    for (stroke in marks) {
        val mark = stroke.limb?.ordinal ?: NOTHING
        val list = colors.getOrPut(mark) { ArrayList() }
        eachStep(stroke.points.map { it.first * scale to it.second * scale }) { x, y ->
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0 until width || ny !in 0 until height) continue
                val p = ny * width + nx
                if ((argb[p] ushr 24) < 40) continue
                if (best[p] != 0f) { best[p] = 0f; heap.add(0f, p) }
                owner[p] = mark
                list += argb[p] and 0xFFFFFF
            }
        }
    }
    if (colors.isEmpty()) return ByteArray(size) { -1 }
    val tables = colors.mapValues { palette(it.value) }
    val fit = tables.mapValues { (_, table) -> FloatArray(size) { p -> if (table.isEmpty()) 1f else { var d = 255; for (c in table) d = min(d, gap(c, argb[p])); min(d / 34f, 3f) } } }
    val unit = 100f / max(width, height)
    val sx = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
    val sy = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
    while (heap.count > 0) {
        val p = heap.take()
        if (labels[p] != -1 || heap.last > best[p]) continue
        labels[p] = owner[p]
        val mine = fit.getValue(owner[p])
        val x = p % width; val y = p / width
        for (k in 0 until 8) {
            val nx = x + sx[k]; val ny = y + sy[k]
            if (nx !in 0 until width || ny !in 0 until height) continue
            val q = ny * width + nx
            if (labels[q] != -1) continue
            val empty = (argb[q] ushr 24) < 40
            val jump = if (empty) 0f else min(gap(argb[p], argb[q]), 120) / 30f
            val cost = heap.last + unit * (if (k < 4) 1f else 1.414f) * (if (empty) 6f else 0.25f + mine[q] * 1.1f) + jump * 0.9f * (100f / 900f) * (if (k < 4) 1f else 1.1f)
            if (cost < best[q]) { best[q] = cost; owner[q] = owner[p]; heap.add(cost, q) }
        }
    }
    repeat(2) {
        val before = labels.copyOf()
        val counts = IntArray(Limb.entries.size + 3)
        for (y in 2 until height - 2) for (x in 2 until width - 2) {
            val p = y * width + x
            if (before[p] == before[p - 1] && before[p] == before[p + 1] && before[p] == before[p - width] && before[p] == before[p + width] || best[p] == 0f) continue
            counts.fill(0)
            for (dy in -2..2) for (dx in -2..2) counts[before[p + dy * width + dx] + 2]++
            labels[p] = counts.indices.maxBy { counts[it] } - 2
        }
    }
    return ByteArray(size) { if (labels[it] < 0 || argb[it] ushr 24 == 0) -1 else labels[it].toByte() }
}

internal fun drawnLabels(argb: IntArray, width: Int, height: Int, strokes: List<LimbStroke>, scale: Float): ByteArray {
    val side = max(width, height)
    val out = if (side <= GROW_SIDE) grow(argb, width, height, strokes, scale) else {
        val k = GROW_SIDE.toFloat() / side
        val w = max(1, (width * k).roundToInt()); val h = max(1, (height * k).roundToInt())
        val look = resample(argb, width, height, w, h)
        val rough = grow(look, w, h, strokes, scale * k)
        ByteArray(width * height) { p ->
            if (argb[p] ushr 24 == 0) -1 else {
                val fx = ((p % width) + 0.5f) * w / width - 0.5f; val fy = ((p / width) + 0.5f) * h / height - 0.5f
                val cx = fx.roundToInt(); val cy = fy.roundToInt()
                var pick = -1; var least = Float.MAX_VALUE
                for (dy in -1..1) for (dx in -1..1) {
                    val x = (cx + dx).coerceIn(0, w - 1); val y = (cy + dy).coerceIn(0, h - 1)
                    val d = gap(look[y * w + x], argb[p]) / 24f + hypot(x - fx, y - fy)
                    if (d < least) { least = d; pick = rough[y * w + x].toInt() }
                }
                pick.toByte()
            }
        }
    }
    paintLimbs(out, argb, width, height, strokes.filter { !it.smart }, scale, Limb.entries.toSet())
    return out
}

internal suspend fun cutDrawn(
    argb: IntArray, width: Int, height: Int, strokes: List<LimbStroke>,
    mend: suspend (pixels: IntArray, hole: BooleanArray) -> Unit = { pixels, hole -> fillFrom(pixels, hole, width, height) },
): List<LimbPiece> {
    val labels = drawnLabels(argb, width, height, strokes, 1f)
    val side = max(width, height)
    val kinds = Limb.entries.size
    val amount = IntArray(kinds)
    for (l in labels) if (l >= 0) amount[l.toInt()]++
    val used = Limb.entries.filter { amount[it.ordinal] > labels.size / 20000 + 12 }
    val meets = Array(kinds) { IntArray(kinds) }
    val meetX = Array(kinds) { FloatArray(kinds) }
    val meetY = Array(kinds) { FloatArray(kinds) }
    for (y in 0 until height - 1) for (x in 0 until width - 1) {
        val p = y * width + x
        val a = labels[p].toInt()
        if (a < 0) continue
        for (q in intArrayOf(p + 1, p + width)) {
            val b = labels[q].toInt()
            if (b < 0 || a == b) continue
            meets[a][b]++; meets[b][a]++
            meetX[a][b] += x.toFloat(); meetX[b][a] += x.toFloat(); meetY[a][b] += y.toFloat(); meetY[b][a] += y.toFloat()
        }
    }
    val parents = HashMap<Limb, Limb?>()
    for (limb in used) {
        var p = limb.parent
        while (p != null && p !in used) p = p.parent
        val touching = used.filter { it != limb && meets[limb.ordinal][it.ordinal] > side / 200 }
        parents[limb] = if (limb == Limb.ExtraA || limb == Limb.ExtraB) touching.filter { it != Limb.ExtraA && it != Limb.ExtraB }.maxByOrNull { meets[limb.ordinal][it.ordinal] } ?: p else p
    }
    val out = ArrayList<LimbPiece>()
    val reach = max(3, side / 14)
    for (limb in used.sortedBy { it.layer }) {
        val me = limb.ordinal
        val pixels = IntArray(argb.size) { if (labels[it].toInt() == me) argb[it] else 0 }
        val far = ByteArray(argb.size)
        val queue = IntArray(argb.size)
        var tail = 0
        for (y in 0 until height) for (x in 0 until width) {
            val p = y * width + x
            if (labels[p].toInt() != me) continue
            far[p] = 1
            val edge = x > 0 && labels[p - 1].toInt() != me || x < width - 1 && labels[p + 1].toInt() != me || y > 0 && labels[p - width].toInt() != me || y < height - 1 && labels[p + width].toInt() != me
            if (edge) queue[tail++] = p
        }
        val hole = BooleanArray(argb.size)
        val steps = IntArray(argb.size)
        var head = 0
        var holes = 0
        while (head < tail) {
            val p = queue[head++]
            if (steps[p] >= reach) continue
            val x = p % width; val y = p / width
            for (k in 0 until 4) {
                val nx = x + (if (k == 0) 1 else if (k == 1) -1 else 0); val ny = y + (if (k == 2) 1 else if (k == 3) -1 else 0)
                if (nx !in 0 until width || ny !in 0 until height) continue
                val q = ny * width + nx
                val l = labels[q].toInt()
                if (far[q] != 0.toByte() || l < 0 || Limb.entries[l].layer <= limb.layer || (argb[q] ushr 24) < 250) continue
                far[q] = 1; steps[q] = steps[p] + 1; hole[q] = true; holes++; queue[tail++] = q
            }
        }
        if (holes > 0) {
            val rim = max(1, side / 500)
            val wide = hole.copyOf()
            for (y in rim until height - rim) for (x in rim until width - rim) if (hole[y * width + x] && steps[y * width + x] == 1) for (dy in -rim..rim) for (dx in -rim..rim) { val q = (y + dy) * width + x + dx; if (labels[q].toInt() == me) wide[q] = true }
            mend(pixels, wide)
        }
        val parent = parents[limb]
        val meet = parent?.let { meets[me][it.ordinal] } ?: 0
        val spot = if (parent != null && meet > 0) meetX[me][parent.ordinal] / meet to meetY[me][parent.ordinal] / meet else {
            var sx = 0.0; var sy = 0.0; var low = 0
            for (p in labels.indices) if (labels[p].toInt() == me) { sx += p % width; sy += p / width; low = max(low, p / width) }
            (sx / amount[me]).toFloat() to (if (limb == Limb.Torso) low.toFloat() else (sy / amount[me]).toFloat())
        }
        out += LimbPiece(limb, pixels, spot.first, spot.second, parent)
    }
    return out
}
