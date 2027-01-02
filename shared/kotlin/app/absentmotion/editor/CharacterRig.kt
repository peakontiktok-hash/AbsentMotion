package app.absentmotion.editor

import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Easing
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.addEffect
import app.absentmotion.model.effectProperty
import app.absentmotion.model.formatFloats
import app.absentmotion.model.withKeyframes
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class RigPart(val head: Boolean) {
    BackHair(true), FrontHair(true), Headwear(true), Face(true), Iris(true), Brow(true), EyeWhite(true), Lash(true), Eye(true), Eyewear(true), Ear(true), Earwear(true), Nose(true), Mouth(true),
    Neck(false), Neckwear(false), Top(false), Arm(false), Bottom(false), Leg(false), Foot(false), Tail(false), Wing(false), Other(false);

    val blinks: Boolean get() = this == Iris || this == EyeWhite || this == Lash || this == Eye
}

internal class RigMoves(val blink: Boolean = true, val breathe: Boolean = true, val hair: Boolean = true, val head: Boolean = true, val talk: Boolean = false)
internal class RigBox(val left: Float, val top: Float, val right: Float, val bottom: Float) { val x get() = (left + right) / 2; val y get() = (top + bottom) / 2 }

private val RigWords: List<Pair<RigPart, List<String>>> = listOf(
    RigPart.BackHair to listOf("back hair", "hair back", "hairb", "rear hair", "hair behind"), RigPart.FrontHair to listOf("front hair", "hair front", "hairf", "bangs", "fringe", "side hair", "hair"),
    RigPart.Eyewear to listOf("eyewear", "glasses"), RigPart.Earwear to listOf("earwear", "earring"), RigPart.Headwear to listOf("headwear", "hat", "cap", "crown", "horn", "halo", "ribbon", "hairpin"),
    RigPart.Neckwear to listOf("neckwear", "necklace", "tie", "collar", "scarf"), RigPart.Brow to listOf("eyebrow", "brow"), RigPart.Lash to listOf("eyelash", "lash", "eyelid"), RigPart.Iris to listOf("irides", "iris", "pupil", "eyeball"),
    RigPart.EyeWhite to listOf("eyewhite", "eye white", "sclera"), RigPart.Eye to listOf("eye", "eyes"), RigPart.Nose to listOf("nose"), RigPart.Mouth to listOf("mouth", "lips", "teeth", "tongue"), RigPart.Foot to listOf("footwear", "foot", "feet", "shoe", "shoes", "boot", "boots"),
    RigPart.Leg to listOf("legwear", "leg", "legs", "thigh", "shin", "stocking"), RigPart.Bottom to listOf("bottomwear", "skirt", "pants", "shorts", "hips"), RigPart.Arm to listOf("handwear", "arm", "arms", "hand", "hands", "forearm", "sleeve", "glove"),
    RigPart.Tail to listOf("tail"), RigPart.Wing to listOf("wings", "wing"), RigPart.Ear to listOf("ears", "ear"), RigPart.Neck to listOf("neck"), RigPart.Top to listOf("topwear", "torso", "body", "chest", "shirt", "dress", "jacket", "coat"), RigPart.Face to listOf("face", "head", "skin"),
)

internal fun rigPartOf(name: String): RigPart {
    val words = " " + name.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().replace(Regex("[^a-z]+"), " ").trim() + " "
    return RigWords.firstOrNull { (_, list) -> list.any { " $it " in words } }?.first ?: RigPart.Other
}

