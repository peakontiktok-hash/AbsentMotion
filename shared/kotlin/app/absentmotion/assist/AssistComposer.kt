package app.absentmotion.assist

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class CompKind(val id: String) { Title("title"), Lyrics("lyrics"), Quote("quote"), Countdown("countdown"), Outro("outro"), Showcase("showcase"), List("list") }

class CompBrief(
    val kind: CompKind, val style: String, val lines: List<String>, val colors: List<String> = emptyList(), val seconds: Float = 5f,
    val beats: List<Float> = emptyList(), val media: List<Long> = emptyList(), val width: Int = 1080, val height: Int = 1920, val keepLength: Boolean = false,
)

class CompStyle(
    val id: String, val words: String, val backgrounds: List<String>, val palettes: List<List<String>>, val font: String, val weight: Int, val wide: Float, val subFont: String,
    val upper: Boolean, val enter: List<String>, val leave: List<String>, val hits: List<String>, val overlays: List<Pair<String, Float>>, val title: List<JSONObject>, val look: List<JSONObject>,
    val marks: List<String>, val camera: List<String>, val subWeight: Int = 400,
)

private fun fx(id: String, vararg values: Pair<String, Any>) = JSONObject().put("id", id).put("values", JSONObject(values.toMap()))

object AssistComposer {
    val Styles: List<CompStyle> = listOf(
        CompStyle("neon", "neon cyber cyberpunk synthwave club glow night city rgb", listOf("grid", "smoke"), listOf(listOf("#07060f", "#ff2fb3", "#22e1ff"), listOf("#060b12", "#19f0c8", "#7a5cff"), listOf("#0d0410", "#ff7a18", "#ff2f7e")),
            "Orbitron", 800, 0.86f, "Montserrat", true, listOf("text-focus", "text-land", "text-3d-door"), listOf("glitch", "fade"), listOf("glow-burst", "flash-pop"), listOf("dust" to 0.5f, "scanlines" to 0.5f),
            listOf(fx("deepglow", "blur" to 90, "threshold" to 0.1, "intensity" to 1.5)), listOf(fx("vignette", "strength" to 0.75), fx("rgbsplit", "strength" to 0.05)), listOf("frame", "ring"), listOf("push-in", "handheld")),
        CompStyle("anime", "anime manga amv otaku shonen cartoon japanese waifu", listOf("rays", "dots", "four"), listOf(listOf("#ff3b5c", "#ff6a3d", "#fff2e6"), listOf("#2a2bff", "#5a7bff", "#ffffff"), listOf("#1b1036", "#8b3dff", "#ffd1f3")),
            "Bangers", 400, 0.5f, "Kanit", true, listOf("text-pop", "text-elastic", "text-3d-arrive", "text-land"), listOf("zoom-in", "flash-pop"), listOf("zoom-shake", "hard-impact", "glow-burst"), listOf("focus-lines" to 0.6f, "petals" to 1f, "halftone" to 0.4f),
            listOf(fx("outline", "radius" to 9, "color" to "#ff101014"), fx("dropshadow", "x" to 10, "y" to 12, "blur" to 0, "opacity" to 1)), listOf(fx("coloradjust", "saturation" to 1.2, "contrast" to 0.06)), listOf("slash", "burst"), listOf("handheld", "push-in"), 700),
        CompStyle("cinematic", "cinematic movie film trailer epic dramatic dark hollywood story", listOf("smoke", "gradient"), listOf(listOf("#05070a", "#1a2735", "#8a6a3f"), listOf("#080606", "#33201a", "#b0783f"), listOf("#04080a", "#12343b", "#c9a26b")),
            "Cinzel", 600, 0.74f, "Montserrat", true, listOf("text-cinema", "text-tracking", "text-focus"), listOf("fade", "blur"), listOf("focus", "fade"), listOf("dust" to 0.7f, "grain" to 0.5f, "flare" to 0.5f, "fog" to 0.35f),
            listOf(fx("softglow", "opacity" to 0.6)), listOf(fx("splittone", "shadowAmount" to 0.3, "highlightAmount" to 0.3), fx("vignette", "strength" to 0.9)), listOf("bars", "line"), listOf("push-in", "pull-out"), 300),
        CompStyle("glitch", "glitch hacker error broken digital matrix virus tech gaming esports", listOf("smoke", "grid", "solid"), listOf(listOf("#08090c", "#16302a", "#35ff9b"), listOf("#0a0a0e", "#2b0f3f", "#ff3cf0"), listOf("#0b0c10", "#122a4a", "#38c6ff")),
            "Black Ops One", 400, 0.72f, "JetBrains Mono", true, listOf("text-random", "text-type", "text-whip"), listOf("glitch", "rgb-glitch"), listOf("glitch", "rgb-glitch", "block-glitch", "pixel-glitch"), listOf("scanlines" to 0.8f, "static" to 0.25f, "vhs" to 0.5f),
            listOf(fx("rgbsplit", "strength" to 0.12)), listOf(fx("vignette", "strength" to 0.7), fx("scanlines", "darkness" to 0.18)), listOf("frame", "bars"), listOf("handheld")),
        CompStyle("clean", "clean minimal modern simple corporate business apple product sleek white professional", listOf("gradient", "solid", "four"), listOf(listOf("#f4f5f7", "#dfe4ec", "#15171c"), listOf("#101216", "#23272f", "#ffffff"), listOf("#eef4ff", "#c9dcff", "#0b2a66"), listOf("#fff6ec", "#ffd9b0", "#3a2212")),
            "Montserrat", 700, 0.66f, "Inter", false, listOf("text-rise", "text-words", "text-lines"), listOf("fade", "slide-up"), listOf("blur-slide-left", "zoom-in", "slide-up"), emptyList(),
            emptyList(), emptyList(), listOf("line", "circle", "pill"), listOf("push-in"), 500),
        CompStyle("retro", "retro vintage 80s 90s 70s old school vhs arcade throwback nostalgia", listOf("stripes", "rays", "gradient"), listOf(listOf("#f2b134", "#ed553b", "#fff3d6"), listOf("#1f3c5b", "#f26b5e", "#ffe2b8"), listOf("#2b1b3d", "#ff5f8f", "#ffd166")),
            "Righteous", 400, 0.62f, "Space Mono", true, listOf("text-drop", "text-swing", "text-pop"), listOf("slide-down", "vhs-glitch"), listOf("bounce", "slide-left", "vhs-glitch"), listOf("grain-heavy" to 0.7f, "vhs" to 0.7f, "leak-amber" to 0.6f),
            listOf(fx("longshadow"), fx("outline", "radius" to 4, "color" to "#ff2b1b3d")), listOf(fx("sepia", "amount" to 0.15), fx("vignette", "strength" to 0.5)), listOf("circle", "stripes"), listOf("push-in")),
        CompStyle("dreamy", "dreamy soft love romantic pastel aesthetic cute pink heaven angel calm lofi", listOf("four", "blobs", "gradient"), listOf(listOf("#ffc1dc", "#c7b6ff", "#ffffff"), listOf("#9fd8ff", "#e4c7ff", "#ffffff"), listOf("#ffd6c2", "#ff9fb8", "#fffaf4")),
            "Great Vibes", 400, 0.5f, "Quicksand", false, listOf("text-focus", "text-wave", "text-grow"), listOf("blur", "fade"), listOf("focus", "fade", "unblur-zoom"), listOf("bokeh" to 0.8f, "petals" to 0.9f, "leak-rose" to 0.5f, "stars" to 0.8f),
            listOf(fx("softglow", "opacity" to 0.8, "brightness" to 1.1)), listOf(fx("softglow", "opacity" to 0.35)), listOf("circle", "hearts"), listOf("push-in"), 600),
        CompStyle("street", "street grunge hype rap trap urban sport gym aggressive hard bold football boxing", listOf("solid", "stripes", "smoke"), listOf(listOf("#111111", "#e6ff2a", "#ffffff"), listOf("#d7141a", "#111111", "#ffffff"), listOf("#101418", "#ff5a1f", "#f4f1ea")),
            "Anton", 400, 0.47f, "Oswald", true, listOf("text-land", "text-whip", "text-stretch", "text-drop"), listOf("slam-shake", "whip-zoom"), listOf("slam-shake", "hard-impact", "whip-zoom", "impact-flash"), listOf("grunge" to 0.8f, "grain-heavy" to 0.6f, "embers" to 0.7f),
            listOf(fx("roughenedges")), listOf(fx("coloradjust", "contrast" to 0.12)), listOf("slash", "bars", "frame"), listOf("handheld", "push-in"), 600),
        CompStyle("luxury", "luxury gold elegant wedding fashion premium classy royal rich", listOf("gradient", "smoke", "solid"), listOf(listOf("#0b0a08", "#2a2215", "#e6c47a"), listOf("#0e1512", "#1d3a30", "#e9d29b"), listOf("#1a0f14", "#40202c", "#f0cba0")),
            "Playfair Display", 700, 0.6f, "Montserrat", false, listOf("text-tracking", "text-rise", "text-cinema"), listOf("fade"), listOf("focus", "fade"), listOf("dust" to 0.8f, "bokeh" to 0.35f),
            listOf(fx("lightsweep", "intensity" to 0.9)), listOf(fx("vignette", "strength" to 0.7)), listOf("line", "frame"), listOf("push-in"), 300),
        CompStyle("space", "space galaxy cosmic stars planet universe astronaut sci scifi futuristic", listOf("stars", "smoke"), listOf(listOf("#03040c", "#1a1f5c", "#bcd4ff"), listOf("#05030d", "#3a1560", "#ffc8f6"), listOf("#020a0f", "#0c4a58", "#baf7ff")),
            "Orbitron", 600, 0.84f, "Quicksand", true, listOf("text-3d-fly", "text-tracking", "text-3d-arrive"), listOf("fade", "zoom-in"), listOf("blur-zoom", "focus"), listOf("stars" to 0.9f, "flare" to 0.6f, "dust" to 0.6f),
            listOf(fx("deepglow", "blur" to 70, "intensity" to 1.1)), listOf(fx("vignette", "strength" to 0.6)), listOf("planet", "ring"), listOf("push-in", "pull-out"), 500),
        CompStyle("party", "party fun birthday happy colorful kids summer pop celebration crazy", listOf("four", "rays", "dots"), listOf(listOf("#ff4d8d", "#ffc93c", "#ffffff"), listOf("#3dccc7", "#7a5cff", "#fffbe0"), listOf("#ff7a00", "#ff2e63", "#fff6d5")),
            "Fredoka", 700, 0.6f, "Fredoka", false, listOf("text-pop", "text-elastic", "text-swing", "text-3d-tumble"), listOf("pop", "zoom-in"), listOf("pop", "bounce", "color-pop", "elastic-bounce"), listOf("stars" to 1f, "bokeh" to 0.6f),
            listOf(fx("outline", "radius" to 7, "color" to "#ff2b1b6b"), fx("dropshadow", "x" to 0, "y" to 10, "blur" to 0, "opacity" to 0.4)), emptyList(), listOf("burst", "circle", "confetti"), listOf("push-in"), 500),
    )

