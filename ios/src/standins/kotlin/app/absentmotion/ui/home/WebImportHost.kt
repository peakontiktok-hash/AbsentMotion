package app.absentmotion.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.absentmotion.editor.EditorState
import app.absentmotion.ios.screenScope
import app.absentmotion.media.PIN_SITE
import app.absentmotion.media.PinItem
import app.absentmotion.media.SOUND_SITE
import app.absentmotion.media.SoundItem
import app.absentmotion.media.pinPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SoundLibraryHost(state: EditorState) {
    private val scope = screenScope()
    val search = SoundSearch(state, android.content.Desk.context, scope)
    val site: String get() = SOUND_SITE

    fun hear(sound: SoundItem, play: (String) -> Unit) = search.hear(sound) { play(it.absolutePath) }

    fun stop() {
        search.close()
        scope.cancel()
    }
}

class PinImportHost(state: EditorState) {
    private val scope = screenScope()
    private val pictures = HashMap<String, ImageBitmap>()
    private val loading = HashSet<String>()
    val search = PinSearch(state, android.content.Desk.context, scope)
    var pictureRevision by mutableIntStateOf(0)
        private set
    val site: String get() = PIN_SITE

    fun picture(pin: PinItem): ImageBitmap? {
        val url = pin.picture ?: return null
        pictureRevision
        pictures[url]?.let { return it }
        if (loading.add(url)) scope.launch {
            pinPicture(url)?.let { bytes -> withContext(Dispatchers.Default) { decodeCommunityThumb(bytes) } }?.let {
                if (pictures.size > 128) pictures.clear()
                pictures[url] = it
                pictureRevision++
            }
            loading.remove(url)
        }
        return null
    }

    fun stop() = scope.cancel()
}
