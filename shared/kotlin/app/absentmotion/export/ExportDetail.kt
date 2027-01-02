package app.absentmotion.export

import android.content.Context
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiNet
import app.absentmotion.ai.GRAIN_WEIGHT
import app.absentmotion.ai.upscaleInStrips
import java.io.Closeable

internal class ExportDetail private constructor(private val net: AiNet, val width: Int, val height: Int, private val scale: Int) : Closeable {
    private val input = IntArray(width * height)

    suspend fun enlarge(small: ByteArray, full: ByteArray, alive: () -> Unit) {
        for (i in input.indices) {
            val at = i * 4
            input[i] = 0xFF000000.toInt() or ((small[at].toInt() and 255) shl 16) or ((small[at + 1].toInt() and 255) shl 8) or (small[at + 2].toInt() and 255)
        }
        val made = upscaleInStrips(net, input, width, height, scale, (height / 4).coerceIn(64, 512)) { alive() }
        for (i in made.indices) {
            val c = made[i]
            val at = i * 4
            full[at] = (c shr 16).toByte()
            full[at + 1] = (c shr 8).toByte()
            full[at + 2] = c.toByte()
            full[at + 3] = -1
        }
    }

    override fun close() = net.close()

    companion object {
        private var place: Context? = null

        fun models(kind: ExportEnhance): List<AiModel> = when (kind) {
            ExportEnhance.Off -> emptyList()
            ExportEnhance.Anime -> listOf(AiModel.Cartoon)
            else -> listOf(AiModel.Detail, AiModel.Grain)
        }

        fun missing(context: Context, kind: ExportEnhance): List<AiModel> = models(kind).filterNot { it.installed(context) }

        suspend fun prepare(context: Context, kind: ExportEnhance, progress: (Float) -> Unit) {
            place = context.applicationContext
            val need = missing(context, kind)
            need.forEachIndexed { i, model -> model.download(context) { progress((i + it) / need.size) } }
        }

        suspend fun open(kind: ExportEnhance, width: Int, height: Int): ExportDetail? {
            val context = place ?: return null
            val used = models(kind).ifEmpty { return null }
            val scale = if (width % kind.shrink == 0 && height % kind.shrink == 0) kind.shrink else 1
            return ExportDetail(AiNet.open(context, used[0], used.getOrNull(1), GRAIN_WEIGHT), width / scale, height / scale, scale)
        }
    }
}
