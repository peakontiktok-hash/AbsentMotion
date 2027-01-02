package app.absentmotion.ui.export

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.writeProjectPackage
import app.absentmotion.effects.AddedEffectStore
import app.absentmotion.library.AppSettings
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.ParcelSent
import app.absentmotion.library.ParcelTrouble
import app.absentmotion.library.sendParcel
import app.absentmotion.model.Scene
import app.absentmotion.model.effects
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.text
import app.absentmotion.i18n.txt
import app.absentmotion.platform.LocalContext
import app.absentmotion.ui.editor.MotionSheet
import app.absentmotion.ui.editor.panels.RampChip
import app.absentmotion.ui.home.QrCode
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.home.DialogPill
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun qrPicture(text: String, cell: Int = 14, margin: Int = 4): Triple<IntArray, Int, Int> {
    val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to margin, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    val side = code.width * cell
    return Triple(IntArray(side * side) { i -> if (code[(i % side) / cell, (i / side) / cell]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }, side, side)
}

internal fun Scene.absentOnly(): Int = layers.sumOf { layer -> layer.effects.count { it["id"]?.startsWith("absent.") == true } }

private suspend fun pack(context: android.content.Context, scene: Scene, progress: suspend (Float) -> Unit): File = withContext(Dispatchers.IO) {
    val folder = File(context.cacheDir, "send").apply { mkdirs() }
    val file = File(folder, "qr-${System.nanoTime()}.absproj")
    try {
        var shown = 0f
        file.outputStream().use { out ->
            writeProjectPackage(scene, out, MediaAccess.forApp(context), { uri -> runCatching { context.contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull() }, null, AddedEffectStore(context.filesDir).bundled(scene)) { shown = it }
        }
        progress(shown)
        file
    } catch (e: Throwable) { file.delete(); throw e }
}

@Composable
internal fun QrShareSheet(scene: Scene, settings: AppSettings, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var days by remember { mutableIntStateOf(7) }
    var busy by remember { mutableFloatStateOf(-1f) }
    var note by remember { mutableStateOf<UiText?>(null) }
    var sent by remember { mutableStateOf<ParcelSent?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val special = remember(scene) { scene.absentOnly() }
    fun work(run: suspend () -> Unit) {
        if (job?.isActive == true) return
        note = null
        job = scope.launch {
            try { run() } catch (e: CancellationException) { throw e }
            catch (e: ParcelTrouble) { note = e.text }
            catch (e: app.absentmotion.export.ExportError) { note = e.text }
            catch (_: Exception) { note = txt(R.string.qr_failed) } finally { busy = -1f }
        }
    }
    MotionSheet(stringResource(R.string.qr_title), { job?.cancel(); onClose() }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(bottom = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            val done = sent
            if (done == null) {
                Text(stringResource(R.string.qr_about), Modifier.fillMaxWidth(), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
                Text(stringResource(R.string.qr_keep), Modifier.fillMaxWidth(), color = Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().heightIn(min = 36.dp, max = 36.dp), Arrangement.spacedBy(6.dp)) {
                    for ((value, name) in listOf(1 to R.string.qr_day, 7 to R.string.qr_week, 30 to R.string.qr_month)) RampChip(stringResource(name), busy < 0f, days == value, Modifier.weight(1f)) { days = value }
                }
                if (special > 0) Text(stringResource(R.string.qr_special, special), Modifier.fillMaxWidth(), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
                if (busy >= 0f) LinearProgressIndicator(progress = { busy.coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = Am.Accent, trackColor = Am.Field)
                DialogPill(stringResource(R.string.qr_make), Modifier.fillMaxWidth().testTag("qr-make"), enabled = busy < 0f) {
                    busy = 0f
                    work {
                        val file = pack(context, scene) { busy = 0.1f }
                        try { sent = sendParcel(settings.cloudServer, settings.cloudCode, file, days) { f -> withContext(Dispatchers.Main) { busy = 0.1f + 0.9f * f } } }
                        finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { file.delete() } }
                    }
                }
            } else {
                QrCode(done.link, Modifier.widthIn(max = 260.dp).fillMaxWidth().testTag("qr-code"))
                Text(stringResource(R.string.qr_ready, java.text.DateFormat.getDateInstance().format(java.util.Date(done.until))), Modifier.fillMaxWidth(), color = Am.OnDark, fontSize = 14.sp, lineHeight = 19.sp)
                Text(stringResource(R.string.qr_alight), Modifier.fillMaxWidth(), color = Am.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp)
                DialogPill(stringResource(R.string.qr_save), Modifier.fillMaxWidth().testTag("qr-save"), enabled = busy < 0f) {
                    work {
                        withContext(Dispatchers.IO) {
                            val (pixels, w, h) = qrPicture(done.link)
                            val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                            try { MediaStoreExport(context).save(null, "Absent QR ${System.currentTimeMillis() / 1000}.png", "image/png") { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) } } finally { bitmap.recycle() }
                        }
                        note = txt(R.string.qr_saved)
                    }
                }
                DialogPill(stringResource(R.string.qr_copy), Modifier.fillMaxWidth(), primary = false, editor = true) { clipboard.setText(AnnotatedString(done.link)); note = txt(R.string.qr_copied) }
                DialogPill(stringResource(R.string.qr_remove), Modifier.fillMaxWidth(), primary = false, editor = true, enabled = busy < 0f) { work { done.drop(); sent = null; note = txt(R.string.qr_removed) } }
            }
            note?.let { Text(it.text(), Modifier.fillMaxWidth().testTag("qr-note"), color = Am.OnDark, fontSize = 14.sp, lineHeight = 19.sp) }
        }
    }
}
