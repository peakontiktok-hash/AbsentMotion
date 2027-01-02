package app.absentmotion.ui.editor

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.PhotoLayers
import app.absentmotion.assist.ColorMatch
import app.absentmotion.compat.copyToTempPsd
import app.absentmotion.compat.psdLayerGroup
import app.absentmotion.compat.readPsd
import app.absentmotion.editor.AssistKit
import app.absentmotion.editor.CharacterRig
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.RigBox
import app.absentmotion.editor.RigMoves
import app.absentmotion.editor.addAndSelect
import app.absentmotion.editor.addPhotoDepth
import app.absentmotion.editor.LampKind
import app.absentmotion.editor.addLamp
import app.absentmotion.editor.assist
import app.absentmotion.editor.addMorph
import app.absentmotion.editor.canMorph
import app.absentmotion.editor.chosenForAssist
import app.absentmotion.editor.isLamp
import app.absentmotion.editor.readLampDepth
import app.absentmotion.editor.keepCopy
import app.absentmotion.export.formatBytes
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.mapMediaUris
import app.absentmotion.platform.ActivityResultContracts
import app.absentmotion.platform.Context
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.ui.editor.panels.PanelSwitch
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

internal enum class StudioSheet { Character, Photo, Style, Lamp, Morph }

internal class RigResult(val layer: Layer, val media: List<MediaDeclaration>, val parts: Int)

internal fun inkBox(file: File, left: Float, top: Float, width: Float, height: Float): RigBox? {
    val picture = android.graphics.BitmapFactory.decodeFile(file.path) ?: return null
    val w = picture.width
    val h = picture.height
    val row = IntArray(w)
    var x0 = w
    var x1 = -1
    var y0 = h
    var y1 = -1
    for (y in 0 until h step max(1, h / 512)) {
        picture.getPixels(row, 0, w, 0, y, w, 1)
        val from = row.indexOfFirst { (it ushr 24) > 40 }
        if (from < 0) continue
        x0 = minOf(x0, from)
        x1 = max(x1, row.indexOfLast { (it ushr 24) > 40 })
        y0 = minOf(y0, y)
        y1 = y
    }
    picture.recycle()
    if (x1 < x0 || y1 < y0) return null
    return RigBox(left + width * x0 / w, top + height * y0 / h, left + width * (x1 + 1) / w, top + height * (y1 + 1) / h)
}

internal fun rigLayered(kit: AssistKit, inner: Scene, moves: RigMoves): Pair<Scene, Int> {
    val boxes = HashMap<Long, RigBox>()
    for (l in inner.layers) {
        val uri = l.mediaFill?.uri ?: continue
        val half = l.prop("size")?.takeIf { it.size >= 2 } ?: continue
        val file = runCatching { File(java.net.URI(uri)) }.getOrNull()?.takeIf { it.isFile } ?: continue
        val at = l.location
        inkBox(file, at[0] - half[0], at[1] - half[1], half[0] * 2, half[1] * 2)?.let { boxes[l.id] = it }
    }
    return CharacterRig(kit.effects, AppText.get(R.string.rig_body), AppText.get(R.string.rig_head)).rig(inner, boxes, moves)
}

internal suspend fun EditorState.addCharacter(context: Context, uri: Uri, title: String, moves: RigMoves, progress: (Float) -> Unit): Int {
    val kit = withContext(Dispatchers.Default) { AssistKit.of(context) }
    val folder = File(context.cacheDir, "character-${System.nanoTime()}").also { it.mkdirs() }
    try {
        val result = withContext(Dispatchers.IO) { readPsd(copyToTempPsd(context.contentResolver.openInputStream(uri)!!, folder), title, folder, scene.fps, onProgress = { progress(it * 0.7f) }) }
        val start = scene.frameStart(frame)
        val length = max(6_000, scene.totalTime - start)
        val group = psdLayerGroup(result, title, scene, start, scene.endTimeFor(frame, length))
        val inner = Scene(group.node.child("scene")!!)
        val (rigged, count) = withContext(Dispatchers.Default) { rigLayered(kit, inner, moves) }
        val kept = HashMap<String, MediaDeclaration>()
        for (m in result.media) keepCopy(context, m, always = true).takeIf { store.inMediaFolder(it.uri) }?.let { kept[m.uri] = it }
        progress(0.95f)
        val node = group.node.copy(children = group.node.children.map { if (it.name == "scene") rigged.node.mapMediaUris { u -> kept[u]?.uri ?: u } else it })
        edit { now -> kept.values.fold(now) { s, m -> s.withMedia(m) }.add(Layer(node)) }
        selectedId = scene.layers.lastOrNull { it.kind == "embedScene" }?.id
        return count
    } finally { withContext(Dispatchers.IO) { folder.deleteRecursively() } }
}

