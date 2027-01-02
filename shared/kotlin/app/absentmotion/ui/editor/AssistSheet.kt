package app.absentmotion.ui.editor

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.layout.ContentScale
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
import app.absentmotion.assist.AssistCloud
import app.absentmotion.assist.AssistComposer
import app.absentmotion.assist.AssistSay
import app.absentmotion.assist.AssistStep
import app.absentmotion.assist.CloudFailure
import app.absentmotion.assist.CloudProblem
import app.absentmotion.assist.CompBrief
import app.absentmotion.assist.CompKind
import app.absentmotion.assist.Look
import app.absentmotion.assist.LookMath
import app.absentmotion.assist.readLook
import app.absentmotion.editor.AssistKit
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addComp
import app.absentmotion.editor.assist
import app.absentmotion.editor.chosenForAssist
import app.absentmotion.editor.compScene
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

internal enum class AssistTab(val label: Int) { Ask(R.string.assist_title), Comp(R.string.assist_tab_comp), Look(R.string.assist_tab_look) }

private class AssistLine(val mine: Boolean, val text: String, val found: List<String> = emptyList(), val steps: List<AssistStep> = emptyList()) { var used by mutableStateOf(false) }

private val CompLabels = mapOf(
    CompKind.Title to R.string.assist_kind_title, CompKind.Lyrics to R.string.assist_kind_lyrics, CompKind.Quote to R.string.assist_kind_quote, CompKind.Countdown to R.string.assist_kind_countdown,
    CompKind.Outro to R.string.assist_kind_outro, CompKind.Showcase to R.string.assist_kind_showcase, CompKind.List to R.string.assist_kind_list,
)
private val StyleLabels = mapOf(
    "neon" to R.string.assist_style_neon, "anime" to R.string.assist_style_anime, "cinematic" to R.string.assist_style_cinematic, "glitch" to R.string.assist_style_glitch, "clean" to R.string.assist_style_clean, "retro" to R.string.assist_style_retro,
    "dreamy" to R.string.assist_style_dreamy, "street" to R.string.assist_style_street, "luxury" to R.string.assist_style_luxury, "space" to R.string.assist_style_space, "party" to R.string.assist_style_party,
)
private val Ideas = listOf(R.string.assist_idea_1, R.string.assist_idea_2, R.string.assist_idea_3, R.string.assist_idea_4)

@Composable
internal fun AssistSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val kit by produceState<AssistKit?>(null) { value = withContext(Dispatchers.Default) { AssistKit.of(context) } }
    var tab by remember { mutableStateOf(state.assistTab) }
    var brief by remember { mutableStateOf<CompBrief?>(null) }
    val lines = remember { mutableStateListOf<AssistLine>() }
    MotionSheet(stringResource(R.string.assist_title), onClose) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            for (t in AssistTab.entries) Chip(stringResource(t.label), tab == t, Modifier.testTag("assist-tab-${t.name}")) { tab = t }
        }
        val ready = kit
        if (ready == null) Text(stringResource(R.string.ai_loading_model), Modifier.padding(vertical = 30.dp), color = Am.OnDarkDim, fontSize = 14.sp)
        else when (tab) {
            AssistTab.Ask -> AskPage(state, ready, lines, onClose, { brief = it; tab = AssistTab.Comp }) { tab = AssistTab.Look }
            AssistTab.Comp -> CompPage(state, ready, brief, onClose)
            AssistTab.Look -> LookPage(state, ready, onClose)
        }
    }
}

