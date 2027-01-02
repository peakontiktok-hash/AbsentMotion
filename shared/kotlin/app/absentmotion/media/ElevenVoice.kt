package app.absentmotion.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

internal const val ELEVEN_KEYS = "https://elevenlabs.io/app/settings/api-keys"
private const val ELEVEN = "https://api.elevenlabs.io"
private const val MOST_SOUND = 60 shl 20

internal class CloudVoice(val id: String, val name: String, val about: String, val sample: String?)

internal enum class VoiceTrouble { Key, Credits, Plan, Offline, Busy }

internal class VoiceFailure(val trouble: VoiceTrouble) : IOException(trouble.name)

internal enum class VoiceStyle(val model: String) { Expressive("eleven_v3"), Steady("eleven_multilingual_v2") }

internal object ElevenVoice {
    fun parse(text: String): List<CloudVoice> {
        val list = JSONObject(text).optJSONArray("voices") ?: JSONArray()
        return List(list.length()) { list.optJSONObject(it) }.mapNotNull { v ->
            val id = v?.optString("voice_id").orEmpty().takeIf { Regex("[A-Za-z0-9]{8,64}").matches(it) } ?: return@mapNotNull null
            val labels = v!!.optJSONObject("labels")
            CloudVoice(id, v.optString("name").take(80).ifBlank { id }, listOf("gender", "age", "accent", "descriptive", "use_case").mapNotNull { labels?.optString(it)?.replace('_', ' ')?.takeIf(String::isNotBlank) }.take(3).joinToString(", "),
                v.optString("preview_url").takeIf { it.startsWith("https://") })
        }
    }

    fun body(text: String, style: VoiceStyle, speed: Float, stability: Float): JSONObject = JSONObject().put("text", text).put("model_id", style.model).put("voice_settings", JSONObject().put("stability", if (style == VoiceStyle.Expressive) (stability * 2).let(Math::round) / 2.0 else stability.toDouble()).also {
        if (style == VoiceStyle.Steady) it.put("speed", speed.coerceIn(0.7f, 1.2f).toDouble()).put("similarity_boost", 0.75)
    })

    fun trouble(status: Int, text: String): VoiceTrouble = when {
        "quota" in text || "credit" in text -> VoiceTrouble.Credits
        status == 402 || "paid" in text || "free users" in text || "subscription" in text -> VoiceTrouble.Plan
        status == 401 || status == 403 -> VoiceTrouble.Key
        else -> VoiceTrouble.Busy
    }

    suspend fun voices(key: String): List<CloudVoice> = parse(String(call("$ELEVEN/v2/voices?page_size=100&sort=name&sort_direction=asc", key, null), Charsets.UTF_8))

    suspend fun speak(key: String, voice: CloudVoice, text: String, style: VoiceStyle, speed: Float, stability: Float, folder: File): File {
        val sound = call("$ELEVEN/v1/text-to-speech/${voice.id}?output_format=mp3_44100_128", key, body(text, style, speed, stability))
        folder.mkdirs()
        return File(folder, "voice-${UUID.randomUUID()}.mp3").also { it.writeBytes(sound) }
    }

    suspend fun sample(voice: CloudVoice, folder: File): File? = runInterruptible(Dispatchers.IO) {
        val file = File(folder, "sample-${voice.id}.mp3")
        if (file.length() > 0) return@runInterruptible file
        val link = voice.sample ?: return@runInterruptible null
        folder.mkdirs()
        runCatching {
            val c = URI(link).toURL().openConnection() as HttpsURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            try { if (c.responseCode != 200) null else file.also { f -> f.writeBytes(c.inputStream.use(::whole)) } } finally { c.disconnect() }
        }.getOrNull()
    }

    private fun whole(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32768)
        while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > MOST_SOUND) throw VoiceFailure(VoiceTrouble.Busy) }
        return out.toByteArray()
    }

    private suspend fun call(url: String, key: String, body: JSONObject?): ByteArray = runInterruptible(Dispatchers.IO) {
        if (key.isBlank() || key.any { it !in '!'..'~' }) throw VoiceFailure(VoiceTrouble.Key)
        val c = URI(url).toURL().openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 180_000
            c.setRequestProperty("xi-api-key", key)
            if (body != null) {
                val bytes = body.toString().toByteArray()
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val status = c.responseCode
            if (status !in 200..299) throw VoiceFailure(trouble(status, c.errorStream?.use { String(whole(it), Charsets.UTF_8) }.orEmpty().lowercase()))
            c.inputStream.use(::whole)
        } catch (e: VoiceFailure) { throw e } catch (_: IOException) { throw VoiceFailure(VoiceTrouble.Offline) } finally { c.disconnect() }
    }
}