@Composable
internal fun StudioSheetHost(state: EditorState) {
    when (state.studioSheet) {
        StudioSheet.Character -> CharacterSheet(state) { state.studioSheet = null }
        StudioSheet.Photo -> PhotoSheet(state) { state.studioSheet = null }
        StudioSheet.Style -> StyleSheet(state) { state.studioSheet = null }
        StudioSheet.Lamp -> LampSheet(state) { state.studioSheet = null }
        StudioSheet.Morph -> MorphSheet(state) { state.studioSheet = null }
        null -> Unit
    }
}

private class Work(private val scope: kotlinx.coroutines.CoroutineScope) {
    var busy by mutableFloatStateOf(-1f)
    var failed by mutableStateOf<String?>(null)
    private var job: Job? = null
    fun run(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        failed = null
        busy = 0f
        job = scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = (e as? app.absentmotion.compat.PsdError)?.text?.toString() ?: e.message ?: AppText.get(R.string.ai_model_failed) } finally { busy = -1f } }
    }
}

@Composable
private fun WorkLine(work: Work) {
    if (work.busy >= 0f) LinearProgressIndicator(progress = { work.busy.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 6.dp), color = Am.Accent, trackColor = Am.Field)
    work.failed?.let { Text(it, color = Am.OnDark, fontSize = 14.sp, lineHeight = 19.sp) }
}

@Composable
private fun Explain(text: String) = Text(text, color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun Heading(text: String) = Text(text, color = Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Choice(name: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).toggleable(on, role = Role.Switch, onValueChange = change), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp)
    PanelSwitch(on, onChange = change)
}

@Composable
private fun SheetBody(content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(bottom = 14.dp), Arrangement.spacedBy(10.dp)) { content() }

@Composable
private fun CharacterSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val work = Work(rememberCoroutineScope()).let { remember { it } }
    var blink by remember { mutableStateOf(true) }
    var breathe by remember { mutableStateOf(true) }
    var hair by remember { mutableStateOf(true) }
    var head by remember { mutableStateOf(true) }
    var talk by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.firstOrNull()?.let { uri -> work.run {
            val count = state.addCharacter(context, uri, AppText.get(R.string.rig_title), RigMoves(blink, breathe, hair, head, talk)) { work.busy = it }
            state.hint(if (count > 0) R.string.rig_done else R.string.rig_no_names)
            onClose()
        } }
    }
    MotionSheet(stringResource(R.string.limb_title), onClose) { SheetBody {
        Explain(stringResource(R.string.rig_quick_about))
        DialogPill(stringResource(R.string.rig_cut), Modifier.fillMaxWidth().testTag("rig-cut")) { onClose(); state.toolOpen = 17 }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Am.Line))
        Heading(stringResource(R.string.rig_best))
        Explain(stringResource(R.string.rig_best_about))
        DialogPill(stringResource(R.string.rig_pick), Modifier.fillMaxWidth().testTag("rig-pick"), primary = false, editor = true, enabled = work.busy < 0f) { picker.launch(arrayOf("image/vnd.adobe.photoshop", "image/x-photoshop", "application/octet-stream")) }
        WorkLine(work)
        Choice(stringResource(R.string.rig_blink), blink) { blink = it }
        Choice(stringResource(R.string.rig_breathe), breathe) { breathe = it }
        Choice(stringResource(R.string.rig_hair), hair) { hair = it }
        Choice(stringResource(R.string.rig_head_moves), head) { head = it }
        Choice(stringResource(R.string.rig_talk), talk) { talk = it }
    } }
}

@Composable
private fun PhotoSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val work = Work(rememberCoroutineScope()).let { remember { it } }
    var count by remember { mutableIntStateOf(4) }
    var move by remember { mutableStateOf("push-in") }
    val layer = state.selected?.takeIf { it.mediaFill?.video == false }
    val missing = remember { listOf(AiModel.Depth, AiModel.RemoveLight).filter { !it.installed(context) }.sumOf { it.bytes } }
    MotionSheet(stringResource(R.string.photo3d_title), onClose) { SheetBody {
        Explain(stringResource(if (layer == null) R.string.photo3d_need else R.string.photo3d_about))
        if (missing > 0) Explain(stringResource(R.string.studio_download, formatBytes(missing)))
        Heading(stringResource(R.string.photo3d_layers))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (n in 2..6) Chip("$n", count == n) { count = n } }
        Heading(stringResource(R.string.photo3d_camera))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (m in app.absentmotion.model.CameraMove.entries) Chip(stringResource(m.label), move == m.id) { move = m.id } }
        WorkLine(work)
        DialogPill(stringResource(R.string.start), Modifier.fillMaxWidth().testTag("photo-start"), enabled = layer != null && work.busy < 0f) {
            val from = layer ?: return@DialogPill
            work.run {
                val folder = File(context.cacheDir, "photo-${System.nanoTime()}")
                try {
                    val kit = withContext(Dispatchers.Default) { AssistKit.of(context) }
                    val slices = PhotoLayers.cut(context, from.mediaFill!!.uri, count, folder, if (PlatformFeatures.desktop) 2048 else 1280) { work.busy = it }
                    if (state.addPhotoDepth(context, kit, from.id, slices, move)) onClose()
                } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { folder.deleteRecursively() } }
            }
        }
    } }
}

