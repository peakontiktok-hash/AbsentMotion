package app.absentmotion

import app.absentmotion.audio.Beats
import app.absentmotion.audio.MarkKind
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class SongMarksTest {
    private val rate = 24000
    private val gap = 0.5

    private fun song(): FloatArray {
        val noise = Random(4)
        val out = FloatArray(rate * 32)
        fun add(at: Double, length: Double, sound: (Double) -> Double) { val from = (at * rate).toInt(); for (i in 0 until (length * rate).toInt()) if (from + i < out.size) out[from + i] += sound(i / rate.toDouble()).toFloat() }
        for (b in 0 until 64) {
            val t = b * gap
            val loud = b in 24 until 56
            add(t, 0.45) { s -> 0.05 * sin(2 * PI * 220 * s) * exp(-4 * s) }
            if (!loud) { if (b % 4 == 0) add(t, 0.3) { s -> 0.16 * sin(2 * PI * 330 * s) * exp(-9 * s) }; continue }
            if (b % 2 == 0) add(t, 0.25) { s -> 0.75 * sin(2 * PI * (50 + 70 * exp(-30 * s)) * s) * exp(-14 * s) }
            else add(t, 0.18) { s -> 0.42 * (noise.nextDouble() * 2 - 1) * exp(-22 * s) }
            add(t + gap / 2, 0.05) { s -> 0.09 * (noise.nextDouble() * 2 - 1) * exp(-70 * s) }
        }
        return out
    }

    @Test fun marksFollowTheSong() {
        val marks = Beats.analyze(song(), rate).marks()
        fun near(list: List<Double>, wanted: List<Double>) = wanted.count { w -> list.any { abs(it - w) < 0.05 } } / wanted.size.toDouble()
        val kicks = marks.pick(MarkKind.Kicks, 0.5f).map { it.atMs / 1000 }
        val snares = marks.pick(MarkKind.Snares, 0.5f).map { it.atMs / 1000 }
        val trueKicks = (24 until 56 step 2).map { it * gap }
        val trueSnares = (25 until 56 step 2).map { it * gap }
        assertTrue("kicks $kicks", near(kicks, trueKicks) > 0.9 && near(trueKicks, kicks) > 0.65)
        assertTrue("snares $snares", near(snares, trueSnares) > 0.9 && near(trueSnares, snares) > 0.8)
        val parts = marks.parts().map { it.atMs / 1000 }
        assertTrue("parts $parts", parts.size <= 4 && near(parts, listOf(12.0, 28.0)) == 1.0)
        val smart = marks.smart(0.5f).map { it.atMs / 1000 }
        val quiet = smart.count { it in 1.0..11.0 } / 10.0
        val busy = smart.count { it in 13.0..27.0 } / 14.0
        assertTrue("quiet $quiet busy $busy $smart", quiet < 1.1 && busy > 1.5)
        val counts = (0..4).map { marks.smart(it / 4f).size }
        assertTrue("$counts", counts.zipWithNext().all { (a, b) -> b >= a } && counts[4] > counts[0] * 1.5)
    }
}
