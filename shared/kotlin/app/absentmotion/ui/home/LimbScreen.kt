package app.absentmotion.ui.home

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableIntStateOf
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
import app.absentmotion.ai.LimbStroke
import app.absentmotion.ai.Pose
import app.absentmotion.ai.SplitLayers
import app.absentmotion.ai.cutDrawn
import app.absentmotion.ai.cutLimbs
import app.absentmotion.ai.drawnLabels
import app.absentmotion.ai.fillFrom
import app.absentmotion.ai.guessPose
import app.absentmotion.ai.inpaintArea
import app.absentmotion.ai.limbLabels
import app.absentmotion.ai.paintLimbs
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

private const val LOOK_SIDE = 640
private val Tints = intArrayOf(0x4FC3F7, 0xFFB74D, 0x81C784, 0xAED581, 0xFFF176, 0x4DB6AC, 0x80CBC4, 0xDCE775, 0xBA68C8, 0xF06292, 0xFF8A65, 0x9575CD, 0xE57373, 0xFFAB91, 0x7986CB, 0x26A69A, 0xEF5350, 0xFFD54F)

internal fun limbName(limb: Limb): Int = when (limb) {
    Limb.Torso -> R.string.limb_torso
    Limb.Head -> R.string.limb_head
    Limb.UpperArmL, Limb.UpperArmR -> R.string.limb_upper_arm
    Limb.ForearmL, Limb.ForearmR -> R.string.limb_forearm
    Limb.HandL, Limb.HandR -> R.string.limb_hand
    Limb.ThighL, Limb.ThighR -> R.string.limb_thigh
    Limb.ShinL, Limb.ShinR -> R.string.limb_shin
    Limb.FootL, Limb.FootR -> R.string.limb_foot
    Limb.FrontHair -> R.string.limb_front_hair
    Limb.BackHair -> R.string.limb_back_hair
    Limb.ExtraA -> R.string.limb_extra_a
    Limb.ExtraB -> R.string.limb_extra_b
}

internal fun limbParts(tips: Boolean): Set<Limb> = Limb.entries.filter { !it.drawn && (tips || !it.tip) }.toSet()

private val DrawOrder = listOf(Limb.Head, Limb.FrontHair, Limb.BackHair, Limb.Torso, Limb.UpperArmL, Limb.ForearmL, Limb.HandL, Limb.UpperArmR, Limb.ForearmR, Limb.HandR, Limb.ThighL, Limb.ShinL, Limb.FootL, Limb.ThighR, Limb.ShinR, Limb.FootR, Limb.ExtraA, Limb.ExtraB)

internal class LimbPicture(val argb: IntArray, val width: Int, val height: Int) {
    val small: Float = min(1f, LOOK_SIDE.toFloat() / max(width, height))
    val smallWidth = max(1, (width * small).roundToInt())
    val smallHeight = max(1, (height * small).roundToInt())
    val look: IntArray = resample(argb, width, height, smallWidth, smallHeight)

    fun guess(): Pose = sizedPose(guessPose(look, smallWidth, smallHeight), 1f / small)

    fun plain(): ImageBitmap = Bitmap.createBitmap(look, smallWidth, smallHeight, Bitmap.Config.ARGB_8888).asImageBitmap()

