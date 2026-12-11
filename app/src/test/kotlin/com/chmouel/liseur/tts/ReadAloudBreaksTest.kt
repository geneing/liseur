package com.chmouel.liseur.tts

import com.chmouel.liseur.data.settings.AppSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.tokenizer.TextTokenizer

@OptIn(ExperimentalReadiumApi::class)
class ReadAloudBreaksTest {

    // Stands in for ICU: a sentence ends after ". ".
    private val sentences = TextTokenizer { data ->
        val ranges = mutableListOf<IntRange>()
        var start = 0
        Regex("""\. """).findAll(data).forEach {
            ranges += start..it.range.first
            start = it.range.last + 1
        }
        if (start < data.length) ranges += start until data.length
        ranges
    }

    private val one = SpeechPlace("ch1.xhtml", "#p1", "One.", null)
    private val two = SpeechPlace("ch1.xhtml", "#p1", "Two.", "One. ")
    private val three = SpeechPlace("ch1.xhtml", "#p2", "Three.", "One. Two. ")

    @Test
    fun `the default is a hearable sentence break and twice it between paragraphs`() {
        val breaks = ReadAloudBreaks()
        assertEquals(AppSettings.DEFAULT_SENTENCE_BREAK_MILLIS, breaks.sentenceMillis)
        assertEquals(AppSettings.DEFAULT_PARAGRAPH_FACTOR, breaks.paragraphFactor, 0f)
        assertEquals(200, breaks.sentenceMillis)
        assertEquals(2f, breaks.paragraphFactor, 0f)
        assertEquals(400, breaks.paragraphMillis)
    }

    @Test
    fun `a break outside its range is brought within it, an edited length keeps its milliseconds`() {
        assertEquals(50, ReadAloudBreaks.of(-10, 2f).sentenceMillis)
        assertEquals(500, ReadAloudBreaks.of(5_000, 2f).sentenceMillis)
        assertEquals(1f, ReadAloudBreaks.of(50, 0f).paragraphFactor, 0f)
        assertEquals(3f, ReadAloudBreaks.of(50, 9f).paragraphFactor, 0f)
        assertEquals(137, ReadAloudBreaks.of(137, 2f).sentenceMillis)
        assertEquals(137 * 2, ReadAloudBreaks.of(137, 2f).paragraphMillis)
        // A quarter of the sentence break, rounded to the milliseconds the ear hears.
        assertEquals(450, ReadAloudBreaks.of(200, 2.25f).paragraphMillis)
        assertEquals(171, ReadAloudBreaks.of(137, 1.25f).paragraphMillis)
    }

    @Test
    fun `the sliders land on their notches, never past their ends`() {
        assertEquals(50, ReadAloudBreaks.snapMillis(50))
        assertEquals(75, ReadAloudBreaks.snapMillis(63))
        assertEquals(500, ReadAloudBreaks.snapMillis(999))
        assertEquals(50, ReadAloudBreaks.snapMillis(5))
        assertEquals(25, ReadAloudBreaks.STEP_MILLIS)
        assertEquals(17, ReadAloudBreaks.steps)
        assertEquals(1f, ReadAloudBreaks.snapFactor(0f), 0f)
        assertEquals(3f, ReadAloudBreaks.snapFactor(9f), 0f)
        assertEquals(7, ReadAloudBreaks.paragraphSteps)
    }

