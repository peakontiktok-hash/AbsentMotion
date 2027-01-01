package app.absentmotion.model

import androidx.annotation.StringRes
import app.absentmotion.R

enum class OverlayGroup(@StringRes val label: Int) {
    Light(R.string.animation_category_light), Film(R.string.overlay_group_film), Weather(R.string.overlay_group_weather), Anime(R.string.overlay_group_anime), Screen(R.string.overlay_group_screen),
}

class OverlayPart(val effect: String, val values: Map<String, String> = emptyMap(), val moving: Map<String, Pair<String, String>> = emptyMap())

class Overlay(val id: String, @StringRes val label: Int, val group: OverlayGroup, val blend: String, val color: String, val parts: List<OverlayPart>)

private fun part(effect: String, vararg values: Pair<String, Any>) = OverlayPart("absent.$effect", values.filter { it.second !is Pair<*, *> }.associate { it.first to "${it.second}" },
    values.mapNotNull { (name, v) -> (v as? Pair<*, *>)?.let { name to ("${it.first}" to "${it.second}") } }.toMap())

private const val BLACK = "#ff000000"
private const val WHITE = "#ffffffff"
private const val CLEAR = "#01000000"
private const val GREY = "#ff808080"

object Overlays {
    val All: List<Overlay> = listOf(
        leak("leak-amber", R.string.overlay_leak_amber, "#ff000000", "#ffff5a1e", "#ffffd28a", 1),
        leak("leak-rose", R.string.overlay_leak_rose, "#ff000000", "#ffe0256b", "#ffffb0c8", 2),
        leak("leak-blue", R.string.overlay_leak_blue, "#ff000000", "#ff1450d8", "#ff8fe8ff", 3),
        Overlay("leak-rainbow", R.string.overlay_leak_rainbow, OverlayGroup.Light, "screen", BLACK, listOf(
            part("turbulence", "scale" to 5, "octaves" to 2, "intensity" to 1.1f, "stretch" to "0.5,2.4", "evolution" to ("0" to "2.5"), "offset" to ("0,0" to "900,120")),
            part("gradientmap", "color1" to BLACK, "color2" to "#ff7a1eff", "color3" to "#ffffb347"), part("blur", "strength" to 60))),
        Overlay("flare", R.string.overlay_flare, OverlayGroup.Light, "screen", BLACK, listOf(part("lensflare", "shine" to -0.55f, "points" to 8))),
        Overlay("rays", R.string.overlay_rays, OverlayGroup.Light, "screen", BLACK, listOf(
            part("turbulence", "scale" to 0.8f, "octaves" to 3, "evolution" to ("0" to "3"), "color2" to "#ffffe2b0"), part("levels", "inBlack" to 0.45f, "inWhite" to 0.62f),
            part("zoomstreaks", "center" to "0.15,-0.1", "zoom" to 0.6f, "r" to 2, "g" to 2, "b" to 2), part("levels", "inBlack" to 0.12f, "inWhite" to 0.6f), part("blur", "strength" to 6))),
        Overlay("bokeh", R.string.overlay_bokeh, OverlayGroup.Light, "screen", BLACK, listOf(
            part("particles", "kind" to 3, "emitter" to 2, "rate" to 14, "lifetime" to 9, "speed" to 24, "gravity" to 0, "size" to 4.5f, "color" to "#ffffd9a0", "color2" to "#ffff9fd0", "tint" to 1), part("blur", "strength" to 9))),
        Overlay("grain", R.string.overlay_grain, OverlayGroup.Film, "overlay", GREY, listOf(part("filmgrain", "amount" to 0.55f, "grainSize" to 2.4f))),
        Overlay("grain-heavy", R.string.overlay_grain_heavy, OverlayGroup.Film, "overlay", GREY, listOf(part("filmgrain", "amount" to 1, "grainSize" to 4.5f))),
        Overlay("dust", R.string.overlay_dust, OverlayGroup.Film, "screen", BLACK, listOf(
            part("particles", "kind" to 4, "emitter" to 2, "rate" to 46, "lifetime" to 7, "speed" to 22, "gravity" to -8, "size" to 0.9f, "color" to "#fffff2dc", "tint" to 1), part("blur", "strength" to 1.2f))),
        Overlay("grunge", R.string.overlay_grunge, OverlayGroup.Film, "multiply", WHITE, listOf(part("grunge", "strength" to 1, "blotches" to 0.75f, "scale" to 180, "seed" to ("0" to "60")))),
        Overlay("old-film", R.string.overlay_old_film, OverlayGroup.Film, "multiply", "#fff1e3c4", listOf(
            part("grunge", "strength" to 0.8f, "scale" to 320, "burn" to 1, "seed" to ("0" to "100")), part("filmgrain", "amount" to 0.8f, "grainSize" to 3))),
        Overlay("burn", R.string.overlay_burn, OverlayGroup.Film, "screen", BLACK, listOf(
            part("fractalridges", "scale" to 3.4f, "octaves" to 4, "evolution" to ("0" to "6"), "intensity" to 1.3f),
            part("gradientmap", "color1" to BLACK, "color2" to "#ffc22a05", "color3" to "#fffff0b0"), part("levels", "inBlack" to 0.34f, "inWhite" to 0.95f), part("blur", "strength" to 16))),
        Overlay("snow", R.string.overlay_snow, OverlayGroup.Weather, "screen", BLACK, listOf(part("particles", "kind" to 0, "emitter" to 1, "rate" to 90, "size" to 1.3f))),
        Overlay("rain", R.string.overlay_rain, OverlayGroup.Weather, "screen", BLACK, listOf(
            part("particles", "kind" to 4, "emitter" to 2, "rate" to 260, "lifetime" to 1, "speed" to 1400, "direction" to 100, "spread" to 2, "gravity" to 900, "swirl" to 0, "drag" to 0, "size" to 1.3f, "color" to "#ffcfdcf0", "tint" to 1),
            part("directionalblur", "blurLength" to 46, "angle" to 100, "spread" to 1), part("levels", "inBlack" to 0, "inWhite" to 0.14f))),
        Overlay("fog", R.string.overlay_fog, OverlayGroup.Weather, "screen", BLACK, listOf(
            part("clouds", "scale" to 2.6f, "contrast" to 1.4f, "color2" to "#ff9aa4b4", "offset" to ("0,0" to "700,40"), "parallax" to ("0,0" to "-300,90")), part("blur", "strength" to 24))),
        Overlay("petals", R.string.overlay_petals, OverlayGroup.Weather, "normal", CLEAR, listOf(
            part("particles", "kind" to 7, "emitter" to 1, "rate" to 22, "gravity" to 90, "wind" to 120, "size" to 1.7f, "color" to "#ffffb7d0", "color2" to "#fffff0f5", "tint" to 1))),
        Overlay("embers", R.string.overlay_embers, OverlayGroup.Weather, "screen", BLACK, listOf(
            part("particles", "kind" to 1, "emitter" to 2, "rate" to 60, "gravity" to -160, "speed" to 90, "lifetime" to 4, "size" to 0.9f, "color" to "#ffffa23c", "color2" to "#ffff4a1a", "tint" to 1), part("deepglow"))),
        Overlay("focus-lines", R.string.overlay_focus_lines, OverlayGroup.Anime, "screen", BLACK, listOf(
            part("static", "amount" to 1, "grain" to 9), part("levels", "inBlack" to 0.955f, "inWhite" to 0.99f), part("zoomstreaks", "center" to "0.5,0.5", "zoom" to 0.45f, "r" to 1, "g" to 1, "b" to 1), part("levels", "inBlack" to 0.45f, "inWhite" to 0.9f))),
        Overlay("halftone", R.string.overlay_halftone, OverlayGroup.Anime, "overlay", GREY, listOf(
            part("turbulence", "scale" to 4, "octaves" to 2, "evolution" to ("0" to "3")), part("halftone"))),
        Overlay("bolt", R.string.overlay_bolt, OverlayGroup.Anime, "screen", BLACK, listOf(
            part("lightning", "from" to "0.3,-0.05", "to" to "0.7,1.05", "width" to 7, "jag" to 0.24f, "glow" to 2.4f, "evolution" to ("0" to "60")))),
        Overlay("stars", R.string.overlay_stars, OverlayGroup.Anime, "screen", BLACK, listOf(
            part("particles", "kind" to 6, "emitter" to 2, "rate" to 26, "gravity" to 0, "speed" to 12, "size" to 1.6f, "color" to "#ffffffff", "color2" to "#ffffe58a", "tint" to 1), part("softglow"))),
        Overlay("vhs", R.string.overlay_vhs, OverlayGroup.Screen, "overlay", GREY, listOf(part("static", "amount" to 0.5f, "grain" to 2.4f), part("directionalblur", "blurLength" to 9), part("scanlines", "spacing" to 5, "darkness" to 0.5f))),
        Overlay("static", R.string.overlay_static, OverlayGroup.Screen, "screen", "#ff303030", listOf(part("static", "amount" to 0.9f, "grain" to 3))),
        Overlay("scanlines", R.string.overlay_scanlines, OverlayGroup.Screen, "multiply", WHITE, listOf(part("scanlines", "spacing" to 7, "darkness" to 0.55f))),
    )

