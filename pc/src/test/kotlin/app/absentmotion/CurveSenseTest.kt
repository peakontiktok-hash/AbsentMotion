package app.absentmotion

import app.absentmotion.editor.EdgePicture
import app.absentmotion.editor.SmartRegion
import app.absentmotion.editor.bridged
import app.absentmotion.model.CurveReason
import app.absentmotion.model.CurveScene
import app.absentmotion.model.Keyframe
import app.absentmotion.model.curveChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class CurveSenseTest {
    private fun keys(vararg k: Pair<Float, String>) = k.map { Keyframe(it.first, it.second) }
    private fun scene(property: String, kind: String = "shape", children: Int = 0, camera: Boolean = false, ms: Float = 2000f, beats: List<Int> = emptyList(), name: String = "") = CurveScene(property, kind, 1080f, 1920f, 100f, 100f, children, camera, name = name, layerMs = ms, beats = beats)
    @Test fun curvesAreMadeFromTheMotionItself() {
        val scenes = listOf("short" to keys(0f to "500,900,0", 0.15f to "560,900,0"), "far" to keys(0f to "150,300,0", 0.15f to "900,1700,0"), "slow" to keys(0f to "150,300,0", 1f to "900,1700,0"), "middle" to keys(0f to "150,300,0", 0.5f to "900,900,0"))
        val made = scenes.map { (_, k) -> k.curveChoices(1, scene("location")) }
        for ((i, list) in made.withIndex()) {
            assertTrue("${scenes[i].first}: ${list.size}", list.size >= 4)
            for (c in list) assertTrue("${c.reason} ${c.now}", c.now.p.all { it.isFinite() })
            assertEquals(list.size, list.map { it.now }.toSet().size)
        }
        assertEquals("${made.map { it.first().now }}", made.size, made.map { it.first().now }.toSet().size)
        val calm = scenes[3].second.curveChoices(1, scene("location"), 0.1f).first().now
        val wild = scenes[3].second.curveChoices(1, scene("location"), 0.9f).first().now
        fun steep(e: app.absentmotion.model.Easing) = (1..40).maxOf { e.at(it / 40f) - e.at((it - 1) / 40f) }
        assertTrue("$calm $wild", steep(wild) > steep(calm) * 1.3f)
        assertEquals(6, (0 until 6).map { scenes[3].second.curveChoices(1, scene("location"), 0.5f, it).first().now }.toSet().size)
        val through = keys(0f to "100,900,0", 0.3f to "500,900,0", 0.6f to "900,900,0")
        val first = through[1].copy(e = "cubicBezier 0.3 0.1 0.7 0.5")
        val follow = listOf(through[0], first, through[2]).curveChoices(2, scene("location")).first { it.reason == CurveReason.Follow }.now
        val leaving = (1f - app.absentmotion.model.Easing.parse(first.e).at(0.98f)) / 0.02f
        assertTrue("$follow starts at ${follow.at(0.02f) / 0.02f}, came with $leaving", abs(follow.at(0.02f) / 0.02f - leaving) < 0.7f)
        val over = scenes[3].second.curveChoices(1, scene("location")).first { it.reason == CurveReason.Over }.now
        val top = (1..100).maxOf { over.at(it / 100f) }
        assertTrue("$over $top", top in 1.015f..1.35f)
    }

    private fun why(list: List<Keyframe>, end: Int, scene: CurveScene) = list.curveChoices(end, scene).first().reason

    @Test fun eachSituationGetsItsOwnCurve() {
        val found = linkedMapOf(
            "enter" to (why(keys(0f to "-200,900,0", 0.3f to "540,900,0"), 1, scene("location")) to CurveReason.Enter),
            "exit" to (why(keys(0f to "540,900,0", 0.3f to "540,2200,0"), 1, scene("location")) to CurveReason.Exit),
            "pop" to (why(keys(0f to "0,0", 0.2f to "1,1"), 1, scene("scale")) to CurveReason.Pop),
            "shrink away" to (why(keys(0f to "1,1", 0.2f to "0,0"), 1, scene("scale")) to CurveReason.Exit),
            "slow zoom" to (why(keys(0f to "1,1", 1f to "1.1,1.1"), 1, scene("scale", ms = 5000f)) to CurveReason.Drift),
            "fade" to (why(keys(0f to "0", 0.2f to "1"), 1, scene("opacity")) to CurveReason.Fade),
            "spin" to (why(keys(0f to "0", 1f to "720"), 1, scene("rotation")) to CurveReason.Turn),
            "swing" to (why(keys(0f to "-10", 0.3f to "10", 0.6f to "-10", 0.9f to "10"), 2, scene("rotation")) to CurveReason.Sway),
            "through" to (why(keys(0f to "300,300,0", 0.3f to "500,500,0", 0.7f to "700,900,0", 1f to "800,1100,0"), 2, scene("location")) to CurveReason.Flow),
            "whip" to (why(keys(0f to "200,900,0", 0.1f to "900,900,0"), 1, scene("location")) to CurveReason.Whip),
            "beat" to (why(keys(0f to "300,300,0", 0.25f to "600,500,0"), 1, scene("location", beats = listOf(500))) to CurveReason.Hit),
            "camera null" to (why(keys(0f to "540,960,0", 0.5f to "800,700,0"), 1, scene("location", "nullobj", 1, true)) to CurveReason.Travel),
            "group null" to (why(keys(0f to "540,960,0", 0.5f to "800,700,0"), 1, scene("location", "nullobj", 3)) to CurveReason.Lead),
        )
        assertEquals(emptyList<String>(), found.filter { (_, v) -> v.first != v.second }.map { (k, v) -> "$k: ${v.first}, wanted ${v.second}" })
        val looks = listOf(keys(0f to "-200,900,0", 0.3f to "540,900,0") to scene("location"), keys(0f to "540,900,0", 0.3f to "540,2200,0") to scene("location"), keys(0f to "0,0", 0.2f to "1,1") to scene("scale"), keys(0f to "540,960,0", 0.5f to "800,700,0") to scene("location", "nullobj", 1, true), keys(0f to "0", 1f to "720") to scene("rotation"))
        assertEquals(looks.size, looks.map { (k, s) -> k.curveChoices(1, s).first().now.toString() }.toSet().size)
        for ((k, s) in looks) assertTrue(k.curveChoices(1, s).size >= 2)
    }

    @Test fun theBucketFillsTheShapeAndLeavesTheIslandOpen() {
        val w = 120
        val h = 100
        val pixels = ByteArray(w * h * 4)
        fun far(x: Int, y: Int, cx: Int, cy: Int) = hypot((x - cx).toFloat(), (y - cy).toFloat())
        for (y in 0 until h) for (x in 0 until w) if (abs(far(x, y, 60, 50) - 40) < 2f || abs(far(x, y, 70, 50) - 12) < 2f) for (k in 0 until 4) pixels[(y * w + x) * 4 + k] = -1
        val region = SmartRegion(EdgePicture(w, h, pixels, 1f), 0.12f)
        region.pour(40.5f, 50.5f, 1)
        val loops = bridged(region.outlines(0.6f, holes = true))
        assertEquals(1, loops.size)
        fun turns(px: Float, py: Float): Int {
            var n = 0
            val p = loops[0]
            for (i in p.indices step 2) {
                val j = (i + 2) % p.size
                val cross = (p[j] - p[i]) * (py - p[i + 1]) - (px - p[i]) * (p[j + 1] - p[i + 1])
                if (p[i + 1] <= py && p[j + 1] > py && cross > 0) n++ else if (p[i + 1] > py && p[j + 1] <= py && cross < 0) n--
            }
            return n
        }
        assertTrue(turns(40.3f, 50.3f) != 0 && turns(60.3f, 85.3f) != 0)
        assertEquals(0, turns(70.3f, 50.3f))
        assertEquals(0, turns(5.3f, 5.3f))
    }
}
