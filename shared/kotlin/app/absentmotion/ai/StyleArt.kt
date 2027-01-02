package app.absentmotion.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.library.openableUri
import app.absentmotion.media.decodePicture
import app.absentmotion.model.MediaDeclaration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val STYLE_SEE = "style-see"
internal const val STYLE_PAINT = "style-paint"
private const val STYLE_CHANNELS = 512

internal fun styleMix(content: FloatArray, style: FloatArray, strength: Float): FloatArray {
    val n = content.size / STYLE_CHANNELS
    val m = style.size / STYLE_CHANNELS
    val out = FloatArray(content.size)
    for (c in 0 until STYLE_CHANNELS) {
        fun stats(data: FloatArray, count: Int): Pair<Float, Float> {
            var sum = 0.0
            var square = 0.0
            for (i in c * count until (c + 1) * count) { sum += data[i]; square += data[i].toDouble() * data[i] }
            val mean = sum / count
            return mean.toFloat() to sqrt(max(0.0, square / count - mean * mean)).toFloat() + 1e-5f
        }
        val (from, spread) = stats(content, n)
        val (to, wide) = stats(style, m)
        for (i in c * n until (c + 1) * n) out[i] = content[i] + strength * ((content[i] - from) / spread * wide + to - content[i])
    }
    return out
}

internal fun keepColors(painted: IntArray, original: IntArray): IntArray = IntArray(painted.size) { i ->
    val p = painted[i]
    val o = original[i]
    fun y(c: Int) = ((c shr 16) and 255) * 0.299f + ((c shr 8) and 255) * 0.587f + (c and 255) * 0.114f
    val by = y(p) - y(o)
    fun part(shift: Int) = (((o shr shift) and 255) + by).roundToInt().coerceIn(0, 255) shl shift
    (p and 0xFF000000.toInt()) or part(16) or part(8) or part(0)
}

internal object StyleArt {
    private fun pixels(context: Context, uri: String, side: Int): Triple<IntArray, Int, Int> {
        val picture = checkNotNull(decodePicture(context.contentResolver, Uri.parse(openableUri(uri)), side, keepOutOfMemory = true)) { AppText.get(R.string.ai_cannot_decode_image) }
        val argb = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
        val k = min(1f, side.toFloat() / max(picture.width, picture.height))
        val w = max(16, (picture.width * k).roundToInt() / 8 * 8)
        val h = max(16, (picture.height * k).roundToInt() / 8 * 8)
        return Triple(resample(argb, picture.width, picture.height, w, h), w, h).also { picture.recycle() }
    }

    private fun planes(argb: IntArray): FloatArray = FloatArray(argb.size * 3).also { out ->
        for (i in argb.indices) { out[i] = ((argb[i] shr 16) and 255) / 255f; out[argb.size + i] = ((argb[i] shr 8) and 255) / 255f; out[2 * argb.size + i] = (argb[i] and 255) / 255f }
    }

    suspend fun paint(context: Context, uri: String, media: MediaDeclaration, styleUri: String, strength: Float, ownColors: Boolean, side: Int, progress: (Float) -> Unit): AiMedia = withContext(Dispatchers.Default) {
        val model = AiModel.StyleArt
        if (!model.installed(context)) model.download(context) { progress(it * 0.3f) }
        progress(0.32f)
        val (argb, w, h) = pixels(context, uri, side)
        val (style, sw, sh) = pixels(context, styleUri, 512)
        fun room(width: Int, height: Int) = STYLE_CHANNELS * ((width + 7) / 8) * ((height + 7) / 8)
        val (content, look) = AiNet.openStrict(context, model, "$STYLE_SEE.param", "$STYLE_SEE.bin").use { net ->
            val seen = net.forward(listOf(Tensor(planes(argb), w, h, 3)), 1, room(w, h))[0]
            progress(0.55f)
            seen to net.forward(listOf(Tensor(planes(style), sw, sh, 3)), 1, room(sw, sh))[0]
        }
        progress(0.62f)
        val mixed = styleMix(content.data, look.data, strength.coerceIn(0f, 1f))
        val made = AiNet.openStrict(context, model, "$STYLE_PAINT.param", "$STYLE_PAINT.bin").use { net -> net.forward(listOf(Tensor(mixed, content.w, content.h, STYLE_CHANNELS)), 1, 3 * content.w * 8 * content.h * 8)[0] }
        progress(0.94f)
        val area = made.w * made.h
        val painted = IntArray(w * h) { i ->
            val at = min(i / w, made.h - 1) * made.w + min(i % w, made.w - 1)
            fun part(c: Int) = (made.data[c * area + at] * 255f).roundToInt().coerceIn(0, 255)
            (argb[i] and 0xFF000000.toInt()) or (part(0) shl 16) or (part(1) shl 8) or part(2)
        }.let { if (ownColors) keepColors(it, argb) else it }
        val file = aiFile(context, "png")
        var good = false
        try {
            val bitmap = Bitmap.createBitmap(painted, w, h, Bitmap.Config.ARGB_8888)
            withContext(Dispatchers.IO) { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { AppText.get(R.string.ai_cannot_save_image) } } }
            bitmap.recycle()
            aiMedia(context, file, "image/png", mapOf("width" to "$w", "height" to "$h", "orientation" to "${media.orientation}")).also { good = true; progress(1f) }
        } finally { if (!good) file.delete() }
    }
}
