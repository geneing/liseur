package com.chmouel.liseur.tts

import com.chmouel.liseur.data.settings.AppSettings
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.tokenizer.TextTokenizer
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The silence reading aloud leaves between sentences and between
 * paragraphs.
 *
 * A device voice phonates the whole text it is given, and gives no timing
 * of its own, so the pause has to be put into the audio: one sentence is
 * asked for at a time and the silence is written between the pieces
 * ([sayWithBreaks]), while the gap from one request to the next is
 * [silenceBefore]. Readium cuts requests inside a block element, so a
 * paragraph boundary always falls between two requests; a request never
 * spans two paragraphs, which is what makes the request boundary the one
 * place a paragraph pause is needed.
 *
 * Only voices that can be asked sentence by sentence use this
 * ([SessionVoice.breaks]); a remote service speaks its own punctuation into
 * audio that cannot be cut, so it keeps its batching and its timing.
 *
 * A break is a length of wall clock, not a number of samples: at a faster
 * speed the silence holds more frames so that it lasts just as long
 * ([frames]).
 */
data class ReadAloudBreaks(
    /** Silence between two sentences, in milliseconds, kept within [AppSettings.SENTENCE_BREAK_MILLIS]. */
    val sentenceMillis: Int = AppSettings.DEFAULT_SENTENCE_BREAK_MILLIS,
    /** The paragraph break as a multiple of [sentenceMillis], within [AppSettings.PARAGRAPH_BREAK_FACTOR]. */
    val paragraphFactor: Float = AppSettings.DEFAULT_PARAGRAPH_FACTOR,
) {
    /** Silence between two paragraphs, in milliseconds. */
    val paragraphMillis: Int get() = (sentenceMillis * paragraphFactor).roundToInt()

    /**
     * The silence to play before a request at [current] that follows
     * [previous], the sentence last heard, in milliseconds: none before the
     * first sentence, the paragraph break where the block changed, the
     * sentence break otherwise. Playing on after a pause asks for no gap at
     * all: the engine resumes the sentence it held instead.
     */
    fun silenceBefore(previous: SpeechPlace?, current: SpeechPlace): Int = when {
        previous == null -> 0
        previous.endsParagraphBefore(current) -> paragraphMillis
        else -> sentenceMillis
    }

    companion object {
        /**
         * The sentence-break slider's notch. Twenty-five milliseconds is
         * 600 frames at [SpeechAudio.SAMPLE_RATE], so every notch is exact;
         * it leaves nineteen positions between the ends, few enough to hit
         * with a thumb, fine enough for the ear to hear the difference.
         */
        const val STEP_MILLIS = 25

        /** The notches between the slider's ends, as Compose counts them. */
        val steps: Int = intervals - 1

        private val intervals: Int
            get() = (AppSettings.SENTENCE_BREAK_MILLIS.last - AppSettings.SENTENCE_BREAK_MILLIS.first) / STEP_MILLIS

        /** The paragraph slider's notches between its ends, as Compose counts them. */
        val paragraphSteps: Int =
            ((AppSettings.PARAGRAPH_BREAK_FACTOR.endInclusive - AppSettings.PARAGRAPH_BREAK_FACTOR.start) /
                AppSettings.PARAGRAPH_BREAK_STEP).roundToInt() - 1

        /** [millis] brought within the slider's ends and onto its nearest notch, for showing and storing. */
        fun snapMillis(millis: Int): Int {
            val range = AppSettings.SENTENCE_BREAK_MILLIS
            val notches = ((millis.coerceIn(range) - range.first).toFloat() / STEP_MILLIS).roundToInt()
            return (range.first + notches * STEP_MILLIS).coerceIn(range)
        }

        /** [factor] brought within the multiples the paragraph slider offers, onto the nearest quarter. */
        fun snapFactor(factor: Float): Float {
            val range = AppSettings.PARAGRAPH_BREAK_FACTOR
            val usable = if (factor.isFinite()) factor.coerceIn(range) else AppSettings.DEFAULT_PARAGRAPH_FACTOR
            val notches = ((usable - range.start) / AppSettings.PARAGRAPH_BREAK_STEP).roundToInt()
            return (range.start + notches * AppSettings.PARAGRAPH_BREAK_STEP).coerceIn(range)
        }

        /** [factor] as a multiple the reader's language writes numbers in, without trailing zeros. */
        fun factorText(factor: Float, locale: Locale): String =
            NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(snapFactor(factor))

        /**
         * The breaks to play, [sentenceMillis] and [paragraphFactor] only
         * brought within their ranges. A length from an edited backup keeps
         * its own milliseconds instead of being moved to a notch, and is
         * rounded to a whole frame when it is turned into audio.
         */
        fun of(
            sentenceMillis: Int = AppSettings.DEFAULT_SENTENCE_BREAK_MILLIS,
            paragraphFactor: Float = AppSettings.DEFAULT_PARAGRAPH_FACTOR,
        ): ReadAloudBreaks = ReadAloudBreaks(
            sentenceMillis = sentenceMillis.coerceIn(AppSettings.SENTENCE_BREAK_MILLIS),
            paragraphFactor = paragraphFactor.coerceIn(AppSettings.PARAGRAPH_BREAK_FACTOR),
        )

        /** [millis] in frames of [SpeechAudio.SAMPLE_RATE], rounded to the nearest whole one. */
        fun frames(millis: Int): Int = ((millis.toLong() * SpeechAudio.SAMPLE_RATE + 500) / 1000).toInt()

        /**
         * [millis] of wall clock in frames played at [rate]: the track
         * stretches these frames by [rate], so a break keeps its length
         * whatever the speed. 500 ms at 1.5x is 18,000 frames, not 12,000,
         * and still half a second of silence.
         */
        fun frames(millis: Int, rate: Float): Int {
            // A rate from elsewhere is brought to the ones reading aloud offers, or left as the voice speaks.
            val usable = if (rate.isFinite()) {
                rate.coerceIn(ReadAloudSpeed.STEPS.first(), ReadAloudSpeed.STEPS.last())
            } else {
                1f
            }
            return (millis.toDouble() * SpeechAudio.SAMPLE_RATE * usable / 1000).roundToInt()
        }

        /** [frames] of silence: a zeroed 16-bit sample each, as every piece of speech here is. */
        fun silence(frames: Int): ByteArray = ByteArray(frames.coerceAtLeast(0) * 2)

        /**
         * [pieces] one after another with [frames] of silence between them,
         * in the one buffer a request's audio is. A single piece is left as
         * it is, so a voice that needs no pause pays nothing.
         */
        fun join(pieces: List<ByteArray>, frames: Int): ByteArray {
            if (pieces.size <= 1) return pieces.firstOrNull() ?: ByteArray(0)
            val silence = silence(frames)
            val pcm = ByteArray(pieces.sumOf { it.size } + silence.size * (pieces.size - 1))
            var at = 0
            pieces.forEachIndexed { index, piece ->
                piece.copyInto(pcm, at)
                at += piece.size
                if (index < pieces.lastIndex) {
                    silence.copyInto(pcm, at)
                    at += silence.size
                }
            }
            return pcm
        }
    }
}

