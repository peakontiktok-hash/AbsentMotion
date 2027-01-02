package app.absentmotion.library

import app.absentmotion.R
import app.absentmotion.i18n.txt
import app.absentmotion.room.RoomCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

internal const val PARCEL_PART = 1_500_000
internal const val PARCEL_MOST = 200L * 1024 * 1024
private const val PARCEL_KEY = 32
private val ParcelPath = Regex("/p/([0-9a-f]{32})")
private val ParcelToken = Regex("[0-9a-f]{64}")

internal class ParcelSent(val link: String, val until: Long, private val server: String, private val id: String, private val token: String) {
    suspend fun drop() = withContext(Dispatchers.IO) { ask("https://$server/p/$id/drop", "POST", ByteArray(0), mapOf("x-absent-token" to token)) }
}

internal class ParcelTrouble(val status: Int) : java.io.IOException("$status") {
    val text: app.absentmotion.i18n.UiText get() = when (status) {
        401 -> txt(R.string.qr_wrong_code)
        404 -> txt(R.string.qr_old_server)
        413 -> txt(R.string.qr_too_big, (PARCEL_MOST shr 20).toString())
        429 -> txt(R.string.qr_slow)
        507 -> txt(R.string.qr_full)
        else -> txt(R.string.qr_failed)
    }
}

internal fun parcelKey(fragment: String?): ByteArray? = fragment?.takeIf { it.length == 43 }?.let { runCatching { Base64.getUrlDecoder().decode(it) }.getOrNull() }?.takeIf { it.size == PARCEL_KEY }

internal fun isParcel(link: URI): Boolean = link.scheme.equals("https", true) && link.rawUserInfo == null && link.rawQuery == null && !link.host.isNullOrEmpty() && ParcelPath.matches(link.rawPath.orEmpty()) && parcelKey(link.rawFragment) != null

internal fun parcelParts(size: Long): Int = ((size + PARCEL_PART - 1) / PARCEL_PART).toInt().coerceAtLeast(1)

internal fun sealPart(key: ByteArray, plain: ByteArray, n: Int, parts: Int): ByteArray = RoomCrypto.seal(key, plain, "$n/$parts".toByteArray())

internal fun openPart(key: ByteArray, sealed: ByteArray, n: Int, parts: Int): ByteArray? = RoomCrypto.open(key, sealed, "$n/$parts".toByteArray())

private fun InputStream.upTo(most: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(32 * 1024)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        out.write(buffer, 0, n)
        if (out.size() > most) throw ParcelTrouble(413)
    }
}

private fun ask(url: String, method: String, body: ByteArray?, headers: Map<String, String> = emptyMap(), most: Int = 64 * 1024): ByteArray {
    val c = URI(url).toURL().openConnection() as HttpsURLConnection
    try {
        c.connectTimeout = 12_000
        c.readTimeout = 60_000
        c.useCaches = false
        c.instanceFollowRedirects = false
        c.requestMethod = method
        c.setRequestProperty("User-Agent", "AbsentMotion")
        headers.forEach(c::setRequestProperty)
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
        }
        val status = c.responseCode
        if (status !in 200..299) throw ParcelTrouble(status)
        return c.inputStream.use { it.upTo(most) }
    } finally { c.disconnect() }
}

private suspend fun steady(block: () -> ByteArray): ByteArray {
    var tries = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        try { return block() } catch (e: ParcelTrouble) { if (e.status in 400..499 || ++tries == 4) throw e } catch (e: java.io.IOException) { if (++tries == 4) throw e }
        kotlinx.coroutines.delay(700L * tries)
    }
}

internal suspend fun sendParcel(server: String, code: String, file: File, days: Int, progress: suspend (Float) -> Unit): ParcelSent = withContext(Dispatchers.IO) {
    val host = app.absentmotion.room.RoomCode.cleanServer(server) ?: throw ParcelTrouble(0)
    val size = file.length()
    val parts = parcelParts(size)
    val sealed = size + parts * 28L
    if (size < 1 || sealed > PARCEL_MOST) throw ParcelTrouble(413)
    val made = JSONObject(ask("https://$host/p/new", "POST", JSONObject().put("size", sealed).put("parts", parts).put("days", days).toString().toByteArray(), if (code.isNotEmpty() && code.all { it in ' '..'~' }) mapOf("x-absent-code" to code) else emptyMap()).toString(Charsets.UTF_8))
    val id = made.getString("id").takeIf { ParcelPath.matches("/p/$it") } ?: throw ParcelTrouble(0)
    val token = made.getString("token").takeIf(ParcelToken::matches) ?: throw ParcelTrouble(0)
    val key = RoomCrypto.bytes(PARCEL_KEY)
    val sent = ParcelSent("https://$host/p/$id#" + Base64.getUrlEncoder().withoutPadding().encodeToString(key), made.getLong("until"), host, id, token)
    try {
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(PARCEL_PART)
            for (n in 0 until parts) {
                var held = 0
                while (held < buffer.size) { val got = input.read(buffer, held, buffer.size - held); if (got < 0) break; held += got }
                val body = sealPart(key, buffer.copyOf(held), n, parts)
                steady { ask("https://$host/p/$id/$n", "PUT", body, mapOf("x-absent-token" to token)) }
                progress((n + 1f) / parts)
            }
        }
        steady { ask("https://$host/p/$id/done", "POST", ByteArray(0), mapOf("x-absent-token" to token)) }
    } catch (e: Throwable) {
        withContext(kotlinx.coroutines.NonCancellable) { runCatching { sent.drop() } }
        throw e
    } finally { key.fill(0) }
    sent
}

internal suspend fun fetchParcel(link: URI, target: File, progress: (Long, Long) -> Unit) {
    val key = parcelKey(link.rawFragment) ?: throw ImportFailed(txt(R.string.qr_gone))
    val base = "https://" + link.rawAuthority + link.rawPath
    try {
        withContext(Dispatchers.IO) {
            val info = JSONObject(steady { ask("$base/info", "GET", null) }.toString(Charsets.UTF_8))
            val parts = info.getInt("parts")
            val size = info.getLong("size")
            if (parts !in 1..parcelParts(PARCEL_MOST) + 1 || size > PARCEL_MOST) throw ImportFailed(txt(R.string.project_link_too_large))
            var done = 0L
            progress(0, size)
            target.outputStream().use { out ->
                for (n in 0 until parts) {
                    val body = steady { ask("$base/$n", "GET", null, most = PARCEL_PART + 64) }
                    out.write(openPart(key, body, n, parts) ?: throw ImportFailed(txt(R.string.qr_damaged)))
                    done += body.size
                    progress(done.coerceAtMost(size), size)
                }
            }
        }
    } catch (e: ParcelTrouble) {
        throw if (e.status == 404) ImportFailed(txt(R.string.qr_gone)) else e
    } finally { key.fill(0) }
}
