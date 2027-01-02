package app.absentmotion.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.assist.AgentCall
import app.absentmotion.assist.AgentFailure
import app.absentmotion.assist.AgentLink
import app.absentmotion.assist.AgentLinks
import app.absentmotion.assist.AgentTalk
import app.absentmotion.assist.AgentTrouble
import app.absentmotion.assist.AssistBrain
import app.absentmotion.assist.AssistStep
import app.absentmotion.i18n.AppText
import app.absentmotion.library.openableUri
import app.absentmotion.media.decodePicture
import app.absentmotion.model.Scene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AgentLine(val mine: Boolean, val text: String, val picture: Bitmap? = null, val found: List<String> = emptyList(), val steps: List<AssistStep> = emptyList()) {
    var before by mutableStateOf<Scene?>(null)
    var after: Scene? = null
    var changes by mutableStateOf(0)
    var used by mutableStateOf(false)
}

internal class AgentChat(private val context: Context, private val state: EditorState, val kit: AssistKit, private val made: ((AssistKit) -> AgentLink?)? = null) {
    val lines = mutableStateListOf<AgentLine>()
    var doing by mutableStateOf<String?>(null)
        private set
    var picture by mutableStateOf<Bitmap?>(null)
    var draft by mutableStateOf("")
    val hands = AgentHands(context, state, kit)
    var share by mutableStateOf<app.absentmotion.assist.AgentShare?>(null)
    var since by mutableStateOf(0L)
        private set
    private var session = java.util.UUID.randomUUID().toString()
    private var turn = 0
    private var job: Job? = null
    private var talk: AgentTalk? = null
    var busy by mutableStateOf(false)
        private set
    val ready: Boolean get() = made != null || state.settings.assistCloud || state.settings.geminiKey.isNotBlank()

    private fun link(): AgentLink {
        made?.invoke(kit)?.let { return it }
        val s = state.settings
        return AgentLinks.first(buildList {
            if (s.geminiKey.isNotBlank()) add(AgentLinks.gemini(context, s.geminiKey))
            if (s.assistCloud) add(AgentLinks.server(s.cloudServer, s.cloudCode, session) { share = it })
        })
    }

    fun stop() { turn++; val old = job; job = null; old?.cancel(); if (busy) lines += AgentLine(false, AppText.get(R.string.agent_stopped)); doing = null; busy = false }

    suspend fun measure() { app.absentmotion.assist.AgentLinks.share(state.settings.cloudServer)?.let { share = it } }

    fun clear() { stop(); lines.clear(); talk = null; session = java.util.UUID.randomUUID().toString(); picture = null; hands.reference = null }

    suspend fun attach(uri: String) {
        picture = withContext(Dispatchers.IO) { decodePicture(context.contentResolver, Uri.parse(openableUri(uri)), 640, keepOutOfMemory = true) }
    }

    fun say(scope: CoroutineScope, asked: String) {
        val wish = asked.trim().take(4000)
        if (wish.isEmpty() || busy || !ready) return
        val checked = kit.filter.check(wish, personal = true)
        val shown = picture
        picture = null
        lines += AgentLine(true, checked.text, shown)
        if (kit.filter.check(AssistBrain.unquoted(wish)).hits > 0) { lines += AgentLine(false, AppText.get(R.string.assist_filtered)); return }
        while (lines.size > 200) lines.removeAt(0)
        val speaker = talk ?: AgentTalk(AgentLink { link().reply(it) }, hands).also { talk = it }
        val start = state.scene
        val count = hands.changes
        busy = true
        since = System.currentTimeMillis()
        hands.used.clear()
        val mine = ++turn
        job = scope.launch {
            try {
                if (shown != null) hands.reference = shown
                val data = shown?.let { withContext(Dispatchers.Default) { hands.jpeg(it, free = false) } }
                speaker.ask(checked.text, data, { said -> if (mine == turn) lines += AgentLine(false, kit.filter.check(said).text) }) { call -> if (mine == turn) { doing = words(call); since = System.currentTimeMillis() } }
                if (lines.last().mine) lines += AgentLine(false, AppText.get(R.string.agent_done))
            } catch (e: CancellationException) {
                talk = null
                throw e
            } catch (e: AgentFailure) {
                val local = withContext(Dispatchers.Default) { kit.brain.answer(checked.text, state.scene, state.chosenForAssist) }
                val helps = e.trouble != AgentTrouble.Key && hands.changes == count
                if (mine == turn) lines += AgentLine(false, AppText.get(trouble(e.trouble)) + if (hands.changes > count) "\n" + AppText.get(R.string.agent_kept) else "", found = if (helps) local.found.take(4) else emptyList(), steps = if (helps) local.steps else emptyList())
            } finally {
                val changes = hands.changes - count
                if (changes > 0) lines.lastOrNull { !it.mine }?.let { it.after = state.scene; it.changes = changes; it.before = start }
                if (mine == turn) { doing = null; busy = false }
            }
        }
    }

    fun undo(line: AgentLine) {
        val old = line.before ?: return
        if (state.scene.node !== line.after?.node) { state.hint(R.string.agent_undo_changed); return }
        state.edit { old }
        line.before = null
    }

    private fun trouble(t: AgentTrouble): Int = when (t) {
        AgentTrouble.Offline -> R.string.assist_cloud_offline
        AgentTrouble.Key -> R.string.agent_key_wrong
        AgentTrouble.Slow -> R.string.assist_cloud_slow
        AgentTrouble.Used, AgentTrouble.Share -> if (state.settings.geminiKey.isBlank()) R.string.agent_used else R.string.agent_used_both
        AgentTrouble.Busy -> R.string.assist_cloud_busy
        AgentTrouble.Big -> R.string.agent_big
    }

    private fun words(call: AgentCall?): String = when (call?.name) {
        null -> AppText.get(R.string.assist_thinking)
        "look" -> AppText.get(R.string.agent_looking)
        "listen" -> AppText.get(R.string.agent_listening)
        "study" -> AppText.get(R.string.agent_studying)
        "find", "project", "layer" -> AppText.get(R.string.agent_finding)
        "search" -> AppText.get(R.string.agent_searching, kit.filter.check(call.args.optString("text").take(60)).text)
        "add" -> AppText.get(R.string.agent_adding)
        "undo" -> AppText.get(R.string.agent_undoing)
        else -> call.args.optString("why").take(80).let { if (it.isBlank()) AppText.get(R.string.agent_editing) else kit.filter.check(it).text }
    }
}
