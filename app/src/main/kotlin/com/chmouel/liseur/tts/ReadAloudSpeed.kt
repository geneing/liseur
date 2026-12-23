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
 *
 * The 2× ceiling is this fork's deliberate divergence from upstream
 * (3× presets and slider on `main`); keep it on upstream merges rather
 * than taking upstream's range wholesale. Upstream's names for the same
 * notions ([of], [adjust], [SLIDER_STEPS], [SHEET_PRESETS]) are kept as
 * the same snapped values so upstream call sites work unchanged.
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

    /** Upstream's name for [steps], for its speed sheet's slider. */
    val SLIDER_STEPS: Int = steps

    /**
     * The rates the media button walks through. One tap on a headset or a
     * notification cannot drag a slider, so its shortcut keeps the round
     * rates; every one of them is a notch of the slider.
     */
    val quickSteps = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    /** Upstream's name for [quickSteps]. */
    val PRESETS: List<Float> = quickSteps

    /** The rates upstream's speed sheet offers as buttons; all within this fork's ceiling. */
    val SHEET_PRESETS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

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

    /** Upstream's name for [snap]: a stored rate rounded once to the nearest notch. */
    fun of(stored: Float): Float = snap(stored)

    /** [speed] moved by [steps] notches, held at the ends of the slider. */
    fun adjust(speed: Float, steps: Int): Float = snap(sanitize(speed) + steps * STEP)

    /** "1", "1.15" or "0,75": the number as [locale] writes it, without trailing zeros. */
    fun number(speed: Float, locale: Locale, preset: Boolean = false): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = if (preset) 1 else 0
            maximumFractionDigits = 2
        }.format(speed)
}
