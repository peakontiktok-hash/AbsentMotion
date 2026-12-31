package app.absentmotion.ui.home

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addText
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.fonts.FontName
import app.absentmotion.media.PinItem
import app.absentmotion.media.PinPage
import app.absentmotion.media.SoundItem
import app.absentmotion.media.SoundPage
import app.absentmotion.media.downloadPin
import app.absentmotion.media.downloadSound
import app.absentmotion.media.searchPins
import app.absentmotion.media.searchSounds
import app.absentmotion.model.withContent
import app.absentmotion.model.withFont
import app.absentmotion.model.withoutStillFontAxes
import app.absentmotion.ui.editor.addToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TypingPause = 450L

private fun importFolder(context: Context, name: String) = File(context.cacheDir, "$name/${System.currentTimeMillis()}")

private suspend fun importToTimeline(context: Context, state: EditorState, name: String, failed: Int, download: suspend (File) -> File): String? {
    val folder = importFolder(context, name)
    return try {
        val file = download(folder)
        val before = state.selectedId
        state.addToolResult(context, Uri.fromFile(file))
        if (state.selectedId == before) context.getString(failed) else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        context.getString(failed)
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { folder.deleteRecursively() }
    }
}

suspend fun addSoundToTimeline(context: Context, state: EditorState, sound: SoundItem): String? =
    importToTimeline(context, state, "sound-library", R.string.sound_library_failed) { downloadSound(sound, it) }

suspend fun addPinToTimeline(context: Context, state: EditorState, pin: PinItem): String? =
    importToTimeline(context, state, "pin-import", R.string.pin_import_failed) { downloadPin(pin, it) }

private fun EditorState.leaveTools() {
    toolOpen = 0
    addOpen = false
}

class SoundSearch(private val state: EditorState, private val context: Context, private val scope: CoroutineScope, private val pages: suspend (String, Int) -> SoundPage = ::searchSounds,
                  private val add: suspend (SoundItem) -> String? = { addSoundToTimeline(context, state, it) }) {
    private var searching: Job? = null
    private var hearing: Job? = null
    private var page = 0
    private val heard = HashMap<String, File>()
    private val folder = importFolder(context, "sound-preview")
    var query by mutableStateOf("")
        private set
    var found by mutableStateOf(emptyList<SoundItem>())
        private set
    var more by mutableStateOf(false)
        private set
    var busy by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    var adding by mutableStateOf<String?>(null)
        private set
    var fetching by mutableStateOf<String?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    init { restart(0) }

    fun type(text: String) {
        if (text == query) return
        query = text
        restart(TypingPause)
    }

    private fun restart(wait: Long) {
        searching?.cancel()
        busy = true
        failed = false
        more = false
        found = emptyList()
        searching = scope.launch {
            delay(wait)
            load(1)
        }
    }

    fun loadMore() {
        if (!more || busy) return
        busy = true
        searching = scope.launch { load(page + 1) }
    }

    private suspend fun load(next: Int) {
        val result = try { pages(query, next) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (result != null) {
            found = if (next == 1) result.items else (found + result.items).distinctBy { it.url }
            page = next
        }
        more = result?.more == true
        failed = result == null
        busy = false
    }

    fun playing(sound: SoundItem): String? = heard[sound.url]?.let { Uri.fromFile(it).toString() }

    fun hear(sound: SoundItem, play: (File) -> Unit) {
        hearing?.cancel()
        heard[sound.url]?.let { return play(it) }
        fetching = sound.url
        hearing = scope.launch {
            val file = try { downloadSound(sound, File(folder, "${heard.size}")) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (fetching == sound.url) fetching = null
            if (file == null) problem = context.getString(R.string.sound_library_failed)
            else {
                heard[sound.url] = file
                play(file)
            }
        }
    }

    fun add(sound: SoundItem) {
        if (adding != null) return
        adding = sound.url
        problem = null
        scope.launch {
            try {
                problem = add.invoke(sound)
                if (problem == null) state.leaveTools()
            } finally { adding = null }
        }
    }

    fun close() { folder.deleteRecursively() }
}

class PinSearch(private val state: EditorState, private val context: Context, private val scope: CoroutineScope, private val pages: suspend (String, String?) -> PinPage = ::searchPins,
                private val add: suspend (PinItem) -> String? = { addPinToTimeline(context, state, it) }) {
    private var searching: Job? = null
    private var next: String? = null
    var query by mutableStateOf("")
        private set
    var found by mutableStateOf(emptyList<PinItem>())
        private set
    var pagesLoaded by mutableIntStateOf(0)
        private set
    var more by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var adding by mutableStateOf<String?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    fun type(text: String) {
        if (text == query) return
        query = text
        searching?.cancel()
        failed = false
        more = false
        next = null
        pagesLoaded = 0
        found = emptyList()
        busy = text.isNotBlank()
        if (busy) searching = scope.launch {
            delay(TypingPause)
            load()
        }
    }

    fun loadMore() {
        if (!more || busy) return
        busy = true
        searching = scope.launch { load() }
    }

    private suspend fun load() {
        val result = try { pages(query, next) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (result != null) {
            found = (found + result.items).distinctBy { it.id }
            next = result.next
            pagesLoaded++
        }
        more = result != null && result.next != null && result.items.isNotEmpty()
        failed = result == null
        busy = false
    }

    fun add(pin: PinItem) {
        if (adding != null) return
        adding = pin.id
        problem = null
        scope.launch {
            try {
                problem = add.invoke(pin)
                if (problem == null) state.leaveTools()
            } finally { adding = null }
        }
    }
}

fun useImportedFont(state: EditorState, library: FontLibrary, name: String) {
    library.remember(name)
    if (state.selected?.let { it.kind == "text" && !it.locked } != true) {
        state.addText()
        state.editSelected { it.withContent(FontName.parse(name).label) }
        state.panel = EditorPanel.Tools
    }
    state.editSelected { it.withFont(name).withoutStillFontAxes() }
    state.leaveTools()
}
