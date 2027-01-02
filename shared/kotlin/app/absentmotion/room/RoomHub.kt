package app.absentmotion.room

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.assist.AssistFilter
import app.absentmotion.editor.EditorState
import app.absentmotion.library.AppSettings
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.URI

internal class RoomLive(private val context: Context, val host: Boolean, val code: RoomCode, val name: String, val projectId: String, private val settings: AppSettings, private val opened: (String) -> Unit) : RoomStage {
    val people = mutableStateListOf<RoomPerson>()
    val lines = mutableStateListOf<RoomLine>()
    val cursors = mutableStateMapOf<Int, RoomCursor>()
    val knocks = mutableStateListOf<RoomKnock>()
    var check by mutableStateOf<String?>(null)
    var ended by mutableStateOf<RoomEnd?>(null)
    var unread by mutableStateOf(0)
    var mediaDone by mutableLongStateOf(0L)
    var mediaTotal by mutableLongStateOf(0L)
    var reading = false
    var keep = false
        private set
    private val store = ProjectStore(context)
    private val access = MediaAccess.forApp(context)
    private val filter = AssistFilter(context.assets.open("assist/filter.dat").use { it.readBytes() })
    private val talk = RoomTalk(host, code, name, store.mediaDir(projectId), this, { filter.check(it, personal = true).text })
    private var state: EditorState? = null
    private var latest: Scene? = null
    private var loop: Job? = null
    private var tries = 0
    private val token = RoomCrypto.bytes(32).joinToString("") { "%02x".format(it) }

    suspend fun start(scene: Scene?, keepCopies: Boolean) {
        if (host) { talk.keep = keepCopies; talk.startHost(scene!!) }
        connect()
        loop = RoomHub.scope.launch {
            while (isActive && ended == null) {
                withContext(Dispatchers.IO) { talk.prepare() }
                talk.tick()
                val now = System.currentTimeMillis()
                cursors.entries.filter { now - it.value.at > 20_000 }.forEach { cursors.remove(it.key) }
                delay(60)
            }
        }
    }

    private suspend fun connect() {
        val socket = RoomSocket(
            { text -> RoomHub.scope.launch { talk.text(text) } }, { from, body -> RoomHub.scope.launch { talk.data(from, body) } }, { close -> RoomHub.scope.launch { dropped(close) } },
        )
        val headers = buildMap { if (host) put("x-absent-host", token); settings.cloudCode.takeIf { it.isNotEmpty() }?.let { put("x-absent-code", it) } }
        withContext(Dispatchers.IO) { socket.connect(code.server, code.room, headers) }
        talk.pipe = socket
        tries = 0
    }

    private suspend fun dropped(close: Int) {
        if (ended != null) return
        when (close) {
            4000 -> return talk.finish(RoomEnd.Ended)
            4002 -> return talk.finish(RoomEnd.Removed)
            4003, 4008 -> return talk.finish(RoomEnd.Lost)
        }
        if (!host) return talk.finish(RoomEnd.Lost)
        while (ended == null && tries < 8) {
            tries++
            delay(1_000L * tries)
            if (runCatching { connect() }.isSuccess) return
        }
        talk.finish(RoomEnd.Lost)
    }

    override fun start(scene: Scene, title: String, keep: Boolean) {
        this.keep = keep
        latest = scene
        if (!keep) RoomHub.remember(context, projectId)
        RoomHub.scope.launch {
            withContext(Dispatchers.IO) { store.save(projectId, scene) }
            check = null
            opened(projectId)
        }
    }

    fun attach(target: EditorState) {
        state = target
        latest?.let { scene -> target.mergeRemote { scene } }
        target.liveOut = { scene, _ -> latest = scene; talk.changed(scene) }
    }

    fun detach(target: EditorState) {
        if (state !== target) return
        target.liveOut = null
        state = null
        if (ended == null) leave()
        if (!host && !keep) RoomHub.forget(context, projectId)
    }

