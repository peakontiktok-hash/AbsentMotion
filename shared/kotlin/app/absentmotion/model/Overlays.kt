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
        footage("leak-amber", R.string.overlay_leak_amber, OverlayGroup.Light, 0, "#ffff5a14", "#ffffd9a0"),
        footage("leak-rose", R.string.overlay_leak_rose, OverlayGroup.Light, 0, "#ffe0256b", "#ffffc0d8", "seed" to 4f),
        footage("leak-blue", R.string.overlay_leak_blue, OverlayGroup.Light, 0, "#ff1450d8", "#ff8fe8ff", "seed" to 9f),
        footage("leak-rainbow", R.string.overlay_leak_rainbow, OverlayGroup.Light, 0, "#ff8a2bff", "#ffff9a3c", "seed" to 13f),
        footage("prism", R.string.overlay_prism, OverlayGroup.Light, 9, "#ffffffff", "#ffffffff"),
        footage("streak", R.string.overlay_streak, OverlayGroup.Light, 10, "#ff2f7dff", "#ffdcebff"),
        footage("water", R.string.overlay_water, OverlayGroup.Light, 11, "#ff2a8fd0", "#fff0ffff"),
        Overlay("flare", R.string.overlay_flare, OverlayGroup.Light, "screen", BLACK, listOf(part("lensflare", "shine" to -0.55f, "points" to 8))),
        footage("rays", R.string.overlay_rays, OverlayGroup.Light, 1, "#ffffb066", "#fffff0d0"),
        footage("bokeh", R.string.overlay_bokeh, OverlayGroup.Light, 2, "#ffff9a4a", "#ff9fd0ff"),
        Overlay("grain", R.string.overlay_grain, OverlayGroup.Film, "overlay", GREY, listOf(part("filmgrain", "amount" to 0.55f, "grainSize" to 2.4f))),
        Overlay("grain-heavy", R.string.overlay_grain_heavy, OverlayGroup.Film, "overlay", GREY, listOf(part("filmgrain", "amount" to 1, "grainSize" to 4.5f))),
        footage("dust", R.string.overlay_dust, OverlayGroup.Film, 3, "#ffffffff", "#fffff2dc"),
        Overlay("grunge", R.string.overlay_grunge, OverlayGroup.Film, "multiply", WHITE, listOf(part("grunge", "strength" to 1, "blotches" to 0.75f, "scale" to 180, "seed" to ("0" to "60")))),
        Overlay("old-film", R.string.overlay_old_film, OverlayGroup.Film, "multiply", "#fff1e3c4", listOf(
            part("grunge", "strength" to 0.8f, "scale" to 320, "burn" to 1, "seed" to ("0" to "100")), part("filmgrain", "amount" to 0.8f, "grainSize" to 3))),
        footage("burn", R.string.overlay_burn, OverlayGroup.Film, 8, "#ffff3a08", "#ffffe9a8"),
        footage("snow", R.string.overlay_snow, OverlayGroup.Weather, 6, "#ffffffff", "#ffffffff"),
        footage("rain", R.string.overlay_rain, OverlayGroup.Weather, 5, "#ffa9bdd6", "#ffe8f2ff"),
        footage("fog", R.string.overlay_fog, OverlayGroup.Weather, 4, "#ff7f8a99", "#ffe6ecf2", "speed" to 0.6f, "zoom" to 1.8f),
        footage("smoke", R.string.overlay_smoke, OverlayGroup.Weather, 4, "#ff7f8a99", "#ffffffff", "speed" to 1.4f, "seed" to 5f),
        Overlay("petals", R.string.overlay_petals, OverlayGroup.Weather, "normal", CLEAR, listOf(
            part("particles", "kind" to 7, "emitter" to 1, "rate" to 22, "gravity" to 90, "wind" to 120, "size" to 1.7f, "color" to "#ffffb7d0", "color2" to "#fffff0f5", "tint" to 1))),
        footage("embers", R.string.overlay_embers, OverlayGroup.Weather, 7, "#ffff4a12", "#ffffc35a"),
        footage("focus-lines", R.string.overlay_focus_lines, OverlayGroup.Anime, 13, "#ffffffff", "#ffffffff"),
        footage("halftone", R.string.overlay_halftone, OverlayGroup.Anime, 12, "#ffffffff", "#ffffffff"),
        Overlay("bolt", R.string.overlay_bolt, OverlayGroup.Anime, "screen", BLACK, listOf(
            part("lightning", "from" to "0.3,-0.05", "to" to "0.7,1.05", "width" to 7, "jag" to 0.24f, "glow" to 2.4f, "evolution" to ("0" to "60")))),
        footage("stars", R.string.overlay_stars, OverlayGroup.Anime, 15, "#ffffd070", "#ffffffff"),
        footage("vhs", R.string.overlay_vhs, OverlayGroup.Screen, 14, "#ffffffff", "#ffffffff"),
        Overlay("static", R.string.overlay_static, OverlayGroup.Screen, "screen", "#ff303030", listOf(part("static", "amount" to 0.9f, "grain" to 3))),
        Overlay("scanlines", R.string.overlay_scanlines, OverlayGroup.Screen, "multiply", WHITE, listOf(part("scanlines", "spacing" to 7, "darkness" to 0.55f))),
    )

    fun find(id: String?): Overlay? = All.firstOrNull { it.id == id }
}

private fun footage(id: String, @StringRes label: Int, group: OverlayGroup, kind: Int, color1: String, color2: String, vararg more: Pair<String, Any>) =
    Overlay(id, label, group, "screen", BLACK, listOf(part("footage", "kind" to kind, "color1" to color1, "color2" to color2, *more)))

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
