package app.absentmotion.assist

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class ReadyLook(val id: String, val words: Set<String>, private val cc: JSONArray, private val overlays: List<Pair<String, Float>>, private val subject: List<JSONObject>) {
    val onSubject: Boolean get() = subject.isNotEmpty()

    fun steps(name: String, strength: Float, start: Float, end: Float, chosen: Set<Long>, withOverlays: Boolean = true, withSubject: Boolean = true): List<AssistStep> = buildList {
        if (withSubject) for (id in chosen) for (e in subject) add(AssistStep.of("do" to "effect", "id" to e.getString("id"), "values" to e.optJSONObject("values"), "on" to "#$id"))
        add(AssistStep.of("do" to "adjust", "name" to "CC - $name", "start" to start, "end" to end, "opacity" to strength.coerceIn(0.05f, 1f), "effects" to cc))
        if (withOverlays) for ((id, opacity) in overlays) add(AssistStep.of("do" to "overlay", "id" to id, "start" to start, "end" to end, "opacity" to (opacity * strength).coerceIn(0.03f, 1f)))
    }

    companion object {
        fun read(context: Context): List<ReadyLook> {
            val all = JSONArray(context.assets.open("assist/looks.json").use { it.readBytes() }.toString(Charsets.UTF_8))
            return List(all.length()) { all.getJSONObject(it) }.map { l ->
                val over = l.getJSONArray("overlays")
                val own = l.getJSONArray("subject")
                ReadyLook(l.getString("id"), l.getString("words").split(' ').toSet() + l.getString("id").split('-'), l.getJSONArray("cc"),
                    List(over.length()) { over.getJSONObject(it) }.map { it.getString("id") to it.getDouble("opacity").toFloat() }, List(own.length()) { own.getJSONObject(it) })
            }
        }
    }
}
