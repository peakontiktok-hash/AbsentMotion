package app.absentmotion.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Clarity(
    val auto: Boolean = true, val noise: Int = 0, val compression: Int = 0, val sharpen: Int = 0, val halo: Int = 40, val original: Int = 0, val steady: Int = 60,
) {
    val code: String get() = if (auto) "clear:auto" else "clear:" + listOf(noise, compression, sharpen, halo, original, steady).joinToString(",")

    val grainWeight: Float get() = ((100 - noise) / 100f * 0.7f).coerceIn(0f, 0.7f)

    companion object {
        fun parse(code: String?): Clarity? {
            val body = code?.takeIf { it.startsWith("clear:") }?.drop(6) ?: return null
            if (body == "auto") return Clarity()
            val v = body.split(',').mapNotNull { it.toIntOrNull()?.coerceIn(0, 100) }
            return if (v.size == 6) Clarity(false, v[0], v[1], v[2], v[3], v[4], v[5]) else null
        }
    }
}

internal class ClarityLook(val noise: Float, val blocks: Float, val sharp: Float)

private const val BLOCK = 8
private const val SIDE = 16

private suspend fun inBands(height: Int, work: (Int, Int) -> Unit) {
    val bands = if (height < 64) 1 else 8
    if (bands == 1) return work(0, height)
    coroutineScope { for (k in 0 until bands) launch(Dispatchers.Default) { work(height * k / bands, height * (k + 1) / bands) } }
}

private fun light(p: Int): Float = 0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255)

private fun pack(alpha: Int, r: Float, g: Float, b: Float): Int =
    alpha or ((r + 0.5f).toInt().coerceIn(0, 255) shl 16) or ((g + 0.5f).toInt().coerceIn(0, 255) shl 8) or (b + 0.5f).toInt().coerceIn(0, 255)

internal fun lookAt(argb: IntArray, width: Int, height: Int): ClarityLook {
    if (width < 32 || height < 32) return ClarityLook(0f, 0f, 1f)
    val y = FloatArray(width * height) { light(argb[it]) }
    val rough = ArrayList<Float>()
    val step = SIDE
    for (by in 1 until (height - 2) / step) for (bx in 1 until (width - 2) / step) {
        var sum = 0f
        var mean = 0f
        for (j in 0 until step) for (i in 0 until step) {
            val p = (by * step + j) * width + bx * step + i
            sum += abs(y[p - width - 1] + y[p - width + 1] + y[p + width - 1] + y[p + width + 1] - 2 * (y[p - 1] + y[p + 1] + y[p - width] + y[p + width]) + 4 * y[p])
            mean += y[p]
        }
        mean /= step * step
        if (mean > 12f && mean < 243f) rough += sum / (step * step) * 0.2089f
    }
    rough.sort()
    val noise = if (rough.isEmpty()) 0f else rough[rough.size / 5]
    var seam = 0.0
    var inner = 0.0
    var seams = 0
    var inners = 0
    for (row in 0 until height step 3) for (x in 2 until width - 2) {
        val p = row * width + x
        val d = abs(y[p] - y[p - 1])
        if (d > 24f) continue
        val jump = d - (abs(y[p - 1] - y[p - 2]) + abs(y[p + 1] - y[p])) / 2
        if (x % BLOCK == 0) { seam += jump; seams++ } else { inner += jump; inners++ }
    }
    val blocks = if (seams == 0 || inners == 0) 0f else (seam / seams - inner / inners).toFloat().coerceAtLeast(0f)
    var fine = 0.0
    var wide = 0.0
    for (row in 4 until height - 4 step 2) for (x in 4 until width - 4 step 2) {
        val p = row * width + x
        fine += max(0f, abs(y[p + 1] - y[p - 1]) - noise * 2)
        wide += max(0f, abs(y[p + 4] - y[p - 4]) - noise * 2)
    }
    return ClarityLook(noise, blocks, if (wide < 1.0) 1f else (fine / wide * 2.2).toFloat().coerceIn(0f, 1f))
}

internal fun Clarity.settled(look: ClarityLook): Clarity = if (!auto) this else Clarity(
    false,
    noise = ((look.noise - 0.9f) * 11f).roundToInt().coerceIn(0, 85),
    compression = (look.blocks * 55f).roundToInt().coerceIn(0, 80),
    sharpen = ((1f - look.sharp) * 45f).roundToInt().coerceIn(8, 35),
    halo = 50, original = 0, steady = 70,
)

