package app.absentmotion.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.ui.theme.Am
import kotlin.math.max
import kotlin.math.min

internal object SpaceWalk {
    var on by mutableStateOf(false)
        private set
    private var held by mutableStateOf(emptySet<Key>())
    private var stick by mutableStateOf(Offset.Zero)
    private var lift by mutableStateOf(0f)
    private val steering = setOf(Key.W, Key.A, Key.S, Key.D, Key.Q, Key.E, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.ShiftLeft, Key.ShiftRight)

    fun turn(to: Boolean) {
        on = to
        clear()
    }

    fun clear() {
        held = emptySet()
        stick = Offset.Zero
        lift = 0f
    }

    fun steer(by: Offset) { stick = by }

    fun rise(by: Float) { lift = by }

    fun key(event: KeyEvent): Boolean {
        if (!on || event.key !in steering) return false
        if (event.type == KeyEventType.KeyUp) {
            held = held - event.key
            return true
        }
        if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) return false
        if (event.key !in held) held = held + event.key
        return true
    }

    val step: FloatArray get() {
        fun on(key: Key, arrow: Key = key) = if (key in held || arrow in held) 1f else 0f
        val fast = if (Key.ShiftLeft in held || Key.ShiftRight in held) 3f else 1f
        return floatArrayOf(
            (on(Key.D, Key.DirectionRight) - on(Key.A, Key.DirectionLeft) + stick.x) * fast,
            (on(Key.E) - on(Key.Q) + lift) * fast,
            (on(Key.W, Key.DirectionUp) - on(Key.S, Key.DirectionDown) - stick.y) * fast,
        )
    }

    val moving: Boolean get() = on && step.any { it != 0f }
}

@Composable
internal fun SpaceWalkLoop(state: EditorState) {
    DisposableEffect(state) { onDispose { SpaceWalk.turn(false) } }
    val moving = SpaceWalk.moving
    LaunchedEffect(state, moving) {
        if (!moving) return@LaunchedEffect
        try {
            var last = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                val seconds = min((now - last) / 1e9f, 0.05f)
                last = now
                val reach = max(state.scene.width, state.scene.height) * 0.6f * seconds
                val (right, up, ahead) = SpaceWalk.step
                state.turnSpace { it.walked(right * reach, up * reach, ahead * reach) }
            }
        } finally {
            if (state.cameraLocked) state.endGesture()
        }
    }
}

private val Pad = 92.dp
private val PadFill = Color(0xCC1C2030)

@Composable
internal fun SpaceWalkPad(modifier: Modifier) {
    Row(modifier.padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Lift(1f, stringResource(R.string.sprite_trigger_up))
            Lift(-1f, stringResource(R.string.sprite_trigger_down))
        }
        val at = SpaceWalk.step
        Canvas(
            Modifier.size(Pad).testTag("walk-pad").clip(CircleShape).background(PadFill).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun steer(to: Offset) {
                        val reach = size.width / 2f
                        val by = (to - Offset(reach, reach)) / reach
                        val far = by.getDistance()
                        SpaceWalk.steer(if (far < 0.12f) Offset.Zero else if (far > 1f) by / far else by)
                    }
                    down.consume()
                    steer(down.position)
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            steer(change.position)
                        }
                    } finally {
                        SpaceWalk.steer(Offset.Zero)
                    }
                }
            },
        ) {
            val middle = Offset(size.width / 2, size.height / 2)
            val reach = size.width / 2
            for (way in listOf(Offset(0f, -1f), Offset(0f, 1f), Offset(-1f, 0f), Offset(1f, 0f))) {
                val tip = middle + way * (reach * 0.82f)
                val side = Offset(way.y, way.x) * (reach * 0.13f)
                val back = tip - way * (reach * 0.13f)
                drawLine(Color.White.copy(alpha = 0.7f), tip, back + side, 2.dp.toPx())
                drawLine(Color.White.copy(alpha = 0.7f), tip, back - side, 2.dp.toPx())
            }
            val pull = Offset(at[0].coerceIn(-1f, 1f), -at[2].coerceIn(-1f, 1f))
            drawCircle(if (pull == Offset.Zero) Color.White.copy(alpha = 0.55f) else Am.Accent, reach * 0.3f, middle + pull * (reach * 0.5f))
        }
    }
}

@Composable
private fun Lift(way: Float, name: String) {
    Box(
        Modifier.size(42.dp).testTag(if (way > 0) "walk-up" else "walk-down").clip(CircleShape).background(PadFill).pointerInput(way) {
            awaitEachGesture {
                awaitFirstDown().consume()
                SpaceWalk.rise(way)
                try {
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                } finally {
                    SpaceWalk.rise(0f)
                }
            }
        },
        Alignment.Center,
    ) { Icon(PanelIcons.Rise, name, Modifier.size(20.dp).rotate(if (way > 0) 0f else 180f), tint = Color.White) }
}
