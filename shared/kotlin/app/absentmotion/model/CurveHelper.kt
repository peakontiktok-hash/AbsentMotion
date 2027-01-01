package app.absentmotion.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class CurveIdea { Through, FlowIn, FlowOut, Gentle, Settle, Launch, Snap, Overshoot, WindUp, Even, Hit, Match }

data class CurveTip(val idea: CurveIdea, val easing: Easing, val best: Boolean = false, val from: String? = null)

data class CurveJoin(val start: Float?, val end: Float?) {
    val startsSmooth: Boolean get() = start == null || start < JOIN_LIMIT
    val endsSmooth: Boolean get() = end == null || end < JOIN_LIMIT
}

private const val JOIN_LIMIT = 0.35f

internal fun bezier(x1: Float, y1: Float, x2: Float, y2: Float) =
    Easing("cubicBezier", listOf(x1, y1, x2, y2).map { (it * 1000).let { v -> kotlin.math.round(v) } / 1000f })

private fun Keyframe.numbers(): FloatArray? = v.trim().split(' ', ',').filter { it.isNotEmpty() }.map { it.toFloatOrNull()?.takeIf { f -> f.isFinite() } ?: return null }.toFloatArray().takeIf { it.isNotEmpty() }

internal class KeySpan(val change: FloatArray, val span: Float, val easing: Easing) {
    val size: Float = sqrt(change.sumOf { (it * it).toDouble() }).toFloat()
    val still: Boolean get() = size < 1e-6f
}

internal fun List<Keyframe>.stretch(end: Int): KeySpan? {
    if (end < 1 || end > lastIndex) return null
    val a = this[end - 1].numbers()
    val b = this[end].numbers()
    val span = (this[end].t - this[end - 1].t).takeIf { it > 1e-7f } ?: return null
    val change = if (a == null || b == null || a.size != b.size) floatArrayOf(if (this[end].v == this[end - 1].v) 0f else 1f) else FloatArray(a.size) { b[it] - a[it] }
    return KeySpan(change, span, Easing.parse(this[end].e))
}

internal fun Easing.edgeSlope(atEnd: Boolean): Float {
    if (type == "linear") return 1f
    if (type != "cubicBezier" || p.size < 4 || prefixes.isNotEmpty()) {
        val step = 0.004f
        return if (atEnd) (at(1f) - at(1f - step)) / step else (at(step) - at(0f)) / step
    }
    val (x1, y1, x2, y2) = p
    val (x, y) = if (!atEnd) when { x1 > 1e-3f -> x1 to y1; x2 > 1e-3f || abs(y1) < 1e-3f -> x2 to y2; else -> 1e-3f to y1 }
        else when { x2 < 0.999f -> 1 - x2 to 1 - y2; x1 < 0.999f || abs(1 - y2) < 1e-3f -> 1 - x1 to 1 - y1; else -> 1e-3f to 1 - y2 }
    return (y / max(x, 1e-3f)).coerceIn(-40f, 40f)
}

internal fun carried(from: KeySpan, to: KeySpan, slope: Float): Float? {
    if (from.still || to.still || from.change.size != to.change.size) return null
    val along = from.change.indices.sumOf { (from.change[it] * to.change[it]).toDouble() }.toFloat() / (to.size * to.size)
    return slope * along * to.span / from.span
}

internal fun List<Keyframe>.entrySlope(end: Int): Float? {
    val here = stretch(end) ?: return null
    val before = stretch(end - 1) ?: return null
    if (before.still) return 0f
    return carried(before, here, before.easing.edgeSlope(true))?.coerceAtLeast(0f)
}

internal fun List<Keyframe>.exitSlope(end: Int): Float? {
    val here = stretch(end) ?: return null
    val after = stretch(end + 1) ?: return null
    if (after.still) return 0f
    return carried(after, here, after.easing.edgeSlope(false))?.coerceAtLeast(0f)
}

private fun handle(slope: Float, reach: Float): Pair<Float, Float> {
    val s = slope.coerceIn(0f, 12f)
    val x = if (s * reach > 0.95f) max(0.95f / s, 0.06f) else reach
    return x to min(s * x, 1f)
}

internal fun flowing(enter: Float?, leave: Float?, now: Easing): Easing {
    val kept = now.p.takeIf { now.type == "cubicBezier" && it.size >= 4 && now.prefixes.isEmpty() } ?: listOf(0f, 0f, 1f, 1f)
    val (x1, y1) = if (enter == null) kept[0] to kept[1] else handle(enter, 0.38f)
    val (rx, ry) = if (leave == null) 1 - kept[2] to 1 - kept[3] else handle(leave, 0.38f)
    return bezier(x1.coerceIn(0f, 1f), y1, (1 - rx).coerceIn(0f, 1f), 1 - ry)
}

