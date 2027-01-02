package app.absentmotion.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.media.PIN_SITE
import app.absentmotion.media.PinItem
import app.absentmotion.media.SOUND_SITE
import app.absentmotion.media.SoundItem
import app.absentmotion.media.pinPicture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import app.absentmotion.platform.LocalContext
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.FontBrowser
import app.absentmotion.ui.editor.SoundPreview
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun ImportSearch(icon: ImageVector, query: String, prompt: String, busy: Boolean, type: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp).clip(RoundedCornerShape(14.dp)).background(Am.Card).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = Am.HomeMid)
        BasicTextField(query, type, Modifier.weight(1f).padding(horizontal = 10.dp), textStyle = TextStyle(color = Am.Navy, fontSize = 16.sp).withUiFont(), singleLine = true, cursorBrush = SolidColor(Am.Accent),
            decorationBox = { inner -> if (query.isEmpty()) Text(prompt, color = Am.HomeDim, fontSize = 16.sp, maxLines = 1); inner() })
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Am.Accent, strokeWidth = 2.dp)
    }
}

@Composable
private fun ImportNote(problem: String?, hint: String, site: String, address: String) {
    val links = LocalUriHandler.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(problem ?: hint, Modifier.weight(1f), color = if (problem != null) Am.Accent else Am.HomeDim, fontSize = 12.sp, lineHeight = 16.sp)
        Text(site, Modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { links.openUri(address) } }.padding(8.dp), color = Am.Navy, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun AddPill(busy: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onAdd: () -> Unit) {
    Box(modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(Am.Accent).alpha(if (enabled || busy) 1f else 0.6f).clickable(enabled = enabled, onClick = onAdd), Alignment.Center) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Am.OnAccent, strokeWidth = 2.dp)
        else Text(stringResource(R.string.dafont_add), color = Am.OnAccent, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun NothingFound(text: String) = Text(text, Modifier.fillMaxWidth().padding(24.dp), color = Am.HomeDim, fontSize = 15.sp, textAlign = TextAlign.Center)

@Composable
private fun NextPage(load: () -> Unit) {
    LaunchedEffect(Unit) { load() }
    Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = Am.Accent, strokeWidth = 2.dp) }
}

@Composable
internal fun SoundLibraryScreen(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val search = remember { SoundSearch(state, context, scope) }
    DisposableEffect(search) { onDispose { search.close() } }
    SoundLibraryView(search, onClose)
}

@Composable
internal fun SoundLibraryView(search: SoundSearch, onClose: () -> Unit) {
    val context = LocalContext.current
    val preview = remember { SoundPreview(context) }
    DisposableEffect(preview) { onDispose { preview.stop() } }
    ToolSheet(stringResource(R.string.sound_library), onClose, scrollable = false) {
        ImportSearch(ChromeIcons.AudioTab, search.query, stringResource(R.string.sound_library_search), search.busy, search::type)
        ImportNote(search.problem, stringResource(R.string.sound_library_hint), "myinstants.com", SOUND_SITE)
        LazyVerticalGrid(GridCells.Adaptive(280.dp), Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(search.found, key = { it.url }) { sound ->
                val at = preview.uri?.let { it == search.playing(sound) } == true
                SoundCard(sound, at, search.fetching == sound.url, search.adding == sound.url, search.adding == null, { search.hear(sound) { preview.toggle(android.net.Uri.fromFile(it).toString()) } }) {
                    preview.stop()
                    search.add(sound)
                }
            }
            if (search.more) item(key = "more-${search.found.size}", span = { GridItemSpan(maxLineSpan) }) { NextPage(search::loadMore) }
            if (!search.busy && !search.more && search.found.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                NothingFound(stringResource(if (search.failed) R.string.sound_library_failed else R.string.sound_library_empty))
            }
        }
    }
}

