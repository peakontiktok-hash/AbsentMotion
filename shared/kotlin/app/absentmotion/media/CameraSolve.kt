package app.absentmotion.media

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

internal class Sight(val first: Int) {
    val x = ArrayList<Float>()
    val y = ArrayList<Float>()
    val last: Int get() = first + x.size - 1
    fun has(frame: Int) = frame in first..last
}

private class Level(val w: Int, val h: Int, val v: FloatArray) {
    fun at(x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, w - 1.001f)
        val cy = y.coerceIn(0f, h - 1.001f)
        val ix = cx.toInt()
        val iy = cy.toInt()
        val fx = cx - ix
        val fy = cy - iy
        val p = iy * w + ix
        return (v[p] * (1 - fx) + v[p + 1] * fx) * (1 - fy) + (v[p + w] * (1 - fx) + v[p + w + 1] * fx) * fy
    }

    fun half(): Level {
        val nw = w / 2
        val nh = h / 2
        return Level(nw, nh, FloatArray(nw * nh) { i ->
            val x = i % nw * 2
            val y = i / nw * 2
            var s = 0f
            for (dy in -1..2) for (dx in -1..2) s += v[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)] * (if (dx == 0 || dx == 1) 3 else 1) * (if (dy == 0 || dy == 1) 3 else 1)
            s / 64f
        })
    }
}

private const val REACH = 7

internal class PointFlow(private val wanted: Int = 260) {
    val sights = ArrayList<Sight>()
    var frames = 0
        private set
    var width = 0
        private set
    var height = 0
        private set
    private var before: List<Level>? = null

    fun add(frame: LumaFrame) = add(frame.pixels, frame.width, frame.height)

    fun add(pixels: ByteArray, w: Int, h: Int) {
        width = w
        height = h
        var level = Level(w, h, FloatArray(w * h) { (pixels[it].toInt() and 255).toFloat() })
        val now = ArrayList<Level>()
        now += level
        while (now.size < 5 && min(level.w, level.h) > 48) { level = level.half(); now += level }
        val last = before
        val index = frames
        if (last != null) for (sight in sights) {
            if (sight.last != index - 1) continue
            val x = sight.x.last()
            val y = sight.y.last()
            val guess = if (sight.x.size > 1) x + (x - sight.x[sight.x.size - 2]) to y + (y - sight.y[sight.y.size - 2]) else x to y
            val to = follow(last, now, x, y, guess.first, guess.second) ?: follow(last, now, x, y, x, y) ?: continue
            val back = follow(now, last, to.first, to.second, x, y) ?: continue
            if (hypot(back.first - x, back.second - y) > 0.6f) continue
            sight.x += to.first
            sight.y += to.second
        }
        val alive = sights.count { it.last == index }
        if (alive < wanted * 4 / 5) plant(now[0], index, wanted - alive)
        before = now
        frames++
    }

    private fun plant(level: Level, index: Int, count: Int) {
        val w = level.w
        val h = level.h
        val cell = max(8, sqrt(w * h / (wanted * 1.6f)).toInt())
        val columns = w / cell + 1
        val taken = BooleanArray(columns * (h / cell + 1))
        for (s in sights) if (s.last == index) taken[(s.y.last() / cell).toInt() * columns + (s.x.last() / cell).toInt()] = true
        val found = ArrayList<Triple<Float, Int, Int>>()
        val edge = 12
        for (cy in 0..h / cell) for (cx in 0..w / cell) {
            if (cy * columns + cx >= taken.size || taken[cy * columns + cx]) continue
            var best = 0f
            var bx = -1
            var by = -1
            for (y in max(edge, cy * cell) until min(h - edge, (cy + 1) * cell) step 2) for (x in max(edge, cx * cell) until min(w - edge, (cx + 1) * cell) step 2) {
                var a = 0f
                var b = 0f
                var c = 0f
                for (dy in -3..3) for (dx in -3..3) {
                    val p = (y + dy) * w + x + dx
                    val gx = level.v[p + 1] - level.v[p - 1]
                    val gy = level.v[p + w] - level.v[p - w]
                    a += gx * gx; b += gx * gy; c += gy * gy
                }
                val low = (a + c - sqrt((a - c) * (a - c) + 4 * b * b)) / 2
                if (low > best) { best = low; bx = x; by = y }
            }
            if (bx >= 0 && best > 49 * 20f) found += Triple(best, bx, by)
        }
        found.sortByDescending { it.first }
        val floor = (found.firstOrNull()?.first ?: 0f) * 0.004f
        for ((score, x, y) in found.take(count)) if (score > floor) sights += Sight(index).apply { this.x += x.toFloat(); this.y += y.toFloat() }
    }