@Composable
private fun AskPage(state: EditorState, kit: AssistKit, lines: MutableList<AssistLine>, onClose: () -> Unit, onComp: (CompBrief) -> Unit, onLook: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val settings = state.settings
    LaunchedEffect(lines.size) { scroll.animateScrollTo(Int.MAX_VALUE) }
    fun say(asked: String) {
        val wish = asked.trim().take(1200)
        if (wish.isEmpty() || job?.isActive == true) return
        text = ""
        if (kit.filter.check(AssistBrainText.plain(wish)).hits > 0) { lines += AssistLine(true, kit.filter.check(wish).text); lines += AssistLine(false, AppText.get(R.string.assist_filtered)); return }
        lines += AssistLine(true, wish)
        while (lines.size > 60) lines.removeAt(0)
        job = scope.launch {
            val local = withContext(Dispatchers.Default) { kit.brain.answer(wish, state.scene, state.chosenForAssist) }
            if (settings.assistCloud && settings.cloudServer.isNotEmpty() && local.say != AssistSay.LookNeeded) {
                try {
                    val found = withContext(Dispatchers.Default) { kit.brain.similar(wish, 24) }
                    val answer = AssistCloud.ask(settings.cloudServer, settings.cloudCode, AssistCloud.request(wish, state.scene, state.chosenForAssist, found, kit.effects, kit.filter))
                    val words = kit.filter.check(answer.say).text
                    answer.compose?.let { c -> lines += AssistLine(false, words.ifEmpty { AppText.get(R.string.assist_say_comp) }); return@launch onComp(AssistCloud.brief(c, state.scene)) }
                    val works = answer.steps.filter { it.kind != "compose" }
                    if (words.isNotEmpty() || works.isNotEmpty()) { lines += AssistLine(false, words.ifEmpty { AppText.get(R.string.assist_say_plan) }, if (works.isEmpty()) local.found.take(4) else emptyList(), works); return@launch }
                } catch (e: CancellationException) { throw e } catch (e: CloudFailure) { lines += AssistLine(false, AppText.get(problemText(e.problem))) }
            }
            when (local.say) {
                AssistSay.Comp -> { lines += AssistLine(false, AppText.get(R.string.assist_say_comp)); onComp(local.brief!!) }
                AssistSay.LookNeeded -> { lines += AssistLine(false, AppText.get(R.string.assist_say_look), local.found); onLook() }
                AssistSay.NeedLayer -> lines += AssistLine(false, AppText.get(R.string.assist_say_layer), local.found)
                AssistSay.Plan -> lines += AssistLine(false, AppText.get(R.string.assist_say_plan), local.found.take(4), local.steps)
                AssistSay.Found -> lines += AssistLine(false, AppText.get(R.string.assist_say_found), local.found)
                else -> lines += AssistLine(false, AppText.get(R.string.assist_say_none))
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 380.dp).verticalScroll(scroll), Arrangement.spacedBy(8.dp)) {
            if (lines.isEmpty()) {
                Text(stringResource(R.string.assist_about), color = Am.OnDarkDim, fontSize = 14.sp, lineHeight = 19.sp)
                for (idea in Ideas) { val words = stringResource(idea); Chip(words, false, Modifier.testTag("assist-idea")) { say(words) } }
            }
            for (line in lines) LineCard(state, kit, line, onClose)
            if (job?.isActive == true) Text(stringResource(R.string.assist_thinking), color = Am.OnDarkDim, fontSize = 13.sp)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            TypeField(text, { text = it.take(1200) }, stringResource(R.string.assist_hint), Modifier.weight(1f).testTag("assist-field"), lines = 3) { say(text) }
            DialogPill(stringResource(R.string.assist_send), Modifier.testTag("assist-send"), enabled = text.isNotBlank()) { say(text) }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { setup = !setup }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.assist_cloud), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp)
            Text(stringResource(if (settings.assistCloud && settings.cloudServer.isNotEmpty()) R.string.assist_cloud_on else R.string.assist_cloud_off), color = Am.Accent, fontSize = 13.sp)
        }
        if (setup) CloudSetup(state)
    }
}

internal object AssistBrainText { fun plain(text: String) = app.absentmotion.assist.AssistBrain.unquoted(text) }

