package app.absentmotion.assist

import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.effects
import org.json.JSONObject
import kotlin.math.roundToInt

object AssistWords {
    val Colors: Map<String, Int> = mapOf(
        "white" to 0xFFFFFF, "black" to 0x0B0B0D, "gray" to 0x8A8F98, "grey" to 0x8A8F98, "red" to 0xE62E3A, "crimson" to 0xC2183A, "orange" to 0xFF7A1A, "yellow" to 0xFFD426, "gold" to 0xE0B252, "green" to 0x2FBF5B, "lime" to 0xA6F02B,
        "mint" to 0x8FF0C4, "teal" to 0x14A39A, "cyan" to 0x22D8F5, "aqua" to 0x22D8F5, "blue" to 0x2F6BFF, "navy" to 0x12234F, "purple" to 0x8B3DFF, "violet" to 0x7A4CFF, "pink" to 0xFF5FA8, "magenta" to 0xFF2FD0, "brown" to 0x7A4A2B, "beige" to 0xEBDCC3, "silver" to 0xC4CAD4,
    ).mapValues { it.value or 0xFF000000.toInt() }
    val Less = setOf("slight", "slightly", "subtle", "little", "bit", "less", "soft", "softer", "light", "lightly", "small", "weak", "gentle")
    val More = setOf("strong", "stronger", "heavy", "intense", "extreme", "lots", "super", "crazy", "insane", "huge", "max", "maximum", "hard", "harder", "much", "really")
    val Make = setOf("make", "create", "design", "generate", "build", "compose", "give", "do")
    val Comp = setOf("comp", "composition", "intro", "outro", "scene", "edit", "opener", "template", "promo", "trailer", "lyrics", "lyric", "quote", "countdown", "showcase", "slideshow", "titles", "credits", "endscreen", "list", "animation", "poster")
    val Act = setOf("add", "put", "apply", "use", "give", "make", "set", "turn", "insert", "attach", "animate", "change", "try")
    val Ask = setOf("where", "how", "what", "which", "find", "show", "search", "is", "does", "explain", "whats", "why")
    val Off = setOf("remove", "delete", "erase", "without", "clear")
    fun color(text: String?): Int? {
        val raw = text?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        Colors[raw]?.let { return it }
        val hex = raw.removePrefix("#").takeIf { it != raw } ?: return null
        return when (hex.length) {
            3 -> hex.map { "$it$it" }.joinToString("").toLongOrNull(16)?.let { (it or 0xFF000000L).toInt() }
            6 -> hex.toLongOrNull(16)?.let { (it or 0xFF000000L).toInt() }
            8 -> hex.toLongOrNull(16)?.toInt()
            else -> null
        }
    }

    fun hex(color: Int): String = String.format(java.util.Locale.US, "#%06x", color and 0xFFFFFF)
}

enum class AssistSay { Found, Plan, Comp, Nothing, Empty, NeedLayer, Filtered, LookNeeded }

class AssistReply(val say: AssistSay, val found: List<String> = emptyList(), val steps: List<AssistStep> = emptyList(), val brief: CompBrief? = null)

class AssistBrain(private val finder: AssistFinder, private val exact: (String) -> List<String> = { emptyList() }) {
    fun answer(text: String, scene: Scene, selected: Set<Long>): AssistReply {
        val plain = text.trim()
        if (plain.isEmpty()) return AssistReply(AssistSay.Empty)
        val words = Token.findAll(unquoted(plain).lowercase()).map { it.value }.toList()
        brief(plain, words, scene, selected)?.let { return AssistReply(AssistSay.Comp, brief = it) }
        val asks = words.firstOrNull() in AssistWords.Ask || plain.endsWith("?")
        if (!asks && (words.any { it in AssistWords.Act || it in AssistWords.Off || it in Direct } || words.size <= 4)) {
            val steps = commands(plain, scene, selected)
            if (steps.isNotEmpty()) return AssistReply(if (needsLayer(steps) && scene.layers.none { it.kind !in NoLook }) AssistSay.NeedLayer else AssistSay.Plan, similar(plain), steps)
        }
        val found = similar(plain)
        return if (found.isEmpty()) AssistReply(AssistSay.Nothing) else if ("do:look" == found.first()) AssistReply(AssistSay.LookNeeded, found.drop(1)) else AssistReply(AssistSay.Found, found)
    }

