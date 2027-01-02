package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.CompAsk
import app.absentmotion.editor.CompPlan
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addSolid
import app.absentmotion.editor.changeComp
import app.absentmotion.editor.chosenForAssist
import app.absentmotion.editor.compositions
import app.absentmotion.editor.filmAttached
import app.absentmotion.editor.newComposition
import app.absentmotion.editor.placeComp
import app.absentmotion.editor.precompose
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am
import java.util.Locale

private val Sizes = listOf("9:16" to (1080 to 1920), "16:9" to (1920 to 1080), "1:1" to (1080 to 1080), "4:5" to (1080 to 1350), "21:9" to (2560 to 1080), "4K" to (3840 to 2160))
private val Rates = listOf(12, 24, 25, 30, 60)
internal val SolidColors = listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF808080.toInt(), 0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF00ACC1.toInt(), 0xFF1E88E5.toInt(), 0xFF5E35B1.toInt(), 0xFFD81B60.toInt())

@Composable
internal fun CompSheetHost(state: EditorState) {
    val ask = state.compSheet ?: return
    val close = { state.compSheet = null }
    when (ask) {
        CompAsk.List -> CompList(state, close)
        CompAsk.New -> CompForm(state, null, close)
        CompAsk.Precompose -> Precompose(state, close)
        CompAsk.Settings -> state.selectedId?.let { CompForm(state, it, close) }
    }
}

@Composable
private fun Body(content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(bottom = 14.dp), Arrangement.spacedBy(10.dp)) { content() }

@Composable
private fun Title(text: String) = Text(text, color = Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Note(text: String) = Text(text, color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun Swatches(chosen: Int?, none: Boolean, pick: (Int?) -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    if (none) Chip(stringResource(R.string.comp_clear), chosen == null) { pick(null) }
    for (c in SolidColors) Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Color(c)).border(if (c == chosen) 3.dp else 1.dp, if (c == chosen) Am.Accent else Am.OnDarkDim, RoundedCornerShape(8.dp)).clickable { pick(c) })
}

@Composable
private fun CompList(state: EditorState, close: () -> Unit) {
    val entries = remember(state.project.node) { state.project.compositions() }
    val chosen = state.chosenForAssist.isNotEmpty()
    MotionSheet(stringResource(R.string.comp_title), close) { Body {
        Note(stringResource(R.string.comp_about))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            DialogPill(stringResource(R.string.comp_new), Modifier.weight(1f).testTag("comp-new")) { state.compSheet = CompAsk.New }
            DialogPill(stringResource(R.string.comp_precompose), Modifier.weight(1f).testTag("comp-pre"), primary = false, editor = true, enabled = chosen) { state.compSheet = CompAsk.Precompose }
        }
        if (!chosen) Note(stringResource(R.string.comp_pick_layers))
        Title(stringResource(R.string.comp_solid))
        Swatches(null, false) { c -> c?.let { state.addSolid(it); close() } }
        Title(stringResource(R.string.comp_list))
        if (entries.isEmpty()) Note(stringResource(R.string.comp_none))
        for (e in entries) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Am.PanelInset).padding(10.dp), Arrangement.spacedBy(8.dp)) {
            Text(e.name, color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${e.scene.width}×${e.scene.height} · ${e.scene.fps} fps · ${String.format(Locale.getDefault(), "%.1f", e.scene.totalTime / 1000f)} s · ×${e.uses.size}", color = Am.OnDarkDim, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                e.uses.firstOrNull()?.let { id ->
                    Chip(stringResource(R.string.comp_open), true) { close(); state.leaveGroups(); state.enterGroup(id) }
                    Chip(stringResource(R.string.comp_settings), false) { state.leaveGroups(); state.selectedId = id; state.compSheet = CompAsk.Settings }
                }
                if (!state.inGroup) {
                    Chip(stringResource(R.string.comp_use_again), false) { state.placeComp(e, linked = true); close() }
                    Chip(stringResource(R.string.comp_copy), false) { state.placeComp(e, linked = false); close() }
                }
            }
        }
    } }
}

