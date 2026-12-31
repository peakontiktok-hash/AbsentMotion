package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import app.absentmotion.ui.editor.DeskTip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.editor.LayerPoints
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectParam
import app.absentmotion.model.Layer
import app.absentmotion.model.MAX_PINS
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.PuppetBend
import app.absentmotion.model.PuppetPin
import app.absentmotion.model.PuppetMode
import app.absentmotion.model.PuppetField
import app.absentmotion.model.puppetField
import app.absentmotion.model.puppetFields
import app.absentmotion.model.puppetRigid
import app.absentmotion.model.moves
import app.absentmotion.model.addEffect
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.formatFloats
import app.absentmotion.model.puppetFalloff
import app.absentmotion.model.allPuppetPins
import app.absentmotion.model.puppetPins
import app.absentmotion.model.renderPuppetPins
import app.absentmotion.model.puppetOffset
import app.absentmotion.model.puppetNumber
import app.absentmotion.model.puppetMeshSource
import app.absentmotion.model.withPuppetPin
import app.absentmotion.model.valueAt
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import app.absentmotion.model.withoutPuppetPin
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.HoldName

internal const val TEXT_PATH_ID = "absent.textpath"
internal const val PUPPET_ID = "absent.puppet"

private fun XmlNode.point(param: EffectParam, t: Float): Pt =
    (effectProperty(param.id)?.valueAt(t) ?: param.missingDefault).split(',').map { it.trim().finiteFloat() ?: 0f }.let { Pt(it.getOrElse(0) { 0f }, it.getOrElse(1) { 0f }) }

private fun XmlNode.number(param: EffectParam, t: Float): Float = (effectProperty(param.id)?.valueAt(t) ?: param.missingDefault).finiteFloat() ?: 0f

internal fun arcGuide(a: Pt, b: Pt, c: Pt, d: Pt, steps: Int = 48): List<Pt> = List(steps + 1) { i ->
    val t = i.toFloat() / steps
    val u = 1 - t
    Pt(u * u * u * a.x + 3 * u * u * t * b.x + 3 * u * t * t * c.x + t * t * t * d.x, u * u * u * a.y + 3 * u * u * t * b.y + 3 * u * t * t * c.y + t * t * t * d.y)
}

internal fun circleGuide(c: Pt, r: Float, steps: Int = 72): List<Pt> = List(steps + 1) { i ->
    val angle = 2 * Math.PI * i / steps
    Pt(c.x + r * kotlin.math.cos(angle).toFloat(), c.y + r * kotlin.math.sin(angle).toFloat())
}

internal fun textPathPoints(state: EditorState, layer: Layer, index: Int, instance: XmlNode, definition: EffectDefinition, active: EffectParam?, select: (EffectParam) -> Unit): LayerPoints? {
    fun param(id: String) = definition.params.firstOrNull { it.id == id }
    fun setPoint(p: EffectParam, to: Pt) = state.editSelected("effect-$index-${p.id}") { current ->
        current.withEffect(index) { it.withEffectProperty(p.id, p.type, formatFloats(floatArrayOf(to.x.coerceIn(p.min, p.max), to.y.coerceIn(p.min, p.max))), current.t, current.snap) }
    }
    val arc = listOf("start", "control1", "control2", "end").mapNotNull(::param).filter { definition.shown(it, instance, layer.t) }
    if (arc.size == 4) {
        val (a, b, c, d) = arc.map { instance.point(it, layer.t) }
        return LayerPoints(listOf(a, b, c, d), arc.indexOf(active), lines = listOf(0 to 1, 3 to 2), guide = arcGuide(a, b, c, d), pick = { select(arc[it]) }) { i, to -> setPoint(arc[i], to) }
    }
    val center = param("center")?.takeIf { definition.shown(it, instance, layer.t) } ?: return null
    val radius = param("radius") ?: return null
    val c = instance.point(center, layer.t)
    val r = kotlin.math.abs(instance.number(radius, layer.t))
    val chosen = when (active) { center -> 0; radius -> 1; else -> -1 }
    return LayerPoints(listOf(c, Pt(c.x, c.y - r)), chosen, lines = listOf(0 to 1), guide = circleGuide(c, r), pick = { select(if (it == 0) center else radius) }) { i, to ->
        if (i == 0) setPoint(center, to)
        else state.editSelected("effect-$index-radius") { current ->
            val now = current.effects.getOrNull(index)?.point(center, current.t) ?: c
            val value = to.distanceTo(now).coerceIn(radius.min, radius.max)
            current.withEffect(index) { it.withEffectProperty(radius.id, radius.type, formatFloats(floatArrayOf(value)), current.t, current.snap) }
        }
    }
}