    fun style(id: String): CompStyle? = Styles.firstOrNull { it.id == id }

    fun compose(brief: CompBrief, seed: Int): List<AssistStep> = Piece(brief, style(brief.style) ?: Styles[4], Random(seed * 7919 + 17)).build()

    private class Piece(val b: CompBrief, val s: CompStyle, val r: Random) {
        val out = ArrayList<AssistStep>()
        val tall = b.height > b.width
        val palette: List<String> = b.colors.takeIf { it.isNotEmpty() }?.let { own ->
            val base = s.palettes[r.nextInt(s.palettes.size)]
            when (own.size) { 1 -> listOf(base[0], own[0], contrast(base[0])); 2 -> listOf(own[0], own[1], contrast(own[0])); else -> own.take(3) }
        } ?: s.palettes[r.nextInt(s.palettes.size)]
        val ink = readable(palette[2], palette[0])
        val total = when (b.kind) {
            CompKind.Countdown -> max(b.seconds, b.lines.size * 0.8f)
            CompKind.Lyrics, CompKind.List -> max(b.seconds, b.lines.size * 0.9f)
            else -> b.seconds
        }.coerceIn(1.5f, 600f)

        fun <T> pick(list: List<T>): T = list[r.nextInt(list.size)]

        fun step(vararg values: Pair<String, Any?>) { out += AssistStep.of(*values) }

