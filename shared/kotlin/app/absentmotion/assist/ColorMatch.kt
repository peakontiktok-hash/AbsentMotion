package app.absentmotion.assist

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.absentmotion.ai.argb
import app.absentmotion.library.openableUri
import app.absentmotion.media.FrameReader
import app.absentmotion.media.decodePicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object ColorMatch {
    private class Spread(val mean: DoubleArray, val turn: Array<DoubleArray>)

    private fun spread(pixels: IntArray): Spread? {
        val mean = DoubleArray(3)
        val sums = Array(3) { DoubleArray(3) }
        var count = 0
        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            val c = doubleArrayOf(((p shr 16) and 255) / 255.0, ((p shr 8) and 255) / 255.0, (p and 255) / 255.0)
            for (i in 0..2) { mean[i] += c[i]; for (k in 0..2) sums[i][k] += c[i] * c[k] }
            count++
        }
        if (count < 16) return null
        for (i in 0..2) mean[i] /= count.toDouble()
        for (i in 0..2) for (k in 0..2) sums[i][k] = sums[i][k] / count - mean[i] * mean[k] + if (i == k) 0.0006 else 0.0
        return Spread(mean, sums)
    }

    private fun times(a: Array<DoubleArray>, b: Array<DoubleArray>) = Array(3) { i -> DoubleArray(3) { k -> (0..2).sumOf { a[i][it] * b[it][k] } } }

    private fun power(source: Array<DoubleArray>, low: Double = 0.0, high: Double = Double.MAX_VALUE, change: (Double) -> Double): Array<DoubleArray> {
        val a = Array(3) { source[it].copyOf() }
        var v = Array(3) { i -> DoubleArray(3) { if (i == it) 1.0 else 0.0 } }
        repeat(24) {
            for ((p, q) in listOf(0 to 1, 0 to 2, 1 to 2)) {
                if (abs(a[p][q]) < 1e-14) continue
                val angle = 0.5 * atan2(2 * a[p][q], a[q][q] - a[p][p])
                val j = Array(3) { i -> DoubleArray(3) { if (i == it) 1.0 else 0.0 } }
                j[p][p] = cos(angle); j[q][q] = cos(angle); j[p][q] = sin(angle); j[q][p] = -sin(angle)
                val turned = times(times(Array(3) { i -> DoubleArray(3) { j[it][i] } }, a), j)
                for (i in 0..2) turned[i].copyInto(a[i])
                v = times(v, j)
            }
        }
        val d = DoubleArray(3) { change(a[it][it].coerceAtLeast(1e-9)).coerceIn(low, high) }
        return Array(3) { i -> DoubleArray(3) { k -> (0..2).sumOf { v[i][it] * d[it] * v[k][it] } } }
    }

    fun values(mine: IntArray, wanted: IntArray): JSONObject? {
        val from = spread(mine) ?: return null
        val to = spread(wanted) ?: return null
        val half = power(from.turn) { sqrt(it) }
        val back = power(from.turn) { 1 / sqrt(it) }
        val middle = power(times(times(half, to.turn), half)) { sqrt(it) }
        val map = power(times(times(back, middle), back), 0.25, 2.6) { it }
        val out = JSONObject()
        val names = "rgb"
        for (i in 0..2) {
            for (k in 0..2) out.put("${names[i]}${names[k]}", map[i][k])
            out.put("l${names[i]}", to.mean[i] - (0..2).sumOf { map[i][it] * from.mean[it] })
        }
        return out
    }

    suspend fun pixels(context: Context, uri: String, video: Boolean): IntArray? = withContext(Dispatchers.Default) {
        if (video) FrameReader(context, uri).use { reader ->
            val stamps = reader.timestamps.sorted()
            if (stamps.isEmpty()) return@withContext null
            val picked = List(8) { stamps[(stamps.lastIndex * (it + 0.5f) / 8).toInt()] }.distinct()
            val out = ArrayList<Int>()
            reader.read(picked) { _, yuv -> yuv.argb(LOOK_W, LOOK_H, reader.colorStandard, reader.fullRange).forEach(out::add) }
            out.toIntArray()
        } else decodePicture(context.contentResolver, Uri.parse(openableUri(uri)), 256, keepOutOfMemory = true)?.let(::pixels)
    }

    fun pixels(picture: Bitmap): IntArray = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
}
