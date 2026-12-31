package app.absentmotion.media

import app.absentmotion.fonts.DaFontAgent
import app.absentmotion.library.linkHttp
import app.absentmotion.library.standardHttps
import app.absentmotion.platform.readAtMost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class PinItem(val id: String, val title: String, val author: String, val picture: String?, val image: String?, val videos: List<String>) {
    val video: Boolean get() = videos.isNotEmpty()
}

class PinPage(val items: List<PinItem>, val next: String?)

const val PIN_SITE = "https://www.pinterest.com"
private const val PinHost = "www.pinterest.com"
private const val PinShort = "pin.it"
private val PinFiles = setOf("i.pinimg.com", "v1.pinimg.com", "v.pinimg.com", "v2.pinimg.com")
private const val MaxPinPage = 16 shl 20
private const val MaxPinPicture = 4 shl 20
private const val MaxPinImage = 64 shl 20
private const val MaxPinVideo = 512L shl 20
private const val PinHops = 6
private val PinPath = Regex("""^/pin/(?:[^/]*--)?([0-9]{4,24})(?:/.*)?$""")
private val PinDomain = Regex("""^(?:[a-z0-9-]+\.)*pinterest\.(?:com|[a-z]{2,3}|com?\.[a-z]{2})$""")
private val PinHls = Regex("""^(https://v[0-9]*\.pinimg\.com/videos/)(.+?)/hls/(.+?/[0-9a-f]{16,})(?:_[^/]*)?\.m3u8$""")

private fun webAddress(text: String): URI? {
    val word = text.trim().split(Regex("\\s+")).firstOrNull { "pin.it/" in it || "/pin/" in it } ?: return null
    return runCatching { URI(if ("://" in word) word.replaceFirst("http://", "https://") else "https://$word") }.getOrNull()?.takeIf { it.host != null }
}

fun pinIdIn(address: URI): String? = address.host?.lowercase()?.takeIf(PinDomain::matches)?.let { PinPath.find(address.rawPath.orEmpty())?.groupValues?.get(1) }

fun isPinLink(text: String): Boolean = webAddress(text)?.let { it.host.equals(PinShort, true) && it.rawPath.orEmpty().length > 1 || pinIdIn(it) != null } == true

private fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name).trim()

private fun pinFile(text: String?): String? {
    val address = text?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    return text.takeIf { standardHttps(address) && address.host?.lowercase() in PinFiles && ".." !in address.rawPath.orEmpty() }
}

fun pinVideoFiles(stream: String): List<String> {
    val (site, kind, name) = PinHls.find(stream)?.destructured ?: return emptyList()
    return listOf("$site$kind/720p/$name.mp4", "$site$kind/expMp4/${name}_720w.mp4")
}

private val PinOriginal = Regex("""^(https://i\.pinimg\.com/)originals/(.+)\.[a-z0-9]+$""")

fun pinPictureFiles(original: String): List<String> {
    val (site, name) = PinOriginal.find(original)?.destructured ?: return listOf(original)
    return listOf(original, "${site}originals/$name.jpg", "${site}1200x/$name.jpg", "${site}736x/$name.jpg", "${site}564x/$name.jpg").distinct()
}

private fun videosOf(list: JSONObject?): List<String> {
    val all = list?.keys()?.asSequence()?.mapNotNull { list.optJSONObject(it) }?.toList().orEmpty()
    val files = all.filter { it.text("url").substringBefore('?').endsWith(".mp4") }.sortedByDescending { it.optLong("width") * it.optLong("height") }.mapNotNull { pinFile(it.text("url")) }
    val streams = all.mapNotNull { pinFile(it.text("url")) }.filter { it.substringBefore('?').endsWith(".m3u8") }.flatMap(::pinVideoFiles).mapNotNull(::pinFile)
    return (files + streams).distinct()
}

private fun storyVideos(json: JSONObject): List<String> {
    val pages = json.optJSONObject("story_pin_data")?.optJSONArray("pages") ?: return emptyList()
    for (i in 0 until pages.length()) {
        val blocks = pages.optJSONObject(i)?.optJSONArray("blocks") ?: continue
        for (j in 0 until blocks.length()) videosOf(blocks.optJSONObject(j)?.optJSONObject("video")?.optJSONObject("video_list")).takeIf { it.isNotEmpty() }?.let { return it }
    }
    return emptyList()
}

fun parsePin(json: JSONObject): PinItem? {
    val id = json.text("id").ifEmpty { return null }
    val images = json.optJSONObject("images")
    fun picture(vararg sizes: String) = sizes.firstNotNullOfOrNull { pinFile(images?.optJSONObject(it)?.text("url")) }
    val image = picture("orig", "1200x", "736x", "564x", "474x")
    val videos = videosOf(json.optJSONObject("videos")?.optJSONObject("video_list")).ifEmpty { storyVideos(json) }
    if (image == null && videos.isEmpty()) return null
    val maker = json.optJSONObject("pinner")?.text("full_name").orEmpty()
    return PinItem(id, listOf("title", "grid_title", "seo_title").firstNotNullOfOrNull { key -> json.text(key).takeIf { it.isNotEmpty() } }.orEmpty(), maker, picture("474x", "564x", "736x", "236x", "orig"), image, videos)
}

fun parsePins(text: String): PinPage {
    val response = JSONObject(text).optJSONObject("resource_response") ?: throw IOException()
    val results = response.optJSONObject("data")?.optJSONArray("results") ?: response.optJSONArray("data")
    val items = (0 until (results?.length() ?: 0)).mapNotNull { results?.optJSONObject(it)?.let(::parsePin) }
    return PinPage(items.distinctBy { it.id }, response.text("bookmark").takeIf { it.isNotEmpty() && it != "-end-" })
}