        fun build(): List<AssistStep> {
            if (!b.keepLength) step("do" to "length", "seconds" to total)
            if (b.kind != CompKind.Showcase || b.media.isEmpty()) step("do" to "background", "kind" to pick(s.backgrounds), "colors" to JSONArray(palette), "start" to 0, "end" to total)
            when (b.kind) {
                CompKind.Title -> title()
                CompKind.Lyrics -> lyrics()
                CompKind.Quote -> quote()
                CompKind.Countdown -> countdown()
                CompKind.Outro -> outro()
                CompKind.Showcase -> showcase()
                CompKind.List -> list()
            }
            s.overlays.shuffled(r).take(if (b.kind == CompKind.Showcase) 1 else 2).forEach { (id, opacity) -> step("do" to "overlay", "id" to id, "opacity" to opacity, "start" to 0, "end" to total) }
            if (s.look.isNotEmpty()) step("do" to "adjust", "start" to 0, "end" to total, "effects" to JSONArray(s.look))
            if (b.kind != CompKind.Countdown) step("do" to "camera", "id" to pick(s.camera), "start" to 0, "seconds" to min(10f, total))
            return out
        }

        fun words(text: String, x: Float, y: Float, size: Float, from: Float, to: Float, enter: String?, leave: String? = null, color: String = ink, font: String = s.font, weight: Int = s.weight,
            wide: Float = s.wide, effects: List<JSONObject> = s.title, width: Float = 0.88f, align: String = "center", enterSeconds: Float = 0.9f, opacity: Float? = null, upper: Boolean = s.upper, name: String? = null, lines: Int? = null) =
            step("do" to "text", "text" to text, "x" to x, "y" to y, "size" to size, "start" to from, "end" to to, "in" to enter, "in_seconds" to min(enterSeconds, (to - from) * 0.6f), "out" to leave, "out_seconds" to min(0.45f, (to - from) * 0.25f),
                "color" to color, "font" to font, "weight" to weight, "wide" to wide, "effects" to JSONArray(effects), "width" to width, "align" to align, "opacity" to opacity, "upper" to upper, "name" to name, "lines" to lines)

