package com.chmouel.liseur.tts

import android.media.AudioFormat
import android.speech.tts.Voice
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A voice of the device's speech engine as offered: its engine name, its
 * language, its number within it, and what kind of voice it is. Two voices
 * of one language are told apart by their [language]'s region or script,
 * as in `en-US` and `en-GB`.
 */
internal data class DeviceVoice(
    val id: String,
    val language: String,
    /** Its number among the voices of [language] that have no readable name, from 1; 0 for the others. */
    val number: Int,
    val needsNetwork: Boolean = false,
    /** Whether the engine has the voice's data on the device; a star one may still have to be fetched. */
    val installed: Boolean = true,
    /** The engine rates it below normal quality, as it rates the old voices every phone carries. */
    val lowQuality: Boolean = false,
) {
    /** Which of the three kinds of Android voice this is. */
    val kind: Kind get() = DeviceVoices.kind(id, lowQuality)

    /** What it is called, the words for its gender left to the screen. */
    val name: Name get() = DeviceVoices.name(id, number, lowQuality)

    /** The kinds an engine's voices fall into, best first, as [ordinal] ranks them in a list. */
    enum class Kind {
        /** An ML Kit star voice, which the framework downloads once and then speaks on the device. */
        ML_KIT,

        /** A modern `xx-yy-x-code-local` voice. */
        ENHANCED,

        /** An old low-quality voice, such as Pico's `eng-usa`, present on every phone. */
        LEGACY,
    }

    /** What a voice is called, before the words for a gender, which only a translation can give. */
    sealed interface Name {
        /** A star voice: its number, as in "Star 04", and its gender when Google publishes one. */
        data class Star(val number: Int, val gender: VoiceLabel.Gender?) : Name

        /** A modern voice's engine code, as in "TPC". */
        data class Code(val code: String) : Name

        /** An id with nothing readable in it: the voice's [number] within its language. */
        data class Numbered(val number: Int) : Name
    }
}

/** What the engine says of one of its voices. */
internal data class EngineVoice(
    val name: String,
    /** A BCP 47 tag such as `en-US`. */
    val language: String,
    val needsNetwork: Boolean,
    val installed: Boolean,
    /** `TextToSpeech.Voice.QUALITY_*`, as the engine rates it. */
    val quality: Int = Voice.QUALITY_NORMAL,
    /** `TextToSpeech.Voice.LATENCY_*`, as the engine rates it. */
    val latency: Int = Voice.LATENCY_NORMAL,
    /** The feature strings the engine published for it, `TextToSpeech.Engine.KEY_FEATURE_*` included. */
    val features: Set<String> = emptySet(),
)

internal object DeviceVoices {
    /**
     * The voice read in a language when the reader has chosen none, by
     * primary language, while the engine offers it: Google's en-US and
     * fr-FR voices that are Voice 7 and Voice 5 with the full packs
     * installed. Named rather than numbered, since numbers move as
     * voices are installed.
     */
    val PREFERRED = mapOf(
        "en" to "en-us-x-tpc-local",
        "fr" to "fr-fr-x-frd-local",
    )

    /**
     * The gender of each ML Kit star voice Google's engine publishes, by
     * engine code. Data, so the words for a gender stay in the
     * translations; a star voice not named here is shown without one.
     */
    val STAR_GENDERS: Map<String, VoiceLabel.Gender> = mapOf(
        "star02" to VoiceLabel.Gender.FEMALE,
        "star04" to VoiceLabel.Gender.MALE,
        "star05" to VoiceLabel.Gender.MALE,
        "star08" to VoiceLabel.Gender.FEMALE,
        "star11" to VoiceLabel.Gender.MALE,
        "star12" to VoiceLabel.Gender.FEMALE,
        "star13" to VoiceLabel.Gender.MALE,
        "star16" to VoiceLabel.Gender.FEMALE,
    )

    /** The [PREFERRED] voices among [voices], by primary language. */
    fun preferred(voices: List<DeviceVoice>): Map<String, String> =
        PREFERRED.filterValues { name -> voices.any { it.id == name } }