fun List<Keyframe>.joins(end: Int): CurveJoin {
    val here = stretch(end) ?: return CurveJoin(null, null)
    fun gap(want: Float?, have: Float): Float? = want?.let { abs(it - have) / max(1f, max(it, abs(have))) }
    return CurveJoin(gap(entrySlope(end), here.easing.edgeSlope(false)), gap(exitSlope(end), here.easing.edgeSlope(true)))
}

private fun glideSlope(keys: List<Keyframe>, at: Int): FloatArray? {
    val a = keys.stretch(at) ?: return null
    val b = keys.stretch(at + 1) ?: return null
    if (a.change.size != b.change.size) return null
    return FloatArray(a.change.size) { i ->
        val u = a.change[i] / a.span
        val v = b.change[i] / b.span
        if (u * v <= 0f) 0f else {
            val w1 = 2 * b.span + a.span
            val w2 = b.span + 2 * a.span
            (w1 + w2) / (w1 / u + w2 / v)
        }
    }
}

private fun slopeOf(speed: FloatArray?, here: KeySpan): Float {
    if (speed == null || here.still) return 0f
    return (speed.indices.sumOf { (speed[it] * here.change[it]).toDouble() }.toFloat() / (here.size * here.size) * here.span).coerceIn(0f, 3f)
}

internal fun List<Keyframe>.glide(end: Int): Easing? {
    val here = stretch(end) ?: return null
    if (here.still) return null
    val (x1, y1) = handle(slopeOf(glideSlope(this, end - 1), here), 1 / 3f)
    val (rx, ry) = handle(slopeOf(glideSlope(this, end), here), 1 / 3f)
    return bezier(x1, y1, 1 - rx, 1 - ry)
}

fun List<Keyframe>.glided(): List<Keyframe> = mapIndexed { i, key -> if (i == 0) key else glide(i)?.let { key.copy(e = it.takeUnless(Easing::isLinear)?.toString()) } ?: key }

internal fun hitting(at: Float): Easing {
    val u = at.coerceIn(0.08f, 0.92f)
    return bezier((u * 1.05f).coerceIn(0.05f, 0.95f), 0f, (u * 0.95f + 0.02f).coerceIn(0.05f, 0.95f), 1f)
}

fun List<Keyframe>.curveTips(end: Int, hit: Float? = null, others: List<Pair<String, Easing>> = emptyList()): List<CurveTip> {
    val here = stretch(end) ?: return emptyList()
    val enter = entrySlope(end)
    val leave = exitSlope(end)
    val out = ArrayList<CurveTip>()
    val runs = (enter ?: 0f) > 0.05f
    val goes = (leave ?: 0f) > 0.05f
    if (enter != null && leave != null) out += CurveTip(CurveIdea.Through, flowing(enter, leave, here.easing), best = runs || goes)
    if (enter != null) out += CurveTip(CurveIdea.FlowIn, flowing(enter, if (leave == null) 0f else null, here.easing), best = leave == null && runs)
    if (leave != null) out += CurveTip(CurveIdea.FlowOut, flowing(if (enter == null) 0f else null, leave, here.easing), best = enter == null && goes)
    for ((name, easing) in others.distinctBy { it.second }) if (!easing.isLinear) out += CurveTip(CurveIdea.Match, easing, from = name)
    if (hit != null && hit > 0.06f && hit < 0.94f) out += CurveTip(CurveIdea.Hit, hitting(hit))
    out += CurveTip(CurveIdea.Gentle, bezier(0.65f, 0f, 0.35f, 1f))
    out += CurveTip(CurveIdea.Settle, bezier(0.16f, 1f, 0.3f, 1f))
    out += CurveTip(CurveIdea.Launch, bezier(0.7f, 0f, 0.84f, 0f))
    out += CurveTip(CurveIdea.Snap, bezier(0.87f, 0f, 0.13f, 1f))
    out += CurveTip(CurveIdea.Overshoot, bezier(0.34f, 1.56f, 0.64f, 1f))
    out += CurveTip(CurveIdea.WindUp, bezier(0.36f, 0f, 0.66f, -0.56f))
    out += CurveTip(CurveIdea.Even, Easing.Linear)
    if (out.none { it.best }) {
        val pick = when {
            size == 2 -> CurveIdea.Gentle
            end == lastIndex -> CurveIdea.Settle
            end == 1 -> CurveIdea.Launch
            else -> CurveIdea.Gentle
        }
        val i = out.indexOfFirst { it.idea == pick }
        out[i] = out[i].copy(best = true)
    }
    return out.sortedByDescending { it.best }
}
