package app.absentmotion.ui.editor

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.assist.GEMINI_KEYS
import app.absentmotion.assist.HOME_SERVER
import app.absentmotion.assist.Look
import app.absentmotion.assist.LookMath
import app.absentmotion.assist.ReadyLook
import app.absentmotion.assist.readLook
import app.absentmotion.editor.AgentChat
import app.absentmotion.editor.AgentLine
import app.absentmotion.editor.AssistKit
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.assist
import app.absentmotion.editor.chosenForAssist
import app.absentmotion.i18n.AppText
import app.absentmotion.platform.ActivityResultContracts
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.ui.editor.effects.Thumbnail
import app.absentmotion.ui.editor.panels.PanelSwitch
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

internal enum class AssistTab(val label: Int) { Comp(R.string.assist_tab_comp), Shared(R.string.cc_tab), Look(R.string.assist_tab_look) }

private val LookNames = mapOf(
    "manga-gold" to R.string.look_manga_gold,
    "manga-duel" to R.string.look_manga_duel,
    "neon-panel" to R.string.look_neon_panel,
    "ink" to R.string.look_ink,
    "teal-orange" to R.string.look_teal_orange,
    "night-city" to R.string.look_night_city,
    "golden-hour" to R.string.look_golden_hour,
    "dream" to R.string.look_dream,
    "moody" to R.string.look_moody,
    "blood-moon" to R.string.look_blood_moon,
    "electric" to R.string.look_electric,
    "vhs-90s" to R.string.look_vhs_90s,
    "old-film" to R.string.look_old_film,
    "analog" to R.string.look_analog,
    "clean-pop" to R.string.look_clean_pop,
    "silver" to R.string.look_silver,
    "snowfall" to R.string.look_snowfall,
    "galaxy" to R.string.look_galaxy,
    "toxic" to R.string.look_toxic,
    "comic" to R.string.look_comic,
)
private val Ideas = listOf(R.string.assist_idea_1, R.string.assist_idea_2, R.string.assist_idea_3, R.string.assist_idea_4)

@Composable
internal fun LooksSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val kit by produceState<AssistKit?>(null) { value = withContext(Dispatchers.Default) { AssistKit.of(context) } }
    var tab by remember { mutableStateOf(state.assistTab) }
    MotionSheet(stringResource(R.string.assist_tab_comp), onClose) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            for (t in AssistTab.entries) Chip(stringResource(t.label), tab == t, Modifier.testTag("assist-tab-${t.name}")) { tab = t }
        }
        val ready = kit
        if (ready == null) Text(stringResource(R.string.ai_loading_model), Modifier.padding(vertical = 30.dp), color = Am.OnDarkDim, fontSize = 14.sp)
        else if (tab == AssistTab.Comp) ShelfPage(state, ready, onClose) else if (tab == AssistTab.Shared) GradePage(state, ready, onClose) else LookPage(state, ready, onClose)
    }
}

