package app.absentmotion.media

import app.absentmotion.library.linkHttp
import app.absentmotion.library.standardHttps
import app.absentmotion.platform.readAtMost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URLEncoder

class CatalogFile(val name: String, val url: String)

class CatalogModel(val id: String, val name: String, val author: String, val licence: String, val triangles: Int, val picture: String?, val files: List<CatalogFile>) {
    val credit: String get() = listOf(author, licence).filter { it.isNotEmpty() }.joinToString(", ")
}

class CatalogPage(val items: List<CatalogModel>, val more: Boolean)

const val CATALOG_SITE = "https://icosa.gallery"
private const val CatalogApi = "api.icosa.gallery"
private const val CatalogStore = "s3.us-east-005.backblazeb2.com"
private const val CatalogFolder = "/icosa-gallery/"
private const val PageSize = 30
private const val MaxPageBytes = 8 shl 20
private const val MaxPictureBytes = 4 shl 20
private const val MaxFiles = 64

fun catalogUrl(query: String, page: Int): String {
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(16).joinToString(" ")
    val search = if (words.isEmpty()) "" else "keywords=${URLEncoder.encode(words, "UTF-8")}&"
    return "https://$CatalogApi/v1/assets?${search}format=GLTF2&license=REMIXABLE&triangleCountMax=$MODEL_TRIANGLE_BUDGET&orderBy=BEST&pageSize=$PageSize&pageToken=$page"
}

private val Escaped = Regex("%[0-9A-Fa-f]{2}")
private const val HexDigits = "0123456789ABCDEF"

private fun encodedPath(path: String): String = buildString {
    val bytes = path.toByteArray(Charsets.UTF_8)
    bytes.forEachIndexed { i, b ->
        val value = b.toInt() and 0xff
        val c = value.toChar()
        val kept = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~/!$&'()*+,;=:@" || c == '%' && i + 2 < bytes.size && Escaped.matches("%" + bytes[i + 1].toInt().toChar() + bytes[i + 2].toInt().toChar())
        if (kept) append(c) else append('%').append(HexDigits[value shr 4]).append(HexDigits[value and 15])
    }
}

private fun storeUrl(text: String): String? {
    val rest = text.removePrefix("https://")
    if (rest == text) return null
    val host = rest.substringBefore('/')
    val path = "/" + rest.substringAfter('/', "")
    if (!host.equals(CatalogStore, true) || !path.startsWith(CatalogFolder) || ".." in path) return null
    return "https://$CatalogStore" + encodedPath(path)
}

private fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name).trim()

private fun licenceName(json: JSONObject): String {
    val version = json.text("licenseVersion")
    return when (json.text("license")) {
        "CREATIVE_COMMONS_BY" -> "CC BY $version".trim()
        "CREATIVE_COMMONS_0", "CC0" -> "CC0"
        else -> ""
    }
}

private fun catalogFile(json: JSONObject?): CatalogFile? {
    val url = storeUrl(json?.text("url") ?: return null) ?: return null
    return CatalogFile(modelFileName(json.text("relativePath").ifEmpty { json.text("url").substringAfterLast('/') }), url)
}

private fun catalogFiles(asset: JSONObject): List<CatalogFile>? {
    val formats = asset.optJSONArray("formats") ?: return null
    return (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }.filter { it.text("formatType") in setOf("GLTF2", "GLB") }
        .sortedByDescending { it.optBoolean("isPreferredForGalleryViewer") }.firstNotNullOfOrNull { format ->
            val root = catalogFile(format.optJSONObject("root"))?.takeIf { it.name.substringAfterLast('.').lowercase() in setOf("gltf", "glb") } ?: return@firstNotNullOfOrNull null
            val parts = format.optJSONArray("resources")
            val others = (0 until (parts?.length() ?: 0)).map { catalogFile(parts?.optJSONObject(it)) }
            if (others.any { it == null } || others.size >= MaxFiles) null else (listOf(root) + others.filterNotNull()).distinctBy { it.name }
        }
}

fun parseCatalog(text: String): CatalogPage {
    val json = JSONObject(text)
    val assets = json.optJSONArray("assets")
    val items = (0 until (assets?.length() ?: 0)).mapNotNull { i ->
        val asset = assets?.optJSONObject(i) ?: return@mapNotNull null
        val id = asset.text("assetId").ifEmpty { return@mapNotNull null }
        val licence = licenceName(asset).ifEmpty { return@mapNotNull null }
        val files = catalogFiles(asset) ?: return@mapNotNull null
        CatalogModel(id, asset.text("displayName").ifEmpty { files[0].name.substringBeforeLast('.') }, asset.text("authorName"), licence, asset.optInt("triangleCount"),
            asset.optJSONObject("thumbnail")?.text("url")?.let(::storeUrl), files)
    }
    return CatalogPage(items.distinctBy { it.id }, json.text("nextPageToken").isNotEmpty())
}

private fun catalogHttp() = linkHttp(timeout = 20_000) {
    standardHttps(it) && (it.host.equals(CatalogApi, true) || it.host.equals(CatalogStore, true) && it.rawPath.orEmpty().startsWith(CatalogFolder))
}

private fun catalogGet(url: String, limit: Int): ByteArray = catalogHttp().get(url) { response ->
    if (response.responseCode != HttpURLConnection.HTTP_OK) null
    else response.inputStream.use { it.readAtMost(limit + 1) }.takeIf { it.size <= limit }
} ?: throw IOException()

suspend fun searchCatalog(query: String, page: Int): CatalogPage = runInterruptible(Dispatchers.IO) { parseCatalog(String(catalogGet(catalogUrl(query, page), MaxPageBytes), Charsets.UTF_8)) }

suspend fun catalogPicture(url: String): ByteArray? = runInterruptible(Dispatchers.IO) { runCatching { catalogGet(url, MaxPictureBytes) }.getOrNull() }

internal fun catalogModelName(model: CatalogModel): String =
    "${model.name} (${model.credit})".map { if (it in "/\\:*?\"<>|" || it < ' ') '-' else it }.joinToString("").trim().take(80).trim()

suspend fun downloadCatalogModel(model: CatalogModel, folder: File): List<File> = runInterruptible(Dispatchers.IO) {
    folder.mkdirs()
    var left = MAX_MODEL_BYTES
    model.files.mapIndexed { i, file ->
        val bytes = catalogGet(file.url, minOf(left, Int.MAX_VALUE.toLong() - 8).toInt())
        left -= bytes.size
        File(folder, if (i == 0) catalogModelName(model) + "." + file.name.substringAfterLast('.') else file.name).apply { writeBytes(bytes) }
    }
}
