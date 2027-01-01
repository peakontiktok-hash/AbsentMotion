package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.keyLayer
import app.absentmotion.editor.setEasing
import app.absentmotion.editor.smoothPath
import app.absentmotion.model.CurveIdea
import app.absentmotion.model.CurveTip
import app.absentmotion.model.EasingCatalog
import app.absentmotion.model.Easing
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.curveTips
import app.absentmotion.model.joins
import app.absentmotion.model.stretchAt
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am

internal fun ideaName(idea: CurveIdea): Int = when (idea) {
    CurveIdea.Through -> R.string.curve_through
    CurveIdea.FlowIn -> R.string.curve_flow_in
    CurveIdea.FlowOut -> R.string.curve_flow_out
    CurveIdea.Gentle -> R.string.easing_ease_in_out
    CurveIdea.Settle -> R.string.curve_settle
    CurveIdea.Launch -> R.string.curve_launch
    CurveIdea.Snap -> R.string.curve_snap
    CurveIdea.Overshoot -> R.string.curve_overshoot
    CurveIdea.WindUp -> R.string.curve_wind_up
    CurveIdea.Even -> R.string.easing_linear
    CurveIdea.Hit -> R.string.curve_hit
    CurveIdea.Match -> R.string.curve_match
}

private val Companions = listOf(
    PropRef.Location to R.string.a11y_tab_move, PropRef.Rotation to R.string.a11y_tab_rotate, PropRef.Scale to R.string.panel_size,
    PropRef.Tilt to R.string.a11y_tab_tilt, PropRef.Opacity to R.string.edit_panel_opacity_blend,
)

private fun Layer.companions(besides: PropRef): List<Pair<Int, Easing>> = Companions.filter { it.first != besides }.mapNotNull { (ref, name) ->
    easing(ref)?.let { name to it }
}

@Composable
internal fun BoxScope.CurveHelper(state: EditorState, easing: Easing) {
    val ref = state.keyTarget?.ref ?: return
    if (state.panel == EditorPanel.Speed || easing.type == "cyclic") return
    val layer = state.keyLayer ?: return
    val keys = layer.keyframes(ref)
    val end = keys.stretchAt(layer.snap)
    if (end < 1) return
    var open by remember { mutableStateOf(false) }
    val name = stringResource(R.string.curve_helper)
    Row(
        Modifier.align(Alignment.TopEnd).padding(6.dp).testTag("curve-helper").height(26.dp).clip(RoundedCornerShape(13.dp)).background(if (open) Am.Accent else Am.Button)
            .buttonLabel(name).clickable { open = !open }.padding(horizontal = 10.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
    ) {
        PanelIcon(PanelIcons.Guide, if (open) Am.OnAccent else Am.OnDark, size = 15.dp)
        Text(name, color = if (open) Am.OnAccent else Am.OnDark, fontSize = 11.sp, maxLines = 1)
    }
    if (!open) return
    val others = layer.companions(ref).map { (title, curve) -> stringResource(title) to curve }
    val hit = layer.stretchProgress(ref)
    val tips = remember(keys, end, others, hit) { keys.curveTips(end, hit, others) }
    val join = remember(keys, end) { keys.joins(end) }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Am.Panel.copy(alpha = 0.96f)).testTag("curve-helper-strip").padding(vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val note = when {
                join.start == null && join.end == null -> R.string.curve_note_single
                !join.startsSmooth && !join.endsSmooth -> R.string.curve_note_both
                !join.startsSmooth -> R.string.curve_note_start
                !join.endsSmooth -> R.string.curve_note_end
                else -> R.string.curve_note_smooth
            }
            Text(stringResource(note), Modifier.weight(1f), color = if (join.startsSmooth && join.endsSmooth) Am.Caption else Am.Warning, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (keys.size > 2) Box(
                Modifier.testTag("curve-smooth-all").height(24.dp).clip(RoundedCornerShape(6.dp)).background(Am.Button).clickable { state.smoothPath() }.padding(horizontal = 8.dp),
                Alignment.Center,
            ) { Text(stringResource(R.string.curve_smooth_all), color = Am.OnDark, fontSize = 11.sp, maxLines = 1) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp), Arrangement.spacedBy(5.dp)) {
            for (tip in tips) TipCard(tip, EasingCatalog.matches(tip.easing, easing)) { state.setEasing(tip.easing) }
        }
    }
}

@Composable
private fun TipCard(tip: CurveTip, lit: Boolean, onClick: () -> Unit) {
    val name = if (tip.idea == CurveIdea.Match) stringResource(R.string.curve_match, tip.from.orEmpty()) else stringResource(ideaName(tip.idea))
    Column(
        Modifier.testTag("curve-tip-${tip.idea.name}").width(74.dp).clip(RoundedCornerShape(6.dp)).background(if (lit) Am.FieldHi else Am.Field).buttonLabel(name).clickable(onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(34.dp, 30.dp), Alignment.Center) { CurveThumb(tip.easing, if (lit || tip.best) Am.Accent else Am.OnDark) }
        Text(name, Modifier.fillMaxWidth().height(25.dp), color = if (lit) Am.Accent else Am.OnDark, fontSize = 10.sp, lineHeight = 12.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (tip.best) stringResource(R.string.desk_recommended) else "", Modifier.height(12.dp), color = Am.Accent, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1)
    }
}
