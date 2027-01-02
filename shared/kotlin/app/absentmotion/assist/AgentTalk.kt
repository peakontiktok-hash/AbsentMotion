package app.absentmotion.assist

import org.json.JSONArray
import org.json.JSONObject

class AgentAnswer(val data: JSONObject, val pictures: List<Pair<String, String>> = emptyList())

interface AgentBody {
    fun state(): JSONObject
    suspend fun use(call: AgentCall): AgentAnswer
    fun missing(text: String): List<String> = emptyList()
}

class AgentTalk(private val link: AgentLink, private val body: AgentBody, private val now: () -> Long = System::currentTimeMillis) {
    private val kept = ArrayList<JSONObject>()

    val length: Int get() = kept.size

    suspend fun ask(text: String, picture: String? = null, told: (String) -> Unit, doing: (AgentCall?) -> Unit): String {
        val mark = kept.size
        settle()
        kept += JSONObject().put("role", "user").put("content", "PROJECT ${body.state()}\n\n$text")
        if (picture != null) kept += pictures(REFERENCE, listOf(picture))
        val start = now()
        var last = ""
        var worked = false
        var checked = 0
        var repeated = 0
        var before = ""
        try {
            for (round in 0 until ROUNDS) {
                doing(null)
                val late = round >= ROUNDS - 2 || now() - start > MOST_MS
                if (late) kept += user("Stop working now. Tell me in one or two sentences what you did and what is still open. Do not use tools.")
                val reply = try { link.reply(messages()) } catch (e: AgentFailure) {
                    if (!worked || e.trouble == AgentTrouble.Key) throw e
                    while (kept.size > mark + 1 && kept.last().optString("role") == "user" && kept.last().opt("content") is String && !kept.last().getString("content").startsWith("PROJECT ")) kept.removeAt(kept.lastIndex)
                    kept += JSONObject().put("role", "assistant").put("content", "(stopped early)")
                    throw AgentStopped(e.trouble)
                }
                kept += reply.message
                if (reply.calls.isEmpty() || late) {
                    if (reply.calls.isNotEmpty()) { kept.removeAt(kept.lastIndex); kept += JSONObject().put("role", "assistant").put("content", reply.say.ifBlank { "Done." }) }
                    val open = if (late || checked >= 2) emptyList() else body.missing(text)
                    if (worked && open.isNotEmpty()) {
                        checked++
                        kept += user("You are not finished. The person also asked for: ${open.joinToString()}. Their words were: \"${text.take(900)}\". Do the missing parts now with the edit tool, then answer.")
                        continue
                    }
                    if (reply.say.isNotBlank()) { last = reply.say; told(reply.say) }
                    return last
                }
                if (reply.say.isNotBlank()) { last = reply.say; told(reply.say) }
                val same = reply.calls.joinToString { it.name + it.args }
                repeated = if (same == before) repeated + 1 else 0
                before = same
                val pictures = ArrayList<Pair<String, String>>()
                for (call in reply.calls) {
                    doing(call)
                    val answer = if (repeated >= 2) AgentAnswer(JSONObject().put("ok", false).put("error", "you already did exactly this; do something else or finish")) else
                        try { body.use(call) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { AgentAnswer(JSONObject().put("ok", false).put("error", "this did not work")) }
                    if (call.name == "edit" || call.name == "add") worked = true
                    pictures += answer.pictures
                    kept += JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", answer.data.toString().take(RESULT))
                }
                if (pictures.isNotEmpty()) kept += pictures("Pictures you asked for: " + pictures.joinToString { it.first }, pictures.take(PICTURES).map { it.second })
            }
            return last
        } catch (e: AgentStopped) { throw AgentFailure(e.trouble) } catch (e: Throwable) {
            while (kept.size > mark) kept.removeAt(kept.lastIndex)
            throw e
        }
    }

    private class AgentStopped(val trouble: AgentTrouble) : Exception()

    private fun user(text: String) = JSONObject().put("role", "user").put("content", text)

    private fun settle() {
        for (i in kept.indices) {
            val m = kept[i]
            val c = m.opt("content")
            if (m.optString("role") == "tool" && c is String && c.length > SHORT) m.put("content", c.take(SHORT) + " (shortened)")
            if (m.optString("role") == "user" && c is String && c.startsWith("PROJECT ")) m.put("content", "PROJECT (older state, see the newest one)\n\n" + c.substringAfter("\n\n", ""))
            if (c is JSONArray && c.optJSONObject(0)?.optString("text") != REFERENCE) m.put("content", "(older pictures are gone; look again if you need them)")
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
        val long = (from until kept.size).filter { kept[it].optString("role") == "tool" && kept[it].optString("content").length > SHORT }.dropLast(3).toSet()
        return JSONArray(kept.subList(from, kept.size).mapIndexed { i, m ->
            when {
                m.opt("content") is JSONArray && from + i !in shown -> JSONObject().put("role", "user").put("content", "(older pictures are gone; look again if you need them)")
                from + i in long -> JSONObject(m.toString()).put("content", m.getString("content").take(SHORT) + " (shortened)")
                else -> m
            }
        })
    }

    private fun pictures(text: String, all: List<String>) = JSONObject().put("role", "user").put("content", JSONArray().also { parts ->
        parts.put(JSONObject().put("type", "text").put("text", text))
        for (data in all) parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", data)))
    })

    companion object {
        const val ROUNDS = 24
        const val PICTURES = 4
        const val REFERENCE = "Reference picture the person attached. It shows what they want."
        private const val RESULT = 14_000
        private const val SHORT = 700
        private const val ROOM = 50_000
        private const val MOST = 60
        private const val MOST_MS = 300_000L
    }
}
