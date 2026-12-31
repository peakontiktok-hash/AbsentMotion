package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import app.absentmotion.R
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.Strings
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.gizmoShown
import app.absentmotion.editor.toggleKeyframe
import app.absentmotion.media.CatalogModel
import app.absentmotion.media.CatalogPage
import app.absentmotion.media.searchCatalog
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.allPuppetPins
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.ui.home.ModelCatalogView
import app.absentmotion.ui.home.addCatalogModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DeskRigidPuppetTest {
    private val dir = File("build/ui-shots/puppet").also { it.mkdirs() }

    private fun pin(n: Int, rest: String, at: String, more: String = "") =
        """<property name="rest$n" type="vec2" value="$rest"/><property name="pin$n" type="vec2" value="$at"/>$more"""

    private fun number(name: String, value: String) = """<property name="$name" type="float" value="$value"/>"""

    private fun arm(pins: String, style: String = "1") = """<scene width="600" height="600" fps="30" totalTime="1000" bgcolor="#ff000000">
        <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="300,300,0"/></transform>
        <property name="size" type="vec2" value="200,30"/><fillColor value="#ffff0000"/>
        <effect id="absent.puppet">${number("style", style)}${number("density", "40")}$pins</effect></shape></scene>"""

    private val elbow = pin(1, "-180,0", "-180,0") + pin(2, "0,0", "0,0") + pin(3, "180,0", "0,180")

    private fun red(p: Int) = (p shr 16 and 255) > 200 && (p shr 8 and 255) < 60

    private fun render(xml: String, name: String): BufferedImage = File("..").canonicalFile.let { root ->
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(Scene.parse(xml), null)
            engine.render(0, 600, 600)
        }
    }.also { ImageIO.write(it, "png", dir.resolve("$name.png")) }

    @Test fun pinsAtRestLeaveThePictureAsItIs() {
        val plain = render(arm("", "0"), "plain")
        val held = render(arm(pin(1, "-180,0", "-180,0") + pin(2, "180,0", "180,0")), "held")
        for (y in 0 until 600 step 3) for (x in 0 until 600 step 3) assertEquals("$x,$y", plain.getRGB(x, y), held.getRGB(x, y))
    }

    @Test fun anArmBendsAtTheElbowAndKeepsItsThickness() {
        val image = render(arm(elbow), "elbow")
        assertTrue("the hand is where its pin went", red(image.getRGB(300, 480)))
        assertTrue("the shoulder stays", red(image.getRGB(120, 300)))
        assertTrue("nothing is left where the hand was", !red(image.getRGB(480, 300)))
        val across = (0 until 600).count { red(image.getRGB(it, 420)) }
        assertTrue("the forearm is $across thick", across in 50..72)
    }

    @Test fun overlapPinsDecideWhichPartIsInFront() {
        fun folded(front: String) = render("""<scene width="600" height="600" fps="30" totalTime="1000" bgcolor="#ff000000">
            <embedScene id="1" startTime="0" endTime="1000"><transform><location value="300,300,0"/></transform>
            <scene width="600" height="600" fps="30" totalTime="1000" bgcolor="#00000000">
            <shape id="2" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="200,300,0"/></transform><property name="size" type="vec2" value="100,30"/><fillColor value="#ffff0000"/></shape>
            <shape id="3" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="400,300,0"/></transform><property name="size" type="vec2" value="100,30"/><fillColor value="#ff0000ff"/></shape></scene>
            <effect id="absent.puppet">${number("style", "1")}${number("density", "40")}${pin(1, "-180,0", "-180,0")}${pin(2, "-60,0", "-60,0")}${pin(3, "180,0", "-150,30")}
            ${pin(4, "150,0", "150,0", number("pinMode4", "5") + number("pinFront4", front) + number("pinExtent4", "120"))}</effect></embedScene></scene>""", "overlap$front")
        fun blue(image: BufferedImage) = (120 until 260).sumOf { x -> (280 until 340).count { y -> (image.getRGB(x, y) and 255) > 200 } }
        val over = blue(folded("0.8"))
        val under = blue(folded("-0.8"))
        assertTrue("$over in front, $under behind", over > under + 1000)
    }

    @Test fun theToolAddsPinsByTappingAndTheKeyframeButtonAnimatesThem() {
        System.setProperty("am.data", File("build/rigid-puppet-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse("""<scene width="1080" height="1080" fps="30" totalTime="3000" bgcolor="#ff202020"><shape id="7" startTime="0" endTime="3000" fillType="color" s=".rect"><transform><location value="540,540,0"/></transform><property name="size" type="vec2" value="400,90"/><fillColor value="#ffff0000"/></shape></scene>"""))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() && app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            fun settle() { repeat(4) { mainClock.advanceTimeBy(300); Thread.sleep(100); waitForIdle() } }
            fun shot(name: String) = ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", dir.resolve("$name.png"))
            fun effect() = editor.scene.layer(7)!!.effects.single()
            runOnIdle { editor.selectedId = 7 }
            settle()
            onAllNodesWithText(Strings.get(R.string.add_tab_tools)).onFirst().performClick()
            settle()
            onNodeWithTag("project-tool-puppet").performScrollTo()
            shot("tools")
            onNodeWithTag("project-tool-puppet").performClick()
            settle()
            assertEquals("absent.puppet", effect()["id"])
            assertEquals("1", effect().effectProperty("style")!!["value"])
            shot("panel-empty")
            for (at in listOf(Pt(-350f, 0f), Pt(0f, 0f), Pt(350f, 0f))) {
                runOnIdle { editor.layerPoints!!.tap!!(at) }
                waitUntil(timeoutMillis = 10_000) { waitForIdle(); effect().allPuppetPins(0f).any { it.rest == at } }
                settle()
            }
            runOnIdle { editor.toggleKeyframe() }
            settle()
            assertTrue(effect().effectProperty("pin3")!!.children.isNotEmpty())
            runOnIdle { editor.frame = 45 }
            settle()
            runOnIdle { editor.layerPoints!!.move(2, Pt(100f, 330f)) }
            settle()
            assertEquals(2, effect().effectProperty("pin3")!!.children.size)
            val spot = runBlocking { editor.engine.propertyNumbers(7, 0, "@puppet.spot:350.0,0.0", editor.timeMs) }!!
            assertEquals(100f, spot[0], 3f)
            assertEquals(330f, spot[1], 3f)
            val rest = runBlocking { editor.engine.propertyNumbers(7, 0, "@puppet.rest:${spot[0]},${spot[1]}", editor.timeMs) }!!
            assertEquals(350f, rest[0], 3f)
            assertNull(runBlocking { editor.engine.propertyNumbers(7, 0, "@puppet.rest:380.0,-60.0", editor.timeMs) })
            shot("panel-bent")
            onAllNodesWithText(Strings.get(R.string.puppet_bend)).onFirst().performScrollTo().performClick()
            settle()
            assertEquals("pinRotation3", editor.keyTarget!!.ref.name)
            shot("panel-bend-pin")
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }

    @Test fun theCatalogScrollsSearchesAndAddsWithOneTap() {
        val asked = ArrayList<Pair<String, Int>>()
        var added: CatalogModel? = null
        runSkikoComposeUiTest(size = Size(412 * 2f, 915 * 2f), density = Density(2f)) {
            setContent {
                ModelCatalogView({ query, page -> asked += query to page; CatalogPage(List(12) { CatalogModel("$query-$page-$it", "${query.ifEmpty { "Model" }} $page.$it", "Google", "CC BY 3.0", 900, null, emptyList()) }, page < 3) }, { null }, {}) { added = it; null }
            }
            waitUntil(timeoutMillis = 10_000) { waitForIdle(); onAllNodesWithText("Model 1.0").fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(12)
            waitUntil(timeoutMillis = 10_000) { waitForIdle(); "" to 2 in asked }
            onNode(hasSetTextAction()).performTextInput("robot")
            waitUntil(timeoutMillis = 10_000) { mainClock.advanceTimeBy(600); waitForIdle(); onAllNodesWithText("robot 1.0").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithText("robot 1.0").onFirst().performClick()
            waitForIdle()
            assertEquals("robot-1-0", added!!.id)
        }
    }

    @Test fun aLiveCatalogModelArrivesAsAModelLayer() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        System.setProperty("am.data", File("build/live-catalog-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse("""<scene width="1080" height="1080" fps="30" totalTime="3000" bgcolor="#ff303040"/>"""))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() }
            val editor = app.editor!!
            fun shot(name: String) = ImageIO.write(onAllNodes(isRoot()).fetchSemanticsNodes().indices.last().let { onAllNodes(isRoot())[it] }.captureToImage().toAwtImage(), "png", dir.resolve("$name.png"))
            runOnIdle { editor.toolOpen = 13 }
            repeat(40) { mainClock.advanceTimeBy(500); Thread.sleep(250); waitForIdle() }
            shot("catalog-live")
            runOnIdle { editor.toolOpen = 0 }
            waitForIdle()
            val page = runBlocking { searchCatalog("car", 1) }
            assertTrue(page.items.size > 10)
            val wanted = page.items.take(6)
            val results = arrayOfNulls<String>(6)
            wanted.forEachIndexed { i, model ->
                var done = false
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { results[i] = addCatalogModel(app.context, editor, model) ?: "added"; done = true }
                waitUntil(timeoutMillis = 120_000) { waitForIdle(); done }
            }
            println("live catalog: ${wanted.map { it.name }.zip(results.toList())}")
            assertTrue(results.toList().toString(), results.count { it == "added" } >= 5)
            assertEquals("model", editor.selected!!.kind)
            repeat(20) { mainClock.advanceTimeBy(500); Thread.sleep(200); waitForIdle() }
            shot("catalog-added")
            runOnIdle { editor.panel = EditorPanel.MoveTransform }
            repeat(4) { mainClock.advanceTimeBy(500); Thread.sleep(100); waitForIdle() }
            shot("model-transform")
            runOnIdle { editor.spaceView = SpaceView(35f, 20f) }
            repeat(8) { mainClock.advanceTimeBy(500); Thread.sleep(200); waitForIdle() }
            assertTrue(editor.gizmoShown)
            shot("model-axes")
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }
}
