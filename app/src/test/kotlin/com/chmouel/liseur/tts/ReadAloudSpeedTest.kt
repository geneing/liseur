package com.chmouel.liseur.tts

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ReadAloudSpeedTest {
    @Test
    fun `the slider keeps the old slowest and fastest, a notch every 0_05`() {
        assertEquals(0.75f, ReadAloudSpeed.MIN)
        assertEquals(2f, ReadAloudSpeed.MAX)
        assertEquals(0.05f, ReadAloudSpeed.STEP)
        assertEquals(25, ReadAloudSpeed.tickCount)
        assertEquals(24, ReadAloudSpeed.steps)
        assertEquals(ReadAloudSpeed.steps, ReadAloudSpeed.SLIDER_STEPS)
        // The media button's round rates are notches of the same slider.
        ReadAloudSpeed.quickSteps.forEach { assertEquals(it, ReadAloudSpeed.snap(it)) }
        assertEquals(ReadAloudSpeed.quickSteps, ReadAloudSpeed.PRESETS)
    }

    @Test
    fun `all speeds survive storage and repeated adjustments in both directions`() {
        // This fork's ceiling is 2x, where upstream's slider runs to 3x.
        val speeds = (75..200 step 5).map { it / 100f }
        assertEquals(speeds, speeds.map(ReadAloudSpeed::of))
        var speed = ReadAloudSpeed.MIN
        for (expected in speeds) {
            assertEquals(expected, speed)
            speed = ReadAloudSpeed.adjust(speed, 1)
        }
        for (expected in speeds.asReversed()) {
            assertEquals(expected, speed)
            speed = ReadAloudSpeed.adjust(speed, -1)
        }
        assertEquals(0.75f, speed)
    }

    @Test
    fun `edited speeds round to the nearest twentieth and invalid speeds reset`() {
        assertEquals(1.3f, ReadAloudSpeed.of(1.31f))
        assertEquals(2f, ReadAloudSpeed.of(2.38f))
        assertEquals(2f, ReadAloudSpeed.of(Float.MAX_VALUE))
        assertEquals(0.75f, ReadAloudSpeed.of(0f))
        assertEquals(1f, ReadAloudSpeed.of(Float.NaN))
        assertEquals(1f, ReadAloudSpeed.of(Float.POSITIVE_INFINITY))
        assertEquals(1f, ReadAloudSpeed.of(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun `a stored rate lands on the nearest notch, presets included`() {
        assertEquals(1.25f, ReadAloudSpeed.snap(1.25f))
        assertEquals(2f, ReadAloudSpeed.snap(2f))
        assertEquals(0.75f, ReadAloudSpeed.snap(0.75f))
        assertEquals(1.15f, ReadAloudSpeed.snap(1.15f))
        assertEquals(1.25f, ReadAloudSpeed.snap(1.27f))
        assertEquals(1.3f, ReadAloudSpeed.snap(1.28f))
        assertEquals(1f, ReadAloudSpeed.snap(Float.NaN))
        assertEquals(1f, ReadAloudSpeed.snap(Float.POSITIVE_INFINITY))
    }

    @Test
    fun `a stored rate outside the slider is brought onto it`() {
        assertEquals(0.75f, ReadAloudSpeed.snap(0f))
        assertEquals(2f, ReadAloudSpeed.snap(5f))
        assertEquals(1f, ReadAloudSpeed.snap(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun `snapping a notch leaves it exactly there`() {
        for (tick in 0..ReadAloudSpeed.tickCount) {
            val rate = ReadAloudSpeed.MIN + tick * ReadAloudSpeed.STEP
            assertEquals(ReadAloudSpeed.snap(rate), ReadAloudSpeed.snap(ReadAloudSpeed.snap(rate)))
        }
        listOf(0.8f, 0.95f, 1.02f, 1.15f, 1.33f, 1.99f).forEach { rate ->
            assertEquals(ReadAloudSpeed.snap(rate), ReadAloudSpeed.snap(ReadAloudSpeed.snap(rate)))
        }
    }

    @Test
    fun `a rate is written as the reader's language writes numbers, without trailing zeros`() {
        assertEquals("0.75", ReadAloudSpeed.number(0.75f, Locale.US))
        assertEquals("1", ReadAloudSpeed.number(1f, Locale.US))
        assertEquals("1.15", ReadAloudSpeed.number(1.15f, Locale.US))
        assertEquals("1.25", ReadAloudSpeed.number(1.25f, Locale.US))
        assertEquals("2", ReadAloudSpeed.number(2f, Locale.US))
        assertEquals("0,75", ReadAloudSpeed.number(0.75f, Locale.FRANCE))
        assertEquals("1,5", ReadAloudSpeed.number(1.5f, Locale.FRANCE))
        assertEquals("1,3", ReadAloudSpeed.number(1.3f, Locale.FRANCE))
        assertEquals("1.0", ReadAloudSpeed.number(1f, Locale.US, preset = true))
        assertEquals("2,0", ReadAloudSpeed.number(2f, Locale.FRANCE, preset = true))
        assertEquals("0,75", ReadAloudSpeed.number(0.75f, Locale.FRANCE, preset = true))
    }
}
