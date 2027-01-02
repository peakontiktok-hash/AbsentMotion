package app.absentmotion.ai

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Joint { Crown, Neck, ShoulderL, ElbowL, WristL, HandL, ShoulderR, ElbowR, WristR, HandR, HipL, KneeL, AnkleL, ToeL, HipR, KneeR, AnkleR, ToeR }

enum class Limb(val from: Joint?, val to: Joint?, val parent: Limb?, val layer: Int) {
    Torso(null, null, null, 4),
    Head(Joint.Neck, Joint.Crown, Torso, 5),
    ThighL(Joint.HipL, Joint.KneeL, Torso, 3), ShinL(Joint.KneeL, Joint.AnkleL, ThighL, 2), FootL(Joint.AnkleL, Joint.ToeL, ShinL, 1),
    ThighR(Joint.HipR, Joint.KneeR, Torso, 3), ShinR(Joint.KneeR, Joint.AnkleR, ThighR, 2), FootR(Joint.AnkleR, Joint.ToeR, ShinR, 1),
    UpperArmL(Joint.ShoulderL, Joint.ElbowL, Torso, 6), ForearmL(Joint.ElbowL, Joint.WristL, UpperArmL, 7), HandL(Joint.WristL, Joint.HandL, ForearmL, 8),
    UpperArmR(Joint.ShoulderR, Joint.ElbowR, Torso, 6), ForearmR(Joint.ElbowR, Joint.WristR, UpperArmR, 7), HandR(Joint.WristR, Joint.HandR, ForearmR, 8),
    FrontHair(null, null, Head, 9), BackHair(null, null, Head, 0), ExtraA(null, null, Torso, 10), ExtraB(null, null, Torso, 11);

    val drawn: Boolean get() = this >= FrontHair
    val tip: Boolean get() = this == HandL || this == HandR || this == FootL || this == FootR
}

internal val Bones: List<Pair<Joint, Joint>> = Limb.entries.mapNotNull { limb -> limb.from?.let { it to limb.to!! } } +
    listOf(Joint.Neck to Joint.ShoulderL, Joint.Neck to Joint.ShoulderR, Joint.ShoulderL to Joint.HipL, Joint.ShoulderR to Joint.HipR, Joint.HipL to Joint.HipR)

typealias Pose = Map<Joint, Pair<Float, Float>>

internal class LimbPiece(val limb: Limb, val pixels: IntArray, val pivotX: Float, val pivotY: Float, val on: Limb? = null)

private const val INK = 110

