package app.absentmotion.editor

import app.absentmotion.engine.SpaceEye
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.CameraFov
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.keyframes
import app.absentmotion.ui.editor.panels.focalOf
import app.absentmotion.ui.editor.panels.fovOfFocal
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraViewTest {
    private val parent = """<nullobj id="3" startTime="0" endTime="2000"><transform><location value="200,100,50"/><rotation value="30"/><tilt value="20,40"/></transform></nullobj>"""

    private fun scene(more: String = "") = Scene.parse("""<scene width="1920" height="1080" fps="30" totalTime="2000" depthOrder="true">$parent
        <camera id="9" startTime="0" endTime="2000" type="perspective"$more><transform><location value="960,540,-1662"/></transform><fov value="60"/></camera></scene>""")

    private fun check(scene: Scene, view: SpaceView) {
        val moved = scene.update(9, 0) { scene.seenFrom(it, 0, view) }
        val camera = moved.layer(9)!!
        val eye = SpaceEye(view, 1920, 1080)
        moved.standing(camera, 0).forEachIndexed { i, v -> assertEquals(eye.place[i], v, 0.5f) }
        moved.axesOf(camera, 0).forEachIndexed { a, axis -> axis.forEachIndexed { i, v -> assertEquals("axis $a.$i of $view", eye.axes[a][i].toFloat(), v, 1e-3f) } }
    }

    @Test fun theCameraStandsWhereTheViewIs() {
        for (more in listOf("", """ parent="3"""")) for (view in listOf(SpaceView(0f, 0f), SpaceView(), SpaceView(-130f, 60f, 1.4f, 300f, -40f, 90f), SpaceView(90f, -30f), SpaceView(180f, 5f))) check(scene(more), view)
    }

    @Test fun lookingThroughTheCameraLeavesItInPlace() {
        val scene = scene()
        val view = scene.fromCamera(scene.layer(9)!!, 0)
        check(scene, view)
    }

    @Test fun oneButtonKeysTheWholeCamera() {
        val once = scene().update(9, 0) { it.withCameraKeys() }
        val twice = once.update(9, 1000) { it.withCameraKeys() }.update(9, 1000) { it.withCameraKeys() }
        for (ref in listOf(PropRef.Location, PropRef.Rotation, PropRef.Tilt, CameraFov)) {
            assertEquals(1, once.layer(9)!!.element(ref)!!.keyframes.size)
            assertEquals(2, twice.layer(9)!!.element(ref)!!.keyframes.size)
        }
    }

    @Test fun focalLengthMatchesAFullFrameCamera() {
        assertEquals(39.6f, fovOfFocal(50f), 0.05f)
        assertEquals(31.18f, focalOf(60f), 0.01f)
        assertEquals(85f, focalOf(fovOfFocal(85f)), 0.01f)
    }
}