internal class ClarityWork(private val set: Clarity, private val width: Int, private val height: Int, private val scale: Int) {
    private val columns = (width + BLOCK - 1) / BLOCK
    private val rows = (height + BLOCK - 1) / BLOCK
    private var before: IntArray? = null
    private var beforeLight: Array<FloatArray>? = null
    private var shown: IntArray? = null
    private val moveX = FloatArray(columns * rows)
    private val moveY = FloatArray(columns * rows)
    private val trust = FloatArray(columns * rows)
    private var linked = false
    var cuts = 0
        private set

    suspend fun clean(argb: IntArray): IntArray {
        val eased = if (set.compression > 0) smoothSeams(argb) else argb
        val pyramid = pyramid(eased)
        val last = before
        val lastLight = beforeLight
        linked = false
        if (last != null && lastLight != null && (set.steady > 0 || set.noise > 0 || set.compression > 0)) {
            follow(lastLight, pyramid)
            linked = sameScene(lastLight[0], pyramid[0])
            if (!linked) cuts++
        }
        val damage = max(set.noise, set.compression * 3 / 4)
        val merged = if (linked && last != null && damage > 0) blendAlong(eased, last, 1, 0.4f + 0.42f * damage / 100f, 3f + damage * 0.17f) else eased
        val out = if (set.noise > 0) smoothFlat(merged, if (linked) 0.6f else 1f) else merged
        before = if (merged === argb) argb.copyOf() else merged
        beforeLight = pyramid
        return out
    }

    suspend fun finish(source: IntArray, sharp: IntArray): IntArray {
        val w = width * scale
        val h = height * scale
        var out = sharp
        val last = shown
        if (linked && last != null && set.steady > 0) out = blendAlong(out, last, scale, 0.85f * set.steady / 100f, 6f + set.steady * 0.12f)
        shown = if (set.steady > 0) out else null
        if (set.sharpen == 0 && set.halo == 0 && set.original == 0) return out
        return dress(source, out, w, h)
    }

    private suspend fun smoothSeams(argb: IntArray): IntArray {
        val reach = 3f + set.compression * 0.22f
        val pull = 0.35f + 0.5f * set.compression / 100f
        val out = argb.copyOf()
        fun pass(p: Int, step: Int) {
            val a1 = out[p - 2 * step]
            val a = out[p - step]
            val b = out[p]
            val b1 = out[p + step]
            val jump = abs(light(a) - light(b))
            if (jump < 0.5f || jump > reach || abs(light(a1) - light(a)) > reach / 2 || abs(light(b1) - light(b)) > reach / 2) return
            fun mixed(from: Int, other: Int, k: Float): Int = mixArgb(from, other, k * pull)
            out[p - step] = mixed(a, b, 0.5f)
            out[p] = mixed(b, a, 0.5f)
            out[p - 2 * step] = mixed(a1, a, 0.4f)
            out[p + step] = mixed(b1, b, 0.4f)
        }
        inBands(height) { from, to -> for (y in from until to) for (x in BLOCK until width - 1 step BLOCK) pass(y * width + x, 1) }
        inBands(width) { from, to -> for (y in BLOCK until height - 1 step BLOCK) for (x in from until to) pass(y * width + x, width) }
        return out
    }

    private suspend fun pyramid(argb: IntArray): Array<FloatArray> {
        val full = FloatArray(width * height)
        inBands(height) { from, to -> for (p in from * width until to * width) full[p] = light(argb[p]) }
        val half = shrink(full, width, height)
        return arrayOf(full, half, shrink(half, width / 2, height / 2))
    }

    private fun shrink(from: FloatArray, w: Int, h: Int): FloatArray {
        val nw = w / 2
        val nh = h / 2
        return FloatArray(nw * nh) { i ->
            val p = (i / nw * 2) * w + i % nw * 2
            (from[p] + from[p + 1] + from[p + w] + from[p + w + 1]) / 4
        }
    }

    private fun cost(now: FloatArray, last: FloatArray, w: Int, h: Int, cx: Int, cy: Int, half: Int, dx: Int, dy: Int, most: Float): Float {
        var sum = 0f
        for (y in cy - half until cy + half) {
            val at = y.coerceIn(0, h - 1) * w
            val to = (y + dy).coerceIn(0, h - 1) * w
            for (x in cx - half until cx + half) sum += abs(now[at + x.coerceIn(0, w - 1)] - last[to + (x + dx).coerceIn(0, w - 1)])
            if (sum > most) return sum
        }
        return sum
    }