internal fun guessPose(argb: IntArray, width: Int, height: Int): Pose {
    fun ink(x: Int, y: Int) = (argb[y * width + x] ushr 24) > INK
    var x0 = width
    var x1 = -1
    var y0 = height
    var y1 = -1
    for (y in 0 until height) for (x in 0 until width) if (ink(x, y)) {
        if (x < x0) x0 = x
        if (x > x1) x1 = x
        if (y < y0) y0 = y
        if (y > y1) y1 = y
    }
    if (x1 < x0) { x0 = 0; x1 = width - 1; y0 = 0; y1 = height - 1 }
    val tall = (y1 - y0 + 1).toFloat()
    fun rowMiddle(part: Float): Float {
        val y = (y0 + tall * part).toInt().coerceIn(0, height - 1)
        var sum = 0f
        var n = 0
        for (x in x0..x1) if (ink(x, y)) { sum += x; n++ }
        return if (n == 0) (x0 + x1) / 2f else sum / n
    }
    fun spanAt(part: Float, near: Float): Pair<Float, Float> {
        val y = (y0 + tall * part).toInt().coerceIn(0, height - 1)
        val c = near.roundToInt().coerceIn(0, width - 1)
        if (!ink(c, y)) return near - tall * 0.08f to near + tall * 0.08f
        var l = c
        var r = c
        while (l > 0 && ink(l - 1, y)) l--
        while (r < width - 1 && ink(r + 1, y)) r++
        return l.toFloat() to r.toFloat()
    }
    val middle = rowMiddle(0.35f).let { m -> (m + rowMiddle(0.08f) + rowMiddle(0.48f)) / 3f }
    var neckAt = 0.16f
    var slim = Float.MAX_VALUE
    for (k in 8..30) {
        val part = k / 100f
        val (l, r) = spanAt(part, middle)
        if (r - l < slim * 0.98f) { slim = r - l; neckAt = part }
    }
    neckAt = neckAt.coerceIn(0.1f, 0.28f)
    val (bodyL, bodyR) = spanAt(0.42f, middle)
    val half = ((bodyR - bodyL) / 2f).coerceIn(tall * 0.05f, tall * 0.16f)
    val shoulderY = y0 + tall * (neckAt + 0.055f)
    val hipY = y0 + tall * 0.53f
    fun foot(left: Boolean): Pair<Float, Float> {
        for (y in y1 downTo y0) {
            var sum = 0f
            var n = 0
            for (x in x0..x1) if ((x < middle) == left && ink(x, y)) { sum += x; n++ }
            if (n > 2) return sum / n to y.toFloat()
        }
        return middle + (if (left) -half else half) * 0.6f to y1.toFloat()
    }
    fun hand(left: Boolean): Pair<Float, Float> {
        val low = (y0 + tall * 0.72f).toInt()
        val side = middle + (if (left) -half else half) * 1.15f
        var best = side to y0 + tall * 0.52f
        var far = 0f
        val sx = middle + (if (left) -half else half) * 0.8f
        for (y in y0 until min(low, height)) for (x in x0..x1) if (ink(x, y) && (if (left) x < side else x > side)) {
            val d = hypot(x - sx, y - shoulderY)
            if (d > far) { far = d; best = x.toFloat() to y.toFloat() }
        }
        return best
    }
    val reach = edgeReach(argb, width, height)
    fun follow(from: Pair<Float, Float>, to: Pair<Float, Float>): (Float) -> Pair<Float, Float> {
        val straight = { k: Float -> from.first + (to.first - from.first) * k to from.second + (to.second - from.second) * k }
        val start = to.second.roundToInt().coerceIn(0, height - 1) * width + to.first.roundToInt().coerceIn(0, width - 1)
        val goalX = from.first.roundToInt().coerceIn(0, width - 1)
        val goalY = from.second.roundToInt().coerceIn(0, height - 1)
        val cost = FloatArray(width * height) { Float.MAX_VALUE }
        val back = IntArray(width * height) { -1 }
        val queue = Queue(256)
        cost[start] = 0f
        queue.add(0f, start)
        while (queue.count > 0) {
            val p = queue.take()
            val c = queue.lastCost
            if (c > cost[p]) continue
            val x = p % width
            val y = p / width
            if (x == goalX && y == goalY) break
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (dx == 0 && dy == 0 || nx !in 0 until width || ny !in 0 until height) continue
                val q = ny * width + nx
                val next = c + (if (dx != 0 && dy != 0) 1.414f else 1f) * (if (reach[q] <= 0f) 40f else 1f + tall * 0.05f / reach[q])
                if (next < cost[q]) { cost[q] = next; back[q] = p; queue.add(next, q) }
            }
        }
        val path = ArrayList<Int>()
        var p = goalY * width + goalX
        if (back[p] < 0) return straight
        while (p >= 0) { path += p; if (p == start) break; p = back[p] }
        return { k -> path[(k * (path.size - 1)).roundToInt().coerceIn(0, path.size - 1)].let { it % width.toFloat() to (it / width).toFloat() } }
    }
    val pose = HashMap<Joint, Pair<Float, Float>>()
    pose[Joint.Crown] = middle to y0 + tall * 0.01f
    pose[Joint.Neck] = middle to y0 + tall * neckAt
    for (left in listOf(true, false)) {
        val way = if (left) -1f else 1f
        val shoulder = middle + way * half * 0.85f to shoulderY
        val tip = hand(left)
        val hip = middle + way * half * 0.5f to hipY
        val sole = foot(left)
        val arm = follow(shoulder, tip)
        val leg = follow(hip, sole)
        pose[if (left) Joint.ShoulderL else Joint.ShoulderR] = shoulder
        pose[if (left) Joint.ElbowL else Joint.ElbowR] = arm(0.45f)
        pose[if (left) Joint.WristL else Joint.WristR] = arm(0.84f)
        pose[if (left) Joint.HandL else Joint.HandR] = arm(0.99f)
        pose[if (left) Joint.HipL else Joint.HipR] = hip
        pose[if (left) Joint.KneeL else Joint.KneeR] = leg(0.48f)
        pose[if (left) Joint.AnkleL else Joint.AnkleR] = leg(0.91f)
        pose[if (left) Joint.ToeL else Joint.ToeR] = sole.first + way * tall * 0.02f to sole.second - tall * 0.008f
    }
    return pose
}