    /**
     * The [voices] that speak without a network, so no text leaves the
     * device, numbered within their language by name. Engines name voices
     * with codes nobody can read, which is why the ones whose ids say
     * nothing readable get numbers. An engine's `xx-YY-language` aliases
     * name a whole locale rather than a voice and are left out. A star
     * voice the engine has not downloaded yet is kept, so the voice
     * settings can fetch it.
     */
    fun offline(voices: Collection<EngineVoice>): List<DeviceVoice> = voices
        .filter { !it.needsNetwork }
        .filterNot { isLanguageAlias(it.name) }
        .distinctBy { it.name }
        .filter { it.installed || kind(it.name) == DeviceVoice.Kind.ML_KIT }
        .groupBy { localeTag(it.language) }
        .flatMap { (language, same) ->
            var numbered = 0
            same.sortedBy { it.name }.map { voice ->
                val lowQuality = voice.quality < Voice.QUALITY_NORMAL
                val number = when (name(voice.name, 0, lowQuality)) {
                    is DeviceVoice.Name.Numbered -> ++numbered
                    else -> 0
                }
                DeviceVoice(
                    id = voice.name,
                    language = language,
                    number = number,
                    needsNetwork = voice.needsNetwork,
                    installed = voice.installed,
                    lowQuality = lowQuality,
                )
            }
        }

    /**
     * The voice to read with: the [stored] one when it is offered, else
     * the [PREFERRED] one for [locale]'s language, else the engine's
     * [default], else the first in the language of [locale], else the
     * first. Only an installed voice is chosen on its own: an undownloaded
     * star voice is offered, but never picked for a reader who chose none.
     */
    fun pick(voices: List<DeviceVoice>, stored: String?, default: String?, locale: Locale): DeviceVoice? {
        voices.firstOrNull { it.id == stored }?.let { return it }
        val usable = voices.filter { it.installed }
        return usable.firstOrNull { it.id == PREFERRED[locale.language] }
            ?: usable.firstOrNull { it.id == default }
            ?: usable.firstOrNull { Locale.forLanguageTag(it.language).language == locale.language }
            ?: usable.firstOrNull()
    }

    /**
     * [voices] by locale, the reader's own language first, then its own
     * variant of it, then by tag; within a locale the best kind of voice
     * first: the ML Kit stars, then the modern ones, then the old numbered
     * ones. A voice whose tag names no region or script is grouped by what
     * its tag does name.
     */
    fun grouped(voices: List<DeviceVoice>, locale: Locale): List<Pair<String, List<DeviceVoice>>> =
        voices.groupBy { localeTag(it.language) }
            .mapValues { (_, same) -> same.sortedWith(compareBy<DeviceVoice>({ it.kind }, { it.id })) }
            .toList()
            .sortedWith(
                compareBy<Pair<String, List<DeviceVoice>>> {
                    SpeechLanguage.primary(it.first) != locale.language
                }.thenBy {
                    SpeechLanguage.primary(it.first)
                }.thenBy {
                    it.first != localeTag(locale.toLanguageTag())
                }.thenBy { it.first },
            )

    /** [language] in canonical form, `en-US`; the tag as it is written when it is not one, and blank when it names nothing. */
    fun localeTag(language: String): String = SpeechLanguage.normalize(language) ?: language.trim()

    /**
     * How [language] is named in [appLocale], as "English (United Kingdom)"
     * or "Spanish (United States)": the region is part of a voice's
     * identity, not just its language. The tag as written when the locale
     * system has no name for it, and nothing when it names nothing, so a
     * voice whose region is unknown never shows an empty bracket.
     */
    fun localeName(language: String, appLocale: Locale): String {
        val tag = localeTag(language)
        val parsed = Locale.forLanguageTag(tag)
        val name = if (parsed.language.isEmpty()) "" else parsed.getDisplayName(appLocale)
        return name.replace(EMPTY_BRACKETS, "").trim().ifBlank { tag }
    }

    /** What a name may still carry when its region is unknown, as in "English ()". */
    private val EMPTY_BRACKETS = Regex("""\s*\(\s*\)""")

