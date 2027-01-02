package app.absentmotion.assist

import org.json.JSONArray
import org.json.JSONObject

const val ASSIST_STEPS = 120

class AssistStep(val json: JSONObject) {
    val kind: String get() = json.optString("do").lowercase().let { Same[it] ?: it }
    val id: String get() = json.optString("id")
    val on: String get() = json.optString("on", "selected").ifBlank { "selected" }

    companion object {
        val Kinds = setOf("text", "shape", "background", "overlay", "effect", "adjust", "animate", "transition", "camera", "set", "key", "remove", "uneffect", "length", "color", "marker", "tune", "split", "light", "null", "parent", "group", "ungroup", "order", "duplicate", "trim", "speed", "mask", "stagger", "style", "hit", "graph", "unkey")
        private val Same = mapOf("keyframe" to "key", "keyframes" to "key", "keys" to "key", "cut" to "split", "cuts" to "split", "delete" to "remove", "adjustment" to "adjust", "nullobj" to "null", "link" to "parent", "punch" to "hit", "impact" to "hit", "ease" to "graph", "curve" to "graph", "copy" to "duplicate", "clip" to "mask", "offset" to "stagger", "effects" to "effect", "animation" to "animate")

        fun of(vararg values: Pair<String, Any?>): AssistStep = AssistStep(JSONObject().also { o -> values.forEach { (k, v) -> if (v != null) o.put(k, v) } })

        fun read(array: JSONArray?): List<AssistStep> = List(minOf(array?.length() ?: 0, ASSIST_STEPS)) { array?.optJSONObject(it) }.mapNotNull { json -> json?.let(::AssistStep)?.takeIf { it.kind in Kinds } }
    }
}