    private fun follow(from: List<Level>, to: List<Level>, x: Float, y: Float, gx: Float, gy: Float): Pair<Float, Float>? {
        val side = 2 * REACH + 1
        val patch = FloatArray(side * side)
        val dxs = FloatArray(side * side)
        val dys = FloatArray(side * side)
        var vx = 0f
        var vy = 0f
        val top = from.size - 1
        var startX = (gx - x) / (1 shl top)
        var startY = (gy - y) / (1 shl top)
        for (k in top downTo 0) {
            val a = from[k]
            val b = to[k]
            val scale = 1f / (1 shl k)
            val px = (x + 0.5f) * scale - 0.5f
            val py = (y + 0.5f) * scale - 0.5f
            var gxx = 0f
            var gxy = 0f
            var gyy = 0f
            for (j in -REACH..REACH) for (i in -REACH..REACH) {
                val p = (j + REACH) * side + i + REACH
                patch[p] = a.at(px + i, py + j)
                val u = (a.at(px + i + 1, py + j) - a.at(px + i - 1, py + j)) / 2
                val v = (a.at(px + i, py + j + 1) - a.at(px + i, py + j - 1)) / 2
                dxs[p] = u; dys[p] = v
                gxx += u * u; gxy += u * v; gyy += v * v
            }
            val det = gxx * gyy - gxy * gxy
            vx = startX
            vy = startY
            if (det > 1f) for (turn in 0 until 14) {
                var ex = 0f
                var ey = 0f
                var mean = 0f
                for (p in patch.indices) mean += b.at(px + vx + p % side - REACH, py + vy + p / side - REACH) - patch[p]
                mean /= patch.size
                for (p in patch.indices) {
                    val d = patch[p] + mean - b.at(px + vx + p % side - REACH, py + vy + p / side - REACH)
                    ex += d * dxs[p]; ey += d * dys[p]
                }
                val sx = (gyy * ex - gxy * ey) / det
                val sy = (gxx * ey - gxy * ex) / det
                if (!sx.isFinite() || !sy.isFinite() || abs(sx) > 30 || abs(sy) > 30) return null
                vx += sx; vy += sy
                if (sx * sx + sy * sy < 1e-4f) break
            } else if (k == 0) return null
            startX = vx * 2
            startY = vy * 2
        }
        val nx = x + vx
        val ny = y + vy
        if (nx < 4 || ny < 4 || nx > to[0].w - 5 || ny > to[0].h - 5) return null
        var off = 0f
        for (p in patch.indices) off += abs(patch[p] - to[0].at(nx + p % side - REACH, ny + p / side - REACH))
        return if (off / patch.size > 22f) null else nx to ny
    }
}

internal class Shot(val turn: DoubleArray, val move: DoubleArray) {
    fun copy() = Shot(turn.copyOf(), move.copyOf())

    fun see(p: DoubleArray, out: DoubleArray) {
        for (r in 0..2) out[r] = turn[3 * r] * p[0] + turn[3 * r + 1] * p[1] + turn[3 * r + 2] * p[2] + move[r]
    }

    val eye: DoubleArray get() = DoubleArray(3) { c -> -(turn[c] * move[0] + turn[3 + c] * move[1] + turn[6 + c] * move[2]) }

    fun moved(d: DoubleArray, at: Int = 0): Shot {
        val e = spin(d[at], d[at + 1], d[at + 2])
        val r = times(e, turn)
        val t = DoubleArray(3) { i -> e[3 * i] * move[0] + e[3 * i + 1] * move[1] + e[3 * i + 2] * move[2] + d[at + 3 + i] }
        return Shot(r, t)
    }
}

private val Still get() = Shot(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), DoubleArray(3))

private fun times(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i -> a[i / 3 * 3] * b[i % 3] + a[i / 3 * 3 + 1] * b[3 + i % 3] + a[i / 3 * 3 + 2] * b[6 + i % 3] }

private fun spin(x: Double, y: Double, z: Double): DoubleArray {
    val a = sqrt(x * x + y * y + z * z)
    if (a < 1e-12) return doubleArrayOf(1.0, -z, y, z, 1.0, -x, -y, x, 1.0)
    val c = cos(a)
    val s = sin(a) / a
    val k = (1 - c) / (a * a)
    return doubleArrayOf(c + k * x * x, k * x * y - s * z, k * x * z + s * y, k * x * y + s * z, c + k * y * y, k * y * z - s * x, k * x * z - s * y, k * y * z + s * x, c + k * z * z)
}

private fun solveSquare(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
    val n = b.size
    for (i in 0 until n) {
        var sum = a[i][i]
        for (k in 0 until i) sum -= a[i][k] * a[i][k]
        if (!(sum > 1e-18)) return null
        val d = sqrt(sum)
        a[i][i] = d
        for (j in i + 1 until n) {
            var v = a[j][i]
            val row = a[j]
            val up = a[i]
            for (k in 0 until i) v -= row[k] * up[k]
            row[i] = v / d
        }
    }
    val x = b.copyOf()
    for (i in 0 until n) { for (k in 0 until i) x[i] -= a[i][k] * x[k]; x[i] /= a[i][i] }
    for (i in n - 1 downTo 0) { for (k in i + 1 until n) x[i] -= a[k][i] * x[k]; x[i] /= a[i][i] }
    return x
}

