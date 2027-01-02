package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.assist.AgentCall
import app.absentmotion.assist.AgentLink
import app.absentmotion.assist.AgentReply
import app.absentmotion.assist.AssistSay
import app.absentmotion.assist.ColorMatch
import app.absentmotion.assist.ReadyLook
import app.absentmotion.assist.AssistStep
import app.absentmotion.assist.LOOK_H
import app.absentmotion.assist.LOOK_W
import app.absentmotion.assist.LookFrame
import app.absentmotion.assist.LookMath
import app.absentmotion.assist.readLook
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.AgentChat
import app.absentmotion.editor.AssistKit
import app.absentmotion.editor.isLamp
import app.absentmotion.editor.EditorState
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
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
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
        app.absentmotion.room.RoomHub.panel = false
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
        assertEquals(AssistSay.Comp, ask("give me a neon look").say)
    }

    private fun call(name: String, vararg args: Pair<String, Any>) = AgentCall("call_$name${args.size}", name, JSONObject(args.toMap()))

    private fun answer(say: String, vararg calls: AgentCall) = AgentReply(say, calls.toList(), JSONObject().put("role", "assistant").put("content", say).also { m ->
        if (calls.isNotEmpty()) m.put("tool_calls", JSONArray(calls.map { JSONObject().put("id", it.id).put("type", "function").put("function", JSONObject().put("name", it.name).put("arguments", it.args.toString())) }))
    })

    @Test fun theAssistantLooksWorksAndAnswers() = desk("agent", simple) {
        val kit = work { AssistKit.of(editor.settings.context) }
        val heard = ArrayList<JSONArray>()
        val script = listOf(
            answer("Let me look first.", call("look"), call("find", "text" to "glow", "kind" to "effect")),
            answer("", call("edit", "why" to "Neon night look", "steps" to JSONArray("""[{"do":"adjust","name":"CC","effects":[{"id":"absent.coloradjust","values":{"contrast":0.3,"saturation":1.3}}]},{"do":"overlay","id":"embers","opacity":0.7},{"do":"light","kind":"point","x":0.3,"y":0.3,"color":"#ff66aa"},{"do":"effect","id":"absent.nothing","on":"#7"},{"do":"split","on":"#7","at":[2.0]}]"""))),
            answer("", call("edit", "steps" to JSONArray("""[{"do":"tune","id":"absent.coloradjust","on":"CC","values":{"contrast":0.1}}]""")), call("layer", "id" to 7), call("look", "at" to JSONArray(listOf(0.5, 3)))),
            answer("Done. I added a neon color correction, embers and a pink light, and cut the square at 2 seconds."),
            answer("Press the graph button under the timeline to open it."),
        )
        val before = editor.scene
        ui.runOnIdle { editor.selectedId = 7; editor.openTool("assist", null) }
        settle(8)
        shot("agent-start")
        ui.runOnIdle { editor.agent = AgentChat(editor.settings.context, editor, kit) { AgentLink { all -> heard += JSONArray(all.toString()); script[heard.size - 1] } } }
        settle(4)
        shot("agent-empty")
        fun say(text: String) {
            ui.onNodeWithTag("assist-field").performTextInput(text)
            settle(1)
            ui.onNodeWithTag("assist-send").performClick()
            ui.waitUntil(timeoutMillis = 120_000) { ui.waitForIdle(); Thread.sleep(50); !editor.agent!!.busy && heard.size >= if (text.startsWith("how")) 5 else 4 }
            settle(4)
        }
        say("make a neon night look, my mail is someone@example.com")
        shot("agent-done")
        val scene = editor.scene
        assertTrue("${scene.layers.map { it.label }}", scene.layers.size == before.layers.size + 4)
        assertTrue(scene.layers.any { isLamp(it) })
        assertTrue(heard[0].toString().let { "PROJECT" in it && "someone@example.com" !in it })
        val results = heard[2].toString()
        assertTrue(results, "no effect with this id" in results)
        assertTrue("one picture is sent", heard[1].toString().contains("data:image/jpeg;base64,"))
        assertTrue("old pictures are dropped", Regex("data:image/jpeg").findAll(heard[3].toString()).count() in 2..4)
        assertEquals(6, editor.agent!!.lines.size + 3)
        say("how do I open the graph?")
        assertEquals("Press the graph button under the timeline to open it.", editor.agent!!.lines.last().text)
        ui.onNodeWithTag("agent-undo").performScrollTo().performClick()
        settle(3)
        assertEquals(before.layers.map { it.node }, editor.scene.layers.map { it.node })
        shot("agent-undone")
        ui.onNodeWithTag("agent-setup").performClick()
        settle(3)
        shot("agent-setup")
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

    @Test fun everyLookChangesThePictureAndKeepsItReadable() {
        val photo = root.resolve("shared/assets/enhance/after.jpg")
        val size = ImageIO.read(photo)
        val uri = photo.toURI().toString()
        desk("looks", """<scene width="960" height="540" fps="30" totalTime="3000" bgcolor="#ff101010"><media uri="$uri" width="${size.width}" height="${size.height}" type="image/jpeg"/><shape id="7" label="Photo" startTime="0" endTime="3000" fillType="media" mediaFillMode="fill" fillImage="$uri" s=".rect"><transform><location value="480,270,0"/></transform><property name="size" type="vec2" value="480,270"/></shape></scene>""") {
            val kit = work { AssistKit.of(editor.settings.context) }
            fun still(scene: Scene): BufferedImage { val f = File("build/look-still.png").absoluteFile; assertTrue(work { app.engine.stillPng(scene, 1200, 320, 180, f) }); return ImageIO.read(f) }
            val plain = still(editor.scene)
            fun tone(p: BufferedImage) = (0 until p.width step 4).flatMap { x -> (0 until p.height step 4).map { y -> p.getRGB(x, y).let { c -> ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 } } }.sorted()
            val stops = ReadyLook.stops(IntArray(320 * 180) { plain.getRGB(it % 320, it / 320) or (0xFF shl 24) })
            println("video looks use $stops stops")
            val problems = ArrayList<String>()
            val sheet = BufferedImage(320 * 5, 180 * 5, BufferedImage.TYPE_INT_RGB)
            sheet.graphics.drawImage(plain, 0, 0, null)
            kit.looks.forEachIndexed { i, look ->
                val made = kit.hands.run(editor.scene, look.steps(look.id, 1f, 0f, 3f, emptySet(), stops = stops))
                if (made.skipped.isNotEmpty()) problems += "${look.id} skips ${made.skipped.map { it.json }}"
                val p = still(made.scene)
                sheet.graphics.drawImage(p, (i + 1) % 5 * 320, (i + 1) / 5 * 180, null)
                val t = tone(p)
                if (t[t.size * 9 / 10] - t[t.size / 10] < 60) problems += "${look.id} is flat"
                if (t[t.size / 2] !in 12..242) problems += "${look.id} is lost at ${t[t.size / 2]}"
                val weak = tone(still(kit.hands.run(editor.scene, look.steps(look.id, 0.1f, 0f, 3f, emptySet(), stops = stops)).scene))
                val base = tone(plain)
                fun apart(a: List<Int>) = a.indices.sumOf { i -> kotlin.math.abs(a[i] - base[i]).toInt() } / a.size.toFloat()
                if (apart(weak) > apart(t) * 0.75f + 2) problems += "${look.id} ignores strength ${apart(weak)} ${apart(t)}"
            }
            ImageIO.write(sheet, "png", File(dir, "looks.png"))
            ui.runOnIdle { editor.selectedId = 7; editor.openTool("compose", null) }
            settle(40)
            shot("looks-window")
            assertTrue(problems.joinToString("\n"), problems.isEmpty())
        }
    }

    @Test fun colorsAreMatchedWithoutChangingTheShapes() {
        val random = Random(8)
        fun cloud(r: Int, g: Int, b: Int, wide: Int): IntArray = IntArray(6000) {
            val l = random.nextInt(-wide, wide)
            val (x, y, z) = listOf(r, g, b).map { v -> (v + l + random.nextInt(-9, 9)).coerceIn(0, 255) }
            (0xFF shl 24) or (x shl 16) or (y shl 8) or z
        }
        val mine = cloud(120, 130, 125, 60)
        val warm = cloud(170, 110, 70, 40)
        val v = ColorMatch.values(mine, warm)!!
        fun turned(p: Int): List<Double> { val f = listOf(16, 8, 0).map { (p shr it and 255) / 255.0 }; return "rgb".map { o -> "rgb".indices.sumOf { f[it] * v.getDouble("$o${"rgb"[it]}") } + v.getDouble("l$o") } }
        val out = mine.map(::turned)
        val mean = (0..2).map { c -> out.sumOf { it[c] } / out.size * 255 }
        assertTrue("$mean", kotlin.math.abs(mean[0] - 170) < 4 && kotlin.math.abs(mean[1] - 110) < 4 && kotlin.math.abs(mean[2] - 70) < 4)
        val same = ColorMatch.values(mine, mine)!!
        assertTrue("$same", kotlin.math.abs(same.getDouble("rr") - 1) < 0.02 && kotlin.math.abs(same.getDouble("rg")) < 0.02)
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
