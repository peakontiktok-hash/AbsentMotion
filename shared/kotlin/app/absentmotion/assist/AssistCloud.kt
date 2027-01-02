package app.absentmotion.assist

import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.model.effects
import app.absentmotion.room.RoomCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import javax.net.ssl.HttpsURLConnection

enum class CloudProblem { Offline, Code, Slow, Used, Busy, Address }

class CloudFailure(val problem: CloudProblem) : java.io.IOException(problem.name)

class CloudAnswer(val say: String, val steps: List<AssistStep>, val compose: JSONObject?)

object AssistCloud {
    private const val MAX_ANSWER = 256 * 1024
    private val Basics = listOf("effect:absent.deepglow", "effect:absent.vignette", "effect:absent.coloradjust", "motion:fade", "motion:pop", "motion:slide-up", "text:text-rise", "text:text-words", "camera:push-in", "overlay:dust")

    fun request(text: String, scene: Scene, selected: Set<Long>, found: List<String>, effects: EffectCatalog, filter: AssistFilter): JSONObject {
        fun clean(value: String, limit: Int) = filter.check(value.take(limit), personal = true).text
        val items = JSONArray()
        for (key in (found + Basics).distinct().take(36)) {
            val id = key.substringAfter(':')
            val kind = key.substringBefore(':')
            if (kind == "tool" || kind == "do") continue
            val item = JSONObject().put("do", when (kind) { "motion", "text" -> "animate"; else -> kind }).put("id", id)
            if (kind == "effect") effects.find(id)?.let { e ->
                if (e.isAdded) return@let
                item.put("about", e.description.take(90))
                item.put("settings", JSONObject().also { all -> e.params.take(9).forEach { p -> all.put(p.id, if (p.kind == "choice") JSONArray(p.options.take(8)) else if (p.kind == "float" || p.kind == "angle") JSONArray(listOf(p.default.toFloatOrNull() ?: 0f, p.min.coerceAtLeast(-1e6f), p.max.coerceAtMost(1e6f))) else p.kind) } })
            }
            items.put(item)
        }
        return JSONObject().put("text", clean(text, 1200))
            .put("frame", JSONObject().put("width", scene.width).put("height", scene.height).put("seconds", scene.totalTime / 1000f))
            .put("layers", JSONArray(scene.layers.takeLast(40).map { l ->
                JSONObject().put("id", l.id).put("name", clean(l.label, 40)).put("kind", if (l.mediaFill?.video == true) "video" else if (l.mediaFill != null) "picture" else l.kind).put("start", l.startTime / 1000f).put("end", l.endTime / 1000f)
                    .put("selected", l.id in selected).put("effects", JSONArray(l.effects.mapNotNull { it["id"] }.filter { it.startsWith("absent.") }.take(8)))
            })).put("items", items)
    }

    suspend fun ask(server: String, code: String, body: JSONObject): CloudAnswer = runInterruptible(Dispatchers.IO) {
        val host = RoomCode.cleanServer(server) ?: throw CloudFailure(CloudProblem.Address)
        val connection = runCatching { URI("https://$host/assist").toURL().openConnection() as HttpsURLConnection }.getOrElse { throw CloudFailure(CloudProblem.Address) }
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 60_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", "AbsentMotion")
            if (code.isNotEmpty() && code.all { it in ' '..'~' }) connection.setRequestProperty("x-absent-code", code)
            val bytes = body.toString().toByteArray()
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            val answer = (if (status in 200..299) connection.inputStream else connection.errorStream)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > MAX_ANSWER) throw CloudFailure(CloudProblem.Busy) }
                out.toString("UTF-8")
            }.orEmpty()
            val json = runCatching { JSONObject(answer) }.getOrNull()
            if (status !in 200..299 || json == null) throw CloudFailure(when { status == 401 -> CloudProblem.Code; json?.optString("error") == "used" -> CloudProblem.Used; status == 429 -> CloudProblem.Slow; status == 404 -> CloudProblem.Address; else -> CloudProblem.Busy })
            read(json)
        } catch (e: CloudFailure) { throw e } catch (e: java.io.IOException) { throw CloudFailure(CloudProblem.Offline) } finally { connection.disconnect() }
    }

    fun read(json: JSONObject): CloudAnswer {
        val all = json.optJSONArray("steps")
        val compose = (0 until (all?.length() ?: 0)).firstNotNullOfOrNull { i -> all?.optJSONObject(i)?.takeIf { it.optString("do") == "compose" } }
        return CloudAnswer(json.optString("say").take(700), AssistStep.read(all), compose)
    }

    fun brief(json: JSONObject, scene: Scene): CompBrief = CompBrief(
        CompKind.entries.firstOrNull { it.id == json.optString("kind") } ?: CompKind.Title, AssistComposer.style(json.optString("style"))?.id ?: "clean",
        json.optJSONArray("lines")?.let { a -> List(minOf(a.length(), 60)) { a.optString(it).take(200) } }.orEmpty().filter { it.isNotBlank() },
        json.optJSONArray("colors")?.let { a -> List(minOf(a.length(), 3)) { AssistWords.color(a.optString(it))?.let(AssistWords::hex) } }.orEmpty().filterNotNull(),
        json.optDouble("seconds", 5.0).let { if (it.isFinite()) it.toFloat() else 5f }.coerceIn(1.5f, 120f), media = scene.layers.filter { it.mediaFill != null && !it.locked }.map { it.id }.take(40), width = scene.width, height = scene.height,
    )
}