private fun problemText(problem: CloudProblem): Int = when (problem) {
    CloudProblem.Offline -> R.string.assist_cloud_offline
    CloudProblem.Code -> R.string.assist_cloud_code
    CloudProblem.Slow -> R.string.assist_cloud_slow
    CloudProblem.Used -> R.string.assist_cloud_used
    CloudProblem.Busy -> R.string.assist_cloud_busy
    CloudProblem.Address -> R.string.assist_cloud_address
}

@Composable
internal fun CloudSetup(state: EditorState, switch: Boolean = true) {
    val settings = state.settings
    var server by remember { mutableStateOf(settings.cloudServer) }
    var code by remember { mutableStateOf(settings.cloudCode) }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
        if (switch) {
            Text(stringResource(R.string.assist_cloud_about), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 17.sp)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(settings.assistCloud, role = Role.Switch) { settings.assistCloud = it }, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.assist_cloud_use), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp)
                PanelSwitch(settings.assistCloud) { settings.assistCloud = it }
            }
        }
        TypeField(server, { server = it.take(140); settings.cloudServer = app.absentmotion.room.RoomCode.cleanServer(server).orEmpty() }, stringResource(R.string.cloud_server), Modifier.fillMaxWidth().testTag("cloud-server")) {}
        TypeField(code, { code = it.take(80); settings.cloudCode = code.trim() }, stringResource(R.string.cloud_code), Modifier.fillMaxWidth()) {}
    }
}