@Composable
private fun ShelfPage(state: EditorState, kit: AssistKit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scene = state.scene
    var strength by remember { mutableFloatStateOf(1f) }
    var overlays by remember { mutableStateOf(true) }
    var subject by remember { mutableStateOf(true) }
    val wanted = remember { state.lookWords.lowercase().split(' ').toSet() }
    val looks = remember { kit.looks.sortedByDescending { l -> l.words.count { it in wanted } } }
    val chosen = state.chosenForAssist.filter { id -> scene.layer(id)?.let { it.kind != "audio" && it.kind != "camera" && !it.locked } == true }.toSet()
    val pictures = remember { mutableStateMapOf<String, ImageBitmap>() }
    var stops by remember { mutableFloatStateOf(0f) }
    fun steps(look: ReadyLook, power: Float = strength) = look.steps(AppText.get(LookNames[look.id] ?: R.string.assist_tab_comp), power, 0f, (scene.totalTime / 1000f).coerceAtLeast(0.5f), chosen, overlays, subject, stops)
    LaunchedEffect(overlays, subject, strength) {
        kotlinx.coroutines.delay(if (pictures.isEmpty()) 0 else 300)
        if (scene.layers.isEmpty()) return@LaunchedEffect
        if (pictures.isEmpty()) app.absentmotion.editor.mine(context, state, null)?.let { stops = ReadyLook.stops(it) }
        for (look in looks) {
            val made = withContext(Dispatchers.Default) { kit.hands.run(scene, steps(look), chosen).scene }
            val file = File(context.cacheDir, "look-${look.id}.png")
            val scale = 300f / maxOf(made.width, made.height)
            if (state.engine.stillPng(made, state.timeMs, (made.width * scale).roundToInt().coerceAtLeast(2), (made.height * scale).roundToInt().coerceAtLeast(2), file)) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) }?.let { pictures[look.id] = it.asImageBitmap() }
        }
    }
    Text(stringResource(if (scene.layers.isEmpty()) R.string.looks_empty else R.string.looks_about), Modifier.padding(bottom = 8.dp), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
        for (s in listOf(0.4f, 0.7f, 1f)) Chip("${(s * 100).roundToInt()}%", strength == s, Modifier.testTag("looks-$s")) { strength = s }
        Chip(stringResource(R.string.overlay_title), overlays) { overlays = !overlays }
        Chip(stringResource(R.string.looks_subject), subject) { subject = !subject }
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
        for (row in looks.chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (look in row) Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(Am.Field).clickable(enabled = scene.layers.isNotEmpty(), role = Role.Button) { if (state.assist(kit, steps(look)) > 0) onClose() }.testTag("look-${look.id}")) {
                Box(Modifier.fillMaxWidth().height(112.dp), Alignment.Center) { pictures[look.id]?.let { Image(it, null, Modifier.fillMaxWidth().height(112.dp), contentScale = ContentScale.Crop) } ?: Text("…", color = Am.OnDarkDim, fontSize = 20.sp) }
                Text(stringResource(LookNames[look.id] ?: R.string.assist_tab_comp), Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = Am.OnDark, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun GradePage(state: EditorState, kit: AssistKit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scene = state.scene
    val shelf = remember { app.absentmotion.assist.GradeShelf(context, state.settings.cloudServer, kit.filter) }
    var sort by remember { mutableStateOf("starter") }
    var search by remember { mutableStateOf("") }
    val wanted = debounced(search)
    var page by remember(sort, wanted) { mutableStateOf(0) }
    val list = remember(sort, wanted) { androidx.compose.runtime.mutableStateListOf<app.absentmotion.assist.Grade>() }
    var more by remember(sort, wanted) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<Int?>(null) }
    var liked by remember { mutableStateOf(shelf.liked) }
    var sharing by remember { mutableStateOf(false) }
    val pictures = remember { mutableStateMapOf<String, ImageBitmap>() }
    val seconds = (scene.totalTime / 1000f).coerceAtLeast(0.5f)
    LaunchedEffect(sort, wanted, page) {
        note = null
        busy = true
        try {
            if (sort == "starter") { if (page == 0) { list.clear(); list += withContext(Dispatchers.Default) { shelf.starter() }.filter { g -> wanted.isBlank() || g.name.contains(wanted, true) || g.tags.any { it.contains(wanted, true) } } } }
            else { val (got, next) = shelf.page(if (sort == "mine") "new" else sort, wanted, page); list += got.filter { g -> list.none { it.id == g.id } && (sort != "mine" || g.id in shelf.mine) }; more = next }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { note = R.string.cc_offline } finally { busy = false }
    }
    LaunchedEffect(sort, wanted, page, list.size) {
        if (scene.layers.isEmpty()) return@LaunchedEffect
        for (grade in list.toList()) {
            if (grade.id in pictures) continue
            val made = withContext(Dispatchers.Default) { kit.hands.run(scene, grade.steps(seconds)).scene }
            val file = File(context.cacheDir, "grade.png")
            val scale = 300f / maxOf(made.width, made.height)
            if (state.engine.stillPng(made, state.timeMs, (made.width * scale).roundToInt().coerceAtLeast(2), (made.height * scale).roundToInt().coerceAtLeast(2), file)) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) }?.let { pictures[grade.id] = it.asImageBitmap() }
        }
    }
    val source = state.selected
    val own = remember(source?.node) { app.absentmotion.assist.GradeShelf.read(source, kit.effects) }
    Text(stringResource(if (scene.layers.isEmpty()) R.string.looks_empty else R.string.cc_about), Modifier.padding(bottom = 8.dp), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
        for ((id, name) in listOf("starter" to R.string.cc_starter, "hot" to R.string.cc_hot, "new" to R.string.cc_new, "top" to R.string.cc_top, "mine" to R.string.cc_mine)) Chip(stringResource(name), sort == id, Modifier.testTag("cc-$id")) { sort = id; sharing = false }
        Chip(stringResource(R.string.cc_share), sharing, Modifier.testTag("cc-share")) { sharing = !sharing; note = null }
    }
    if (sharing) {
        var name by remember { mutableStateOf("") }
        var author by remember { mutableStateOf(state.settings.roomName) }
        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
            if (own == null || source == null) Text(stringResource(R.string.cc_need), color = Am.OnDark, fontSize = 14.sp) else {
                Text(stringResource(R.string.cc_share_about, source.label.take(30)), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
                TypeField(name, { name = it.take(40) }, stringResource(R.string.cc_name), Modifier.fillMaxWidth().testTag("cc-name")) {}
                TypeField(author, { author = it.take(24) }, stringResource(R.string.cc_author), Modifier.fillMaxWidth()) {}
                DialogPill(stringResource(R.string.cc_send), Modifier.fillMaxWidth().testTag("cc-send"), enabled = name.trim().length > 1 && !busy) {
                    busy = true
                    scope.launch {
                        note = try { shelf.publish(name.trim(), author.trim(), own); sharing = false; sort = "new"; page = 0; R.string.cc_shared } catch (e: CancellationException) { throw e } catch (e: app.absentmotion.assist.GradeTrouble) { when (e.status) { 409 -> R.string.cc_same; 429 -> R.string.cc_slow; 400 -> R.string.cc_bad; else -> R.string.cc_offline } } catch (_: Exception) { R.string.cc_offline }
                        busy = false
                    }
                }
            }
        }
    } else SearchField(search, { search = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp).height(36.dp).testTag("cc-search"), hint = stringResource(R.string.cc_search))
    note?.let { Text(stringResource(it), Modifier.padding(bottom = 8.dp).testTag("cc-note"), color = Am.OnDark, fontSize = 14.sp, lineHeight = 19.sp) }
    Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
        if (list.isEmpty() && !busy && note == null) Text(stringResource(R.string.cc_empty), color = Am.OnDarkDim, fontSize = 14.sp)
        for (row in list.toList().chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (grade in row) Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(Am.Field).testTag("cc-${grade.id}")) {
                Box(Modifier.fillMaxWidth().height(112.dp).clickable(enabled = scene.layers.isNotEmpty(), role = Role.Button) { if (state.assist(kit, grade.steps(seconds)) > 0) { if (!grade.own) app.absentmotion.room.RoomHub.scope.launch { shelf.used(grade) }; onClose() } }, Alignment.Center) { pictures[grade.id]?.let { Image(it, null, Modifier.fillMaxWidth().height(112.dp), contentScale = ContentScale.Crop) } ?: Text("…", color = Am.OnDarkDim, fontSize = 20.sp) }
                Text(grade.name, Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp), color = Am.OnDark, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (grade.own) Box(Modifier.height(6.dp)) else Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.cc_by, grade.author), Modifier.weight(1f), color = Am.OnDarkDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("♥ ${grade.likes + (if (grade.id in liked) 1 else 0)}", Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { scope.launch { runCatching { shelf.like(grade) }; liked = shelf.liked } }.padding(5.dp).testTag("cc-like-${grade.id}"), color = if (grade.id in liked) Am.Accent else Am.OnDarkDim, fontSize = 12.sp)
                    val mine = grade.id in shelf.mine
                    Text(if (mine) "×" else "!", Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClickLabel = stringResource(if (mine) R.string.delete else R.string.cc_report)) { scope.launch { runCatching { if (mine) shelf.remove(grade) else shelf.report(grade) }; list.remove(grade); if (!mine) note = R.string.cc_reported } }.padding(5.dp), color = Am.OnDarkDim, fontSize = 12.sp)
                }
            }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
        if (more) DialogPill(stringResource(R.string.cc_more), Modifier.fillMaxWidth(), primary = false, editor = true, enabled = !busy) { page++ }
    }
}

