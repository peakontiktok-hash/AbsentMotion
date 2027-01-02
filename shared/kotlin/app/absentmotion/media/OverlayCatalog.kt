package app.absentmotion.media

import app.absentmotion.R
import app.absentmotion.library.linkHttp
import app.absentmotion.library.standardHttps
import app.absentmotion.platform.readAtMost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder

internal const val ARCHIVE_SITE = "https://archive.org/details/stock_footage"
internal const val PEXELS_SITE = "https://www.pexels.com"
internal const val PEXELS_KEYS = "https://www.pexels.com/api/"
private const val PAGE_BYTES = 6 shl 20
private const val PICTURE_BYTES = 4 shl 20
private const val CLIP_BYTES = 220L shl 20
private const val PAGE_ITEMS = 30

internal class OverlayItem(val id: String, val title: String, val credit: String, val picture: String?, val clip: String?, val green: Boolean, val page: String)
internal class OverlayPage(val items: List<OverlayItem>, val more: Boolean)

internal val OverlayTopics: List<Pair<Int, String>> = listOf(
    R.string.overlay_topic_leaks to "light leak", R.string.overlay_topic_dust to "particle|dust|sparkle", R.string.overlay_topic_smoke to "smoke|fog|mist", R.string.overlay_topic_fire to "fire|flame|sparks|embers", R.string.overlay_topic_grain to "film burn|static|film grain|film leader|scratches|old film", R.string.overlay_topic_bokeh to "bokeh",
    R.string.overlay_topic_snow to "snow falling|snowfall|snow", R.string.overlay_topic_rain to "rain|raindrops|droplets", R.string.overlay_topic_ink to "ink|paint|liquid", R.string.overlay_topic_stars to "stars|starry|milky way|galaxy", R.string.overlay_topic_glitch to "glitch|vhs", R.string.overlay_topic_green to "green screen|chroma key",
)

private val Unfit = listOf("tutorial", "how to", "macmost", "imovie", "bombing", "bomb ", "hindenburg", "disaster", "disrob", "rectal", "collapse", "nude", "nsfw", "sex", "erotic", "porn", "xxx", "gore", "hitler", "nazi", "trailer", "episode", "podcast", "review", "countdown", "dust bowl", "wounded", "iwo jima", "wwii", "battle", "fire department", "fire engine", "marines", "burial", "funeral", "killed", "firefight", "fire station", "youtube--")

private fun encoded(text: String) = URLEncoder.encode(text, "UTF-8")
private fun words(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]+"), " ").trim().take(60).ifEmpty { "overlay" }

internal fun archiveSearchUrl(text: String, page: Int): String {
    val what = "title:(" + text.split('|').map(::words).joinToString(" OR ") { if (' ' in it) "\"$it\" OR ${it.replace(" ", "")}" else it } + ")"
    val query = "$what AND mediatype:movies AND licenseurl:(*publicdomain* OR *licenses\\/by\\/* OR *licenses\\/by-sa\\/*) AND (title:\"stock footage\" OR title:overlay OR subject:overlay OR subject:\"stock footage\" OR subject:\"light leak\" OR identifier:*FreeStockFootage*)"
    return "https://archive.org/advancedsearch.php?q=${encoded(query)}&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=creator&fl%5B%5D=licenseurl&sort%5B%5D=${encoded("downloads desc")}&rows=$PAGE_ITEMS&page=$page&output=json"
}

private fun JSONObject.words(key: String): String = when (val v = opt(key)) { is JSONArray -> v.optString(0); is String -> v; else -> "" }

internal fun licenceName(url: String): String = when {
    "publicdomain/zero" in url -> "CC0"
    "publicdomain" in url -> "Public domain"
    "/by-sa/" in url -> "CC BY-SA"
    "/by/" in url -> "CC BY"
    else -> ""
}

