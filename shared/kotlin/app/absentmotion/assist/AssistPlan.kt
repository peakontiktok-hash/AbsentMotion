package app.absentmotion.assist

import app.absentmotion.editor.adjustmentSheet
import app.absentmotion.editor.cameraZoom
import app.absentmotion.editor.isLamp
import app.absentmotion.editor.lampSheet
import app.absentmotion.editor.withSplits
import app.absentmotion.editor.unparentChildrenOf
import app.absentmotion.editor.seesDepth
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectParam
import app.absentmotion.model.Animations
import app.absentmotion.model.CameraMove
import app.absentmotion.model.Easing
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.MotionSlot
import app.absentmotion.model.Overlays
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeDef
import app.absentmotion.model.TransitionKind
import app.absentmotion.model.XmlNode
import app.absentmotion.model.addEffect
import app.absentmotion.model.canAnimate
import app.absentmotion.model.cutBetween
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.formatColor
import app.absentmotion.model.formatFloats
import app.absentmotion.model.isKeyframed
import app.absentmotion.model.layerNode
import app.absentmotion.model.trimmedTo
import app.absentmotion.model.withAnimation
import app.absentmotion.model.withBlend
import app.absentmotion.model.withCameraMove
import app.absentmotion.model.withContent
import app.absentmotion.model.withKeyframes
import app.absentmotion.model.withTransition
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal const val TEXT_UNIT = 3f

private const val ASSIST_TEXT = 400
private const val ASSIST_LAYERS = 2000

class AssistResult(val scene: Scene, val done: Int, val skipped: List<AssistStep>, val made: List<Long>)

class AssistHands(private val effects: EffectCatalog, private val shapes: List<ShapeDef>, private val filter: AssistFilter? = null) {
    fun effect(id: String): EffectDefinition? = effects.find(if (id.contains('.')) id else "absent.$id")?.takeIf { it.available }

    fun run(scene: Scene, steps: List<AssistStep>, selected: Set<Long> = emptySet(), atMs: Int = 0): AssistResult {
        val work = Work(scene, selected, atMs)
        val skipped = ArrayList<AssistStep>()
        var done = 0
        for (step in steps.take(ASSIST_STEPS)) {
            val before = work.scene
            val ok = runCatching { work.step(step) }.getOrDefault(false)
            if (ok) done++ else { work.scene = before; skipped += step }
        }
        return AssistResult(work.scene, done, skipped, work.made.filter { work.scene.layer(it) != null })
    }