@Composable
private fun SoundCard(sound: SoundItem, playing: Boolean, fetching: Boolean, busy: Boolean, enabled: Boolean, onPlay: () -> Unit, onAdd: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(14.dp)).background(Am.Card).clickable(onClick = onPlay).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(if (playing) Am.Accent else Am.HomeLine), Alignment.Center) {
            if (fetching) CircularProgressIndicator(Modifier.size(18.dp), color = Am.Accent, strokeWidth = 2.dp)
            else Icon(if (playing) ChromeIcons.Pause else ChromeIcons.Play, stringResource(if (playing) R.string.play_pause else R.string.play_play), Modifier.size(18.dp), tint = if (playing) Am.OnAccent else Am.Navy)
        }
        Text(sound.name, Modifier.weight(1f).padding(horizontal = 12.dp), color = Am.Navy, fontSize = 14.sp, maxLines = 2, lineHeight = 17.sp, overflow = TextOverflow.Ellipsis)
        AddPill(busy, enabled, Modifier.width(76.dp).testTag("sound-add"), onAdd)
    }
}

@Composable
internal fun PinImportScreen(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val search = remember { PinSearch(state, context, scope) }
    PinImportView(search, { url -> pinPicture(url)?.let { withContext(Dispatchers.Default) { decodeCommunityThumb(it) } } }, onClose)
}

@Composable
internal fun PinImportView(search: PinSearch, picture: suspend (String) -> ImageBitmap?, onClose: () -> Unit) {
    val pictures = remember {
        object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > 128
        }
    }
    ToolSheet(stringResource(R.string.pin_import), onClose, scrollable = false) {
        ImportSearch(HomeIcons.Pin, search.query, stringResource(R.string.pin_import_search), search.busy, search::type)
        ImportNote(search.problem, stringResource(R.string.pin_import_hint), "pinterest.com", PIN_SITE)
        LaunchedEffect(search) { search.feed() }
        if (search.query.isBlank()) TopicRow(PinTopics.map { it to it.replaceFirstChar(Char::uppercase) }, search.topic) { search.feed(it) }
        LazyVerticalGrid(GridCells.Adaptive(148.dp), Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(search.found, key = { it.id }) { pin ->
                val shown by produceState(pin.picture?.let(pictures::get), pin.picture) {
                    val url = pin.picture
                    if (value == null && url != null) value = picture(url)?.also { pictures[url] = it }
                }
                PinCard(pin, shown, search.adding == pin.id, search.adding == null) { search.add(pin) }
            }
            if (search.more) item(key = "more-${search.pagesLoaded}", span = { GridItemSpan(maxLineSpan) }) { NextPage(search::loadMore) }
            if (!search.busy && !search.more && search.found.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                NothingFound(stringResource(if (search.query.isBlank()) R.string.pin_import_about else if (search.failed) R.string.pin_import_failed else R.string.pin_import_empty))
            }
        }
    }
}

@Composable
private fun TopicPill(name: String, on: Boolean, pick: () -> Unit) = Text(name, Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Am.Accent else Am.Card).clickable(onClick = pick).padding(horizontal = 14.dp, vertical = 8.dp), color = if (on) Am.OnAccent else Am.Navy, fontSize = 13.sp, maxLines = 1)

@Composable
private fun TopicRow(topics: List<Pair<String, String>>, chosen: String?, pick: (String) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
        for ((id, name) in topics) TopicPill(name, id == chosen) { pick(id) }
    }

@Composable
internal fun OverlayImportScreen(state: EditorState, onBuiltIn: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = app.absentmotion.platform.LocalAppSettings.current
    val search = remember { OverlaySearch(context, scope, { text, page -> app.absentmotion.media.searchOverlays(text, page, settings.pexelsKey) }) { addOverlayToTimeline(context, state, it) } }
    OverlayImportView(search, settings.pexelsKey, { settings.pexelsKey = it; search.refresh() }, { url -> app.absentmotion.media.overlayPicture(url)?.let { withContext(Dispatchers.Default) { decodeCommunityThumb(it) } } }, onBuiltIn) { state.addOpen = false; onClose() }
}