private class Queue(size: Int) {
    private var cost = FloatArray(max(64, size))
    private var item = IntArray(max(64, size))
    var count = 0
        private set

    fun add(c: Float, v: Int) {
        if (count == item.size) { cost = cost.copyOf(count * 2); item = item.copyOf(count * 2) }
        var i = count++
        while (i > 0) {
            val up = (i - 1) / 2
            if (cost[up] <= c) break
            cost[i] = cost[up]; item[i] = item[up]; i = up
        }
        cost[i] = c; item[i] = v
    }

    var lastCost = 0f

    fun take(): Int {
        val out = item[0]
        lastCost = cost[0]
        val c = cost[--count]
        val v = item[count]
        var i = 0
        while (true) {
            var k = 2 * i + 1
            if (k >= count) break
            if (k + 1 < count && cost[k + 1] < cost[k]) k++
            if (cost[k] >= c) break
            cost[i] = cost[k]; item[i] = item[k]; i = k
        }
        cost[i] = c; item[i] = v
        return out
    }
}

internal fun edgeReach(argb: IntArray, width: Int, height: Int): FloatArray {
    val d = FloatArray(width * height) { if ((argb[it] ushr 24) > INK) 1e6f else 0f }
    for (y in 0 until height) for (x in 0 until width) {
        val p = y * width + x
        if (d[p] == 0f) continue
        var v = min(d[p], min(min(x, width - 1 - x), min(y, height - 1 - y)) + 1f)
        if (x > 0) v = min(v, d[p - 1] + 1f)
        if (y > 0) { v = min(v, d[p - width] + 1f); if (x > 0) v = min(v, d[p - width - 1] + 1.414f); if (x < width - 1) v = min(v, d[p - width + 1] + 1.414f) }
        d[p] = v
    }
    for (y in height - 1 downTo 0) for (x in width - 1 downTo 0) {
        val p = y * width + x
        var v = d[p]
        if (v == 0f) continue
        if (x < width - 1) v = min(v, d[p + 1] + 1f)
        if (y < height - 1) { v = min(v, d[p + width] + 1f); if (x < width - 1) v = min(v, d[p + width + 1] + 1.414f); if (x > 0) v = min(v, d[p + width - 1] + 1.414f) }
        d[p] = v
    }
    return d
}

private fun along(ax: Float, ay: Float, bx: Float, by: Float, each: (Int, Int) -> Unit) {
    val n = max(1, (max(abs(bx - ax), abs(by - ay)) * 1.5f).toInt())
    for (i in 0..n) each((ax + (bx - ax) * i / n).roundToInt(), (ay + (by - ay) * i / n).roundToInt())
}

internal class LimbStroke(val limb: Limb?, val radius: Float, val smart: Boolean, val points: List<Pair<Float, Float>>)

