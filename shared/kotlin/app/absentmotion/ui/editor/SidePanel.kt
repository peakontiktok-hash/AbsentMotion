package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.library.AppSettings
import app.absentmotion.room.RoomHub
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.theme.Am
import kotlin.math.roundToInt

internal enum class PanelSide { Free, Left, Right }

internal class PanelSpot(private val settings: AppSettings, private val name: String, private val startX: Float, private val startY: Float, private val startWidth: Float) {
    private val saved = settings.panelSpot(name)?.split(',')?.takeIf { it.size == 5 }
    var side by mutableStateOf(saved?.get(0)?.let { s -> PanelSide.entries.firstOrNull { it.name == s } } ?: PanelSide.Free)
    var x by mutableFloatStateOf(saved?.get(1)?.toFloatOrNull() ?: startX)
    var y by mutableFloatStateOf(saved?.get(2)?.toFloatOrNull() ?: startY)
    var width by mutableFloatStateOf(saved?.get(3)?.toFloatOrNull() ?: startWidth)
    var height by mutableFloatStateOf(saved?.get(4)?.toFloatOrNull() ?: 520f)
    var near by mutableStateOf(PanelSide.Free)
    fun keep() = settings.panelSpot(name, listOf(side.name, x, y, width, height).joinToString(","))
}

@Composable
internal fun EditorWithPanels(state: EditorState, editor: @Composable () -> Unit) {
    val desk = deskLayout || LocalWide.current
    val agent = state.assistOpen && !state.lookOnly
    val chat = RoomHub.chatOpen && RoomHub.live?.let { it.projectId == state.projectId && it.ended == null } == true
    val agentSpot = state.agentSpot
    val chatSpot = state.chatSpot
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth.value
        val tall = maxHeight.value
        Row(Modifier.fillMaxSize()) {
            if (desk) Docked(state, PanelSide.Left, agent, chat, wide, tall)
            Box(Modifier.weight(1f).fillMaxHeight()) { editor() }
            if (desk) Docked(state, PanelSide.Right, agent, chat, wide, tall)
        }
        if (agent && (!desk || agentSpot.side == PanelSide.Free)) AgentPanel(state, shell(desk, agentSpot, wide, tall), wide, tall) { state.assistOpen = false }
        if (chat && (!desk || chatSpot.side == PanelSide.Free)) RoomPanel(state, shell(desk, chatSpot, wide, tall), wide, tall) { RoomHub.chatOpen = false }
        for (spot in listOf(agentSpot, chatSpot)) if (spot.near != PanelSide.Free) Box(Modifier.align(if (spot.near == PanelSide.Left) Alignment.CenterStart else Alignment.CenterEnd).fillMaxHeight().width(spot.width.dp).background(Am.Accent.copy(alpha = 0.22f)).border(2.dp, Am.Accent))
    }
}

@Composable
private fun Docked(state: EditorState, side: PanelSide, agent: Boolean, chat: Boolean, wide: Float, tall: Float) {
    val first = agent && state.agentSpot.side == side
    val second = chat && state.chatSpot.side == side
    if (!first && !second) return
    val spot = if (first) state.agentSpot else state.chatSpot
    val density = LocalDensity.current.density
    val grip: @Composable () -> Unit = {
        Box(Modifier.fillMaxHeight().width(6.dp).background(Am.Line).pointerInput(spot) {
            detectDragGestures(onDragEnd = { spot.keep() }) { change, by -> change.consume(); spot.width = (spot.width + (if (side == PanelSide.Left) by.x else -by.x) / density).coerceIn(280f, maxOf(280f, minOf(620f, wide * 0.45f))) }
        })
    }
    Row(Modifier.fillMaxHeight()) {
        if (side == PanelSide.Right) grip()
        Column(Modifier.width(minOf(spot.width, wide * 0.45f).dp).fillMaxHeight()) {
            if (first) AgentPanel(state, Modifier.fillMaxWidth().weight(1f).background(Am.Panel), wide, tall) { state.assistOpen = false }
            if (first && second) Box(Modifier.fillMaxWidth().height(4.dp).background(Am.Line))
            if (second) RoomPanel(state, Modifier.fillMaxWidth().weight(1f).background(Am.Panel), wide, tall) { RoomHub.chatOpen = false }
        }
        if (side == PanelSide.Left) grip()
    }
}