@Composable
internal fun AgentPanel(state: EditorState, modifier: Modifier, wide: Float, tall: Float, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    LaunchedEffect(state) { if (state.agent == null) { val kit = withContext(Dispatchers.Default) { AssistKit.of(context) }; if (state.agent == null) state.agent = AgentChat(context.applicationContext, state, kit) } }
    val chat = state.agent
    val settings = state.settings
    var setup by remember { mutableStateOf(false) }
    val text = chat?.draft.orEmpty()
    val scroll = rememberScrollState()
    val lines = chat?.lines.orEmpty()
    LaunchedEffect(lines.size, chat?.doing) { kotlinx.coroutines.delay(60); scroll.animateScrollTo(Int.MAX_VALUE) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> uris.firstOrNull()?.let { uri -> scope.launch { chat?.attach(uri.toString()) } } }
    fun send(words: String) { val c = chat ?: return; if (c.ready && !c.busy && words.isNotBlank()) { c.draft = ""; c.say(scope, words) } }
    Box(modifier.testTag("agent-panel")) { Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        PanelTop(stringResource(R.string.assist_title), state.agentSpot, wide, tall, "agent", onClose) {
            if (lines.isNotEmpty()) Chip(stringResource(R.string.agent_new), false) { chat?.clear() }
            Box(Modifier.width(6.dp))
            Chip(stringResource(R.string.agent_setup), setup, Modifier.testTag("agent-setup")) { setup = !setup }
        }
        if (setup) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { AgentSetup(state) }
        else if (chat == null) Text(stringResource(R.string.ai_loading_model), Modifier.padding(vertical = 30.dp), color = Am.OnDarkDim, fontSize = 14.sp)
        else if (!chat.ready) Column(Modifier.padding(bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.agent_intro), color = Am.OnDark, fontSize = 14.sp, lineHeight = 20.sp)
            Text(stringResource(R.string.agent_privacy), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 17.sp)
            DialogPill(stringResource(R.string.start), Modifier.fillMaxWidth().testTag("agent-start")) { settings.assistCloud = true }
        } else {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 120.dp).verticalScroll(scroll), Arrangement.spacedBy(8.dp)) {
                if (lines.isEmpty()) {
                    Text(stringResource(R.string.assist_about), color = Am.OnDarkDim, fontSize = 14.sp, lineHeight = 19.sp)
                    for (idea in Ideas) { val words = stringResource(idea); Chip(words, false, Modifier.testTag("assist-idea")) { send(words) } }
                }
                for (line in lines) LineCard(state, chat, line)
                chat.doing?.let { now ->
                    val seconds by produceState(0L, chat.since) { while (true) { value = (System.currentTimeMillis() - chat.since) / 1000; kotlinx.coroutines.delay(1_000) } }
                    Text(if (seconds < 4) "$now…" else "$now… $seconds s", Modifier.testTag("agent-doing"), color = Am.Accent, fontSize = 13.sp)
                }
            }
            chat.share?.takeIf { it.pool > 0.75f && settings.geminiKey.isBlank() }?.let { Text(stringResource(R.string.agent_low, (it.pool * 100).roundToInt()), Modifier.padding(top = 6.dp), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 16.sp) }
            chat.picture?.let { shown ->
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Image(remember(shown) { shown.asImageBitmap() }, null, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    Chip(stringResource(R.string.delete), false) { chat.picture = null }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Chip("+", false, Modifier.testTag("agent-attach")) { picker.launch(arrayOf("image/*")) }
                TypeField(text, { chat.draft = it.take(4000) }, stringResource(R.string.assist_hint), Modifier.weight(1f).testTag("assist-field"), lines = 3) { send(text) }
                if (chat.busy) DialogPill(stringResource(R.string.agent_stop), Modifier.testTag("agent-stop"), primary = false, editor = true) { chat.stop() }
                else DialogPill(stringResource(R.string.assist_send), Modifier.testTag("assist-send"), enabled = text.isNotBlank()) { send(text) }
            }
        }
    }
    PanelCorner(state.agentSpot, wide, tall) }
}