    fun similar(text: String, limit: Int = 8): List<String> {
        val best = finder.find(unquoted(text), 24)
        val top = best.firstOrNull()?.score ?: 0f
        val named = exact(unquoted(text).trim()).take(3)
        if (named.isEmpty() && top < 0.38f) return emptyList()
        return (named + best.filter { it.score >= maxOf(0.22f, top * 0.5f) }.map { it.key }).distinct().take(limit)
    }

    private fun needsLayer(steps: List<AssistStep>) = steps.any { it.kind in setOf("effect", "animate", "set", "key", "uneffect", "remove", "transition") } && steps.none { it.kind in setOf("text", "shape", "background", "overlay", "adjust") }

    fun brief(text: String, words: List<String>, scene: Scene, selected: Set<Long>): CompBrief? {
        val set = words.toSet()
        val comp = set.intersect(AssistWords.Comp)
        if (comp.isEmpty() || set.none { it in AssistWords.Make || it == "a" || it == "an" } && words.size > 6) return null
        if (set.any { it in setOf("effect", "transition", "overlay", "where", "how", "keyframes", "layer") }) return null
        val kind = when {
            "countdown" in set -> CompKind.Countdown
            "outro" in set || "endscreen" in set || "credits" in set -> CompKind.Outro
            "lyrics" in set || "lyric" in set -> CompKind.Lyrics
            "quote" in set -> CompKind.Quote
            "list" in set -> CompKind.List
            "showcase" in set || "slideshow" in set || "edit" in set && scene.layers.any { it.mediaFill != null } -> CompKind.Showcase
            else -> CompKind.Title
        }
        val quoted = Quoted.findAll(text).map { it.groupValues.drop(1).first { g -> g.isNotEmpty() }.trim() }.filter { it.isNotEmpty() }.toList()
        val said = quoted.ifEmpty { Said.find(text)?.groupValues?.get(1)?.trim()?.trimEnd('.', '!')?.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty() }
        val lines = said.flatMap { it.split('\n', '|').map(String::trim).filter(String::isNotEmpty) }
        val seconds = Seconds.find(text.lowercase())?.groupValues?.get(1)?.toFloatOrNull()
        val number = if (kind == CompKind.Countdown) Regex("from (\\d{1,2})").find(text.lowercase())?.groupValues?.get(1)?.toInt()?.coerceIn(2, 20) else null
        val media = scene.layers.filter { it.mediaFill != null && !it.locked }
        return CompBrief(kind, style(words), number?.let { n -> (n downTo 1).map { "$it" } + "GO" } ?: lines, words.mapNotNull(AssistWords.Colors::get).map(AssistWords::hex).distinct().take(3),
            (seconds ?: if (lines.size > 3) lines.size * 1.2f else 5f).coerceIn(1.5f, 120f), media = (media.filter { it.id in selected }.ifEmpty { media }).map { it.id }.take(40), width = scene.width, height = scene.height)
    }

    fun style(words: List<String>): String {
        AssistComposer.Styles.map { s -> s to words.count { it in s.words.split(' ') } }.maxByOrNull { it.second }?.takeIf { it.second > 0 }?.let { return it.first.id }
        return if ("gold" in words) "luxury" else "clean"
    }

    fun commands(text: String, scene: Scene, selected: Set<Long>): List<AssistStep> {
        val out = ArrayList<AssistStep>()
        val quoted = Quoted.find(text)?.let { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }
        val saved = Quoted.replace(text, " $SLOT ")
        for (clause in saved.split(Splitter).map { it.trim() }.filter { it.isNotEmpty() }.take(12)) clause(clause, quoted, scene, out)
        return out.take(ASSIST_STEPS)
    }

