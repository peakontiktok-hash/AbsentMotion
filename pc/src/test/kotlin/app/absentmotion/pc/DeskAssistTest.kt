package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.assist.AssistComposer
import app.absentmotion.assist.AssistSay
import app.absentmotion.assist.AssistStep
import app.absentmotion.assist.CompBrief
import app.absentmotion.assist.CompKind
import app.absentmotion.assist.LOOK_H
import app.absentmotion.assist.LOOK_W
import app.absentmotion.assist.LookFrame
import app.absentmotion.assist.LookMath
import app.absentmotion.assist.readLook
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.AssistKit
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.compScene
import app.absentmotion.model.Scene
import app.absentmotion.model.content
import app.absentmotion.model.effects
import app.absentmotion.ui.editor.openTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.sin
import kotlin.random.Random

@OptIn(ExperimentalTestApi::class)
class DeskAssistTest {
    private val dir = File("build/ui-shots/puppet").also { it.mkdirs() }
    private val clip = File("src/test/resources/camera-track.mp4").absoluteFile

    private class Desk(val ui: SkikoComposeUiTest, val app: DeskAppState, val editor: EditorState, val dir: File) {
        fun settle(times: Int = 4) = with(ui) { repeat(times) { mainClock.advanceTimeBy(300); Thread.sleep(120); waitForIdle() } }
        fun shot(name: String) = with(ui) { ImageIO.write(onAllNodes(isRoot()).fetchSemanticsNodes().indices.last().let { onAllNodes(isRoot())[it] }.captureToImage().toAwtImage(), "png", File(dir, "$name.png")) }
        fun <T> work(block: suspend () -> T): T {
            var result: Result<T>? = null
            CoroutineScope(Dispatchers.Default).launch { result = runCatching { block() } }
            ui.waitUntil(timeoutMillis = 400_000) { ui.waitForIdle(); Thread.sleep(50); result != null }
            return result!!.getOrThrow()
        }
    }