        fun small(text: String, x: Float, y: Float, size: Float, from: Float, to: Float, enter: String = "text-words", width: Float = 0.8f, align: String = "center", color: String = ink) =
            words(text, x, y, size, from, to, enter, "fade", color, s.subFont, s.subWeight, 0.62f, emptyList(), width, align, 0.8f, 0.9f, upper = s.upper)

        fun marks(from: Float, to: Float, lineY: Float) {
            for (mark in s.marks.shuffled(r).take(if (r.nextInt(3) == 0) 2 else 1)) when (mark) {
                "frame" -> { val gap = 0.06f
                    val ratio = b.width.toFloat() / b.height
                    for ((x, y, w, h) in listOf(listOf(0.5f, gap * ratio, 1f - 2 * gap, 0.0032f), listOf(0.5f, 1f - gap * ratio, 1f - 2 * gap, 0.0032f)))
                        step("do" to "shape", "shape" to "Rectangle", "x" to x, "y" to y, "w" to w, "h" to h, "color" to palette[1], "start" to from, "end" to to, "in" to "slide-left", "in_seconds" to 0.7, "out" to "fade", "name" to "Frame")
                    for (x in listOf(gap, 1f - gap)) step("do" to "shape", "shape" to "Rectangle", "x" to x, "y" to 0.5, "w" to 0.0032f / ratio, "h" to 1f - 2 * gap * ratio, "color" to palette[1], "start" to from, "end" to to, "in" to "slide-up", "in_seconds" to 0.7, "out" to "fade", "name" to "Frame") }
                "line" -> step("do" to "shape", "shape" to "Rectangle", "x" to 0.5, "y" to lineY, "w" to 0.2, "h" to 0.0035, "color" to readable(palette[1], palette[0]), "start" to from + 0.35f, "end" to to, "in" to "zoom-in", "in_seconds" to 0.6, "out" to "fade", "name" to "Line")
                "circle" -> big("Circle", if (r.nextBoolean()) 0.5f else 0.22f + 0.56f * r.nextFloat(), if (tall) 0.3f + 0.4f * r.nextFloat() else 0.5f, 0.62f, from, to, "pop", 0.55f)
                "planet" -> big("Circle", if (r.nextBoolean()) 0.12f else 0.88f, 0.82f, 0.7f, from, to, "slide-up", 1f, listOf(fx("gradientoverlay", "color1" to palette[2], "color2" to palette[0], "opacity" to 0.9, "angle" to 120), fx("deepglow", "blur" to 80, "threshold" to 0.3)))
                "ring" -> big("Ring", 0.5f, 0.5f, 0.86f, from, to, "spin", 0.5f, listOf(fx("deepglow", "blur" to 60, "threshold" to 0.1)), "rotate")
                "burst" -> big("Seal Burst", 0.5f, 0.5f, 0.95f, from, to, "elastic-bounce", 0.9f, emptyList(), "rotate")
                "hearts" -> for (i in 0 until 5) step("do" to "shape", "shape" to "Heart", "x" to 0.12 + 0.19 * i, "y" to (if (i % 2 == 0) 0.2 else 0.82), "w" to 0.05 + 0.03 * r.nextFloat(), "color" to palette[1], "opacity" to 0.8, "start" to from + i * 0.12f, "end" to to, "in" to "pop", "loop" to "float", "loop_seconds" to 2.4 + 0.3 * i, "name" to "Heart")
                "pill" -> step("do" to "shape", "shape" to "Rounded Rectangle", "x" to 0.5, "y" to lineY, "w" to 0.3, "h" to 0.006, "color" to readable(palette[1], palette[0]), "start" to from + 0.3f, "end" to to, "in" to "zoom-in", "out" to "fade", "name" to "Line")
                "bars" -> if (s.id == "cinematic") for (y in listOf(0f, 1f)) step("do" to "shape", "shape" to "Rectangle", "x" to 0.5, "y" to y, "w" to 1.1, "h" to if (tall) 0.16 else 0.2, "color" to "#000000", "start" to 0, "end" to total, "in" to if (y == 0f) "slide-down" else "slide-up", "in_seconds" to 1, "name" to "Cinema bar")
                    else for (i in 0..1) step("do" to "shape", "shape" to "Rectangle", "x" to if (i == 0) 0.16 else 0.84, "y" to if (i == 0) 0.14 else 0.86, "w" to 0.36, "h" to 0.018, "color" to palette[1], "start" to from + 0.1f * i, "end" to to, "in" to if (i == 0) "blur-slide-left" else "blur-slide-right", "out" to "fade", "name" to "Bar")
                "slash" -> for (i in 0..2) step("do" to "shape", "shape" to "Rectangle", "x" to 0.18 + 0.32 * i, "y" to 0.5, "w" to 0.07 + 0.05 * i, "h" to 1.7, "rotation" to 18, "color" to if (i == 1) palette[2] else palette[1], "opacity" to if (i == 1) 0.22 else 0.55, "start" to from + 0.07f * i, "end" to to, "in" to if (i % 2 == 0) "slide-up" else "slide-down", "in_seconds" to 0.45, "out" to "fade", "name" to "Slash")
                "stripes" -> for (i in 0..3) step("do" to "shape", "shape" to "Rectangle", "x" to 0.5, "y" to 0.74 + 0.035 * i, "w" to 1.2, "h" to 0.018, "color" to palette[(i + 1) % 3], "start" to from + 0.08f * i, "end" to to, "in" to "slide-left", "out" to "slide-right", "name" to "Stripe")
                "confetti" -> step("do" to "background", "kind" to "solid", "colors" to JSONArray(listOf("#01000000")), "start" to from, "end" to to, "name" to "Confetti", "effects" to JSONArray(listOf(fx("particles", "kind" to 2, "rate" to 50, "gravity" to 260, "layer" to 2, "color" to palette[1], "color2" to palette[2]))))
            }
        }

