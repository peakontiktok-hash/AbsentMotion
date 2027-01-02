package app.absentmotion.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.absentmotion.assist.AgentAnswer
import app.absentmotion.assist.AgentBody
import app.absentmotion.assist.AgentCall
import app.absentmotion.assist.AssistFilter
import app.absentmotion.assist.AssistStep
import app.absentmotion.assist.ColorMatch
import app.absentmotion.assist.LOOK_H
import app.absentmotion.assist.LOOK_W
import app.absentmotion.assist.LookFrame
import app.absentmotion.assist.LookMath
import app.absentmotion.assist.readLook
import app.absentmotion.audio.MarkKind
import app.absentmotion.audio.soundUri
import app.absentmotion.library.openableUri
import app.absentmotion.media.OverlayItem
import app.absentmotion.media.OverlayShelf
import app.absentmotion.media.PinItem
import app.absentmotion.media.SoundItem
import app.absentmotion.media.decodePicture
import app.absentmotion.media.searchPins
import app.absentmotion.media.searchSounds
import app.absentmotion.model.Animations
import app.absentmotion.model.CameraMove
import app.absentmotion.model.Layer
import app.absentmotion.model.Overlays
import app.absentmotion.model.Scene
import app.absentmotion.model.TransitionKind
import app.absentmotion.model.effects
import app.absentmotion.model.keyframes
import app.absentmotion.ui.editor.morphMoment
import app.absentmotion.ui.editor.openTool
import app.absentmotion.ui.home.addOverlayToTimeline
import app.absentmotion.ui.home.addPinToTimeline
import app.absentmotion.ui.home.addSoundToTimeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import kotlin.math.roundToInt

internal class AgentHands(private val context: Context, private val state: EditorState, private val kit: AssistKit) : AgentBody {
    private val found = HashMap<String, Any>()
    private val before = ArrayList<Pair<Scene, Scene>>()
    private var counter = 0
    var changes = 0
        private set
    var reference: Bitmap? = null

    private fun r(value: Float): Double = (value * 1000).roundToInt() / 1000.0
    private fun clean(text: String, most: Int) = AssistFilter.tidy(text).take(most)
    private fun fail(why: String) = AgentAnswer(JSONObject().put("ok", false).put("error", why))
    private fun kindOf(l: Layer) = when { l.node["adjustment"] == "true" -> "adjustment"; isLamp(l) -> "lamp"; l.mediaFill?.video == true -> "video"; l.mediaFill != null -> "picture"; l.kind == "embedScene" -> "group"; l.kind == "nullobj" -> "null"; l.kind == "audio" -> "sound"; else -> l.kind }

    override fun state(): JSONObject {
        val scene = state.scene
        val chosen = state.chosenForAssist
        return JSONObject().put("width", scene.width).put("height", scene.height).put("fps", scene.fps).put("seconds", r(scene.totalTime / 1000f)).put("playhead", r(state.timeMs / 1000f))
            .put("order", "first layer is at the bottom").put("layers", JSONArray(scene.layers.takeLast(60).map { l ->
                JSONObject().put("id", l.id).put("name", clean(l.label, 50)).put("kind", kindOf(l)).put("start", r(l.startTime / 1000f)).put("end", r(l.endTime / 1000f)).also { o ->
                    if (l.id in chosen) o.put("selected", true)
                    if (l.hidden) o.put("hidden", true)
                    if (l.locked) o.put("locked", true)
                    l.node["blending"]?.let { o.put("blend", it) }
                    l.node["parent"]?.let { o.put("parent", it) }
                    if (l.kind == "text") o.put("text", clean(l.node.child("content")?.text.orEmpty(), 80))
                    l.effects.mapNotNull { it["id"] }.take(12).takeIf { it.isNotEmpty() }?.let { o.put("effects", JSONArray(it)) }
                }
            })).also { o -> if (scene.layers.size > 60) o.put("more_layers", scene.layers.size - 60); if (state.inGroup) o.put("inside_group", state.groupNames.joinToString(" / ") { clean(it, 40) }) }
    }

