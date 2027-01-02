package app.absentmotion.assist

import org.json.JSONArray
import org.json.JSONObject

const val ASSIST_STEPS = 120

class AssistStep(val json: JSONObject) {
    val kind: String get() = json.optString("do")
    val id: String get() = json.optString("id")
    val on: String get() = json.optString("on", "selected").ifBlank { "selected" }

    companion object {
        val Kinds = setOf("text", "shape", "background", "overlay", "effect", "adjust", "animate", "transition", "camera", "set", "key", "remove", "uneffect", "length", "color", "marker", "tune", "split", "light")

        fun of(vararg values: Pair<String, Any?>): AssistStep = AssistStep(JSONObject().also { o -> values.forEach { (k, v) -> if (v != null) o.put(k, v) } })

        fun read(array: JSONArray?): List<AssistStep> = List(minOf(array?.length() ?: 0, ASSIST_STEPS)) { array?.optJSONObject(it) }.mapNotNull { json -> json?.takeIf { it.optString("do") in Kinds }?.let(::AssistStep) }
    }
}