internal fun paintLimbs(labels: ByteArray, argb: IntArray, width: Int, height: Int, strokes: List<LimbStroke>, scale: Float, parts: Set<Limb>) {
    for (stroke in strokes) {
        val limb = stroke.limb
        if (limb != null && limb != Limb.Torso && limb !in parts) continue
        val mark = (limb?.ordinal ?: -1).toByte()
        val radius = max(stroke.radius * scale, 0.7f)
        val reached = BooleanArray(labels.size)
        val queue = IntArray(labels.size)
        fun near(a: Int, b: Int) = max(abs(((a shr 16) and 255) - ((b shr 16) and 255)), max(abs(((a shr 8) and 255) - ((b shr 8) and 255)), abs((a and 255) - (b and 255)))) < 42
        fun dab(cx: Float, cy: Float) {
            val x0 = max(0, (cx - radius).toInt()); val x1 = min(width - 1, (cx + radius).toInt() + 1)
            val y0 = max(0, (cy - radius).toInt()); val y1 = min(height - 1, (cy + radius).toInt() + 1)
            if (!stroke.smart) { for (y in y0..y1) for (x in x0..x1) if (hypot(x - cx, y - cy) <= radius && (argb[y * width + x] ushr 24) > 0) labels[y * width + x] = mark; return }
            val sx = cx.roundToInt(); val sy = cy.roundToInt()
            if (sx !in 0 until width || sy !in 0 until height) return
            val start = sy * width + sx
            if ((argb[start] ushr 24) == 0) return
            val core = radius * 0.3f
            var head = 0; var tail = 0
            queue[tail++] = start
            reached[start] = true
            while (head < tail) {
                val p = queue[head++]
                labels[p] = mark
                val x = p % width; val y = p / width
                for (k in 0 until 4) {
                    val nx = x + (if (k == 0) 1 else if (k == 1) -1 else 0); val ny = y + (if (k == 2) 1 else if (k == 3) -1 else 0)
                    if (nx !in x0..x1 || ny !in y0..y1) continue
                    val q = ny * width + nx
                    val far = hypot(nx - cx, ny - cy)
                    if (reached[q] || far > radius || (argb[q] ushr 24) == 0 || far > core && !near(argb[q], argb[p])) continue
                    reached[q] = true
                    queue[tail++] = q
                }
            }
            for (i in 0 until tail) reached[queue[i]] = false
        }
        val step = max(radius * 0.35f, 0.7f)
        var last: Pair<Float, Float>? = null
        for (raw in stroke.points) {
            val now = raw.first * scale to raw.second * scale
            val from = last ?: now
            val n = max(1, (hypot(now.first - from.first, now.second - from.second) / step).toInt())
            for (i in (if (last == null) n else 1)..n) dab(from.first + (now.first - from.first) * i / n, from.second + (now.second - from.second) * i / n)
            last = now
        }
    }
}