    fun find(id: String?): Overlay? = All.firstOrNull { it.id == id }
}

private fun leak(id: String, @StringRes label: Int, low: String, mid: String, high: String, seed: Int) = Overlay(id, label, OverlayGroup.Light, "screen", BLACK, listOf(
    part("turbulence", "scale" to 6, "octaves" to 2, "seed" to seed, "stretch" to "0.55,2.2", "evolution" to ("0" to "2.2"), "offset" to ("0,0" to "${700 * if (seed % 2 == 0) -1 else 1},160")),
    part("gradientmap", "color1" to low, "color2" to mid, "color3" to high), part("levels", "inBlack" to 0.14f, "inWhite" to 0.68f), part("blur", "strength" to 70),
))

fun Overlay.layerNode(attrs: Map<String, String>, width: Int, height: Int, effect: (String) -> XmlNode?): XmlNode = XmlNode(
    "shape", attrs + mapOf("fillType" to "color", "s" to ".rect") + (if (blend == "normal") emptyMap() else mapOf("blending" to blend)), listOf(
        XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(width / 2f, height / 2f, 0f)))))),
        XmlNode("fillColor", mapOf("value" to color)),
        XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to formatFloats(floatArrayOf(width / 2f, height / 2f)))),
    ) + parts.mapNotNull { p ->
        effect(p.effect)?.let { node ->
            node.copy(children = node.children.map { child ->
                val name = child["name"]
                val moved = p.moving[name]
                when {
                    child.name != "property" -> child
                    moved != null -> child.withKeyframes(listOf(Keyframe(0f, moved.first), Keyframe(1f, moved.second)))
                    name in p.values -> child.with("value", p.values.getValue(name!!))
                    else -> child
                }
            })
        }
    },
)