    fun tinted(pose: Pose, parts: Set<Limb>, strokes: List<LimbStroke> = emptyList(), drawn: Boolean = false): ImageBitmap {
        val labels = if (drawn) drawnLabels(look, smallWidth, smallHeight, strokes, small) else limbLabels(look, smallWidth, smallHeight, sizedPose(pose, small), parts).also { paintLimbs(it, look, smallWidth, smallHeight, strokes, small, parts) }
        val out = IntArray(look.size) { i ->
            val p = look[i]
            val l = labels[i].toInt()
            val a = p ushr 24
            if (a == 0) 0 else if (l < 0) (a / 5) * 0x01010101 else {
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

internal suspend fun saveLimbs(context: android.content.Context, picture: LimbPicture, pose: Pose, parts: Set<Limb>, folder: File, strokes: List<LimbStroke> = emptyList(), drawn: Boolean = false, progress: suspend (Float) -> Unit): List<LimbFile> = withContext(Dispatchers.Default) {
    folder.mkdirs()
    val light = AiModel.RemoveLight
    val net = if (light.installed(context)) runCatching { AiNet.open(context, light) }.getOrNull() else null
    try {
        val w = picture.width
        val h = picture.height
        val mend: suspend (IntArray, BooleanArray) -> Unit = { pixels, hole ->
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
        val pieces = if (drawn) cutDrawn(picture.argb, w, h, strokes, mend) else cutLimbs(picture.argb, w, h, pose, parts, strokes = strokes, mend = mend)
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
            LimbFile(piece.limb, name, file, piece.pivotX / w, piece.pivotY / h, piece.on)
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
    var mode by remember { mutableIntStateOf(0) }
    var lines by remember { mutableStateOf<List<LimbStroke>>(emptyList()) }
    var strokes by remember { mutableStateOf<List<LimbStroke>>(emptyList()) }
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
        strokes = emptyList()
        lines = emptyList()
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
            BigButton(stringResource(R.string.start), Modifier.fillMaxWidth().testTag("limb-cut"), enabled = now != null && busy < 0f && (mode != 0 || lines.mapNotNull { it.limb }.distinct().size > 1)) {
                val from = source ?: return@BigButton
                val made = picture ?: return@BigButton
                work {
                    val folder = File(context.cacheDir, "limbs-${System.nanoTime()}")
                    try {
                        onAdd(from, saveLimbs(context, made, pose, limbParts(tips), folder, if (mode == 0) lines else strokes, mode == 0) { f -> withContext(Dispatchers.Main) { busy = f } })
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
        Text(stringResource(if (now == null) R.string.limb_about else when (mode) { 0 -> R.string.limb_draw_hint; 1 -> R.string.limb_hint; else -> R.string.limb_fix_hint }), color = Am.HomeDim, fontSize = 14.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(8.dp))
        if (start == null && now == null) PickCard(picked, unreadable, busy < 0f, R.string.split_pick) { picker.launch() }
        if (now != null) {
            Chips(listOf(stringResource(R.string.limb_draw), stringResource(R.string.limb_joints), stringResource(R.string.limb_fix)), mode, busy < 0f) { mode = it }
            if (mode == 1) {
                Spacer(Modifier.height(8.dp))
                Chips(listOf(stringResource(R.string.split_show_all), stringResource(R.string.limb_no_tips)), if (tips) 0 else 1, busy < 0f) { tips = it == 0 }
            }
            Spacer(Modifier.height(8.dp))
            if (mode == 0) PartPainter(now, pose, DrawOrder.toSet(), lines, busy < 0f, true) { lines = it }
            else if (mode == 2) PartPainter(now, pose, limbParts(tips), strokes, busy < 0f, false) { strokes = it } else JointEditor(now, pose, limbParts(tips), strokes, busy < 0f) { pose = it }
        }
    }
}

@Composable
private fun ColumnScope.JointEditor(picture: LimbPicture, pose: Pose, parts: Set<Limb>, strokes: List<LimbStroke>, enabled: Boolean, onPose: (Pose) -> Unit) {
    var tinted by remember(picture) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(picture, pose, parts) {
        delay(60)
        tinted = withContext(Dispatchers.Default) { picture.tinted(pose, parts, strokes) }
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

@Composable
private fun ColumnScope.PartPainter(picture: LimbPicture, pose: Pose, parts: Set<Limb>, strokes: List<LimbStroke>, enabled: Boolean, drawn: Boolean, onStrokes: (List<LimbStroke>) -> Unit) {
    var limb by remember { mutableStateOf<Limb?>(if (drawn) Limb.Head else Limb.Torso) }
    var brush by remember(picture) { mutableFloatStateOf(0.25f) }
    var smart by remember { mutableStateOf(true) }
    var tinted by remember(picture) { mutableStateOf<ImageBitmap?>(null) }
    var zoom by remember(picture) { mutableFloatStateOf(1f) }
    var shift by remember(picture) { mutableStateOf(Offset.Zero) }
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    LaunchedEffect(picture, pose, parts, strokes) { tinted = withContext(Dispatchers.Default) { if (drawn && strokes.isEmpty()) picture.plain() else picture.tinted(pose, parts, strokes, drawn) } }
    val sides = listOf(stringResource(R.string.sprite_trigger_left), stringResource(R.string.sprite_trigger_right))
    val all by rememberUpdatedState(strokes)
    val change by rememberUpdatedState(onStrokes)
    val pick by rememberUpdatedState(limb)
    val cling by rememberUpdatedState(smart)
    val radius = max(picture.width, picture.height) * (0.004f + 0.09f * brush * brush)
    val wide by rememberUpdatedState(radius)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
        for (l in if (drawn) DrawOrder + null else listOf<Limb?>(Limb.Torso) + Limb.entries.filter { it in parts && it != Limb.Torso } + listOf(null)) {
            val name = if (l == null) stringResource(if (drawn) R.string.limb_leave_out else R.string.limb_erase) else stringResource(limbName(l)) + when (l.name.last()) { 'L' -> " " + sides[0]; 'R' -> " " + sides[1]; else -> "" }
            val tint = if (l == null) Am.HomeDim else Color(Tints[l.ordinal % Tints.size] or 0xFF000000.toInt())
            Text(name, Modifier.testTag("limb-pick-${l?.name ?: "Erase"}").clip(RoundedCornerShape(12.dp)).background(if (limb == l) tint else Am.Card).clickable { limb = l }.padding(horizontal = 11.dp, vertical = 7.dp), color = if (limb == l) Color.Black else Am.Navy, fontSize = 13.sp, maxLines = 1)
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.spacedBy(8.dp), androidx.compose.ui.Alignment.CenterVertically) {
        if (drawn && smart) Spacer(Modifier.weight(1f)) else Text(stringResource(R.string.limb_brush), color = Am.HomeDim, fontSize = 13.sp)
        if (!drawn || !smart) app.absentmotion.ui.editor.panels.ThinSlider(brush, { brush = it }, Modifier.weight(1f).testTag("limb-brush"))
        ToolChip(stringResource(if (drawn) R.string.limb_spread else R.string.limb_smart), smart, enabled) { smart = !smart }
        ToolChip("−", false, zoom > 1f) { zoom = max(1f, zoom / 1.5f); if (zoom == 1f) shift = Offset.Zero }
        ToolChip("+", false, zoom < 8f) { zoom = min(8f, zoom * 1.5f) }
        ToolChip(stringResource(R.string.assist_undo), false, strokes.isNotEmpty()) { onStrokes(strokes.dropLast(1)) }
    }
    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card).testTag("limb-paint")) {
        fun fit(w: Float, h: Float) = min(w / picture.width, h / picture.height) * zoom
        fun corner(w: Float, h: Float) = Offset((w - picture.width * fit(w, h)) / 2f, (h - picture.height * fit(w, h)) / 2f) + shift
        Canvas(Modifier.fillMaxSize().padding(12.dp).pointerInput(picture, enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                fun place(at: Offset): Offset { val k = fit(size.width.toFloat(), size.height.toFloat()); val c = corner(size.width.toFloat(), size.height.toFloat()); return Offset((at.x - c.x) / k, (at.y - c.y) / k) }
                val points = ArrayList<Offset>()
                points += place(down.position)
                live = points.toList()
                var moving = false
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } >= 2) {
                        moving = true
                        live = emptyList()
                        val by = event.calculateZoom()
                        zoom = (zoom * by).coerceIn(1f, 8f)
                        shift = if (zoom == 1f) Offset.Zero else shift + event.calculatePan()
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    val main = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!main.pressed) break
                    main.consume()
                    if (!moving) { points += place(main.position); live = points.toList() }
                }
                if (!moving) change(all + LimbStroke(pick, wide, cling, points.map { it.x to it.y }))
                live = emptyList()
            }
        }) {
            val k = fit(size.width, size.height)
            val c = corner(size.width, size.height)
            tinted?.let { drawImage(it, IntOffset.Zero, IntSize(it.width, it.height), IntOffset(c.x.roundToInt(), c.y.roundToInt()), IntSize((picture.width * k).roundToInt(), (picture.height * k).roundToInt())) }
            val tint = limb?.let { Color(Tints[it.ordinal % Tints.size] or 0xFF000000.toInt()) } ?: Color.White
            val thin = drawn && smart
            if (drawn) for (s in strokes) if (s.smart) for (i in s.points.indices) {
                val to = Offset(c.x + s.points[i].first * k, c.y + s.points[i].second * k)
                val from = s.points.getOrNull(i - 1)?.let { Offset(c.x + it.first * k, c.y + it.second * k) } ?: to
                drawLine(Color.Black.copy(alpha = 0.6f), from, to, 5.dp.toPx(), StrokeCap.Round)
                drawLine(s.limb?.let { Color(Tints[it.ordinal % Tints.size] or 0xFF000000.toInt()) } ?: Color.White, from, to, 3.dp.toPx(), StrokeCap.Round)
            }
            for (i in live.indices) {
                val to = Offset(c.x + live[i].x * k, c.y + live[i].y * k)
                if (i == 0) drawCircle(tint.copy(alpha = 0.6f), if (thin) 2.dp.toPx() else radius * k, to) else drawLine(tint.copy(alpha = 0.6f), Offset(c.x + live[i - 1].x * k, c.y + live[i - 1].y * k), to, if (thin) 4.dp.toPx() else radius * 2 * k, StrokeCap.Round)
            }
        }
    }
}