    @Test
    fun `a paragraph factor lands on its nearest quarter, never past its ends`() {
        assertEquals(1f, ReadAloudBreaks.snapFactor(1f), 0f)
        assertEquals(1f, ReadAloudBreaks.snapFactor(1.1f), 0f)
        assertEquals(1.25f, ReadAloudBreaks.snapFactor(1.13f), 0f)
        assertEquals(2f, ReadAloudBreaks.snapFactor(2f), 0f)
        assertEquals(2f, ReadAloudBreaks.snapFactor(2.1f), 0f)
        assertEquals(2.25f, ReadAloudBreaks.snapFactor(2.13f), 0f)
        assertEquals(2.5f, ReadAloudBreaks.snapFactor(2.5f), 0f)
        assertEquals(3f, ReadAloudBreaks.snapFactor(2.9f), 0f)
        assertEquals(2f, ReadAloudBreaks.snapFactor(Float.NaN), 0f)
        // Every notch is exactly where it should stay.
        val notches = generateSequence(1f) { it + 0.25f }.takeWhile { it <= 3f }.toList()
        assertEquals(listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 2.75f, 3f), notches)
        notches.forEach { assertEquals(it, ReadAloudBreaks.snapFactor(it), 0f) }
    }

    @Test
    fun `a break is a whole number of frames, silence two bytes each`() {
        assertEquals(1_200, ReadAloudBreaks.frames(50, 1f))
        assertEquals(2_400, ReadAloudBreaks.frames(100, 1f))
        assertEquals(24, ReadAloudBreaks.frames(1))
        assertEquals(2_400, ReadAloudBreaks.silence(1_200).size)
        assertTrue(ReadAloudBreaks.silence(1_200).all { it == 0.toByte() })
    }

    @Test
    fun `a break keeps its wall-clock length whatever the speed`() {
        // 500 ms at 1.35x (the stored speed of the phone in the report): the
        // track stretches 16,200 frames to the same half second.
        assertEquals(16_200, ReadAloudBreaks.frames(500, 1.35f))
        assertEquals(9_000, ReadAloudBreaks.frames(500, 0.75f))
        assertEquals(18_000, ReadAloudBreaks.frames(500, 1.5f))
        val frames = ReadAloudBreaks.frames(500, 1.5f)
        assertEquals(500.0, frames * 1_000.0 / (SpeechAudio.SAMPLE_RATE * 1.5), 0.5)
    }

    @Test
    fun `several sentences in one request keep the break between them`() = runTest {
        val asked = mutableListOf<String>()
        val audio = sayWithBreaks("One. Two. Three.", ReadAloudBreaks.of(50, 2f), sentences) { piece ->
            asked += piece
            SpeechAudio(ByteArray(8) { 0x11.toByte() })
        }
        assertEquals(listOf("One.", "Two.", "Three."), asked)
        // Three four-frame pieces with 1,200 frames of silence between them.
        assertEquals(3 * 4 + 2 * 1_200, audio.frames)
        assertEquals(0x11, audio.pcm[0].toInt())
        // The first gap starts after the first sentence, the second after the second.
        assertEquals(0, audio.pcm[8].toInt())
        assertEquals(0x11, audio.pcm[8 + 2_400].toInt())
        assertEquals(0, audio.pcm[8 + 2_400 + 8].toInt())
    }

    @Test
    fun `a request of one sentence is asked once and left as the voice made it`() = runTest {
        var asked = 0
        val audio = sayWithBreaks("Only one sentence.", ReadAloudBreaks.of(50, 2f), sentences) {
            asked++
            SpeechAudio(ByteArray(8))
        }
        assertEquals(1, asked)
        assertEquals(4, audio.frames)
    }

    @Test
    fun `a voice with no breaks keeps its batching and its audio untouched`() = runTest {
        val asked = mutableListOf<String>()
        val audio = sayWithBreaks("One. Two. Three.", null, sentences) { piece ->
            asked += piece
            SpeechAudio(ByteArray(8))
        }
        assertEquals(listOf("One. Two. Three."), asked)
        assertEquals(4, audio.frames)
    }

    @Test
    fun `the gap is the sentence break inside a paragraph and the paragraph break between two`() {
        val breaks = ReadAloudBreaks.of(50, 3f)
        assertEquals(0, breaks.silenceBefore(null, one))
        assertEquals(breaks.sentenceMillis, breaks.silenceBefore(one, two))
        assertEquals(breaks.paragraphMillis, breaks.silenceBefore(two, three))
        assertEquals(150, breaks.paragraphMillis)
    }

    @Test
    fun `a new resource is a paragraph break, an unmapped block is only a sentence break`() {
        val breaks = ReadAloudBreaks()
        val chapter = SpeechPlace("ch2.xhtml", "#p1", "A new chapter.", null)
        assertEquals(breaks.paragraphMillis, breaks.silenceBefore(two, chapter))
        // Readium gives no block selector here: never a pause longer than a sentence's inside one.
        val unmapped = SpeechPlace("ch1.xhtml", null, "Four.", "One. Two. ")
        assertEquals(breaks.sentenceMillis, breaks.silenceBefore(two, unmapped))
        // Neither side can tell: the same answer, rather than a guess.
        assertEquals(breaks.sentenceMillis, breaks.silenceBefore(unmapped, unmapped.copy(text = "Five.")))
    }

    @Test
    fun `several sentences at a faster speed keep the break in wall clock`() = runTest {
        val audio = sayWithBreaks("One. Two.", ReadAloudBreaks.of(200, 2f), sentences, rate = { 1.5f }) {
            SpeechAudio(ByteArray(8) { 0x11.toByte() })
        }
        // 200 ms at 1.5x is 7,200 frames of silence (14,400 bytes) between the two pieces.
        assertEquals(7_200, ReadAloudBreaks.frames(200, 1.5f))
        assertEquals(4 + 7_200 + 4, audio.frames)
        assertEquals(0x11, audio.pcm[0].toInt())
        assertEquals(0, audio.pcm[8].toInt())
        assertEquals(0x11, audio.pcm[8 + 14_400].toInt())
    }
}
