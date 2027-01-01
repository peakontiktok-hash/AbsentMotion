package app.absentmotion.ui.home

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiNet
import app.absentmotion.ai.BestCutout
import app.absentmotion.ai.Bones
import app.absentmotion.ai.Joint
import app.absentmotion.ai.Limb
import app.absentmotion.ai.Pose
import app.absentmotion.ai.SplitLayers
import app.absentmotion.ai.cutLimbs
import app.absentmotion.ai.fillFrom
import app.absentmotion.ai.guessPose
import app.absentmotion.ai.inpaintArea
import app.absentmotion.ai.limbLabels
import app.absentmotion.ai.resample
import app.absentmotion.ai.sizedPose
import app.absentmotion.ai.solidShare
import app.absentmotion.ai.turned
import app.absentmotion.editor.LimbFile
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.rememberMediaPicker
import app.absentmotion.tools.PickedMedia
import app.absentmotion.tools.readPicked
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val LOOK_SIDE = 420
private val Tints = intArrayOf(0x4FC3F7, 0xFFB74D, 0x81C784, 0xAED581, 0xFFF176, 0x4DB6AC, 0x80CBC4, 0xDCE775, 0xBA68C8, 0xF06292, 0xFF8A65, 0x9575CD, 0xE57373, 0xFFAB91)

internal fun limbName(limb: Limb): Int = when (limb) {
    Limb.Torso -> R.string.limb_torso
    Limb.Head -> R.string.limb_head
    Limb.UpperArmL, Limb.UpperArmR -> R.string.limb_upper_arm
    Limb.ForearmL, Limb.ForearmR -> R.string.limb_forearm
    Limb.HandL, Limb.HandR -> R.string.limb_hand
    Limb.ThighL, Limb.ThighR -> R.string.limb_thigh
    Limb.ShinL, Limb.ShinR -> R.string.limb_shin
    Limb.FootL, Limb.FootR -> R.string.limb_foot
}

internal fun limbParts(tips: Boolean): Set<Limb> = Limb.entries.filter { tips || !it.tip }.toSet()

internal class LimbPicture(val argb: IntArray, val width: Int, val height: Int) {
    val small: Float = min(1f, LOOK_SIDE.toFloat() / max(width, height))
    val smallWidth = max(1, (width * small).roundToInt())
    val smallHeight = max(1, (height * small).roundToInt())
    val look: IntArray = resample(argb, width, height, smallWidth, smallHeight)

    fun guess(): Pose = sizedPose(guessPose(look, smallWidth, smallHeight), 1f / small)