internal fun limbLabels(argb: IntArray, width: Int, height: Int, pose: Pose, parts: Set<Limb>): ByteArray {
    val labels = ByteArray(width * height) { -1 }
    val best = FloatArray(width * height) { Float.MAX_VALUE }
    val reach = edgeReach(argb, width, height)
    val queue = Queue(width * height / 8)
    val owner = ByteArray(width * height) { -1 }
    fun joint(j: Joint) = pose.getValue(j)
    val chest = joint(Joint.ShoulderL).let { l -> joint(Joint.ShoulderR).let { r -> hypot(l.first - r.first, l.second - r.second) } } / 2f
    val hips = joint(Joint.HipL).let { l -> joint(Joint.HipR).let { r -> hypot(l.first - r.first, l.second - r.second) } } / 2f
    val thick = FloatArray(Limb.entries.size)
    for (limb in Limb.entries) {
        val from = limb.from?.let(::joint)
        val to = limb.to?.let(::joint)
        if (from == null || to == null) { thick[limb.ordinal] = max(chest * 0.45f, 2f); continue }
        val found = ArrayList<Float>()
        along(from.first + (to.first - from.first) * 0.25f, from.second + (to.second - from.second) * 0.25f, from.first + (to.first - from.first) * 0.85f, from.second + (to.second - from.second) * 0.85f) { x, y ->
            if (x in 0 until width && y in 0 until height) reach[y * width + x].let { if (it > 0f) found += it }
        }
        found.sort()
        val most = when (limb) {
            Limb.Head -> chest * 1.5f
            Limb.ThighL, Limb.ThighR -> max(hips * 1.1f, chest * 0.45f)
            else -> chest * 0.5f
        }
        thick[limb.ordinal] = (if (found.isEmpty()) most * 0.6f else found[found.size / 2]).coerceIn(max(2f, chest * 0.12f), max(most, 3f))
    }
    fun home(limb: Limb): Limb {
        var l = limb
        while (l !in parts) l = l.parent ?: return Limb.Torso
        return l
    }
    fun seed(x: Int, y: Int, limb: Limb, cost: Float = 0f) {
        if (x !in 0 until width || y !in 0 until height) return
        val p = y * width + x
        if ((argb[p] ushr 24) <= INK || best[p] <= cost) return
        best[p] = cost
        owner[p] = limb.ordinal.toByte()
        queue.add(cost, p)
    }
    val body = listOf(Joint.Neck, Joint.ShoulderR, Joint.HipR, Joint.HipL, Joint.ShoulderL).map(::joint)
    val mx = body.sumOf { it.first.toDouble() }.toFloat() / body.size
    val my = body.sumOf { it.second.toDouble() }.toFloat() / body.size
    val quad = body.map { mx + (it.first - mx) * 0.55f to my + (it.second - my) * 0.97f }
    for (limb in Limb.entries) {
        val from = limb.from?.let(::joint) ?: continue
        val to = joint(limb.to!!)
        val skip = if (limb.parent == Limb.Torso) 0.12f else 0.04f
        along(from.first + (to.first - from.first) * skip, from.second + (to.second - from.second) * skip, to.first + (from.first - to.first) * (if (limb.tip) 0f else 0.04f), to.second + (from.second - to.second) * (if (limb.tip) 0f else 0.04f)) { x, y -> seed(x, y, limb) }
    }
    val low = quad.minOf { it.second }.toInt().coerceIn(0, height - 1)
    val high = quad.maxOf { it.second }.toInt().coerceIn(0, height - 1)
    val arms = Limb.entries.filter { it.layer > Limb.Head.layer && !it.drawn }
    fun off(limb: Limb, x: Int, y: Int): Float {
        val a = joint(limb.from!!)
        val b = joint(limb.to!!)
        val dx = b.first - a.first
        val dy = b.second - a.second
        val k = (((x - a.first) * dx + (y - a.second) * dy) / (dx * dx + dy * dy).coerceAtLeast(1e-3f)).coerceIn(0f, 1f)
        return hypot(x - a.first - dx * k, y - a.second - dy * k) / (min(thick[limb.ordinal], chest * 0.34f))
    }
    fun nearArm(x: Int, y: Int) = arms.any { off(it, x, y) < 1.5f }
    val inside = BooleanArray(width * height)
    for (side in listOf(Joint.ShoulderL, Joint.ShoulderR)) {
        val a = joint(Joint.Neck)
        val b = joint(side)
        along(a.first, a.second + (b.second - a.second) * 0.6f, a.first + (b.first - a.first) * 0.72f, a.second + (b.second - a.second) * 0.6f) { x, y -> seed(x, y, Limb.Torso) }
    }
    for (y in low..high) {
        val cuts = quad.indices.mapNotNull { i ->
            val a = quad[i]
            val b = quad[(i + 1) % quad.size]
            if ((a.second <= y) == (b.second <= y)) null else a.first + (b.first - a.first) * (y - a.second) / (b.second - a.second)
        }.sorted()
        if (cuts.size >= 2) for (x in cuts.first().toInt()..cuts.last().toInt()) if (x in 0 until width) {
            inside[y * width + x] = true
            if (owner[y * width + x] < 0 && !nearArm(x, y)) seed(x, y, Limb.Torso, 0.001f)
        }
    }
    val stepX = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
    val stepY = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
    fun shade(p: Int, s: Int) = (argb[p] shr s) and 255
    while (queue.count > 0) {
        val p = queue.take()
        val c = queue.lastCost
        if (c > best[p] || labels[p] >= 0) continue
        labels[p] = owner[p]
        val x = p % width
        val y = p / width
        val t = thick[owner[p].toInt()]
        for (k in 0 until 8) {
            val nx = x + stepX[k]
            val ny = y + stepY[k]
            if (nx !in 0 until width || ny !in 0 until height) continue
            val q = ny * width + nx
            if (labels[q] >= 0 || (argb[q] ushr 24) == 0) continue
            if (inside[q] && owner[p] >= Limb.UpperArmL.ordinal && off(Limb.entries[owner[p].toInt()], nx, ny) > 1.9f) continue
            val jump = (abs(shade(p, 16) - shade(q, 16)) + abs(shade(p, 8) - shade(q, 8)) + abs(shade(p, 0) - shade(q, 0))) / 3f
            val next = c + (if (k < 4) 1f else 1.414f) * (1f + min(jump, 90f) * 0.11f) / t
            if (next < best[q]) { best[q] = next; owner[q] = owner[p]; queue.add(next, q) }
        }
    }
    for (limb in Limb.entries.filter { !it.drawn }) {
        val parent = limb.parent?.takeIf { it != Limb.Torso } ?: continue
        val (ax, ay) = joint(parent.from!!)
        val (jx, jy) = joint(limb.from!!)
        val (bx, by) = joint(limb.to!!)
        val a = hypot(jx - ax, jy - ay).coerceAtLeast(1e-3f)
        val b = hypot(bx - jx, by - jy).coerceAtLeast(1e-3f)
        val nx = (jx - ax) / a + (bx - jx) / b
        val ny = (jy - ay) / a + (by - jy) / b
        if (hypot(nx, ny) < 0.25f) continue
        val near = max(a, b) * 1.1f
        for (y in 0 until height) for (x in 0 until width) {
            val q = y * width + x
            val l = labels[q].toInt()
            if (l != limb.ordinal && l != parent.ordinal || hypot(x - jx, y - jy) > near) continue
            labels[q] = (if ((x - jx) * nx + (y - jy) * ny > 0f) limb else parent).ordinal.toByte()
        }
    }
    for (p in labels.indices) if (labels[p] >= 0) labels[p] = home(Limb.entries[labels[p].toInt()]).ordinal.toByte()
    return labels
}

