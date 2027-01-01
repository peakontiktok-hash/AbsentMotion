package app.absentmotion

import app.absentmotion.ai.Clarity
import app.absentmotion.ai.ClarityWork
import app.absentmotion.ai.EnhanceMode
import app.absentmotion.ai.EnhanceOptions
import app.absentmotion.ai.Joint
import app.absentmotion.ai.Limb
import app.absentmotion.ai.cutLimbs
import app.absentmotion.ai.lookAt
import app.absentmotion.engine.SpaceEye
import app.absentmotion.engine.SpaceView
import app.absentmotion.media.CameraSolver
import app.absentmotion.media.Sight
import app.absentmotion.model.Animations
import app.absentmotion.model.CurveIdea
import app.absentmotion.model.Easing
import app.absentmotion.model.Keyframe
import app.absentmotion.model.MotionSlot
import app.absentmotion.model.Scene
import app.absentmotion.model.TextMotions
import app.absentmotion.model.curveTips
import app.absentmotion.model.fillColor
import app.absentmotion.model.withContent
import app.absentmotion.model.withLetterColor
import app.absentmotion.model.letterColors
import app.absentmotion.model.LetterColor
import app.absentmotion.model.flowed
import app.absentmotion.model.curvePlan
import app.absentmotion.model.glided
import app.absentmotion.model.joins
import app.absentmotion.model.keyframes
import app.absentmotion.model.withAnimation
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class StudioToolsTest {
    @Test fun lookingAroundKeepsTheEyeAndWalkingGoesWhereItLooks() {
        val view = SpaceView(50f, 10f, 1.3f, 40f, 5f, -90f)
        val eye = SpaceEye(view, 1920, 1080)
        SpaceEye(view.looked(120f, -60f, 1920, 1080), 1920, 1080).place.forEachIndexed { i, v -> assertEquals(eye.place[i], v, 0.01f) }
        val ahead = SpaceEye(view.walked(0f, 0f, 100f), 1920, 1080).place
        val seen = eye.seen(FloatArray(3) { eye.place[it] + (ahead[it] - eye.place[it]) * 5 })!!
        assertEquals(960f, seen[0], 0.05f)
        assertEquals(540f, seen[1], 0.05f)
        assertTrue(SpaceEye(view.walked(0f, 50f, 0f), 1920, 1080).place[1] < eye.place[1])
    }

    private val path = listOf(Keyframe(0f, "0,0"), Keyframe(0.2f, "100,0", "cubicBezier 0.7 0.0 0.84 0.0"), Keyframe(0.6f, "300,0"), Keyframe(1f, "300,200", "cubicBezier 0.16 1.0 0.3 1.0"))

    @Test fun theHelperJoinsTheSpeedOfNeighbouringKeyframes() {
        assertFalse(path.joins(2).startsSmooth)
        val best = path.curveTips(2).first()
        assertEquals(CurveIdea.Through, best.idea)
        assertTrue(best.best)
        val joined = path.toMutableList().also { it[2] = it[2].copy(e = best.easing.toString()) }.joins(2)
        assertTrue("${joined.start} ${joined.end}", joined.startsSmooth && joined.endsSmooth)
        val all = path.glided()
        for (i in 1..3) all.joins(i).let { assertTrue("$i: ${it.start} ${it.end}", it.startsSmooth && it.endsSmooth) }
        assertEquals(path.map { it.v }, all.map { it.v })
        assertTrue(path.curveTips(2, 0.4f, listOf("Scale" to Easing.parse("cubicBezier 0.2 0.1 0.3 1.0"))).any { it.idea == CurveIdea.Match && it.from == "Scale" })
    }

    @Test fun theTrainedHelperPlansThisGraphAndTheNext() {
        val one = listOf(Keyframe(0f, "0,0"), Keyframe(1f, "300,0")).curvePlan(1, 1f)!!
        assertEquals(null, one.next)
        assertEquals(0.361f, one.now.p[0], 0.01f)
        assertEquals(0f, one.now.p[1], 0.001f)
        assertEquals(1f, one.now.p[3], 0.001f)
        val line = listOf(Keyframe(0f, "0,0"), Keyframe(0.3f, "100,0", "cubicBezier 0.4 0.0 0.7 0.8"), Keyframe(0.6f, "220,10"), Keyframe(1f, "300,60"))
        val plan = line.curvePlan(2, 2f)!!
        val applied = line.toMutableList().also { it[2] = it[2].copy(e = plan.now.toString()); it[3] = it[3].copy(e = plan.next.toString()) }
        for (i in 2..3) applied.joins(i).let { assertTrue("$i: ${it.start} ${it.end}", it.startsSmooth && it.endsSmooth) }
        val turned = listOf(Keyframe(0f, "0"), Keyframe(0.5f, "100"), Keyframe(1f, "0")).flowed(2f)
        assertEquals(1f, Easing.parse(turned[1].e).p[3], 0.001f)
        val all = line.flowed(2f)
        for (i in 1..3) all.joins(i).let { assertTrue("$i: ${it.start} ${it.end}", it.startsSmooth && it.endsSmooth) }
        assertEquals(line.map { it.v }, all.map { it.v })
    }

    @Test fun letterColorsFollowTheText() {
        val red = 0xFFFF0000.toInt()
        val start = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="1000"><text id="1" startTime="0" endTime="1000"><content>Hello you</content></text></scene>""").layer(1)!!
        val colored = start.withLetterColor(6, 9, red)
        assertEquals(listOf(LetterColor(6, 9, red)), colored.letterColors)
        assertEquals(listOf(LetterColor(10, 13, red)), colored.withContent("Hey, Hello you".drop(0)).letterColors.map { it.copy(from = it.from - 1, to = it.to - 1) })
        assertEquals(listOf(LetterColor(3, 6, red)), colored.withContent("Hi you").letterColors)
        assertEquals(emptyList<LetterColor>(), colored.withContent("Hello").letterColors)
        assertEquals(listOf(LetterColor(6, 7, red), LetterColor(8, 9, red)), colored.withLetterColor(7, 8, colored.fillColor).letterColors)
    }

    @Test fun clarityIsSavedWithTheEnhanceOptions() {
        for (tune in listOf(null, Clarity(), Clarity(false, 10, 20, 30, 40, 50, 60))) for (mode in EnhanceMode.entries) {
            val options = EnhanceOptions(mode, max = true, tune = tune)
            assertEquals(options, EnhanceOptions.parse(options.xml))
            assertEquals(tune != null, options.forPlatform(image = false, desktop = true).max)
        }
    }

    @Test fun clarityRemovesNoiseKeepsStillVideoSteadyAndSeesCuts() = runBlocking {
        val w = 96
        val h = 64
        fun clean(x: Int, y: Int, other: Boolean) = if (other) 200 - y else 60 + (if ((x / 16 + y / 16) % 2 == 0) 90 else 0)
        val random = Random(3)
        fun frame(other: Boolean) = IntArray(w * h) { i -> val v = (clean(i % w, i / w, other) + random.nextInt(-18, 19)).coerceIn(0, 255); (255 shl 24) or (v shl 16) or (v shl 8) or v }
        fun error(a: IntArray, other: Boolean) = a.indices.sumOf { abs((a[it] and 255) - clean(it % w, it / w, other)).toDouble() } / a.size
        assertTrue(lookAt(frame(false), w, h).noise > 4f)
        val work = ClarityWork(Clarity(false, noise = 60, steady = 70), w, h, 1)
        var last = IntArray(0)
        repeat(6) { val now = work.clean(frame(false)); last = work.finish(now, now) }
        val before = error(frame(false), false)
        assertTrue("${error(last, false)} of $before", error(last, false) < before * 0.45)
        assertEquals(0, work.cuts)
        val cut = work.clean(frame(true))
        assertEquals(1, work.cuts)
        assertTrue(error(work.finish(cut, cut), true) < before * 0.9)
    }

    @Test fun aCharacterIsCutAtItsJoints() = runBlocking {
        val w = 200
        val h = 300
        val argb = IntArray(w * h)
        fun box(x0: Int, y0: Int, x1: Int, y1: Int, colour: Long) { for (y in y0 until y1) for (x in x0 until x1) argb[y * w + x] = colour.toInt() }
        box(80, 10, 120, 60, 0xFFE0B090)
        box(70, 60, 130, 160, 0xFF3060C0)
        box(20, 66, 72, 86, 0xFFC04040); box(128, 66, 180, 86, 0xFFC04040)
        box(74, 160, 96, 290, 0xFF303050); box(104, 160, 126, 290, 0xFF303050)
        val pose = mapOf(
            Joint.Crown to (100f to 12f), Joint.Neck to (100f to 60f), Joint.ShoulderL to (74f to 76f), Joint.ElbowL to (50f to 76f), Joint.WristL to (32f to 76f), Joint.HandL to (21f to 76f),
            Joint.ShoulderR to (126f to 76f), Joint.ElbowR to (150f to 76f), Joint.WristR to (168f to 76f), Joint.HandR to (179f to 76f),
            Joint.HipL to (85f to 158f), Joint.KneeL to (85f to 220f), Joint.AnkleL to (85f to 275f), Joint.ToeL to (85f to 288f),
            Joint.HipR to (115f to 158f), Joint.KneeR to (115f to 220f), Joint.AnkleR to (115f to 275f), Joint.ToeR to (115f to 288f),
        )
        val pieces = cutLimbs(argb, w, h, pose, Limb.entries.toSet())
        assertEquals(Limb.entries.toSet(), pieces.map { it.limb }.toSet())
        fun piece(limb: Limb) = pieces.first { it.limb == limb }.pixels
        assertTrue(piece(Limb.ForearmL)[76 * w + 36] != 0 && piece(Limb.UpperArmL)[76 * w + 36] == 0)
        assertTrue(piece(Limb.ShinR)[250 * w + 115] != 0 && piece(Limb.ThighR)[250 * w + 115] == 0)
        assertTrue(piece(Limb.Torso)[110 * w + 100] != 0 && piece(Limb.Head)[30 * w + 100] != 0)
        for (p in argb.indices) assertEquals("pixel $p", argb[p] != 0, pieces.any { it.pixels[p] != 0 })
        assertTrue(listOf(Limb.ThighL, Limb.ShinL).all { piece(it)[220 * w + 85] != 0 })
        assertEquals(50f, pieces.first { it.limb == Limb.ForearmL }.pivotX, 0f)
    }

    @Test fun theCameraPathComesBackFromMovingPoints() {
        val random = Random(4)
        val points = List(140) { doubleArrayOf(random.nextDouble(-4.0, 4.0), random.nextDouble(-2.5, 2.5), random.nextDouble(4.0, 11.0)) }
        val focal = 640.0
        val frames = 50
        fun eye(k: Int) = doubleArrayOf(1.4 * k / frames, -0.1 * sin(k / 9.0), 0.8 * k / frames)
        fun yaw(k: Int) = -0.12 * k / frames
        val sights = points.mapNotNull { p ->
            val s = Sight(0)
            for (k in 0 until frames) {
                val e = eye(k)
                val x = p[0] - e[0]
                val z = p[2] - e[2]
                val u = cos(yaw(k)) * x + sin(yaw(k)) * z
                val d = -sin(yaw(k)) * x + cos(yaw(k)) * z
                val sx = focal * u / d + 319.5
                val sy = focal * (p[1] - e[1]) / d + 179.5
                if (sx !in 0.0..639.0 || sy !in 0.0..359.0) break
                s.x += (sx + random.nextDouble(-0.15, 0.15)).toFloat()
                s.y += (sy + random.nextDouble(-0.15, 0.15)).toFloat()
            }
            s.takeIf { it.x.size > 5 }
        }
        val solved = CameraSolver(sights, frames, 640, 360).solve()
        assertNotNull(solved)
        solved!!
        assertFalse(solved.turnsOnly)
        assertEquals(focal, solved.focal, focal * 0.05)
        val end = solved.shots.last().eye
        val truth = eye(frames - 1)
        val k = (0..2).sumOf { end[it] * truth[it] } / (0..2).sumOf { end[it] * end[it] }
        assertTrue(k > 0)
        for (i in 0..2) assertEquals(truth[i], end[i] * k, 0.06)
    }

    @Test fun aPanHasNoDepth() {
        val random = Random(6)
        val sights = List(120) {
            val a = random.nextDouble(-0.6, 0.6)
            val b = random.nextDouble(-0.25, 0.25)
            val s = Sight(0)
            for (k in 0 until 30) {
                val at = a - 0.005 * k
                s.x += (600 * kotlin.math.tan(at) + 319.5).toFloat()
                s.y += (600 * kotlin.math.tan(b) / cos(at) + 179.5).toFloat()
            }
            s
        }
        assertTrue(CameraSolver(sights, 30, 640, 360).solve()!!.turnsOnly)
    }

    @Test fun textAnimationsAreEditableEffects() {
        val scene = Scene.parse("""<scene width="1080" height="1080" fps="30" totalTime="3000"><text id="1" startTime="0" endTime="3000" size="90"><content>Hello you</content><transform><location value="540,540,0"/></transform></text></scene>""")
        assertEquals(37, TextMotions.All.size)
        assertEquals(TextMotions.All.size, TextMotions.All.map { it.id }.toSet().size)
        assertTrue(TextMotions.All.none { it.id in Animations.InOut.map { m -> m.id } })
        for (motion in TextMotions.All) {
            for (fx in motion.fx) {
                val params = JSONObject(TestData.project.resolve("shared/assets/effects/${fx.id.removePrefix("absent.")}.json").readText()).getJSONArray("params")
                val names = (0 until params.length()).map { params.getJSONObject(it).getString("id") }
                for (name in fx.keyed.keys + fx.fixed.keys) assertTrue("${motion.id}: $name", name in names)
            }
            for (slot in listOf(MotionSlot.In, MotionSlot.Out)) {
                val done = scene.withAnimation(1, slot, motion.id, 1200)
                val made = done.layer(1)!!.node.children.filter { it.name == "effect" }
                assertEquals(motion.fx.map { it.id }, made.map { it["id"] })
                for (effect in made) if (effect["id"] == "absent.texttransform") assertEquals("1", effect.children.first { it["name"] == "version" }["value"])
                assertTrue(made.all { effect -> effect.children.any { it.keyframes.size == 2 } })
                assertEquals(scene.node, done.withAnimation(1, slot, null, 0).node)
            }
        }
    }
}
