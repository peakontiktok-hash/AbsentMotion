package app.absentmotion.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.library.AppSettings
import app.absentmotion.platform.LocalContext
import app.absentmotion.room.RoomCode
import app.absentmotion.room.RoomEnd
import app.absentmotion.room.RoomHub
import app.absentmotion.room.RoomKnock
import app.absentmotion.room.RoomLive
import app.absentmotion.room.RoomRefused
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.editor.panels.PanelSwitch
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val RoomColors = listOf(0xFFFF5C7A, 0xFF35C2FF, 0xFFFFC23C, 0xFF5CE08A, 0xFFB98CFF, 0xFFFF8F3C, 0xFF3CE6D2, 0xFFFF6FE0).map(::Color)
internal fun roomColor(slot: Int): Color = RoomColors[(slot - 1).mod(RoomColors.size)]

private fun refusal(e: Throwable): Int = when ((e as? RoomRefused)?.status) {
    0 -> R.string.room_need_server
    401 -> R.string.assist_cloud_code
    403 -> R.string.room_full
    404 -> R.string.room_none
    429 -> R.string.assist_cloud_slow
    null -> R.string.room_offline
    else -> R.string.room_failed
}

private fun endText(end: RoomEnd): Int = when (end) { RoomEnd.Removed -> R.string.room_removed; RoomEnd.Lost -> R.string.room_lost; RoomEnd.Busy -> R.string.room_space; else -> R.string.room_over }

@Composable
internal fun BoxScope.RoomEditorLink(state: EditorState) {
    val live = RoomHub.live
    DisposableEffect(state, live) {
        if (live != null && !live.host && live.projectId == state.projectId && live.ended == null) live.attach(state)
        onDispose { live?.takeIf { it.projectId == state.projectId }?.detach(state) }
    }
    val mine = live?.takeIf { it.projectId == state.projectId }
    if (mine != null && mine.ended == null) {
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 52.dp, end = 10.dp).clip(RoundedCornerShape(18.dp)).background(Am.TopBar).border(1.dp, Am.FieldHi, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button) { RoomHub.panel = true }.padding(horizontal = 8.dp, vertical = 5.dp).testTag("room-chip"), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            for (p in mine.people.take(8)) Face(p.slot, p.name)
            if (mine.unread > 0) Text("${mine.unread}", Modifier.clip(CircleShape).background(Am.Accent).padding(horizontal = 7.dp, vertical = 2.dp), color = Am.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            if (mine.mediaTotal > 0) Text("${(mine.mediaDone * 100 / mine.mediaTotal)}%", color = Am.OnDarkDim, fontSize = 12.sp)
        }
        mine.knocks.firstOrNull()?.let { KnockDialog(mine, it) }
    }
    mine?.ended?.takeIf { it != RoomEnd.Left }?.let { end ->
        AppDialog(onDismissRequest = { RoomHub.live = null }, title = { Text(stringResource(R.string.room_over_title), color = Am.OnDark) },
            text = { Text(stringResource(endText(end)) + if (!mine.host && !mine.keep) "\n\n" + stringResource(R.string.room_copy_goes) else "", color = Am.OnDark, fontSize = 14.sp, lineHeight = 20.sp) },
            confirmButton = { DialogPill(stringResource(R.string.ok)) { RoomHub.live = null } }, containerColor = Am.Field)
    }
    if (RoomHub.panel) RoomSheet(state, mine?.takeIf { it.ended == null }) { RoomHub.panel = false }
}

@Composable
private fun Face(slot: Int, name: String) = Box(Modifier.size(24.dp).clip(CircleShape).background(roomColor(slot)), Alignment.Center) { Text(name.take(1).uppercase(), color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold) }