internal fun Scene.missesPathBelow(layer: Layer, instance: XmlNode): Boolean {
    if ((instance.effectProperty("shape")?.valueAt(layer.t)?.finiteFloat() ?: 0f).roundToInt() != 2) return false
    val list = layers
    val index = list.indexOfFirst { it.id == layer.id }
    if (index < 0) return false
    val pinned = layer.node["pathLayer"]?.toLongOrNull()?.takeIf { it != layer.id }?.let { id -> list.firstOrNull { it.id == id } }
    val below = pinned ?: list.getOrNull(index - 1)
    return below == null || below.kind in setOf("nullobj", "camera", "audio")
}

@Composable
internal fun TextPathHint(state: EditorState, layer: Layer, instance: XmlNode) {
    if (!state.scene.missesPathBelow(layer, instance)) return
    Text(stringResource(R.string.textpath_nothing_below), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp)
}

internal fun EditorState.movePin(index: Int, pin: PuppetPin, to: Pt, key: Any?, rest: Boolean = false) = editSelected(key) { current ->
    current.withEffect(index) { it.withEffectProperty(if (rest) pin.restName else pin.name, "vec2", formatFloats(floatArrayOf(to.x, to.y)), current.t, current.snap) }
}

internal fun pinModeName(mode: Int, rigid: Boolean): Int = when (mode) {
    PuppetMode.POSITION -> R.string.puppet_position
    PuppetMode.ADVANCED -> if (rigid) R.string.puppet_advanced else R.string.puppet_bend
    PuppetMode.BEND -> R.string.puppet_bend
    PuppetMode.STARCH -> R.string.puppet_starch
    PuppetMode.OVERLAP -> R.string.puppet_overlap
    else -> R.string.puppet_stiff
}

internal fun pinFieldName(field: String): Int = when (field) {
    "rotation" -> R.string.puppet_rotation
    "scale" -> R.string.puppet_scale
    "amount" -> R.string.puppet_amount
    "front" -> R.string.puppet_front
    else -> R.string.puppet_extent
}

internal fun pinParam(field: PuppetField, number: Int, label: String): EffectParam =
    EffectParam(field.property + number, label, field.kind, field.default, field.min, field.max, field.step, percent = field.percent)

internal val Layer.pinnable: Boolean get() = !locked && kind !in setOf("nullobj", "camera", "light", "audio", "model")

internal fun EditorState.openPuppetPins(): Boolean {
    val layer = (selected ?: scene.layers.lastOrNull { it.pinnable && it.activeAt(sampleMs) })?.takeIf { it.pinnable } ?: return false
    val definition = engine.effects.value.find(PUPPET_ID)?.takeIf { it.available } ?: return false
    playing = false
    val pinned = layer.effects.indexOfLast { it["id"] == PUPPET_ID && it["hidden"] != "true" }
    val index = if (pinned >= 0) pinned else layer.effects.size
    if (pinned < 0) edit { s -> s.update(layer.id) { it.addEffect(definition.instance().let { effect -> effect.copy(children = effect.children.map { p -> when (p["name"]) { "style" -> p.with("value", "1"); "density" -> p.with("value", "36"); else -> p } }) }) } }
    if (selectedId != layer.id) selectedId = layer.id
    effectIndex = index
    pinsWanted = pinned < 0 || layer.effects[pinned].allPuppetPins(layer.t).isEmpty()
    panel = app.absentmotion.editor.EditorPanel.Effects
    addOpen = false
    return true
}

internal class PuppetSpots(private val state: EditorState, private val layerId: Long, private val index: Int, private val scope: CoroutineScope) {
    var spots by mutableStateOf<Map<Int, Pt>>(emptyMap())

    suspend fun ask(kind: String, at: Pt, timeMs: Int = state.timeMs): Pt? =
        state.engine.propertyNumbers(layerId, index, "@puppet.$kind:${at.x},${at.y}", timeMs)?.takeIf { it.size >= 2 }?.let { Pt(it[0], it[1]) }

    fun rest(at: Pt, then: (Pt) -> Unit) { scope.launch { ask("rest", at)?.let(then) } }
}

@Composable
internal fun rememberPuppetSpots(state: EditorState, layerId: Long, index: Int, on: Boolean): PuppetSpots {
    val scope = rememberCoroutineScope()
    val held = remember(layerId, index) { PuppetSpots(state, layerId, index, scope) }
    LaunchedEffect(held, on) {
        held.spots = emptyMap()
        if (on) snapshotFlow { state.selected?.takeIf { it.id == layerId } to state.timeMs }.collectLatest { (layer, timeMs) ->
            val t = layer?.at(timeMs, state.scene.fps)?.t ?: return@collectLatest
            val effect = layer.effects.getOrNull(index) ?: return@collectLatest
            held.spots = effect.renderPuppetPins(t, timeMs).filter { effect.puppetRigid(t) && !it.moves(true) }
                .mapNotNull { pin -> held.ask("spot", pin.rest, timeMs)?.let { pin.number to it } }.toMap()
        }
    }
    return held
}

