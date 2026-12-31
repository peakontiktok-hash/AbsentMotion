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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.media.CATALOG_SITE
import app.absentmotion.media.CatalogModel
import app.absentmotion.media.CatalogPage
import app.absentmotion.media.catalogPicture
import app.absentmotion.media.downloadCatalogModel
import app.absentmotion.media.searchCatalog
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Toast
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.importModel
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal suspend fun addCatalogModel(context: android.content.Context, state: EditorState, model: CatalogModel): String? {
    val folder = File(context.cacheDir, "model-catalog/${System.currentTimeMillis()}")
    return try {
        val files = downloadCatalogModel(model, folder)
        val before = state.selectedId
        val (note, _) = importModel(context, state, files.map { android.net.Uri.fromFile(it) })
        if (state.selectedId == before || state.selected?.kind != "model") note ?: context.getString(R.string.model_catalog_failed)
        else {
            Toast.makeText(context, note ?: context.getString(R.string.model_catalog_credit, model.name, model.credit), Toast.LENGTH_LONG).show()
            null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        context.getString(R.string.model_catalog_failed)
    } finally {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { folder.deleteRecursively() }
    }
}

@Composable
internal fun ModelCatalogScreen(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    ModelCatalogView(::searchCatalog, { url -> catalogPicture(url)?.let { withContext(Dispatchers.Default) { decodeCommunityThumb(it) } } }, onClose) { model ->
        val problem = addCatalogModel(context, state, model)
        if (problem == null) {
            state.toolOpen = 0
            state.addOpen = false
        }
        problem
    }
}

@Composable
internal fun ModelCatalogView(pages: suspend (String, Int) -> CatalogPage, picture: suspend (String) -> ImageBitmap?, onClose: () -> Unit, add: suspend (CatalogModel) -> String?) {
    val links = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<CatalogModel>()) }
    var page by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val pictures = remember {
        object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > 128
        }
    }
    val grid = rememberLazyGridState()
    suspend fun load(next: Int) {
        val asked = query
        val result = try { pages(asked, next) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (asked != query) return
        if (result != null) {
            found = if (next == 1) result.items else (found + result.items).distinctBy { it.id }
            page = next
        }
        more = result?.more == true
        failed = result == null
        busy = false
    }
    LaunchedEffect(query) {
        busy = true
        failed = false
        more = false
        found = emptyList()
        if (query.isNotEmpty()) delay(400)
        load(1)
    }
    ToolSheet(stringResource(R.string.model_catalog), onClose, scrollable = false) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp).clip(RoundedCornerShape(14.dp)).background(Am.Card).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ChromeIcons.Model3d, null, Modifier.size(22.dp), tint = Am.HomeMid)
            BasicTextField(query, { query = it }, Modifier.weight(1f).padding(horizontal = 10.dp), textStyle = TextStyle(color = Am.Navy, fontSize = 16.sp).withUiFont(), singleLine = true, cursorBrush = SolidColor(Am.Accent),
                decorationBox = { inner -> if (query.isEmpty()) Text(stringResource(R.string.model_catalog_search), color = Am.HomeDim, fontSize = 16.sp, maxLines = 1); inner() })
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Am.Accent, strokeWidth = 2.dp)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(problem ?: stringResource(R.string.model_catalog_hint), Modifier.weight(1f), color = if (problem != null) Am.Accent else Am.HomeDim, fontSize = 12.sp, lineHeight = 16.sp)
            Text("icosa.gallery", Modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { links.openUri(CATALOG_SITE) } }.padding(8.dp), color = Am.Navy, fontSize = 12.sp, maxLines = 1)
        }
        LazyVerticalGrid(GridCells.Adaptive(148.dp), Modifier.weight(1f), grid, contentPadding = PaddingValues(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(found, key = { it.id }) { model ->
                val shown by produceState(model.picture?.let(pictures::get), model.picture) {
                    val url = model.picture
                    if (value == null && url != null) value = picture(url)?.also { pictures[url] = it }
                }
                CatalogCard(model, shown, adding == model.id, adding == null) {
                    scope.launch {
                        adding = model.id
                        problem = null
                        try { problem = add(model) } finally { adding = null }
                    }
                }
            }
            if (more) item(key = "more-$page", span = { GridItemSpan(maxLineSpan) }) {
                LaunchedEffect(Unit) { load(page + 1) }
                Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = Am.Accent, strokeWidth = 2.dp) }
            }
            if (!busy && !more && found.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(stringResource(if (failed) R.string.model_catalog_failed else R.string.model_catalog_empty), Modifier.fillMaxWidth().padding(24.dp), color = Am.HomeDim, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun CatalogCard(model: CatalogModel, picture: ImageBitmap?, busy: Boolean, enabled: Boolean, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Am.Card).clickable(enabled = enabled, onClick = onAdd)) {
        Box(Modifier.fillMaxWidth().height(112.dp).background(Am.HomeLine), Alignment.Center) {
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(ChromeIcons.Model3d, null, Modifier.size(32.dp), tint = Am.HomeMid)
        }
        Column(Modifier.padding(10.dp)) {
            Text(model.name, color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(model.credit, color = Am.HomeDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(34.dp).clip(RoundedCornerShape(17.dp)).background(Am.Accent).alpha(if (enabled || busy) 1f else 0.6f), Alignment.Center) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Am.OnAccent, strokeWidth = 2.dp)
                else Text(stringResource(R.string.dafont_add), color = Am.OnAccent, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}