@Composable
private fun KnockDialog(live: RoomLive, knock: RoomKnock) = AppDialog(
    onDismissRequest = {}, title = { Text(stringResource(R.string.room_knock, knock.name), color = Am.OnDark) },
    text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(stringResource(R.string.room_knock_about), color = Am.OnDark, fontSize = 14.sp, lineHeight = 20.sp); CheckNumber(knock.check) } },
    confirmButton = { DialogPill(stringResource(R.string.room_let_in), Modifier.testTag("room-yes")) { live.answer(knock, true) } },
    dismissButton = { DialogPill(stringResource(R.string.room_keep_out), primary = false, editor = true) { live.answer(knock, false) } }, containerColor = Am.Field,
)

@Composable
private fun CheckNumber(number: String) = Text(number, color = Am.Accent, fontSize = 26.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)

@Composable
private fun RoomSheet(state: EditorState, live: RoomLive?, onClose: () -> Unit) {
    MotionSheet(stringResource(R.string.room_title), onClose) {
        Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
            if (live == null) StartRoom(state) else OpenRoom(live, onClose)
        }
    }
}

@Composable
private fun StartRoom(state: EditorState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = state.settings
    var name by remember { mutableStateOf(settings.roomName) }
    var keep by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    Text(stringResource(R.string.room_about), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
    TypeField(name, { name = it.take(24); settings.roomName = name.trim() }, stringResource(R.string.room_name), Modifier.fillMaxWidth().testTag("room-name")) {}
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(keep, role = Role.Switch) { keep = it }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.room_keep), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp, lineHeight = 18.sp)
        PanelSwitch(keep) { keep = it }
    }
    CloudSetup(state, switch = false)
    problem?.let { Text(stringResource(it), color = Am.OnDark, fontSize = 14.sp) }
    val ready = !busy && settings.cloudServer.isNotEmpty() && state.liveOut == null
    if (settings.cloudServer.isEmpty()) Text(stringResource(R.string.room_need_server), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
    DialogPill(stringResource(R.string.room_start), Modifier.fillMaxWidth().testTag("room-start"), enabled = ready) {
        busy = true
        problem = null
        scope.launch { try { RoomHub.host(context, settings, state, name.trim().ifEmpty { "Host" }, keep) } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = refusal(e) } finally { busy = false } }
    }
}

@Composable
private fun OpenRoom(live: RoomLive, onClose: () -> Unit) {
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf("") }
    DisposableEffect(live) { live.reading = true; live.unread = 0; onDispose { live.reading = false } }
    if (live.host) {
        Text(stringResource(R.string.room_share), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
        Text(live.code.text, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Am.Field).padding(12.dp).testTag("room-code"), color = Am.OnDark, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
        DialogPill(stringResource(R.string.room_copy), primary = false, editor = true) { clipboard.setText(AnnotatedString(live.code.text)) }
    }
    for (p in live.people) Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Face(p.slot, p.name)
        Text(if (p.me) stringResource(R.string.room_you, p.name) else p.name, Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (live.host && !p.me) DialogPill(stringResource(R.string.room_remove), primary = false, editor = true) { live.remove(p.slot) }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(live.lines.size) { scroll.animateScrollTo(Int.MAX_VALUE) }
    Column(Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 240.dp).clip(RoundedCornerShape(10.dp)).background(Am.Field).verticalScroll(scroll).padding(10.dp).testTag("room-chat"), Arrangement.spacedBy(6.dp)) {
        if (live.lines.isEmpty()) Text(stringResource(R.string.room_chat_about), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
        for (line in live.lines) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(line.name, color = roomColor(line.slot), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(line.text, color = Am.OnDark, fontSize = 14.sp, lineHeight = 18.sp)
        }
    }
    fun send() { if (live.chat(text)) text = "" }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        TypeField(text, { text = it.take(500) }, stringResource(R.string.room_write), Modifier.weight(1f).testTag("room-field"), lines = 2) { send() }
        DialogPill(stringResource(R.string.assist_send), enabled = text.isNotBlank()) { send() }
    }
    DialogPill(stringResource(if (live.host) R.string.room_end else R.string.room_leave), Modifier.fillMaxWidth().testTag("room-end"), primary = false, editor = true) { live.leave(); onClose(); if (live.host || live.keep) RoomHub.live = null }
}

