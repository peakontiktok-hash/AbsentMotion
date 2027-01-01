package app.absentmotion.ui.home

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.CameraTrackResult
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addTrackedCamera
import app.absentmotion.editor.canTrack
import app.absentmotion.editor.middleSpot
import app.absentmotion.editor.trackCamera
import app.absentmotion.platform.LocalContext
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
internal fun CameraTrackScreen(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val video = remember { state.selected?.takeIf { it.canTrack } ?: state.scene.layers.lastOrNull { it.canTrack && it.activeAt(state.sampleMs) } }
    var progress by remember { mutableFloatStateOf(-1f) }
    var job by remember { mutableStateOf<Job?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<CameraTrackResult?>(null) }
    var picked by remember { mutableStateOf(emptySet<Int>()) }
    fun start() {
        val layer = video ?: return
        if (job != null) return
        failed = null
        progress = 0f
        val document = state.scene
        job = scope.launch {
            try {
                val made = trackCamera(context, document, layer) { f -> withContext(Dispatchers.Main) { progress = f } }
                result = made
                picked = setOfNotNull(made.middleSpot())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = e.message ?: e.javaClass.simpleName
            } finally {
                progress = -1f
                job = null
            }
        }
    }
    val done = result
    ToolSheet(stringResource(R.string.camera_track_title), { if (job != null) { job?.cancel(); job = null; progress = -1f } else onClose() }, scrollable = false, bottom = {
        Column(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp)) {
            if (progress >= 0f) {
                Text(stringResource(R.string.camera_track_running), color = Am.Navy, fontSize = 15.sp)
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp).clip(RoundedCornerShape(4.dp)), color = Am.Accent, trackColor = Am.Navy.copy(alpha = 0.12f))
                BigButton(stringResource(R.string.cancel), Modifier.fillMaxWidth(), primary = false) { job?.cancel() }
            } else if (done != null) BigButton(stringResource(R.string.camera_track_add), Modifier.fillMaxWidth().testTag("camera-track-add")) {
                state.addTrackedCamera(done, picked.sorted())
                state.addOpen = false
                Toast.makeText(context, context.getString(R.string.camera_track_done), Toast.LENGTH_LONG).show()
                onClose()
            } else {
                failed?.let { Text(it, Modifier.padding(bottom = 10.dp), color = Am.Accent, fontSize = 14.sp, maxLines = 4) }
                BigButton(stringResource(R.string.start), Modifier.fillMaxWidth().testTag("camera-track-start"), enabled = video != null) { start() }
            }
        }
    }) {
        Spacer(Modifier.height(12.dp))
        val note = when {
            video == null -> R.string.ai_select_video_layer
            done == null -> R.string.camera_track_about
            done.path.turnsOnly -> R.string.camera_track_pan
            else -> R.string.camera_track_pick
        }
        Text(stringResource(note), color = Am.HomeDim, fontSize = 14.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(10.dp))
        if (done == null) return@ToolSheet
        val picture = remember(done) {
            Bitmap.createBitmap(IntArray(done.width * done.height) { i -> val v = done.picture[i].toInt() and 255; (255 shl 24) or (v shl 16) or (v shl 8) or v }, done.width, done.height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card).testTag("camera-track-points")) {
            Canvas(Modifier.fillMaxSize().pointerInput(done) {
                detectTapGestures { at ->
                    val k = min(size.width / done.width.toFloat(), size.height / done.height.toFloat())
                    val left = (size.width - done.width * k) / 2f
                    val top = (size.height - done.height * k) / 2f
                    fun far(i: Int) = done.spots[i].let { hypot(left + it.u * done.width * k - at.x, top + it.v * done.height * k - at.y) }
                    val near = done.spots.indices.minByOrNull(::far)?.takeIf { far(it) < 28.dp.toPx() } ?: return@detectTapGestures
                    picked = if (near in picked) picked - near else picked + near
                }
            }) {
                val k = min(size.width / done.width, size.height / done.height)
                val left = (size.width - done.width * k) / 2f
                val top = (size.height - done.height * k) / 2f
                drawImage(picture, IntOffset.Zero, IntSize(done.width, done.height), IntOffset(left.roundToInt(), top.roundToInt()), IntSize((done.width * k).roundToInt(), (done.height * k).roundToInt()))
                done.spots.forEachIndexed { i, spot ->
                    val p = Offset(left + spot.u * done.width * k, top + spot.v * done.height * k)
                    val on = i in picked
                    drawCircle(Color.Black.copy(alpha = 0.6f), (if (on) 9.dp else 4.5.dp).toPx(), p)
                    drawCircle(if (on) Am.Accent else Color(0xFF7CFFB2), (if (on) 7.dp else 3.dp).toPx(), p)
                }
            }
        }
    }
}
