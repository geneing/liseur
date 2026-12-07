package com.chmouel.liseur.tts

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The speech rates reading aloud offers, 1 being as the voice speaks.
 *
 * It is one slider rather than a list of presets: from [MIN] to [MAX] in
 * notches of [STEP], so a reader can land between the old presets. The
 * stored rate is the rate itself, snapped here on the way in and out, so
 * a value saved by an older build still lands on the notch it meant.
 */
internal object ReadAloudSpeed {
    /** The slowest and fastest rates, unchanged from when they were presets. */
    const val MIN = 0.75f
    const val MAX = 2f

    /** The distance between two notches: fine enough to tune, whole enough to name. */
    const val STEP = 0.05f

    /** As the voice speaks, and the fallback for a stored value that is not a number. */
    const val DEFAULT = 1f

    /** How many notches lie between [MIN] and [MAX]. */
    val tickCount: Int = ((MAX - MIN) / STEP).roundToInt()

    /** Compose counts a slider's `steps` as the notches between its ends, not the intervals. */
    val steps: Int = tickCount - 1

    /**
     * The rates the media button walks through. One tap on a headset or a
     * notification cannot drag a slider, so its shortcut keeps the round
     * rates; every one of them is a notch of the slider.
     */
    val quickSteps = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    /** [speed] made usable: within the slider, or [DEFAULT] when it is not a number. */
    fun sanitize(speed: Float): Float =
        if (speed.isFinite()) speed.coerceIn(MIN, MAX) else DEFAULT

    /**
     * The notch nearest [speed].
     *
     * Counted in hundredths so the result is the float nearest a two-decimal
     * rate: walking the notches by adding [STEP] would drift off the rate
     * it names.
     */
    fun snap(speed: Float): Float {
        val ticks = ((sanitize(speed) - MIN) / STEP).roundToInt().coerceIn(0, tickCount)
        val hundredths = (MIN * 100).roundToInt() + ticks * (STEP * 100).roundToInt()
        return hundredths / 100f
    }

    /** "1", "1.15" or "0,75": the number as [locale] writes it, without trailing zeros. */
    fun number(speed: Float, locale: Locale): String =
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(speed)
}