@Composable
internal fun RoomJoinSheet(settings: AppSettings, onOpen: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(settings.roomName) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val live = RoomHub.live?.takeIf { !it.host }
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RoomHub.clean(context) } }
    LaunchedEffect(live?.ended) { live?.ended?.let { problem = if (it == RoomEnd.Removed) R.string.room_said_no else endText(it); busy = false; RoomHub.live = null } }
    fun leave() { live?.leave(); RoomHub.live = null; onClose() }
    MotionSheet(stringResource(R.string.room_join_title), ::leave) {
        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
            if (live != null && problem == null) {
                Text(stringResource(R.string.room_waiting), color = Am.OnDark, fontSize = 15.sp, lineHeight = 21.sp)
                live.check?.let { CheckNumber(it) }
            } else {
                Text(stringResource(R.string.room_join_about), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
                TypeField(code, { code = it.take(200) }, stringResource(R.string.room_code), Modifier.fillMaxWidth().testTag("room-join-code")) {}
                TypeField(name, { name = it.take(24); settings.roomName = name.trim() }, stringResource(R.string.room_name), Modifier.fillMaxWidth()) {}
                problem?.let { Text(stringResource(it), color = Am.OnDark, fontSize = 14.sp) }
                val read = RoomCode.read(code)
                DialogPill(stringResource(R.string.room_join), Modifier.fillMaxWidth().testTag("room-join"), enabled = read != null && !busy) {
                    busy = true
                    problem = null
                    scope.launch { try { RoomHub.join(context, settings, read!!, name.trim().ifEmpty { "Guest" }) { id -> onClose(); onOpen(id) } } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = refusal(e); busy = false } }
                }
            }
        }
    }
}

@Composable
internal fun roomPointer(state: EditorState, scale: Float, offset: Offset): Modifier {
    val live = RoomHub.live?.takeIf { it.projectId == state.projectId && it.ended == null } ?: return Modifier
    val shownScale by rememberUpdatedState(scale)
    val shownOffset by rememberUpdatedState(offset)
    return Modifier.pointerInput(live) {
        awaitPointerEventScope {
            while (true) {
                val at = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull()?.position ?: continue
                val scene = state.scene
                if (shownScale > 0f) live.pointer((at.x - shownOffset.x) / shownScale / scene.width, (at.y - shownOffset.y) / shownScale / scene.height, state.selectedId)
            }
        }
    }
}

@Composable
internal fun RoomCursors(state: EditorState, scale: Float, offset: Offset) {
    val live = RoomHub.live?.takeIf { it.projectId == state.projectId && it.ended == null } ?: return
    val scene = state.scene
    Box(Modifier.fillMaxSize().clipToBounds()) {
        for ((slot, c) in live.cursors) {
            val name = live.people.firstOrNull { it.slot == slot }?.name ?: continue
            val at = Offset(c.x * scene.width * scale, c.y * scene.height * scale) + offset
            val color = roomColor(slot)
            Canvas(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(18.dp)) {
                val s = size.width
                val path = Path().apply { moveTo(0f, 0f); lineTo(s * 0.28f, s * 0.95f); lineTo(s * 0.45f, s * 0.55f); lineTo(s * 0.9f, s * 0.42f); close() }
                drawPath(path, color)
                drawPath(path, Color.White, style = Stroke(1.5.dp.toPx()))
            }
            val layer = scene.layer(c.layer)?.label.orEmpty()
            Text(if (layer.isEmpty()) name else "$name · ${layer.take(18)}", Modifier.offset { IntOffset(at.x.roundToInt() + 14.dp.roundToPx(), at.y.roundToInt() + 16.dp.roundToPx()) }.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 6.dp, vertical = 2.dp), color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