private fun eigen(a: Array<DoubleArray>): Pair<DoubleArray, Array<DoubleArray>> {
    val n = a.size
    val v = Array(n) { i -> DoubleArray(n) { if (it == i) 1.0 else 0.0 } }
    repeat(60) {
        var off = 0.0
        for (p in 0 until n) for (q in p + 1 until n) off += a[p][q] * a[p][q]
        if (off < 1e-26) return@repeat
        for (p in 0 until n) for (q in p + 1 until n) {
            if (abs(a[p][q]) < 1e-300) continue
            val theta = (a[q][q] - a[p][p]) / (2 * a[p][q])
            val t = (if (theta >= 0) 1.0 else -1.0) / (abs(theta) + sqrt(theta * theta + 1))
            val c = 1 / sqrt(t * t + 1)
            val s = t * c
            for (k in 0 until n) { val x = a[k][p]; val y = a[k][q]; a[k][p] = c * x - s * y; a[k][q] = s * x + c * y }
            for (k in 0 until n) { val x = a[p][k]; val y = a[q][k]; a[p][k] = c * x - s * y; a[q][k] = s * x + c * y }
            for (k in 0 until n) { val x = v[k][p]; val y = v[k][q]; v[k][p] = c * x - s * y; v[k][q] = s * x + c * y }
        }
    }
    return DoubleArray(n) { a[it][it] } to v
}

private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

private fun det(m: DoubleArray) = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])

internal class SolvedPoint(val x: Double, val y: Double, val z: Double, val error: Double, val views: Int, val sight: Int)

internal class CameraPath(val focal: Double, val shots: List<Shot>, val points: List<SolvedPoint>, val error: Double, val turnsOnly: Boolean)

internal class CameraSolver(private val sights: List<Sight>, private val frames: Int, private val width: Int, private val height: Int) {
    private val cx = (width - 1) / 2.0
    private val cy = (height - 1) / 2.0

    private fun px(s: Sight, f: Int) = s.x[f - s.first] - cx
    private fun py(s: Sight, f: Int) = s.y[f - s.first] - cy

    private fun common(a: Int, b: Int) = sights.indices.filter { sights[it].has(a) && sights[it].has(b) }

    private fun turned(a: Int, b: Int, ids: List<Int>, focal: Double, from: DoubleArray = Still.turn): Pair<DoubleArray, Double> {
        var r = from
        val errors = DoubleArray(ids.size)
        for (round in 0 until 8) {
            for ((i, id) in ids.withIndex()) errors[i] = turnError(r, sights[id], a, b, focal).let { hypot(it[0], it[1]) }
            val scale = max(0.6, errors.copyOf().also { it.sort() }[errors.size / 2] * 1.5)
            val h = Array(3) { DoubleArray(3) }
            val g = DoubleArray(3)
            for ((i, id) in ids.withIndex()) {
                val s = sights[id]
                val k = 1 / (1 + (errors[i] / scale) * (errors[i] / scale))
                val w = k * k
                val v = doubleArrayOf(px(s, a), py(s, a), focal)
                val q = DoubleArray(3) { j -> r[3 * j] * v[0] + r[3 * j + 1] * v[1] + r[3 * j + 2] * v[2] }
                if (q[2] < 1) continue
                val iz = focal / q[2]
                val ex = px(s, b) - q[0] * iz
                val ey = py(s, b) - q[1] * iz
                val jx = doubleArrayOf(-q[0] * q[1] / q[2] * iz, (q[2] + q[0] * q[0] / q[2]) * iz, -q[1] * iz)
                val jy = doubleArrayOf(-(q[2] + q[1] * q[1] / q[2]) * iz, q[0] * q[1] / q[2] * iz, q[0] * iz)
                for (m in 0..2) { g[m] += w * (jx[m] * ex + jy[m] * ey); for (n in 0..2) h[m][n] += w * (jx[m] * jx[n] + jy[m] * jy[n]) }
            }
            for (m in 0..2) h[m][m] += 1e-6 * h[m][m] + 1e-9
            val d = solveSquare(h, g) ?: break
            r = times(spin(d[0], d[1], d[2]), r)
        }
        for ((i, id) in ids.withIndex()) errors[i] = turnError(r, sights[id], a, b, focal).let { hypot(it[0], it[1]) }
        errors.sort()
        return r to errors[(errors.size * 0.6).toInt().coerceAtMost(errors.size - 1)]
    }

    private fun turnError(r: DoubleArray, s: Sight, a: Int, b: Int, focal: Double): DoubleArray {
        val x = px(s, a)
        val y = py(s, a)
        val z = r[6] * x + r[7] * y + r[8] * focal
        if (z < 1) return doubleArrayOf(1e3, 1e3)
        return doubleArrayOf(px(s, b) - (r[0] * x + r[1] * y + r[2] * focal) * focal / z, py(s, b) - (r[3] * x + r[4] * y + r[5] * focal) * focal / z)
    }

