package app.absentmotion.ui.home

import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.ios.screenScope
import app.absentmotion.media.CATALOG_SITE
import app.absentmotion.media.CatalogModel
import app.absentmotion.media.catalogPicture
import app.absentmotion.media.searchCatalog
import app.absentmotion.ui.editor.openTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun openProjectTool(state: EditorState, id: String) {
    val context = android.content.Desk.context
    if (!state.openTool(id, null)) Toast.makeText(context, context.getString(R.string.puppet_need_layer), Toast.LENGTH_LONG).show()
}

class ModelCatalogHost(private val state: EditorState) {
    private val scope = screenScope()
    private val pictures = HashMap<String, ImageBitmap>()
    private val loading = HashSet<String>()
    private var searching: Job? = null
    private var page = 0
    var query by mutableStateOf("")
        private set
    var found by mutableStateOf(emptyList<CatalogModel>())
        private set
    var more by mutableStateOf(false)
        private set
    var busy by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    var adding by mutableStateOf<String?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var pictureRevision by mutableIntStateOf(0)
        private set
    val site: String get() = CATALOG_SITE

    init { restart(0) }

    fun type(text: String) {
        if (text == query) return
        query = text
        restart(400)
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
        val result = try { searchCatalog(query, next) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (result != null) {
            found = if (next == 1) result.items else (found + result.items).distinctBy { it.id }
            page = next
        }
        more = result?.more == true
        failed = result == null
        busy = false
    }

    fun picture(model: CatalogModel): ImageBitmap? {
        val url = model.picture ?: return null
        pictureRevision
        pictures[url]?.let { return it }
        if (loading.add(url)) scope.launch {
            catalogPicture(url)?.let { bytes -> withContext(Dispatchers.Default) { decodeCommunityThumb(bytes) } }?.let {
                if (pictures.size > 128) pictures.clear()
                pictures[url] = it
                pictureRevision++
            }
            loading.remove(url)
        }
        return null
    }

    fun add(model: CatalogModel) {
        if (adding != null) return
        adding = model.id
        problem = null
        scope.launch {
            try {
                problem = addCatalogModel(android.content.Desk.context, state, model)
                if (problem == null) {
                    state.toolOpen = 0
                    state.addOpen = false
                }
            } finally { adding = null }
        }
    }

    fun stop() = scope.cancel()
}
