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

/**
 * The speech-rate slider, shared by the player and Settings, Read aloud.
 *
 * The rate on show follows the thumb as it moves; the saved rate follows
 * only once it is let go, as with the reader's other sliders: what is
 * written down is the answer, not the sweep of the thumb getting to it.
 * Every notch is [ReadAloudSpeed.STEP] apart, and the value reads as the
 * reader's language writes numbers.
 */
@Composable
internal fun ReadAloudSpeedSlider(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    var sliderValue by remember(speed) { mutableFloatStateOf(ReadAloudSpeed.snap(speed)) }
    val label = stringResource(R.string.read_aloud_speed)
    val value = stringResource(R.string.read_aloud_speed_value, ReadAloudSpeed.number(sliderValue, locale))
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            Text(text = value, style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            value = sliderValue,
            onValueChange = { sliderValue = ReadAloudSpeed.snap(it) },
            onValueChangeFinished = { onSpeedChange(sliderValue) },
            valueRange = ReadAloudSpeed.MIN..ReadAloudSpeed.MAX,
            steps = ReadAloudSpeed.steps,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = value
                },
        )
    }
}
