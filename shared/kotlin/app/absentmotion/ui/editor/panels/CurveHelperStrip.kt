package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import app.absentmotion.model.curvePlan
import app.absentmotion.model.handles
import app.absentmotion.model.stretchAt
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am

internal class CurveGuide(val end: Int, val plan: CurvePlan, val longPath: Boolean)

@Composable
internal fun curveGuide(state: EditorState, easing: Easing): CurveGuide? {
    val ref = state.keyTarget?.ref ?: return null
    if (state.panel == EditorPanel.Speed || easing.type == "cyclic") return null
    val layer = state.keyLayer ?: return null
    val keys = layer.keyframes(ref)
    val end = keys.stretchAt(layer.snap)
    if (end < 1) return null
    val seconds = (layer.endTime - layer.startTime) / 1000f
    return remember(keys, end, seconds) { keys.curvePlan(end, seconds)?.let { CurveGuide(end, it, keys.size > 2) } }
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
        GuideButton(stringResource(R.string.curve_apply), "curve-apply", true, guide.plan.now, Modifier.fillMaxWidth()) { state.applyCurvePlan(guide.end, guide.plan, false) }
        if (guide.longPath) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
            guide.plan.next?.let { next -> GuideButton(stringResource(R.string.curve_apply_next), "curve-apply-next", false, next, Modifier.weight(1f)) { state.applyCurvePlan(guide.end, guide.plan, true) } }
            GuideButton(stringResource(R.string.curve_smooth_all), "curve-smooth-all", false, null, Modifier.weight(1f)) { state.smoothPath() }
        }
    }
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