internal fun puppetPoints(state: EditorState, layer: Layer, index: Int, instance: XmlNode, pin: String?, adding: Boolean, spots: PuppetSpots, onPin: (String?) -> Unit,
                          onFull: () -> Unit): LayerPoints {
    val t = layer.at(state.timeMs, state.scene.fps).t
    val rigid = instance.puppetRigid(t)
    val pins = instance.renderPuppetPins(t, state.timeMs).map { p -> if (rigid && !p.moves(true)) p.copy(at = spots.spots[p.number] ?: p.rest) else p }
    val mesh = instance.puppetNumber("density", t, 0f, 0f, 48f) > 0 || instance.puppetNumber("expansion", t, 0f, 0f, 500f) > 0 || pins.any { it.mode != 0 }
    val held = pins.filter { it.moves(true) || it.mode == PuppetMode.STIFF }
    val source: (Pt) -> Pt = if (rigid) { at -> puppetMeshSource(held, 1f, at) } else if (mesh) { at -> puppetMeshSource(pins, instance.puppetFalloff(t), at) }
        else PuppetBend(pins, instance.puppetFalloff(t))::source
    val add: ((Pt) -> Unit)? = if (!adding) null else { at ->
        if (instance.allPuppetPins(layer.t).size >= MAX_PINS) onFull()
        else {
            fun place(rest: Pt) {
                var made: String? = null
                state.editSelected { current ->
                    current.withEffect(index) { effect ->
                        val added = effect.withPuppetPin(at, rest)
                        val p = added.puppetPins(current.t).last()
                        made = p.name
                        val base = at - added.puppetOffset(p, t, state.timeMs)
                        added.withEffectProperty(p.name, "vec2", formatFloats(floatArrayOf(base.x, base.y)), current.t, current.snap)
                    }
                }
                onPin(made)
            }
            if (rigid) spots.rest(at) { rest -> if (state.selectedId == layer.id) place(rest) } else place(source(at))
        }
    }
    return LayerPoints(pins.map { it.at }, pins.indexOfFirst { it.name == pin }, pick = { onPin(pins[it].name) }, tap = add, source = source, alone = rigid) { i, to ->
        pins.getOrNull(i)?.takeIf { it.moves(rigid) }?.let { p ->
            val offset = instance.puppetOffset(p, t, state.timeMs)
            state.movePin(index, p, to - offset, "puppet-$index-${p.name}")
        }
    }
}

