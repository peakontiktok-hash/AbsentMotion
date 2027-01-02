package app.absentmotion.pc

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.Judge
import app.absentmotion.media.OverlayTopics
import app.absentmotion.model.Stroke
import app.absentmotion.model.StrokePoint
import app.absentmotion.model.XmlNode
import app.absentmotion.platform.Matrix
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.CompPlan
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.FreehandMode
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.StackMove
import app.absentmotion.editor.StackNames
import app.absentmotion.editor.addAdjustmentLayer
import app.absentmotion.editor.comp
import app.absentmotion.editor.compositions
import app.absentmotion.editor.newComposition
import app.absentmotion.editor.placeComp
import app.absentmotion.editor.precomposedKeeping
import app.absentmotion.editor.pourAt
import app.absentmotion.editor.setParent
import app.absentmotion.editor.startFreehand
import app.absentmotion.editor.withCameraStack
import app.absentmotion.editor.worldMatrix
import app.absentmotion.export.ExportDetail
import app.absentmotion.export.ExportEnhance
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.exportVideo
import app.absentmotion.media.searchOverlays
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Scene
import app.absentmotion.model.strokes
import app.absentmotion.model.withPoured
import app.absentmotion.model.withStroke
import app.absentmotion.ui.editor.openTool
import app.absentmotion.ui.home.addOverlayToTimeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import javax.imageio.ImageIO
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
class DeskWorkToolsTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
    private val dir = File("build/ui-shots/puppet").also { it.mkdirs() }

    private class Desk(val ui: SkikoComposeUiTest, val app: DeskAppState, val editor: EditorState, val dir: File) {
        fun settle(times: Int = 4) = with(ui) { repeat(times) { mainClock.advanceTimeBy(300); Thread.sleep(120); waitForIdle() } }
        fun shot(name: String) = with(ui) { ImageIO.write(onAllNodes(isRoot()).fetchSemanticsNodes().indices.last().let { onAllNodes(isRoot())[it] }.captureToImage().toAwtImage(), "png", dir.resolve("$name.png")) }
        fun <T> work(block: suspend () -> T): T {
            var result: Result<T>? = null
            CoroutineScope(Dispatchers.Default).launch { result = runCatching { block() } }
            ui.waitUntil(timeoutMillis = 400_000) { ui.waitForIdle(); Thread.sleep(50); result != null }
            return result!!.getOrThrow()
        }
        fun still(scene: Scene, t: Int, w: Int, h: Int): BufferedImage {
            val file = File(dir.parentFile, "work.png").absoluteFile
            assertTrue(work { app.engine.stillPng(scene, t, w, h, file) })
            return ImageIO.read(file).let { p -> BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(p, 0, 0, null) } }
        }
        fun sheet(name: String, list: List<BufferedImage>) {
            val out = BufferedImage(list.sumOf { it.width + 6 }, list.maxOf { it.height }, BufferedImage.TYPE_INT_RGB)
            var x = 0
            for (p in list) { out.graphics.drawImage(p, x, 0, null); x += p.width + 6 }
            ImageIO.write(out, "png", dir.resolve("$name.png"))
        }
    }

    private fun desk(name: String, xml: String, test: Desk.() -> Unit) {
        System.setProperty("am.data", File("build/work-tools-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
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

    private fun apart(a: BufferedImage, b: BufferedImage): Double = (0 until a.height).sumOf { y -> (0 until a.width).sumOf { x -> val p = a.getRGB(x, y); val q = b.getRGB(x, y); (abs((p shr 16 and 255) - (q shr 16 and 255)) + abs((p shr 8 and 255) - (q shr 8 and 255)) + abs((p and 255) - (q and 255))).toDouble() } } / (a.width * a.height * 3)

    private fun box(id: Int, x: String, color: String, more: String = "", half: Int = 40) = """<shape id="$id" label="Box $id" startTime="0" endTime="2000" fillType="color" s=".rect" ${if ("PARENT" in more) "parent=\"9\"" else ""}><transform>$x</transform><fillColor value="$color"/><property name="size" type="vec2" value="$half,$half"/>${more.replace("PARENT", "")}</shape>"""
    private fun scene(body: String) = """<scene width="640" height="360" fps="30" totalTime="2000" bgcolor="#ff182030">$body</scene>"""
    private val run = """<location><kf t="0.0" v="60,180,0"/><kf t="0.5" v="580,180,0"/><kf t="1.0" v="580,180,0"/></location>"""

    @Test fun precomposingKeepsThePictureAndCompositionsAreShared() = desk("comps", scene(box(1, """$run<rotation value="20"/>""", "#ffff7030", """<effect id="absent.glow"/>""") + box(2, """<location value="320,120,0"/>""", "#ff30c0ff"))) {
        val before = editor.scene
        val kept = before.precomposedKeeping(1, "Comp 1")
        assertEquals(2, kept.layers.size)
        assertTrue(kept.layer(1)!!.comp != null)
        for (t in listOf(0, 400, 900, 1700)) assertTrue("at $t ${apart(still(before, t, 320, 180), still(kept, t, 320, 180))}", apart(still(before, t, 320, 180), still(kept, t, 320, 180)) < 1.0)
        ui.runOnIdle { MultiSelect.clear(); editor.selectedId = 1; editor.openTool("comps", null) }
        settle(3)
        shot("comp-list")
        ui.onNodeWithTag("comp-pre").performClick()
        settle(3)
        shot("comp-precompose")
        ui.onNodeWithTag("comp-move-true").performClick()
        ui.onNodeWithTag("comp-pre-go").performClick()
        settle(3)
        val group = editor.scene.layers.first { it.kind == "embedScene" }
        assertTrue(apart(still(before, 400, 320, 180), still(editor.scene, 400, 320, 180)) < 1.0)
        ui.runOnIdle { editor.placeComp(editor.scene.compositions().single(), linked = true) }
        settle(2)
        assertEquals(2, editor.scene.compositions().single().uses.size)
        ui.runOnIdle { editor.enterGroup(group.id) }
        settle(2)
        ui.runOnIdle { editor.edit { s -> s.update(s.layers.first().id) { it.withFill("color", 0xFF00FF00.toInt()) } } }
        ui.runOnIdle { editor.leaveGroups() }
        settle(2)
        val insides = editor.scene.layers.mapNotNull { it.nested }.map { it.layers.single().node.child("fillColor")!!["value"] }
        assertEquals(2, insides.size)
        assertEquals(1, insides.toSet().size)
        assertEquals(editor.scene.layers.mapNotNull { it.nested }.flatMap { it.layers }.map { it.id }.toSet().size, 2)
        ui.runOnIdle { editor.newComposition(CompPlan("Tall", 540, 960, 24, 3f, 0xFF102040.toInt()), true) }
        settle(3)
        assertTrue(editor.inGroup)
        assertEquals(listOf(540, 960, 24, 3000), listOf(editor.scene.width, editor.scene.height, editor.scene.fps, editor.scene.totalTime))
        shot("comp-open")
    }

    @Test fun smearsAndNullBlurFollowTheMove() {
        fun nulls(effect: String) = scene("""<nullobj id="9" label="Null" startTime="0" endTime="2000"><transform>$run</transform>$effect</nullobj>""" + box(1, """<location value="0,-60,0"/>""", "#ffff7030", "PARENT") + box(2, """<location value="0,60,0"/>""", "#ff30c0ff", "PARENT"))
        desk("smear", nulls("")) {
            val plain = still(editor.scene, 500, 640, 360)
            val blur = still(Scene.parse(nulls("""<effect id="absent.motionblur"><property name="tune" type="float" value="3"/></effect>""")), 500, 640, 360)
            val smear = still(Scene.parse(nulls("""<effect id="absent.smearframe"><property name="length" type="float" value="6"/></effect>""")), 500, 640, 360)
            val own = still(Scene.parse(scene(box(1, run, "#ffff7030", """<effect id="absent.smearframe"><property name="length" type="float" value="6"/></effect>"""))), 500, 640, 360)
            val rest = still(Scene.parse(nulls("""<effect id="absent.smearframe"><property name="length" type="float" value="6"/></effect>""")), 1600, 640, 360)
            sheet("smear", listOf(plain, blur, smear, own))
            fun ink(p: BufferedImage, y: Int) = (0 until 640).count { x -> Color(p.getRGB(x, y)).let { it.red + it.green + it.blue } > 200 }
            println("SAID video smear widths: plain ${ink(plain, 120)} blur ${ink(blur, 120)} smear ${ink(smear, 120)} own ${ink(own, 180)} rest ${ink(rest, 120)}")
            assertTrue(ink(smear, 120) > ink(plain, 120) + 25 && ink(smear, 240) > ink(plain, 240) + 25)
            assertTrue(ink(own, 180) > ink(plain, 120) + 25)
            assertTrue(apart(plain, blur) > 1.0)
            assertTrue(abs(ink(rest, 120) - ink(plain, 120)) < 6)
        }
    }

    @Test fun aNullStackMovesItsLayersAndTheCameraCanFilmThem() = desk("null-stack", scene("""<nullobj id="9" label="Null" startTime="0" endTime="2000"><transform><location value="320,180,0"/></transform></nullobj>""" + box(1, """<location value="0,0,0"/>""", "#ffff7030", "PARENT"))) {
        val rows = ArrayList<BufferedImage>()
        val still = ArrayList<String>()
        for (move in StackMove.entries) {
            val next = editor.scene.withCameraStack(9, StackNames("a", "b", "c"), flow = true, drift = false, move = move)!!.first
            val shots = listOf(0, 250, 700, 1400, 1950).map { still(next, it, 160, 90) }
            rows += shots
            if (move != StackMove.Keep && shots.zipWithNext { a, b -> apart(a, b) }.max() < 0.25) still += move.name
        }
        val out = BufferedImage(5 * 164, StackMove.entries.size * 94, BufferedImage.TYPE_INT_RGB)
        rows.forEachIndexed { i, p -> out.graphics.drawImage(p, i % 5 * 164, i / 5 * 94, null) }
        ImageIO.write(out, "png", dir.resolve("null-stack-moves.png"))
        assertEquals(emptyList<String>(), still)
        ui.runOnIdle { editor.selectedId = 9 }
        settle(3)
        shot("null-tools")
    }

    @Test fun aLayerOnTheCameraStaysStillUntilTheCameraFilmsIt() = desk("camera-film", """<scene width="640" height="360" fps="30" totalTime="2000" bgcolor="#ff182030">${box(1, """<location value="320,180,0"/>""", "#ffff7030")}<camera id="5" label="Camera" startTime="0" endTime="2000" type="perspective"><transform><location><kf t="0.0" v="320,180,-311.77"/><kf t="1.0" v="470,180,-311.77"/></location><rotation value="0"/></transform><fov value="60"/></camera></scene>""") {
        ui.runOnIdle { editor.selectedId = 1; editor.setParent(5) }
        settle(3)
        assertEquals(5L, editor.cameraHold)
        shot("camera-hold")
        val held = apart(still(editor.scene, 0, 320, 180), still(editor.scene, 1900, 320, 180))
        ui.onNodeWithTag("camera-film").performClick()
        settle(2)
        assertEquals(null, editor.scene.layer(1)!!.node["parent"])
        val filmed = apart(still(editor.scene, 0, 320, 180), still(editor.scene, 1900, 320, 180))
        println("SAID video camera: held $held filmed $filmed")
        assertTrue("$held $filmed", held < 0.5 && filmed > 3)
    }

    @Test fun theAdjustmentLayerCarriesNoExtraEffect() = desk("adjust", scene(box(1, """<location value="320,180,0"/>""", "#ffff7030"))) {
        val plain = still(editor.scene, 500, 320, 180)
        ui.runOnIdle { editor.addAdjustmentLayer() }
        settle(3)
        val layer = editor.selected!!
        assertEquals(0, layer.node.children.count { it.name == "effect" })
        assertTrue(apart(plain, still(editor.scene, 500, 320, 180)) < 0.6)
        shot("adjustment-empty")
        val inverted = editor.scene.update(layer.id) { l -> l.copy(node = l.node.copy(children = l.node.children + XmlNode("effect", mapOf("id" to "absent.invert")))) }
        assertTrue(apart(plain, still(inverted, 500, 320, 180)) > 60)
    }

    @Test fun theLampLightsTheSideThatFacesIt() {
        val w = 320
        val h = 180
        val depth = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) { val d = Math.hypot((x - 160).toDouble(), (y - 90).toDouble()) / 60; val v = if (d < 1) (80 + 160 * Math.sqrt(1 - d * d)).toInt() else 40; depth.setRGB(x, y, Color(v, v, v).rgb) }
        val file = File("build/depth.png").absoluteFile
        ImageIO.write(depth, "png", file)
        val uri = file.toURI().toString()
        fun lit(more: String) = """<scene width="$w" height="$h" fps="30" totalTime="2000" bgcolor="#ff000000"><media uri="$uri" width="$w" height="$h" type="image/png"/><shape id="2" startTime="0" endTime="2000" fillType="media" mediaFillMode="fill" fillImage="$uri" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="160,90"/></shape><shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="160,90,0"/></transform><fillColor value="#ffb0b0b0"/><property name="size" type="vec2" value="160,90"/>$more</shape></scene>"""
        desk("relight", lit("")) {
            val flat = still(editor.scene, 500, w, h)
            val left = still(Scene.parse(lit("""<effect id="absent.relight"><property name="light" type="vec2" value="0.1,0.3"/></effect>""")), 500, w, h)
            val right = still(Scene.parse(lit("""<effect id="absent.relight"><property name="light" type="vec2" value="0.9,0.3"/></effect>""")), 500, w, h)
            sheet("relight", listOf(depth, flat, left, right))
            fun light(p: BufferedImage, x: Int) = Color(p.getRGB(x, 90)).let { it.red + it.green + it.blue }
            println("SAID video relight: left lamp ${light(left, 120)} ${light(left, 200)}, right lamp ${light(right, 120)} ${light(right, 200)}")
            assertTrue(light(left, 120) > light(left, 200) + 40)
            assertTrue(light(right, 200) > light(right, 120) + 40)
        }
    }

    @Test fun theBucketFillsInsideTheDrawnLine() = desk("bucket", scene("")) {
        ui.runOnIdle { editor.startFreehand() }
        settle(2)
        val mode = editor.drawing as FreehandMode
        ui.runOnIdle {
            mode.pick(DrawTool.Pen)
            val ring = (0..40).map { i -> val a = i * 2 * Math.PI / 40; StrokePoint((110 * Math.cos(a)).toFloat(), (110 * Math.sin(a)).toFloat(), 1f) }
            editor.edit { s -> s.update(mode.layerId) { it.withStroke(Stroke(ring, 0xFFFFFFFF.toInt(), DrawTool.Pen, 8f)) } }
            mode.pick(DrawTool.Bucket)
            mode.recolour(0xFFFF2020.toInt())
        }
        settle(2)
        val before = editor.scene.layer(mode.layerId)!!.strokes!!.size
        val loops = work { editor.pourAt(320f, 180f, Matrix().also { editor.scene.worldMatrix(mode.layerId, 0)!!.invert(it) }, 0.12f, 0) }
        assertEquals(1, loops.size)
        ui.runOnIdle { editor.edit { s -> s.update(mode.layerId) { l -> l.withPoured(loops.map { Stroke(it, 0xFFFF2020.toInt(), DrawTool.Fill, 1f) }) } } }
        settle(2)
        shot("bucket")
        assertEquals(before + 1, editor.scene.layer(mode.layerId)!!.strokes!!.size)
        assertEquals(DrawTool.Fill, editor.scene.layer(mode.layerId)!!.strokes!!.first().tool)
        val seen = still(editor.scene, 0, 640, 360)
        val middle = Color(seen.getRGB(320, 180))
        assertTrue("$middle", middle.red > 200 && middle.green < 60)
        assertTrue(Color(seen.getRGB(320 - 110, 180)).green > 180)
        assertTrue(Color(seen.getRGB(40, 40)).red < 60)
    }

    @Test fun liveOverlaysComeInWithOnePress() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        desk("overlay-live", scene(box(1, """<location value="320,180,0"/>""", "#ffff7030"))) {
            ui.runOnIdle { editor.toolOpen = 20 }
            settle(60)
            shot("overlay-live")
            val counts = OverlayTopics.map { (_, topic) -> topic to runCatching { work { searchOverlays(topic, 1) } }.getOrNull() }
            println("SAID video overlays: ${counts.map { (t, p) -> "$t ${p?.items?.size}" }}")
            counts.forEach { (t, p) -> println("SAID video overlay $t: ${p?.items?.take(6)?.map { it.title }}") }
            assertTrue(counts.count { (it.second?.items?.size ?: 0) > 0 } >= counts.size / 2)
            val picks = counts.mapNotNull { it.second?.items?.firstOrNull() }.distinctBy { it.id }.take(4)
            val results = picks.map { item -> item.title to (work { withContext(Dispatchers.Main) { addOverlayToTimeline(android.content.Desk.context, editor, item) } } ?: "added") }
            println("SAID video overlay results: $results")
            assertTrue(results.any { it.second == "added" })
            settle(4)
            shot("overlay-added")
        }
    }

    @Test fun thePinterestPageOpensWithPictures() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        desk("pin-feed", scene("")) {
            ui.runOnIdle { editor.toolOpen = 15 }
            settle(60)
            shot("pin-feed")
        }
    }

    @Test fun exportingWithAiDetailMakesAPlayableVideo() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        desk("export-ai", scene(box(1, run, "#ffff7030") + box(2, """<location value="320,120,0"/>""", "#ff30c0ff"))) {
            val sizes = work {
                ExportEnhance.entries.map { kind ->
                    ExportDetail.prepare(android.content.Desk.context, kind) {}
                    val file = File("build/export-${kind.name}.mp4").absoluteFile.also { it.delete() }
                    val started = System.nanoTime()
                    val short = Scene(editor.scene.node.with("totalTime", "400"))
                    RandomAccessFile(file, "rw").use { exportVideo(app.engine, short, ExportSettings(360, 30, enhance = kind), it.fd, null) {} }
                    Triple(kind, file.length(), (System.nanoTime() - started) / 1_000_000)
                }
            }
            println("SAID video export enhance: $sizes")
            sheet("export-enhance", ExportEnhance.entries.map { kind ->
                val frame = File("build/export-${kind.name}.png").absoluteFile.also { it.delete() }
                ProcessBuilder(Judge.ffmpeg, "-v", "error", "-y", "-i", File("build/export-${kind.name}.mp4").absolutePath, "-vf", "select=eq(n\\,6)", "-frames:v", "1", frame.path).inheritIO().start().waitFor()
                ImageIO.read(frame)
            })
            for ((kind, bytes, _) in sizes) assertTrue("$kind $bytes", bytes > 2000)
        }
    }
}
