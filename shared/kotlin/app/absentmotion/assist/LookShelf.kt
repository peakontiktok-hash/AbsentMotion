package app.absentmotion.assist

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ln

class ReadyLook(val id: String, val words: Set<String>, private val cc: JSONArray, private val overlays: List<Pair<String, Float>>, private val subject: List<JSONObject>) {
    val onSubject: Boolean get() = subject.isNotEmpty()

    fun steps(name: String, strength: Float, start: Float, end: Float, chosen: Set<Long>, withOverlays: Boolean = true, withSubject: Boolean = true, stops: Float = 0f): List<AssistStep> = buildList {
        if (withSubject) for (id in chosen) for (e in subject) add(AssistStep.of("do" to "effect", "id" to e.getString("id"), "values" to e.optJSONObject("values"), "on" to "#$id"))
        add(AssistStep.of("do" to "adjust", "name" to "CC - $name", "start" to start, "end" to end, "opacity" to strength.coerceIn(0.05f, 1f), "effects" to if (abs(stops) < 0.06f) cc else JSONArray().also { all -> all.put(JSONObject().put("id", "absent.exposure").put("values", JSONObject().put("stops", stops).put("soft", stops > 0))); for (i in 0 until cc.length()) all.put(cc.getJSONObject(i)) }))
        if (withOverlays) for ((id, opacity) in overlays) add(AssistStep.of("do" to "overlay", "id" to id, "start" to start, "end" to end, "opacity" to (opacity * strength).coerceIn(0.03f, 1f)))
    }

    companion object {
        fun stops(pixels: IntArray): Float {
            val lights = pixels.filter { (it ushr 24) > 100 }.map { (((it shr 16) and 255) * 0.2126f + ((it shr 8) and 255) * 0.7152f + (it and 255) * 0.0722f) / 255f }.sorted()
            if (lights.size < 50) return 0f
            val middle = lights[lights.size / 2] * 0.7f + lights[lights.size * 9 / 10] * 0.3f
            return (ln(0.5f / middle.coerceAtLeast(0.03f)) / ln(2f) * 1.1f).coerceIn(-1.5f, 0.9f)
        }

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
