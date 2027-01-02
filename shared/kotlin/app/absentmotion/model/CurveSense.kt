package app.absentmotion.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

enum class CurveReason { Enter, Exit, Pop, Hit, Whip, Drift, Turn, Sway, Settle, Travel, Follow, Lead, Flow, Fade, Recoil }

class CurveChoice(val reason: CurveReason, val now: Easing, val next: Easing?)

class CurveScene(
    val property: String, val kind: String, val width: Float, val height: Float, val halfWidth: Float = 0f, val halfHeight: Float = 0f, val children: Int = 0, val cameraChild: Boolean = false, val parented: Boolean = false,
    val name: String = "", val layerMs: Float = 1000f, val startMs: Float = 0f, val beats: List<Int> = emptyList(),
)

private object Curves {
    val land = bezier(0.08f, 0.82f, 0.17f, 1f)
    val landSoft = bezier(0.16f, 0.72f, 0.3f, 1f)
    val leave = bezier(0.7f, 0f, 0.84f, 0.14f)
    val leaveHard = bezier(0.9f, 0.03f, 0.95f, 0.35f)
    val pop = bezier(0.3f, 1.55f, 0.55f, 1f)
    val popSoft = bezier(0.28f, 1.25f, 0.5f, 1f)
    val hit = bezier(0.75f, 0f, 1f, 0.62f)
    val recoil = bezier(0.05f, 0.95f, 0.15f, 1f)
    val whip = bezier(0.86f, 0f, 0.1f, 1f)
    val drift = bezier(0.3f, 0.2f, 0.7f, 0.8f)
    val sway = bezier(0.37f, 0f, 0.63f, 1f)
    val travel = bezier(0.5f, 0.02f, 0.08f, 1f)
    val travelLong = bezier(0.42f, 0.06f, 0.2f, 1f)
    val lead = bezier(0.55f, 0f, 0.55f, 0.72f)
    val fadeIn = bezier(0.25f, 0.5f, 0.5f, 1f)
    val fadeOut = bezier(0.5f, 0f, 0.75f, 0.5f)
}

private fun numbers(text: String): FloatArray = text.trim().split(' ', ',').filter { it.isNotEmpty() }.mapNotNull { it.toFloatOrNull()?.takeIf { f -> f.isFinite() } }.toFloatArray()

private class Leg(val from: FloatArray, val to: FloatArray, val seconds: Float) {
    val change = FloatArray(minOf(from.size, to.size)) { to[it] - from[it] }
    val size = sqrt(change.sumOf { (it * it).toDouble() }).toFloat()
    val still: Boolean get() = size < 1e-4f
    fun turn(other: Leg): Float? = if (still || other.still || change.size != other.change.size) null else acos((change.indices.sumOf { (change[it] * other.change[it]).toDouble() } / (size * other.size)).coerceIn(-1.0, 1.0)).toFloat() * 180f / PI.toFloat()
}

fun List<Keyframe>.curveChoices(end: Int, scene: CurveScene): List<CurveChoice> {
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

    val plan = curvePlan(end, seconds)
    fun curve(reason: CurveReason): Easing = when (reason) {
        CurveReason.Enter -> if (here.seconds < 0.9f) Curves.land else Curves.landSoft
        CurveReason.Exit -> if (here.seconds < 0.45f) Curves.leaveHard else Curves.leave
        CurveReason.Pop -> if (here.seconds < 0.45f) Curves.pop else Curves.popSoft
        CurveReason.Hit -> Curves.hit
        CurveReason.Recoil -> Curves.recoil
        CurveReason.Whip -> Curves.whip
        CurveReason.Drift -> Curves.drift
        CurveReason.Turn -> Easing.Linear
        CurveReason.Sway, CurveReason.Settle -> Curves.sway
        CurveReason.Travel -> if (here.seconds > 1.6f) Curves.travelLong else Curves.travel
        CurveReason.Follow -> Curves.landSoft
        CurveReason.Lead -> Curves.lead
        CurveReason.Flow -> plan?.now ?: Curves.drift
        CurveReason.Fade -> if (level(here.to) >= level(here.from)) Curves.fadeIn else Curves.fadeOut
    }
    return scores.entries.sortedByDescending { it.value }.map { (reason, _) -> CurveChoice(reason, curve(reason), if (end < lastIndex) followUp(reason, end, seconds, curve(reason)) else null) }.distinctBy { it.now }.take(4)
}

private fun List<Keyframe>.followUp(reason: CurveReason, end: Int, seconds: Float, now: Easing): Easing? = when (reason) {
    CurveReason.Hit -> Curves.recoil
    CurveReason.Turn -> Easing.Linear
    CurveReason.Sway, CurveReason.Settle -> Curves.sway
    else -> copyWith(end, now).curvePlan(end + 1, seconds)?.now ?: Curves.landSoft
}

private fun List<Keyframe>.copyWith(end: Int, now: Easing): List<Keyframe> = mapIndexed { i, k -> if (i == end) k.copy(e = now.takeUnless(Easing::isLinear)?.toString()) else k }