internal fun fillFrom(pixels: IntArray, hole: BooleanArray, width: Int, height: Int) {
    val levels = ArrayList<Triple<FloatArray, Int, Int>>()
    var w = width
    var h = height
    var now = FloatArray(w * h * 4)
    for (p in pixels.indices) if (!hole[p] && (pixels[p] ushr 24) > 200) {
        now[p * 4] = ((pixels[p] shr 16) and 255).toFloat(); now[p * 4 + 1] = ((pixels[p] shr 8) and 255).toFloat(); now[p * 4 + 2] = (pixels[p] and 255).toFloat(); now[p * 4 + 3] = 1f
    }
    levels += Triple(now, w, h)
    while (w > 1 || h > 1) {
        val nw = (w + 1) / 2
        val nh = (h + 1) / 2
        val next = FloatArray(nw * nh * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val a = now[(y * w + x) * 4 + 3]
            if (a <= 0f) continue
            val q = ((y / 2) * nw + x / 2) * 4
            for (c in 0..2) next[q + c] += now[(y * w + x) * 4 + c] * a
            next[q + 3] += a
        }
        for (i in 0 until nw * nh) if (next[i * 4 + 3] > 0f) { for (c in 0..2) next[i * 4 + c] /= next[i * 4 + 3]; next[i * 4 + 3] = min(1f, next[i * 4 + 3]) }
        levels += Triple(next, nw, nh)
        now = next; w = nw; h = nh
    }
    for (k in levels.size - 2 downTo 0) {
        val (fine, fw, fh) = levels[k]
        val (wide, ww, wh) = levels[k + 1]
        for (y in 0 until fh) for (x in 0 until fw) {
            val i = (y * fw + x) * 4
            val have = fine[i + 3]
            if (have >= 1f) continue
            val sx = (x - 0.5f) / 2f
            val sy = (y - 0.5f) / 2f
            val cx = sx.coerceIn(0f, ww - 1f).toInt()
            val cy = sy.coerceIn(0f, wh - 1f).toInt()
            val fx = (sx - cx).coerceIn(0f, 1f)
            val fy = (sy - cy).coerceIn(0f, 1f)
            val dx = min(cx + 1, ww - 1)
            val dy = min(cy + 1, wh - 1)
            for (c in 0..2) {
                val v = (wide[(cy * ww + cx) * 4 + c] * (1 - fx) + wide[(cy * ww + dx) * 4 + c] * fx) * (1 - fy) + (wide[(dy * ww + cx) * 4 + c] * (1 - fx) + wide[(dy * ww + dx) * 4 + c] * fx) * fy
                fine[i + c] = fine[i + c] * have + v * (1 - have)
            }
            fine[i + 3] = 1f
        }
    }
    val done = levels[0].first
    for (p in pixels.indices) if (hole[p]) pixels[p] = (255 shl 24) or (done[p * 4].roundToInt().coerceIn(0, 255) shl 16) or (done[p * 4 + 1].roundToInt().coerceIn(0, 255) shl 8) or done[p * 4 + 2].roundToInt().coerceIn(0, 255)
}