@Composable
private fun StyleSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val work = Work(rememberCoroutineScope()).let { remember { it } }
    var style by remember { mutableStateOf<IntArray?>(null) }
    var shown by remember { mutableStateOf<ImageBitmap?>(null) }
    var mine by remember { mutableStateOf<IntArray?>(null) }
    var strength by remember { mutableFloatStateOf(1f) }
    var bright by remember { mutableStateOf(false) }
    var after by remember { mutableStateOf<ImageBitmap?>(null) }
    val kit by produceState<AssistKit?>(null) { value = withContext(Dispatchers.Default) { AssistKit.of(context) } }
    val layer = state.selected?.takeIf { it.mediaFill != null && !it.locked }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.firstOrNull()?.let { uri ->
            work.run {
                val film = context.contentResolver.getType(uri).orEmpty().startsWith("video") || Regex("(?i)\\.(mp4|mov|mkv|webm|avi)$").containsMatchIn(uri.toString())
                style = checkNotNull(ColorMatch.pixels(context, uri.toString(), film)) { AppText.get(R.string.ai_cannot_decode_image) }
                shown = if (film) null else withContext(Dispatchers.IO) { app.absentmotion.media.decodePicture(context.contentResolver, uri, 400, keepOutOfMemory = true) }?.asImageBitmap()
            }
        }
    }
    LaunchedEffect(layer?.id) { mine = runCatching { app.absentmotion.editor.mine(context, state, layer) }.getOrNull() }
    fun steps(): List<app.absentmotion.assist.AssistStep> {
        val values = ColorMatch.values(mine ?: return emptyList(), style ?: return emptyList()) ?: return emptyList()
        values.put("amount", strength).put("keep", if (bright) 1 else 0)
        return listOf(if (layer != null) app.absentmotion.assist.AssistStep.of("do" to "effect", "id" to "absent.colormatch", "on" to "#${layer.id}", "values" to values)
            else app.absentmotion.assist.AssistStep.of("do" to "adjust", "name" to AppText.get(R.string.styleart_title), "start" to 0, "effects" to org.json.JSONArray().put(org.json.JSONObject().put("id", "absent.colormatch").put("values", values))))
    }
    LaunchedEffect(style, mine, strength, bright, kit) {
        val k = kit ?: return@LaunchedEffect
        val made = withContext(Dispatchers.Default) { steps().takeIf { it.isNotEmpty() }?.let { k.hands.run(state.scene, it).scene } } ?: return@LaunchedEffect
        val file = File(context.cacheDir, "match-after.png")
        val scale = 560f / max(made.width, made.height)
        if (state.engine.stillPng(made, state.timeMs, max(2, (made.width * scale).toInt()), max(2, (made.height * scale).toInt()), file)) after = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(file.path) }?.asImageBitmap()
    }
    MotionSheet(stringResource(R.string.styleart_title), onClose) { SheetBody {
        Explain(stringResource(if (state.scene.layers.isEmpty()) R.string.looks_empty else R.string.styleart_about))
        DialogPill(stringResource(if (style == null) R.string.styleart_pick else R.string.styleart_other), Modifier.fillMaxWidth().testTag("style-pick"), primary = style == null, editor = true) { picker.launch(arrayOf("image/*", "video/*")) }
        if (style != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            shown?.let { Image(it, null, Modifier.weight(1f).height(190.dp), contentScale = ContentScale.Fit) }
            after?.let { Image(it, null, Modifier.weight(1f).height(190.dp).testTag("style-after"), contentScale = ContentScale.Fit) }
        }
        Heading(stringResource(R.string.styleart_strength))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (s in listOf(0.35f, 0.6f, 0.8f, 1f)) Chip("${(s * 100).toInt()}%", strength == s) { strength = s } }
        Choice(stringResource(R.string.styleart_light), bright) { bright = it }
        WorkLine(work)
        DialogPill(stringResource(R.string.styleart_apply), Modifier.fillMaxWidth().testTag("style-start"), enabled = style != null && mine != null && work.busy < 0f) { kit?.let { if (state.assist(it, steps()) > 0) onClose() } }
    } }
}

