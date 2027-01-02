package app.absentmotion.pc

import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.editor.remapHere
import app.absentmotion.editor.axesOf
import app.absentmotion.editor.standing
import app.absentmotion.editor.stackCamera
import app.absentmotion.editor.withCameraStack
import app.absentmotion.editor.StackNames
import app.absentmotion.editor.overlayPreview
import app.absentmotion.model.withLetterColor
import app.absentmotion.model.Overlays
import app.absentmotion.editor.CameraTrackSpot
import app.absentmotion.editor.CameraTrackResult
import app.absentmotion.R
import app.absentmotion.room.RoomCrypto
import app.absentmotion.model.RemapMove
import app.absentmotion.library.sealPart
import app.absentmotion.library.openPart
import app.absentmotion.library.isParcel
import app.absentmotion.editor.AssistKit
import app.absentmotion.model.VideoTiming
import app.absentmotion.library.parcelKey
import app.absentmotion.assist.AssistStep
import app.absentmotion.ui.export.qrPicture
import app.absentmotion.library.projectQrLinks
import app.absentmotion.library.projectFileLink
import app.absentmotion.ai.AiEnhance
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.BestCutout
import app.absentmotion.ai.Clarity
import app.absentmotion.ai.EnhanceMode
import app.absentmotion.ai.EnhanceOptions
import app.absentmotion.ai.Joint
import app.absentmotion.ai.Limb
import app.absentmotion.ai.sizedPose
import app.absentmotion.ai.paintLimbs
import app.absentmotion.ai.limbLabels
import app.absentmotion.ai.LimbStroke
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.Strings
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addLimbs
import app.absentmotion.editor.addTrackedCamera
import app.absentmotion.editor.easing
import app.absentmotion.editor.openEasing
import app.absentmotion.editor.trackCamera
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.TextMotions
import app.absentmotion.model.joins
import app.absentmotion.model.keyframes
import app.absentmotion.model.withAnimation
import app.absentmotion.model.MotionSlot
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.ui.editor.SpaceWalk
import app.absentmotion.ui.editor.openTool
import app.absentmotion.ui.home.SplitSource
import app.absentmotion.ui.home.limbParts
import app.absentmotion.ui.home.readLimbPicture
import app.absentmotion.ui.home.saveLimbs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.hypot
import app.absentmotion.editor.EditorPanel
import app.absentmotion.model.XmlNode
import app.absentmotion.Judge

