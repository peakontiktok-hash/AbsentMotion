package app.absentmotion.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

enum class CurveReason { Enter, Exit, Pop, Hit, Whip, Drift, Turn, Sway, Settle, Travel, Follow, Lead, Flow, Fade, Recoil, Over, Windup, Sharp, Soft, Drop, Spring }

class CurveChoice(val reason: CurveReason, val now: Easing, val next: Easing?)

class CurveScene(
    val property: String, val kind: String, val width: Float, val height: Float, val halfWidth: Float = 0f, val halfHeight: Float = 0f, val children: Int = 0, val cameraChild: Boolean = false, val parented: Boolean = false,
    val name: String = "", val layerMs: Float = 1000f, val startMs: Float = 0f, val beats: List<Int> = emptyList(),
)

private fun hash(seed: Int, n: Int): Float {
    var x = seed * 374761393 + n * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xFFFF) / 65535f * 2f - 1f
}

internal class CurveMaker(private val seconds: Float, private val share: Float, private val enter: Float?, private val leave: Float?, private val energy: Float, private val round: Int = 0) {
    private val quick = ((ln(max(share / seconds, 0.01f)) / ln(2f) + 3f) / 5f).coerceIn(0f, 1f)
    private val room = (seconds / 0.7f).coerceIn(0.55f, 1f)
    private val e = (energy + if (round == 0) 0f else hash(round, 1) * 0.28f).coerceIn(0f, 1f)

    private fun line(v0: Float, v1: Float, a: Float, b: Float): Easing {
        val first = (a * if (round == 0) 1f else 1f + hash(round, 2) * 0.3f).coerceIn(0.03f, 0.97f)
        val last = (b * if (round == 0) 1f else 1f + hash(round, 3) * 0.3f).coerceIn(0.03f, 0.97f)
        fun tidy(v: Float) = Math.round(v * 1000f) / 1000f
        return bezier(tidy(first), tidy((first * v0).coerceIn(-0.6f, 1f)), tidy(1f - last), tidy((1f - last * v1).coerceIn(0f, 1.9f)))
    }

    private fun past(over: Float, v0: Float, a: Float, b: Float): Easing {
        var low = 0f
        var high = 4f
        repeat(18) {
            val slope = (low + high) / 2f
            val top = (1..40).maxOf { bezier(a, (a * v0).coerceAtMost(1.9f), 1f - b, 1f + slope * b).at(it / 40f) }
            if (top < 1f + over) low = slope else high = slope
        }
        return line(v0, -(low + high) / 2f, a, b)
    }

    private val overshoot = (0.045f / max(share, 0.05f)).coerceIn(0.04f, 0.3f) * (0.5f + e)