    private fun limit(name: String) = when (name) { "look" -> 30_000L; "listen", "study" -> 60_000L; "add", "edit" -> 120_000L; "search" -> 30_000L; else -> 20_000L }

    override suspend fun use(call: AgentCall): AgentAnswer = kotlinx.coroutines.withTimeoutOrNull(limit(call.name)) { work(call) } ?: fail("this took too long and was stopped; go on without it")

    private suspend fun work(call: AgentCall): AgentAnswer {
        val a = call.args
        fun id() = (a.opt("id") as? Number)?.toLong() ?: a.optString("id").removePrefix("#").toLongOrNull()
        return when (call.name) {
            "project" -> AgentAnswer(state())
            "look" -> look(a)
            "layer" -> id()?.let(state.scene::layer)?.let { AgentAnswer(detail(it)) } ?: fail("no layer with this id")
            "find" -> AgentAnswer(find(a.optString("text"), a.optString("kind", "any")))
            "edit" -> edit(a)
            "undo" -> undo((a.opt("count") as? Number)?.toInt()?.coerceIn(1, 20) ?: 1)
            "listen" -> listen(id())
            "study" -> id()?.let(state.scene::layer)?.let { study(it) } ?: fail("no layer with this id")
            "search" -> search(a.optString("text").trim().take(100), a.optString("kind"))
            "add" -> add(a)
            "select" -> {
                id()?.let { want -> if (state.scene.layer(want) != null) { MultiSelect.clear(); state.selectedId = want } }
                (a.opt("at") as? Number)?.toFloat()?.takeIf { it.isFinite() }?.let { state.playing = false; state.frame = state.scene.frameAt((it * 1000).roundToInt().coerceAtLeast(0)).coerceIn(0, maxOf(state.scene.lastFrame, 0)) }
                AgentAnswer(JSONObject().put("ok", true))
            }
            "open" -> { val tool = a.optString("tool").substringAfter(':'); if (tool.isBlank()) fail("which tool?") else { state.openTool(tool, null); AgentAnswer(JSONObject().put("ok", true)) } }
            else -> fail("unknown tool")
        }
    }

    private suspend fun look(a: JSONObject): AgentAnswer {
        val scene = state.scene
        if (scene.layers.isEmpty()) return fail("the project is empty")
        val alone = (a.opt("layer") as? Number)?.toLong()
        val shown = if (alone != null && scene.layer(alone) != null) Scene(scene.node.copy(children = scene.node.children.filter { it.name !in Scene.LAYER_TAGS || it["id"] == "$alone" || it.name == "camera" })) else scene
        val list = a.optJSONArray("at")
        val times = List(minOf(list?.length() ?: 0, 4)) { (list!!.opt(it) as? Number)?.toFloat() }.filterNotNull().filter { it.isFinite() }.ifEmpty { listOf(state.timeMs / 1000f) }
        val k = minOf(1f, 640f / maxOf(scene.width, scene.height))
        val w = ((scene.width * k).roundToInt() + 1) / 2 * 2
        val h = ((scene.height * k).roundToInt() + 1) / 2 * 2
        val out = ArrayList<Pair<String, String>>()
        for (t in times) {
            val file = File(context.cacheDir, "agent-look.png")
            val ms = (t * 1000).roundToInt().coerceIn(0, maxOf(scene.totalTime - 1, 0))
            if (!state.engine.stillPng(shown, ms, w, h, file)) continue
            withContext(Dispatchers.IO) { jpeg(BitmapFactory.decodeFile(file.path)).also { file.delete() } }?.let { out += "${r(ms / 1000f)} s" to it }
        }
        return if (out.isEmpty()) fail("could not draw the picture") else AgentAnswer(JSONObject().put("ok", true).put("note", "the pictures follow"), out)
    }