@Composable
private fun AgentSetup(state: EditorState) {
    val settings = state.settings
    val links = LocalUriHandler.current
    var key by remember { mutableStateOf(settings.geminiKey) }
    val chat = state.agent
    LaunchedEffect(chat) { chat?.measure() }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
        chat?.share?.let { s ->
            Text(stringResource(R.string.agent_usage), color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(progress = { s.pool }, Modifier.fillMaxWidth().height(6.dp).testTag("agent-pool"), color = Am.Accent, trackColor = Am.Field)
            val clock = remember(s.resets) { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(s.resets)) }
            Text(stringResource(R.string.agent_usage_about, (s.pool * 100).roundToInt(), clock), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Text(stringResource(R.string.agent_privacy), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 17.sp)
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(settings.assistCloud, role = Role.Switch) { settings.assistCloud = it }, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.agent_builtin), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp)
            PanelSwitch(settings.assistCloud) { settings.assistCloud = it }
        }
        Text(stringResource(R.string.agent_gemini), color = Am.OnDark, fontSize = 14.sp)
        Text(stringResource(R.string.agent_gemini_about), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 17.sp)
        TypeField(key, { key = it.take(200); settings.geminiKey = key.trim() }, stringResource(R.string.agent_gemini_key), Modifier.fillMaxWidth().testTag("gemini-key"), secret = true) {}
        DialogPill(stringResource(R.string.agent_gemini_get), primary = false, editor = true) { runCatching { links.openUri(GEMINI_KEYS) } }
        CloudSetup(state)
    }
}