    fun make(reason: CurveReason, rises: Boolean = true): Easing = when (reason) {
        CurveReason.Enter -> line(2.6f + 3.4f * quick + 2f * e, 0f, 0.07f + 0.1f * (1f - e), (0.5f + 0.4f * e) * (0.8f + 0.2f * room))
        CurveReason.Exit -> line(0f, 2.2f + 3f * quick + 2f * e, (0.5f + 0.4f * e) * (0.85f + 0.15f * room), 0.08f + 0.1f * (1f - e))
        CurveReason.Pop -> past(overshoot * 1.5f, 3f + 2f * quick, 0.22f - 0.08f * e, 0.42f + 0.1f * e)
        CurveReason.Hit -> line(0f, 1.3f + 1.6f * quick + e, 0.55f + 0.35f * e, 0.1f + 0.14f * (1f - e))
        CurveReason.Recoil -> line(3.5f + 3f * quick, 0f, 0.05f + 0.06f * (1f - e), 0.7f + 0.2f * e)
        CurveReason.Whip -> line(0f, 0f, 0.62f + 0.3f * e, 0.68f + 0.28f * e)
        CurveReason.Drift -> line(0.85f - 0.75f * e, 0.85f - 0.75f * e, 0.3f, 0.3f)
        CurveReason.Turn -> if (round == 0) Easing.Linear else line(0.8f, 0.8f, 0.3f, 0.3f)
        CurveReason.Sway -> line(0f, 0f, 0.28f + 0.24f * e, 0.28f + 0.24f * e)
        CurveReason.Settle -> line(0f, 0f, 0.24f + 0.16f * e, 0.4f + 0.24f * e)
        CurveReason.Travel -> line(0f, 0f, 0.26f + (0.2f + 0.16f * quick) * (0.5f + e) * room, 0.5f + (0.18f + 0.14f * quick) * (0.5f + e) * room)
        CurveReason.Follow -> line((enter ?: 1.6f).coerceIn(0.2f, 3f), 0f, 0.16f + 0.1f * (1f - e), 0.5f + 0.34f * e)
        CurveReason.Lead -> line(0f, (leave ?: 1.1f).coerceIn(0.3f, 2.6f), 0.36f + 0.34f * e, 0.3f)
        CurveReason.Flow -> line((enter ?: 1f).coerceIn(0f, 2.6f), (leave ?: 1f).coerceIn(0f, 2.6f), 0.2f + 0.14f * e, 0.2f + 0.14f * e)
        CurveReason.Fade -> if (rises) line(1.1f + 1.3f * e, 0f, 0.2f, 0.34f + 0.3f * e) else line(0f, 1.1f + 1.3f * e, 0.34f + 0.3f * e, 0.2f)
        CurveReason.Over -> past(overshoot, (enter ?: (0.6f + quick)).coerceIn(0f, 2.5f), 0.3f, 0.4f + 0.12f * e)
        CurveReason.Windup -> line(-(0.35f + 0.5f * e), 0f, 0.34f + 0.08f * e, 0.6f + 0.25f * e)
        CurveReason.Sharp, CurveReason.Soft -> line(0f, 0f, 0.3f, 0.5f)
        CurveReason.Drop -> Easing("bounce", listOf((0.62f - 0.16f * e + if (round == 0) 0f else 0.08f * hash(round, 4)).coerceIn(0.25f, 0.9f), (0.28f + 0.34f * e).coerceIn(0.1f, 0.8f)))
        CurveReason.Spring -> Easing("elastic", listOf((0.13f / seconds).coerceIn(0.06f, 0.4f), 1f, (0.72f - 0.3f * e + if (round == 0) 0f else 0.1f * hash(round, 5)).coerceIn(0.2f, 0.95f), (0.5f + 0.5f * e).coerceIn(0.3f, 1f)))
    }
}

private fun Easing.apart(other: Easing): Float = if (type != other.type) 1f else if (type == "bounce" || type == "elastic") p.zip(other.p).maxOf { (a, b) -> abs(a - b) } else (1..19).maxOf { abs(at(it / 20f) - other.at(it / 20f)) }

private fun numbers(text: String): FloatArray = text.trim().split(' ', ',').filter { it.isNotEmpty() }.mapNotNull { it.toFloatOrNull()?.takeIf { f -> f.isFinite() } }.toFloatArray()

private class Leg(val from: FloatArray, val to: FloatArray, val seconds: Float) {
    val change = FloatArray(minOf(from.size, to.size)) { to[it] - from[it] }
    val size = sqrt(change.sumOf { (it * it).toDouble() }).toFloat()
    val still: Boolean get() = size < 1e-4f
    fun turn(other: Leg): Float? = if (still || other.still || change.size != other.change.size) null else acos((change.indices.sumOf { (change[it] * other.change[it]).toDouble() } / (size * other.size)).coerceIn(-1.0, 1.0)).toFloat() * 180f / PI.toFloat()
}