        fun big(shape: String, x: Float, y: Float, width: Float, from: Float, to: Float, enter: String, opacity: Float, effects: List<JSONObject> = emptyList(), loop: String? = null) {
            val share = if (tall) width else width * b.height / b.width
            step("do" to "shape", "shape" to shape, "x" to x, "y" to y, "w" to share, "h" to share * b.width / b.height, "color" to palette[1], "opacity" to opacity, "start" to from, "end" to to, "in" to enter, "in_seconds" to 0.9, "out" to "fade", "loop" to loop, "loop_seconds" to 9, "effects" to JSONArray(effects), "name" to shape)
        }

        fun title() {
            val main = b.lines.firstOrNull() ?: "YOUR TITLE"
            val sub = b.lines.drop(1)
            val from = 0.25f
            val layout = r.nextInt(4)
            val center = if (sub.isEmpty()) 0.5f else 0.47f
            marks(0f, total, center + if (tall) 0.1f else 0.17f)
            val size = if (tall) 0.2f else 0.24f
            val tallLines = if (main.length <= (if (tall) 9 else 18) || !main.trim().contains(' ')) 1 else 2
            when {
                layout == 0 && main.length <= 14 -> {
                    words(main, 0.5f, center, if (tall) 0.34f else 0.5f, 0f, total, "fade", "fade", palette[1], effects = emptyList(), opacity = 0.22f, width = 0.99f, name = "Big word", lines = 1)
                    words(main, 0.5f, center, size, from, total, pick(s.enter), pick(s.leave), lines = tallLines)
                }
                layout == 1 && main.trim().contains(' ') -> {
                    val parts = main.trim().split(Regex("\\s+"))
                    val rows = if (parts.size <= 3) parts else listOf(parts.take(parts.size / 2).joinToString(" "), parts.drop(parts.size / 2).joinToString(" "))
                    val gap = (if (tall) 0.1f else 0.2f).coerceAtMost(0.6f / rows.size)
                    rows.forEachIndexed { i, row -> words(row, 0.5f, center + (i - (rows.size - 1) / 2f) * gap, size, from + i * 0.16f, total, pick(s.enter), pick(s.leave), if (i % 2 == 1) readable(palette[1], palette[0]) else ink, lines = 1) }
                }
                layout == 2 && !tall -> words(main, 0.5f, center, size, from, total, pick(s.enter), pick(s.leave), align = "left", width = 0.8f, lines = tallLines)
                else -> words(main, 0.5f, center, size, from, total, pick(s.enter), pick(s.leave), lines = tallLines)
            }
            val rows = if (layout == 1) main.trim().split(Regex("\\s+")).size.coerceAtMost(3) else tallLines
            sub.take(3).forEachIndexed { i, text -> small(text, 0.5f, center + (if (tall) 0.11f else 0.19f) + (rows - 1) * (if (tall) 0.055f else 0.12f) + i * 0.06f, if (tall) 0.05f else 0.055f, from + 0.7f + i * 0.25f, total) }
        }