    private fun essential(a: Int, b: Int, ids: List<Int>, focal: Double): Shot? {
        if (ids.size < 12) return null
        val random = Random(7)
        val limit = 1.5 / focal
        var best: DoubleArray? = null
        var most = 0
        fun fit(pick: List<Int>): DoubleArray {
            val m = Array(9) { DoubleArray(9) }
            for (id in pick) {
                val s = sights[id]
                val u = doubleArrayOf(px(s, a) / focal, py(s, a) / focal, 1.0)
                val v = doubleArrayOf(px(s, b) / focal, py(s, b) / focal, 1.0)
                val row = DoubleArray(9) { v[it / 3] * u[it % 3] }
                for (i in 0..8) for (j in 0..8) m[i][j] += row[i] * row[j]
            }
            val (values, vectors) = eigen(m)
            val low = values.indices.minBy { values[it] }
            return tidy(DoubleArray(9) { vectors[it][low] })
        }
        fun miss(e: DoubleArray, id: Int): Double {
            val s = sights[id]
            val ux = px(s, a) / focal
            val uy = py(s, a) / focal
            val vx = px(s, b) / focal
            val vy = py(s, b) / focal
            val l0 = e[0] * ux + e[1] * uy + e[2]
            val l1 = e[3] * ux + e[4] * uy + e[5]
            val l2 = e[6] * ux + e[7] * uy + e[8]
            val k0 = e[0] * vx + e[3] * vy + e[6]
            val k1 = e[1] * vx + e[4] * vy + e[7]
            val n = vx * l0 + vy * l1 + l2
            return abs(n) / sqrt(l0 * l0 + l1 * l1 + k0 * k0 + k1 * k1 + 1e-18)
        }
        repeat(260) {
            val pick = HashSet<Int>()
            while (pick.size < 8) pick += ids[random.nextInt(ids.size)]
            val e = fit(pick.toList())
            val good = ids.count { miss(e, it) < limit }
            if (good > most) { most = good; best = e }
        }
        var e = best ?: return null
        repeat(3) { ids.filter { miss(e, it) < limit * 1.3 }.takeIf { it.size >= 12 }?.let { e = fit(it) } }
        val inliers = ids.filter { miss(e, it) < limit * 1.3 }
        if (inliers.size < max(12, ids.size / 3)) return null
        return split(e).maxByOrNull { shot -> inliers.count { id -> triangulate(listOf(Triple(Still, px(sights[id], a), py(sights[id], a)), Triple(shot, px(sights[id], b), py(sights[id], b))), focal)?.let { p -> val q = DoubleArray(3); shot.see(p, q); p[2] > 0 && q[2] > 0 } == true } }
    }

    private fun svd(e: DoubleArray): Triple<DoubleArray, DoubleArray, DoubleArray> {
        val m = Array(3) { i -> DoubleArray(3) { j -> (0..2).sumOf { e[3 * it + i] * e[3 * it + j] } } }
        val (values, vectors) = eigen(m)
        val order = (0..2).sortedByDescending { values[it] }
        val v0 = DoubleArray(3) { vectors[it][order[0]] }
        val v1 = DoubleArray(3) { vectors[it][order[1]] }
        val v2 = cross(v0, v1)
        fun image(v: DoubleArray) = DoubleArray(3) { e[3 * it] * v[0] + e[3 * it + 1] * v[1] + e[3 * it + 2] * v[2] }.let { w -> val n = sqrt(w.sumOf { it * it }).coerceAtLeast(1e-15); DoubleArray(3) { w[it] / n } }
        val u0 = image(v0)
        val u1 = image(v1)
        val u2 = cross(u0, u1)
        val u = doubleArrayOf(u0[0], u1[0], u2[0], u0[1], u1[1], u2[1], u0[2], u1[2], u2[2])
        val vt = doubleArrayOf(v0[0], v0[1], v0[2], v1[0], v1[1], v1[2], v2[0], v2[1], v2[2])
        return Triple(u, DoubleArray(3) { sqrt(max(0.0, values[order[it]])) }, vt)
    }

