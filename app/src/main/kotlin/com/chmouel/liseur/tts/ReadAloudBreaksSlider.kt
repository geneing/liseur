package com.chmouel.liseur.tts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings

/**
 * The two break sliders of Settings, Read aloud.
 *
 * The value on show follows the thumb, the saved one follows only once it
 * is let go, and the slider only lands on the notches the timing offers
 * ([ReadAloudBreaks.STEP_MILLIS] and the quarter multiples). The paragraph
 * slider shows the milliseconds it works out to, so a multiple means
 * something without arithmetic.
 */
@Composable
internal fun ReadAloudSentenceBreakSlider(
    sentenceMillis: Int,
    onSentenceBreakChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sliderValue by remember(sentenceMillis) {
        mutableIntStateOf(ReadAloudBreaks.snapMillis(sentenceMillis))
    }
    val title = stringResource(R.string.read_aloud_sentence_break)
    BreakSlider(
        title = title,
        detail = stringResource(R.string.read_aloud_sentence_break_detail),
        valueText = stringResource(R.string.read_aloud_sentence_break_value, sliderValue),
        value = sliderValue.toFloat(),
        range = AppSettings.SENTENCE_BREAK_MILLIS.first.toFloat()..AppSettings.SENTENCE_BREAK_MILLIS.last.toFloat(),
        steps = ReadAloudBreaks.steps,
        onValueChange = { sliderValue = ReadAloudBreaks.snapMillis(it.toInt()) },
        onValueChangeFinished = { onSentenceBreakChange(sliderValue) },
        modifier = modifier,
    )
}

/** The paragraph break, as a multiple of the sentence break; [breaks] carries both. */
@Composable
internal fun ReadAloudParagraphBreakSlider(
    breaks: ReadAloudBreaks,
    onParagraphFactorChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var factor by remember(breaks.paragraphFactor) {
        mutableFloatStateOf(ReadAloudBreaks.snapFactor(breaks.paragraphFactor))
    }
    val locale = LocalConfiguration.current.locales[0]
    val title = stringResource(R.string.read_aloud_paragraph_break)
    BreakSlider(
        title = title,
        detail = stringResource(R.string.read_aloud_paragraph_break_detail),
        valueText = stringResource(
            R.string.read_aloud_paragraph_break_value,
            ReadAloudBreaks.factorText(factor, locale),
            ReadAloudBreaks.of(breaks.sentenceMillis, factor).paragraphMillis,
        ),
        value = factor,
        range = AppSettings.PARAGRAPH_BREAK_FACTOR,
        steps = ReadAloudBreaks.paragraphSteps,
        onValueChange = { factor = ReadAloudBreaks.snapFactor(it) },
        onValueChangeFinished = { onParagraphFactorChange(factor) },
        modifier = modifier,
    )
}

@Composable
private fun BreakSlider(
    title: String,
    detail: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(text = valueText, style = MaterialTheme.typography.labelLarge)
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = range.start..range.endInclusive,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .semantics {
                    contentDescription = title
                    stateDescription = valueText
                },
        )
    }
}