        fun cuts(count: Int): List<Float> {
            val even = List(count + 1) { total * it / count }
            val beats = b.beats.filter { it > 0.15f && it < total - 0.2f }.sorted()
            if (beats.size < count - 1) return even
            val out = arrayListOf(0f)
            for (i in 1 until count) out += beats.filter { it > out.last() + 0.25f }.minByOrNull { kotlin.math.abs(it - even[i]) } ?: even[i].coerceAtLeast(out.last() + 0.25f)
            return out + total
        }

        fun lyrics() {
            val lines = b.lines.ifEmpty { listOf("YOUR", "WORDS", "HERE") }.take(60)
            val cuts = cuts(lines.size)
            marks(0f, total, 0.62f)
            lines.forEachIndexed { i, line ->
                val (from, to) = cuts[i] to cuts[i + 1]
                val parts = line.trim().split(Regex("\\s+"))
                val strong = parts.maxByOrNull { it.length }
                when (val look = (i + r.nextInt(2)) % 4) {
                    0 -> words(line, 0.5f, 0.5f, if (tall) 0.17f else 0.2f, from, to, pick(s.enter), enterSeconds = 0.6f)
                    1 -> if (parts.size in 2..6 && strong != null) {
                        val at = parts.indexOf(strong)
                        val before = parts.take(at).joinToString(" ")
                        val after = parts.drop(at + 1).joinToString(" ")
                        val gap = if (tall) 0.075f else 0.15f
                        if (before.isNotEmpty()) small(before, 0.5f, 0.5f - gap, if (tall) 0.07f else 0.08f, from, to)
                        words(strong, 0.5f, 0.5f, if (tall) 0.24f else 0.3f, from + 0.08f, to, pick(s.enter), color = readable(palette[1], palette[0]), enterSeconds = 0.55f)
                        if (after.isNotEmpty()) small(after, 0.5f, 0.5f + gap, if (tall) 0.07f else 0.08f, from + 0.16f, to)
                    } else words(line, 0.5f, 0.46f, if (tall) 0.19f else 0.24f, from, to, pick(s.enter), color = readable(palette[1], palette[0]), enterSeconds = 0.6f)
                    else -> words(line, 0.5f, if (look == 2) 0.4f else 0.6f, if (tall) 0.15f else 0.18f, from, to, pick(s.enter), color = if (look == 2) ink else readable(palette[1], palette[0]), enterSeconds = 0.6f)
                }
            }
            if (lines.size <= 30) cuts.drop(1).dropLast(1).forEachIndexed { i, at -> if (i % 2 == 0) step("do" to "adjust", "name" to "Hit", "start" to at, "end" to min(total, at + 0.35f), "in" to pick(s.hits.filter { it != "fade" }.ifEmpty { s.hits }), "in_seconds" to 0.3) }
        }

