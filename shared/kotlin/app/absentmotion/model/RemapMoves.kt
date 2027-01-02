package app.absentmotion.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class RemapMove { Freeze, Slow, Fast, Rewind }

private class RemapPoint(val ms: Double, val seconds: Double, val ease: String?)

internal fun Layer.withRemapOn(): Layer {
    if (remapped) return this
    val timing = VideoTiming(this)
    val length = (endTime - startTime).toDouble().coerceAtLeast(1.0)
    fun at(u: Double) = timing.mediaMs(length * u) / 1000
    val straight = (1..15).all { i -> val u = i / 16.0; abs(at(u) - (at(0.0) + (at(1.0) - at(0.0)) * u)) < 0.02 }
    val count = if (straight) 1 else 16
    return withElement(RemapRef, XmlNode("timeRemap").withKeyframes(List(count + 1) { i -> Keyframe(i / count.toFloat(), formatNumber(at(i / count.toDouble()).toFloat())) }))
}

internal fun Layer.withRemapMove(move: RemapMove, localMs: Int, amountMs: Int): Layer {
    val on = withRemapOn()
    val length = (on.endTime - on.startTime).toDouble()
    val timing = VideoTiming(on)
    val at = localMs.toDouble().coerceIn(0.0, length)
    val span = when (move) {
        RemapMove.Freeze -> 0.0
        RemapMove.Rewind -> min(amountMs.toDouble(), at)
        else -> min(amountMs.toDouble(), length - at)
    }
    if (move != RemapMove.Freeze && span < 30) return this
    fun media(ms: Double) = timing.mediaMs(ms) / 1000
    val points = on.node.child("timeRemap")!!.keyframes.map { RemapPoint(it.t * length, it.v.toDoubleOrNull() ?: 0.0, it.e) }
    val cuts = if (move == RemapMove.Freeze || move == RemapMove.Rewind) listOf(at) else listOf(at, at + span)
    val whole = ArrayList<RemapPoint>()
    points.forEachIndexed { i, p ->
        val before = points.getOrNull(i - 1)
        val inside = if (before == null) emptyList() else cuts.filter { it > before.ms + 1 && it < p.ms - 1 }
        if (inside.isEmpty()) { whole += p; return@forEachIndexed }
        val straight = p.ease == null || Easing.parse(p.ease).isLinear
        val stops = if (straight) inside else (inside + List(7) { k -> before!!.ms + (p.ms - before.ms) * (k + 1) / 8 }).sorted().fold(ArrayList<Double>()) { out, s -> if (out.isEmpty() || s - out.last() > 2 || s in inside) out.also { if (it.isNotEmpty() && s in inside && s - it.last() <= 2 && it.last() !in inside) it.removeAt(it.lastIndex); it += s } else out }
        stops.forEach { whole += RemapPoint(it, media(it), null) }
        whole += RemapPoint(p.ms, p.seconds, if (straight) p.ease else null)
    }
    val now = media(at)
    val out = ArrayList<RemapPoint>()
    val extra: Double
    when (move) {
        RemapMove.Freeze -> {
            extra = amountMs.toDouble()
            out += whole.filter { it.ms <= at + 1 }
            if (out.isEmpty() || abs(out.last().ms - at) > 1.5) out += RemapPoint(at, now, null)
            out += RemapPoint(at + extra, now, null)
            out += whole.filter { it.ms > at + 1 }.map { RemapPoint(it.ms + extra, it.seconds, it.ease) }
        }
        RemapMove.Rewind -> {
            extra = span * 2
            val back = media(at - span)
            out += whole.filter { it.ms <= at + 1 }
            if (out.isEmpty() || abs(out.last().ms - at) > 1.5) out += RemapPoint(at, now, null)
            out += RemapPoint(at + span, back, null)
            out += RemapPoint(at + span * 2, now, null)
            out += whole.filter { it.ms > at + 1 }.map { RemapPoint(it.ms + extra, it.seconds, it.ease) }
        }
        else -> {
            val rate = if (move == RemapMove.Slow) 2.0 else 0.5
            extra = span * rate - span
            whole.mapTo(out) { RemapPoint(when { it.ms <= at -> it.ms; it.ms >= at + span -> it.ms + extra; else -> at + (it.ms - at) * rate }, it.seconds, it.ease) }
        }
    }
    val next = max(2.0, length + extra)
    val keys = out.map { Keyframe((it.ms / next).toFloat().coerceIn(0f, 1f), formatNumber(it.seconds.toFloat()), it.ease) }.fold(ArrayList<Keyframe>()) { list, k -> if (list.isEmpty() || k.t > list.last().t + 1e-5f) list += k else list[list.lastIndex] = list.last().copy(v = k.v); list }
    val end = on.startTime + next.roundToInt()
    fun shifted(n: XmlNode): XmlNode {
        if (n.name == "timeRemap" || n.name == "scene") return n
        if (n.name == "kf") {
            val ms = (n["t"]?.toDoubleOrNull() ?: return n) * length
            val moved = when { ms <= at + 1 -> ms; move == RemapMove.Slow || move == RemapMove.Fast -> if (ms >= at + span) ms + extra else at + (ms - at) * (if (move == RemapMove.Slow) 2.0 else 0.5); else -> ms + extra }
            return n.with("t", String.format(java.util.Locale.US, "%.6f", moved / next))
        }
        return if (n.children.isEmpty()) n else n.copy(children = n.children.map(::shifted))
    }
    return on.copy(node = shifted(on.node).with("endTime", "$end")).withElement(RemapRef, on.node.child("timeRemap")!!.withKeyframes(keys))
}
