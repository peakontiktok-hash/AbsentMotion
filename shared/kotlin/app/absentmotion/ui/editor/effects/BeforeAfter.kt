package app.absentmotion.ui.editor.effects

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
internal fun BeforeAfter() {
    val context = LocalContext.current
    val pictures by produceState<Pair<ImageBitmap, ImageBitmap>?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                fun read(name: String) = context.assets.open("enhance/$name.jpg").use { BitmapFactory.decodeStream(it)!!.asImageBitmap() }
                read("before") to read("after")
            }.getOrNull()
        }
    }
    var split by remember { mutableFloatStateOf(0.5f) }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Box(
            Modifier.testTag("before-after").fillMaxWidth().height(210.dp).clip(RoundedCornerShape(10.dp)).background(Am.PanelInset).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    split = (down.position.x / size.width).coerceIn(0f, 1f)
                    drag(down.id) { change -> change.consume(); split = (change.position.x / size.width).coerceIn(0f, 1f) }
                }
            },
        ) {
            val shown = pictures
            if (shown != null) Canvas(Modifier.fillMaxSize()) {
                val edge = size.width * split
                fun put(picture: ImageBitmap) {
                    val k = max(size.width / picture.width, size.height / picture.height)
                    val w = (picture.width * k).roundToInt()
                    val h = (picture.height * k).roundToInt()
                    drawImage(picture, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) * 0.55f).roundToInt()), dstSize = IntSize(w, h))
                }
                clipRect(0f, 0f, edge, size.height) { put(shown.first) }
                clipRect(edge, 0f, size.width, size.height) { put(shown.second) }
                drawLine(Color.White, Offset(edge, 0f), Offset(edge, size.height), 2.dp.toPx())
                drawCircle(Color.White, 11.dp.toPx(), Offset(edge, size.height / 2f))
                drawCircle(Am.Accent, 5.dp.toPx(), Offset(edge, size.height / 2f))
            }
            Tag(stringResource(R.string.topaz_before), Modifier.align(Alignment.TopStart))
            Tag(stringResource(R.string.topaz_after), Modifier.align(Alignment.TopEnd))
        }
        Text(stringResource(R.string.topaz_credit), Modifier.padding(top = 4.dp), color = Am.Caption, fontSize = 10.sp, lineHeight = 13.sp)
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier) =
    Text(text, modifier.padding(8.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 7.dp, vertical = 2.dp), color = Color.White, fontSize = 11.sp, maxLines = 1)
