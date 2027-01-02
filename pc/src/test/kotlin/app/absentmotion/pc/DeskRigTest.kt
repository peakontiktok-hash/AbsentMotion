package app.absentmotion.pc

import android.net.Uri
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.ai.PhotoLayers
import app.absentmotion.ai.StyleArt
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.AssistKit
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.RigMoves
import app.absentmotion.editor.RigPart
import app.absentmotion.editor.addPhotoDepth
import app.absentmotion.editor.addStyled
import app.absentmotion.editor.rigPartOf
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.addCharacter
import app.absentmotion.ui.editor.openTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
class DeskRigTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
    private val dir = File("build/ui-shots/puppet").also { it.mkdirs() }

    private class Desk(val ui: SkikoComposeUiTest, val app: DeskAppState, val editor: EditorState, val dir: File) {
        fun settle(times: Int = 4) = with(ui) { repeat(times) { mainClock.advanceTimeBy(300); Thread.sleep(120); waitForIdle() } }
        fun shot(name: String) = with(ui) { ImageIO.write(onAllNodes(isRoot()).fetchSemanticsNodes().indices.last().let { onAllNodes(isRoot())[it] }.captureToImage().toAwtImage(), "png", File(dir, "$name.png")) }
        fun <T> work(block: suspend () -> T): T {
            var result: Result<T>? = null
            CoroutineScope(Dispatchers.Default).launch { result = runCatching { block() } }
            ui.waitUntil(timeoutMillis = 500_000) { ui.waitForIdle(); Thread.sleep(50); result != null }
            return result!!.getOrThrow()
        }
        fun still(scene: Scene, at: Int, w: Int, h: Int): BufferedImage { val f = File("build/rig-still.png").absoluteFile; assertTrue(work { app.engine.stillPng(scene, at, w, h, f) }); return ImageIO.read(f) }
    }

    private fun desk(name: String, xml: String, test: Desk.() -> Unit) {
        System.setProperty("am.data", File("build/rig-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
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

    private fun sheet(name: String, pictures: List<BufferedImage>) {
        val out = BufferedImage(pictures.sumOf { it.width }, pictures.maxOf { it.height }, BufferedImage.TYPE_INT_RGB)
        var x = 0
        for (p in pictures) { out.graphics.drawImage(p, x, 0, null); x += p.width }
        ImageIO.write(out, "png", File(dir, "$name.png"))
    }

    private fun psd(layers: List<Pair<String, BufferedImage>>, w: Int, h: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.writeBytes("8BPS"); out.writeShort(1); out.write(ByteArray(6)); out.writeShort(4); out.writeInt(h); out.writeInt(w); out.writeShort(8); out.writeShort(3)
        out.writeInt(0); out.writeInt(0)
        val info = ByteArrayOutputStream()
        val i = DataOutputStream(info)
        i.writeShort(layers.size)
        val plane = 2 + w * h
        for ((name, _) in layers) {
            i.writeInt(0); i.writeInt(0); i.writeInt(h); i.writeInt(w); i.writeShort(4)
            for (c in listOf(-1, 0, 1, 2)) { i.writeShort(c); i.writeInt(plane) }
            i.writeBytes("8BIMnorm"); i.write(255); i.write(0); i.write(0); i.write(0)
            val label = name.toByteArray()
            val padded = (label.size + 1 + 3) / 4 * 4
            i.writeInt(8 + padded); i.writeInt(0); i.writeInt(0); i.write(label.size); i.write(label); i.write(ByteArray(padded - 1 - label.size))
        }
        for ((_, p) in layers) for (shift in listOf(24, 16, 8, 0)) { i.writeShort(0); i.write(ByteArray(w * h) { ((p.getRGB(it % w, it / w) shr shift) and 255).toByte() }) }
        if (info.size() % 2 == 1) i.write(0)
        out.writeInt(info.size() + 8); out.writeInt(info.size()); out.write(info.toByteArray()); out.writeInt(0)
        out.writeShort(0); out.write(ByteArray(4 * w * h))
        return bytes.toByteArray()
    }

    private fun drawn(draw: Graphics2D.() -> Unit) = BufferedImage(400, 600, BufferedImage.TYPE_INT_ARGB).also { p -> p.createGraphics().apply { setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); stroke = BasicStroke(5f); draw(); dispose() } }

    private fun Graphics2D.oval(x: Int, y: Int, w: Int, h: Int, c: Color) { color = c; fillOval(x, y, w, h); color = Color(30, 25, 40); drawOval(x, y, w, h) }

    private fun character() = listOf(
        "back hair" to drawn { oval(95, 40, 210, 300, Color(120, 60, 170)) },
        "legwear" to drawn { color = Color(40, 40, 70); fillRect(150, 440, 38, 140); fillRect(212, 440, 38, 140) },
        "topwear" to drawn { color = Color(60, 120, 210); fillRoundRect(140, 270, 120, 190, 40, 40) },
        "handwear-l" to drawn { color = Color(240, 200, 170); fillRoundRect(262, 285, 32, 160, 30, 30) },
        "handwear-r" to drawn { color = Color(240, 200, 170); fillRoundRect(106, 285, 32, 160, 30, 30) },
        "neck" to drawn { color = Color(230, 185, 155); fillRect(182, 240, 36, 45) },
        "face" to drawn { oval(125, 80, 150, 180, Color(250, 215, 185)) },
        "eyewhite-l" to drawn { oval(212, 150, 42, 36, Color.WHITE) }, "eyewhite-r" to drawn { oval(146, 150, 42, 36, Color.WHITE) },
        "irides-l" to drawn { oval(222, 153, 22, 30, Color(200, 40, 90)) }, "irides-r" to drawn { oval(156, 153, 22, 30, Color(200, 40, 90)) },
        "mouth" to drawn { oval(185, 212, 30, 18, Color(200, 60, 70)) },
        "front hair" to drawn { oval(112, 60, 176, 80, Color(150, 80, 205)) },
    )

    @Test fun layerNamesAreUnderstood() {
        for ((name, part) in listOf("front hair" to RigPart.FrontHair, "back hair" to RigPart.BackHair, "Hair_Back" to RigPart.BackHair, "irides-l" to RigPart.Iris, "eyewhite-r" to RigPart.EyeWhite, "eyebrow-l" to RigPart.Brow, "handwear-l" to RigPart.Arm,
            "earwear" to RigPart.Earwear, "ears" to RigPart.Ear, "headwear" to RigPart.Headwear, "HeadBase" to RigPart.Face, "neckwear" to RigPart.Neckwear, "legwear" to RigPart.Leg, "Layer 12" to RigPart.Other, "LeftArm" to RigPart.Arm)) assertEquals(name, part, rigPartOf(name))
    }

    @Test fun aLayeredPictureBecomesAMovingCharacter() = desk("psd", """<scene width="400" height="600" fps="30" totalTime="6000" bgcolor="#ffdde6f0"/>""") {
        val file = File("build/hero.psd").absoluteFile.also { it.writeBytes(psd(character(), 400, 600)) }
        val context = android.content.Desk.context
        val count = work { withContext(Dispatchers.Main) { editor.addCharacter(context, Uri.fromFile(file), "Hero", RigMoves()) {} } }
        assertEquals(13, count)
        settle(4)
        val group = editor.scene.layers.single()
        val inner = Scene(group.node.child("scene")!!)
        assertEquals(15, inner.layers.size)
        val flat = BufferedImage(400, 600, BufferedImage.TYPE_INT_RGB).also { p -> p.graphics.apply { color = Color(0xDD, 0xE6, 0xF0); fillRect(0, 0, 400, 600) }; character().forEach { (_, l) -> p.graphics.drawImage(l, 0, 0, null) } }
        val rest = still(editor.scene, 5, 400, 600)
        fun gap(a: BufferedImage, b: BufferedImage): Float { var sum = 0L; for (y in 0 until 600 step 2) for (x in 0 until 400 step 2) { val p = a.getRGB(x, y); val q = b.getRGB(x, y); sum += abs((p shr 16 and 255) - (q shr 16 and 255)) + abs((p shr 8 and 255) - (q shr 8 and 255)) + abs((p and 255) - (q and 255)) }; return sum / 180_000f }
        val shots = listOf(5, 700, 1380, 2200, 2600, 3900).map { still(editor.scene, it, 400, 600) }
        sheet("rig-psd", listOf(flat) + shots)
        assertTrue("rest ${gap(flat, rest)}", gap(flat, rest) < 9f)
        fun whites(p: BufferedImage) = (140 until 260).sumOf { x -> (135 until 200).count { y -> val c = p.getRGB(x, y); (c shr 16 and 255) > 245 && (c shr 8 and 255) > 245 && (c and 255) > 245 } }
        assertTrue("open ${whites(shots[1])} shut ${whites(shots[2])}", whites(shots[2]) < whites(shots[1]) * 0.35f)
        assertTrue("moves ${gap(shots[0], shots[3])}", gap(shots[0], shots[3]) > 0.4f)
        assertTrue("stays together ${gap(shots[0], shots[3])}", gap(shots[0], shots[3]) < 16f)
        for (tool in listOf("photo3d", "styleart")) { ui.runOnIdle { editor.openTool(tool, null) }; settle(3); shot("sheet-$tool"); ui.runOnIdle { editor.studioSheet = null }; settle(1) }
    }

    @Test fun aPictureIsCutByDepth() {
        val w = 120
        val h = 80
        val argb = IntArray(w * h) { if (it % w in 40..79 && it / w in 20..69) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        val depth = ByteArray(w * h) { if (argb[it] == 0xFFFF0000.toInt()) 220.toByte() else 30 }
        val (back, front) = runBlocking { PhotoLayers.slices(argb, depth, w, h, 2) { _, _ -> } }
        assertTrue(back.first.all { (it ushr 24) == 255 && (it and 255) > 200 && (it shr 16 and 255) < 60 })
        assertTrue(front.second < back.second)
        assertEquals(255, front.first[45 * w + 60] ushr 24)
        assertEquals(0, front.first[5 * w + 5] ushr 24)
    }

    @Test fun aLivePhotoGetsDepthAndAStyle() {
        assumeTrue(System.getenv("AM_LIVE_CATALOG") == "1")
        val picture = File(root, "shared/assets/enhance/after.jpg")
        val size = ImageIO.read(picture)
        val uri = picture.toURI().toString()
        desk("photo", """<scene width="${size.width}" height="${size.height}" fps="30" totalTime="3000" bgcolor="#ff000000"><media uri="$uri" width="${size.width}" height="${size.height}" type="image/jpeg"/><shape id="1" label="Kiki" startTime="0" endTime="3000" fillType="media" mediaFillMode="fill" fillImage="$uri" s=".rect"><transform><location value="${size.width / 2},${size.height / 2},0"/></transform><property name="size" type="vec2" value="${size.width / 2},${size.height / 2}"/></shape></scene>""") {
            val context = android.content.Desk.context
            val kit = work { AssistKit.of(context) }
            val w = 480
            val h = 480 * size.height / size.width
            val plain = still(editor.scene, 10, w, h)
            val folder = File("build/photo-slices").absoluteFile.also { it.deleteRecursively() }
            val slices = work { PhotoLayers.cut(context, uri, 4, folder, 1280) {} }
            assertEquals(4, slices.size)
            sheet("photo-slices", slices.map { s -> val p = ImageIO.read(s.file); BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { o -> o.createGraphics().apply { color = Color(255, 0, 200); fillRect(0, 0, w, h); drawImage(p, 0, 0, w, h, null) } } })
            assertTrue(work { withContext(Dispatchers.Main) { editor.addPhotoDepth(context, kit, 1, slices, "orbit") } })
            settle(3)
            sheet("photo-move", listOf(plain) + listOf(0, 750, 1500, 2250).map { still(editor.scene, it, w, h) })
            shot("photo-editor")
            ui.runOnIdle { editor.undo() }
            settle(2)
            val media = editor.scene.media.first { it.uri == uri }
            val style = File(dir.parentFile, "style.png").absoluteFile
            ImageIO.write(BufferedImage(400, 400, BufferedImage.TYPE_INT_RGB).also { p -> val r = java.util.Random(1); p.createGraphics().apply { color = Color(20, 40, 110); fillRect(0, 0, 400, 400); repeat(900) { stroke = BasicStroke(3f + r.nextInt(7)); color = Color(r.nextInt(255), 90 + r.nextInt(165), 30 + r.nextInt(200)); val x = r.nextInt(400); val y = r.nextInt(400); drawArc(x, y, 20 + r.nextInt(60), 20 + r.nextInt(60), r.nextInt(360), 120) } } }, "png", style)
            val made = work { StyleArt.paint(context, uri, media, style.toURI().toString(), 1f, false, 768) {} }
            val own = work { StyleArt.paint(context, uri, media, style.toURI().toString(), 0.8f, true, 768) {} }
            sheet("style-art", listOf(ImageIO.read(style), ImageIO.read(made.file), ImageIO.read(own.file)).map { p -> BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(p, 0, 0, w, h, null) } })
            assertTrue(work { withContext(Dispatchers.Main) { editor.addStyled(context, 1, made) } })
            assertEquals(2, editor.scene.layers.size)
        }
    }
}
