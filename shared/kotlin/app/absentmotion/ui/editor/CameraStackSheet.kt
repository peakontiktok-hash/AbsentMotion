package app.absentmotion.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.StackMove
import app.absentmotion.editor.canStack
import app.absentmotion.editor.stackCamera
import app.absentmotion.ui.editor.panels.PanelSwitch
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CameraStackSheet(state: EditorState, id: Long, onClose: () -> Unit) {
    var flow by remember { mutableStateOf(true) }
    var drift by remember { mutableStateOf(false) }
    var move by remember { mutableStateOf(StackMove.Float) }
    val lens = state.scene.layer(id)?.kind == "camera"
    val fits = state.scene.layer(id)?.let(state.scene::canStack) == true
    MotionSheet(stringResource(if (lens) R.string.camera_stack else R.string.null_stack), onClose) {
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(if (fits) (if (lens) R.string.camera_stack_text else R.string.null_stack_text) else R.string.camera_stack_no), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
            if (fits) {
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    for (m in StackMove.entries) Chip(stringResource(m.label), move == m, Modifier.testTag("stack-${m.name}")) { move = m }
                }
                StackOption(stringResource(R.string.camera_stack_flow), flow) { flow = it }
                StackOption(stringResource(R.string.camera_stack_add_drift), drift) { drift = it }
                DialogPill(stringResource(R.string.camera_stack_build), Modifier.testTag("camera-stack-build").padding(top = 10.dp, bottom = 10.dp).fillMaxWidth()) { if (state.stackCamera(id, flow, drift, move)) onClose() }
            }
        }
    }
}

@Composable
private fun StackOption(name: String, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = change),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(name, Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp)
    PanelSwitch(on, onChange = change)
}
