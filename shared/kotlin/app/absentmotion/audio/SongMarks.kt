package app.absentmotion.audio

import androidx.annotation.StringRes
import app.absentmotion.R
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class MarkKind(@StringRes val label: Int) { Smart(R.string.beat_kind_smart), Beats(R.string.beat_kind_beats), Kicks(R.string.beat_kind_kicks), Snares(R.string.beat_kind_snares), Parts(R.string.beat_kind_parts) }

internal class SongMarks(private val kick: FloatArray, private val snare: FloatArray, private val loud: FloatArray, private val hopMs: Double, private val levels: List<List<BeatHit>>) {
    private val hits = levels.lastOrNull().orEmpty()
    private val beats = levels.getOrNull(2).orEmpty()
    private val bars = levels.firstOrNull().orEmpty()
    private val gap: Double = beats.zipWithNext { a, b -> b.atMs - a.atMs }.sorted().let { it.getOrElse(it.size / 2) { 500.0 } }.coerceIn(250.0, 1200.0)
    private val running = DoubleArray(loud.size + 1).also { for (i in loud.indices) it[i + 1] = it[i] + loud[i] * loud[i] }

    private fun level(from: Double, until: Double): Double {
        val a = (from / hopMs).roundToInt().coerceIn(0, loud.size)
        val b = (until / hopMs).roundToInt().coerceIn(a, loud.size)
        return if (b > a) (running[b] - running[a]) / (b - a) else 0.0
    }

    val energy: (Double) -> Float = run {
        val steps = max(1, (loud.size * hopMs / 250.0).toInt())
        val all = DoubleArray(steps) { ln(level(it * 250.0 - gap * 2, it * 250.0 + gap * 2) + 1e-9) }
        val sorted = all.sortedArray()
        val low = sorted[(sorted.size - 1) / 10]
        val high = sorted[(sorted.size - 1) * 9 / 10]
        val range = (high - low).coerceAtLeast(0.7);
        { at: Double -> ((all[(at / 250.0).roundToInt().coerceIn(0, all.lastIndex)] - (high - range)) / range).coerceIn(0.0, 1.0).toFloat() }
    }

    private fun place(at: Double): BeatHit? {
        val i = hits.binarySearchBy(at) { it.atMs }.let { if (it < 0) -it - 1 else it }
        return listOfNotNull(hits.getOrNull(i - 1), hits.getOrNull(i)).minByOrNull { abs(it.atMs - at) }?.takeIf { abs(it.atMs - at) <= 45 }
    }

    private fun drum(own: FloatArray, other: FloatArray, amount: Float): List<BeatHit> {
        if (own.size < 8) return emptyList()
        val full = own.sortedArray().let { it[(it.size - 1) * 985 / 1000] }.coerceAtLeast(1e-6f)
        val rival = other.sortedArray().let { if (it.isEmpty()) 1f else it[(it.size - 1) * 985 / 1000] }.coerceAtLeast(1e-6f)
        val least = 0.72f - 0.42f * amount
        val reach = (70 / hopMs).roundToInt().coerceAtLeast(2)
        val heard = loud.sortedArray()[(loud.size - 1) * 95 / 100].coerceAtLeast(1e-6f)
        fun weight(i: Int) = ((i..min(loud.lastIndex, i + 5)).maxOf { loud[it] } / heard).pow(0.8f).times(1.3f).coerceAtMost(1f)
        val out = ArrayList<BeatHit>()
        for (i in 1 until min(own.size, loud.size) - 1) {
            val v = own[i] / full * weight(i)
            if (v < least || (max(0, i - reach)..min(own.lastIndex, i + reach)).any { own[it] > own[i] || own[it] == own[i] && it < i }) continue
            val answer = (max(0, i - 3)..min(other.lastIndex, i + 3)).maxOfOrNull { other[it] / rival } ?: 0f
            if (answer > v * 1.5f) continue
            val at = i * hopMs
            val hit = place(at)
            if (out.isNotEmpty() && (hit?.atMs ?: at) - out.last().atMs < 90) continue
            out += BeatHit(hit?.atMs ?: at, v.coerceIn(0.3f, 1f))
        }
        return out
    }