@OptIn(ExperimentalTestApi::class)
class DeskStudioToolsTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
    private val dir = File("build/ui-shots/puppet").also { it.mkdirs() }
    private val clip = File("src/test/resources/camera-track.mp4").absoluteFile

    private class Desk(val ui: SkikoComposeUiTest, val app: DeskAppState, val editor: EditorState, val dir: File) {
        fun settle(times: Int = 4) = with(ui) { repeat(times) { mainClock.advanceTimeBy(300); Thread.sleep(120); waitForIdle() } }
        fun shot(name: String) = with(ui) { ImageIO.write(onAllNodes(isRoot()).fetchSemanticsNodes().indices.last().let { onAllNodes(isRoot())[it] }.captureToImage().toAwtImage(), "png", dir.resolve("$name.png")) }
        fun <T> work(block: suspend () -> T): T {
            var result: Result<T>? = null
            CoroutineScope(Dispatchers.Default).launch { result = runCatching { block() } }
            ui.waitUntil(timeoutMillis = 400_000) { ui.waitForIdle(); Thread.sleep(50); result != null }
            return result!!.getOrThrow()
        }
    }

    private fun desk(name: String, xml: String, test: Desk.() -> Unit) {
        System.setProperty("am.data", File("build/studio-tools-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse(xml))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() }
            Desk(this, app, app.editor!!, dir).test()
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }

    private fun BufferedImage.middleOf(pick: (Int, Int, Int) -> Boolean): Pair<Float, Float>? {
        var sx = 0L
        var sy = 0L
        var n = 0
        for (y in 0 until height) for (x in 0 until width) getRGB(x, y).let { c -> if (pick(c shr 16 and 255, c shr 8 and 255, c and 255)) { sx += x; sy += y; n++ } }
        return if (n < 12) null else sx / n.toFloat() to sy / n.toFloat()
    }

    private val moving = """<scene width="600" height="600" fps="30" totalTime="3000" bgcolor="#ff202020"><shape id="7" startTime="0" endTime="3000" fillType="color" s=".rect"><transform>
        <location><kf t="0.000000" v="100,300,0"/><kf t="0.300000" v="200,300,0" e="cubicBezier 0.7 0.0 0.84 0.0"/><kf t="0.700000" v="420,300,0"/><kf t="1.000000" v="420,120,0" e="cubicBezier 0.16 1.0 0.3 1.0"/></location>
        <scale><kf t="0.300000" v="1,1"/><kf t="0.700000" v="1.6,1.6" e="cubicBezier 0.2 0.1 0.3 1.0"/></scale></transform>
        <property name="size" type="vec2" value="40,40"/><fillColor value="#ff30c0ff"/></shape></scene>"""

    @Test fun walkingMovesTheEyeWithKeysAndTheStick() = desk("walk", moving) {
        ui.onNodeWithTag("space-switch").performClick()
        settle()
        ui.onAllNodesWithContentDescription(Strings.get(R.string.walk_mode)).onFirst().performClick()
        settle(2)
        assertTrue(SpaceWalk.on)
        shot("walk-mode")
        val from = editor.spaceView!!
        ui.mainClock.autoAdvance = false
        ui.onNodeWithTag("walk-up").performMouseInput { moveTo(center); press() }
        repeat(20) { ui.mainClock.advanceTimeByFrame() }
        ui.onNodeWithTag("walk-up").performMouseInput { release() }
        ui.mainClock.advanceTimeByFrame()
        ui.mainClock.autoAdvance = true
        settle(1)
        val up = editor.spaceView!!
        assertTrue("${from.panY} to ${up.panY}", up.panY < from.panY - 5f && up.yaw == from.yaw && up.distance == from.distance)
        ui.mainClock.autoAdvance = false
        ui.onNodeWithTag("walk-pad").performMouseInput { moveTo(centerRight - androidx.compose.ui.geometry.Offset(4f, 0f)); press() }
        repeat(20) { ui.mainClock.advanceTimeByFrame() }
        ui.onNodeWithTag("walk-pad").performMouseInput { release() }
        ui.mainClock.advanceTimeByFrame()
        ui.mainClock.autoAdvance = true
        settle(1)
        assertTrue(hypot(editor.spaceView!!.panX - up.panX, editor.spaceView!!.panZ - up.panZ) > 5f)
        val still = editor.spaceView!!
        settle(2)
        assertEquals(still, editor.spaceView)
    }

    @Test fun theGraphHelperSuggestsAndApplies() = desk("graph", moving) {
        ui.runOnIdle { editor.selectedId = 7; editor.frame = 45 }
        settle(2)
        ui.runOnIdle {
            editor.panel = EditorPanel.MoveTransform
        }
        settle(3)
        ui.runOnIdle { editor.openEasing(editor.scene.layer(7)!!, PropRef.Location) }
        settle(3)
        fun keys() = editor.scene.layer(7)!!.keyframes(PropRef.Location)
        assertTrue(!keys().joins(2).startsSmooth)
        ui.onNodeWithTag("curve-helper").performClick()
        settle(2)
        shot("graph-helper")
        ui.onNodeWithTag("curve-choice-1").assertExists()
        ui.onNodeWithTag("curve-apply").performClick()
        settle(2)
        val first = keys()[2].e
        assertTrue(first != null)
        ui.onNodeWithTag("curve-choice-1").performClick()
        settle(1)
        ui.onNodeWithTag("curve-apply").performClick()
        settle(2)
        assertTrue(keys()[2].e != first)
        shot("graph-helper-flow")
        ui.onNodeWithTag("curve-smooth-all").performClick()
        settle(2)
        for (i in 1..3) assertTrue(keys().joins(i).let { it.startsSmooth && it.endsSmooth })
    }

    private val words = """<scene width="640" height="360" fps="30" totalTime="3000" bgcolor="#ff101828"><text id="1" startTime="0" endTime="3000" fillType="color" size="24" wrapWidth="600" align="center"><transform><location value="320,180,0"/></transform><fillColor value="#ffffffff"/><content>Smooth motion</content></text></scene>"""

    @Test fun coloringSomeLettersChangesOnlyThem() = desk("letters", words) {
        val file = File("build/letters.png").absoluteFile
        ui.runOnIdle { editor.selectedId = 1; editor.editSelected { it.withLetterColor(0, 6, 0xFFFF2020.toInt()) } }
        assertTrue(work { app.engine.stillPng(editor.scene, 500, 640, 360, file) })
        val seen = ImageIO.read(file)
        ImageIO.write(seen, "png", dir.resolve("letter-colors.png"))
        fun count(from: Int, to: Int, match: (Color) -> Boolean) = (0 until 360).sumOf { y -> (from until to).count { x -> match(Color(seen.getRGB(x, y))) } }
        val red = { c: Color -> c.red > 180 && c.green < 90 }
        val white = { c: Color -> c.red > 200 && c.green > 200 }
        assertTrue(count(0, 320, red) > 200)
        assertTrue(count(330, 640, white) > 200)
        assertEquals(0, count(400, 640, red))
    }

    @Test fun theTopazStyleToolShowsARealComparison() {
        val picture = File("build/topaz-in.png").absoluteFile
        ImageIO.write(BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB), "png", picture)
        val uri = picture.toURI().toString()
        desk("topaz", """<scene width="640" height="480" fps="30" totalTime="2000" bgcolor="#ff000000"><media uri="$uri" width="320" height="240" type="image/png"/><shape id="1" startTime="0" endTime="2000" fillType="media" fillImage="$uri" mediaFillMode="fill" s=".rect"><transform><location value="320,240,0"/></transform><property name="size" type="vec2" value="320,240"/></shape></scene>""") {
            ui.runOnIdle { editor.selectedId = 1; editor.openTool("clarity", null) }
            settle(5)
            ui.onNodeWithTag("before-after").assertExists()
            shot("topaz-dialog")
        }
    }

    @Test fun overlaysShowAPreviewAndLandOnTheTimeline() = desk("overlays", moving) {
        val blank = ArrayList<String>()
        val sheet = BufferedImage(6 * 200, 5 * 130, BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics()
        Overlays.All.forEachIndexed { i, overlay ->
            val file = File("build/overlay.png").absoluteFile
            assertTrue(overlay.id, work { app.engine.stillPng(editor.overlayPreview(overlay)!!, 1400, 192, 108, file) })
            val picture = ImageIO.read(file)
            g.drawImage(picture, i % 6 * 200, i / 6 * 130, null)
            g.drawString(overlay.id, i % 6 * 200 + 4, i / 6 * 130 + 122)
            val tones = (0 until 108 step 3).flatMap { y -> (0 until 192 step 3).map { x -> Color(picture.getRGB(x, y)).let { it.red + it.green + it.blue } } }
            if (tones.max() - tones.min() < 24) blank += overlay.id
        }
        ImageIO.write(sheet, "png", dir.resolve("overlays.png"))
        ui.runOnIdle { editor.overlaysOpen = true }
        settle(6)
        shot("overlay-sheet")
        val before = editor.scene.layers.size
        ui.onNodeWithTag("overlay-leak-amber").performClick()
        settle(2)
        assertEquals(before + 1, editor.scene.layers.size)
        assertEquals("screen", editor.scene.layers.last().node["blending"])
        assertEquals(emptyList<String>(), blank)
    }

    private val camera = """<scene width="1280" height="720" fps="30" totalTime="3000" bgcolor="#ff202020"><shape id="3" startTime="0" endTime="3000" fillType="color" s=".rect"><transform><location value="500,420,300"/></transform><fillColor value="#ff2fc0ff"/><property name="size" type="vec2" value="90,90"/></shape><shape id="4" startTime="0" endTime="3000" fillType="color" s=".rect"><transform><location value="860,420,-200"/></transform><fillColor value="#ffffb020"/><property name="size" type="vec2" value="90,90"/></shape><camera id="9" label="Camera 1" startTime="0" endTime="3000" type="perspective" space="solid"><transform><location value="640,360,-1108"><kf t="0.0" v="640,360,-1108"/><kf t="0.4" v="900,300,-900"/><kf t="1.0" v="500,420,-700"/></location><rotation value="0"/><tilt value="0,0"><kf t="0.0" v="0,0"/><kf t="0.4" v="4,-14"/><kf t="1.0" v="-3,10"/></tilt></transform><fov value="60"/></camera></scene>"""

    @Test fun theCameraStackKeepsTheShotAndMovesSmoothly() = desk("camera-stack", camera) {
        val before = editor.scene
        val times = listOf(0, 600, 1200, 2100, 2999)
        fun Scene.view(t: Int) = layer(9)!!.let { standing(it, t).toList() + axesOf(it, t).flatMap { a -> a.toList() } }
        val plain = before.withCameraStack(9, StackNames("a", "b", "c"), flow = false, drift = false)!!.first
        for (t in times) for ((a, b) in before.view(t).zip(plain.view(t))) assertEquals("at $t", a, b, 0.05f)
        val flowing = before.withCameraStack(9, StackNames("a", "b", "c"), flow = true, drift = false)!!.first
        for (t in listOf(0, 2999)) for ((a, b) in before.view(t).zip(flowing.view(t))) assertEquals("flowing at $t", a, b, 1.5f)
        fun Scene.jolt(): Double {
            val path = (0..90).map { view(it * 33) }
            val speed = path.zipWithNext { a, b -> hypot(hypot((b[0] - a[0]).toDouble(), (b[1] - a[1]).toDouble()), (b[2] - a[2]).toDouble()) }
            return speed.zipWithNext { a, b -> kotlin.math.abs(b - a) }.max()
        }
        println("SAID video camera jolt: ${before.jolt()} before, ${flowing.jolt()} stacked")
        assertTrue(flowing.jolt() < before.jolt() * 0.6)
        ui.runOnIdle { editor.selectedId = 9; editor.toggleSpaceView() }
        settle(8)
        shot("space-depth")
        ui.onNodeWithTag("lens-window").performClick()
        settle(3)
        assertTrue(editor.cameraFollow)
        val seen = editor.spaceView
        ui.runOnIdle { editor.frame = 40 }
        settle(4)
        assertTrue(seen != editor.spaceView)
        shot("space-follow")
        ui.runOnIdle { assertTrue(editor.stackCamera(9, flow = true, drift = true)) }
        settle(4)
        assertEquals(6, editor.scene.layers.size)
        shot("camera-stack")
    }

    @Test fun everyTextAnimationRevealsTheText() = desk("words-all", words) {
        val wrong = ArrayList<String>()
        run {
            val start = Scene.parse(words)
            fun render(scene: Scene, t: Int): BufferedImage {
                val file = File("build/words.png").absoluteFile
                assertTrue(work { app.engine.stillPng(scene, t, 320, 180, file) })
                return ImageIO.read(file).let { p -> BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(p, 0, 0, null) } }
            }
            fun ink(i: BufferedImage) = (0 until 180).sumOf { y -> (0 until 320).sumOf { x -> ((i.getRGB(x, y) and 255) - 40).coerceAtLeast(0) } }
            val rest = render(start, 2000)
            val times = listOf(33, 300, 600, 900, 1300, 2100)
            val sheet = BufferedImage(times.size * 322, TextMotions.All.size * 184, BufferedImage.TYPE_INT_RGB)
            val g = sheet.createGraphics()
            TextMotions.All.forEachIndexed { row, motion ->
                val shots = times.map { render(start.withAnimation(1, MotionSlot.In, motion.id, 1800), it) }
                shots.forEachIndexed { x, shot -> g.drawImage(shot, x * 322, row * 184, null) }
                g.color = Color.YELLOW
                g.drawString(motion.id, 4, row * 184 + 14)
                val full = ink(rest).toDouble()
                println("video text ${motion.id}: " + shots.joinToString(" ") { "%.2f".format(ink(it) / full) })
                if (ink(shots.first()) >= full * 0.35) wrong += "${motion.id} starts visible"
                if (kotlin.math.abs(ink(shots.last()) / full - 1) > 0.02) wrong += "${motion.id} ends at ${ink(shots.last()) / full}"
                if (ink(shots[2]) <= ink(shots[0])) wrong += "${motion.id} does not progress"
            }
            TextMotions.All.indices.chunked(10).forEachIndexed { i, rows -> ImageIO.write(sheet.getSubimage(0, rows.first() * 184, sheet.width, rows.size * 184), "png", dir.resolve("text-motions-${i + 1}.png")) }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun textAnimationsOpenFromTheTool() = desk("words", words) {
        ui.runOnIdle { editor.selectedId = 1; editor.openTool("textmotion", null) }
        settle(4)
        shot("text-motions-tab")
        ui.onNodeWithText(Strings.get(R.string.text_motion_unfold)).performClick()
        settle(2)
        assertTrue(editor.scene.layer(1)!!.node["genIn"]!!.contains("text-unfold"))
    }

    @Test fun aTrackedObjectStaysOnTheMarker() {
        val uri = clip.toURI().toString()
        val xml = """<scene width="1920" height="1080" fps="30" totalTime="2000" bgcolor="#ff000000"><media uri="$uri" width="768" height="432" fps="30" duration="2000000" type="video/mp4"/><shape id="1" label="Clip" startTime="0" endTime="2000" fillType="media" fillVideo="$uri" outTime="2000" mediaFillMode="fill" s=".rect"><transform><location value="960,540,0"/></transform><property name="size" type="vec2" value="960,540"/></shape></scene>"""
        desk("camera-track", xml) {
            settle(2)
            val began = System.nanoTime()
            val result = work { trackCamera(android.content.Desk.context, editor.scene, editor.scene.layer(1)!!) {} }
            println("video camera track: ${result.spots.size} points, drift ${result.drift}, fov focal ${result.focal}, ${(System.nanoTime() - began) / 1_000_000} ms")
            assertTrue(!result.path.turnsOnly)
            assertEquals(620f * 2.5f, result.focal, 620f * 2.5f * 0.06f)
            val floor = result.spots.filter { it.v > 0.87f && it.u < 0.62f }
            assertTrue("${floor.size} floor points", floor.isNotEmpty())
            val ground = floor.map { it.y - 540f }.average().toFloat()
            val one = floor.first()
            val reach = one.z + result.focal
            val marker = ((one.v - 0.5f) / (381.9f / 432f - 0.5f)) * ((reach / (one.y - 540f)) * ground)
            val across = (one.y - 540f) / reach / (one.v - 0.5f) * 768f / 432f
            val seen = CameraTrackSpot(406.4f / 768f, 382.4f / 432f, 960f + (406.4f / 768f - 0.5f) * across * marker, 540f + ground, marker - result.focal)
            val placed = CameraTrackResult(result.videoId, result.frames, result.index, result.path, result.focal, result.size, result.spots + seen, result.picture, result.width, result.height, result.drift)
            val spot = placed.spots.lastIndex
            ui.runOnIdle { editor.addTrackedCamera(placed, listOf(spot)) }
            settle(2)
            val point = editor.scene.layers.last { it.kind == "nullobj" }
            val at = placed.spots[spot]
            val dot = Layer(XmlNode("shape", linkedMapOf("id" to "77", "startTime" to "0", "endTime" to "2000", "fillType" to "color", "s" to ".rect", "parent" to "${point.id}"), listOf(
                XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "0,0,0")))),
                XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to "12,12")), XmlNode("fillColor", mapOf("value" to "#ff00ffff")),
            )))
            ui.runOnIdle { editor.edit { it.add(dot) } }
            settle(3)
            println("video spot ${at.x} ${at.y} ${at.z}, cameras ${editor.scene.layers.count { it.kind == "camera" }}")
            val gaps = ArrayList<Pair<Float, Float>>()
            for (frame in listOf(1, 15, 30, 45, 58)) {
                ui.runOnIdle { editor.frame = frame }
                settle(3)
                val picture = work { DesktopEngine(root.resolve("shared/assets"), root).use { engine -> engine.setScene(editor.scene, root); engine.render(frame * 1000 / 30 + 5, 1920, 1080) } }.let { p -> BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(p, 0, 0, null) } }
                if (frame == 1 || frame == 58) ImageIO.write(picture, "png", dir.resolve("camera-track-$frame.png"))
                val red = picture.middleOf { r, g, b -> r > 180 && g < 70 && b < 70 }
                val cyan = picture.middleOf { r, g, b -> r < 70 && g > 200 && b > 200 }
                println("video marker at frame $frame: $red, object: $cyan")
                if (red != null && cyan != null) gaps += cyan.first - red.first to cyan.second - red.second
            }
            shot("camera-track-editor")
            assertEquals(5, gaps.size)
            val slip = gaps.maxOf { hypot(it.first - gaps[0].first, it.second - gaps[0].second) }
            println("video the object slipped at most $slip of 1920 px")
            assertTrue("slipped $slip", slip < 14f)
        }
    }

    private fun character(): File {
        val s = 2
        val image = BufferedImage(600 * s, 900 * s, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val ink = Color(30, 25, 25)
        fun limb(points: List<Pair<Int, Int>>, thick: Int, colour: Color) { for ((t, c) in listOf(thick + 10 to ink, thick to colour)) {
            g.color = c
            g.stroke = BasicStroke(t * s.toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            points.zipWithNext { a, b -> g.drawLine(a.first * s, a.second * s, b.first * s, b.second * s) }
        } }
        fun ball(x: Int, y: Int, rx: Int, ry: Int, colour: Color) { for ((d, c) in listOf(5 to ink, 0 to colour)) { g.color = c; g.fillOval((x - rx - d) * s, (y - ry - d) * s, 2 * (rx + d) * s, 2 * (ry + d) * s) } }
        val skin = Color(235, 190, 150)
        val shirt = Color(50, 90, 190)
        for (w in listOf(-1, 1)) { limb(listOf(300 + w * 38 to 470, 300 + w * 50 to 640, 300 + w * 55 to 790), 48, Color(50, 60, 90)); limb(listOf(300 + w * 55 to 818, 300 + w * 85 to 824), 32, Color(200, 40, 40)) }
        g.color = ink; g.fillRect(228 * s, 232 * s, 144 * s, 258 * s)
        g.color = shirt; g.fillRect(233 * s, 237 * s, 134 * s, 248 * s)
        g.color = Color(240, 220, 220); g.fillRect(233 * s, 330 * s, 134 * s, 20 * s)
        limb(listOf(300 to 215, 300 to 240), 36, skin); ball(300, 140, 70, 85, skin)
        limb(listOf(225 to 262, 170 to 370), 38, shirt); limb(listOf(170 to 370, 290 to 420), 32, skin); ball(290, 420, 22, 22, skin)
        limb(listOf(375 to 262, 450 to 350), 38, shirt); limb(listOf(450 to 350, 520 to 260), 32, skin); ball(520, 260, 22, 22, skin)
        g.dispose()
        return File("build/character.png").absoluteFile.also { ImageIO.write(image, "png", it) }
    }

    @Test fun aCharacterBecomesARig() {
        val file = character()
        val uri = file.toURI().toString()
        val xml = """<scene width="1080" height="1080" fps="30" totalTime="2000" bgcolor="#ffffffff"><media uri="$uri" width="1200" height="1800" type="image/png"/><shape id="1" label="Hero" startTime="0" endTime="2000" fillType="media" fillImage="$uri" mediaFillMode="fill" s=".rect"><transform><location value="540,540,0"/></transform><property name="size" type="vec2" value="330,495"/></shape></scene>"""
        desk("limbs", xml) {
            settle(2)
            fun render() = work { DesktopEngine(root.resolve("shared/assets"), root).use { engine -> engine.setScene(editor.scene, root); engine.render(500, 540, 540) } }.let { p -> BufferedImage(540, 540, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(p, 0, 0, null) } }
            val before = render()
            ui.runOnIdle { editor.selectedId = 1; editor.openTool("limbs", null) }
            settle(4)
            shot("character-sheet")
            ui.onNodeWithTag("rig-cut").performScrollTo().performClick()
            ui.waitUntil(timeoutMillis = 60_000) { ui.waitForIdle(); Thread.sleep(50); ui.onAllNodesWithTag("limb-paint").fetchSemanticsNodes().isNotEmpty() }
            settle(4)
            shot("limb-draw-start")
            for ((name, from, to) in listOf(Triple("Head", 0.1f, 0.16f), Triple("Torso", 0.32f, 0.46f), Triple("ThighL", 0.62f, 0.68f))) {
                ui.onNodeWithTag("limb-pick-$name").performScrollTo().performClick()
                ui.onNodeWithTag("limb-paint").performMouseInput { val side = if (name == "ThighL") -height * 0.05f else 0f; moveTo(Offset(width / 2f + side, height * from)); press(); moveTo(Offset(width / 2f + side, height * (from + to) / 2)); moveTo(Offset(width / 2f + side, height * to)); release() }
                settle(3)
            }
            shot("limb-draw")
            ui.onNodeWithText(Strings.get(R.string.limb_joints)).performClick()
            settle(4)
            shot("limb-screen")
            ui.onNodeWithText(Strings.get(R.string.limb_fix)).performClick()
            settle(3)
            ui.onNodeWithTag("limb-pick-Head").performClick()
            ui.onNodeWithTag("limb-paint").performMouseInput { moveTo(center); press(); moveTo(center + Offset(0f, 30f)); release() }
            settle(4)
            shot("limb-fix")
            ui.runOnIdle { editor.toolOpen = 0 }
            settle(2)
            val context = android.content.Desk.context
            val picture = work { readLimbPicture(context, SplitSource(uri, 0, "Hero", 1)) {} }
            fun p(x: Int, y: Int) = x * picture.width / 600f to y * picture.height / 900f
            val pose = mapOf(Joint.Crown to p(300, 55), Joint.Neck to p(300, 228), Joint.ShoulderL to p(232, 265), Joint.ElbowL to p(172, 368), Joint.WristL to p(268, 410), Joint.HandL to p(305, 428),
                Joint.ShoulderR to p(368, 265), Joint.ElbowR to p(450, 348), Joint.WristR to p(500, 285), Joint.HandR to p(530, 245), Joint.HipL to p(264, 478), Joint.KneeL to p(250, 640), Joint.AnkleL to p(246, 790), Joint.ToeL to p(212, 822),
                Joint.HipR to p(336, 478), Joint.KneeR to p(350, 640), Joint.AnkleR to p(354, 790), Joint.ToeR to p(388, 822))
            val hand = pose.getValue(Joint.ElbowR)
            val painted = LimbStroke(Limb.Torso, picture.width * 0.03f, false, listOf(hand))
            val before0 = limbLabels(picture.look, picture.smallWidth, picture.smallHeight, sizedPose(pose, picture.small), limbParts(true))
            val after0 = before0.copyOf().also { paintLimbs(it, picture.look, picture.smallWidth, picture.smallHeight, listOf(painted), picture.small, limbParts(true)) }
            val spot = (hand.second * picture.small).toInt() * picture.smallWidth + (hand.first * picture.small).toInt()
            assertTrue("${before0[spot]} ${after0[spot]}", before0[spot].toInt() != Limb.Torso.ordinal && after0[spot].toInt() == Limb.Torso.ordinal)
            assertTrue((before0.indices).count { before0[it] != after0[it] } < before0.size / 20)
            fun line(limb: Limb, a: Joint, b: Joint, from: Float, to: Float) = LimbStroke(limb, 4f, true, listOf(from, to).map { k -> pose.getValue(a).let { p0 -> pose.getValue(b).let { p1 -> p0.first + (p1.first - p0.first) * k to p0.second + (p1.second - p0.second) * k } } })
            val drawnFiles = work { saveLimbs(context, picture, pose, emptySet(), File("build/limb-drawn"), listOf(line(Limb.Head, Joint.Neck, Joint.Crown, 0.3f, 0.8f), line(Limb.Torso, Joint.Neck, Joint.HipL, 0.3f, 0.9f), line(Limb.ThighL, Joint.HipL, Joint.KneeL, 0.3f, 0.9f), line(Limb.ThighR, Joint.HipR, Joint.KneeR, 0.3f, 0.9f), line(Limb.UpperArmR, Joint.ShoulderR, Joint.ElbowR, 0.4f, 0.9f)), true) {} }
            assertEquals(listOf(Limb.Head, Limb.ThighL, Limb.ThighR, Limb.Torso, Limb.UpperArmR), drawnFiles.map { it.limb }.sortedBy { it.name })
            assertEquals(Limb.Torso, drawnFiles.first { it.limb == Limb.UpperArmR }.on)
            val files = work { saveLimbs(context, picture, pose, limbParts(true), File("build/limb-files")) {} }
            assertEquals(limbParts(true).size, files.size)
            work { kotlinx.coroutines.withContext(Dispatchers.Main) { editor.addLimbs(context, 1, files) } }
            settle(3)
            val scene = editor.scene
            fun limb(name: String) = scene.layers.first { it.label == name }
            val after = render()
            ImageIO.write(after, "png", dir.resolve("limb-rest.png"))
            val off = (0 until 540).sumOf { y -> (0 until 540).sumOf { x -> (0..2).sumOf { c -> kotlin.math.abs((before.getRGB(x, y) shr (8 * c) and 255) - (after.getRGB(x, y) shr (8 * c) and 255)) } } } / (540.0 * 540 * 3)
            println("video the split character differs by $off of 255")
            assertTrue("rest differs by $off", off < 1.5)
            assertEquals(13, scene.layers.count { it.node["parent"] != null })
            val left = Strings.get(R.string.sprite_trigger_left)
            val upper = limb(Strings.get(R.string.limb_upper_arm) + " " + left)
            val fore = limb(Strings.get(R.string.limb_forearm) + " " + left)
            val thigh = limb(Strings.get(R.string.limb_thigh) + " " + left)
            ui.runOnIdle { editor.edit { s -> s.update(upper.id) { it.withRotation(it.rotation + 40f) }.update(fore.id) { it.withRotation(it.rotation - 70f) }.update(thigh.id) { it.withRotation(it.rotation + 20f) } } }
            settle(3)
            ImageIO.write(render(), "png", dir.resolve("limb-posed.png"))
            shot("limb-editor")
        }
    }

    @Test fun theShowcaseInTheInstructionsReallyBuilds() = desk("showcase", """<scene width="960" height="540" fps="30" totalTime="5000" bgcolor="#ff000000"/>""") {
        val kit = work { AssistKit.of(editor.settings.context) }
        val all = org.json.JSONObject(root.resolve("shared/assets/assist/agent.json").readText()).toString().let { org.json.JSONObject(it) }
        val prompt = all.keys().asSequence().map { all.get(it).toString() }.maxBy { it.length }
        val example = prompt.substringAfter("first call:\n").substringBefore("\n\nSafety")
        val made = kit.hands.run(editor.scene, AssistStep.read(org.json.JSONArray(example)), emptySet())
        assertTrue("${made.skipped.map { it.json }}", made.skipped.isEmpty())
        assertTrue("${made.scene.layers.size}", made.scene.layers.size >= 9 && made.scene.layers.count { it.node["parent"] != null } >= 3)
        val more = """[{"do":"shape","shape":"Star","x":0.3,"y":0.5,"w":0.1,"as":"a"},{"do":"duplicate","on":"a","times":4,"dx":0.1,"dr":15},{"do":"stagger","on":"shapes","by":0.05},{"do":"order","on":"a","to":"top"},
            {"do":"shape","shape":"Circle","x":0.5,"y":0.5,"w":0.5,"as":"hole"},{"do":"mask","on":"a","inside":"hole"},{"do":"shape","shape":"Heart","x":0.5,"y":0.2,"w":0.1,"start":0,"end":4,"as":"h"},{"do":"trim","on":"h","start":1,"end":3},
            {"do":"key","on":"h","prop":"position","keys":[[1,[480,100]],[2,[480,400]]]},{"do":"graph","on":"h","prop":"position","ease":"auto","energy":0.8},{"do":"unkey","on":"h","prop":"position"},
            {"do":"style","on":"h","stroke":{"color":"#000000","width":6}},{"do":"shape","shape":"Ring","x":0.2,"y":0.2,"w":0.1,"as":"r"},{"do":"group","on":["h","r"],"name":"Pair","as":"pair"},{"do":"ungroup","on":"pair"}]"""
        val next = kit.hands.run(made.scene, AssistStep.read(org.json.JSONArray(more)), emptySet())
        assertTrue("${next.skipped.map { it.json }}", next.skipped.isEmpty())
        fun draw(scene: Scene, at: Int) = work { DesktopEngine(root.resolve("shared/assets"), root).use { engine -> engine.setScene(scene, root); engine.render(at, 480, 270) } }.let { p -> BufferedImage(480, 270, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(p, 0, 0, null) } }
        val sheet = BufferedImage(960, 540, BufferedImage.TYPE_INT_RGB)
        listOf(300, 2400, 4350, 6500).forEachIndexed { i, at -> sheet.graphics.drawImage(draw(made.scene, at), i % 2 * 480, i / 2 * 270, null) }
        ImageIO.write(sheet, "png", dir.resolve("showcase.png"))
    }

    @Test fun theNewWindowsOpen() {
        val uri = clip.toURI().toString()
        desk("windows", """<scene width="640" height="360" fps="30" totalTime="2000" bgcolor="#ff000000"><media uri="$uri" width="640" height="360" fps="30" duration="2000000" type="video/mp4"/><shape id="1" label="Clip" startTime="0" endTime="2000" fillType="media" fillVideo="$uri" outTime="2000" s=".rect"><transform><location value="320,180,0"/></transform><property name="size" type="vec2" value="320,180"/></shape></scene>""") {
            for ((tool, name) in listOf("keys" to "keys-window", "qr" to "qr-window", "cuts" to "cuts-window")) {
                ui.runOnIdle { editor.selectedId = 1; editor.openTool(tool, null) }
                settle(8)
                shot(name)
                ui.runOnIdle { editor.studioSheet = null }
                settle(2)
            }
            ui.runOnIdle { editor.openTool("colors", null) }
            settle(20)
            shot("colors-window")
            ui.runOnIdle { editor.looksOpen = false; editor.selectedId = 1; editor.frame = 30 }
            settle(3)
            val before = editor.scene.layer(1)!!
            ui.runOnIdle { editor.remapHere(RemapMove.Freeze, 500) }
            settle(3)
            val after = editor.scene.layer(1)!!
            assertEquals(before.endTime + 500, after.endTime)
            val timing = VideoTiming(after)
            val at = editor.sampleMs.toDouble()
            assertEquals(timing.mediaMs(at), timing.mediaMs(at + 450), 2.0)
            assertEquals(1900.0, timing.mediaMs(2400.0), 20.0)
            ui.runOnIdle { editor.panel = EditorPanel.Speed }
            settle(4)
            shot("remap-panel")
        }
    }

    @Test fun aProjectTravelsInsideAQrCode() {
        val key = RoomCrypto.bytes(32)
        val link = "https://absentmotion.example.workers.dev/p/" + "0123456789abcdef".repeat(2) + "#" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(key)
        val (pixels, w, h) = qrPicture(link)
        assertEquals(listOf(link), projectQrLinks(pixels, w, h))
        val uri = projectFileLink(link)!!
        assertTrue(isParcel(uri))
        assertTrue(projectFileLink("https://example.com/p/x#abc") == null)
        assertTrue(projectFileLink(link.dropLast(3)) == null)
        val plain = ByteArray(5000) { (it * 7).toByte() }
        val sealed = sealPart(key, plain, 1, 3)
        assertTrue(plain.contentEquals(openPart(parcelKey(uri.rawFragment)!!, sealed, 1, 3)))
        assertTrue(openPart(key, sealed, 2, 3) == null)
        assertTrue(openPart(key, sealed.also { it[40] = (it[40] + 1).toByte() }, 1, 3) == null)
    }

    @Test fun aLiveVideoIsEnhancedWithClarity() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        desk("clarity", """<scene width="640" height="360" fps="30" totalTime="2000" bgcolor="#ff000000"/>""") {
            val context = android.content.Desk.context
            val small = File("build/clarity-in.mp4").absoluteFile
            check(ProcessBuilder(Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", clip.path, "-t", "0.5", "-vf", "scale=256:144,noise=alls=14:allf=t", "-c:v", "libx264", "-crf", "30", "-pix_fmt", "yuv420p", small.path).start().waitFor() == 0)
            val uri = small.toURI().toString()
            val scene = Scene.parse("""<scene width="640" height="360" fps="30" totalTime="500" bgcolor="#ff000000"><media uri="$uri" width="256" height="144" fps="30" duration="500000" type="video/mp4"/><shape id="1" startTime="0" endTime="500" fillType="media" fillVideo="$uri" outTime="500" s=".rect"><transform><location value="320,180,0"/></transform><property name="size" type="vec2" value="320,180"/></shape></scene>""")
            val layer = scene.layer(1)!!
            val media = scene.media(layer.mediaFill!!.uri)!!
            work { for (model in listOf(AiModel.Detail, AiModel.Grain)) if (!model.installed(context)) model.download(context) {} }
            fun run(tune: Clarity?): File = work { AiEnhance.run(context, layer, media, EnhanceOptions(EnhanceMode.Upscale2, tune = tune)) { _, _ -> }.file }
            val plain = run(null)
            val tuned = run(Clarity())
            fun frames(file: File): List<ByteArray> = ProcessBuilder(Judge.ffmpeg, "-nostdin", "-v", "error", "-i", file.path, "-vf", "scale=512:288", "-f", "rawvideo", "-pix_fmt", "gray", "-").redirectError(ProcessBuilder.Redirect.DISCARD).start().inputStream.readBytes().let { all -> (0 until all.size / (512 * 288)).map { all.copyOfRange(it * 512 * 288, (it + 1) * 512 * 288) } }
            val truth = frames(clip)
            fun score(file: File): Pair<Double, Double> {
                val seen = frames(file)
                val n = minOf(seen.size, truth.size)
                fun off(k: Int, p: Int) = (seen[k][p].toInt() and 255) - (truth[k][p].toInt() and 255)
                val size = 512 * 288
                return (0 until n).sumOf { k -> (0 until size step 3).sumOf { kotlin.math.abs(off(k, it)) }.toDouble() } / (n * size / 3) to (1 until n).sumOf { k -> (0 until size step 3).sumOf { kotlin.math.abs(off(k, it) - off(k - 1, it)) }.toDouble() } / ((n - 1) * size / 3)
            }
            val (plainError, plainFlicker) = score(plain)
            val (error, flicker) = score(tuned)
            println("live clarity: error $plainError to $error, flicker $plainFlicker to $flicker")
            val k = 8
            val sheet = BufferedImage(512 * 3, 288, BufferedImage.TYPE_INT_RGB)
            listOf(plain, tuned, clip).forEachIndexed { i, f -> frames(f)[k].forEachIndexed { p, v -> val g = v.toInt() and 255; sheet.setRGB(i * 512 + p % 512, p / 512, g shl 16 or (g shl 8) or g) } }
            ImageIO.write(sheet, "png", dir.resolve("clarity-video.png"))
            assertTrue("error $plainError to $error", error < plainError)
            assertTrue("flicker $plainFlicker to $flicker", flicker < plainFlicker)
            ui.runOnIdle { editor.edit { scene }; editor.selectedId = 1; editor.openTool("clarity", null) }
            settle(4)
            shot("clarity-dialog")
        }
    }

    @Test fun aLiveBackgroundIsRemoved() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        val hero = ImageIO.read(character())
        val scene = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB)
        scene.createGraphics().let { g ->
            for (y in 0 until 12) for (x in 0 until 16) { g.color = Color(120 + (x * 37 + y * 53) % 60, 130 + (x * 17 + y * 29) % 50, 110 + (x * 7 + y * 41) % 40); g.fillRect(x * 100, y * 100, 97, 97) }
            g.drawImage(hero.getScaledInstance(700, 1050, java.awt.Image.SCALE_SMOOTH), 450, 120, null)
        }
        val file = File("build/cutout-in.png").absoluteFile.also { ImageIO.write(scene, "png", it) }
        desk("cutout", """<scene width="640" height="360" fps="30" totalTime="2000" bgcolor="#ff000000"/>""") {
            val context = android.content.Desk.context
            val cut = work { BestCutout.installSmall(context) {}; BestCutout.runSmall(context, Uri.fromFile(file).toString(), null, 2048) { _, _ -> }.file }
            val seen = ImageIO.read(cut)
            var wrong = 0L
            for (y in 0 until 1200 step 2) for (x in 0 until 1600 step 2) {
                val hx = (x - 450) * 1200 / 700
                val hy = (y - 120) * 1800 / 1050
                val want = if (hx in 0 until 1200 && hy in 0 until 1800) hero.getRGB(hx, hy) ushr 24 else 0
                wrong += kotlin.math.abs(want - (seen.getRGB(x, y) ushr 24))
            }
            val off = wrong / (600.0 * 800 * 255)
            println("live cutout: mask differs by ${"%.4f".format(off)}")
            val out = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB).also { o -> o.createGraphics().let { g -> g.color = Color(40, 200, 90); g.fillRect(0, 0, 1600, 1200); g.drawImage(seen, 0, 0, null) } }
            ImageIO.write(out, "png", dir.resolve("cutout.png"))
            assertTrue("mask off by $off", off < 0.03)
        }
    }
}