    private fun desk(name: String, xml: String, test: Desk.() -> Unit) {
        System.setProperty("am.data", File("build/assist-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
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

    private val simple = """<scene width="1280" height="720" fps="30" totalTime="5000" bgcolor="#ff223044"><shape id="7" label="Goku" startTime="0" endTime="5000" fillType="color" s=".rect"><transform><location value="640,360,0"/></transform><property name="size" type="vec2" value="160,160"/><fillColor value="#ff30c0ff"/></shape></scene>"""

    @Test fun theAssistantFindsAndDoesThings() = desk("ask", simple) {
        val kit = work { AssistKit.of(editor.settings.context) }
        val missing = kit.finder.known.filter { kit.name(it).isNullOrBlank() || kit.place(it).isBlank() }
        assertTrue("$missing", missing.isEmpty())
        fun ask(text: String) = kit.brain.answer(text, editor.scene, setOf(7L))
        for ((words, effect) in listOf("add glow" to "glow", "make it black and white" to "coloradjust", "make Goku blurry" to "blur", "deep glow" to "deepglow")) {
            val answer = ask(words)
            assertEquals(words, AssistSay.Plan, answer.say)
            val made = kit.hands.run(editor.scene, answer.steps, setOf(7L))
            assertTrue("$words ${answer.steps.map { it.json }}", made.skipped.isEmpty() && made.scene.layer(7)!!.effects.any { effect in it["id"].orEmpty() })
        }
        assertEquals("effect:absent.vhs", ask("where is the VHS effect?").found.first { it.startsWith("effect") })
        val before = editor.scene
        ui.runOnIdle { editor.selectedId = 7; editor.openTool("assist", null) }
        settle(8)
        shot("assist-open")
        ui.onNodeWithTag("assist-field").performTextInput("add a strong glow and add text \"HELLO\" at the top in red")
        settle(2)
        ui.onNodeWithTag("assist-send").performClick()
        settle(6)
        shot("assist-plan")
        assertEquals(before, editor.scene)
        ui.onNodeWithTag("assist-do").performClick()
        settle(3)
        assertEquals(2, editor.scene.layers.size)
        assertTrue(editor.scene.layer(7)!!.effects.isNotEmpty())
        shot("assist-done")
        ui.onNodeWithTag("assist-do").performClick()
        settle(2)
        assertEquals(before.layers.map { it.node }, editor.scene.layers.map { it.node })
        ui.onNodeWithTag("assist-field").performTextInput("make me a neon intro that says \"NIGHT DRIVE\"")
        ui.onNodeWithTag("assist-send").performClick()
        settle(30)
        ui.waitUntil(timeoutMillis = 180_000) { ui.waitForIdle(); Thread.sleep(50); ui.onAllNodes(hasTestTag("comp-1") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        shot("assist-comp")
        ui.onNodeWithTag("comp-1").performScrollTo().performClick()
        settle(5)
        shot("assist-comp-added")
        assertEquals(2, editor.scene.layers.size)
    }

    @Test fun strangePlansCannotBreakTheProject() = desk("bad", simple) {
        val kit = work { AssistKit.of(editor.settings.context) }
        val bad = JSONArray("""[{"do":"effect","id":"../../x"},{"do":"effect","id":"absent.glow","values":{"radius":1e39,"nope":"x","color":"javascript:1"}},{"do":"text","text":"a\u0000b\u202e","size":"NaN","start":-5,"end":1e30},
            {"do":"shape","shape":"file:///etc/passwd"},{"do":"set","on":"#999999","x":5},{"do":"key","prop":"scale","keys":[[1e9,2],["x"],[0,1],[1,99999]]},{"do":"remove","on":"nobody"},{"do":"transition","id":"glow"},{"do":"length","seconds":1e12},{"do":"run","cmd":"x"},5,null,{"do":"overlay","id":"none"}]""")
        val steps = AssistStep.read(bad) + List(500) { AssistStep(JSONObject().put("do", "text").put("text", "x".repeat(9000))) }
        val made = kit.hands.run(editor.scene, steps, setOf(7L))
        assertTrue(made.scene.layers.size <= 125)
        assertTrue(made.scene.totalTime <= 3_600_000)
        assertEquals(made.scene.layers.size, Scene.parse(made.scene.toXml()).layers.size)
        assertTrue(made.scene.layers.all { it.content.length <= 400 && '\u202e' !in it.content })
        val noise = Random(5)
        val words = listOf("do", "effect", "id", "absent.glow", "on", "all", "values", "text", "x", "keys", "prop", "position", "set", "start", "end")
        fun junk(depth: Int): Any = when (noise.nextInt(if (depth > 3) 4 else 6)) { 0 -> noise.nextDouble(-1e6, 1e6); 1 -> words[noise.nextInt(words.size)]; 2 -> noise.nextBoolean(); 3 -> noise.nextInt(); 4 -> JSONArray(List(noise.nextInt(4)) { junk(depth + 1) }); else -> JSONObject(words.shuffled(noise).take(4).associateWith { junk(depth + 1) }) }
        repeat(400) { kit.hands.run(editor.scene, listOf(AssistStep(JSONObject(words.shuffled(noise).take(7).associateWith { junk(0) }).put("do", AssistStep.Kinds.random(noise)))), setOf(7L)).scene.toXml() }
    }

    @Test fun everyStyleMakesARealComposition() = desk("comps", simple) {
        val kit = work { AssistKit.of(editor.settings.context) }
        val words = mapOf(CompKind.Title to listOf("NIGHT DRIVE", "a film by Amr"), CompKind.Lyrics to listOf("i never knew", "you would stay", "until the end"), CompKind.Quote to listOf("Every frame is a choice.", "Amr"), CompKind.Countdown to listOf("3", "2", "1", "GO"),
            CompKind.Outro to listOf("SEE YOU SOON"), CompKind.Showcase to listOf("MY CLIPS"), CompKind.List to listOf("TOP 3", "Blur", "Glow", "Shake"))
        val kinds = listOf(CompKind.Title, CompKind.Lyrics, CompKind.Quote, CompKind.Countdown, CompKind.Outro, CompKind.List)
        val problems = ArrayList<String>()
        for (tall in listOf(false, true)) {
            val w = if (tall) 540 else 960
            val h = if (tall) 960 else 540
            val tw = if (tall) 108 else 240
            val th = if (tall) 192 else 135
            val sheet = BufferedImage(kinds.size * 2 * tw, AssistComposer.Styles.size * th, BufferedImage.TYPE_INT_RGB)
            AssistComposer.Styles.forEachIndexed { row, style ->
                kinds.forEachIndexed { k, kind ->
                    for (seed in 0..1) {
                        val brief = CompBrief(kind, style.id, words.getValue(kind), width = w, height = h)
                        val made = kit.hands.run(Scene.create("", w, h, 30, 0xFF000000.toInt()), AssistComposer.compose(brief, seed))
                        if (made.skipped.isNotEmpty()) problems += "${style.id} ${kind.id} $seed ${made.skipped.map { it.json }}"
                        val file = File(dir.parentFile, "comp.png").absoluteFile
                        val at = (made.scene.totalTime * (if (kind == CompKind.Lyrics) 0.24f + 0.33f * seed else 0.6f)).toInt()
                        if (!work { app.engine.stillPng(made.scene, at, tw, th, file) }) problems += "no picture ${style.id} ${kind.id}"
                        else ImageIO.read(file).let { p ->
                            val lights = (0 until p.width step 3).flatMap { x -> (0 until p.height step 3).map { y -> p.getRGB(x, y).let { c -> ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 } } }
                            if (lights.max() - lights.min() < 50) problems += "flat ${style.id} ${kind.id} $seed ${lights.min()} ${lights.max()}"
                            sheet.graphics.drawImage(p, (k * 2 + seed) * tw, row * th, null)
                        }
                    }
                }
                File(dir, "style-$tall-${style.id}.txt").writeText("done")
            }
            ImageIO.write(sheet, "png", File(dir, if (tall) "comps-tall.png" else "comps-wide.png"))
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun aLookIsReadAndRebuilt() {
        val random = Random(2)
        val base = IntArray(3 * LOOK_W * 3 * LOOK_H) { i -> val x = i % (3 * LOOK_W); val y = i / (3 * LOOK_W); (128 + 60 * sin(x * 0.13) + 50 * sin(y * 0.21 + x * 0.05)).toInt().coerceIn(10, 245) }
        fun frame(n: Int): LookFrame {
            val t = n / 30f
            val shot = if (n < 45) 0 else 1
            val shake = if (n in 60..89) if (n % 2 == 0) 4 else -4 else 0
            val flash = if (n in 100..102) 150 else 0
            return LookFrame(t, IntArray(LOOK_W * LOOK_H) { i ->
                val x = i % LOOK_W + 40 + shake + shot * 57
                val y = i / LOOK_W + 40 + shot * 31
                val v = (if (shot == 0) base[y * 3 * LOOK_W + x] / 2 else 255 - base[y * 3 * LOOK_W + x]) + flash + random.nextInt(3)
                val r = (v * 1.1f + 12).toInt().coerceIn(0, 255)
                val g = v.coerceIn(0, 255)
                val b = (v * 0.8f).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            })
        }
        val look = LookMath.read(List(130, ::frame))!!
        assertEquals("${look.cuts}", 1, look.cuts.size)
        assertTrue("${look.cuts}", look.cuts.single() in 1.4f..1.6f)
        assertTrue("${look.flashes}", look.flashes.size == 1 && look.flashes.single() in 3.2f..3.5f)
        assertTrue("${look.shake}", look.shake > 0.12f)
        val calm = LookMath.read(List(40, ::frame))!!
        assertTrue("${calm.shake}", calm.shake < 0.05f && calm.cuts.isEmpty())
        desk("look", simple) {
            val kit = work { AssistKit.of(editor.settings.context) }
            val steps = LookMath.steps(look, null, 5f, timing = true, grade = true, moves = true)
            val made = kit.hands.run(editor.scene, steps)
            assertTrue("${made.skipped.map { it.json }}", made.skipped.isEmpty() && made.scene.bookmarks.size == 1)
            assertTrue(made.scene.layers.any { l -> l.effects.any { it["id"] == "absent.colorbalance" || it["id"] == "absent.coloradjust" } })
            val real = work { readLook(editor.settings.context, clip.toURI().toString()) }!!
            assertTrue("${real.seconds} ${real.cuts}", real.seconds > 1f && real.cuts.isEmpty())
            ui.runOnIdle { editor.openTool("room", null) }
            settle(6)
            shot("room-start")
        }
    }
}