    fun parts(amount: Float = 0.5f): List<BeatHit> {
        val spots = bars.ifEmpty { beats }.ifEmpty { hits }
        val reach = (gap * 8).coerceIn(2500.0, 7000.0)
        fun tone(from: Double, until: Double): DoubleArray {
            val a = (from / hopMs).roundToInt().coerceIn(0, kick.size)
            val b = (until / hopMs).roundToInt().coerceIn(a, kick.size)
            fun mean(v: FloatArray) = if (b > a && v.size >= b) (a until b).sumOf { v[it].toDouble() } / (b - a) else 0.0
            return doubleArrayOf(ln(level(from, until) + 1e-7), 1.2 * ln(mean(kick) + 0.02), 0.8 * ln(mean(snare) + 0.02))
        }
        val news = spots.map { s ->
            if (s.atMs < reach * 0.35 || s.atMs > loud.size * hopMs - reach * 0.35) 0.0 else {
                val a = tone(max(0.0, s.atMs - reach), s.atMs - 30)
                val b = tone(s.atMs, s.atMs + reach)
                a.indices.sumOf { abs(b[it] - a[it]) }
            }
        }
        val least = 2.3 - 1.7 * amount
        return spots.indices.filter { i -> news[i] >= least && spots.indices.none { it != i && abs(spots[it].atMs - spots[i].atMs) < reach * 0.8 && (news[it] > news[i] || news[it] == news[i] && it < i) } }
            .map { BeatHit(spots[it].atMs, (news[it] / 4).toFloat().coerceIn(0.5f, 1f)) }
    }

    fun smart(amount: Float): List<BeatHit> {
        if (beats.isEmpty()) return levels.getOrNull((amount * 4).roundToInt().coerceIn(0, levels.lastIndex)).orEmpty()
        val out = ArrayList<BeatHit>()
        val first = bars.mapTo(HashSet()) { it.atMs }
        val second = levels.getOrNull(1).orEmpty().mapTo(HashSet()) { it.atMs }
        val third = beats.mapTo(HashSet()) { it.atMs }
        val turns = parts(0.5f)
        for (hit in hits + beats.filter { b -> hits.none { abs(it.atMs - b.atMs) < 1 } }) {
            val push = energy(hit.atMs) * 0.55f + amount * 0.9f - 0.32f
            val rank = when (hit.atMs) { in first -> 0.02f; in second -> 0.22f; in third -> 0.46f; else -> 0.84f }
            val weak = (0.62f - hit.strength).coerceAtLeast(0f) * 0.5f
            val drum = if (rank > 0.8f && hit.strength < 0.7f) 0.3f else 0f
            if (rank + weak + drum <= push + 0.12f || rank < 0.1f && hit.strength > 0.3f && amount > 0.1f || turns.any { abs(it.atMs - hit.atMs) < 30 }) out += hit
        }
        return out.sortedBy { it.atMs }.fold(ArrayList<BeatHit>()) { kept, hit -> if (kept.isEmpty() || hit.atMs - kept.last().atMs >= 110) kept += hit else if (hit.strength > kept.last().strength + 0.1f) kept[kept.lastIndex] = hit; kept }
    }

    fun pick(kind: MarkKind, amount: Float): List<BeatHit> = when (kind) {
        MarkKind.Smart -> smart(amount)
        MarkKind.Beats -> levels.getOrNull((amount * 4).roundToInt().coerceIn(0, levels.lastIndex)).orEmpty()
        MarkKind.Kicks -> drum(kick, snare, amount)
        MarkKind.Snares -> drum(snare, kick, amount)
        MarkKind.Parts -> parts(amount)
    }
}