    private fun clause(text: String, quoted: String?, scene: Scene, out: MutableList<AssistStep>) {
        val words = Token.findAll(text.lowercase()).map { it.value }.toList()
        val set = words.toSet()
        val on = when {
            "everything" in set || "whole" in set && ("video" in set || "project" in set || "comp" in set) -> "everything"
            set.any { it == "all" || it == "every" } && set.any { it == "text" || it == "texts" || it == "titles" } -> "texts"
            set.any { it == "all" || it == "every" } && set.any { it.startsWith("clip") || it.startsWith("video") || it.startsWith("picture") } -> "media"
            "all" in set && "layers" in set -> "all"
            else -> scene.layers.map { it.label }.filter { it.length >= 3 && it.none { c -> c == ',' } && Regex("(?i)(?<![\\w])" + Regex.escape(it) + "(?![\\w])").containsMatchIn(text) }.maxByOrNull { it.length } ?: if (out.any { it.kind in Makers }) "last" else "selected"
        }
        val named = if (on in Places) emptySet() else Token.findAll(on.lowercase()).map { it.value }.toSet()
        fun put(vararg values: Pair<String, Any?>) {
            val step = AssistStep.of(*values)
            if (on == "everything" && step.kind == "effect") {
                out += AssistStep.of("do" to "adjust", "effects" to org.json.JSONArray(listOf(JSONObject().put("id", step.id).put("values", step.json.optJSONObject("values") ?: JSONObject()))))
            } else out += AssistStep(step.json.also { if (step.kind in Aimed) it.put("on", if (on == "everything") "all" else on) })
        }
        if ("black" in set && "white" in set) { put("do" to "effect", "id" to "absent.coloradjust", "values" to JSONObject(mapOf("saturation" to 0))); return }
        val number = Number.find(text)?.groupValues?.get(1)?.toFloatOrNull()
        val color = words.firstNotNullOfOrNull(AssistWords.Colors::get)?.let(AssistWords::hex) ?: Regex("#[0-9a-fA-F]{6}").find(text)?.value
        if (set.any { it in AssistWords.Off }) {
            val fx = finder.find(words.filter { it !in AssistWords.Off }.joinToString(" "), 6) { it.startsWith("effect:") }
            val worn = scene.layers.flatMapTo(HashSet()) { l -> l.effects.mapNotNull { it["id"] } }
            val hit = fx.firstOrNull { it.key.removePrefix("effect:") in worn }
            if ("background" in set && hit == null) return
            if (hit != null) out += AssistStep.of("do" to "uneffect", "id" to hit.key.removePrefix("effect:"), "on" to if (on == "selected" || on == "everything") "all" else on) else if (on != "selected" && on != "last" || set.any { it == "layer" || it == "it" || it == "this" || it == "that" }) put("do" to "remove")
            return
        }
        if (("text" in set || "title" in set || "caption" in set || "words" in set) && quoted != null && SLOT in text && set.any { it in setOf("add", "write", "put", "create", "make", "insert") }) {
            val place = spot(set)
            put("do" to "text", "text" to quoted, "color" to (color ?: "#ffffff"), "y" to place.second, "x" to place.first, "size" to if ("big" in set || "huge" in set) 0.22 else if ("small" in set) 0.06 else 0.13)
            return
        }
        if (quoted != null && SLOT in text && set.any { it == "change" || it == "say" || it == "says" || it == "set" || it == "text" }) { put("do" to "set", "text" to quoted); return }
        if (number != null) {
            val percent = if ('%' in text || number > 3f) number / 100f else number
            when {
                "opacity" in set || "transparent" in set || "visible" in set -> { put("do" to "set", "opacity" to percent.coerceIn(0f, 1f)); return }
                "scale" in set || "size" in set || "bigger" in set || "smaller" in set -> { put("do" to "set", "scale" to percent); return }
                "rotate" in set || "rotation" in set || "turn" in set || "degrees" in set -> { put("do" to "set", "rotation" to number); return }
            }
        }
        if (set.any { it == "move" || it == "place" || it == "position" } && set.any { it in setOf("center", "centre", "middle", "top", "bottom", "left", "right") }) { spot(set).let { (x, y) -> put("do" to "set", "x" to x, "y" to y) }; return }
        if ("bigger" in set) { put("do" to "set", "scale" to 1.25); return }
        if ("smaller" in set) { put("do" to "set", "scale" to 0.75); return }
        if ("hide" in set) { put("do" to "set", "hidden" to true); return }
        val changes = out.size
        for ((need, step) in Recipes) if (need.any { all -> all.split(' ').all { it in set } }) { put("do" to "effect", "id" to step.first, "values" to step.second()); if (out.size - changes >= 2) break }
        if (out.size > changes) return
        for (shape in Shapes) if (shape.first in set && "add" in set) { put("do" to "shape", "shape" to shape.second, "color" to (color ?: "#ffffff")); return }
        if (color != null && set.all { it in AssistWords.Colors || it in Plain }) { put("do" to "set", "color" to color); return }
        if (words.all { it in Plain }) return
        val found = finder.find(words.filter { it !in AssistWords.Colors && it != SLOT && it !in named }.joinToString(" "), 4)
        val best = found.firstOrNull() ?: return
        if (best.score < 0.5f || words.none { finder.knows(it) && it !in Plain }) return
        val want = found.firstOrNull { found[0].score - it.score < 0.1f && when {
            "transition" in set -> it.key.startsWith("transition:")
            "overlay" in set -> it.key.startsWith("overlay:")
            "camera" in set -> it.key.startsWith("camera:")
            else -> false
        } } ?: best
        val id = want.key.substringAfter(':')
        when (want.key.substringBefore(':')) {
            "effect" -> put("do" to "effect", "id" to id, "values" to JSONObject().also { values ->
                val scale = if (set.any { it in AssistWords.Less }) 0.5f else if (set.any { it in AssistWords.More }) 1.7f else 1f
                if (scale != 1f) values.put("*", scale)
                if (color != null) values.put("color", color)
            })
            "overlay" -> put("do" to "overlay", "id" to id)
            "motion" -> put("do" to "animate", "id" to id, "slot" to if ("out" in set || "leave" in set || "exit" in set) "out" else "in")
            "text" -> put("do" to "animate", "id" to id, "slot" to if ("out" in set) "out" else "in", "seconds" to 1)
            "transition" -> put("do" to "transition", "id" to id)
            "camera" -> put("do" to "camera", "id" to id)
        }
    }

