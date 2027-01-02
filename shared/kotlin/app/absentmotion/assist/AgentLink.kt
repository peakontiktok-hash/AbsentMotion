package app.absentmotion.assist

import android.content.Context
import app.absentmotion.room.RoomCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

class AgentCall(val id: String, val name: String, val args: JSONObject)

class AgentReply(val say: String, val calls: List<AgentCall>, val message: JSONObject)

enum class AgentTrouble { Offline, Slow, Used, Share, Busy, Key, Big }

class AgentFailure(val trouble: AgentTrouble) : java.io.IOException(trouble.name)

class AgentShare(val left: Int?, val most: Int, val pool: Float, val resets: Long) {
    companion object { fun of(o: JSONObject?): AgentShare? = o?.takeIf { it.has("pool") }?.let { AgentShare(if (it.isNull("left")) null else it.optInt("left"), it.optInt("most", 250), it.optDouble("pool", 0.0).toFloat().coerceIn(0f, 1f), it.optLong("resets")) } }
}

fun interface AgentLink { suspend fun reply(messages: JSONArray): AgentReply }

const val HOME_SERVER = "absentmotion.peakontiktok.workers.dev"
const val GEMINI_KEYS = "https://aistudio.google.com/apikey"

object AgentLinks {
    private const val MAX_ANSWER = 2 * 1024 * 1024
    private const val GEMINI = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
    private val Models = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite")

    fun server(address: String, code: String, session: String = UUID.randomUUID().toString(), share: (AgentShare) -> Unit = {}) = AgentLink { messages ->
        val host = RoomCode.cleanServer(address) ?: throw AgentFailure(AgentTrouble.Offline)
        val headers = if (code.isNotEmpty() && code.all { it in ' '..'~' }) mapOf("x-absent-code" to code) else emptyMap()
        val body = JSONObject().put("messages", plain(messages)).put("session", session)
        val json = try { send("https://$host/agent", body, headers, share) } catch (e: AgentFailure) { if (e.trouble != AgentTrouble.Busy && e.trouble != AgentTrouble.Offline) throw e; kotlinx.coroutines.delay(1_200); send("https://$host/agent", body, headers, share) }
        val calls = calls(json.optJSONArray("calls"))
        AgentReply(json.optString("say"), calls, message(json.optString("say"), calls))
    }

    private suspend fun send(url: String, body: JSONObject, headers: Map<String, String>, share: (AgentShare) -> Unit): JSONObject = post(url, body, headers) { AgentShare.of(it.optJSONObject("usage") ?: it)?.let(share) }

    suspend fun share(address: String): AgentShare? {
        val host = RoomCode.cleanServer(address) ?: return null
        return runCatching { AgentShare.of(post("https://$host/agent", null, emptyMap())) }.getOrNull()
    }

    fun gemini(context: Context, key: String): AgentLink {
        val rules = JSONObject(context.assets.open("assist/agent.json").use { it.readBytes() }.toString(Charsets.UTF_8))
        return AgentLink { messages ->
            val all = JSONArray().put(JSONObject().put("role", "system").put("content", rules.getString("prompt")))
            for (i in 0 until messages.length()) all.put(messages.getJSONObject(i))
            var trouble = AgentFailure(AgentTrouble.Busy)
            for (model in Models) try {
                val json = post(GEMINI, JSONObject().put("model", model).put("messages", all).put("tools", rules.getJSONArray("tools")).put("tool_choice", "auto"), mapOf("Authorization" to "Bearer ${key.trim()}"))
                return@AgentLink read(json)
            } catch (e: AgentFailure) {
                trouble = e
                if (e.trouble == AgentTrouble.Key || e.trouble == AgentTrouble.Offline || e.trouble == AgentTrouble.Big) throw e
            }
            throw trouble
        }
    }

    fun first(links: List<AgentLink>) = AgentLink { messages ->
        var last: AgentFailure? = null
        for (link in links) try { return@AgentLink link.reply(messages) } catch (e: AgentFailure) { last = e }
        throw last ?: AgentFailure(AgentTrouble.Offline)
    }