@Composable
private fun LineCard(state: EditorState, kit: AssistKit, line: AssistLine, onClose: () -> Unit) {
    if (line.mine) {
        Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { Text(line.text, Modifier.clip(RoundedCornerShape(12.dp)).background(Am.Accent).padding(horizontal = 12.dp, vertical = 7.dp), color = Am.OnAccent, fontSize = 14.sp) }
        return
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Field).padding(12.dp), Arrangement.spacedBy(8.dp)) {
        Text(line.text, color = Am.OnDark, fontSize = 14.sp, lineHeight = 19.sp)
        if (line.steps.isNotEmpty()) {
            for (step in line.steps.take(14)) Text("•  ${kit.line(step)}", color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line.steps.size > 14) Text("+ ${line.steps.size - 14}", color = Am.OnDarkDim, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogPill(stringResource(if (line.used) R.string.assist_undo else R.string.assist_do), Modifier.testTag("assist-do"), primary = !line.used, editor = true) {
                    if (line.used) { state.undo(); line.used = false } else if (state.assist(kit, line.steps) > 0) line.used = true else state.hint(R.string.assist_nothing_done)
                }
            }
        }
        for (key in line.found) FoundRow(state, kit, key, onClose)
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
private fun CompPage(state: EditorState, kit: AssistKit, given: CompBrief?, onClose: () -> Unit) {
    val context = LocalContext.current
    var kind by remember(given) { mutableStateOf(given?.kind ?: CompKind.Title) }
    var style by remember(given) { mutableStateOf(given?.style ?: "neon") }
    var words by remember(given) { mutableStateOf(given?.lines?.joinToString("\n").orEmpty()) }
    var seconds by remember(given) { mutableFloatStateOf(given?.seconds ?: 5f) }
    var round by remember(given) { mutableIntStateOf(0) }
    val colors = given?.colors.orEmpty()
    val scene = state.scene
    val pictures = remember { mutableStateMapOf<Int, ImageBitmap>() }
    fun brief(): CompBrief {
        val clean = kit.filter.check(words).let { if (given?.lines?.joinToString("\n") == words) it.text else words }
        val lines = clean.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return CompBrief(kind, style, lines, colors, if (kind == CompKind.Lyrics) maxOf(seconds, lines.size * 0.9f) else seconds, scene.bookmarks.map { it / 1000f }.takeIf { it.size >= 3 && scene.layers.any { l -> l.kind == "audio" } }.orEmpty(),
            (scene.layers.filter { it.mediaFill != null && !it.locked }.let { all -> all.filter { it.id in state.chosenForAssist }.ifEmpty { all } }).map { it.id }.take(40), scene.width, scene.height, keepLength = false)
    }
    val key = listOf(kind, style, words, seconds, round)
    LaunchedEffect(key) {
        pictures.clear()
        kotlinx.coroutines.delay(350)
        val wish = brief()
        for (i in 0 until 4) {
            val made = withContext(Dispatchers.Default) { if (kind == CompKind.Showcase && wish.media.isNotEmpty()) kit.hands.run(scene, AssistComposer.compose(wish, round * 4 + i)).scene else compScene(kit, wish, round * 4 + i, scene.fps) }
            val file = File(context.cacheDir, "assist-comp-$i.png")
            val scale = 260f / maxOf(made.width, made.height)
            if (state.engine.stillPng(made, (made.totalTime * 0.55f).roundToInt(), (made.width * scale).roundToInt().coerceAtLeast(2), (made.height * scale).roundToInt().coerceAtLeast(2), file)) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) }?.let { pictures[i] = it.asImageBitmap() }
        }
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (k in CompKind.entries) Chip(stringResource(CompLabels.getValue(k)), kind == k, Modifier.testTag("comp-kind-${k.id}")) { kind = k } }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (s in AssistComposer.Styles) Chip(stringResource(StyleLabels.getValue(s.id)), style == s.id, Modifier.testTag("comp-style-${s.id}")) { style = s.id } }
        TypeField(words, { words = it.take(4000) }, stringResource(R.string.assist_comp_words), Modifier.fillMaxWidth().testTag("comp-words"), lines = 5, enter = false) {}
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (s in listOf(3f, 5f, 8f, 12f, 20f, 30f)) Chip("${s.roundToInt()} s", seconds == s) { seconds = s } }
        if (kind == CompKind.Showcase && scene.layers.none { it.mediaFill != null }) Text(stringResource(R.string.assist_comp_media), color = Am.OnDarkDim, fontSize = 13.sp)
        for (row in listOf(0, 2)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (i in row..row + 1) Box(Modifier.weight(1f).height(150.dp).clip(RoundedCornerShape(8.dp)).background(Am.Field).clickable(enabled = pictures[i] != null, role = Role.Button) { if (state.addComp(kit, brief(), round * 4 + i)) onClose() }.testTag("comp-$i"), Alignment.Center) {
                pictures[i]?.let { Image(it, null, Modifier.fillMaxWidth().height(150.dp), contentScale = ContentScale.Fit) } ?: Text("…", color = Am.OnDarkDim, fontSize = 20.sp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(stringResource(if (scene.layers.isEmpty() || kind == CompKind.Showcase) R.string.assist_comp_tap else R.string.assist_comp_group), Modifier.weight(1f), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 16.sp)
            DialogPill(stringResource(R.string.assist_comp_more), Modifier.testTag("comp-more"), primary = false, editor = true) { round++ }
        }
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
internal fun TypeField(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, lines: Int = 1, enter: Boolean = true, onDone: () -> Unit) = BasicTextField(
    value, onValue, modifier.clip(RoundedCornerShape(10.dp)).background(Am.Field).padding(horizontal = 12.dp, vertical = 11.dp),
    textStyle = TextStyle(color = Am.OnDark, fontSize = 15.sp).withUiFont(), cursorBrush = SolidColor(Am.Accent), singleLine = lines == 1 || enter, maxLines = if (enter) 1 else lines, minLines = if (enter) 1 else 2,
    keyboardOptions = KeyboardOptions(imeAction = if (enter) ImeAction.Send else ImeAction.Default), keyboardActions = KeyboardActions(onSend = { onDone() }),
    decorationBox = { field -> Box { if (value.isEmpty()) Text(hint, color = Am.OnDarkDim, fontSize = 15.sp, maxLines = lines, overflow = TextOverflow.Ellipsis); field() } },
)

@Composable
internal fun Chip(name: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Text(
    name, modifier.clip(RoundedCornerShape(14.dp)).background(if (on) Am.Accent else Am.Button).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
    color = if (on) Am.OnAccent else Am.OnDark, fontSize = 13.sp, maxLines = 2,
)
