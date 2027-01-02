package app.absentmotion.pc

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.R
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.Strings
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.axesOf
import app.absentmotion.editor.lockCameraToView
import app.absentmotion.editor.standing
import app.absentmotion.engine.SpaceEye
import app.absentmotion.media.searchPins
import app.absentmotion.media.searchSounds
import app.absentmotion.model.CameraFov
import app.absentmotion.model.PropRef
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.allPuppetPins
import app.absentmotion.model.effects
import app.absentmotion.model.keyframes
import app.absentmotion.ui.editor.openTool
import app.absentmotion.ui.home.addPinToTimeline
import app.absentmotion.ui.home.addSoundToTimeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DeskNewToolsTest {
    private val dir = File("build/ui-shots/puppet").also { it.mkdirs() }

    private class Desk(val ui: SkikoComposeUiTest, val app: DeskAppState, val editor: EditorState, val dir: File) {
        fun settle(times: Int = 4) = with(ui) { repeat(times) { mainClock.advanceTimeBy(300); Thread.sleep(120); waitForIdle() } }
        fun shot(name: String) = with(ui) { ImageIO.write(onAllNodes(isRoot()).fetchSemanticsNodes().indices.last().let { onAllNodes(isRoot())[it] }.captureToImage().toAwtImage(), "png", dir.resolve("$name.png")) }
        fun <T> work(block: suspend () -> T): T {
            var result: Result<T>? = null
            CoroutineScope(Dispatchers.Default).launch { result = runCatching { block() } }
            ui.waitUntil(timeoutMillis = 180_000) { ui.waitForIdle(); Thread.sleep(50); result != null }
            return result!!.getOrThrow()
        }
    }

    private fun desk(name: String, xml: String, test: Desk.() -> Unit) {
        System.setProperty("am.data", File("build/new-tools-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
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

    private val stick = """<scene width="600" height="600" fps="30" totalTime="2000" bgcolor="#ff202020"><shape id="7" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="300,300,0"/></transform>
        <property name="size" type="vec2" value="20,140"/><fillColor value="#ff30c0ff"/></shape></scene>"""

    @Test fun aPinIsGrabbedWithTheMouseAndTheLayerStaysPut() = desk("pins", stick) {
        ui.runOnIdle { editor.selectedId = 7; editor.openTool("puppet", null) }
        settle()
        fun pins() = editor.scene.layer(7)!!.effects.single().allPuppetPins(0f)
        for (at in listOf(Pt(0f, -130f), Pt(0f, 0f), Pt(0f, 130f))) {
            ui.runOnIdle { editor.layerPoints!!.tap!!(at) }
            ui.waitUntil(timeoutMillis = 10_000) { ui.waitForIdle(); pins().any { it.rest == at } }
            settle(2)
        }
        shot("pins-placed")
        val area = editor.previewArea
        val scale = minOf(area.width, area.height) / 600f
        fun at(x: Float, y: Float) = Offset(area.center.x + x * scale, area.center.y + y * scale)
        fun drag(from: Offset, to: Offset) {
            ui.onAllNodes(isRoot()).onFirst().performMouseInput {
                moveTo(from)
                press()
                for (i in 1..10) moveTo(from + (to - from) * (i / 10f))
                release()
            }
            settle(3)
        }
        val before = editor.scene.layer(7)!!
        drag(at(0f, 130f), at(120f, 60f))
        val pin = pins().last()
        println("dragged pin: ${pin.rest} to ${pin.at}")
        assertEquals(120f, pin.at.x, 12f)
        assertEquals(60f, pin.at.y, 12f)
        assertEquals(before.location.toList(), editor.scene.layer(7)!!.location.toList())
        shot("pins-dragged")
        val bent = pins()
        drag(at(-200f, 0f), at(-120f, 80f))
        drag(at(8f, -60f), at(60f, -90f))
        assertEquals(bent, pins())
        assertEquals(before.location.toList(), editor.scene.layer(7)!!.location.toList())
        assertEquals(before.scale.toList(), editor.scene.layer(7)!!.scale.toList())
        ui.runOnIdle { editor.layerPoints!!.move(2, Pt(0f, 230f)) }
        settle()
        shot("pins-pulled")
    }

    @Test fun theCameraFliesLocksAndKeys() = desk("camera", stick) {
        ui.onNodeWithTag("space-switch").performClick()
        settle()
        assertNotNull(editor.spaceView)
        ui.onNodeWithTag("space-switch").performClick()
        settle()
        assertEquals(null, editor.spaceView)
        ui.runOnIdle { editor.openTool("camera3d", null) }
        settle()
        val id = editor.selectedId!!
        fun camera() = editor.scene.layer(id)!!
        assertEquals("camera", camera().kind)
        assertTrue(editor.scene.depthOrder && editor.spaceView != null)
        shot("camera-tool")
        ui.onAllNodesWithContentDescription(Strings.get(R.string.camera_to_view)).onFirst().performClick()
        settle()
        fun follows() {
            val eye = SpaceEye(editor.spaceView!!, 600, 600)
            editor.scene.standing(camera(), editor.sampleMs).forEachIndexed { i, v -> assertEquals(eye.place[i], v, 1f) }
            editor.scene.axesOf(camera(), editor.sampleMs)[2].forEachIndexed { i, v -> assertEquals(eye.axes[2][i].toFloat(), v, 2e-3f) }
        }
        follows()
        ui.onAllNodesWithContentDescription(Strings.get(R.string.camera_key_all)).onFirst().performClick()
        settle(2)
        ui.runOnIdle { editor.frame = 45; editor.lockCameraToView(true) }
        settle(2)
        ui.runOnIdle { editor.turnSpace { it.orbit(-180f, 40f) }; editor.endGesture() }
        settle(2)
        follows()
        assertEquals(2, camera().element(PropRef.Location)!!.keyframes.size)
        assertEquals(2, camera().element(PropRef.Tilt)!!.keyframes.size)
        assertEquals(1, camera().element(CameraFov)!!.keyframes.size)
        shot("camera-locked")
        val same = runBlocking { editor.engine.layerQuad(7, editor.timeMs, editor.spaceView) to editor.engine.layerQuad(7, editor.timeMs, null) }
        println("live camera: through the view ${same.first?.toList()}, through the camera ${same.second?.toList()}")
        same.first!!.forEachIndexed { i, v -> assertEquals(v, same.second!![i], 1f) }
        val end = editor.spaceView!!.yaw
        ui.runOnIdle { editor.frame = 0 }
        settle(2)
        assertTrue(kotlin.math.abs(editor.spaceView!!.yaw - end) > 20f)
        ui.runOnIdle { editor.frame = 45; editor.lockCameraToView(false); editor.toggleSpaceView() }
        settle()
        shot("camera-end")
        ui.runOnIdle { editor.frame = 22 }
        settle()
        shot("camera-view")
    }

    @Test fun anAdjustmentLayerCoversTheProject() = desk("adjustment", stick) {
        ui.runOnIdle { editor.frame = 20; editor.openTool("adjustment", null) }
        settle()
        val layer = editor.selected!!
        assertEquals(0 to 2000, layer.startTime to layer.endTime)
        assertEquals(0, layer.effects.size)
        assertEquals("true", layer.node["adjustment"])
        assertEquals(layer.id, editor.scene.layers.last().id)
        shot("adjustment-layer")
    }

    @Test fun aLiveSoundIsHeardAndAdded() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        desk("sounds", stick) {
            ui.runOnIdle { editor.toolOpen = 14 }
            settle(40)
            shot("sounds-live")
            ui.runOnIdle { editor.toolOpen = 0 }
            val page = work { searchSounds("vine boom", 1) }
            println("live sounds: ${page.items.size} ${page.items.take(5).map { it.name }}")
            assertTrue(page.items.size > 5)
            assertEquals(0, work { searchSounds("qzxvkjwqzxvkj", 1) }.items.size)
            assertEquals(null, work { addSoundToTimeline(app.context, editor, page.items[0]) })
            settle()
            assertEquals("audio", editor.selected!!.kind)
            println("live sound: ${editor.selected!!.label} ${editor.selected!!.startTime}-${editor.selected!!.endTime}")
            shot("sound-added")
        }
    }

    @Test fun livePinsArriveAsPicturesAndVideos() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        desk("pins-live", stick) {
            ui.runOnIdle { editor.toolOpen = 15 }
            settle(4)
            ui.onAllNodes(hasSetTextAction()).onLast().performTextInput("anime edit")
            settle(50)
            shot("pins-live")
            ui.runOnIdle { editor.toolOpen = 0 }
            val page = work { searchPins("anime edit", null) }
            println("live pins: ${page.items.size}, videos ${page.items.count { it.video }}, more ${page.next != null}")
            assertTrue(page.items.size > 5 && page.next != null)
            val more = work { searchPins("anime edit", page.next) }
            assertTrue(more.items.any { pin -> page.items.none { it.id == pin.id } })
            val picture = work { searchPins("landscape wallpaper", null) }.items.first { !it.video }
            assertEquals(null, work { addPinToTimeline(app.context, editor, picture) })
            settle()
            println("live picture: ${editor.scene.node.children.filter { it.name == "media" || it.name == "mediainfo" }.map { it.attrs }}")
            shot("pin-picture")
            val videos = (page.items + more.items + work { searchPins("cat video", null) }.items).filter { it.video }
            println("video pins: ${videos.map { it.videos }}")
            assertTrue(videos.isNotEmpty())
            val results = videos.take(4).map { work { addPinToTimeline(app.context, editor, it) } ?: "added" }
            println("live videos: $results")
            assertTrue(results.count { it == "added" } * 2 >= results.size)
            settle()
            shot("pin-video")
            val links = listOf("https://www.pinterest.com/pin/823455113168316633/", "https://in.pinterest.com/pin/839710293067495578/", "https://br.pinterest.com/pin/sunset-sky-wallpaper--896005288358090064/")
            val linked = links.map { link -> runCatching { work { searchPins(link, null) }.items.single() }.getOrNull() }
            println("live links: ${linked.map { it?.id to it?.image }}")
            assertTrue(linked.count { it != null } >= 2)
            for (pin in linked.filterNotNull()) assertEquals(null, work { addPinToTimeline(app.context, editor, pin) })
            val sizes = editor.scene.node.children.filter { it.name == "media" || it.name == "mediainfo" }.filter { it["type"].orEmpty().startsWith("image/") }.map { it["width"]!!.toInt() to it["height"]!!.toInt() }
            println("live link sizes: $sizes")
            assertTrue(sizes.all { it.first >= 700 })
            println("live scene: ${editor.scene.layers.map { it.kind to it.label }}")
        }
    }

    @Test fun aLiveFontIsUsableAtOnce() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        desk("fonts", stick) {
            ui.runOnIdle { editor.selectedId = null; editor.toolOpen = 16 }
            settle(30)
            shot("fonts-live")
            ui.onAllNodesWithText(Strings.get(R.string.dafont_add)).onFirst().performClick()
            ui.waitUntil(timeoutMillis = 60_000) { ui.mainClock.advanceTimeBy(300); Thread.sleep(200); ui.waitForIdle(); ui.onAllNodesWithText(Strings.get(R.string.font_use)).fetchSemanticsNodes().isNotEmpty() }
            shot("font-added")
            ui.onAllNodesWithText(Strings.get(R.string.font_use)).onFirst().performClick()
            settle()
            println("live font: ${editor.selected?.kind} ${editor.selected?.node?.get("font")}")
            assertEquals("text", editor.selected!!.kind)
            assertTrue(editor.selected!!.node["font"].orEmpty().startsWith("imported"))
            assertEquals(0, editor.toolOpen)
            shot("font-used")
        }
    }
}