    override fun merge(change: (Scene) -> Scene) {
        val target = state
        if (target != null) { target.mergeRemote(change); latest = target.project } else latest = latest?.let(change)?.also { scene -> RoomHub.scope.launch(Dispatchers.IO) { if (state == null && ended == null) runCatching { store.save(projectId, scene) } } }
    }

    override fun openMedia(uri: String): InputStream? = runCatching {
        when {
            uri.startsWith("content:", ignoreCase = true) -> context.contentResolver.openInputStream(Uri.parse(uri))
            uri.startsWith("file:", ignoreCase = true) && access.allows(uri) -> File(URI(uri)).takeIf { it.isFile }?.inputStream()
            else -> null
        }
    }.getOrNull()

    override fun people(list: List<RoomPerson>) {
        people.clear()
        people.addAll(list)
        cursors.keys.filter { slot -> list.none { it.slot == slot } }.forEach(cursors::remove)
        knocks.removeAll { knock -> list.any { it.slot == knock.slot } }
    }

    override fun knock(knock: RoomKnock) { knocks.removeAll { it.slot == knock.slot }; knocks += knock }

    override fun waiting(check: String) { this.check = check }

    override fun cursor(cursor: RoomCursor) { cursors[cursor.slot] = cursor }

    override fun line(line: RoomLine) { lines += line; while (lines.size > 300) lines.removeAt(0); if (!reading && !line.mine) unread++ }

    override fun media(done: Long, total: Long) { mediaDone = done; mediaTotal = total }

    override fun verify(work: () -> Boolean, then: (Boolean) -> Unit) { RoomHub.scope.launch { then(withContext(Dispatchers.IO) { runCatching(work).getOrDefault(false) }) } }

    override fun ended(why: RoomEnd) {
        ended = why
        loop?.cancel()
        lines.clear()
        people.clear()
        cursors.clear()
        knocks.clear()
        unread = 0
        mediaTotal = 0
        latest = null
        state?.liveOut = null
    }

    fun answer(knock: RoomKnock, yes: Boolean) { knocks.remove(knock); talk.answer(knock.slot, yes) }
    fun remove(slot: Int) = talk.kick(slot)
    fun chat(text: String): Boolean = talk.chat(text)
    fun pointer(x: Float, y: Float, layer: Long?) = talk.cursor(x, y, layer ?: 0L)
    fun leave() = talk.end()
}

internal object RoomHub {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var live by mutableStateOf<RoomLive?>(null)
    var panel by mutableStateOf(false)

    suspend fun host(context: Context, settings: AppSettings, state: EditorState, name: String, keep: Boolean) {
        val code = RoomCode.make(settings.cloudServer) ?: throw RoomRefused(0)
        val made = RoomLive(context.applicationContext, true, code, name, state.projectId, settings) {}
        made.start(state.project, keep)
        live = made
        made.attach(state)
    }

    suspend fun join(context: Context, settings: AppSettings, code: RoomCode, name: String, opened: (String) -> Unit) {
        val made = RoomLive(context.applicationContext, false, code, name, ProjectStore(context).newId(), settings, opened)
        made.start(null, false)
        live = made
    }

    private fun marks(context: Context) = context.applicationContext.getSharedPreferences("rooms", Context.MODE_PRIVATE)

    fun remember(context: Context, id: String) { marks(context).edit().putStringSet("copies", marks(context).getStringSet("copies", emptySet())!! + id).apply() }

    fun forget(context: Context, id: String) { scope.launch { delay(2_500); withContext(Dispatchers.IO) { wipe(context, id) } } }

    fun wipe(context: Context, id: String) {
        val store = ProjectStore(context)
        runCatching { store.delete(id) }
        runCatching { store.mediaDir(id).deleteRecursively() }
        marks(context).edit().putStringSet("copies", marks(context).getStringSet("copies", emptySet())!! - id).apply()
    }

    fun clean(context: Context) { for (id in marks(context).getStringSet("copies", emptySet())!!.toList()) if (live?.projectId != id) wipe(context, id) }
}