    fun jpeg(picture: Bitmap?, free: Boolean = true): String? {
        picture ?: return null
        val flat = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
        for (i in row.indices) { val c = row[i]; val al = c ushr 24; if (al < 255) row[i] = 0xFF000000.toInt() or ((((c shr 16) and 255) * al / 255) shl 16) or ((((c shr 8) and 255) * al / 255) shl 8) or ((c and 255) * al / 255) }
        flat.setPixels(row, 0, picture.width, 0, 0, picture.width, picture.height)
        val bytes = ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, 78, it) }.toByteArray()
        if (free) picture.recycle()
        flat.recycle()
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes)
    }

    private fun detail(l: Layer): JSONObject {
        val scene = state.scene
        fun value(node: app.absentmotion.model.XmlNode): Any = node.keyframes.let { keys -> if (keys.isEmpty()) node["value"].orEmpty() else JSONArray(keys.take(16).map { k -> JSONArray(listOf(r((l.startTime + k.t * (l.endTime - l.startTime)) / 1000f), k.v, k.e ?: "linear")) }) }
        return JSONObject().put("id", l.id).put("name", clean(l.label, 60)).put("kind", kindOf(l)).put("x", r(l.location[0] / scene.width)).put("y", r(l.location[1] / scene.height)).put("z", r(l.location.getOrElse(2) { 0f }))
            .put("transform", JSONObject().also { o -> l.node.child("transform")?.children?.forEach { if (it.name != "location") o.put(it.name, value(it)) else if (it.keyframes.isNotEmpty()) o.put("position_in_pixels", value(it)) } })
            .put("effects", JSONArray(l.effects.take(20).map { e -> JSONObject().put("id", e["id"]).put("name", kit.effects.find(e["id"].orEmpty())?.name.orEmpty()).put("values", JSONObject().also { o -> e.children.filter { it.name == "property" }.take(24).forEach { p -> o.put(p["name"].orEmpty(), value(p)) } }) }))
            .put("can_set", JSONObject().also { o ->
                fun walk(node: app.absentmotion.model.XmlNode, path: String, deep: Int) { for (c in node.children) if (c.name != "effect" && c.name != "transform" && c.name != "scene" && c.name != "media" && o.length() < 24) { val at = if (path.isEmpty()) c.name else "$path/${c.name}"; if (c.name == "property") c["value"]?.let { o.put(c["name"].orEmpty(), it.take(40)) } else if (c["value"] != null) o.put(at, c["value"].orEmpty().take(40)) else if (deep < 2) walk(c, at, deep + 1) } }
                walk(l.node, "", 0)
            })
            .also { o -> l.nested?.let { inner -> o.put("inside", JSONArray(inner.layers.take(30).map { JSONObject().put("id", it.id).put("name", clean(it.label, 40)).put("kind", kindOf(it)) })) } }
    }

    private fun find(text: String, kind: String): JSONObject {
        val wanted = when (kind) { "effect", "overlay", "motion", "text", "transition", "camera", "tool" -> setOf("$kind:"); else -> emptySet() }
        fun fits(key: String) = wanted.isEmpty() || wanted.any(key::startsWith)
        val keys = LinkedHashSet<String>()
        kit.effects.listed().filter { it.name.equals(text, true) || it.key.equals(text.removePrefix("absent."), true) }.forEach { keys += "effect:${it.id}" }
        keys += kit.finder.find(text, 14, ::fits).map { it.key }
        val short = text.lowercase().split(' ').filter { it.length > 2 }
        if (fits("effect:")) kit.effects.listed().filter { e -> short.any { it in e.name.lowercase() } }.take(6).forEach { keys += "effect:${it.id}" }
        when (kind) { "overlay" -> Overlays.All.forEach { keys += "overlay:${it.id}" }; "transition" -> TransitionKind.entries.forEach { keys += "transition:${it.id}" }; "camera" -> CameraMove.entries.forEach { keys += "camera:${it.id}" } }
        return JSONObject().put("results", JSONArray(keys.filter(::fits).take(if (kind == "overlay" || kind == "transition") 60 else 14).mapNotNull { key ->
            val id = key.substringAfter(':')
            val area = key.substringBefore(':')
            val name = kit.name(key) ?: return@mapNotNull null
            JSONObject().put("kind", area).put("id", id).put("name", name).also { o ->
                if (area == "effect") kit.effects.find(id)?.let { e ->
                    o.put("about", e.description.take(160))
                    o.put("settings", JSONObject().also { all -> e.params.take(18).forEach { p -> all.put(p.id, when (p.kind) { "choice" -> JSONObject().put("options", JSONArray(p.options.take(18))).put("default", p.default); "float", "angle" -> JSONArray(listOf(p.default.toFloatOrNull() ?: 0f, p.min.coerceAtLeast(-1e6f), p.max.coerceAtMost(1e6f))); else -> "${p.kind}, default ${p.default}" }) } })
                }
                if (area == "tool" || area == "do") o.put("about", kit.place(key))
            }
        })).put("note", "numbers are [default, lowest, highest]")
    }

    private suspend fun matched(raw: JSONArray): JSONArray? {
        val out = JSONArray()
        for (i in 0 until raw.length()) {
            val step = raw.optJSONObject(i) ?: continue
            if (step.optString("do") != "match") { out.put(step); continue }
            val wanted = reference ?: return null
            val on = step.optString("on", "all")
            val single = on.removePrefix("#").toLongOrNull()?.let(state.scene::layer)?.takeIf { it.mediaFill != null }
            val values = withContext(Dispatchers.Default) { mine(context, state, single)?.let { ColorMatch.values(it, ColorMatch.pixels(wanted)) } } ?: return null
            values.put("amount", (step.opt("amount") as? Number)?.toFloat() ?: 1f)
            out.put(if (single != null) JSONObject().put("do", "effect").put("id", "absent.colormatch").put("on", "#${single.id}").put("values", values)
                else JSONObject().put("do", "adjust").put("name", "Color match").put("start", 0).put("effects", JSONArray().put(JSONObject().put("id", "absent.colormatch").put("values", values))))
        }
        return out
    }

    val used = HashSet<String>()

    override fun missing(text: String): List<String> {
        val t = " " + text.lowercase().replace(Regex("[^a-z0-9' ]"), " ").replace(Regex(" +"), " ") + " "
        fun asked(vararg words: String) = words.any { w -> Regex("(?<!no )(?<!without )(?<!not )(?<!don't use )(?<!dont use )(?<!not use )\\b$w").containsMatchIn(t) }
        fun did(vararg kinds: String) = kinds.any { it in used }
        val big = asked("showcase", "show me what", "show off", "what you can do", "what it can do", "go crazy", "everything you can")
        return buildList {
            if (asked("null") && !did("null", "parent", "hit")) add("nulls that move other layers (null, parent)")
            if (asked("zoom") && !did("hit", "camera", "null", "key")) add("zooms (key scale on a null, hit zoom or camera)")
            if (asked("camera") && !did("camera", "key")) add("a camera move (camera)")
            if (asked("keyframe", "graph", "easing", "animat") && !did("key", "graph", "animate", "hit")) add("keyframes with graphs (key, graph)")
            if ((asked("effect", "glow", "blur") || big) && !did("effect", "adjust", "tune", "hit")) add("effects (effect, adjust)")
            if (asked("cut ", "cuts", "split") && !did("split", "cutscenes", "trim")) add("cuts (split, cutscenes)")
            if (asked("overlay") && !did("overlay")) add("overlays (overlay)")
            if (asked("transition") && !did("transition", "morph")) add("transitions (transition)")
            if (asked("morph") && !did("morph")) add("a morph (morph)")
            if (asked("light", "lamp") && !did("light")) add("a light (light)")
            if (asked("mask", "matte") && !did("mask")) add("a mask (mask)")
            if (asked("speed", "velocity", "slow mo", "slowmo", "time remap") && !did("speed")) add("speed changes (speed)")
            if (asked("shake") && !did("hit", "effect", "animate")) add("shake (hit shake)")
            if (asked("color correct", "colour correct", "color grad", " cc ") && !did("adjust", "effect", "match")) add("color correction (adjust named CC)")
            if (big) {
                if (!did("null", "parent", "hit")) add("nulls")
                if (!did("key")) add("your own keyframes")
                if (!did("hit")) add("impacts (hit)")
                if (!did("overlay", "light", "background")) add("overlays or light")
            }
        }.distinct().take(5)
    }

    private suspend fun edit(a: JSONObject): AgentAnswer {
        val given = a.optJSONArray("steps") ?: runCatching { JSONArray(a.optString("steps")) }.getOrNull() ?: return fail("steps is missing")
        val raw = matched(given) ?: return fail("match needs a reference picture from the person and something in the project")
        val parts = ArrayList<Pair<Boolean, JSONArray>>()
        for (i in 0 until raw.length()) {
            val step = raw.optJSONObject(i) ?: continue
            val alone = step.optString("do") in setOf("morph", "cutscenes")
            if (alone || parts.isEmpty() || parts.last().first) parts += alone to JSONArray()
            parts.last().second.put(step)
        }
        val old = state.scene
        var done = 0
        var known = 0
        val made = ArrayList<Long>()
        val skipped = ArrayList<JSONObject>()
        for ((alone, steps) in parts) {
            if (alone) {
                known++
                val step = steps.getJSONObject(0)
                val problem = if (step.optString("do") == "morph") morph(step, made) else cutScenes(step, made)
                if (problem == null) { done++; used += step.optString("do") } else skipped += JSONObject().put("step", step.toString().take(160)).put("why", problem)
                continue
            }
            val read = AssistStep.read(steps)
            known += read.size
            if (read.isEmpty()) continue
            val now = state.scene
            val result = kit.hands.run(now, read, state.chosenForAssist, state.timeMs)
            if (result.done > 0) { state.edit { result.scene }; done += result.done; made += result.made }
            read.filter { it !in result.skipped }.forEach { used += it.kind; if (it.kind == "key" && (it.json.optString("prop").contains(':') || it.json.optString("prop").contains('.'))) used += "effect" }
            result.skipped.forEach { s -> skipped += JSONObject().put("step", s.json.toString().take(160)).put("why", why(s)) }
        }
        if (known == 0) return fail("none of these steps exist")
        if (done > 0) { before += old to state.scene; changes++ }
        return AgentAnswer(JSONObject().put("ok", done > 0).put("done", done).put("added_layers", JSONArray(made.distinct().mapNotNull { id -> state.scene.layer(id)?.let { JSONObject().put("id", id).put("name", clean(it.label, 40)) } }.take(60))).put("skipped", JSONArray(skipped.take(12)))
            .also { if (raw.length() > known) it.put("unknown_steps", raw.length() - known) })
    }

    private suspend fun morph(step: JSONObject, made: MutableList<Long>): String? {
        fun id(name: String) = step.optString(name).let { t -> t.removePrefix("#").toLongOrNull() ?: state.scene.layers.firstOrNull { it.label.equals(t, true) }?.id }
        val first = id("from") ?: return "morph needs from and to as layer ids"
        val at = (step.opt("at") as? Number)?.toFloat()?.let { (it * 1000).roundToInt() } ?: state.morphMoment(first, id("to"))
        val style = MorphStyle.entries.firstOrNull { it.name.equals(step.optString("style"), true) } ?: MorphStyle.Smooth
        made += state.addMorph(context, kit.effects, first, id("to") ?: return "morph needs to as a layer id", null, at, ((step.opt("seconds") as? Number)?.toFloat()?.coerceIn(0.1f, 20f) ?: 1f).times(1000).roundToInt(), style) ?: return "these layers cannot be morphed"
        return null
    }

    private suspend fun cutScenes(step: JSONObject, made: MutableList<Long>): String? {
        val layer = step.optString("on").removePrefix("#").toLongOrNull()?.let(state.scene::layer) ?: state.chosenForAssist.firstNotNullOfOrNull(state.scene::layer) ?: state.scene.layers.firstOrNull { it.mediaFill?.video == true }
        if (layer?.mediaFill?.video != true) return "no video layer"
        val known = state.scene.layers.mapTo(HashSet()) { it.id }
        val count = state.cutScenes(context, layer.id, 0.5f) {}
        if (count == 0) return "no scene changes found"
        made += state.scene.layers.map { it.id }.filter { it !in known }
        return null
    }

    private fun why(step: AssistStep): String = when (step.kind) {
        "light" -> "the lamp could not be added"
        "split" -> "these times are outside the layer"
        "key", "graph", "unkey" -> "prop is not on this layer, the times are outside it, or a value has the wrong shape; read the layer first"
        "parent", "null" -> "no such layer, or it would be its own parent"
        "speed" -> "only videos, sounds, text and nulls have speed"
        "mask" -> "needs on (the picture) and inside (the shape that cuts it)"
        "hit" -> "needs at with times inside the project and a known kind"
        "effect", "uneffect", "tune" -> if (kit.hands.effect(step.id) == null) "no effect with this id" else "no fitting layer for \"on\", or the layer is locked"
        "overlay" -> "no overlay with this id"
        "animate" -> if (Animations.find(step.id) == null) "no motion with this id" else "no fitting layer"
        "transition" -> if (TransitionKind.entries.none { it.id == step.id }) "no transition with this id" else "the clips do not touch each other"
        "camera" -> "no camera move with this id"
        else -> "no fitting layer, or a value is missing"
    }

    private fun undo(count: Int): AgentAnswer {
        var done = 0
        while (done < count && before.isNotEmpty()) {
            val (old, new) = before.last()
            if (state.scene.node !== new.node) return if (done > 0) AgentAnswer(JSONObject().put("ok", true).put("undone", done)) else fail("the person changed the project since then; change it with edit instead")
            before.removeAt(before.lastIndex)
            state.edit { old }
            before.lastOrNull()?.let { (a, _) -> before[before.lastIndex] = a to state.scene }
            done++
        }
        return if (done == 0) fail("nothing to undo") else AgentAnswer(JSONObject().put("ok", true).put("undone", done))
    }

    private suspend fun listen(id: Long?): AgentAnswer {
        val layer = (id?.let(state.scene::layer) ?: state.scene.layers.firstOrNull { it.kind == "audio" } ?: state.scene.layers.firstOrNull { it.soundUri != null })?.takeIf { it.soundUri != null } ?: return fail("no sound in this layer")
        val found = analyzeLayerBeats(context, state.scene, layer, full = true)
        fun at(ms: Double) = r(((layer.startTime + ms) / 1000).toFloat())
        val marks = found.marks()
        val beats = marks.pick(MarkKind.Beats, 0.5f)
        val wave = found.waveform
        val parts = List(minOf(24, wave.size)) { i -> wave.slice(i * wave.size / minOf(24, wave.size) until (i + 1) * wave.size / minOf(24, wave.size)).average().toFloat() }
        val top = parts.maxOrNull()?.coerceAtLeast(1e-4f) ?: 1f
        return AgentAnswer(JSONObject().put("ok", true).put("layer", layer.id).put("bpm", r(found.bpm.toFloat())).put("beats", JSONArray(beats.take(160).map { at(it.atMs) }))
            .put("best_cut_times", JSONArray(marks.smart(0.5f).take(140).map { at(it.atMs) })).put("kicks", JSONArray(marks.pick(MarkKind.Kicks, 0.5f).take(100).map { at(it.atMs) })).put("snares", JSONArray(marks.pick(MarkKind.Snares, 0.5f).take(100).map { at(it.atMs) })).put("new_parts", JSONArray(marks.parts().map { at(it.atMs) })).put("loudness_over_time", JSONArray(parts.map { r(it / top) })))
    }

    private suspend fun study(layer: Layer): AgentAnswer {
        val fill = layer.mediaFill ?: return fail("this layer is not a video or picture")
        val look = withContext(Dispatchers.Default) {
            if (fill.video) readLook(context, fill.uri) else decodePicture(context.contentResolver, android.net.Uri.parse(openableUri(fill.uri)), 256, keepOutOfMemory = true)?.let { p ->
                val small = Bitmap.createScaledBitmap(p, LOOK_W, LOOK_H, true)
                LookMath.read(listOf(LookFrame(0f, IntArray(LOOK_W * LOOK_H).also { small.getPixels(it, 0, LOOK_W, 0, 0, LOOK_W, LOOK_H) })))
            }
        } ?: return fail("could not read this layer")
        val shift = layer.startTime / 1000f
        fun times(list: List<Float>) = JSONArray(list.take(80).map { r(it + shift) })
        fun tone(t: FloatArray) = JSONArray(t.map { r(it) })
        return AgentAnswer(JSONObject().put("ok", true).put("cuts", times(look.cuts)).put("flashes", times(look.flashes)).put("zoom_hits", times(look.punches)).put("shake_0_to_1", r(look.shake)).put("darkest", r(look.black)).put("middle_brightness", r(look.middle)).put("brightest", r(look.white))
            .put("saturation", r(look.color)).put("shadow_tint_rgb", tone(look.shadow)).put("highlight_tint_rgb", tone(look.light)).put("grain", r(look.grain)).put("edge_darkness", r(look.edge)).put("note", "times fit clips at normal speed from their start"))
    }

    private suspend fun search(text: String, kind: String): AgentAnswer {
        if (text.isEmpty()) return fail("what should I search for?")
        if (kit.filter.check(text).hits > 0) return fail("this search is not allowed")
        val items: List<Pair<String, Any>> = when (kind) {
            "sound" -> searchSounds(text, 1).items.take(12).map { it.name to it }
            "overlay" -> Overlays.All.filter { o -> text.lowercase().split(' ').any { it in o.id } }.map { ("built in overlay, use it with edit: " + it.id) to it } + OverlayShelf.of(context).search(text, 1, state.settings.pexelsKey).items.take(12).map { it.title to it }
            "picture", "video" -> searchPins(text, null).items.filter { it.video == (kind == "video") }.take(12).map { it.title.ifEmpty { "untitled by ${it.author}" } to it }
            else -> return fail("kind must be picture, video, sound or overlay")
        }
        return AgentAnswer(JSONObject().put("ok", true).put("results", JSONArray(items.map { (name, item) -> val key = "r${++counter}"; found[key] = item; JSONObject().put("result", key).put("title", clean(name, 90)) })).put("note", if (kind == "sound" || kind == "overlay") "" else "These belong to their creators. Tell the person."))
    }

    private suspend fun add(a: JSONObject): AgentAnswer {
        val item = found[a.optString("result")] ?: return fail("search first and use one of its result ids")
        val old = state.scene
        (a.opt("start") as? Number)?.toFloat()?.takeIf { it.isFinite() }?.let { state.frame = state.scene.frameAt((it * 1000).roundToInt().coerceAtLeast(0)) }
        val problem = when (item) {
            is SoundItem -> addSoundToTimeline(context, state, item)
            is PinItem -> addPinToTimeline(context, state, item)
            is OverlayItem -> addOverlayToTimeline(context, state, item)
            else -> "use edit with the overlay step"
        }
        if (problem != null) return fail(problem)
        before += old to state.scene
        changes++
        return AgentAnswer(JSONObject().put("ok", true).put("layer", state.selectedId))
    }
}

internal suspend fun mine(context: Context, state: EditorState, layer: Layer?): IntArray? {
    layer?.mediaFill?.let { return ColorMatch.pixels(context, it.uri, it.video) }
    val scene = state.scene
    if (scene.layers.isEmpty()) return null
    val k = 200f / maxOf(scene.width, scene.height)
    val file = File(context.cacheDir, "match-mine.png")
    if (!state.engine.stillPng(scene, state.timeMs, (scene.width * k).roundToInt().coerceAtLeast(2), (scene.height * k).roundToInt().coerceAtLeast(2), file)) return null
    return withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.let(ColorMatch::pixels).also { file.delete() } }
}