    private suspend fun follow(last: Array<FloatArray>, now: Array<FloatArray>) {
        val qw = width / 4
        val qh = height / 4
        val coarseColumns = (columns + 1) / 2
        val coarseRows = (rows + 1) / 2
        val guessX = IntArray(coarseColumns * coarseRows)
        val guessY = IntArray(coarseColumns * coarseRows)
        if (qw >= 8 && qh >= 8) inBands(coarseRows) { from, to ->
            for (row in from until to) for (column in 0 until coarseColumns) {
                val cx = column * 4 + 2
                val cy = row * 4 + 2
                var best = cost(now[2], last[2], qw, qh, cx, cy, 4, 0, 0, Float.MAX_VALUE) * 0.96f - 4f
                var bx = 0
                var by = 0
                for (dy in -7..7) for (dx in -7..7) {
                    val c = cost(now[2], last[2], qw, qh, cx, cy, 4, dx, dy, best) + (abs(dx) + abs(dy)) * 0.6f
                    if (c < best) { best = c; bx = dx; by = dy }
                }
                guessX[row * coarseColumns + column] = bx * 4
                guessY[row * coarseColumns + column] = by * 4
            }
        }
        inBands(rows) { from, to ->
            for (row in from until to) for (column in 0 until columns) {
                val cx = column * BLOCK + BLOCK / 2
                val cy = row * BLOCK + BLOCK / 2
                var best = cost(now[0], last[0], width, height, cx, cy, SIDE / 2, 0, 0, Float.MAX_VALUE)
                var bx = 0
                var by = 0
                val home = (row / 2) * coarseColumns + column / 2
                fun attempt(dx: Int, dy: Int) {
                    val c = cost(now[0], last[0], width, height, cx, cy, SIDE / 2, dx, dy, best)
                    if (c < best) { best = c; bx = dx; by = dy }
                }
                for (near in intArrayOf(home, home - 1, home + 1, home - coarseColumns, home + coarseColumns)) if (near in guessX.indices) attempt(guessX[near], guessY[near])
                for (size in intArrayOf(2, 1)) repeat(2) {
                    val sx = bx
                    val sy = by
                    for (dy in -1..1) for (dx in -1..1) if (dx != 0 || dy != 0) attempt(sx + dx * size, sy + dy * size)
                }
                fun at(dx: Int, dy: Int) = cost(now[0], last[0], width, height, cx, cy, SIDE / 2, dx, dy, Float.MAX_VALUE)
                fun part(low: Float, high: Float): Float {
                    val bend = low + high - 2 * best
                    return if (bend < 1f) 0f else ((low - high) / (2 * bend)).coerceIn(-0.5f, 0.5f)
                }
                val i = row * columns + column
                moveX[i] = bx + part(at(bx - 1, by), at(bx + 1, by))
                moveY[i] = by + part(at(bx, by - 1), at(bx, by + 1))
                trust[i] = best / (SIDE * SIDE)
            }
        }
    }

    private fun sameScene(last: FloatArray, now: FloatArray): Boolean {
        var bad = 0
        var mean = 0f
        for (t in trust) { if (t > 20f) bad++; mean += t }
        var shift = 0.0
        for (p in now.indices step 7) shift += now[p] - last[p]
        return bad < trust.size * 0.45f && mean / trust.size < 18f && abs(shift / (now.size / 7)) < 30
    }