@Composable
private fun BoxScope.shell(desk: Boolean, spot: PanelSpot, wide: Float, tall: Float): Modifier {
    val round = RoundedCornerShape(if (desk) 14.dp else 16.dp)
    val density = LocalDensity.current.density
    val place = if (desk) {
        val w = spot.width.coerceIn(280f, maxOf(280f, wide - 24f))
        val h = spot.height.coerceIn(260f, maxOf(260f, tall - 24f))
        val x = spot.x.coerceIn(0f, 1f) * (wide - w).coerceAtLeast(0f)
        val y = spot.y.coerceIn(0f, 1f) * (tall - h).coerceAtLeast(0f)
        Modifier.align(Alignment.TopStart).offset { IntOffset((x * density).roundToInt(), (y * density).roundToInt()) }.width(w.dp).height(h.dp)
    } else Modifier.align(Alignment.BottomCenter).fillMaxWidth().systemBarsPadding().imePadding().heightIn(max = 420.dp)
    return place.clip(round).background(Am.Panel).border(1.dp, Am.Line, round).pointerInput(Unit) { detectTapGestures { } }
}

@Composable
internal fun PanelTop(title: String, spot: PanelSpot, wide: Float, tall: Float, tag: String, onClose: () -> Unit, more: @Composable RowScope.() -> Unit = {}) {
    val desk = deskLayout || LocalWide.current
    val density = LocalDensity.current.density
    Row(Modifier.fillMaxWidth().height(46.dp).testTag("$tag-top").pointerInput(desk, wide, tall) {
        if (!desk) return@pointerInput
        var px = 0f
        var py = 0f
        var hand = 0f
        detectDragGestures(onDragStart = { at ->
            val w = spot.width.coerceIn(280f, maxOf(280f, wide - 24f))
            val h = spot.height.coerceIn(260f, maxOf(260f, tall - 24f))
            px = when (spot.side) { PanelSide.Left -> 0f; PanelSide.Right -> wide - w; PanelSide.Free -> spot.x * (wide - w).coerceAtLeast(0f) }
            py = if (spot.side == PanelSide.Free) spot.y * (tall - h).coerceAtLeast(0f) else 0f
            hand = px + at.x / density
        }, onDragEnd = {
            if (spot.near != PanelSide.Free) spot.side = spot.near
            spot.near = PanelSide.Free
            spot.keep()
        }, onDragCancel = { spot.near = PanelSide.Free }) { change, by ->
            change.consume()
            px += by.x / density
            py += by.y / density
            hand += by.x / density
            val w = spot.width.coerceIn(280f, maxOf(280f, wide - 24f))
            val h = spot.height.coerceIn(260f, maxOf(260f, tall - 24f))
            spot.x = (px / (wide - w).coerceAtLeast(1f)).coerceIn(0f, 1f)
            spot.y = (py / (tall - h).coerceAtLeast(1f)).coerceIn(0f, 1f)
            if (spot.side == PanelSide.Free) spot.near = when { hand < 46f || px < -30f -> PanelSide.Left; hand > wide - 46f || px > wide - w + 30f -> PanelSide.Right; else -> PanelSide.Free }
        }
    }, verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = Am.OnDark, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        more()
        if (desk) BarButton(if (spot.side == PanelSide.Free) ChromeIcons.Dock else ChromeIcons.Undock, stringResource(if (spot.side == PanelSide.Free) R.string.panel_dock else R.string.panel_float), Modifier.size(38.dp).testTag("$tag-dock")) {
            spot.side = if (spot.side == PanelSide.Free) PanelSide.Right else PanelSide.Free
            spot.keep()
        }
        BarButton(ChromeIcons.Close, stringResource(R.string.action_close), Modifier.size(38.dp).testTag("$tag-close"), onClick = onClose)
    }
}

@Composable
internal fun BoxScope.PanelCorner(spot: PanelSpot, wide: Float, tall: Float) {
    if (!(deskLayout || LocalWide.current) || spot.side != PanelSide.Free) return
    val density = LocalDensity.current.density
    Box(Modifier.align(Alignment.BottomEnd).size(18.dp).pointerInput(wide, tall) {
        detectDragGestures(onDragEnd = { spot.keep() }) { change, by ->
            change.consume()
            val w = spot.width.coerceIn(280f, maxOf(280f, wide - 24f))
            val h = spot.height.coerceIn(260f, maxOf(260f, tall - 24f))
            val left = spot.x * (wide - w)
            val top = spot.y * (tall - h)
            spot.width = (w + by.x / density).coerceIn(280f, maxOf(280f, minOf(900f, wide - left)))
            spot.height = (h + by.y / density).coerceIn(260f, maxOf(260f, tall - top))
            spot.x = (left / (wide - spot.width).coerceAtLeast(1f)).coerceIn(0f, 1f)
            spot.y = (top / (tall - spot.height).coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
    }) { Box(Modifier.align(Alignment.Center).size(8.dp).clip(RoundedCornerShape(2.dp)).background(Am.OnDarkDim.copy(alpha = 0.5f))) }
}
