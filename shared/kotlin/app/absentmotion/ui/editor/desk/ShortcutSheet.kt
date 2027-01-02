package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.desk.DeskShortcuts
import app.absentmotion.desk.MenuKey
import app.absentmotion.desk.ModifierKeys
import app.absentmotion.desk.Shortcut
import app.absentmotion.desk.ShortcutPlatform
import app.absentmotion.desk.shortcutText
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am

@Composable
internal fun ShortcutSheet(onClose: () -> Unit) {
    var search by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Shortcut?>(null) }
    var clash by remember { mutableStateOf<Pair<Shortcut, MenuKey>?>(null) }
    val focus = remember { FocusRequester() }
    val pick = rememberUpdatedState { chord: MenuKey ->
        open?.let { action ->
            open = null
            if (DeskShortcuts.conflict(action, chord) == null) DeskShortcuts.bind(action, chord) else clash = action to chord
        }
        Unit
    }
    val take = rememberUpdatedState { event: KeyEvent ->
        when {
            open == null -> false
            event.type != KeyEventType.KeyDown -> true
            event.key == Key.Escape -> { open = null; true }
            event.key in ModifierKeys || !DeskShortcuts.bindable(event) -> true
            else -> { pick.value(DeskShortcuts.chord(event)); true }
        }
    }
    DisposableEffect(open) {
        val before = DeskShortcuts.viewer
        val mine: ((KeyEvent) -> Boolean)? = if (open != null) { event -> take.value(event) } else null
        if (mine != null) DeskShortcuts.viewer = mine
        onDispose { if (mine != null && DeskShortcuts.viewer === mine) DeskShortcuts.viewer = before }
    }
    LaunchedEffect(open) { if (open != null) runCatching { focus.requestFocus() } }
    val rows = DeskShortcuts.shown.filter { s -> search.isBlank() || s.text.contains(search.trim(), true) || DeskShortcuts.text(s).contains(search.trim(), true) }
    MotionSheet(stringResource(R.string.desk_shortcuts), onClose) {
        Column(Modifier.fillMaxWidth().onPreviewKeyEvent { take.value(it) }.wheelCapture(open != null) { pick.value(it) }.padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.desk_shortcuts_note), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
            SearchField(search, { search = it }, Modifier.fillMaxWidth().height(36.dp).testTag("keys-search"), hint = stringResource(R.string.keys_search))
            clash?.let { (action, chord) ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Am.Field).padding(10.dp).testTag("keys-clash"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Text(shortcutText(chord, ShortcutPlatform.mac) + ": " + stringResource(R.string.desk_shortcuts_conflict, DeskShortcuts.conflict(action, chord)?.text.orEmpty()), Modifier.weight(1f), color = Am.Accent, fontSize = 13.sp, lineHeight = 17.sp)
                    DialogPill(stringResource(R.string.template_replace), Modifier.testTag("keys-replace")) { DeskShortcuts.assign(action, listOf(chord)); clash = null }
                    DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { clash = null }
                }
            }
            Box(Modifier.size(1.dp).focusRequester(focus).focusable())
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 430.dp).testTag("keys-list"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for ((group, list) in rows.groupBy { it.group }) {
                    item(key = "g$group") { Text(stringResource(group), Modifier.padding(top = 10.dp, bottom = 4.dp), color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                    items(list.size, key = { list[it].name }) { i ->
                        val action = list[i]
                        val recording = open == action
                        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Text(action.text, Modifier.weight(1f), color = Am.OnDark, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (action in DeskShortcuts.custom) Text(stringResource(R.string.desk_shortcut_reset), Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { if (DeskShortcuts.conflict(action, action.defaults) == null) DeskShortcuts.reset(action) else action.defaults.firstOrNull()?.let { clash = action to it } }.padding(6.dp), color = Am.OnDarkDim, fontSize = 12.sp, maxLines = 1)
                            else if (DeskShortcuts.keys(action).isNotEmpty()) Text("×", Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.desk_shortcut_remove)) { DeskShortcuts.clear(action) }.padding(horizontal = 8.dp, vertical = 4.dp), color = Am.OnDarkDim, fontSize = 15.sp)
                            val keys = DeskShortcuts.keys(action).take(2).joinToString("   ") { shortcutText(it, ShortcutPlatform.mac) }
                            Text(if (recording) stringResource(R.string.desk_shortcuts_press) else keys.ifEmpty { "–" },
                                Modifier.widthIn(min = 120.dp).clip(RoundedCornerShape(8.dp)).background(if (recording) Am.Accent.copy(alpha = 0.35f) else Am.Field).clickable(role = Role.Button) { clash = null; open = if (recording) null else action }.padding(horizontal = 10.dp, vertical = 7.dp).testTag("key-${action.name}"),
                                color = Am.OnDark, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            DialogPill(stringResource(R.string.desk_shortcuts_reset_all), Modifier.fillMaxWidth(), primary = false, editor = true, enabled = DeskShortcuts.custom.isNotEmpty()) { DeskShortcuts.resetAll() }
        }
    }
}