internal class CharacterRig(private val effects: EffectCatalog, private val bodyName: String, private val headName: String) {
    fun rig(scene: Scene, boxes: Map<Long, RigBox>, moves: RigMoves): Pair<Scene, Int> {
        val parts = scene.layers.filter { it.id in boxes }.associate { it.id to rigPartOf(it.label) }
        if (parts.values.count { it != RigPart.Other } < 2) return scene to 0
        fun around(pick: (RigPart) -> Boolean): RigBox? = boxes.filterKeys { id -> parts[id]?.let(pick) == true }.values.toList().takeIf { it.isNotEmpty() }?.let { l -> RigBox(l.minOf { it.left }, l.minOf { it.top }, l.maxOf { it.right }, l.maxOf { it.bottom }) }
        val whole = around { true }!!
        val face = around { it == RigPart.Face } ?: around { it.head && it != RigPart.BackHair }
        val top = around { it == RigPart.Top }
        val neck = face?.let { f -> f.x to (f.bottom - (f.bottom - f.top) * 0.08f) } ?: top?.let { it.x to it.top }
        val hips = (top?.x ?: whole.x) to (around { it == RigPart.Bottom }?.let { it.top + (it.bottom - it.top) * 0.15f } ?: top?.bottom ?: whole.bottom)
        val end = scene.totalTime.coerceAtLeast(1000)
        var s = scene
        fun holder(name: String, at: Pair<Float, Float>, parent: Long?): Long {
            val id = s.freeLayerId()
            s = s.add(Layer(XmlNode("nullobj", linkedMapOf("id" to "$id", "label" to name, "startTime" to "0", "endTime" to "$end"), listOf(XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(at.first, at.second, 0f)))))))))
            )
            if (parent != null) s = s.parented(listOf(id), parent, 0).first
            return id
        }
        val body = holder(bodyName, hips, null)
        val head = if (face != null && neck != null) holder(headName, neck, body) else null
        val eyes = boxes.filterKeys { parts[it]?.blinks == true }
        for ((id, part) in parts) {
            val box = boxes.getValue(id)
            val tall = box.bottom - box.top
            val pivot = when (part) {
                RigPart.BackHair, RigPart.FrontHair -> box.x to box.top + tall * 0.12f
                RigPart.Arm, RigPart.Leg, RigPart.Bottom, RigPart.Neckwear, RigPart.Earwear -> box.x to box.top + tall * 0.06f
                RigPart.Top, RigPart.Neck -> box.x to box.bottom
                RigPart.Tail, RigPart.Wing -> hips.first.coerceIn(box.left, box.right) to (if (part == RigPart.Tail) hips.second else box.y).coerceIn(box.top, box.bottom)
                RigPart.Foot -> box.x to box.top
                RigPart.Iris, RigPart.EyeWhite, RigPart.Lash, RigPart.Eye -> eyes.values.filter { kotlin.math.abs(it.x - box.x) < (box.right - box.left) * 0.8f + 1f }.let { near -> box.x to near.maxOf { it.bottom } - (near.maxOf { it.bottom } - near.minOf { it.top }) * 0.18f }
                else -> box.x to box.y
            }
            s.layer(id)?.let { l -> s = s.withPivotMoved(id, 0, pivot.first - l.location[0], pivot.second - l.location[1]) }
            val parent = if (part.head && head != null) head else body
            s = s.parented(listOf(id), parent, 0).first
        }
        val seconds = end / 1000f
        fun waves(period: Float, phase: Float, value: (Float) -> FloatArray): List<Keyframe> {
            val steps = (seconds / (period / 4)).roundToInt().coerceIn(2, 600)
            return List(steps + 1) { i -> val u = i.toFloat() / steps; Keyframe(u, formatFloats(value(sin((u * seconds / period + phase) * 2 * PI).toFloat())), Soft) }
        }
        fun move(id: Long, ref: PropRef, keys: List<Keyframe>) { s = s.update(id) { l -> l.withElement(ref, (l.element(ref) ?: XmlNode(ref.name)).withKeyframes(keys)) } }
        fun swing(id: Long, angle: Float, hz: Float, phase: Float) {
            val node = effects.find("absent.swing")?.instance() ?: return
            val set = mapOf("angle1" to -angle, "angle2" to angle, "freq" to hz, "phase" to phase)
            val tuned = node.copy(children = node.children.map { p -> set[p["name"]]?.let { p.with("value", formatFloats(floatArrayOf(it))) } ?: p })
            if (tuned.effectProperty("freq") != null) s = s.update(id) { it.addEffect(tuned) }
        }
        val scaleOf = { id: Long -> s.layer(id)?.transform("scale", 1f, 1f) ?: floatArrayOf(1f, 1f) }
        if (moves.breathe) {
            for ((id, part) in parts) if (part == RigPart.Top) { val k = scaleOf(id); move(id, PropRef.Scale, waves(3.6f, -0.25f) { v -> floatArrayOf(k[0] * (1 + 0.004f * (v + 1)), k.getOrElse(1) { k[0] } * (1 + 0.009f * (v + 1))) }) }
            if (head != null) { val at = s.layer(head)!!.location; move(head, PropRef.Location, waves(3.6f, -0.25f) { v -> floatArrayOf(at[0], at[1] - (whole.bottom - whole.top) * 0.0035f * (v + 1), 0f) }) }
        }
        if (moves.head && head != null) move(head, PropRef.Rotation, waves(5.2f, 0f) { v -> floatArrayOf(1.6f * v) })
        if (moves.hair) parts.entries.forEachIndexed { i, (id, part) ->
            when (part) { RigPart.FrontHair -> swing(id, 0.9f, 0.28f, 0.1f * i); RigPart.BackHair -> swing(id, 1.8f, 0.24f, 0.25f); RigPart.Tail -> swing(id, 6f, 0.4f, 0f); RigPart.Wing -> swing(id, 3f, 0.35f, 0f); RigPart.Earwear, RigPart.Neckwear -> swing(id, 3f, 0.3f, 0.15f); RigPart.Bottom -> swing(id, 0.6f, 0.28f, 0.3f); RigPart.Arm -> swing(id, 1.1f, 0.19f, if (i % 2 == 0) 0f else 0.5f); else -> {} }
        }
        if (moves.blink) for (id in eyes.keys) {
            val k = scaleOf(id)
            val open = formatFloats(floatArrayOf(k[0], k.getOrElse(1) { k[0] }))
            val shut = formatFloats(floatArrayOf(k[0], k.getOrElse(1) { k[0] } * if (parts[id] == RigPart.Lash) 0.35f else 0.04f))
            val keys = arrayListOf(Keyframe(0f, open))
            var t = 1.3f
            var n = 0
            while (t + 0.25f < seconds) { keys += Keyframe(t / seconds, open); keys += Keyframe((t + 0.07f) / seconds, shut); keys += Keyframe((t + 0.1f) / seconds, shut); keys += Keyframe((t + 0.2f) / seconds, open); t += if (n++ % 4 == 2) 0.35f else 2.1f + (n * 37 % 10) * 0.13f }
            if (keys.size > 1) move(id, PropRef.Scale, keys + Keyframe(1f, open))
        }
        if (moves.talk) for ((id, part) in parts) if (part == RigPart.Mouth) effects.find("absent.audioreact")?.instance()?.let { node -> s = s.update(id) { it.addEffect(node.copy(children = node.children.map { p -> if (p["name"] == "scale") p.with("value", "0.450000") else p })) } }
        return s to parts.values.count { it != RigPart.Other }
    }

    private companion object { val Soft = Easing("cubicBezier", listOf(0.37f, 0f, 0.63f, 1f)).toString() }
}
