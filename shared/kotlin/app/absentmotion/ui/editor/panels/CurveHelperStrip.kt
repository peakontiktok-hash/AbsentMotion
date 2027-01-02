package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.applyCurvePlan
import app.absentmotion.editor.keyLayer
import app.absentmotion.editor.smoothPath
import app.absentmotion.engine.NativeEngine
import app.absentmotion.model.CurvePlan
import app.absentmotion.model.Easing
import app.absentmotion.model.CurveChoice
import app.absentmotion.model.CurveReason
import app.absentmotion.model.CurveScene
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.curveChoices
import app.absentmotion.model.handles
import app.absentmotion.model.stretchAt
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am

internal class CurveGuide(val end: Int, val plan: CurvePlan, val longPath: Boolean, val choices: List<CurveChoice> = emptyList(), val picked: Int = 0)

@Composable
internal fun curveGuide(state: EditorState, easing: Easing): CurveGuide? {
    val ref = state.keyTarget?.ref ?: return null
    if (state.panel == EditorPanel.Speed || easing.type == "cyclic") return null
    val layer = state.keyLayer ?: return null
    val keys = layer.keyframes(ref)
    val end = keys.stretchAt(layer.snap)
    if (end < 1) return null
    val seconds = (layer.endTime - layer.startTime) / 1000f
    val around = remember(keys, end, state.scene, layer.id) { state.curveScene(layer, ref) }
    val energy = state.curveEnergy
    val round = state.curveRound
    val choices = remember(keys, end, around, energy, round) { keys.curveChoices(end, around, energy, round) }
    if (choices.isEmpty()) return null
    val spot = Triple(layer.id, ref, end)
    if (state.curvePick.first != spot) { state.curvePick = spot to 0; state.curveRound = 0 }
    val at = state.curvePick.second.coerceIn(choices.indices)
    return CurveGuide(end, CurvePlan(choices[at].now, choices[at].next), keys.size > 2, choices, at)
}