    private fun spot(set: Set<String>): Pair<Float, Float> = (if ("left" in set) 0.25f else if ("right" in set) 0.75f else 0.5f) to (if ("top" in set) 0.16f else if ("bottom" in set) 0.84f else 0.5f)

    companion object {
        private const val SLOT = "quotedwords"
        private val Token = Regex("[\\p{L}\\p{N}]+")
        private val Quoted = Regex("\"([^\"]{1,400})\"|“([^”]{1,400})”|(?<![\\p{L}])'([^']{1,400})'(?![\\p{L}])")
        private val Said = Regex("(?is)\\b(?:that says|saying|called|named|with the words|with the text|text:|titled)\\s+(.{1,300})$")
        private val Seconds = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:s|sec|secs|second|seconds)\\b")
        private val Number = Regex("(-?\\d+(?:\\.\\d+)?)")
        private val Splitter = Regex("(?i)\\s*(?:,|;|\\.\\s|\\n|\\bthen\\b|\\band\\b(?!\\s+white)|\\bplus\\b|\\balso\\b)\\s*")
        private val Places = setOf("everything", "texts", "media", "all", "last", "selected")
        private val Makers = setOf("text", "shape")
        private val Aimed = setOf("effect", "uneffect", "animate", "set", "key", "remove", "transition")
        private val NoLook = setOf("audio", "camera", "light", "nullobj")
        private val Direct = setOf("opacity", "scale", "rotate", "rotation", "move", "hide", "bigger", "smaller", "darker", "brighter", "warmer", "colder", "write")
        private val Plain = AssistWords.Act + AssistWords.Less + AssistWords.More + setOf("a", "an", "the", "it", "this", "that", "to", "on", "in", "my", "me", "color", "colour", "text", "layer", "selected", "be", "please", "i", "want", "some", "of", "for", "with", "fill", "clip", "video", "picture", "effect", "title", "look", "everything", "all")
        private val Shapes = listOf("circle" to "Circle", "square" to "Rectangle", "rectangle" to "Rectangle", "heart" to "Heart", "star" to "Star", "triangle" to "Triangle", "arrow" to "Arrow", "ring" to "Ring", "line" to "Line")
        private fun json(vararg values: Pair<String, Any>) = { JSONObject(values.toMap()) }
        private val Recipes: List<Pair<List<String>, Pair<String, () -> JSONObject>>> = listOf(
            listOf("black white", "grayscale", "greyscale", "monochrome", "desaturate") to ("absent.coloradjust" to json("saturation" to 0)),
            listOf("warmer", "warm") to ("absent.temperature" to json("kelvin" to 4600)),
            listOf("colder", "cooler", "cold") to ("absent.temperature" to json("kelvin" to 9500)),
            listOf("darker") to ("absent.exposure" to json("stops" to -0.7)),
            listOf("brighter") to ("absent.exposure" to json("stops" to 0.7)),
            listOf("vivid", "colorful", "colourful", "saturated") to ("absent.coloradjust" to json("saturation" to 1.35, "vibrance" to 0.3)),
            listOf("contrast") to ("absent.coloradjust" to json("contrast" to 0.25)),
        )

        fun unquoted(text: String) = Quoted.replace(text, " ")
    }
}
