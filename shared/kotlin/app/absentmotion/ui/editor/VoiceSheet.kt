package app.absentmotion.ui.editor

import app.absentmotion.ui.editor.panels.textScale
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import app.absentmotion.ui.theme.scrimClose
import app.absentmotion.ui.theme.windowFade
import app.absentmotion.ui.adaptive.deskLayout
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.absentmotion.platform.sheetDialogProperties
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addAudio
import app.absentmotion.editor.keepCopy
import app.absentmotion.media.CloudVoice
import app.absentmotion.media.ELEVEN_KEYS
import app.absentmotion.media.ElevenVoice
import app.absentmotion.media.VoiceFailure
import app.absentmotion.media.VoiceStyle
import app.absentmotion.media.VoiceTrouble
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Speech
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.compose.ui.res.stringResource
import app.absentmotion.R

data class SpeechVoice(val id: String, val name: String, val language: String)

private var lastText = ""
private var lastVoice: String? = null
private var lastSpeed = 100
private var lastPitch = 100
private var lastCloud: Boolean? = null

@Composable
internal fun VoiceSheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speech = remember { Speech(context) }
    DisposableEffect(Unit) { onDispose { speech.close() } }
    val voices by produceState<List<SpeechVoice>?>(null) { value = runCatching { speech.voices() }.getOrDefault(emptyList()) }
    var text by remember { mutableStateOf(lastText) }
    DisposableEffect(Unit) { onDispose { lastText = text } }
    var voiceId by remember { mutableStateOf(lastVoice) }
    var speed by remember { mutableStateOf(lastSpeed) }
    var pitch by remember { mutableStateOf(lastPitch) }
    var menu by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }

    val settings = state.settings
    var cloud by remember { mutableStateOf(lastCloud ?: settings.elevenKey.isNotBlank()) }
    var key by remember { mutableStateOf(settings.elevenKey) }
    var typing by remember { mutableStateOf(settings.elevenKey.isBlank()) }
    var cloudVoices by remember { mutableStateOf<List<CloudVoice>?>(null) }
    var cloudVoice by remember { mutableStateOf<CloudVoice?>(null) }
    var style by remember { mutableStateOf(VoiceStyle.Expressive) }
    var steady by remember { mutableStateOf(50) }
    val sample = remember { SoundPreview(context) }
    DisposableEffect(Unit) { onDispose { sample.stop(); lastCloud = cloud } }
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    fun trouble(e: VoiceFailure) = context.getString(when (e.trouble) { VoiceTrouble.Key -> R.string.eleven_key_wrong; VoiceTrouble.Credits -> R.string.eleven_credits; VoiceTrouble.Plan -> R.string.eleven_plan; VoiceTrouble.Offline -> R.string.eleven_offline; VoiceTrouble.Busy -> R.string.eleven_busy })
    androidx.compose.runtime.LaunchedEffect(cloud, settings.elevenKey, typing) {
        if (!cloud || typing || settings.elevenKey.isBlank()) return@LaunchedEffect
        cloudVoices = null
        message = ""
        try { cloudVoices = ElevenVoice.voices(settings.elevenKey).also { list -> cloudVoice = list.firstOrNull { it.id == settings.elevenVoice } ?: list.firstOrNull() } }
        catch (e: VoiceFailure) { message = trouble(e); if (e.trouble == VoiceTrouble.Key) typing = true }
    }

    val all = voices.orEmpty()
    val languages = all.map { it.language }.distinct().sortedBy { if (it == Locale.getDefault().displayName) "" else it }
    val voice = all.firstOrNull { it.id == voiceId }
        ?: all.firstOrNull { it.language == Locale.getDefault().displayName } ?: all.firstOrNull()
    val inLanguage = all.filter { it.language == voice?.language }

    fun addCloud() {
        val chosen = cloudVoice ?: return
        if (text.isBlank()) { message = context.getString(R.string.voice_type_something); return }
        message = ""
        lastText = text
        sample.stop()
        job = scope.launch {
            try {
                val file = ElevenVoice.speak(settings.elevenKey, chosen, text.trim(), style, speed / 100f, steady / 100f, java.io.File(context.cacheDir, "voice"))
                val media = checkNotNull(audioDeclaration(context, android.net.Uri.fromFile(file))) { context.getString(R.string.voice_unreadable) }
                state.addAudio(state.keepCopy(context, MediaDeclaration(media.node.with("title", text.trim().take(40).trim())), always = true))
                onClose()
            }
            catch (e: VoiceFailure) { message = trouble(e) }
            catch (_: CancellationException) { message = context.getString(R.string.voice_cancelled) }
            catch (e: Exception) { message = app.absentmotion.i18n.failureText(context.getString(R.string.voice_unable), e) }
            finally { job = null }
        }
    }
    fun add() {
        val chosen = voice ?: return
        if (text.isBlank()) { message = context.getString(R.string.voice_type_something); return }
        message = ""
        lastText = text; lastVoice = chosen.id; lastSpeed = speed; lastPitch = pitch
        job = scope.launch {
            try {
                val uri = speech.toFile(text.trim(), chosen, speed / 100f, pitch / 100f)
                val media = checkNotNull(audioDeclaration(context, uri)) { context.getString(R.string.voice_unreadable) }
                state.addAudio(MediaDeclaration(media.node.with("title", text.trim().take(40).trim())))
                onClose()
            }
            catch (_: CancellationException) { message = context.getString(R.string.voice_cancelled) }
            catch (e: Exception) { message = app.absentmotion.i18n.failureText(context.getString(R.string.voice_unable), e) }
            finally { job = null }
        }
    }
    fun dismiss() { job?.cancel(); onClose() }

    val fade = app.absentmotion.ui.theme.rememberWindowFade(::dismiss)
    Dialog(fade::close, sheetDialogProperties()) {
        PhoneScreen(onDismiss = fade::close, sheet = true) {
            Box(Modifier.fillMaxSize().windowFade(fade).scrimClose(fade::close).systemBarsPadding().imePadding(), if (deskLayout) Alignment.Center else Alignment.BottomCenter) {
                Column(Modifier.fillMaxWidth().clip(SheetShape).background(Am.Panel).clickable(interactionSource = null, indication = null) {}.padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.text_to_speech), Modifier.weight(1f), color = Am.OnDark, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        BarButton(ChromeIcons.Close, stringResource(R.string.action_close), Modifier.size(40.dp), onClick = ::dismiss)
                    }
                    val wide = app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.wide == true
                    val input: @Composable () -> Unit = {
                    Box(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCorner).background(Am.Field).padding(10.dp)) {
                        BasicTextField(
                            text, { text = it.take(Speech.MAX_CHARS) }, Modifier.fillMaxSize(),
                            textStyle = TextStyle(color = Am.OnDark, fontSize = 15.sp, textDirection = androidx.compose.ui.text.style.TextDirection.Content).withUiFont(), cursorBrush = SolidColor(Am.Accent),
                        )
                        if (text.isEmpty()) Text(stringResource(R.string.type_what_the_voice_says), color = Am.OnDarkDim, fontSize = 15.sp)
                    }
                    }
                    val cloudControls: @Composable () -> Unit = {
                        if (typing) Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.eleven_about), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 17.sp)
                            TypeField(key, { key = it.trim().take(200) }, stringResource(R.string.eleven_key), Modifier.fillMaxWidth().testTag("eleven-key"), secret = true) {}
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Action(stringResource(R.string.agent_gemini_get), Modifier.weight(1f)) { runCatching { links.openUri(ELEVEN_KEYS) } }
                                Action(stringResource(R.string.done), Modifier.weight(1f), primary = true) { if (key.isNotBlank()) { settings.elevenKey = key; typing = false } }
                            }
                        } else {
                            Box {
                                Line(stringResource(R.string.voice_voice), Modifier.clickable(enabled = !cloudVoices.isNullOrEmpty()) { menu = "cloud" }) { Picked(cloudVoice?.name) }
                                Presence(menu == "cloud") { ChoiceList(cloudVoices.orEmpty().map { v -> if (v.about.isEmpty()) v.name else "${v.name} (${v.about})" }, { menu = null }) { i -> cloudVoice = cloudVoices.orEmpty()[i]; settings.elevenVoice = cloudVoices.orEmpty()[i].id } }
                            }
                            Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
                                Chip(stringResource(R.string.eleven_expressive), style == VoiceStyle.Expressive) { style = VoiceStyle.Expressive }
                                Chip(stringResource(R.string.eleven_steady), style == VoiceStyle.Steady) { style = VoiceStyle.Steady }
                                Chip(stringResource(R.string.eleven_key_change), false) { typing = true }
                            }
                            Line(stringResource(R.string.eleven_stability)) { Steps(steady, 0..100, if (style == VoiceStyle.Expressive) 50 else 10, "$steady%", "%") { steady = it } }
                            if (style == VoiceStyle.Steady) Line(stringResource(R.string.voice_speed)) { Steps(speed.coerceIn(70, 120), 70..120, 5, "${speed.coerceIn(70, 120)}%", "%") { speed = it } }
                        }
                    }
                    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
                        Chip("ElevenLabs", cloud, Modifier.testTag("voice-eleven")) { cloud = true; message = "" }
                        Chip(stringResource(R.string.eleven_device), !cloud, Modifier.testTag("voice-device")) { cloud = false; message = "" }
                    }
                    val controls: @Composable () -> Unit = {
                    Box {
                        Line(stringResource(R.string.voice_language), Modifier.clickable(enabled = languages.isNotEmpty()) { menu = "language" }) { Picked(voice?.language) }
                        Presence(menu == "language") {
                            ChoiceList(languages, { menu = null }) { i -> voiceId = all.first { it.language == languages[i] }.id }
                        }
                    }
                    Box {
                        Line(stringResource(R.string.voice_voice), Modifier.clickable(enabled = inLanguage.isNotEmpty()) { menu = "voice" }) { Picked(voice?.name) }
                        Presence(menu == "voice") { ChoiceList(inLanguage.map { it.name }, { menu = null }) { voiceId = inLanguage[it].id } }
                    }
                    Line(stringResource(R.string.voice_speed)) { Steps(speed, 50..200, 10, "$speed%", "%") { speed = it } }
                    Line(stringResource(R.string.voice_pitch)) { Steps(pitch, 50..200, 10, "$pitch%", "%") { pitch = it } }
                    }
                    if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1f)) { input() }
                        Column(Modifier.weight(1f)) { if (cloud) cloudControls() else controls() }
                    } else {
                        input()
                        if (cloud) cloudControls() else controls()
                    }
                    Column(Modifier.fillMaxWidth().heightIn(min = 100.dp * textScale).padding(vertical = 12.dp)) {
                        val note = when {
                            message.isNotEmpty() -> message
                            cloud && job != null -> stringResource(R.string.voice_making)
                            cloud && typing -> ""
                            cloud && cloudVoices == null -> stringResource(R.string.voice_loading)
                            cloud -> stringResource(R.string.eleven_cost, text.trim().length)
                            voices == null -> stringResource(R.string.voice_loading)
                            all.isEmpty() -> stringResource(speech.noVoices)
                            job != null -> stringResource(R.string.voice_making)
                            else -> ""
                        }
                        Text(note, Modifier.fillMaxWidth().heightIn(min = 36.dp * textScale), color = if (message.isNotEmpty()) Warning else Am.OnDarkDim, fontSize = 13.sp, lineHeight = 17.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Action(stringResource(R.string.voice_preview), Modifier.weight(1f)) { if (cloud) cloudVoice?.let { v -> scope.launch { ElevenVoice.sample(v, java.io.File(context.cacheDir, "voice"))?.let { sample.toggle(android.net.Uri.fromFile(it).toString()) } } } else voice?.let { if (text.isNotBlank()) speech.preview(text.trim(), it, speed / 100f, pitch / 100f) } }
                            Action(stringResource(if (job != null) R.string.cancel else R.string.voice_add), Modifier.weight(1f), primary = true) { job?.cancel() ?: if (cloud) addCloud() else add() }
                        }
                    }
                }
            }
        }
    }
}

private val RoundedCorner = androidx.compose.foundation.shape.RoundedCornerShape(6.dp)

@Composable
private fun Picked(label: String?) {
    Text(label ?: "—", Modifier.widthIn(max = 220.dp), color = Am.OnDark, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Icon(ChromeIcons.ChevronDown, null, Modifier.size(24.dp), tint = Am.OnDark)
}
