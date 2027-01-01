package app.absentmotion.ui.editor.effects

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.Clarity
import app.absentmotion.ui.editor.panels.ThinSlider
import kotlin.math.roundToInt

internal val ClarityNames = listOf(R.string.audio_choice_off, R.string.clarity_auto, R.string.clarity_manual)

internal fun clarityPicked(index: Int, now: Clarity?): Clarity? = when (index) {
    0 -> null
    1 -> Clarity()
    else -> now?.copy(auto = false) ?: Clarity(auto = false, noise = 30, compression = 20, sharpen = 15)
}

internal fun clarityIndex(now: Clarity?): Int = if (now == null) 0 else if (now.auto) 1 else 2

@Composable
internal fun ClarityRows(now: Clarity?, image: Boolean, text: Color, dim: Color, enabled: Boolean = true, onChange: (Clarity) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("clarity-rows")) {
        Text(stringResource(if (now == null) R.string.clarity_off_hint else if (now.auto) R.string.clarity_auto_hint else R.string.clarity_manual_hint), Modifier.padding(top = 4.dp, bottom = 4.dp), color = dim, fontSize = 12.sp, lineHeight = 16.sp)
        if (now == null || now.auto) return@Column
        ClaritySlider(R.string.clarity_noise, now.noise, text, enabled) { onChange(now.copy(noise = it)) }
        ClaritySlider(R.string.clarity_compression, now.compression, text, enabled) { onChange(now.copy(compression = it)) }
        ClaritySlider(R.string.ai_enhance_sharpen, now.sharpen, text, enabled) { onChange(now.copy(sharpen = it)) }
        ClaritySlider(R.string.clarity_halo, now.halo, text, enabled) { onChange(now.copy(halo = it)) }
        ClaritySlider(R.string.clarity_original, now.original, text, enabled) { onChange(now.copy(original = it)) }
        if (!image) ClaritySlider(R.string.clarity_steady, now.steady, text, enabled) { onChange(now.copy(steady = it)) }
    }
}

@Composable
private fun ClaritySlider(name: Int, value: Int, color: Color, enabled: Boolean, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(name), Modifier.width(112.dp), color = color, fontSize = 13.sp, lineHeight = 15.sp, maxLines = 2)
        ThinSlider(value.toFloat(), { onChange(it.roundToInt().coerceIn(0, 100)) }, Modifier.weight(1f), enabled, 0f..100f)
        Text("$value", Modifier.width(34.dp), color = color, fontSize = 13.sp, textAlign = TextAlign.End, maxLines = 1)
    }
}