/**
 * Where one request sits in the book, as far as the pauses between
 * requests care: its resource, the block element holding it, and the words
 * telling it from the same sentence said elsewhere.
 *
 * The block is Readium's `cssSelector` of the nearest block ancestor, which
 * every segment of a paragraph shares and the next paragraph does not.
 * Without one, a boundary reads as a sentence break: a pause slightly too
 * short is better than one in the middle of a paragraph.
 */
data class SpeechPlace(
    val href: String,
    val selector: String?,
    val text: String,
    val before: String?,
) {
    /** Whether a paragraph ends between this sentence and [next]. */
    fun endsParagraphBefore(next: SpeechPlace): Boolean =
        href != next.href || (selector != null && next.selector != null && selector != next.selector)

    companion object {
        private const val CSS_SELECTOR = "cssSelector"

        /** [text] at Readium's [locator]. */
        fun of(text: String, locator: Locator): SpeechPlace = SpeechPlace(
            href = locator.href.toString(),
            selector = locator.locations.otherLocations[CSS_SELECTOR] as? String,
            text = text,
            before = locator.text.before,
        )
    }
}

/**
 * [text] cut into its sentences, as the navigator cut the request, or the
 * whole of it when it cannot be cut any further.
 */
@OptIn(ExperimentalReadiumApi::class)
internal fun sentencesOf(text: String, sentences: TextTokenizer): List<String> =
    sentences.tokenize(text)
        .map { text.substring(it) }
        .filter { it.isNotBlank() }
        .ifEmpty { listOf(text) }

/**
 * Says [text] with [breaks] between its sentences.
 *
 * Each sentence is asked of the voice on its own, because a voice given
 * several at once gives no timing inside the audio it returns; the silence
 * is then written between the pieces, sized for [rate] so that it lasts
 * [ReadAloudBreaks.sentenceMillis] of wall clock once the track plays it.
 * With no [breaks] the text goes as one request, untouched: that is how
 * the remote services read, and how a device voice kept its batching
 * before this setting existed.
 */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun sayWithBreaks(
    text: String,
    breaks: ReadAloudBreaks?,
    sentences: TextTokenizer,
    rate: () -> Float = { 1f },
    synthesize: suspend (String) -> SpeechAudio,
): SpeechAudio {
    if (breaks == null) return synthesize(text)
    val pieces = sentencesOf(text, sentences)
    if (pieces.size <= 1) return synthesize(text)
    val audio = pieces.map { synthesize(it) }
    return SpeechAudio(ReadAloudBreaks.join(audio.map { it.pcm }, ReadAloudBreaks.frames(breaks.sentenceMillis, rate())))
}