@Composable
internal fun OverlayImportView(search: OverlaySearch, key: String, onKey: (String) -> Unit, picture: suspend (String) -> ImageBitmap?, onBuiltIn: () -> Unit, onClose: () -> Unit) {
    val pictures = remember { HashMap<String, ImageBitmap>() }
    ToolSheet(stringResource(R.string.overlay_title), onClose, scrollable = false) {
        ImportSearch(app.absentmotion.ui.editor.PanelIcons.Effects, search.query, stringResource(R.string.overlay_search), search.busy, search::type)
        val links = LocalUriHandler.current
        val pexels = key.isNotBlank()
        ImportNote(search.problem, stringResource(if (pexels) R.string.overlay_hint_pexels else R.string.overlay_hint), if (pexels) "pexels.com" else "archive.org", if (pexels) app.absentmotion.media.PEXELS_SITE else app.absentmotion.media.ARCHIVE_SITE)
        var typing by remember { mutableStateOf(false) }
        var typed by remember { mutableStateOf(key) }
        if (!typing) Text(stringResource(if (pexels) R.string.overlay_key_change else R.string.overlay_key_add), Modifier.padding(bottom = 8.dp).clip(RoundedCornerShape(8.dp)).clickable { typing = true }.padding(vertical = 4.dp).testTag("overlay-key"), color = Am.Accent, fontSize = 13.sp)
        else Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.overlay_key_text), color = Am.HomeDim, fontSize = 12.sp, lineHeight = 16.sp)
            BasicTextField(typed, { typed = it.trim().take(120) }, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(12.dp), textStyle = TextStyle(color = Am.Navy, fontSize = 15.sp).withUiFont(), singleLine = true, cursorBrush = SolidColor(Am.Accent))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TopicPill(stringResource(R.string.overlay_key_get), false) { runCatching { links.openUri(app.absentmotion.media.PEXELS_KEYS) } }
                TopicPill(stringResource(R.string.done), true) { typing = false; onKey(typed) }
            }
        }
        TopicRow(listOf("" to stringResource(R.string.overlay_built_in)) + app.absentmotion.media.OverlayTopics.map { it.second to stringResource(it.first) }, search.topic.takeIf { search.query.isBlank() }) { if (it.isEmpty()) onBuiltIn() else search.pick(it) }
        LazyVerticalGrid(GridCells.Adaptive(190.dp), Modifier.weight(1f).testTag("overlay-web"), contentPadding = PaddingValues(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(search.found, key = { it.id }) { item ->
                val shown by produceState(item.picture?.let(pictures::get), item.picture) { val url = item.picture; if (value == null && url != null) value = picture(url)?.also { pictures[url] = it } }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Am.Card).clickable(enabled = search.adding == null) { search.add(item, onClose) }.testTag("overlay-item")) {
                    Box(Modifier.fillMaxWidth().height(110.dp).background(Color.Black), Alignment.Center) { shown?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
                    Column(Modifier.padding(10.dp)) {
                        Text(item.title, color = Am.Navy, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.credit, Modifier.clickable { runCatching { links.openUri(item.page) } }, color = Am.HomeDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        AddPill(search.adding == item.id, search.adding == null, Modifier.fillMaxWidth().padding(top = 8.dp)) { search.add(item, onClose) }
                    }
                }
            }
            if (search.more) item(key = "more-${search.pagesLoaded}", span = { GridItemSpan(maxLineSpan) }) { NextPage(search::loadMore) }
            if (!search.busy && search.found.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { NothingFound(stringResource(if (search.failed) R.string.overlay_failed else R.string.pin_import_empty)) }
        }
    }
}

@Composable
private fun PinCard(pin: PinItem, picture: ImageBitmap?, busy: Boolean, enabled: Boolean, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Am.Card).clickable(enabled = enabled, onClick = onAdd)) {
        Box(Modifier.fillMaxWidth().height(168.dp).background(Am.HomeLine), Alignment.Center) {
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(HomeIcons.Pin, null, Modifier.size(32.dp), tint = Am.HomeMid)
            if (pin.video) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).clip(CircleShape).background(Color(0xB3000000)), Alignment.Center) {
                Icon(ChromeIcons.Play, stringResource(R.string.downloader_kind_video), Modifier.size(14.dp), tint = Color.White)
            }
        }
        Column(Modifier.padding(10.dp)) {
            Text(pin.title.ifEmpty { "Pinterest" }, color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(pin.author, color = Am.HomeDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AddPill(busy, enabled, Modifier.fillMaxWidth().padding(top = 8.dp), onAdd)
        }
    }
}

@Composable
internal fun FontImportScreen(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val library = remember { state.engine.fonts ?: FontLibrary(context) }
    ToolSheet(stringResource(R.string.font_importer), onClose, scrollable = false) {
        Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp).clip(RoundedCornerShape(14.dp))) {
            FontBrowser(library, onSelect = { useImportedFont(state, library, it) }, onClose = onClose, onlyDaFont = true)
        }
    }
}