        fun quote() {
            val text = b.lines.firstOrNull() ?: "Your quote goes here"
            step("do" to "text", "text" to "“", "x" to 0.5, "y" to if (tall) 0.27 else 0.2, "size" to 0.3, "color" to palette[1], "font" to "Playfair Display", "weight" to 700, "start" to 0, "end" to total, "in" to "pop", "out" to "fade", "opacity" to 0.8)
            words(text, 0.5f, 0.5f, if (tall) 0.1f else 0.11f, 0.3f, total, "text-words", "blur", wide = s.wide, width = 0.78f, enterSeconds = min(2.5f, total * 0.5f), upper = false)
            b.lines.getOrNull(1)?.let { small("— $it", 0.5f, if (tall) 0.72f else 0.82f, 0.045f, min(1.6f, total * 0.4f), total) }
        }

        fun countdown() {
            val list = b.lines.ifEmpty { listOf("3", "2", "1", "GO") }
            val cuts = cuts(list.size)
            list.forEachIndexed { i, word ->
                val (from, to) = cuts[i] to cuts[i + 1]
                val last = i == list.size - 1
                big(if (last) "Seal Burst" else "Ring", 0.5f, 0.5f, 0.8f, from, to, if (last) "elastic-bounce" else "zoom-out", 0.8f, loop = "rotate")
                words(word, 0.5f, 0.5f, if (word.length <= 2) 0.5f else 0.3f, from, to, if (last) "slam-shake" else pick(listOf("zoom-out", "pop", "impact-flash")), "fade", if (last) ink else readable(palette[2], palette[0]), enterSeconds = 0.35f)
            }
        }

