package app.absentmotion.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.library.openableUri
import app.absentmotion.media.decodePicture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max

internal class PhotoSlice(val file: File, val far: Float)

internal fun depthBands(depth: ByteArray, count: Int): IntArray {
    val histogram = LongArray(256)
    for (d in depth) histogram[d.toInt() and 255]++
    var centers = FloatArray(count) { (it + 0.5f) * 255f / count }
    repeat(24) {
        val sum = DoubleArray(count)
        val size = LongArray(count)
        for (v in 0..255) if (histogram[v] > 0) { val near = centers.indices.minByOrNull { abs(centers[it] - v) }!!; sum[near] += v.toDouble() * histogram[v]; size[near] += histogram[v] }
        centers = FloatArray(count) { if (size[it] == 0L) centers[it] else (sum[it] / size[it]).toFloat() }
    }
    centers.sort()
    return IntArray(count - 1) { ((centers[it] + centers[it + 1]) / 2).toInt() }
}

internal fun nearMask(mask: BooleanArray, width: Int, height: Int, reach: Int): FloatArray {
    val far = 1e6f
    val out = FloatArray(mask.size) { if (mask[it]) 0f else far }
    fun pass(i: Int, j: Int, cost: Float) { if (out[j] + cost < out[i]) out[i] = out[j] + cost }
    for (y in 0 until height) for (x in 0 until width) { val i = y * width + x; if (x > 0) pass(i, i - 1, 1f); if (y > 0) { pass(i, i - width, 1f); if (x > 0) pass(i, i - width - 1, 1.41f); if (x < width - 1) pass(i, i - width + 1, 1.41f) } }
    for (y in height - 1 downTo 0) for (x in width - 1 downTo 0) { val i = y * width + x; if (x < width - 1) pass(i, i + 1, 1f); if (y < height - 1) { pass(i, i + width, 1f); if (x < width - 1) pass(i, i + width + 1, 1.41f); if (x > 0) pass(i, i + width - 1, 1.41f) } }
    return FloatArray(mask.size) { ((reach - out[it]) / (reach * 0.35f).coerceAtLeast(1f)).coerceIn(0f, 1f) }
}

internal object PhotoLayers {
    suspend fun cut(context: Context, uri: String, count: Int, folder: File, side: Int, progress: (Float) -> Unit): List<PhotoSlice> = withContext(Dispatchers.Default) {
        val models = listOf(AiModel.Depth, AiModel.RemoveLight)
        models.forEachIndexed { i, m -> if (!m.installed(context)) m.download(context) { progress((i + it) * 0.22f) } }
        progress(0.45f)
        val picture = checkNotNull(decodePicture(context.contentResolver, Uri.parse(openableUri(uri)), side, keepOutOfMemory = true)) { AppText.get(R.string.ai_cannot_decode_image) }
        val w = picture.width
        val h = picture.height
        val argb = IntArray(w * h).also { picture.getPixels(it, 0, w, 0, 0, w, h) }
        picture.recycle()
        val seen = AiNet.openStrict(context, AiModel.Depth, AiModel.Depth.param!!, AiModel.Depth.bin).use { net -> DepthWork(false) { net.forward(listOf(Tensor(it, DEPTH_SIDE, DEPTH_SIDE, 3)), 1, DEPTH_SIDE * DEPTH_SIDE)[0].data }.map(argb, w, h) }
        progress(0.6f)
        folder.mkdirs()
        AiNet.open(context, AiModel.RemoveLight).use { net ->
            slices(argb, ByteArray(seen.size) { seen[it].toByte() }, w, h, count) { pixels, hole ->
                val made = try { inpaintArea(net, true, 512, pixels, w, h, ByteArray(hole.size) { if (hole[it]) -1 else 0 }) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (made != null) { val (window, fill) = made; for (y in 0 until window.height) for (x in 0 until window.width) { val p = (window.y + y) * w + window.x + x; if (hole[p]) pixels[p] = fill[y * window.width + x] or 0xFF000000.toInt() } }
            }.mapIndexed { i, (pixels, far) ->
                val file = File(folder, "depth-$i.png")
                val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                withContext(Dispatchers.IO) { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { AppText.get(R.string.ai_cannot_save_image) } } }
                bitmap.recycle()
                progress(0.6f + 0.4f * (i + 1) / count)
                PhotoSlice(file, far)
            }
        }
    }

    suspend fun slices(argb: IntArray, depth: ByteArray, w: Int, h: Int, count: Int, fill: suspend (IntArray, BooleanArray) -> Unit): List<Pair<IntArray, Float>> {
        val edges = depthBands(depth, count)
        fun bandOf(d: Byte): Int { val v = d.toInt() and 255; var b = 0; while (b < edges.size && v > edges[b]) b++; return b }
        val bands = IntArray(depth.size) { bandOf(depth[it]) }
        val mean = FloatArray(count) { b -> var sum = 0L; var n = 0; for (i in bands.indices) if (bands[i] == b) { sum += depth[i].toInt() and 255; n++ }; if (n == 0) b.toFloat() / (count - 1).coerceAtLeast(1) else sum / 255f / n }
        val reach = max(w, h) / 9
        return List(count) { b ->
            val pixels = argb.copyOf()
            val hole = BooleanArray(bands.size) { bands[it] > b }
            if (hole.any { it } && hole.any { !it }) {
                val wide = nearMask(hole, w, h, 5)
                val grown = BooleanArray(hole.size) { wide[it] > 0f }
                if (grown.any { !it }) { fillFrom(pixels, grown, w, h); fill(pixels, grown) }
            }
            if (b > 0) {
                val own = BooleanArray(bands.size) { bands[it] == b }
                val behind = nearMask(own, w, h, reach)
                val edge = nearMask(own, w, h, 3)
                for (i in pixels.indices) {
                    val share = if (bands[i] >= b) behind[i] else edge[i]
                    val alpha = ((pixels[i] ushr 24) * share).toInt().coerceIn(0, 255)
                    pixels[i] = (pixels[i] and 0xFFFFFF) or (alpha shl 24)
                }
            }
            pixels to 1f - mean[b]
        }
    }
}