@Composable
internal fun CloudSetup(state: EditorState) {
    val settings = state.settings
    var open by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf(settings.cloudServer.takeIf { it != HOME_SERVER }.orEmpty()) }
    var code by remember { mutableStateOf(settings.cloudCode) }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.cloud_own), Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { open = !open }.padding(vertical = 8.dp), color = Am.Accent, fontSize = 13.sp)
        if (open) {
            TypeField(server, { server = it.take(140); settings.cloudServer = app.absentmotion.room.RoomCode.cleanServer(server) ?: HOME_SERVER }, stringResource(R.string.cloud_server), Modifier.fillMaxWidth().testTag("cloud-server")) {}
            TypeField(code, { code = it.take(80); settings.cloudCode = code.trim() }, stringResource(R.string.cloud_code), Modifier.fillMaxWidth()) {}
        }
    }
}

@Composable
private fun LineCard(state: EditorState, chat: AgentChat, line: AgentLine) {
    if (line.mine) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.End) {
            line.picture?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.size(120.dp, 90.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop) }
            Text(line.text, Modifier.clip(RoundedCornerShape(12.dp)).background(Am.Accent).padding(horizontal = 12.dp, vertical = 7.dp), color = Am.OnAccent, fontSize = 14.sp)
        }
        return
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Field).padding(12.dp).testTag("agent-line"), Arrangement.spacedBy(8.dp)) {
        Text(line.text, color = Am.OnDark, fontSize = 14.sp, lineHeight = 19.sp)
        if (line.before != null) DialogPill(stringResource(R.string.assist_undo), Modifier.testTag("agent-undo"), primary = false, editor = true) { chat.undo(line) }
        if (line.steps.isNotEmpty()) {
            for (step in line.steps.take(14)) Text("•  ${chat.kit.line(step)}", color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            DialogPill(stringResource(if (line.used) R.string.assist_undo else R.string.assist_do), Modifier.testTag("assist-do"), primary = !line.used, editor = true) {
                if (line.used) { state.undo(); line.used = false } else if (state.assist(chat.kit, line.steps) > 0) line.used = true else state.hint(R.string.assist_nothing_done)
            }
        }
        for (key in line.found) FoundRow(state, chat.kit, key) {}
    }
}