    private fun tidy(e: DoubleArray): DoubleArray {
        val (u, _, vt) = svd(e)
        return times(times(u, doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0)), vt)
    }

    private fun split(e: DoubleArray): List<Shot> {
        val (u, _, vt) = svd(e)
        val w = doubleArrayOf(0.0, -1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)
        val wt = doubleArrayOf(0.0, 1.0, 0.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0)
        val out = ArrayList<Shot>()
        for (m in listOf(w, wt)) {
            var r = times(times(u, m), vt)
            if (det(r) < 0) r = DoubleArray(9) { -r[it] }
            for (s in listOf(1.0, -1.0)) out += Shot(r, doubleArrayOf(s * u[2], s * u[5], s * u[8]))
        }
        return out
    }

    private fun triangulate(views: List<Triple<Shot, Double, Double>>, focal: Double): DoubleArray? {
        val h = Array(3) { DoubleArray(3) }
        val g = DoubleArray(3)
        for ((shot, x, y) in views) {
            val r = shot.turn
            val t = shot.move
            for ((c, row) in listOf(x / focal to 0, y / focal to 1)) {
                val a = DoubleArray(3) { r[3 * row + it] - c * r[6 + it] }
                val n = sqrt(a.sumOf { it * it }).coerceAtLeast(1e-12)
                val b = -(t[row] - c * t[2])
                for (i in 0..2) { g[i] += a[i] * b / (n * n); for (j in 0..2) h[i][j] += a[i] * a[j] / (n * n) }
            }
        }
        for (i in 0..2) h[i][i] += 1e-12
        return solveSquare(h, g)?.takeIf { p -> p.all { it.isFinite() } }
    }

    private fun place(from: Shot, frame: Int, points: Map<Int, DoubleArray>, focal: Double): Pair<Shot, Double>? {
        val ids = points.keys.filter { sights[it].has(frame) }
        if (ids.size < 6) return null
        var shot = from
        val q = DoubleArray(3)
        fun errors(s: Shot) = DoubleArray(ids.size) { i ->
            s.see(points.getValue(ids[i]), q)
            if (q[2] < 1e-6) 1e3 else hypot(focal * q[0] / q[2] - px(sights[ids[i]], frame), focal * q[1] / q[2] - py(sights[ids[i]], frame))
        }
        fun cost(e: DoubleArray, scale: Double) = e.sumOf { v -> val k = v / scale; k * k / (1 + k * k) }
        var damp = 1e-4
        var now = errors(shot)
        for (round in 0 until 25) {
            val scale = max(1.0, now.copyOf().also { it.sort() }[now.size / 2] * 2.5)
            val h = Array(6) { DoubleArray(6) }
            val g = DoubleArray(6)
            for ((i, id) in ids.withIndex()) {
                shot.see(points.getValue(id), q)
                if (q[2] < 1e-6) continue
                val k = now[i] / scale
                val w = 1 / ((1 + k * k) * (1 + k * k))
                val (jx, jy) = slopes(q, focal)
                val ex = px(sights[id], frame) - focal * q[0] / q[2]
                val ey = py(sights[id], frame) - focal * q[1] / q[2]
                for (m in 0..5) { g[m] += w * (jx[m] * ex + jy[m] * ey); for (n in 0..5) h[m][n] += w * (jx[m] * jx[n] + jy[m] * jy[n]) }
            }
            for (m in 0..5) h[m][m] += damp * h[m][m] + 1e-12
            val d = solveSquare(h, g) ?: return null
            val next = shot.moved(d)
            val then = errors(next)
            if (cost(then, scale) <= cost(now, scale)) {
                val gain = cost(now, scale) - cost(then, scale)
                shot = next; now = then; damp = max(1e-9, damp / 5)
                if (gain < 1e-7) break
            } else { damp *= 10; if (damp > 1e6) break }
        }
        now.sort()
        return shot to now[(now.size * 0.6).toInt()]
    }

    private fun slopes(q: DoubleArray, focal: Double): Pair<DoubleArray, DoubleArray> {
        val iz = focal / q[2]
        val u = q[0] / q[2]
        val v = q[1] / q[2]
        return doubleArrayOf(-u * v * focal, focal * (1 + u * u), -v * focal, iz, 0.0, -u * iz) to doubleArrayOf(-focal * (1 + v * v), u * v * focal, u * focal, 0.0, iz, -v * iz)
    }

    private fun refine(keys: List<Int>, shots: Array<Shot?>, points: HashMap<Int, DoubleArray>, start: Double, freeFocal: Boolean, rounds: Int): Double {
        var focal = start
        val slot = HashMap<Int, Int>()
        keys.forEachIndexed { i, k -> slot[k] = i }
        val ids = points.keys.toIntArray()
        val seen = ids.map { id -> keys.filter { sights[id].has(it) }.toIntArray() }
        val size = 6 * keys.size + 1
        val q = DoubleArray(3)
        fun total(f: Double, at: (Int) -> Shot, pts: (Int) -> DoubleArray): Double {
            var sum = 0.0
            for ((i, id) in ids.withIndex()) for (k in seen[i]) {
                at(k).see(pts(i), q)
                if (q[2] < 1e-6) { sum += 9.0; continue }
                val e = hypot(f * q[0] / q[2] - px(sights[id], k), f * q[1] / q[2] - py(sights[id], k)) / 1.5
                sum += e * e / (1 + e * e)
            }
            return sum + 1e-3 * ((f - start) / start).let { it * it }
        }
        var cost = total(focal, { shots[it]!! }, { points.getValue(ids[it]) })
        var damp = 1e-3
        for (round in 0 until rounds) {
            val a = Array(size) { DoubleArray(size) }
            val b = DoubleArray(size)
            val inverses = Array(ids.size) { DoubleArray(9) }
            val pulls = Array(ids.size) { DoubleArray(3) }
            val links = arrayOfNulls<Array<DoubleArray>>(ids.size)
            for ((i, id) in ids.withIndex()) {
                val v = seen[i]
                val w = Array(v.size + 1) { DoubleArray(18) }
                val h = DoubleArray(9)
                val g = DoubleArray(3)
                for ((n, k) in v.withIndex()) {
                    val shot = shots[k]!!
                    shot.see(points.getValue(id), q)
                    if (q[2] < 1e-6) continue
                    val ex = px(sights[id], k) - focal * q[0] / q[2]
                    val ey = py(sights[id], k) - focal * q[1] / q[2]
                    val t = (ex * ex + ey * ey) / 2.25
                    val weight = 1 / ((1 + t) * (1 + t))
                    val (jx, jy) = slopes(q, focal)
                    val r = shot.turn
                    val dx = DoubleArray(3) { jx[3] * r[it] + jx[5] * r[6 + it] }
                    val dy = DoubleArray(3) { jy[4] * r[3 + it] + jy[5] * r[6 + it] }
                    val fx = q[0] / q[2]
                    val fy = q[1] / q[2]
                    val at = 6 * slot.getValue(k)
                    for (m in 0..5) {
                        b[at + m] += weight * (jx[m] * ex + jy[m] * ey)
                        for (o in 0..5) a[at + m][at + o] += weight * (jx[m] * jx[o] + jy[m] * jy[o])
                        val cross = weight * (jx[m] * fx + jy[m] * fy)
                        a[size - 1][at + m] += cross
                        a[at + m][size - 1] += cross
                        for (o in 0..2) w[n][3 * m + o] = weight * (jx[m] * dx[o] + jy[m] * dy[o])
                    }
                    a[size - 1][size - 1] += weight * (fx * fx + fy * fy)
                    b[size - 1] += weight * (fx * ex + fy * ey)
                    for (o in 0..2) {
                        w[v.size][o] += weight * (fx * dx[o] + fy * dy[o])
                        g[o] += weight * (dx[o] * ex + dy[o] * ey)
                        for (p in 0..2) h[3 * o + p] += weight * (dx[o] * dx[p] + dy[o] * dy[p])
                    }
                }
                for (o in 0..2) h[4 * o] += damp * h[4 * o] + 1e-12
                val d = det(h)
                if (abs(d) < 1e-300) continue
                val inv = doubleArrayOf(
                    (h[4] * h[8] - h[5] * h[7]) / d, (h[2] * h[7] - h[1] * h[8]) / d, (h[1] * h[5] - h[2] * h[4]) / d,
                    (h[5] * h[6] - h[3] * h[8]) / d, (h[0] * h[8] - h[2] * h[6]) / d, (h[2] * h[3] - h[0] * h[5]) / d,
                    (h[3] * h[7] - h[4] * h[6]) / d, (h[1] * h[6] - h[0] * h[7]) / d, (h[0] * h[4] - h[1] * h[3]) / d,
                )
                inverses[i] = inv
                pulls[i] = g
                links[i] = w
                val blocks = v.size + 1
                for (n in 0 until blocks) {
                    val rowsN = if (n == v.size) 1 else 6
                    val atN = if (n == v.size) size - 1 else 6 * slot.getValue(v[n])
                    for (m in 0 until rowsN) {
                        val x0 = w[n][3 * m]
                        val x1 = w[n][3 * m + 1]
                        val x2 = w[n][3 * m + 2]
                        val y0 = x0 * inv[0] + x1 * inv[3] + x2 * inv[6]
                        val y1 = x0 * inv[1] + x1 * inv[4] + x2 * inv[7]
                        val y2 = x0 * inv[2] + x1 * inv[5] + x2 * inv[8]
                        b[atN + m] -= y0 * g[0] + y1 * g[1] + y2 * g[2]
                        val row = a[atN + m]
                        for (o in 0 until blocks) {
                            val rowsO = if (o == v.size) 1 else 6
                            val atO = if (o == v.size) size - 1 else 6 * slot.getValue(v[o])
                            val wo = w[o]
                            for (p in 0 until rowsO) row[atO + p] -= y0 * wo[3 * p] + y1 * wo[3 * p + 1] + y2 * wo[3 * p + 2]
                        }
                    }
                }
            }
            for (i in 0 until size) a[i][i] += damp * abs(a[i][i]) + 1e-9
            for (i in 0..5) { for (j in 0 until size) { a[i][j] = 0.0; a[j][i] = 0.0 }; a[i][i] = 1.0; b[i] = 0.0 }
            if (!freeFocal) { for (j in 0 until size) { a[size - 1][j] = 0.0; a[j][size - 1] = 0.0 }; a[size - 1][size - 1] = 1.0; b[size - 1] = 0.0 }
            val d = solveSquare(a, b)
            if (d == null) { damp *= 10; if (damp > 1e8) break; continue }
            val nextShots = HashMap<Int, Shot>()
            for (k in keys) nextShots[k] = shots[k]!!.moved(d, 6 * slot.getValue(k))
            val nextFocal = (focal + d[size - 1]).coerceIn(start * 0.35, start * 3.0)
            val nextPoints = Array(ids.size) { i ->
                val p = points.getValue(ids[i])
                val w = links[i] ?: return@Array p
                val g = pulls[i].copyOf()
                for ((n, k) in seen[i].withIndex()) { val at = 6 * slot.getValue(k); for (m in 0..5) for (o in 0..2) g[o] -= w[n][3 * m + o] * d[at + m] }
                for (o in 0..2) g[o] -= w[seen[i].size][o] * d[size - 1]
                val inv = inverses[i]
                DoubleArray(3) { p[it] + inv[3 * it] * g[0] + inv[3 * it + 1] * g[1] + inv[3 * it + 2] * g[2] }
            }
            val then = total(nextFocal, { nextShots.getValue(it) }, { nextPoints[it] })
            if (then < cost) {
                val gain = (cost - then) / cost
                for (k in keys) shots[k] = nextShots[k]
                ids.forEachIndexed { i, id -> points[id] = nextPoints[i] }
                focal = nextFocal
                cost = then
                damp = max(1e-9, damp / 6)
                if (gain < 1e-5) break
            } else { damp *= 8; if (damp > 1e8) break }
        }
        return focal
    }

    private fun grow(shots: Array<Shot?>, points: HashMap<Int, DoubleArray>, focal: Double, all: Boolean) {
        val q = DoubleArray(3)
        for ((id, s) in sights.withIndex()) {
            if (s.x.size < 4 || !all && id in points) continue
            val known = (s.first..s.last).filter { shots[it] != null }
            if (known.size < 3) continue
            val a = shots[known.first()]!!
            val b = shots[known.last()]!!
            val use = if (known.size <= 12) known else (0 until 12).map { known[it * (known.size - 1) / 11] }
            val p = triangulate(use.map { Triple(shots[it]!!, px(s, it), py(s, it)) }, focal) ?: continue
            val ea = a.eye
            val eb = b.eye
            val va = DoubleArray(3) { p[it] - ea[it] }
            val vb = DoubleArray(3) { p[it] - eb[it] }
            val na = sqrt(va.sumOf { it * it })
            val nb = sqrt(vb.sumOf { it * it })
            val turn = sqrt(cross(va, vb).sumOf { it * it }) / (na * nb).coerceAtLeast(1e-15)
            var worst = 0.0
            for (k in use) {
                shots[k]!!.see(p, q)
                worst = max(worst, if (q[2] <= 0) 1e3 else hypot(focal * q[0] / q[2] - px(s, k), focal * q[1] / q[2] - py(s, k)))
            }
            if (worst < 3.0 && turn > 0.012) points[id] = p else if (all) points.remove(id)
        }
    }

    private class Draft(val shots: Array<Shot?>, val points: HashMap<Int, DoubleArray>, val focal: Double, val error: Double)

    private fun errorOf(shots: Array<Shot?>, points: Map<Int, DoubleArray>, focal: Double): Double {
        val q = DoubleArray(3)
        val all = ArrayList<Double>()
        for ((id, p) in points) for (f in sights[id].first..sights[id].last step 3) shots.getOrNull(f)?.let { shot ->
            shot.see(p, q)
            all += if (q[2] <= 0) 99.0 else hypot(focal * q[0] / q[2] - px(sights[id], f), focal * q[1] / q[2] - py(sights[id], f))
        }
        if (all.size < 30) return 99.0
        all.sort()
        return all[(all.size * 0.7).toInt()]
    }

    private fun draft(focal0: Double, pair: Pair<Int, Int>, last: Int, rounds: Int): Draft? {
        val (a, b) = pair
        val shot = essential(a, b, common(a, b), focal0) ?: return null
        val shots = arrayOfNulls<Shot>(frames)
        val points = HashMap<Int, DoubleArray>()
        shots[a] = Still
        shots[b] = shot
        val q = DoubleArray(3)
        for (id in common(a, b)) {
            val s = sights[id]
            val p = triangulate(listOf(Triple(shots[a]!!, px(s, a), py(s, a)), Triple(shot, px(s, b), py(s, b))), focal0) ?: continue
            shot.see(p, q)
            if (p[2] <= 0 || q[2] <= 0) continue
            if (hypot(focal0 * p[0] / p[2] - px(s, a), focal0 * p[1] / p[2] - py(s, a)) < 2.5 && hypot(focal0 * q[0] / q[2] - px(s, b), focal0 * q[1] / q[2] - py(s, b)) < 2.5) points[id] = p
        }
        if (points.size < 12) return null
        var focal = focal0
        var near = Still
        for (f in a + 1 until b) place(near, f, points, focal)?.let { if (it.second < 12) { shots[f] = it.first; near = it.first } }
        fun polish(free: Boolean, turns: Int) {
            val known = (0..last).filter { shots[it] != null }
            val keys = if (known.size <= 26) known else (0 until 26).map { known[it * (known.size - 1) / 25] }.distinct()
            focal = refine(keys, shots, points, focal, free, turns)
            for (f in 0..last) shots[f]?.let { if (f !in keys) place(it, f, points, focal)?.let { got -> shots[f] = got.first } }
        }
        polish(true, rounds)
        grow(shots, points, focal, false)
        fun extend(range: IntProgression, from: Int) {
            var prior = shots[from] ?: return
            var misses = 0
            var since = 0
            for (f in range) {
                val got = place(prior, f, points, focal)
                if (got == null || got.second > 8) { if (++misses > 6) return; continue }
                misses = 0
                shots[f] = got.first
                prior = got.first
                if (++since % 4 == 0) grow(shots, points, focal, false)
                if (since % 30 == 0) { polish(false, 5); prior = shots[f]!! }
            }
        }
        extend(b + 1..last, b)
        if (a > 0) extend(a - 1 downTo 0, a)
        repeat(2) {
            grow(shots, points, focal, true)
            if (points.size < 12) return null
            polish(true, rounds)
        }
        for (f in 0..last) if (shots[f] == null) {
            val close = (0..last).filter { shots[it] != null }.minByOrNull { abs(it - f) } ?: return null
            place(shots[close]!!, f, points, focal)?.let { if (it.second < 10) shots[f] = it.first }
        }
        return Draft(shots, points, focal, errorOf(shots, points, focal))
    }

    fun solve(progress: (Float) -> Unit = {}): CameraPath? {
        if (frames < 3 || sights.isEmpty()) return null
        val guess = width / (2 * tan(Math.toRadians(27.5)))
        val last = frames - 1
        val starts = listOf(0, last / 4, last / 2).distinct()
        val pairs = ArrayList<Triple<Int, Int, Double>>()
        for (a in starts) {
            var turn = Still.turn
            for (k in 1..24) {
                val b = a + max(1, ((last - a) * k / 24.0).roundToInt())
                if (b > last || pairs.any { it.first == a && it.second == b }) continue
                val ids = common(a, b)
                if (ids.size < 30) break
                val (r, e) = turned(a, b, ids, guess, turn)
                turn = r
                pairs += Triple(a, b, e * min(1.0, ids.size / 90.0))
            }
        }
        if (pairs.isEmpty()) return null
        var still = guess
        var reach = pairs.maxOf { it.third }
        if (reach > 1.2) {
            val far = pairs.sortedByDescending { it.third }.take(4)
            for (fov in listOf(25.0, 35.0, 45.0, 65.0, 80.0)) {
                val f = width / (2 * tan(Math.toRadians(fov / 2)))
                val most = far.maxOf { (a, b, _) -> turned(a, b, common(a, b), f, turned(a, (a + b) / 2, common(a, (a + b) / 2), f).first).second }
                if (most < reach) { reach = most; still = f }
            }
        }
        progress(0.1f)
        if (reach > 1.2) {
            val best = pairs.sortedByDescending { min(it.third, 26.0) - it.first * 1e-4 - (it.second - it.first) * 1e-4 }.take(2)
            var found: Draft? = null
            val widths = listOf(55.0, 38.0, 72.0)
            for ((n, pair) in best.withIndex()) {
                for ((i, fov) in widths.withIndex()) {
                    val got = draft(width / (2 * tan(Math.toRadians(fov / 2))), pair.first to pair.second, last, 14)
                    val full = got?.shots?.count { it != null } ?: 0
                    val now = found
                    if (got != null && full > frames * 0.9 && (now == null || got.error < now.error * 0.97)) found = got
                    progress(0.1f + 0.85f * (n * widths.size + i + 1) / (best.size * widths.size))
                    if ((found?.error ?: 9.0) < 0.35) break
                }
                if ((found?.error ?: 9.0) < 0.7) break
            }
            found?.takeIf { it.error < 4 }?.let { return finished(it) }
        }
        return spun(still)
    }

    private fun finished(d: Draft): CameraPath? {
        val shots = ArrayList<Shot>()
        for (f in 0 until frames) {
            val here = d.shots[f]
            if (here != null) { shots += here; continue }
            val near = (1 until frames).firstNotNullOfOrNull { k -> d.shots.getOrNull(f - k) ?: d.shots.getOrNull(f + k) } ?: return null
            shots += near
        }
        val base = shots[0].copy()
        val back = DoubleArray(9) { base.turn[it % 3 * 3 + it / 3] }
        val level = shots.map { s ->
            val r = times(s.turn, back)
            Shot(r, DoubleArray(3) { i -> s.move[i] - (r[3 * i] * base.move[0] + r[3 * i + 1] * base.move[1] + r[3 * i + 2] * base.move[2]) })
        }
        val q = DoubleArray(3)
        val points = d.points.mapNotNull { (id, p) ->
            val s = sights[id]
            val errors = (s.first..s.last).mapNotNull { f -> d.shots[f]?.let { shot -> shot.see(p, q); if (q[2] <= 0) 99.0 else hypot(d.focal * q[0] / q[2] - px(s, f), d.focal * q[1] / q[2] - py(s, f)) } }.sorted()
            if (errors.isEmpty()) return@mapNotNull null
            base.see(p, q)
            SolvedPoint(q[0], q[1], q[2], errors[errors.size / 2], errors.size, id)
        }.filter { it.error < 2.0 }
        return CameraPath(d.focal, level, points, d.error, false)
    }

    private fun spun(focal: Double): CameraPath? {
        val shots = ArrayList<Shot>()
        shots += Still
        var at = 0
        var base = Still.turn
        var worst = 0.0
        for (f in 1 until frames) {
            var ids = common(at, f)
            if (ids.size < 40 && f - 1 > at) { at = f - 1; base = shots[at].turn; ids = common(at, f) }
            if (ids.size < 8) return null
            val (r, e) = turned(at, f, ids, focal, times(shots[f - 1].turn, DoubleArray(9) { base[it % 3 * 3 + it / 3] }))
            worst = max(worst, e)
            shots += Shot(times(r, base), DoubleArray(3))
        }
        val points = sights.withIndex().filter { it.value.has(0) }.map { (i, s) -> SolvedPoint(px(s, 0), py(s, 0), focal, 0.0, s.x.size, i) }
        return CameraPath(focal, shots, points, worst, true)
    }
}