internal fun parseArchive(text: String): OverlayPage {
    val docs = JSONObject(text).getJSONObject("response").optJSONArray("docs") ?: JSONArray()
    val items = (0 until docs.length()).mapNotNull { i ->
        val d = docs.optJSONObject(i) ?: return@mapNotNull null
        val id = d.words("identifier").takeIf { Regex("[A-Za-z0-9._-]{2,120}").matches(it) } ?: return@mapNotNull null
        val title = d.words("title").ifEmpty { id }.replace(Regex("(?i)\\s*[-|(]*\\s*(hd\\s*)?free (hd |to use )?.*$"), "").trim().ifEmpty { id }.take(80)
        val licence = licenceName(d.words("licenseurl"))
        if (licence.isEmpty() || Unfit.any { it in "$title $id".lowercase() }) return@mapNotNull null
        OverlayItem(id, title, listOf(licence, d.words("creator").take(40)).filter { it.isNotBlank() }.joinToString(" \u00b7 "), "https://archive.org/services/img/$id", null, "green" in title.lowercase() && "screen" in title.lowercase(), "https://archive.org/details/$id")
    }
    return OverlayPage(items, docs.length() >= PAGE_ITEMS)
}

internal fun archiveClip(text: String, id: String): String? {
    val files = JSONObject(text).optJSONArray("files") ?: return null
    class Found(val name: String, val size: Long, val height: Int)
    return (0 until files.length()).mapNotNull { i ->
        val f = files.optJSONObject(i) ?: return@mapNotNull null
        val name = f.optString("name")
        val size = f.optString("size").toLongOrNull() ?: 0
        if (!name.lowercase().let { it.endsWith(".mp4") || it.endsWith(".mov") || it.endsWith(".m4v") } || size !in 10_000..CLIP_BYTES) null else Found(name, size, f.optString("height").toIntOrNull() ?: 0)
    }.sortedWith(compareBy({ if (it.name.lowercase().endsWith(".mov")) 1 else 0 }, { if (it.height > 1080) 1 else 0 }, { -it.height }, { -it.size })).firstOrNull()?.let { "https://archive.org/download/$id/" + encoded(it.name).replace("+", "%20").replace("%2F", "/") }
}

internal fun parsePexels(text: String): OverlayPage {
    val json = JSONObject(text)
    val list = json.optJSONArray("videos") ?: JSONArray()
    val items = (0 until list.length()).mapNotNull { i ->
        val v = list.optJSONObject(i) ?: return@mapNotNull null
        val files = v.optJSONArray("video_files") ?: return@mapNotNull null
        val best = (0 until files.length()).mapNotNull(files::optJSONObject).filter { it.optString("file_type") == "video/mp4" && it.optString("link").startsWith("https://") }.sortedWith(compareBy({ if (minOf(it.optInt("width"), it.optInt("height")) > 1080) 1 else 0 }, { -it.optInt("width") })).firstOrNull() ?: return@mapNotNull null
        val page = v.optString("url")
        val title = page.trimEnd('/').substringAfterLast('/').replace(Regex("-?\\d+$"), "").replace('-', ' ').replaceFirstChar { it.uppercase() }.ifEmpty { "Pexels" }
        OverlayItem("pexels-${v.optLong("id")}", title, "Pexels \u00b7 " + v.optJSONObject("user")?.optString("name").orEmpty(), v.optString("image").takeIf { it.startsWith("https://") }, best.optString("link"), "green screen" in title.lowercase(), page)
    }
    return OverlayPage(items, json.optString("next_page").startsWith("https://"))
}

private fun hosts(vararg names: String) = linkHttp(timeout = 30_000) { uri -> standardHttps(uri) && uri.host?.lowercase().orEmpty().let { h -> names.any { h == it || h.endsWith(".$it") } } }

private fun read(url: String, limit: Int, headers: Map<String, String> = emptyMap()): ByteArray = hosts("archive.org", "pexels.com").get(url, headers) { c ->
    if (c.responseCode != 200) throw IOException("${c.responseCode}")
    c.inputStream.use { it.readAtMost(limit + 1) }.also { if (it.size > limit) throw IOException("too big") }
}

private val answers = object : LinkedHashMap<String, OverlayPage>(16, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OverlayPage>) = size > 40 }

private const val KEPT_MS = 14L * 24 * 60 * 60 * 1000
private const val KEPT_FILES = 400