    private inner class Work(var scene: Scene, val selected: Set<Long>, val atMs: Int) {
        val made = ArrayList<Long>()
        val named = HashMap<String, Long>()
        val w get() = scene.width.toFloat()
        val h get() = scene.height.toFloat()
        val short get() = min(w, h)

        fun step(s: AssistStep): Boolean {
            val j = s.json
            when (s.kind) {
                "text" -> add(text(j), j)
                "shape" -> add(shape(j) ?: return false, j)
                "background" -> add(background(j), j, bottom = true)
                "overlay" -> add(overlay(j) ?: return false, j)
                "adjust" -> add(adjust(j), j)
                "camera" -> return camera(j)
                "length" -> scene = Scene(scene.node.with("totalTime", "${(number(j, "seconds", 1f, 3600f) ?: return false).times(1000).roundToInt()}"))
                "marker" -> { val t = ((number(j, "at", 0f, 3600f) ?: return false) * 1000).roundToInt(); scene = scene.withBookmarks(listOf(t)) }
                "color" -> scene = Scene(scene.node.with("bgcolor", formatColor(AssistWords.color(j.optString("color")) ?: return false)))
                "effect" -> {
                    val definition = effect(s.id) ?: return false
                    return each(s.on, { it.kind !in NoEffects }) { it.addEffect(tuned(definition, j.optJSONObject("values"), it.endTime - it.startTime)) }
                }
                "tune" -> {
                    val definition = effect(s.id) ?: return false
                    val targets = targets(s.on).filter { l -> l.effects.any { it["id"] == definition.id } }
                    return each(targets) { l ->
                        val at = l.node.children.indexOfLast { it.name == "effect" && it["id"] == definition.id }
                        l.copy(node = l.node.copy(children = l.node.children.mapIndexed { i, c -> if (i == at) tuned(definition, j.optJSONObject("values"), c) else c }))
                    }
                }
                "split" -> {
                    val times = j.optJSONArray("at")?.let { a -> List(min(a.length(), 100)) { (a.opt(it) as? Number)?.toFloat() } } ?: listOf(number(j, "at", 0f, 3600f))
                    val whole = targets(s.on).map { it.id to (it.startTime to it.endTime) }
                    var any = false
                    val pieces = HashSet<Long>()
                    for (t in times.filterNotNull().filter { it.isFinite() }.sorted()) {
                        val ms = (t * 1000).roundToInt()
                        val frame = scene.frameAt(ms)
                        val spans = whole.map { it.second }
                        val known = scene.layers.mapTo(HashSet()) { it.id }
                        val ids = scene.layers.filter { l -> (whole.any { it.first == l.id } || l.id in pieces) && !l.locked && spans.any { l.startTime >= it.first - 1 && l.endTime <= it.second + 1 } && scene.frameStart(frame) in l.startTime + 1 until l.endTime }.map { it.id }
                        val next = scene.withSplits(ids, frame, scene.frameStart(frame)) ?: continue
                        scene = next
                        next.layers.map { it.id }.filter { it !in known }.let { pieces += it; made += it }
                        any = true
                    }
                    return any
                }
                "light" -> {
                    val lamp = effect("lamp") ?: return false
                    val first = scene.layers.none(::isLamp)
                    val kind = when (j.optString("kind")) { "sun" -> 1; "spot" -> 2; "area" -> 3; else -> 0 }
                    val values = JSONObject().put("kind", kind).put("light", "${number(j, "x", -2f, 3f) ?: 0.3f},${number(j, "y", -2f, 3f) ?: 0.25f}")
                    if (!first) values.put("ambient", 1).put("ambientColor", "#ffffff")
                    for ((from, to) in listOf("z" to "height", "power" to "power", "size" to "reach", "soft" to "wide", "cone" to "cone", "ambient" to "ambient", "shadow" to "shadow", "glow" to "glow", "relief" to "relief")) number(j, from, -20f, 200f)?.let { values.put(to, it) }
                    AssistWords.color(j.optString("color"))?.let { values.put("lightColor", formatColor(it)) }
                    add(Layer(lampSheet(attrs(j, "Light", whole = true), scene.width, scene.height, tuned(lamp, values, scene.totalTime))), JSONObject().put("as", j.optString("as")))
                }
                "uneffect" -> {
                    val id = effect(s.id)?.id ?: return false
                    val targets = targets(s.on).filter { l -> l.effects.any { it["id"] == id } }
                    return each(targets) { l -> l.copy(node = l.node.copy(children = l.node.children.filterNot { it.name == "effect" && it["id"] == id && it["gen"] == null })) }
                }
                "animate" -> {
                    val slot = when (j.optString("slot", "in")) { "out" -> MotionSlot.Out; "loop" -> MotionSlot.Loop; else -> MotionSlot.In }
                    val ms = ((number(j, "seconds", 0.05f, 10f) ?: if (slot == MotionSlot.Loop) 2f else 0.7f) * 1000).roundToInt()
                    if (if (slot == MotionSlot.Loop) Animations.loop(s.id, ms, h) == null else Animations.find(s.id) == null) return false
                    val targets = targets(s.on).filter { it.canAnimate && (!s.id.startsWith("text-") || it.kind == "text") }
                    for (l in targets) scene = scene.withAnimation(l.id, slot, s.id, ms)
                    return targets.isNotEmpty()
                }
                "transition" -> {
                    val kind = TransitionKind.entries.firstOrNull { it.id == s.id } ?: return false
                    val ms = ((number(j, "seconds", 0.05f, 5f) ?: 0.5f) * 1000).roundToInt()
                    val chosen = targets(s.on).let { if (it.size > 1) it else scene.layers.filter { l -> l.canAnimate && l.mediaFill != null } }.sortedBy { it.startTime }
                    var any = false
                    val near = 2000 / scene.fps.coerceAtLeast(1)
                    for ((a, b) in chosen.zipWithNext()) {
                        val first = scene.layer(a.id) ?: continue
                        val second = scene.layer(b.id) ?: continue
                        if (second.startTime > first.endTime + near || scene.cutBetween(a.id, b.id) == null) continue
                        scene = scene.withTransition(a.id, b.id, kind, ms).scene
                        any = true
                    }
                    return any
                }
                "remove" -> {
                    val ids = targets(s.on).filterNot { it.locked }.map { it.id }.toSet()
                    if (ids.isEmpty()) return false
                    scene = ids.fold(scene.unparentChildrenOf(ids)) { acc, id -> acc.remove(id) }
                }
                "set" -> return each(s.on, { !it.locked }) { change(it, j) }
                "key" -> return keys(s, j)
                else -> return false
            }
            return true
        }

        fun targets(on: String): List<Layer> {
            val all = scene.layers
            return when (on.lowercase()) {
                "selected" -> all.filter { it.id in selected }.ifEmpty { made.lastOrNull()?.let(scene::layer)?.let(::listOf) ?: all.singleOrNull()?.let(::listOf).orEmpty() }
                "last" -> listOfNotNull(made.lastOrNull()?.let(scene::layer) ?: all.lastOrNull())
                "all" -> all
                "made" -> made.mapNotNull(scene::layer)
                "texts" -> all.filter { it.kind == "text" }
                "media" -> all.filter { it.mediaFill != null }
                "videos" -> all.filter { it.mediaFill?.video == true }
                else -> {
                    val number = on.removePrefix("#").toLongOrNull()
                    number?.let(scene::layer)?.let { return listOf(it) }
                    named[on.lowercase()]?.let(scene::layer)?.let { return listOf(it) }
                    all.filter { it.label.equals(on, true) }.take(1)
                }
            }.filterNot { it.locked }
        }

        fun each(on: String, fits: (Layer) -> Boolean, change: (Layer) -> Layer): Boolean = each(targets(on).filter(fits), change)

        fun each(targets: List<Layer>, change: (Layer) -> Layer): Boolean {
            for (l in targets) scene = scene.update(l.id, change = change)
            return targets.isNotEmpty()
        }

        fun add(layer: Layer, j: JSONObject, bottom: Boolean = false) {
            require(scene.layers.size < ASSIST_LAYERS)
            val known = scene.layers.mapTo(HashSet()) { it.id }
            scene = scene.add(layer)
            val id = scene.layers.first { it.id !in known }.id
            if (bottom) scene = scene.reorder(id, 0)
            made += id
            j.optString("as").takeIf { it.isNotBlank() }?.let { named[it.lowercase()] = id }
            j.optString("blend").takeIf { it in Blends && it != "normal" }?.let { b -> scene = scene.update(id) { it.withBlend(b) } }
            for (slot in MotionSlot.entries) j.optString(slot.xml).takeIf { it.isNotBlank() }?.let { motion ->
                val fallback = if (slot == MotionSlot.Loop) 2f else if (slot == MotionSlot.In) 0.8f else 0.5f
                val ms = ((number(j, "${slot.xml}_seconds", 0.05f, 10f) ?: fallback) * 1000).roundToInt()
                if (if (slot == MotionSlot.Loop) Animations.loop(motion, ms, h) != null else Animations.find(motion) != null) scene = scene.withAnimation(id, slot, motion, ms)
            }
            j.optJSONArray("effects")?.let { list ->
                for (i in 0 until min(list.length(), 12)) {
                    val one = list.optJSONObject(i) ?: continue
                    val definition = effect(one.optString("id")) ?: continue
                    scene = scene.update(id) { it.addEffect(tuned(definition, one.optJSONObject("values"), it.endTime - it.startTime)) }
                }
            }
        }

        fun attrs(j: JSONObject, name: String, whole: Boolean = false): LinkedHashMap<String, String> {
            val total = scene.totalTime.takeIf { it > 0 } ?: 5000
            val start = number(j, "start", 0f, 3600f)?.let { (it * 1000).roundToInt() } ?: if (whole) 0 else atMs.coerceIn(0, max(0, total - 200))
            val wanted = number(j, "end", 0f, 3600f)?.let { (it * 1000).roundToInt() } ?: number(j, "length", 0.05f, 3600f)?.let { start + (it * 1000).roundToInt() } ?: total
            val first = scene.frameAt(start)
            val last = scene.frameAt(max(wanted, start + 1) - 1)
            return linkedMapOf("id" to "${scene.freeLayerId()}", "label" to clean(j.optString("name").ifBlank { name }, 60), "startTime" to "${scene.frameStart(first)}", "endTime" to "${scene.frameEnd(max(first, last))}")
        }

        fun place(j: JSONObject, x: Float = 0.5f, y: Float = 0.5f) = XmlNode("transform", children = buildList {
            add(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf((number(j, "x", -2f, 3f) ?: x) * w, (number(j, "y", -2f, 3f) ?: y) * h, number(j, "z", -20000f, 20000f) ?: 0f)))))
            number(j, "rotation", -36000f, 36000f)?.let { add(XmlNode("rotation", mapOf("value" to formatFloats(floatArrayOf(-it))))) }
            number(j, "opacity", 0f, 1f)?.let { add(XmlNode("opacity", mapOf("value" to formatFloats(floatArrayOf(it))))) }
        })

        fun text(j: JSONObject): Layer {
            val words = clean(j.optString("text"), ASSIST_TEXT).ifBlank { "Text" }.let { if (j.optBoolean("upper")) it.uppercase(Locale.getDefault()) else it }
            val size = fitted(words, (number(j, "size", 0.01f, 1f) ?: 0.12f) * short, number(j, "wide", 0.5f, 1.2f) ?: 0.6f, number(j, "width", 0.1f, 1f) ?: 0.88f, number(j, "lines", 1f, 20f)?.toInt())
            val font = j.optString("font").takeIf { FontName.matches(it) } ?: "Roboto"
            val weight = (number(j, "weight", 100f, 900f) ?: 700f).roundToInt() / 100 * 100
            val node = XmlNode("text", attrs(j, words.replace('\n', ' ').take(24)) + linkedMapOf(
                "fillType" to "color", "mediaFillMode" to "fill", "size" to formatFloats(floatArrayOf(size / TEXT_UNIT)), "font" to "googlefonts?name=$font&weight=$weight",
                "wrapWidth" to "${((number(j, "width", 0.1f, 1f) ?: 0.88f) * w).roundToInt()}", "align" to (j.optString("align").takeIf { it in setOf("left", "right") } ?: "center"), "textMetrics" to "pixel",
            ), listOf(place(j)))
            return Layer(node).withFill("color", AssistWords.color(j.optString("color")) ?: WHITE).withContent(words)
        }

        fun fitted(words: String, size: Float, wide: Float, share: Float, most: Int? = null): Float {
            val room = share * w
            val longest = words.split(Regex("\\s+")).maxOfOrNull { it.length } ?: 1
            var out = min(size, room / (longest.coerceAtLeast(1) * wide))
            repeat(30) {
                val lines = words.split('\n').sumOf { line -> Math.ceil((line.length * wide * out / room).toDouble()).toInt().coerceAtLeast(1) }
                if (lines * out * 1.25f <= h * 0.8f && (most == null || lines <= most && words.length * wide * out <= room * most * 0.94f)) return out
                out *= 0.9f
            }
            return out
        }

        fun shape(j: JSONObject): Layer? {
            val wanted = j.optString("shape").ifBlank { "Rectangle" }
            val def = shapes.firstOrNull { it.name.equals(wanted, true) } ?: shapes.firstOrNull { it.name.contains(wanted, true) } ?: return null
            val fill = formatColor(AssistWords.color(j.optString("color")) ?: WHITE)
            val attrs = attrs(j, def.name).apply { put("fillType", def.fillType); put("mediaFillMode", "fill") }
            if (def.id.isNotEmpty()) attrs["s"] = def.id
            if (def.outline.isNotEmpty()) attrs["outlineShape"] = def.outline
            var layer = Layer(XmlNode("shape", attrs, listOf(place(j), XmlNode("fillColor", mapOf("value" to fill))) +
                def.children.map { if (it.name == "path-stroke") it.withChild("color", XmlNode("color", mapOf("value" to fill))) else it }))
            val ww = number(j, "w", 0.001f, 4f)
            val hh = number(j, "h", 0.001f, 4f)
            val size = def.children.firstOrNull { it.name == "property" && it["name"] == "size" }?.get("value")?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }
            if (ww != null || hh != null) {
                val halfW = (ww?.times(w) ?: hh!!.times(h)) / 2f
                val halfH = (hh?.times(h) ?: ww!!.times(w)) / 2f
                layer = if (size != null && size.size == 2) layer.withProp("size", "vec2", halfW, halfH) else layer.withTransform("scale", halfW / 100f, halfH / 100f)
            }
            return layer
        }

        fun sheet(attrs: Map<String, String>, fill: Int) = Layer(XmlNode("shape", attrs + mapOf("fillType" to "color", "s" to ".rect"), listOf(
            XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(w / 2, h / 2, 0f)))))),
            XmlNode("fillColor", mapOf("value" to formatColor(fill))),
            XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to formatFloats(floatArrayOf(w / 2, h / 2)))),
        )))

        fun background(j: JSONObject): Layer {
            val list = j.optJSONArray("colors")
            val colors = List(min(list?.length() ?: 0, 4)) { AssistWords.color(list?.optString(it).orEmpty()) }.filterNotNull().ifEmpty { listOf(0xFF101018.toInt(), 0xFF3B2A78.toInt()) }
            fun c(i: Int) = formatColor(colors[i % colors.size])
            val base = sheet(attrs(j, "Background", whole = true), colors[0])
            fun Layer.fx(id: String, vararg values: Pair<String, Any>): Layer = effect(id)?.let { addEffect(tuned(it, JSONObject(values.toMap()), endTime - startTime)) } ?: this
            fun move(from: Any, to: Any) = JSONObject().put("from", from).put("to", to)
            val seconds = (base.endTime - base.startTime) / 1000f
            return when (j.optString("kind")) {
                "gradient" -> base.fx("gradientoverlay", "color1" to c(0), "color2" to c(1), "opacity" to 1, "angle" to move(70, 70 + seconds * 9))
                "four" -> base.fx("fourcolor", "color1" to c(0), "color2" to c(1), "color3" to c(2), "color4" to c(3), "opacity" to 1, "falloff" to 1,
                    "point1" to move("${-w * 0.4f},${-h * 0.4f}", "${w * 0.1f},${-h * 0.45f}"), "point2" to move("${w * 0.4f},${-h * 0.4f}", "${w * 0.45f},${h * 0.2f}"),
                    "point3" to move("${w * 0.4f},${h * 0.4f}", "${-w * 0.1f},${h * 0.45f}"), "point4" to move("${-w * 0.4f},${h * 0.4f}", "${-w * 0.45f},${-h * 0.1f}"))
                "blobs" -> base.fx("metaballs", "color1" to c(1), "color2" to c(2), "count" to 7, "radius" to 0.24, "speed" to 0.7).fx("blur", "strength" to short * 0.02f)
                "stars" -> base.fx("gradientoverlay", "color1" to c(0), "color2" to c(1), "opacity" to 1).fx("simplestarfield")
                "smoke" -> base.fx("turbulence", "scale" to 3.2, "octaves" to 4, "evolution" to move(0, seconds * 0.5), "offset" to move("0,0", "${w * 0.35f},${-h * 0.1f}")).fx("gradientmap", "color1" to c(0), "color2" to c(1), "color3" to c(2))
                "rays" -> base.fx("radialrays", "count" to 14, "color" to c(1), "angle" to move(0, seconds * 12))
                "stripes" -> base.fx("stripes", "count" to 9, "color" to c(1), "angle" to 45, "phase" to move(0, seconds * 0.35))
                "grid" -> base.fx("grid", "count" to 14, "width" to 0.035, "color" to c(1), "offset" to move("0,0", "${short * 0.05f * seconds},${short * 0.05f * seconds}")).fx("vignette", "strength" to 0.9)
                "dots" -> base.fx("gradientoverlay", "color1" to c(0), "color2" to c(1), "opacity" to 1, "angle" to move(20, 20 + seconds * 14)).fx("halftone", "cell" to short / 46f, "style" to 1, "ink" to c(1), "paper" to c(0))
                else -> base
            }
        }

        fun overlay(j: JSONObject): Layer? {
            val overlay = Overlays.find(j.optString("id")) ?: return null
            val layer = Layer(overlay.layerNode(attrs(j, overlay.id.replace('-', ' ').replaceFirstChar { it.uppercase() }, whole = true), scene.width, scene.height) { effects.find(it)?.instance() })
            return number(j, "opacity", 0f, 1f)?.let { layer.withTransform("opacity", it) } ?: layer
        }

        fun adjust(j: JSONObject): Layer {
            val sheet = Layer(adjustmentSheet(attrs(j, "Look", whole = true), scene.width, scene.height))
            return number(j, "opacity", 0f, 1f)?.let { sheet.withTransform("opacity", it) } ?: sheet
        }

        fun camera(j: JSONObject): Boolean {
            val move = CameraMove.entries.firstOrNull { it.id == j.optString("id") } ?: return false
            var id = scene.layers.firstOrNull { it.kind == "camera" && !it.hidden && !it.locked }?.id
            if (id == null) {
                val zoom = scene.cameraZoom
                fun value(name: String, v: Float) = XmlNode(name, mapOf("value" to formatFloats(floatArrayOf(v))))
                add(Layer(XmlNode("camera", attrs(JSONObject().put("name", "Camera"), "Camera", whole = true) + ("type" to "perspective"), listOf(
                    XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(w / 2f, h / 2f, -zoom)))))),
                    value("fov", 60f),
                    XmlNode("focus-blur", mapOf("enabled" to "false"), listOf(value("strength", 0.5f), value("depth-of-field", zoom / 10), value("distance", zoom))),
                    XmlNode("fog", mapOf("enabled" to "false"), listOf(XmlNode("color", mapOf("value" to "#ffffffff")), value("near-z", zoom), value("far-z", zoom * 2))),
                ))).let { if (j.optBoolean("depth")) it.seesDepth() else it }, JSONObject())
                id = made.last()
                if (j.optBoolean("depth")) scene = scene.withDepthOrder(true)
            }
            val from = ((number(j, "start", 0f, 3600f) ?: 0f) * 1000).roundToInt()
            val ms = ((number(j, "seconds", 0.5f, 10f) ?: min(10f, scene.totalTime / 1000f)) * 1000).roundToInt()
            scene = scene.withCameraMove(id, move, from, ms)
            return true
        }

        fun change(layer: Layer, j: JSONObject): Layer {
            var l = layer
            fun free(ref: PropRef) = l.element(ref)?.isKeyframed != true
            val x = number(j, "x", -5f, 6f)
            val y = number(j, "y", -5f, 6f)
            val z = number(j, "z", -20000f, 20000f)
            if ((x != null || y != null || z != null) && free(PropRef.Location)) l = l.withTransform("location", x?.times(w) ?: l.location[0], y?.times(h) ?: l.location[1], z ?: l.location.getOrElse(2) { 0f })
            number(j, "scale", 0f, 50f)?.let { if (free(PropRef.Scale)) l = l.withTransform("scale", it, it) }
            number(j, "rotation", -36000f, 36000f)?.let { if (free(PropRef.Rotation)) l = l.withRotation(it) }
            number(j, "opacity", 0f, 1f)?.let { if (free(PropRef.Opacity)) l = l.withTransform("opacity", it) }
            AssistWords.color(j.optString("color"))?.let { if ((l.kind == "text" || l.kind == "shape") && l.mediaFill == null && free(PropRef.FillColor)) l = l.withFill("color", it) }
            if (l.kind == "text" && j.has("text")) l = l.withContent(clean(j.optString("text"), ASSIST_TEXT))
            if (l.kind == "text") number(j, "size", 0.005f, 2f)?.let { l = l.copy(node = l.node.with("size", formatFloats(floatArrayOf(it * short)))) }
            if (l.kind == "text") j.optString("font").takeIf { FontName.matches(it) }?.let { l = l.copy(node = l.node.with("font", "googlefonts?name=$it&weight=${(number(j, "weight", 100f, 900f) ?: 400f).roundToInt() / 100 * 100}")) }
            j.optString("blend").takeIf { it in Blends }?.let { l = l.withBlend(it) }
            if (j.has("name")) l = l.withLabel(clean(j.optString("name"), 60))
            if (j.has("hidden")) l = l.withHidden(j.optBoolean("hidden"))
            val start = number(j, "start", 0f, 3600f)?.let { (it * 1000).roundToInt() }
            val end = number(j, "end", 0f, 3600f)?.let { (it * 1000).roundToInt() }
            if (start != null && end == null) l = scene.movedClip(l, start)
            if (end != null && end > (start ?: l.startTime) && l.mediaFill?.video != true && l.kind != "audio") l = l.trimmedTo(start ?: l.startTime, end)
            return l
        }

        fun keys(s: AssistStep, j: JSONObject): Boolean {
            val list = j.optJSONArray("keys") ?: return false
            val name = j.optString("prop")
            val ref = when (name) { "position" -> PropRef.Location; "scale" -> PropRef.Scale; "rotation" -> PropRef.Rotation; "opacity" -> PropRef.Opacity; else -> return false }
            val rows = List(min(list.length(), 200)) { list.optJSONArray(it) }.mapNotNull { row ->
                val t = (row?.opt(0) as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: return@mapNotNull null
                val v = List(row.length() - 1) { (row.opt(it + 1) as? Number)?.toFloat()?.takeIf { f -> f.isFinite() } ?: return@mapNotNull null }
                if (v.isEmpty()) null else t to v
            }.sortedBy { it.first }
            if (rows.isEmpty()) return false
            val ease = when (j.optString("ease")) { "linear" -> Easing.Linear; "out" -> Easing("cubicBezier", listOf(0.16f, 1f, 0.3f, 1f)); "in" -> Easing("cubicBezier", listOf(0.7f, 0f, 0.84f, 0f)); else -> Easing("cubicBezier", listOf(0.65f, 0f, 0.35f, 1f)) }.toString()
            return each(s.on, { it.kind != "audio" }) { l ->
                val spot = l.location
                val keyed = rows.mapNotNull { (t, v) ->
                    val at = (t * 1000f - l.startTime) / (l.endTime - l.startTime).coerceAtLeast(1)
                    if (at < -0.0005f || at > 1.0005f) null else Keyframe(at.coerceIn(0f, 1f), formatFloats(when (name) {
                        "position" -> floatArrayOf(v[0].coerceIn(-5f, 6f) * w, (v.getOrNull(1)?.coerceIn(-5f, 6f) ?: (spot[1] / h)) * h, v.getOrNull(2)?.coerceIn(-20000f, 20000f) ?: spot.getOrElse(2) { 0f })
                        "scale" -> floatArrayOf(v[0].coerceIn(0f, 50f), (v.getOrNull(1) ?: v[0]).coerceIn(0f, 50f))
                        "rotation" -> floatArrayOf(-v[0].coerceIn(-36000f, 36000f))
                        else -> floatArrayOf(v[0].coerceIn(0f, 1f))
                    }), ease)
                }.distinctBy { (it.t * 10000).roundToInt() }
                if (keyed.isEmpty()) l else l.withElement(ref, (l.element(ref) ?: XmlNode(ref.name)).withKeyframes(keyed))
            }
        }
    }

    private fun clean(text: String, limit: Int): String {
        val tidy = AssistFilter.tidy(text).trim().take(limit)
        return filter?.check(tidy)?.text ?: tidy
    }

    fun tuned(definition: EffectDefinition, values: JSONObject?, lengthMs: Int): XmlNode = tuned(definition, values, definition.instance())

    fun tuned(definition: EffectDefinition, values: JSONObject?, from: XmlNode): XmlNode {
        var node = from
        val force = (values?.opt("*") as? Number)?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(0.1f, 4f)
        if (force != null) definition.params.firstOrNull { it.id in Strength && it.kind == "float" }?.let { p ->
            val now = p.default.toFloatOrNull()?.takeIf { it != 0f }
            if (now != null) node.effectProperty(p.id)?.let { old -> node = node.copy(children = node.children.map { if (it === old) old.with("value", formatFloats(floatArrayOf((now * force).coerceIn(p.min, p.max)))) else it }) }
        }
        for (key in values?.keys()?.asSequence()?.toList().orEmpty().take(60)) {
            val param = definition.params.firstOrNull { it.id == key } ?: continue
            val value = values!!.opt(key)
            val property = node.effectProperty(key) ?: continue
            val next = if (value is JSONObject) {
                val a = value(param, value.opt("from")) ?: continue
                val b = value(param, value.opt("to")) ?: continue
                property.withKeyframes(listOf(Keyframe(0f, a), Keyframe(1f, b)))
            } else XmlNode(property.name, property.attrs - "value" + ("value" to (value(param, value) ?: continue)))
            node = node.copy(children = node.children.map { if (it === property) next else it })
        }
        return node
    }

    private fun value(param: EffectParam, raw: Any?): String? = when (param.kind) {
        "point" -> numbers(raw, 2)?.let { formatFloats(floatArrayOf(it[0].coerceIn(param.min, param.max), it[1].coerceIn(param.min, param.max))) }
        "wheel" -> numbers(raw, 3)?.let { formatFloats(floatArrayOf(it[0].mod(360f), it[1].coerceIn(0f, 1f), it[2].coerceIn(-1f, 1f))) }
        "color" -> AssistWords.color(raw as? String ?: "")?.let(::formatColor)
        "switch" -> (raw as? Boolean ?: (raw as? String)?.toBooleanStrictOrNull())?.toString()
        "text" -> (raw as? String)?.let { clean(it, ASSIST_TEXT) }
        "choice" -> ((raw as? Number)?.toInt() ?: param.options.indexOfFirst { it.equals(raw as? String, true) }.takeIf { it >= 0 } ?: (raw as? String)?.toIntOrNull())?.takeIf { it in param.options.indices }?.let { formatFloats(floatArrayOf(it.toFloat())) }
        else -> numbers(raw, 1)?.let { formatFloats(floatArrayOf(it[0].coerceIn(param.min, param.max))) }
    }

    private fun numbers(raw: Any?, count: Int): List<Float>? = when (raw) {
        is Number -> listOf(raw.toFloat())
        is String -> raw.split(',').map { it.trim().toFloatOrNull() ?: return null }
        is JSONArray -> List(min(raw.length(), 4)) { (raw.opt(it) as? Number)?.toFloat() ?: return null }
        else -> null
    }?.takeIf { list -> list.size == count && list.all { it.isFinite() } }

    private fun number(j: JSONObject, name: String, low: Float, high: Float): Float? =
        ((j.opt(name) as? Number)?.toFloat() ?: (j.opt(name) as? String)?.toFloatOrNull())?.takeIf { it.isFinite() }?.coerceIn(low, high)

    companion object {
        private const val WHITE = -1
        private val NoEffects = setOf("audio", "camera", "light")
        private val FontName = Regex("[A-Za-z0-9 ]{2,40}")
        private val Strength = listOf("strength", "amount", "intensity", "magnitude", "radius", "blur", "thickness", "zoom", "tune")
        val Blends = setOf("normal", "multiply", "darken", "darker-color", "color-burn", "linear-burn", "screen", "lighten", "lighter-color", "color-dodge", "linear-dodge", "overlay", "soft-light", "hard-light", "exclusion", "hue", "saturation", "color", "luminance")

    }
}