        fun outro() {
            marks(0f, total, 0.4f)
            words(b.lines.firstOrNull() ?: "THANKS FOR WATCHING", 0.5f, if (tall) 0.3f else 0.24f, if (tall) 0.15f else 0.14f, 0.2f, total, pick(s.enter), "fade", lines = if (tall) 2 else 1)
            val frames = if (tall) listOf(0.5f to 0.5f) else listOf(0.28f to 0.58f, 0.72f to 0.58f)
            frames.forEachIndexed { i, (x, y) ->
                val w = if (tall) 0.72f else 0.36f
                val h = w * b.width / b.height * 9 / 16
                step("do" to "shape", "shape" to "Rounded Rectangle", "x" to x, "y" to y, "w" to w, "h" to h, "color" to palette[1], "opacity" to 0.9, "start" to 0.6f + i * 0.15f, "end" to total, "in" to "elastic-bounce", "out" to "fade", "name" to "Video place ${i + 1}")
            }
            step("do" to "shape", "shape" to "Rounded Rectangle", "x" to 0.5, "y" to if (tall) 0.74 else 0.89, "w" to if (tall) 0.56 else 0.24, "h" to if (tall) 0.065 else 0.1, "color" to "#e62117", "start" to 1, "end" to total, "in" to "pop", "loop" to "pulse", "loop_seconds" to 1.6, "name" to "Button")
            small(b.lines.getOrNull(1) ?: "SUBSCRIBE", 0.5f, if (tall) 0.74f else 0.89f, 0.045f, 1.1f, total, "pop", 0.5f, color = "#ffffff")
        }

        fun list() {
            val lines = b.lines.ifEmpty { listOf("TOP 3", "First", "Second", "Third") }
            words(lines.first(), 0.5f, if (tall) 0.2f else 0.18f, if (tall) 0.16f else 0.15f, 0.1f, total, pick(s.enter), "fade", lines = 1)
            val rows = lines.drop(1).take(8)
            val gap = (if (tall) 0.56f else 0.62f) / max(rows.size, 3)
            rows.forEachIndexed { i, text ->
                val y = (if (tall) 0.36f else 0.4f) + i * gap
                val from = 0.7f + i * min(0.9f, (total - 1.2f) / max(1, rows.size))
                step("do" to "shape", "shape" to "Circle", "x" to 0.14, "y" to y, "w" to if (tall) 0.11 else 0.06, "h" to (if (tall) 0.11 else 0.06) * b.width / b.height, "color" to palette[1], "start" to from, "end" to total, "in" to "pop", "out" to "fade", "name" to "Number ${i + 1}")
                small("${i + 1}", 0.14f, y, 0.055f, from, total, "pop", 0.2f, color = readable(palette[2], palette[1]))
                small(text, 0.58f, y, if (tall) 0.065f else 0.06f, from + 0.1f, total, "text-slide", 0.7f, "left")
            }
        }

        fun showcase() {
            val cuts = cuts(max(1, b.media.size))
            b.media.forEachIndexed { i, id ->
                step("do" to "set", "on" to "#$id", "x" to 0.5, "y" to 0.5, "start" to cuts[i], "end" to cuts[i + 1])
                step("do" to "animate", "on" to "#$id", "slot" to "in", "id" to pick(s.hits), "seconds" to 0.55)
                step("do" to "key", "on" to "#$id", "prop" to "scale", "ease" to "linear", "keys" to JSONArray(listOf(JSONArray(listOf(cuts[i], 1.0)), JSONArray(listOf(cuts[i + 1], if (i % 2 == 0) 1.12 else 1.06)))))
            }
            marks(0f, total, 0.88f)
            b.lines.take(max(1, b.media.size)).forEachIndexed { i, text ->
                val from = if (b.lines.size > 1) cuts.getOrElse(i) { 0f } else 0.2f
                val to = if (b.lines.size > 1) cuts.getOrElse(i + 1) { total } else total
                words(text, 0.5f, if (tall) 0.8f else 0.84f, if (tall) 0.13f else 0.12f, from, to, pick(s.enter), "fade", "#ffffff", effects = s.title + fx("dropshadow", "blur" to 26, "opacity" to 0.8, "x" to 0, "y" to 4))
            }
        }

        fun contrast(color: String) = if (light(color) > 0.55f) "#101014" else "#ffffff"

        fun readable(color: String, behind: String): String = if (kotlin.math.abs(light(color) - light(behind)) >= 0.28f) color else contrast(behind)

        private fun light(color: String): Float {
            val c = AssistWords.color(color) ?: return 0.5f
            return (((c shr 16) and 255) * 0.299f + ((c shr 8) and 255) * 0.587f + (c and 255) * 0.114f) / 255f
        }
    }
}