internal class OverlayShelf(private val folder: File, private val packed: (String) -> ByteArray? = { null }) {
    private fun place(url: String, ending: String) = File(folder, java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) } + ending)

    private fun keep(file: File, bytes: ByteArray) {
        runCatching {
            folder.mkdirs()
            val part = File(folder, file.name + ".part")
            part.writeBytes(bytes)
            if (!part.renameTo(file)) part.delete()
            folder.listFiles()?.takeIf { it.size > KEPT_FILES }?.sortedBy { it.lastModified() }?.take(KEPT_FILES / 4)?.forEach { it.delete() }
        }
    }

    private val topics: Map<String, OverlayPage> by lazy {
        runCatching {
            val all = JSONObject(String(packed("overlays/catalog.json")!!, Charsets.UTF_8))
            all.keys().asSequence().associateWith { topic -> all.getJSONObject(topic).let { OverlayPage(parseArchive(it.toString()).items, it.optBoolean("more")) } }
        }.getOrDefault(emptyMap())
    }

    suspend fun search(text: String, page: Int, key: String = ""): OverlayPage = runInterruptible(Dispatchers.IO) {
        val url = if (key.isBlank()) archiveSearchUrl(text, page) else "https://api.pexels.com/v1/videos/search?query=${encoded(words(text.substringBefore('|')) + if ("green" in text || "overlay" in text) "" else " overlay black background")}&per_page=$PAGE_ITEMS&page=$page"
        fun parse(bytes: ByteArray) = String(bytes, Charsets.UTF_8).let { if (key.isBlank()) parseArchive(it) else parsePexels(it) }
        synchronized(answers) { answers[url] }?.let { return@runInterruptible it }
        if (key.isBlank() && page == 1) topics[text]?.takeIf { it.items.isNotEmpty() }?.let { return@runInterruptible it }
        val file = place(url, ".json")
        val kept = runCatching { file.takeIf { it.isFile }?.let { parse(it.readBytes()) } }.getOrNull()
        val found = if (kept != null && System.currentTimeMillis() - file.lastModified() < KEPT_MS) kept else try {
            read(url, PAGE_BYTES, if (key.isBlank()) emptyMap() else mapOf("Authorization" to key.trim())).let { bytes -> parse(bytes).also { keep(file, bytes) } }
        } catch (e: IOException) { kept ?: throw e }
        found.also { synchronized(answers) { answers[url] = it } }
    }

    suspend fun picture(url: String): ByteArray? = runInterruptible(Dispatchers.IO) {
        val file = place(url, ".img")
        runCatching { file.takeIf { it.length() > 0 }?.readBytes() }.getOrNull() ?: packed("overlays/" + url.substringAfterLast('/') + ".webp") ?: runCatching { read(url, PICTURE_BYTES) }.getOrNull()?.also { keep(file, it) }
    }

    companion object {
        fun of(context: android.content.Context) = OverlayShelf(File(context.cacheDir, "overlay-shelf")) { name -> if (Regex("[A-Za-z0-9._/-]{1,160}").matches(name) && ".." !in name) runCatching { context.assets.open(name).use { it.readBytes() } }.getOrNull() else null }
    }
}

internal suspend fun searchOverlays(text: String, page: Int, key: String = ""): OverlayPage = OverlayShelf(File(System.getProperty("java.io.tmpdir") ?: ".", "overlay-shelf")).search(text, page, key)

internal suspend fun downloadOverlay(item: OverlayItem, folder: File): File = runInterruptible(Dispatchers.IO) {
    folder.mkdirs()
    val url = item.clip ?: archiveClip(String(read("https://archive.org/metadata/${item.id}", PAGE_BYTES), Charsets.UTF_8), item.id) ?: throw IOException("no clip")
    val file = File(folder, item.title.replace(Regex("[^A-Za-z0-9 ]"), "").take(50).trim().ifEmpty { "overlay" } + if (url.lowercase().endsWith(".mov")) ".mov" else ".mp4")
    hosts("archive.org", "pexels.com").get(url) { c ->
        if (c.responseCode != 200 || c.contentLengthLong > CLIP_BYTES) throw IOException("${c.responseCode}")
        file.outputStream().use { out ->
            c.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > CLIP_BYTES) throw IOException("too big")
                    out.write(buffer, 0, n)
                }
            }
        }
    }
    file
}
