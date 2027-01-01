package app.absentmotion.ui.editor

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.axesOf
import app.absentmotion.editor.hasSpaceCamera
import app.absentmotion.editor.seeFromCamera
import app.absentmotion.editor.standing
import app.absentmotion.editor.viewedCamera
import app.absentmotion.engine.SpaceEye
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.cameraFov
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

private const val SHOWN_LAYERS = 40
private const val PATH_POINTS = 48
private val Shade = Color(0xCC1C2030)

internal object SpaceDepth {
    var on by mutableStateOf(true)
}

private fun Scene.solids(timeMs: Int): List<Layer> = layers.filter { !it.hidden && it.kind != "audio" && it.activeAt(timeMs) }.takeLast(SHOWN_LAYERS)

internal fun DrawScope.drawSpaceDepth(state: EditorState, scale: Float, offset: Offset) {
    val space = state.spaceView ?: return
    val scene = state.scene
    val time = state.sampleMs
    val eye = SpaceEye(space, scene.width, scene.height)
    val floor = scene.height.toFloat()
    val size = max(scene.width, scene.height).toFloat()
    fun put(p: FloatArray): Offset? = eye.seen(p)?.let { Offset(it[0], it[1]) * scale + offset }
    fun line(a: FloatArray, b: FloatArray, color: Color, wide: Float, dash: PathEffect? = null) {
        val (x0, y0, x1, y1) = eye.line(a, b) ?: return
        drawLine(color, Offset(x0, y0) * scale + offset, Offset(x1, y1) * scale + offset, wide, StrokeCap.Round, pathEffect = dash)
    }
    fun ring(at: FloatArray, radius: Float, color: Color, filled: Boolean) {
        val path = Path()
        for (i in 0..28) {
            val a = 2 * PI * i / 28
            val p = put(floatArrayOf(at[0] + radius * cos(a).toFloat(), floor, at[2] + radius * sin(a).toFloat())) ?: return
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        if (filled) drawPath(path, color.copy(alpha = 0.3f))
        drawPath(path, color, style = Stroke(1.5.dp.toPx()))
    }
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    val camera = scene.viewedCamera(time)
    for (layer in scene.solids(time)) {
        val chosen = layer.id == state.selectedId
        if (layer.id == camera?.id && state.cameraFollow) continue
        val at = scene.standing(layer, time)
        val color = if (chosen) Am.Gold else if (layer.kind == "camera") Am.Accent else Color.White.copy(alpha = 0.45f)
        line(at, floatArrayOf(at[0], floor, at[2]), color, (if (chosen) 2f else 1f).dp.toPx(), dash)
        ring(at, size * (if (chosen) 0.045f else 0.03f), color, chosen)
        if (chosen) {
            line(floatArrayOf(at[0], floor, at[2]), floatArrayOf(at[0], floor, 0f), Color(0xFF4A8CFF), 2.dp.toPx())
            line(floatArrayOf(at[0], floor, 0f), floatArrayOf(scene.width / 2f, floor, 0f), Color(0xFFFF5A5A), 2.dp.toPx())
        }
    }
    if (camera == null || state.cameraFollow) return
    val axes = scene.axesOf(camera, time)
    val at = scene.standing(camera, time)
    val half = tan(Math.toRadians(camera.at(time, scene.fps).cameraFov / 2.0)).toFloat()
    val deep = (sqrt((at[0] - scene.width / 2f) * (at[0] - scene.width / 2f) + (at[1] - scene.height / 2f) * (at[1] - scene.height / 2f) + at[2] * at[2])).coerceIn(size * 0.25f, size * 1.2f)
    val w = half * deep * scene.width / size
    val h = half * deep * scene.height / size
    val corners = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (x, y) -> FloatArray(3) { at[it] + axes[2][it] * deep + axes[0][it] * w * x + axes[1][it] * h * y } }
    for (i in 0..3) {
        line(at, corners[i], Am.Accent.copy(alpha = 0.6f), 1.2.dp.toPx())
        line(corners[i], corners[(i + 1) % 4], Am.Accent, 1.8.dp.toPx())
    }
    var last: FloatArray? = null
    for (i in 0..PATH_POINTS) {
        val p = scene.standing(camera, camera.startTime + ((camera.endTime - camera.startTime - 1).coerceAtLeast(0).toLong() * i / PATH_POINTS).toInt())
        last?.let { if (abs(it[0] - p[0]) + abs(it[1] - p[1]) + abs(it[2] - p[2]) > 0.5f) line(it, p, Am.Accent.copy(alpha = 0.35f + 0.5f * i / PATH_POINTS), 2.5.dp.toPx()) }
        last = p
    }
    put(at)?.let { drawCircle(Am.Accent, 5.dp.toPx(), it) }
}

@Composable
internal fun SpaceWindows(state: EditorState, modifier: Modifier) {
    LaunchedEffect(state.cameraFollow, state.scene, state.sampleMs) { if (state.cameraFollow && !state.cameraLocked) state.seeFromCamera() }
    if (!SpaceDepth.on) return
    Column(modifier.padding(8.dp), Arrangement.spacedBy(6.dp), Alignment.End) {
        if (state.hasSpaceCamera) LensWindow(state)
        TopMap(state)
    }
}