    fun read(json: JSONObject): AgentReply {
        val message = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: throw AgentFailure(AgentTrouble.Busy)
        val raw = message.optJSONArray("tool_calls")
        val calls = List(minOf(raw?.length() ?: 0, 12)) { raw!!.optJSONObject(it) }.mapNotNull { c ->
            val f = c?.optJSONObject("function") ?: return@mapNotNull null
            if (c.optString("id").isEmpty()) c.put("id", "call_" + UUID.randomUUID().toString().take(8))
            AgentCall(c.getString("id"), f.optString("name"), runCatching { JSONObject(f.optString("arguments").ifBlank { "{}" }) }.getOrDefault(JSONObject()))
        }
        val say = if (message.isNull("content")) "" else message.optString("content")
        if (say.isBlank() && calls.isEmpty()) throw AgentFailure(AgentTrouble.Busy)
        return AgentReply(say.trim(), calls, JSONObject(message.toString()).put("role", "assistant"))
    }

    private fun calls(raw: JSONArray?) = List(minOf(raw?.length() ?: 0, 12)) { raw!!.optJSONObject(it) }.mapNotNull { c ->
        c?.let { AgentCall(it.optString("id").ifEmpty { "call_" + UUID.randomUUID().toString().take(8) }, it.optString("name"), it.optJSONObject("args") ?: JSONObject()) }
    }

    private fun message(say: String, calls: List<AgentCall>) = JSONObject().put("role", "assistant").put("content", say).also { m ->
        if (calls.isNotEmpty()) m.put("tool_calls", JSONArray(calls.map { c -> JSONObject().put("id", c.id).put("type", "function").put("function", JSONObject().put("name", c.name).put("arguments", c.args.toString())) }))
    }

    private fun plain(messages: JSONArray) = JSONArray().also { out ->
        for (i in 0 until messages.length()) {
            val m = messages.getJSONObject(i)
            val copy = JSONObject().put("role", m.getString("role")).put("content", if (m.isNull("content")) "" else m.get("content"))
            m.optJSONArray("tool_calls")?.let { copy.put("tool_calls", it) }
            m.optString("tool_call_id").takeIf { it.isNotEmpty() }?.let { copy.put("tool_call_id", it) }
            out.put(copy)
        }
    }

    private suspend fun post(url: String, body: JSONObject?, headers: Map<String, String>, seen: (JSONObject) -> Unit = {}): JSONObject = coroutineScope {
        val connection = runCatching { URI(url).toURL().openConnection() as HttpsURLConnection }.getOrElse { throw AgentFailure(AgentTrouble.Offline) }
        val work = CoroutineScope(SupervisorJob() + Dispatchers.IO).async { exchange(connection, body, headers, seen) }
        try { withTimeout(90_000) { work.await() } } catch (e: TimeoutCancellationException) { ensureActive(); throw AgentFailure(AgentTrouble.Busy) } finally { work.cancel(); CoroutineScope(Dispatchers.IO).launch { runCatching { connection.disconnect() } } }
    }

    private fun exchange(connection: HttpsURLConnection, body: JSONObject?, headers: Map<String, String>, seen: (JSONObject) -> Unit): JSONObject = try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 12_000
        connection.readTimeout = 85_000
        connection.requestMethod = if (body == null) "GET" else "POST"
        connection.setRequestProperty("User-Agent", "AbsentMotion")
        headers.forEach(connection::setRequestProperty)
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val bytes = body.toString().toByteArray()
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        val text = (if (status in 200..299) connection.inputStream else connection.errorStream)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > MAX_ANSWER) throw AgentFailure(AgentTrouble.Busy) }
            out.toString("UTF-8")
        }.orEmpty()
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (json != null) seen(json)
        if (status !in 200..299 || json == null) throw AgentFailure(when {
            status == 401 || status == 403 || status == 400 && "API key" in text -> AgentTrouble.Key
            json?.optString("error") == "used" -> AgentTrouble.Used
            json?.optString("error") == "share" -> AgentTrouble.Share
            status == 413 -> AgentTrouble.Big
            status == 429 -> if ("PerDay" in text) AgentTrouble.Used else AgentTrouble.Slow
            else -> AgentTrouble.Busy
        })
        json
    } catch (e: AgentFailure) { throw e } catch (_: java.io.IOException) { throw AgentFailure(AgentTrouble.Offline) } finally { connection.disconnect() }
}