    private suspend fun blendAlong(now: IntArray, last: IntArray, k: Int, most: Float, reach: Float): IntArray {
        val w = width * k
        val h = height * k
        val out = IntArray(w * h)
        inBands(h) { from, to ->
            val rgb = FloatArray(3)
            val row = IntArray(w)
            val apart = Array(3) { FloatArray(w) }
            fun warp(y: Int, into: IntArray, off: FloatArray) {
                val sy = ((y + 0.5f) / k / BLOCK - 0.5f).coerceIn(0f, rows - 1f)
                val r0 = sy.toInt()
                val r1 = min(r0 + 1, rows - 1)
                val fy = sy - r0
                for (x in 0 until w) {
                    val sx = ((x + 0.5f) / k / BLOCK - 0.5f).coerceIn(0f, columns - 1f)
                    val c0 = sx.toInt()
                    val c1 = min(c0 + 1, columns - 1)
                    val fx = sx - c0
                    fun soft(a: FloatArray) = (a[r0 * columns + c0] * (1 - fx) + a[r0 * columns + c1] * fx) * (1 - fy) + (a[r1 * columns + c0] * (1 - fx) + a[r1 * columns + c1] * fx) * fy
                    val near = (y / k / BLOCK) * columns + x / k / BLOCK
                    val mx = soft(moveX)
                    val my = soft(moveY)
                    val split = abs(mx - moveX[near]) + abs(my - moveY[near]) > 1.5f
                    cubic(last, w, h, x + (if (split) moveX[near] else mx) * k, y + (if (split) moveY[near] else my) * k, rgb)
                    into[x] = pack(0, rgb[0], rgb[1], rgb[2])
                    val p = now[y * w + x]
                    off[x] = abs(light(p) - (0.299f * rgb[0] + 0.587f * rgb[1] + 0.114f * rgb[2])) + 0.25f * (abs(((p shr 16) and 255) - rgb[0]) + abs((p and 255) - rgb[2]))
                }
            }
            val warped = Array(3) { IntArray(w) }
            for (y in from until to) {
                if (y == from) {
                    warp(max(0, y - 1), warped[0], apart[0])
                    warp(y, warped[1], apart[1])
                } else {
                    val spare = warped[0]; warped[0] = warped[1]; warped[1] = warped[2]; warped[2] = spare
                    val gap = apart[0]; apart[0] = apart[1]; apart[1] = apart[2]; apart[2] = gap
                }
                warp(min(h - 1, y + 1), warped[2], apart[2])
                for (x in 0 until w) {
                    val l = max(0, x - 1)
                    val r = min(w - 1, x + 1)
                    val off = (apart[0][l] + apart[0][x] + apart[0][r] + apart[1][l] + 2 * apart[1][x] + apart[1][r] + apart[2][l] + apart[2][x] + apart[2][r]) / 10
                    val q = off / reach
                    val weight = most * exp(-q * q)
                    val p = now[y * w + x]
                    row[x] = if (weight < 0.01f) p else {
                        val o = warped[1][x]
                        pack(p and 0xFF000000.toInt(), mixed(p, o, 16, weight), mixed(p, o, 8, weight), mixed(p, o, 0, weight))
                    }
                }
                row.copyInto(out, y * w)
            }
        }
        return out
    }

    private fun mixed(a: Int, b: Int, shift: Int, k: Float): Float {
        val u = ((a shr shift) and 255).toFloat()
        return u + (((b shr shift) and 255) - u) * k
    }

    private fun cubic(from: IntArray, w: Int, h: Int, x: Float, y: Float, rgb: FloatArray) {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        if (fx < 0.02f && fy < 0.02f) {
            val p = from[y0.coerceIn(0, h - 1) * w + x0.coerceIn(0, w - 1)]
            rgb[0] = ((p shr 16) and 255).toFloat(); rgb[1] = ((p shr 8) and 255).toFloat(); rgb[2] = (p and 255).toFloat()
            return
        }
        var r = 0f
        var g = 0f
        var b = 0f
        for (j in -1..2) {
            val wy = spline(j - fy)
            val row = (y0 + j).coerceIn(0, h - 1) * w
            for (i in -1..2) {
                val k = wy * spline(i - fx)
                val p = from[row + (x0 + i).coerceIn(0, w - 1)]
                r += k * ((p shr 16) and 255); g += k * ((p shr 8) and 255); b += k * (p and 255)
            }
        }
        rgb[0] = r.coerceIn(0f, 255f); rgb[1] = g.coerceIn(0f, 255f); rgb[2] = b.coerceIn(0f, 255f)
    }

    private fun spline(v: Float): Float {
        val t = abs(v)
        return if (t < 1) (1.5f * t - 2.5f) * t * t + 1 else if (t < 2) ((-0.5f * t + 2.5f) * t - 4) * t + 2 else 0f
    }

