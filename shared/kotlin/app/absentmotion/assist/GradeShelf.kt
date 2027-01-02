package app.absentmotion.assist

import android.content.Context
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Layer
import app.absentmotion.model.effects
import app.absentmotion.model.isKeyframed
import app.absentmotion.room.RoomCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

internal class Grade(val id: String, val name: String, val author: String, val effects: JSONArray, val tags: List<String>, val likes: Int) {
    val own: Boolean get() = author.isEmpty()

    fun steps(seconds: Float): List<AssistStep> = listOf(AssistStep.of("do" to "adjust", "name" to "CC - $name", "start" to 0, "end" to seconds, "effects" to effects))
}

internal class GradeTrouble(val status: Int) : java.io.IOException("$status")

internal class GradeShelf(private val context: Context, private val server: String, private val filter: AssistFilter) {
    private val prefs = context.getSharedPreferences("grades", Context.MODE_PRIVATE)
    val liked: Set<String> get() = prefs.getStringSet("liked", emptySet())!!
    private val hidden: Set<String> get() = prefs.getStringSet("hidden", emptySet())!!
    val mine: Map<String, String> get() = prefs.getStringSet("mine", emptySet())!!.mapNotNull { it.split(' ').takeIf { p -> p.size == 2 }?.let { (a, b) -> a to b } }.toMap()

    fun starter(): List<Grade> = JSONArray(context.assets.open("assist/cc.json").use { it.readBytes() }.toString(Charsets.UTF_8)).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { Grade(it.getString("id"), it.getString("name"), "", it.getJSONArray("effects"), words(it.optJSONArray("tags")), 0) }

    private fun words(a: JSONArray?) = List(a?.length() ?: 0) { a!!.optString(it) }

    suspend fun page(sort: String, search: String, page: Int): Pair<List<Grade>, Boolean> {
        val json = call("cc?sort=$sort&page=$page&q=" + URLEncoder.encode(search, "UTF-8"), null)
        val list = json.getJSONArray("items")
        return List(list.length()) { list.getJSONObject(it) }.filter { it.getString("id") !in hidden }.mapNotNull { o ->
            val name = o.getString("name")
            val author = o.getString("author")
            if (filter.check(name).hits > 0 || filter.check(author).hits > 0) null else Grade(o.getString("id"), name, author.ifEmpty { "Guest" }, o.getJSONArray("effects"), words(o.optJSONArray("tags")), o.optInt("likes"))
        } to json.optBoolean("more")
    }

    suspend fun publish(name: String, author: String, effects: JSONArray) {
        if (filter.check(name, personal = true).hits > 0 || filter.check(author, personal = true).hits > 0) throw GradeTrouble(400)
        val secret = app.absentmotion.room.RoomCrypto.bytes(16).joinToString("") { "%02x".format(it) }
        val made = call("cc", JSONObject().put("name", name).put("author", author).put("effects", effects).put("secret", secret))
        prefs.edit().putStringSet("mine", prefs.getStringSet("mine", emptySet())!! + "${made.getString("id")} $secret").apply()
    }

    suspend fun like(grade: Grade): Boolean {
        val on = grade.id !in liked
        prefs.edit().putStringSet("liked", if (on) liked + grade.id else liked - grade.id).apply()
        call("cc/${grade.id}/" + if (on) "like" else "unlike", JSONObject())
        return on
    }

    suspend fun used(grade: Grade) { runCatching { call("cc/${grade.id}/use", JSONObject()) } }

    suspend fun report(grade: Grade) { prefs.edit().putStringSet("hidden", hidden + grade.id).apply(); call("cc/${grade.id}/report", JSONObject()) }

    suspend fun remove(grade: Grade) {
        val secret = mine[grade.id] ?: return
        call("cc/${grade.id}/drop", JSONObject().put("secret", secret))
        prefs.edit().putStringSet("mine", prefs.getStringSet("mine", emptySet())!! - "${grade.id} $secret").apply()
    }

    private suspend fun call(path: String, body: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        val host = RoomCode.cleanServer(server) ?: throw GradeTrouble(0)
        val c = URI("https://$host/$path").toURL().openConnection() as HttpsURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.useCaches = false
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "AbsentMotion")
            if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val status = c.responseCode
            if (status !in 200..299) throw GradeTrouble(status)
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input -> val buffer = ByteArray(8192); while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > 1 shl 20) throw GradeTrouble(413) } }
            JSONObject(out.toString("UTF-8"))
        } finally { c.disconnect() }
    }

    companion object {
        private val Also = setOf("deepglow", "softglow", "glow", "lightglow", "warmglow", "darkglow", "innerglow", "vignette", "filmgrain", "noise", "sharpen", "unsharpmask", "posterize", "fade").map { "absent.$it" }.toSet()

        fun read(layer: Layer?, catalog: EffectCatalog): JSONArray? {
            val out = JSONArray()
            for (e in layer?.effects.orEmpty()) {
                val id = e["id"] ?: continue
                val definition = catalog.find(id) ?: continue
                if (e["hidden"] == "true" || definition.category != "color" && id !in Also || id == "absent.colormatch") continue
                val values = JSONObject()
                for (p in definition.params) {
                    val node = e.children.firstOrNull { it.name == "property" && it["name"] == p.id } ?: continue
                    val text = (if (node.isKeyframed) node.children.firstOrNull()?.get("v") else node["value"]) ?: continue
                    when { text == "true" || text == "false" -> values.put(p.id, text == "true"); text.toDoubleOrNull() != null -> values.put(p.id, text.toDouble()); else -> values.put(p.id, text) }
                }
                out.put(JSONObject().put("id", id).put("values", values))
                if (out.length() == 14) break
            }
            return out.takeIf { it.length() > 0 }
        }
    }
}