@Composable
private fun LensWindow(state: EditorState) {
    val scene = state.scene
    val time = state.sampleMs
    val context = LocalContext.current
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(scene, time) {
        delay(120)
        val k = 288f / max(scene.width, scene.height)
        val w = (scene.width * k).roundToInt().coerceAtLeast(2)
        val h = (scene.height * k).roundToInt().coerceAtLeast(2)
        val file = File(context.cacheDir, "lens-window.png")
        if (state.engine.stillPng(scene, time, w, h, file)) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) }?.let { picture = it.asImageBitmap() }
    }
    val wide = scene.width >= scene.height
    Box(
        Modifier.testTag("lens-window").size(if (wide) 124.dp else 124.dp * (scene.width.toFloat() / scene.height), if (wide) 124.dp * (scene.height.toFloat() / scene.width) else 124.dp)
            .clip(RoundedCornerShape(6.dp)).background(if (state.cameraFollow) Am.Accent else Color.White.copy(alpha = 0.7f)).clickable { state.cameraFollow = !state.cameraFollow }.padding(1.5.dp)
            .clip(RoundedCornerShape(5.dp)).background(Color.Black),
    ) {
        picture?.let { Image(it, stringResource(R.string.camera_window), Modifier.fillMaxSize()) }
        Text(
            stringResource(R.string.camera_window), Modifier.align(Alignment.BottomStart).padding(3.dp).clip(RoundedCornerShape(4.dp)).background(Shade).padding(horizontal = 5.dp, vertical = 1.dp),
            color = Color.White, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false,
        )
    }
}

@Composable
private fun TopMap(state: EditorState) {
    val scene = state.scene
    val time = state.sampleMs
    val solids = scene.solids(time)
    val spots = solids.map { it to scene.standing(it, time) }
    val camera = scene.viewedCamera(time)
    val size = max(scene.width, scene.height).toFloat()
    val reach = spots.maxOfOrNull { (_, p) -> max(abs(p[0] - scene.width / 2f), abs(p[2])) }.let { max(it ?: 0f, size * 0.6f) * 1.15f }
    val chosen = spots.firstOrNull { it.first.id == state.selectedId }
    Column(Modifier.testTag("top-map").width(124.dp).clip(RoundedCornerShape(6.dp)).background(Shade).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.width(116.dp).height(78.dp)) {
            val k = minOf(this.size.width, this.size.height) / (2 * reach)
            val middle = Offset(this.size.width / 2f, this.size.height / 2f)
            fun put(x: Float, z: Float) = Offset(middle.x + (x - scene.width / 2f) * k, middle.y - z * k)
            for (i in -4..4) {
                val step = reach / 2f * i
                drawLine(Color.White.copy(alpha = if (i == 0) 0.3f else 0.1f), Offset(0f, middle.y + step * k), Offset(this.size.width, middle.y + step * k), 1f)
                drawLine(Color.White.copy(alpha = if (i == 0) 0.3f else 0.1f), Offset(middle.x + step * k, 0f), Offset(middle.x + step * k, this.size.height), 1f)
            }
            drawLine(Color.White.copy(alpha = 0.8f), put(0f, 0f), put(scene.width.toFloat(), 0f), 2.dp.toPx())
            if (camera != null) {
                val at = scene.standing(camera, time)
                val ahead = scene.axesOf(camera, time)[2]
                val half = Math.toRadians(camera.at(time, scene.fps).cameraFov * scene.width / size / 2.0)
                val way = kotlin.math.atan2(ahead[0].toDouble(), ahead[2].toDouble())
                val far = reach * 1.1f
                val cone = Path().apply {
                    put(at[0], at[2]).let { moveTo(it.x, it.y) }
                    for (side in listOf(-half, half)) put(at[0] + far * sin(way + side).toFloat(), at[2] + far * cos(way + side).toFloat()).let { lineTo(it.x, it.y) }
                    close()
                }
                drawPath(cone, Am.Accent.copy(alpha = 0.22f))
                drawPath(cone, Am.Accent.copy(alpha = 0.7f), style = Stroke(1.dp.toPx()))
            }
            for ((layer, p) in spots) drawCircle(
                if (layer.id == state.selectedId) Am.Gold else if (layer.kind == "camera") Am.Accent else Color.White.copy(alpha = 0.8f),
                (if (layer.id == state.selectedId) 4f else 2.5f).dp.toPx(), put(p[0], p[2]),
            )
        }
        val p = chosen?.second
        Text(
            if (p == null) stringResource(R.string.top_map) else "X ${(p[0] - scene.width / 2f).roundToInt()}  Y ${(p[1] - scene.height / 2f).roundToInt()}  Z ${p[2].roundToInt()}",
            color = if (p == null) Color.White else Am.Gold, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false,
        )
    }
}