    private suspend fun smoothFlat(argb: IntArray, strength: Float): IntArray {
        val reach = (3f + set.noise * 0.30f) * strength
        val table = FloatArray(1024) { exp(-(it / 2f) * (it / 2f) / (2 * reach * reach)) }
        val near = floatArrayOf(1f, 0.8f, 0.45f)
        val out = IntArray(argb.size)
        val y0 = FloatArray(argb.size)
        inBands(height) { from, to -> for (y in from until to) for (x in 0 until width) {
            var s = 0f
            for (j in -1..1) for (i in -1..1) s += light(argb[(y + j).coerceIn(0, height - 1) * width + (x + i).coerceIn(0, width - 1)])
            y0[y * width + x] = s / 9
        } }
        inBands(height) { from, to ->
            for (y in from until to) for (x in 0 until width) {
                val p = y * width + x
                var r = 0f
                var g = 0f
                var b = 0f
                var sum = 0f
                for (j in -2..2) {
                    val row = (y + j).coerceIn(0, height - 1) * width
                    for (i in -2..2) {
                        val q = row + (x + i).coerceIn(0, width - 1)
                        val k = near[abs(i)] * near[abs(j)] * table[min(1023, ((abs(y0[p] - y0[q]) * 1.6f + abs(light(argb[p]) - light(argb[q])) * 0.5f) * 2).toInt())]
                        val c = argb[q]
                        r += k * ((c shr 16) and 255); g += k * ((c shr 8) and 255); b += k * (c and 255); sum += k
                    }
                }
                out[p] = pack(argb[p] and 0xFF000000.toInt(), r / sum, g / sum, b / sum)
            }
        }
        return out
    }

    private suspend fun dress(source: IntArray, sharp: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        val edge = set.sharpen / 100f * 1.6f
        val calm = set.halo / 100f
        val keep = set.original / 100f * 0.85f
        val step = max(1, scale / 2)
        inBands(h) { from, to ->
            val rgb = FloatArray(3)
            for (y in from until to) {
                val sy = (y + 0.5f) / scale - 0.5f
                val cy = (y / scale).coerceIn(0, height - 1)
                for (x in 0 until w) {
                    val p = sharp[y * w + x]
                    val here = light(p)
                    var round = 0f
                    for (j in -1..1) for (i in -1..1) round += light(sharp[(y + j * step).coerceIn(0, h - 1) * w + (x + i * step).coerceIn(0, w - 1)]) * (2 - abs(i)) * (2 - abs(j))
                    round /= 16
                    var lowest = 255f
                    var highest = 0f
                    val cx = (x / scale).coerceIn(0, width - 1)
                    for (j in -1..1) for (i in -1..1) {
                        val l = light(source[(cy + j).coerceIn(0, height - 1) * width + (cx + i).coerceIn(0, width - 1)])
                        if (l < lowest) lowest = l
                        if (l > highest) highest = l
                    }
                    var goal = here + (here - round) * edge
                    if (calm > 0f) {
                        val room = (1 - calm) * 40f + (highest - lowest) * (0.45f - 0.35f * calm) + 2f
                        val held = goal.coerceIn(lowest - room, highest + room)
                        goal += (held - goal) * min(1f, calm * 1.6f)
                    }
                    val add = goal - here
                    var r = ((p shr 16) and 255) + add
                    var g = ((p shr 8) and 255) + add
                    var b = (p and 255) + add
                    if (keep > 0f) {
                        cubic(source, width, height, (x + 0.5f) / scale - 0.5f, sy, rgb)
                        r += (rgb[0] - r) * keep; g += (rgb[1] - g) * keep; b += (rgb[2] - b) * keep
                    }
                    out[y * w + x] = pack(p and 0xFF000000.toInt(), r, g, b)
                }
            }
        }
        return out
    }
}

internal class ClarityFrames(private val set: Clarity, private val scale: Int, private val settle: (Clarity) -> Unit, private val open: suspend () -> FrameWork) : FrameWork {
    private var work: ClarityWork? = null
    private var inner: FrameWork? = null

    override suspend fun frame(pts: Long, argb: IntArray, width: Int, height: Int, emit: suspend (Long, IntArray) -> Unit) {
        val now = work ?: ClarityWork(set.settled(lookAt(argb, width, height)).also(settle), width, height, scale).also { work = it }
        val net = inner ?: open().also { inner = it }
        val clean = now.clean(argb)
        net.frame(pts, if (clean === argb) argb.copyOf() else clean.copyOf(), width, height) { at, sharp -> emit(at, now.finish(clean, sharp)) }
    }
}