@Composable
internal fun PuppetSection(state: EditorState, layer: Layer, index: Int, instance: XmlNode, pin: String?, field: String, onField: (String) -> Unit, adding: Boolean, onPin: (String?) -> Unit, onAdding: (Boolean) -> Unit) {
    val all = instance.allPuppetPins(layer.t)
    val rigid = instance.puppetRigid(layer.t)
    val shown = if (rigid) null else instance.renderPuppetPins(layer.t, 0).associate { it.number to it.mode }
    val pins = all.take(MAX_PINS).filter { shown == null || it.number in shown }.map { if (shown == null) it else it.copy(mode = shown.getValue(it.number)) }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).fillMaxHeight().clip(PanelShape).background(if (adding) PanelDark else Am.Button).toggleable(adding, role = Role.Switch, onValueChange = onAdding), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PanelIcon(PanelIcons.Pin, if (adding) Am.Accent else Am.OnDark, size = 18.dp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.puppet_add_pins), color = if (adding) Am.Accent else Am.OnDark, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
    if (pins.isEmpty() || adding || rigid && pins.size < 3) Text(stringResource(if (rigid) R.string.puppet_steps else R.string.puppet_pins_hint), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp)
    if (all.size > MAX_PINS) Text(stringResource(R.string.puppet_pins_full, "$MAX_PINS"), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp)
    for (p in pins) {
        val chosen = p.name == pin
        fun keypad(which: Int) {
            onPin(p.name)
            val spot = if (p.moves(rigid)) p.at else p.rest
            state.keypad = KeypadRequest(listOf(KeypadField("X", spot.x), KeypadField("Y", spot.y)), which) { v -> state.movePin(index, p, Pt(v[0], v[1]), null, rest = rigid && !p.moves(true)) }
        }
        val label = stringResource(R.string.puppet_pin_name, "${p.number}")
        val spot = if (rigid && !p.moves(true)) p.rest else p.at
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 3.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            PropertyLabel(label, chosen, true, Modifier.width(75.dp).fillMaxHeight()) { onPin(if (chosen) null else p.name) }
            Spacer(Modifier.width(4.dp))
            ValueBox(formatFixed(spot.x, 1), false, chosen, Modifier.weight(1f).fillMaxHeight(), 5.5f, true, { onPin(p.name) }) { keypad(0) }
            Spacer(Modifier.width(3.dp))
            ValueBox(formatFixed(spot.y, 1), false, chosen, Modifier.weight(1f).fillMaxHeight(), 5.5f, true, { onPin(p.name) }) { keypad(1) }
            Box(Modifier.size(48.dp).clickable { state.movePin(index, p, p.rest, null) }, contentAlignment = Alignment.Center) {
                DeskTip("$label, ${stringResource(R.string.puppet_reset_pin)}") { Icon(ChromeIcons.Undo, "$label, ${stringResource(R.string.puppet_reset_pin)}", Modifier.size(20.dp), tint = Am.OnDark) }
                HoldName(stringResource(R.string.audiofx_reset))
            }
            Box(Modifier.size(48.dp).clickable {
                if (chosen) onPin(null)
                state.editSelected { current -> current.withEffect(index) { it.withoutPuppetPin(p.number) } }
            }, contentAlignment = Alignment.Center) {
                DeskTip("$label, ${stringResource(R.string.puppet_delete_pin)}") { Icon(ChromeIcons.Trash, "$label, ${stringResource(R.string.puppet_delete_pin)}", Modifier.size(20.dp), tint = Am.OnDark) }
                HoldName(stringResource(R.string.puppet_delete_pin))
            }
        }
        if (chosen) {
            Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!rigid) Text(stringResource(R.string.puppet_mode), Modifier.width(75.dp), color = Am.OnDark, fontSize = 12.sp)
                (if (rigid) PuppetMode.rigid else PuppetMode.smooth).forEach { mode ->
                    val label = stringResource(pinModeName(mode, rigid))
                    Box(Modifier.weight(1f).fillMaxHeight().padding(2.dp).clip(PanelShape).background(if (p.mode == mode) PanelDark else Am.Button).clickable {
                        state.editSelected { current -> current.withEffect(index) {
                            it.withEffectProperty("pinMode${p.number}", "float", "$mode", current.t, current.snap)
                        } }
                        onField("position")
                    }, contentAlignment = Alignment.Center) {
                        if (rigid) Text(label, color = if (p.mode == mode) Am.Accent else Am.OnDark, maxLines = 1, softWrap = false, autoSize = app.absentmotion.ui.theme.WholeWords(8f, 12f))
                        else Text(label, color = if (p.mode == mode) Am.Accent else Am.OnDark, fontSize = 12.sp)
                    }
                }
            }
            val open = instance.puppetField(p.number, field, layer.t)?.name
            puppetFields(p.mode).forEach { f ->
                val param = pinParam(f, p.number, stringResource(pinFieldName(f.name)))
                val raw = instance.effectProperty(param.id)?.valueAt(layer.t) ?: param.default
                EffectNumbers(state, param, raw, true, open == f.name, { onField(f.name) }) { value, gesture ->
                    onField(f.name)
                    state.editSelected(if (gesture) "puppet-$index-${param.id}" else null) { current ->
                        current.withEffect(index) { it.withEffectProperty(param.id, "float", value, current.t, current.snap) }
                    }
                }
            }
            if (!rigid || p.moves(true)) SwayRow(state, layer, index, instance, p.number)
        }
    }
}

@Composable
private fun SwayRow(state: EditorState, layer: Layer, index: Int, instance: XmlNode, number: Int) {
    val swayName = "swayPin$number"
    val sway = (instance.effectProperty(swayName)?.valueAt(layer.t)?.finiteFloat() ?: 0f) >= 0.5f
    Row(Modifier.fillMaxWidth().height(48.dp).toggleable(sway, role = Role.Switch) { enabled ->
        state.editSelected { current -> current.withEffect(index) {
            it.withEffectProperty(swayName, "float", if (enabled) "1" else "0", current.t, current.snap)
        } }
    }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.puppet_sway_pin), color = if (sway) Am.Accent else Am.OnDark, fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        Text(stringResource(if (sway) R.string.puppet_sway_on else R.string.puppet_sway_off), color = if (sway) Am.Accent else Am.Caption, fontSize = 13.sp)
    }
}

@Composable
internal fun rememberPinsFull(): () -> Unit {
    val context = LocalContext.current
    val message = stringResource(R.string.puppet_pins_full, "$MAX_PINS")
    return { android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show() }
}