@Composable
private fun CompForm(state: EditorState, id: Long?, close: () -> Unit) {
    val layer = id?.let(state.scene::layer)
    val now = layer?.nested ?: state.scene
    val first = stringResource(R.string.comp_name_new)
    var name by remember { mutableStateOf(layer?.label ?: "$first ${state.project.compositions().size + 1}") }
    var width by remember { mutableStateOf("${now.width}") }
    var height by remember { mutableStateOf("${now.height}") }
    var fps by remember { mutableStateOf(now.fps) }
    var seconds by remember { mutableStateOf(String.format(Locale.ROOT, "%.1f", (if (layer != null) now.totalTime else maxOf(state.scene.totalTime, 5000)) / 1000f)) }
    var color by remember { mutableStateOf<Int?>(null) }
    val w = width.toIntOrNull()?.takeIf { it in 16..8192 }
    val h = height.toIntOrNull()?.takeIf { it in 16..8192 }
    val s = seconds.replace(',', '.').toFloatOrNull()?.takeIf { it in 0.1f..3600f }
    val good = w != null && h != null && s != null && name.isNotBlank()
    fun plan() = CompPlan(name.trim().take(80), w!! / 2 * 2, h!! / 2 * 2, fps, s!!, color)
    MotionSheet(stringResource(if (layer == null) R.string.comp_new else R.string.comp_settings), close) { Body {
        TypeField(name, { name = it.take(80) }, first, Modifier.fillMaxWidth()) {}
        Title(stringResource(R.string.comp_size))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            for ((label, size) in Sizes) Chip(label, w == size.first && h == size.second) { width = "${size.first}"; height = "${size.second}" }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            TypeField(width, { width = it.filter(Char::isDigit).take(4) }, "1920", Modifier.weight(1f)) {}
            Text("×", color = Am.OnDark, fontSize = 16.sp)
            TypeField(height, { height = it.filter(Char::isDigit).take(4) }, "1080", Modifier.weight(1f)) {}
        }
        Title(stringResource(R.string.comp_rate))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (r in (Rates + now.fps).distinct().sorted()) Chip("$r", r == fps) { fps = r } }
        Title(stringResource(R.string.comp_seconds))
        TypeField(seconds, { seconds = it.take(7) }, "5.0", Modifier.fillMaxWidth()) {}
        if (layer == null) {
            Title(stringResource(R.string.comp_background))
            Swatches(color, true) { color = it }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                DialogPill(stringResource(R.string.comp_create), Modifier.weight(1f).testTag("comp-create"), enabled = good) { close(); state.newComposition(plan(), false) }
                DialogPill(stringResource(R.string.comp_create_open), Modifier.weight(1f), primary = false, editor = true, enabled = good) { close(); state.newComposition(plan(), true) }
            }
        } else DialogPill(stringResource(R.string.done), Modifier.fillMaxWidth(), enabled = good) { close(); state.changeComp(id, plan()) }
    } }
}

@Composable
private fun Precompose(state: EditorState, close: () -> Unit) {
    val count = state.chosenForAssist.size
    val first = stringResource(R.string.comp_name_new)
    var name by remember { mutableStateOf("$first ${state.project.compositions().size + 1}") }
    var all by remember { mutableStateOf(true) }
    MotionSheet(stringResource(R.string.comp_precompose), close) { Body {
        TypeField(name, { name = it.take(80) }, first, Modifier.fillMaxWidth()) {}
        for (move in listOf(false, true)) {
            val can = move || count == 1
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (all == move) Am.FieldHi else Am.PanelInset).clickable(enabled = can) { all = move }.testTag("comp-move-$move").padding(12.dp)) {
                Text(stringResource(if (move) R.string.comp_move_all else R.string.comp_leave), color = if (!can) Am.OnDarkDim else if (all == move) Am.Accent else Am.OnDark, fontSize = 14.sp)
                Note(stringResource(if (move) R.string.comp_move_all_text else if (can) R.string.comp_leave_text else R.string.comp_leave_one))
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            DialogPill(stringResource(R.string.comp_precompose), Modifier.weight(1f).testTag("comp-pre-go"), enabled = name.isNotBlank() && count > 0) { close(); state.precompose(name.trim(), all, false) }
            DialogPill(stringResource(R.string.comp_create_open), Modifier.weight(1f), primary = false, editor = true, enabled = name.isNotBlank() && count > 0) { close(); state.precompose(name.trim(), all, true) }
        }
    } }
}

@Composable
internal fun CameraHoldNotice(state: EditorState) {
    val id = state.cameraHold ?: return
    app.absentmotion.ui.AppDialog(onDismissRequest = { state.cameraHold = null },
        title = { Text(stringResource(R.string.camera_hold_title), color = Am.OnDark) },
        text = { Text(stringResource(R.string.camera_hold_text), color = Am.OnDark, fontSize = 14.sp, lineHeight = 20.sp) },
        confirmButton = { DialogPill(stringResource(R.string.camera_hold_film), Modifier.testTag("camera-film")) { state.cameraHold = null; state.filmAttached(id) } },
        dismissButton = { DialogPill(stringResource(R.string.camera_hold_keep), primary = false, editor = true) { state.cameraHold = null } },
        containerColor = Am.Field)
}