    fun tinted(pose: Pose, parts: Set<Limb>): ImageBitmap {
        val labels = limbLabels(look, smallWidth, smallHeight, sizedPose(pose, small), parts)
        val out = IntArray(look.size) { i ->
            val p = look[i]
            val l = labels[i].toInt()
            val a = p ushr 24
            if (l < 0 || a == 0) 0 else {
                val t = Tints[l % Tints.size]
                fun mix(s: Int) = (((p shr s) and 255) * 0.55f + ((t shr s) and 255) * 0.45f).roundToInt() * a / 255
                (a shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
            }
        }
        return Bitmap.createBitmap(out, smallWidth, smallHeight, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

internal suspend fun readLimbPicture(context: android.content.Context, source: SplitSource, progress: suspend (Float) -> Unit): LimbPicture = withContext(Dispatchers.Default) {
    fun upright(uri: String): LimbPicture {
        val (argb, w, h) = SplitLayers.decode(context, uri)
        if (source.rotation % 360 == 0) return LimbPicture(argb, w, h)
        val bitmap = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888).turned(source.rotation)
        val turned = IntArray(w * h).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
        return LimbPicture(turned, bitmap.width, bitmap.height).also { bitmap.recycle() }
    }
    val plain = upright(source.uri)
    if (solidShare(plain.argb) < 0.97f) return@withContext plain
    val best = AiModel.Cutout.installed(context)
    if (!best) BestCutout.installSmall(context) { }
    progress(0.3f)
    val report: suspend (Float, String) -> Unit = { f, _ -> progress(0.3f + f * 0.6f) }
    val made = if (best) BestCutout.run(context, source.uri, null, 2048, progress = report) else BestCutout.runSmall(context, source.uri, null, 2048, progress = report)
    try { upright(android.net.Uri.fromFile(made.file).toString()) } finally { made.file.delete() }
}

internal suspend fun saveLimbs(context: android.content.Context, picture: LimbPicture, pose: Pose, parts: Set<Limb>, folder: File, progress: suspend (Float) -> Unit): List<LimbFile> = withContext(Dispatchers.Default) {
    folder.mkdirs()
    val light = AiModel.RemoveLight
    val net = if (light.installed(context)) runCatching { AiNet.open(context, light) }.getOrNull() else null
    try {
        val w = picture.width
        val h = picture.height
        val pieces = cutLimbs(picture.argb, w, h, pose, parts) { pixels, hole ->
            fillFrom(pixels, hole, w, h)
            if (net != null) {
                val seen = pixels.copyOf()
                fillFrom(seen, BooleanArray(seen.size) { (seen[it] ushr 24) < 200 }, w, h)
                val made = try {
                    inpaintArea(net, true, 512, seen, w, h, ByteArray(hole.size) { if (hole[it]) -1 else 0 })
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (made != null) {
                    val (window, fill) = made
                    for (y in 0 until window.height) for (x in 0 until window.width) {
                        val p = (window.y + y) * w + window.x + x
                        if (hole[p]) pixels[p] = fill[y * window.width + x] or 0xFF000000.toInt()
                    }
                }
            }
        }
        progress(0.5f)
        val side = listOf(context.getString(R.string.sprite_trigger_left), context.getString(R.string.sprite_trigger_right))
        pieces.mapIndexed { i, piece ->
            val name = context.getString(limbName(piece.limb)) + when (piece.limb.name.last()) { 'L' -> " " + side[0]; 'R' -> " " + side[1]; else -> "" }
            val file = File(folder, "limb-$i.png")
            val bitmap = Bitmap.createBitmap(piece.pixels, w, h, Bitmap.Config.ARGB_8888)
            try {
                withContext(Dispatchers.IO) { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            } finally {
                bitmap.recycle()
            }
            progress(0.5f + 0.5f * (i + 1) / pieces.size)
            LimbFile(piece.limb, name, file, piece.pivotX / w, piece.pivotY / h)
        }
    } finally {
        net?.close()
    }
}

@Composable
internal fun LimbScreen(start: SplitSource?, onAdd: suspend (SplitSource, List<LimbFile>) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(start) }
    var picked by remember { mutableStateOf<PickedMedia?>(null) }
    var unreadable by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<LimbPicture?>(null) }
    var pose by remember { mutableStateOf<Pose>(emptyMap()) }
    var tips by remember { mutableStateOf(true) }
    var busy by remember { mutableFloatStateOf(-1f) }
    var job by remember { mutableStateOf<Job?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    val picker = rememberMediaPicker(imageOnly = true) { uri ->
        if (uri != null) scope.launch {
            val media = readPicked(context, uri)?.takeIf { !it.source.video }
            picked = media
            unreadable = media == null
            if (media != null) source = SplitSource(media.uri.toString(), media.rotation, media.name)
        }
    }
    fun work(run: suspend () -> Unit) {
        if (job != null) return
        failed = null
        busy = 0f
        job = scope.launch {
            try { run() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = e.message ?: e.javaClass.simpleName } finally { busy = -1f; job = null }
        }
    }
    LaunchedEffect(source) {
        val from = source ?: return@LaunchedEffect
        picture = null
        work {
            val read = readLimbPicture(context, from) { f -> withContext(Dispatchers.Main) { busy = f } }
            pose = withContext(Dispatchers.Default) { read.guess() }
            picture = read
        }
    }
    val now = picture
    ToolSheet(stringResource(R.string.limb_title), { if (job != null && now != null) job?.cancel() else { job?.cancel(); onClose() } }, scrollable = false, bottom = {
        Column(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp)) {
            if (busy >= 0f) LinearProgressIndicator(progress = { busy.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(4.dp)), color = Am.Accent, trackColor = Am.Navy.copy(alpha = 0.12f))
            failed?.let { Text(it, Modifier.padding(bottom = 10.dp), color = Am.Accent, fontSize = 14.sp, maxLines = 3) }
            BigButton(stringResource(R.string.start), Modifier.fillMaxWidth().testTag("limb-cut"), enabled = now != null && busy < 0f) {
                val from = source ?: return@BigButton
                val made = picture ?: return@BigButton
                work {
                    val folder = File(context.cacheDir, "limbs-${System.nanoTime()}")
                    try {
                        onAdd(from, saveLimbs(context, made, pose, limbParts(tips), folder) { f -> withContext(Dispatchers.Main) { busy = f } })
                        Toast.makeText(context, context.getString(R.string.limb_done), Toast.LENGTH_LONG).show()
                    } finally {
                        folder.deleteRecursively()
                    }
                    onClose()
                }
            }
        }
    }) {
        Spacer(Modifier.height(12.dp))
        Text(stringResource(if (now == null) R.string.limb_about else R.string.limb_hint), color = Am.HomeDim, fontSize = 14.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(8.dp))
        if (start == null && now == null) PickCard(picked, unreadable, busy < 0f, R.string.split_pick) { picker.launch() }
        if (now != null) {
            Chips(listOf(stringResource(R.string.split_show_all), stringResource(R.string.limb_no_tips)), if (tips) 0 else 1, busy < 0f) { tips = it == 0 }
            Spacer(Modifier.height(8.dp))
            JointEditor(now, pose, limbParts(tips), busy < 0f) { pose = it }
        }
    }
}

@Composable
private fun ColumnScope.JointEditor(picture: LimbPicture, pose: Pose, parts: Set<Limb>, enabled: Boolean, onPose: (Pose) -> Unit) {
    var tinted by remember(picture) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(picture, pose, parts) {
        delay(60)
        tinted = withContext(Dispatchers.Default) { picture.tinted(pose, parts) }
    }
    val live by rememberUpdatedState(pose)
    val change by rememberUpdatedState(onPose)
    var held by remember { mutableStateOf<Joint?>(null) }
    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card).testTag("limb-joints")) {
        Canvas(Modifier.fillMaxSize().padding(20.dp).pointerInput(picture, enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                val k = min(size.width / picture.width.toFloat(), size.height / picture.height.toFloat())
                val left = (size.width - picture.width * k) / 2f
                val top = (size.height - picture.height * k) / 2f
                val near = live.entries.minByOrNull { (_, p) -> hypot(left + p.first * k - down.position.x, top + p.second * k - down.position.y) } ?: return@awaitEachGesture
                if (hypot(left + near.value.first * k - down.position.x, top + near.value.second * k - down.position.y) > 30.dp.toPx()) return@awaitEachGesture
                down.consume()
                val from = near.value
                held = near.key
                drag(down.id) { to ->
                    to.consume()
                    val by = to.position - down.position
                    change(live + (near.key to ((from.first + by.x / k).coerceIn(0f, picture.width - 1f) to (from.second + by.y / k).coerceIn(0f, picture.height - 1f))))
                }
                held = null
            }
        }) {
            val k = min(size.width / picture.width, size.height / picture.height)
            val left = (size.width - picture.width * k) / 2f
            val top = (size.height - picture.height * k) / 2f
            tinted?.let { drawImage(it, IntOffset.Zero, IntSize(it.width, it.height), IntOffset(left.roundToInt(), top.roundToInt()), IntSize((picture.width * k).roundToInt(), (picture.height * k).roundToInt())) }
            fun at(j: Joint) = pose.getValue(j).let { Offset(left + it.first * k, top + it.second * k) }
            if (pose.isEmpty()) return@Canvas
            for ((a, b) in Bones) {
                drawLine(Color.Black.copy(alpha = 0.55f), at(a), at(b), 4.dp.toPx(), StrokeCap.Round)
                drawLine(Color.White, at(a), at(b), 2.dp.toPx(), StrokeCap.Round)
            }
            for (j in pose.keys) {
                val r = (if (j == held) 9.dp else 6.dp).toPx()
                drawCircle(Color.Black.copy(alpha = 0.6f), r + 1.5.dp.toPx(), at(j))
                drawCircle(if (j == held) Am.Accent else Color.White, r, at(j))
            }
        }
    }
}
