package app.absentmotion.media

import app.absentmotion.fonts.DaFontAgent
import app.absentmotion.fonts.plainText
import app.absentmotion.library.linkHttp
import app.absentmotion.library.standardHttps
import app.absentmotion.platform.readAtMost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URLEncoder

class SoundItem(val name: String, val url: String)

class SoundPage(val items: List<SoundItem>, val more: Boolean)

const val SOUND_SITE = "https://www.myinstants.com"
private const val SoundHost = "www.myinstants.com"
private const val SoundPageSize = 36
private const val MaxSoundPage = 4 shl 20
private const val MaxSoundBytes = 64 shl 20
private val SoundPath = Regex("""play\(\s*(?:'|&#x27;|&#39;)(/media/sounds/[^'"&<>\s]+?)(?:'|&#x27;|&#39;)""")
private val SoundName = Regex("""<a\b[^>]*class="[^"]*\binstant-link\b[^"]*"[^>]*>([\s\S]*?)</a>""")

fun soundSearchUrl(query: String, page: Int): String {
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(16).joinToString(" ")
    return if (words.isEmpty()) "$SOUND_SITE/en/index/us/?page=$page" else "$SOUND_SITE/en/search/?name=${URLEncoder.encode(words, "UTF-8")}&page=$page"
}

fun parseSounds(html: String): SoundPage {
    val found = html.split(Regex("""<div class="instant"[^>]*>""")).drop(1).mapNotNull { block ->
        val path = SoundPath.find(block)?.groupValues?.get(1)?.takeIf { ".." !in it } ?: return@mapNotNull null
        val name = SoundName.find(block)?.let { plainText(it.groupValues[1]) }.orEmpty().ifEmpty { path.substringAfterLast('/').substringBeforeLast('.') }
        SoundItem(name, SOUND_SITE + path)
    }
    return SoundPage(found.distinctBy { it.url }, found.size >= SoundPageSize)
}

private fun soundGet(url: String, limit: Int, missing: Boolean = false): ByteArray =
    linkHttp(timeout = 20_000) { standardHttps(it) && it.host.equals(SoundHost, true) }.get(url, mapOf("User-Agent" to DaFontAgent)) { response ->
        when (response.responseCode) {
            HttpURLConnection.HTTP_OK -> response.inputStream.use { it.readAtMost(limit + 1) }.takeIf { it.size <= limit }
            HttpURLConnection.HTTP_NOT_FOUND -> if (missing) ByteArray(0) else null
            else -> null
        }
    } ?: throw IOException()

suspend fun searchSounds(query: String, page: Int): SoundPage = runInterruptible(Dispatchers.IO) { parseSounds(String(soundGet(soundSearchUrl(query, page), MaxSoundPage, missing = true), Charsets.UTF_8)) }

internal fun webFileName(name: String, fallback: String): String =
    name.map { if (it in "/\\:*?\"<>|#%" || it < ' ') ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim().trim('.').take(60).trim().ifEmpty { fallback }

suspend fun downloadSound(sound: SoundItem, folder: File): File = runInterruptible(Dispatchers.IO) {
    val ext = sound.url.substringAfterLast('.', "").lowercase().takeIf { it in setOf("mp3", "wav", "ogg", "m4a", "aac", "opus", "flac") } ?: "mp3"
    val bytes = soundGet(sound.url, MaxSoundBytes)
    File(folder.apply { mkdirs() }, webFileName(sound.name, "sound") + "." + ext).apply { writeBytes(bytes) }
}