@Composable
internal fun BoxScope.CurveHelperButton(state: EditorState) {
    val name = stringResource(R.string.curve_helper)
    val open = state.curveGuide
    Row(
        Modifier.align(Alignment.TopEnd).padding(6.dp).testTag("curve-helper").height(26.dp).clip(RoundedCornerShape(13.dp)).background(if (open) Am.Gold else Am.Button)
            .buttonLabel(name).clickable { state.curveGuide = !open }.padding(horizontal = 10.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
    ) {
        PanelIcon(PanelIcons.Guide, if (open) Color.Black else Am.OnDark, size = 15.dp)
        Text(name, color = if (open) Color.Black else Am.OnDark, fontSize = 11.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun CurveGuideBar(state: EditorState, guide: CurveGuide) {
    Column(Modifier.fillMaxWidth().background(Am.Field).testTag("curve-helper-strip").padding(5.dp), Arrangement.spacedBy(5.dp)) {
        if (guide.choices.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(5.dp)) {
            guide.choices.forEachIndexed { i, c ->
                Row(Modifier.testTag("curve-choice-$i").height(27.dp).clip(RoundedCornerShape(6.dp)).background(if (i == guide.picked) Am.Gold.copy(alpha = 0.3f) else Am.Button).clickable { state.curvePick = state.curvePick.first to i }.padding(horizontal = 7.dp),
                    Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                    CurveThumb(c.now, Am.Gold, Modifier.size(18.dp))
                    Text(stringResource(reasonName(c.reason)), color = Am.OnDark, fontSize = 11.sp, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(27.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.curve_energy), color = Am.OnDarkDim, fontSize = 11.sp, maxLines = 1, softWrap = false)
            Canvas(Modifier.weight(1f).height(27.dp).testTag("curve-energy").pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    fun put(x: Float) { state.curveEnergy = ((x - 8.dp.toPx()) / (size.width - 16.dp.toPx()).coerceAtLeast(1f)).coerceIn(0f, 1f) }
                    put(down.position.x)
                    drag(down.id) { it.consume(); put(it.position.x) }
                }
            }) {
                val pad = 8.dp.toPx()
                val y = size.height / 2f
                val x = pad + (size.width - 2 * pad) * state.curveEnergy
                drawLine(Am.OnDark.copy(alpha = 0.2f), Offset(pad, y), Offset(size.width - pad, y), 3.dp.toPx(), StrokeCap.Round)
                drawLine(Am.Gold, Offset(pad, y), Offset(x, y), 3.dp.toPx(), StrokeCap.Round)
                drawCircle(Am.Gold, 6.dp.toPx(), Offset(x, y))
            }
            Text(stringResource(R.string.curve_another), Modifier.testTag("curve-another").clip(RoundedCornerShape(6.dp)).background(Am.Button).clickable { state.curveRound++ }.padding(horizontal = 9.dp, vertical = 5.dp), color = Am.OnDark, fontSize = 11.sp, maxLines = 1, softWrap = false)
        }
        GuideButton(stringResource(R.string.curve_apply), "curve-apply", true, guide.plan.now, Modifier.fillMaxWidth()) { state.applyCurvePlan(guide.end, guide.plan, false) }
        if (guide.longPath) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
            guide.plan.next?.let { next -> GuideButton(stringResource(R.string.curve_apply_next), "curve-apply-next", false, next, Modifier.weight(1f)) { state.applyCurvePlan(guide.end, guide.plan, true) } }
            GuideButton(stringResource(R.string.curve_smooth_all), "curve-smooth-all", false, null, Modifier.weight(1f)) { state.smoothPath() }
        }
    }
}

internal fun reasonName(reason: CurveReason): Int = when (reason) {
    CurveReason.Enter -> R.string.curve_why_enter
    CurveReason.Exit -> R.string.curve_why_exit
    CurveReason.Pop -> R.string.curve_why_pop
    CurveReason.Hit -> R.string.curve_why_hit
    CurveReason.Recoil -> R.string.curve_why_recoil
    CurveReason.Whip -> R.string.curve_why_whip
    CurveReason.Drift -> R.string.curve_why_drift
    CurveReason.Turn -> R.string.curve_why_turn
    CurveReason.Sway -> R.string.curve_why_sway
    CurveReason.Settle -> R.string.curve_why_settle
    CurveReason.Travel -> R.string.curve_why_travel
    CurveReason.Follow -> R.string.curve_why_follow
    CurveReason.Lead -> R.string.curve_why_lead
    CurveReason.Flow -> R.string.curve_why_flow
    CurveReason.Fade -> R.string.curve_why_fade
    CurveReason.Over -> R.string.curve_why_over
    CurveReason.Windup -> R.string.curve_why_windup
    CurveReason.Sharp -> R.string.curve_why_sharp
    CurveReason.Soft -> R.string.curve_why_soft
    CurveReason.Drop -> R.string.curve_why_drop
    CurveReason.Spring -> R.string.curve_why_spring
}

internal fun EditorState.curveScene(layer: Layer, ref: PropRef): CurveScene {
    val kids = scene.layers.filter { it.node["parent"] == "${layer.id}" }
    fun deep(list: List<Layer>, left: Int): Boolean = left > 0 && list.any { k -> k.kind == "camera" || k.kind == "nullobj" && deep(scene.layers.filter { it.node["parent"] == "${k.id}" }, left - 1) }
    val half = layer.prop("size")
    val grow = layer.transform("scale", 1f, 1f)
    return CurveScene(ref.name, layer.kind, scene.width.toFloat(), scene.height.toFloat(), (half?.getOrNull(0) ?: 0f) * kotlin.math.abs(grow[0]), (half?.getOrNull(1) ?: 0f) * kotlin.math.abs(grow.getOrElse(1) { grow[0] }), kids.size, deep(kids, 6),
        layer.node["parent"]?.toLongOrNull()?.let { it != 0L } == true, layer.label, (layer.endTime - layer.startTime).toFloat(), layer.startTime.toFloat(), scene.bookmarks)
}

@Composable
private fun GuideButton(name: String, tag: String, lit: Boolean, curve: Easing?, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.testTag(tag).height(27.dp).clip(RoundedCornerShape(6.dp)).background(if (lit) Am.Gold else Am.Button).buttonLabel(name).clickable(onClick = onClick).padding(horizontal = 5.dp),
        Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        if (curve != null) CurveThumb(curve, if (lit) Color.Black else Am.Gold, Modifier.size(18.dp))
        Text(name, Modifier.weight(1f, fill = false), color = if (lit) Color.Black else Am.OnDark, fontSize = 11.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun DrawScope.drawCurveGuide(g: Geo, easing: Easing, samples: FloatArray) {
    val path = Path()
    for (i in samples.indices) {
        val p = Offset(g.x(i / (samples.size - 1f)), g.y(samples[i]))
        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
    }
    drawPath(path, Am.Gold.copy(alpha = 0.2f), style = Stroke(26f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, Am.Gold, style = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 9f))))
    for (h in easing.handles()) {
        val at = Offset(g.x(h.x), g.y(h.y))
        drawLine(Am.Gold.copy(alpha = 0.5f), Offset(g.x(h.fromX ?: continue), g.y(h.fromY ?: continue)), at, 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        drawCircle(Am.Gold.copy(alpha = 0.25f), 24f, at)
        drawCircle(Am.Gold, 24f, at, style = Stroke(4f))
    }
}

@Composable
internal fun GraphRide(easing: Easing, clock: State<Float>, modifier: Modifier) {
    val path = remember(easing) { NativeEngine.ease(easing.toString(), FloatArray(81) { it / 80f }) }
    Canvas(modifier) {
        val round = size.height / 2f
        val at = ((clock.value - 0.08f) / 0.72f).coerceIn(0f, 1f) * (path.size - 1)
        val i = at.toInt().coerceAtMost(path.size - 2)
        val v = path[i] + (path[i + 1] - path[i]) * (at - i)
        val room = (size.width - 2 * round) * 0.84f
        val left = round + (size.width - 2 * round) * 0.08f
        drawLine(Am.OnDark.copy(alpha = 0.18f), Offset(left, round), Offset(left + room, round), 1.dp.toPx(), StrokeCap.Round)
        drawMark(Offset((left + room * v).coerceIn(round, size.width - round), round), round)
    }
}

private fun DrawScope.drawMark(center: Offset, radius: Float) {
    drawCircle(Color.White, radius, center)
    val k = radius / 35f
    val ring = 24f * k
    for ((from, sweep) in listOf(200f to 130f, 114f to 60f, 64f to 24f))
        drawArc(Color.Black, from, sweep, false, Offset(center.x - ring, center.y - ring), Size(ring * 2, ring * 2), style = Stroke(7f * k, cap = StrokeCap.Round))
    drawCircle(Color.Black, 3.5f * k, Offset(center.x + 18.9f * k, center.y + 14.8f * k))
    drawCircle(Color.Black, 7f * k, center)
}