fun List<Keyframe>.curveChoices(end: Int, scene: CurveScene, energy: Float = 0.5f, round: Int = 0): List<CurveChoice> {
    val seconds = scene.layerMs / 1000f
    fun leg(i: Int): Leg? = if (i < 1 || i > lastIndex) null else Leg(numbers(this[i - 1].v), numbers(this[i].v), ((this[i].t - this[i - 1].t) * seconds).coerceAtLeast(0.001f)).takeIf { it.change.isNotEmpty() }
    val here = leg(end) ?: return curvePlan(end, seconds)?.let { listOf(CurveChoice(CurveReason.Flow, it.now, it.next)) }.orEmpty()
    if (here.still) return emptyList()
    val before = leg(end - 1)
    val after = leg(end + 1)
    val name = scene.name.lowercase()
    fun named(vararg words: String) = words.any { it in name }
    val scores = LinkedHashMap<CurveReason, Float>()
    fun add(reason: CurveReason, score: Float) { if (score > 0) scores[reason] = max(scores[reason] ?: 0f, score) }

    val moves = scene.property == "location"
    val grows = scene.property == "scale" || scene.property == "size"
    val turns = scene.property == "rotation" || scene.property == "tilt" || "angle" in scene.property
    val fades = scene.property == "opacity"
    val span = when { moves -> hypot(scene.width, scene.height); turns -> 180f; grows -> 1f; fades -> 1f; else -> max(here.size, 1e-3f) }
    val share = here.size / span
    val rate = share / here.seconds
    val first = before == null || before.still
    val last = after == null || after.still
    val rig = scene.kind == "nullobj" || scene.kind == "camera"

    fun outside(v: FloatArray) = moves && v.size >= 2 && !rig && !scene.parented && (v[0] + scene.halfWidth <= 1f || v[1] + scene.halfHeight <= 1f || v[0] - scene.halfWidth >= scene.width - 1f || v[1] - scene.halfHeight >= scene.height - 1f)
    val comes = outside(here.from) && !outside(here.to)
    val goes = !outside(here.from) && outside(here.to)
    fun level(v: FloatArray) = v.take(2).map { abs(it) }.average().toFloat()

    if (comes) add(CurveReason.Enter, 0.95f)
    if (goes) add(CurveReason.Exit, 0.95f)
    if (grows) {
        val a = level(here.from)
        val b = level(here.to)
        if (a < 0.35f && b > 0.6f) { add(CurveReason.Pop, if (here.seconds < 0.8f) 0.97f else 0.7f); add(CurveReason.Enter, 0.8f) }
        if (b < 0.35f && a > 0.6f) add(CurveReason.Exit, 0.96f)
        if (abs(b - a) < 0.25f && here.seconds > 1.6f) add(CurveReason.Drift, 0.85f)
        if (b > a && here.seconds < 0.35f) add(CurveReason.Hit, 0.7f)
        if (b < a && here.seconds < 0.5f && !first) add(CurveReason.Recoil, 0.75f)
    }
    if (fades) { add(CurveReason.Fade, 0.96f) }
    if (turns) {
        val whole = abs(here.change[here.change.indices.maxByOrNull { abs(here.change[it]) }!!])
        val evenly = listOfNotNull(before, after).filter { !it.still && it.turn(here)!! < 20f }.any { abs(it.size / it.seconds - here.size / here.seconds) < here.size / here.seconds * 0.15f }
        if (whole >= 340f && abs(whole / 360f - Math.round(whole / 360f)) < 0.06f && here.seconds > 0.9f || evenly) add(CurveReason.Turn, 0.97f)
    }
    val back = after?.turn(here)
    val came = before?.turn(here)
    if (back != null && back > 130f || came != null && came > 130f) {
        val near = listOfNotNull(before, after).filter { !it.still }
        val shrinking = before != null && !before.still && before.size > here.size * 1.25f
        add(if (shrinking) CurveReason.Settle else CurveReason.Sway, 0.86f + 0.04f * near.size)
    }
    if (before != null && !before.still && came != null && came < 130f && !last && back != null && back < 130f) add(CurveReason.Flow, if (rig) 0.93f else 0.9f)
    val arrives = scene.startMs + this[end].t * scene.layerMs
    if (scene.beats.any { abs(it - arrives) < 45f } && here.seconds < 0.9f) add(CurveReason.Hit, 0.88f)
    if (named("shake", "impact", "hit", "punch", "slam")) add(CurveReason.Hit, 0.9f)
    if (moves && here.seconds < 0.3f && share > 0.22f && !comes && !goes) add(CurveReason.Whip, 0.9f)
    if (moves && rate < 0.06f && here.seconds > 1.5f || rig && here.seconds > 3.5f && share < 0.35f) add(CurveReason.Drift, 0.84f)
    if (rig) {
        add(if (scene.cameraChild || scene.kind == "camera") CurveReason.Travel else CurveReason.Lead, if (first && last) 0.83f else if (last) 0.8f else 0.74f)
        if (scene.children > 0 && !scene.cameraChild && last) add(CurveReason.Follow, 0.78f)
    }
    if (first && last) add(CurveReason.Travel, 0.62f)
    if (first && !last) add(CurveReason.Lead, 0.72f)
    if (!first && last) add(CurveReason.Follow, 0.72f)
    if (scores.size < 3) for ((r, s) in listOf(CurveReason.Travel to 0.3f, CurveReason.Enter to 0.25f, CurveReason.Whip to 0.2f)) add(r, scores[r] ?: s)

    val enter = if (first) null else entering(end, null)
    val leave = after?.takeIf { !it.still && back != null }?.let { a -> val along = kotlin.math.cos(back!! * PI.toFloat() / 180f); (sqrt((a.size / a.seconds) / (here.size / here.seconds)) * along).coerceIn(0f, 2.6f) }
    val rises = level(here.to) >= level(here.from)
    fun maker(power: Float) = CurveMaker(here.seconds, share, enter, leave, power.coerceIn(0f, 1f), round)
    val ranked = scores.entries.sortedByDescending { it.value }
    val top = ranked.first().key
    fun choice(reason: CurveReason, now: Easing) = CurveChoice(reason, now, if (end < lastIndex) followUp(reason, end, seconds, now, energy) else null)
    val out = ArrayList<CurveChoice>()
    fun offer(c: CurveChoice, least: Float = 0.045f) { if (out.none { it.now.apart(c.now) < least }) out += c }
    offer(choice(top, maker(energy).make(top, rises)))
    for ((reason, _) in ranked.drop(1).take(2)) offer(choice(reason, maker(energy).make(reason, rises)))
    val rests = last && !goes && !fades && top != CurveReason.Turn
    if (rests && !rig) offer(choice(CurveReason.Over, maker(energy).make(CurveReason.Over)))
    if (rests && moves && here.change.size >= 2 && here.change[1] > abs(here.change[0]) && here.seconds > 0.25f && !rig) offer(choice(CurveReason.Drop, maker(energy).make(CurveReason.Drop)))
    if (rests && (grows || turns) && here.seconds > 0.3f) offer(choice(CurveReason.Spring, maker(energy).make(CurveReason.Spring)))
    if (first && here.seconds > 0.35f && !comes && !fades && !rig && top != CurveReason.Pop) offer(choice(CurveReason.Windup, maker(energy).make(CurveReason.Windup)))
    if (top != CurveReason.Turn) { offer(choice(CurveReason.Sharp, maker(energy + 0.4f).make(top, rises))); offer(choice(CurveReason.Soft, maker(energy - 0.4f).make(top, rises))) }
    return out.take(7)
}

private fun List<Keyframe>.followUp(reason: CurveReason, end: Int, seconds: Float, now: Easing, energy: Float): Easing? {
    val a = this[end]
    val b = this[end + 1]
    val time = ((b.t - a.t) * seconds).coerceAtLeast(0.001f)
    val maker = CurveMaker(time, 0.3f, null, null, energy)
    return when (reason) {
        CurveReason.Hit -> maker.make(CurveReason.Recoil)
        CurveReason.Turn -> Easing.Linear
        CurveReason.Sway, CurveReason.Settle -> maker.make(reason)
        else -> copyWith(end, now).let { it.curvePlan(end + 1, seconds)?.now } ?: maker.make(CurveReason.Follow)
    }
}

private fun List<Keyframe>.copyWith(end: Int, now: Easing): List<Keyframe> = mapIndexed { i, k -> if (i == end) k.copy(e = now.takeUnless(Easing::isLinear)?.toString()) else k }
