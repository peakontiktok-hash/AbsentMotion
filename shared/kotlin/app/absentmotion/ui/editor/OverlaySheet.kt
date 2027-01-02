package app.absentmotion.ui.editor

import android.graphics.BitmapFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addOverlay
import app.absentmotion.editor.overlayPreview
import app.absentmotion.model.OverlayGroup
import app.absentmotion.model.Overlays
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private val Pictures = mutableStateMapOf<String, ImageBitmap>()

@Composable
internal fun OverlaySheet(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    var group by remember { mutableStateOf<OverlayGroup?>(null) }
    LaunchedEffect(Unit) {
        for (overlay in Overlays.All) {
            if (overlay.id in Pictures) continue
            withContext(Dispatchers.IO) { runCatching { context.assets.open("overlays/built-${overlay.id}.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull() }?.let { Pictures[overlay.id] = it.asImageBitmap() }
            if (overlay.id in Pictures) continue
            val file = File(context.cacheDir, "overlay-${overlay.id}.png")
            val scene = state.overlayPreview(overlay) ?: continue
            if (state.engine.stillPng(scene, 1400, 192, 108, file)) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) }?.let { Pictures[overlay.id] = it.asImageBitmap() }
        }
    }
    MotionSheet(stringResource(R.string.overlay_title), onClose) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            OverlayChip(stringResource(R.string.animation_category_all), group == null) { group = null }
            for (g in OverlayGroup.entries) OverlayChip(stringResource(g.label), group == g) { group = g }
        }
        TileGrid(Overlays.All.filter { group == null || it.group == group }, Modifier.testTag("overlay-grid")) { overlay, modifier ->
            Tile(stringResource(overlay.label), false, modifier.testTag("overlay-${overlay.id}"), { if (state.addOverlay(overlay)) onClose() }) {
                Pictures[overlay.id]?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.Center) { OverlayChip(stringResource(R.string.overlay_more), false) { state.overlaysOpen = false; state.toolOpen = 20 } }
    }
}

@Composable
private fun OverlayChip(name: String, on: Boolean, onClick: () -> Unit) = Text(
    name, Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) Am.Accent else Am.Button).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    color = if (on) Am.OnAccent else Am.OnDark, fontSize = 12.sp, maxLines = 1, softWrap = false,
)