internal suspend fun cutLimbs(
    argb: IntArray, width: Int, height: Int, pose: Pose, parts: Set<Limb>, overlap: Float = 1f, strokes: List<LimbStroke> = emptyList(),
    mend: suspend (pixels: IntArray, hole: BooleanArray) -> Unit = { pixels, hole -> fillFrom(pixels, hole, width, height) },
): List<LimbPiece> {
    val labels = limbLabels(argb, width, height, pose, parts).also { paintLimbs(it, argb, width, height, strokes, 1f, parts) }
    val reach = edgeReach(argb, width, height)
    val used = Limb.entries.filter { limb -> (limb in parts || limb == Limb.Torso) && labels.any { it.toInt() == limb.ordinal } }
    val chest = hypot(pose.getValue(Joint.ShoulderL).first - pose.getValue(Joint.ShoulderR).first, pose.getValue(Joint.ShoulderL).second - pose.getValue(Joint.ShoulderR).second) / 2f
    val belongs = used.associateWith { limb -> BooleanArray(labels.size) { labels[it].toInt() == limb.ordinal } }
    fun parentOf(limb: Limb): Limb? { var p = limb.parent; while (p != null && p !in used) p = p.parent; return p }
    for (limb in used) {
        val parent = parentOf(limb) ?: continue
        val (jx, jy) = pose.getValue(limb.from!!)
        val here = reach.getOrElse(jy.roundToInt().coerceIn(0, height - 1) * width + jx.roundToInt().coerceIn(0, width - 1)) { 0f }
        val round = (here * (if (limb.parent == Limb.Torso) 0.85f else 1.02f)).coerceIn(chest * 0.14f, chest * (if (limb == Limb.Head) 0.55f else 0.6f)) * overlap
        val mine = belongs.getValue(limb)
        val theirs = belongs.getValue(parent)
        for (y in max(0, (jy - round).toInt())..min(height - 1, (jy + round).toInt() + 1)) for (x in max(0, (jx - round).toInt())..min(width - 1, (jx + round).toInt() + 1)) {
            if (hypot(x - jx, y - jy) > round) continue
            val p = y * width + x
            val l = labels[p].toInt()
            if (l == parent.ordinal) mine[p] = true
            if (l == limb.ordinal) theirs[p] = true
        }
    }
    val out = ArrayList<LimbPiece>()
    for (limb in used.sortedBy { it.layer }) {
        val own = belongs.getValue(limb)
        val pixels = IntArray(argb.size) { if (own[it]) argb[it] else 0 }
        val hole = BooleanArray(argb.size)
        var holes = 0
        val covers = BooleanArray(Limb.entries.size) { i -> Limb.entries[i].layer > limb.layer }
        val widest = chest * (if (limb == Limb.Torso) 2.2f else 0.9f)
        for (y in 0 until height) {
            var last = -1
            for (x in 0 until width) if (own[y * width + x]) {
                if (last >= 0 && x - last > 1 && x - last < widest) for (k in last + 1 until x) {
                    val p = y * width + k
                    if (labels[p] >= 0 && covers[labels[p].toInt()] && (argb[p] ushr 24) > 0) { hole[p] = true; holes++ }
                }
                last = x
            }
        }
        for (x in 0 until width) {
            var last = -1
            for (y in 0 until height) if (own[y * width + x]) {
                if (last >= 0 && y - last > 1 && y - last < widest) for (k in last + 1 until y) {
                    val p = k * width + x
                    if (!hole[p] && labels[p] >= 0 && covers[labels[p].toInt()] && (argb[p] ushr 24) > 0) { hole[p] = true; holes++ }
                }
                last = y
            }
        }
        if (holes > 0) {
            val grown = BooleanArray(hole.size)
            val ring = max(2, max(width, height) / 180)
            for (y in 0 until height) for (x in 0 until width) if (hole[y * width + x]) for (dy in -ring..ring) for (dx in -ring..ring) {
                val nx = x + dx
                val ny = y + dy
                if (nx in 0 until width && ny in 0 until height) grown[ny * width + nx] = true
            }
            for (p in grown.indices) if (grown[p] && !hole[p] && !own[p]) grown[p] = false
            mend(pixels, grown)
        }
        val (px, py) = limb.from?.let(pose::getValue) ?: run {
            val a = pose.getValue(Joint.HipL)
            val b = pose.getValue(Joint.HipR)
            (a.first + b.first) / 2f to (a.second + b.second) / 2f
        }
        out += LimbPiece(limb, pixels, px, py)
    }
    return out
}

internal fun sizedPose(pose: Pose, k: Float): Pose = pose.mapValues { it.value.first * k to it.value.second * k }

internal fun solidShare(argb: IntArray): Float = argb.count { (it ushr 24) > 250 } / argb.size.coerceAtLeast(1).toFloat()