@Composable
private fun LampSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val work = Work(rememberCoroutineScope()).let { remember { it } }
    val kit by produceState<AssistKit?>(null) { value = withContext(Dispatchers.Default) { AssistKit.of(context) } }
    val lamps = state.scene.layers.filter(::isLamp)
    val lamp = state.selected?.takeIf(::isLamp) ?: lamps.lastOrNull()
    val missing = remember { if (AiModel.Depth.installed(context)) 0L else AiModel.Depth.bytes }
    MotionSheet(stringResource(R.string.relight_title), onClose) { SheetBody {
        Explain(stringResource(R.string.lamp_about))
        Heading(stringResource(R.string.lamp_add))
        for (row in LampKind.entries.chunked(2)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (kind in row) DialogPill(stringResource(kind.label), Modifier.weight(1f).testTag("lamp-${kind.name}"), primary = false, editor = true, enabled = kit != null && work.busy < 0f) { kit?.let { if (state.addLamp(it.effects, kind) != null) onClose() } }
        }
        if (lamp != null && PlatformFeatures.ai) {
            Heading(stringResource(R.string.lamp_depth))
            Explain(stringResource(R.string.lamp_depth_about, lamp.label))
            if (missing > 0) Explain(stringResource(R.string.studio_download, formatBytes(missing)))
            WorkLine(work)
            DialogPill(stringResource(R.string.lamp_depth_go), Modifier.fillMaxWidth().testTag("lamp-depth"), enabled = work.busy < 0f) { work.run { if (state.readLampDepth(context, lamp.id) { work.busy = it }) onClose() } }
        }
    } }
}

private val MorphShapes = listOf("Circle", "Star", "Heart", "Triangle", "Rectangle", "Ring")

@Composable
private fun MorphSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val work = Work(rememberCoroutineScope()).let { remember { it } }
    val kit by produceState<AssistKit?>(null) { value = withContext(Dispatchers.Default) { AssistKit.of(context) } }
    val layers = state.scene.layers.filter { it.canMorph && !it.hidden }.asReversed()
    val chosen = remember { state.chosenForAssist.filter { id -> layers.any { it.id == id } } }
    var from by remember { mutableStateOf(chosen.firstOrNull() ?: layers.firstOrNull()?.id) }
    var to by remember { mutableStateOf(chosen.getOrNull(1) ?: layers.firstOrNull { it.id != from }?.id) }
    var shape by remember { mutableStateOf(if (to == null) MorphShapes[0] else null) }
    var seconds by remember { mutableFloatStateOf(1f) }
    MotionSheet(stringResource(R.string.morph_title), onClose) { SheetBody {
        Explain(stringResource(if (layers.isEmpty()) R.string.morph_need else R.string.morph_about))
        Heading(stringResource(R.string.morph_first))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (l in layers) Chip(l.label.take(24), from == l.id, Modifier.testTag("morph-from-${l.id}")) { from = l.id; if (to == l.id) to = null } }
        Heading(stringResource(R.string.morph_second))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (l in layers) if (l.id != from) Chip(l.label.take(24), to == l.id && shape == null, Modifier.testTag("morph-to-${l.id}")) { to = l.id; shape = null } }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (name in MorphShapes) Chip(name, shape == name, Modifier.testTag("morph-shape-$name")) { shape = name } }
        Heading(stringResource(R.string.morph_time))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (s in listOf(0.3f, 0.6f, 1f, 1.5f, 2.5f)) Chip("$s s", seconds == s) { seconds = s } }
        WorkLine(work)
        DialogPill(stringResource(R.string.morph_make), Modifier.fillMaxWidth().testTag("morph-make"), enabled = kit != null && from != null && (to != null || shape != null) && work.busy < 0f) {
            val first = from ?: return@DialogPill
            val ready = kit ?: return@DialogPill
            work.run {
                val drawn = shape?.let { name -> ready.hands.run(Scene(state.scene.node.copy(children = emptyList())), listOf(app.absentmotion.assist.AssistStep.of("do" to "shape", "shape" to name, "w" to 0.36f * minOf(1f, state.scene.height / state.scene.width.toFloat()), "color" to "#ffffff", "start" to 0))).scene.layers.firstOrNull()?.withId(-7) }
                val made = state.addMorph(context, ready.effects, first, if (shape == null) to else null, drawn, state.morphMoment(first), (seconds * 1000).toInt())
                if (made == null) error(AppText.get(R.string.morph_failed))
                onClose()
            }
        }
    } }
}

internal fun EditorState.morphMoment(id: Long): Int { val l = scene.layer(id) ?: return timeMs; return if (timeMs > l.startTime + 250 && timeMs < l.endTime - 250) timeMs else (l.startTime + l.endTime) / 2 }
