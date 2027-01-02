package app.absentmotion.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

data class CurvePlan(val now: Easing, val next: Easing?)

internal class MindCurve(val x1: Float, val enter: Float, val x2: Float, val leave: Float)

internal object CurveMind {
    private const val INPUTS = 19
    private val sizes = intArrayOf(INPUTS, 96, 64, 4)
    private val weights: FloatArray by lazy {
        val bytes = ByteBuffer.wrap(Base64.getDecoder().decode(CurveMindData.text)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        FloatArray(bytes.remaining()) { bytes.get(it) / 2048f }
    }

    fun read(spans: List<KeySpan?>, seconds: Float, enter: Float?): MindCurve {
        val here = spans[2]!!
        val length = max(here.span * seconds, 0.01f)
        val speed = here.size / here.span
        val input = FloatArray(INPUTS)
        input[0] = ln(length.coerceIn(0.05f, 2.5f))
        for ((slot, at) in intArrayOf(0, 1, 3, 4).withIndex()) {
            val other = spans[at]?.takeIf { it.change.size == here.change.size } ?: continue
            val i = 1 + slot * 4
            input[i] = 1f
            input[i + 1] = ln(other.span / here.span).coerceIn(-2f, 2f)
            input[i + 2] = ln(max(other.size / other.span / speed, 1e-4f)).coerceIn(-3f, 3f)
            input[i + 3] = if (other.still) 0f else other.change.indices.sumOf { (other.change[it] * here.change[it]).toDouble() }.toFloat() / (other.size * here.size)
        }
        if (enter != null) {
            input[17] = 1f
            input[18] = enter.coerceIn(-1f, 3f)
        }
        var values = input
        var at = 0
        for (layer in 1 until sizes.size) {
            val wide = sizes[layer - 1]
            val bias = at + wide * sizes[layer]
            values = FloatArray(sizes[layer]) { row ->
                var sum = weights[bias + row]
                for (col in 0 until wide) sum += weights[at + row * wide + col] * values[col]
                if (layer < sizes.lastIndex) tanh(sum) else sum
            }
            at = bias + sizes[layer]
        }
        fun bend(v: Float) = 1f / (1f + exp(-v))
        val x1 = 0.2f + 0.45f * bend(values[0])
        val y1 = -0.4f + 1.8f * bend(values[1])
        val x2 = 0.8f - 0.45f * bend(values[2])
        val y2 = -0.4f + 1.8f * bend(values[3])
        return MindCurve(x1, y1 / x1, x2, (1f - y2) / (1f - x2))
    }
}

private fun List<Keyframe>.mind(end: Int, seconds: Float, enter: Float?): MindCurve? {
    val spans = List(5) { stretch(end - 2 + it) }
    if (spans[2] == null || spans[2]!!.still) return null
    return CurveMind.read(spans, seconds, enter)
}

private const val TOP_SPEED = 3f

private fun shaped(curve: MindCurve, enter: Float, leave: Float): Easing {
    fun reach(x: Float, slope: Float) = if (slope * x > 0.92f) 0.92f / slope else x
    val x1 = reach(curve.x1, enter)
    val rx = reach(1f - curve.x2, leave)
    return bezier(x1, enter * x1, 1f - rx, 1f - leave * rx)
}

private fun List<Keyframe>.leaving(end: Int, seconds: Float, here: MindCurve): Float {
    val a = stretch(end) ?: return 0f
    val b = stretch(end + 1) ?: return 0f
    val through = carried(a, b, 1f) ?: return 0f
    if (through <= 0.02f) return 0f
    val after = mind(end + 1, seconds, null) ?: return 0f
    val back = (carried(b, a, after.enter.coerceIn(0f, TOP_SPEED)) ?: 0f).coerceAtLeast(0f)
    return sqrt(here.leave.coerceIn(0.05f, TOP_SPEED) * max(back, 0.05f)).coerceAtMost(min(TOP_SPEED, TOP_SPEED / through))
}

internal fun List<Keyframe>.entering(end: Int, before: Easing?): Float? {
    val here = stretch(end) ?: return null
    val last = stretch(end - 1) ?: return null
    return (carried(last, here, (before ?: last.easing).edgeSlope(true)) ?: 0f).coerceIn(0f, TOP_SPEED)
}

private fun List<Keyframe>.minded(end: Int, seconds: Float, before: Easing?): Easing? {
    val enter = entering(end, before)
    val here = mind(end, seconds, enter) ?: return null
    return shaped(here, enter ?: 0f, leaving(end, seconds, here))
}

fun List<Keyframe>.curvePlan(end: Int, seconds: Float): CurvePlan? {
    val now = minded(end, seconds, null) ?: return null
    return CurvePlan(now, if (end < lastIndex) minded(end + 1, seconds, now) else null)
}

fun List<Keyframe>.flowed(seconds: Float): List<Keyframe> {
    val out = ArrayList<Keyframe>(size)
    var before: Easing? = null
    for (i in indices) {
        val curve = if (i == 0) null else minded(i, seconds, before)
        before = curve ?: if (i == 0) null else Easing.parse(this[i].e)
        out += if (curve == null) this[i] else this[i].copy(e = curve.takeUnless(Easing::isLinear)?.toString())
    }
    return out
}