private fun encoded(text: String) = URLEncoder.encode(text, "UTF-8")

private fun pinJson(path: String, handler: String): String {
    val headers = mapOf("User-Agent" to DaFontAgent, "Accept" to "application/json", "X-Requested-With" to "XMLHttpRequest", "X-Pinterest-PWS-Handler" to handler)
    return linkHttp(timeout = 20_000) { standardHttps(it) && it.host.equals(PinHost, true) }.get(PIN_SITE + path, headers) { response ->
        if (response.responseCode != HttpURLConnection.HTTP_OK) null
        else response.inputStream.use { it.readAtMost(MaxPinPage + 1) }.takeIf { it.size <= MaxPinPage }?.toString(Charsets.UTF_8)
    } ?: throw IOException()
}

fun pinSearchPath(query: String, bookmark: String?): String {
    val options = JSONObject().put("query", query).put("scope", "pins").put("page_size", 25)
    if (bookmark != null) options.put("bookmarks", org.json.JSONArray().put(bookmark))
    return "/resource/BaseSearchResource/get/?source_url=${encoded("/search/pins/?q=" + encoded(query))}&data=${encoded(JSONObject().put("options", options).put("context", JSONObject()).toString())}"
}

suspend fun searchPins(query: String, bookmark: String?): PinPage = runInterruptible(Dispatchers.IO) {
    if (isPinLink(query)) PinPage(listOf(pinById(linkedPin(query))), null)
    else parsePins(pinJson(pinSearchPath(query.trim().take(200), bookmark), "www/search/[scope].js"))
}

private fun linkedPin(text: String): String {
    var address = webAddress(text) ?: throw IOException()
    val http = linkHttp(timeout = 20_000) { standardHttps(it) && (it.host.equals(PinShort, true) || it.host?.lowercase()?.let(PinDomain::matches) == true) }
    repeat(PinHops) {
        pinIdIn(address)?.let { return it }
        val next = http.get(address.toString(), mapOf("User-Agent" to DaFontAgent), follow = false) { it.getHeaderField("Location") } ?: throw IOException()
        address = address.resolve(next.substringBefore('#'))
    }
    return pinIdIn(address) ?: throw IOException()
}

private fun pinById(id: String): PinItem {
    val options = JSONObject().put("field_set_key", "unauth_react_main_pin").put("id", id)
    val text = pinJson("/resource/PinResource/get/?source_url=${encoded("/pin/$id/")}&data=${encoded(JSONObject().put("options", options).put("context", JSONObject()).toString())}", "www/[username].js")
    return JSONObject(text).optJSONObject("resource_response")?.optJSONObject("data")?.let(::parsePin) ?: throw IOException()
}

private fun pinHttp() = linkHttp(timeout = 30_000) { standardHttps(it) && it.host?.lowercase() in PinFiles }

private fun pinBytes(url: String, limit: Int): ByteArray? = pinHttp().get(url, mapOf("User-Agent" to DaFontAgent)) { response ->
    if (response.responseCode != HttpURLConnection.HTTP_OK) null else response.inputStream.use { it.readAtMost(limit + 1) }.takeIf { it.size <= limit }
}

suspend fun pinPicture(url: String): ByteArray? = runInterruptible(Dispatchers.IO) { runCatching { pinBytes(url, MaxPinPicture) }.getOrNull() }

internal fun pictureKind(bytes: ByteArray): String? {
    fun at(i: Int, text: String) = bytes.size >= i + text.length && text.indices.all { bytes[i + it].toInt() and 0xff == text[it].code }
    return when {
        at(0, "\u00ff\u00d8\u00ff") -> "jpg"
        at(0, "\u0089PNG") -> "png"
        at(0, "GIF8") -> "gif"
        at(0, "RIFF") && at(8, "WEBP") -> "webp"
        else -> null
    }
}

private fun saveVideo(url: String, target: File): Boolean = pinHttp().get(url, mapOf("User-Agent" to DaFontAgent)) { response ->
    if (response.responseCode != HttpURLConnection.HTTP_OK || response.contentLengthLong > MaxPinVideo) return@get false
    var total = 0L
    response.inputStream.use { input ->
        target.outputStream().use { output ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > MaxPinVideo) return@get false
                output.write(buffer, 0, count)
            }
        }
    }
    total > 0 && (response.contentLengthLong < 0 || response.contentLengthLong == total)
}

suspend fun downloadPin(pin: PinItem, folder: File): File = runInterruptible(Dispatchers.IO) {
    folder.mkdirs()
    val name = webFileName(pin.title, "pin ${pin.id.take(24)}")
    val full = if (pin.id.all { it in '0'..'9' }) runCatching { pinById(pin.id) }.onFailure { if (it is InterruptedException) throw it }.getOrNull() else null
    val videos = (full?.videos.orEmpty() + pin.videos).distinct()
    if (videos.isNotEmpty()) {
        val target = File(folder, "$name.mp4")
        videos.firstOrNull { url -> runCatching { saveVideo(url, target) }.onFailure { if (it is InterruptedException) throw it }.getOrDefault(false) } ?: throw IOException()
        return@runInterruptible target
    }
    for (url in listOfNotNull(full?.image, pin.image).distinct().flatMap(::pinPictureFiles) + listOfNotNull(pin.picture)) {
        val bytes = runCatching { pinBytes(url, MaxPinImage) }.onFailure { if (it is InterruptedException) throw it }.getOrNull() ?: continue
        val kind = pictureKind(bytes) ?: continue
        return@runInterruptible File(folder, "$name.$kind").apply { writeBytes(bytes) }
    }
    throw IOException()
}
