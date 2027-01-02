package app.absentmotion.assist

import org.json.JSONArray
import org.json.JSONObject

class AgentAnswer(val data: JSONObject, val pictures: List<Pair<String, String>> = emptyList())

interface AgentBody {
    fun state(): JSONObject
    suspend fun use(call: AgentCall): AgentAnswer
}

class AgentTalk(private val link: AgentLink, private val body: AgentBody) {
    private val kept = ArrayList<JSONObject>()

    val length: Int get() = kept.size

    suspend fun ask(text: String, picture: String? = null, told: (String) -> Unit, doing: (AgentCall?) -> Unit): String {
        val mark = kept.size
        kept += JSONObject().put("role", "user").put("content", "PROJECT ${body.state()}\n\n$text")
        if (picture != null) kept += pictures(REFERENCE, listOf(picture))
        try {
            var last = ""
            repeat(ROUNDS) { round ->
                doing(null)
                val reply = link.reply(messages())
                kept += reply.message
                if (reply.say.isNotBlank()) { last = reply.say; told(reply.say) }
                if (reply.calls.isEmpty()) return last
                val pictures = ArrayList<Pair<String, String>>()
                for (call in reply.calls) {
                    doing(call)
                    val answer = try { body.use(call) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { AgentAnswer(JSONObject().put("ok", false).put("error", "this did not work")) }
                    pictures += answer.pictures
                    kept += JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", answer.data.toString().take(RESULT))
                }
                if (pictures.isNotEmpty()) kept += pictures("Pictures you asked for: " + pictures.joinToString { it.first }, pictures.take(PICTURES).map { it.second })
                if (round == ROUNDS - 2) kept += JSONObject().put("role", "user").put("content", "Finish now: tell me shortly what you did.")
            }
            return last
        } catch (e: Throwable) {
            while (kept.size > mark) kept.removeAt(kept.lastIndex)
            throw e
        }
    }

    fun messages(): JSONArray {
        var from = 0
        fun size(m: JSONObject) = when (val c = m.opt("content")) { is JSONArray -> 600; else -> c.toString().length } + (m.optJSONArray("tool_calls")?.toString()?.length ?: 0)
        var total = kept.sumOf(::size)
        val starts = kept.indices.filter { kept[it].optString("role") == "user" && kept[it].opt("content").let { c -> c is String && c.startsWith("PROJECT ") } }
        for (next in starts.drop(1)) {
            if (total <= ROOM && kept.size - from <= MOST) break
            total -= (from until next).sumOf { size(kept[it]) }
            from = next
        }
        var room = PICTURES
        val shown = HashSet<Int>()
        val reference = (from until kept.size).lastOrNull { (kept[it].opt("content") as? JSONArray)?.optJSONObject(0)?.optString("text") == REFERENCE }?.also { shown += it; room-- }
        for (i in kept.indices.reversed()) { val parts = kept[i].opt("content") as? JSONArray ?: continue; if (i == reference) continue; if (parts.length() - 1 > room) break; room -= parts.length() - 1; shown += i }
        return JSONArray(kept.subList(from, kept.size).mapIndexed { i, m ->
            if (m.opt("content") is JSONArray && from + i !in shown) JSONObject().put("role", "user").put("content", "(older pictures are gone; look again if you need them)") else m
        })
    }

    private fun pictures(text: String, all: List<String>) = JSONObject().put("role", "user").put("content", JSONArray().also { parts ->
        parts.put(JSONObject().put("type", "text").put("text", text))
        for (data in all) parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", data)))
    })

    companion object {
        const val ROUNDS = 14
        const val PICTURES = 4
        const val REFERENCE = "Reference picture the person attached. It shows what they want."
        private const val RESULT = 20_000
        private const val ROOM = 90_000
        private const val MOST = 70
    }
}