    /**
     * The engine code of a voice, `tpc` for `en-us-x-tpc-local` and
     * `star04` for `en-us-x-star04-local`; the last segment of an id that
     * has no such code; null when the id has nothing to read.
     */
    fun shortName(id: String): String? =
        id.substringAfter("-x-", missingDelimiterValue = "")
            .substringBeforeLast('-')
            .takeIf { it.isNotBlank() }
            ?: id.substringAfterLast('-').takeIf { it.isNotBlank() }

    /** Which of the [DeviceVoice.Kind]s [id] is; [lowQuality] is the engine's own rating. */
    fun kind(id: String, lowQuality: Boolean = false): DeviceVoice.Kind {
        val coded = id.contains("-x-")
        val short = shortName(id)
        return when {
            coded && short != null && short.startsWith("star") -> DeviceVoice.Kind.ML_KIT
            coded && !lowQuality -> DeviceVoice.Kind.ENHANCED
            else -> DeviceVoice.Kind.LEGACY
        }
    }

    /** What [id] is called: a star's number, a modern voice's code, or the [number] within its language. */
    fun name(id: String, number: Int, lowQuality: Boolean = false): DeviceVoice.Name =
        when (kind(id, lowQuality)) {
            DeviceVoice.Kind.ML_KIT -> {
                val short = shortName(id).orEmpty()
                val star = short.removePrefix("star").toIntOrNull()
                if (star == null) {
                    DeviceVoice.Name.Numbered(number)
                } else {
                    DeviceVoice.Name.Star(star, STAR_GENDERS[short])
                }
            }
            DeviceVoice.Kind.ENHANCED -> DeviceVoice.Name.Code(shortName(id).orEmpty().uppercase(Locale.US))
            DeviceVoice.Kind.LEGACY -> DeviceVoice.Name.Numbered(number)
        }

    /** Where [id] belongs in a list of one language's voices, lowest first. */
    fun rank(id: String): Int = kind(id).ordinal

    /** An engine's alias for a whole locale, such as `en-US-language`: not a voice to read with. */
    private fun isLanguageAlias(id: String): Boolean = id.endsWith("-language")

    /**
     * The engine's audio as [SpeechAudio] wants it: mono 16-bit at
     * [SpeechAudio.SAMPLE_RATE]. Channels are averaged and the rate is
     * changed by linear interpolation, which is plenty for a voice.
     * Null for an [encoding] it does not know.
     */
    fun toSpeechPcm(audio: ByteArray, sampleRate: Int, encoding: Int, channels: Int): ByteArray? {
        if (sampleRate <= 0 || channels <= 0) return null
        if (encoding == AudioFormat.ENCODING_PCM_16BIT && channels == 1 && sampleRate == SpeechAudio.SAMPLE_RATE) {
            return audio.copyOf(audio.size - audio.size % 2)
        }
        val buffer = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN)
        val samples: FloatArray = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> FloatArray(audio.size / 2) { buffer.getShort(it * 2) / 32768f }
            AudioFormat.ENCODING_PCM_8BIT -> FloatArray(audio.size) { ((audio[it].toInt() and 0xFF) - 128) / 128f }
            AudioFormat.ENCODING_PCM_FLOAT -> FloatArray(audio.size / 4) { buffer.getFloat(it * 4) }
            else -> return null
        }
        val frames = samples.size / channels
        val mono = FloatArray(frames) { f ->
            var sum = 0f
            for (c in 0 until channels) sum += samples[f * channels + c]
            sum / channels
        }
        val outFrames = if (sampleRate == SpeechAudio.SAMPLE_RATE) {
            frames
        } else {
            (frames.toLong() * SpeechAudio.SAMPLE_RATE / sampleRate).toInt()
        }
        val out = ByteBuffer.allocate(outFrames * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until outFrames) {
            val at = i.toDouble() * sampleRate / SpeechAudio.SAMPLE_RATE
            val left = at.toInt().coerceAtMost(frames - 1)
            val right = (left + 1).coerceAtMost(frames - 1)
            val value = mono[left] + (mono[right] - mono[left]) * (at - left).toFloat()
            out.putShort((value.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        }
        return out.array()
    }
}