@Composable
private fun FoundRow(state: EditorState, kit: AssistKit, key: String, onClose: () -> Unit) {
    val name = remember(key) { kit.name(key) } ?: return
    val step = remember(key) { kit.step(key) }
    Row(Modifier.fillMaxWidth().testTag("assist-found"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (key.startsWith("effect:")) kit.effects.find(key.substringAfter(':'))?.let { Thumbnail(kit.effects, it.thumbnail, Modifier.size(46.dp, 34.dp).clip(RoundedCornerShape(5.dp)), ContentScale.Crop) }
        Column(Modifier.weight(1f)) {
            Text(name, color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(remember(key) { kit.place(key) }, color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (step != null) DialogPill(stringResource(R.string.assist_add), primary = false, editor = true) { if (state.assist(kit, listOf(step)) == 0) state.hint(R.string.assist_say_layer) else state.hint(R.string.assist_added) }
        else if (key.startsWith("tool:")) DialogPill(stringResource(R.string.assist_open), primary = false, editor = true) { onClose(); state.openTool(key.substringAfter(':'), null) }
    }
}

@Composable
private fun LookPage(state: EditorState, kit: AssistKit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var look by remember { mutableStateOf<Look?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var failed by remember { mutableStateOf(false) }
    var grade by remember { mutableStateOf(true) }
    var moves by remember { mutableStateOf(true) }
    var timing by remember { mutableStateOf(true) }
    var mine by remember { mutableStateOf<Look?>(null) }
    fun read(uri: String) {
        if (progress != null) return
        look = null
        failed = false
        progress = 0f
        scope.launch {
            try {
                look = readLook(context, uri) { progress = it }
                mine = state.selected?.mediaFill?.takeIf { it.video && it.uri != uri }?.let { runCatching { readLook(context, it.uri) }.getOrNull() }
                failed = look == null
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed = true } finally { progress = null }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> uris.firstOrNull()?.let { read(it.toString()) } }
    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.assist_look_about), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
        DialogPill(stringResource(R.string.assist_look_pick), Modifier.fillMaxWidth().testTag("look-pick"), enabled = progress == null) { picker.launch(arrayOf("video/*")) }
        progress?.let { Text(stringResource(R.string.assist_look_reading, (it * 100).roundToInt()), color = Am.OnDark, fontSize = 14.sp) }
        if (failed) Text(stringResource(R.string.assist_look_failed), color = Am.OnDark, fontSize = 14.sp)
        look?.let { l ->
            Text(stringResource(R.string.assist_look_found, l.cuts.size, l.flashes.size, l.punches.size), color = Am.OnDark, fontSize = 14.sp, lineHeight = 19.sp)
            Option(stringResource(R.string.assist_look_colors), grade) { grade = it }
            Option(stringResource(R.string.assist_look_moves), moves) { moves = it }
            Option(stringResource(R.string.assist_look_timing), timing) { timing = it }
            val steps = remember(l, mine, grade, moves, timing) { LookMath.steps(l, mine, (state.scene.totalTime / 1000f).coerceAtLeast(1f), timing, grade, moves) }
            DialogPill(stringResource(R.string.assist_look_apply), Modifier.fillMaxWidth().testTag("look-apply"), enabled = steps.isNotEmpty()) { if (state.assist(kit, steps) > 0) onClose() }
        }
    }
}

@Composable
private fun Option(name: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(on, role = Role.Switch, onValueChange = change), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp)
    PanelSwitch(on, onChange = change)
}

@Composable
internal fun TypeField(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, lines: Int = 1, enter: Boolean = true, secret: Boolean = false, onDone: () -> Unit) = BasicTextField(
    value, onValue, modifier.clip(RoundedCornerShape(10.dp)).background(Am.Field).padding(horizontal = 12.dp, vertical = 11.dp),
    textStyle = TextStyle(color = Am.OnDark, fontSize = 15.sp).withUiFont(), cursorBrush = SolidColor(Am.Accent), singleLine = lines == 1 || enter, maxLines = if (enter) 1 else lines, minLines = if (enter) 1 else 2,
    keyboardOptions = KeyboardOptions(imeAction = if (enter) ImeAction.Send else ImeAction.Default), keyboardActions = KeyboardActions(onSend = { onDone() }),
    visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    decorationBox = { field -> Box { if (value.isEmpty()) Text(hint, color = Am.OnDarkDim, fontSize = 15.sp, maxLines = lines, overflow = TextOverflow.Ellipsis); field() } },
)

@Composable
internal fun Chip(name: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Text(
    name, modifier.clip(RoundedCornerShape(14.dp)).background(if (on) Am.Accent else Am.Button).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
    color = if (on) Am.OnAccent else Am.OnDark, fontSize = 13.sp, maxLines = 2,
)
