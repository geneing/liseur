package com.chmouel.liseur.tts

import android.media.AudioFormat
import android.speech.tts.Voice
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceVoicesTest {
    private fun engine(
        name: String,
        language: String,
        network: Boolean = false,
        installed: Boolean = true,
        quality: Int = Voice.QUALITY_NORMAL,
    ) = EngineVoice(name, language, network, installed, quality = quality)

    @Test
    fun onlyInstalledOfflineVoicesAreOfferedAndCodesAreNotNumbered() {
        val voices = DeviceVoices.offline(
            listOf(
                engine("en-us-x-tpf-local", "en-US"),
                engine("en-us-x-iob-local", "en-US"),
                engine("en-us-x-iob-network", "en-US", network = true),
                engine("en-us-x-sfg-local", "en-US", installed = false),
                engine("fr-fr-x-frc-local", "fr-FR"),
            ),
        )

        assertEquals(
            listOf(
                DeviceVoice("en-us-x-iob-local", "en-US", 0),
                DeviceVoice("en-us-x-tpf-local", "en-US", 0),
                DeviceVoice("fr-fr-x-frc-local", "fr-FR", 0),
            ),
            voices,
        )
    }

    @Test
    fun theEngineCodeIsReadOutOfTheId() {
        assertEquals("tpc", DeviceVoices.shortName("en-us-x-tpc-local"))
        assertEquals("star04", DeviceVoices.shortName("en-us-x-star04-local"))
        assertEquals("usa", DeviceVoices.shortName("eng-usa"))
        assertNull(DeviceVoices.shortName(""))
    }

    @Test
    fun theThreeKindsOfVoiceAreToldApart() {
        assertEquals(DeviceVoice.Kind.ML_KIT, DeviceVoices.kind("en-us-x-star04-local"))
        assertEquals(DeviceVoice.Kind.ML_KIT, DeviceVoices.kind("fr-fr-x-star12-local"))
        assertEquals(DeviceVoice.Kind.ENHANCED, DeviceVoices.kind("en-us-x-tpc-local"))
        assertEquals(DeviceVoice.Kind.LEGACY, DeviceVoices.kind("eng-usa"))
        // The engine rates an old voice below normal quality even with a readable id.
        assertEquals(DeviceVoice.Kind.LEGACY, DeviceVoices.kind("en-us-x-sfg-local", lowQuality = true))
    }

    @Test
    fun aNetworkVoiceIsReadTheSameWayThoughOnlyOnDeviceVoicesAreOffered() {
        val network = engine("en-us-x-tpf-network", "en-US", network = true)

        assertEquals(DeviceVoice.Kind.ENHANCED, DeviceVoices.kind(network.name))
        assertEquals(DeviceVoice.Name.Code("TPF"), DeviceVoices.name(network.name, 0))
        assertEquals(emptyList<DeviceVoice>(), DeviceVoices.offline(listOf(network)))
    }

    @Test
    fun starVoicesAreNamedWithTheirGenderAndOtherVoicesKeepTheirCodeOrNumber() {
        assertEquals(DeviceVoice.Name.Star(4, VoiceLabel.Gender.MALE), DeviceVoices.name("en-us-x-star04-local", 1))
        assertEquals(DeviceVoice.Name.Star(2, VoiceLabel.Gender.FEMALE), DeviceVoices.name("en-gb-x-star02-local", 1))
        assertEquals(DeviceVoice.Name.Star(7, null), DeviceVoices.name("en-us-x-star07-local", 1))
        assertEquals(DeviceVoice.Name.Code("TPC"), DeviceVoices.name("en-us-x-tpc-local", 0))
        assertEquals(DeviceVoice.Name.Numbered(3), DeviceVoices.name("eng-usa", 3))
    }

    @Test
    fun theLanguageAliasIsDroppedSoTheLowestVoiceIsNoLongerFirst() {
        val voices = DeviceVoices.offline(
            listOf(
                engine("en-US-language", "en-US"),
                engine("en-us-x-tpc-local", "en-US"),
                engine("eng-usa", "en-US"),
            ),
        )

        assertEquals(listOf("en-us-x-tpc-local", "eng-usa"), voices.map { it.id })
        assertEquals(DeviceVoice.Name.Code("TPC"), voices[0].name)
        // Numbered voices number from one among themselves, not among the codes.
        assertEquals(DeviceVoice.Name.Numbered(1), voices[1].name)
    }

    @Test
    fun aStoredVoiceStillResolvesOnceTheAliasIsGone() {
        val voices = DeviceVoices.offline(
            listOf(
                engine("en-US-language", "en-US"),
                engine("eng-usa", "en-US"),
                engine("en-us-x-iob-local", "en-US"),
                engine("en-us-x-tpc-local", "en-US"),
            ),
        )

        assertEquals("en-us-x-iob-local", DeviceVoices.pick(voices, "en-us-x-iob-local", null, Locale.US)?.id)
        // A saved alias is no longer offered: the preferred voice reads instead.
        assertEquals("en-us-x-tpc-local", DeviceVoices.pick(voices, "en-US-language", null, Locale.US)?.id)
    }

    @Test
    fun theStarsAreListedFirstThenTheCodesThenTheOldNumberedVoices() {
        val voices = DeviceVoices.offline(
            listOf(
                engine("en-us-x-iol-local", "en-US"),
                engine("eng-usa", "en-US"),
                engine("en-us-x-star04-local", "en-US"),
                engine("en-us-x-star02-local", "en-US"),
                engine("en-US-language", "en-US"),
            ),
        )

        assertEquals(
            listOf(
                "en-us-x-star02-local",
                "en-us-x-star04-local",
                "en-us-x-iol-local",
                "eng-usa",
            ),
            DeviceVoices.grouped(voices, Locale.US).single().second.map { it.id },
        )
    }

    @Test
    fun aStarVoiceNotDownloadedYetIsListedButNeverChosenOnItsOwn() {
        val voices = DeviceVoices.offline(
            listOf(
                engine("en-us-x-tpc-local", "en-US"),
                engine("en-us-x-star04-local", "en-US", installed = false),
            ),
        )

        assertEquals(listOf("en-us-x-star04-local"), voices.filter { !it.installed }.map { it.id })
        assertEquals(listOf("en-us-x-tpc-local"), voices.filter { it.installed }.map { it.id })
        assertEquals("en-us-x-tpc-local", DeviceVoices.pick(voices, null, null, Locale.US)?.id)
        assertFalse(deviceSpeechConfigured(Result.success(voices.filter { !it.installed })))
        assertTrue(deviceSpeechConfigured(Result.success(voices)))
    }

    @Test
    fun deviceSpeechNeedsAtLeastOneUsableOfflineVoice() {
        assertTrue(deviceSpeechConfigured(Result.success(listOf(DeviceVoice("en", "en-US", 1)))))
        assertFalse(deviceSpeechConfigured(Result.success(emptyList())))
        assertFalse(deviceSpeechConfigured(Result.failure(SpeechError.InvalidResponse("no speech engine"))))
    }

    @Test
    fun theStoredVoiceWinsThenTheEnginesDefaultThenTheReadersLanguage() {
        val en = DeviceVoice("en", "en-US", 1)
        val fr = DeviceVoice("fr", "fr-FR", 1)
        val de = DeviceVoice("de", "de-DE", 1)
        val voices = listOf(en, fr, de)

        assertEquals(fr, DeviceVoices.pick(voices, "fr", "de", Locale.ENGLISH))
        assertEquals(de, DeviceVoices.pick(voices, "gone", "de", Locale.ENGLISH))
        assertEquals(fr, DeviceVoices.pick(voices, null, "en-us-x-network", Locale.FRANCE))
        assertEquals(en, DeviceVoices.pick(voices, null, null, Locale.JAPAN))
        assertNull(DeviceVoices.pick(emptyList(), "fr", "de", Locale.FRANCE))
    }

    @Test
    fun englishAndFrenchHaveTheirOwnDefaultBeforeTheEnginesWhenOffered() {
        val tpc = DeviceVoice("en-us-x-tpc-local", "en-US", 7)
        val iob = DeviceVoice("en-us-x-iob-local", "en-US", 2)
        val frd = DeviceVoice("fr-fr-x-frd-local", "fr-FR", 5)
        val fra = DeviceVoice("fr-fr-x-fra-local", "fr-FR", 2)
        val voices = listOf(iob, tpc, fra, frd)

        assertEquals(mapOf("en" to tpc.id, "fr" to frd.id), DeviceVoices.preferred(voices))
        assertEquals(mapOf("en" to tpc.id), DeviceVoices.preferred(listOf(iob, tpc, fra)))
        assertEquals(tpc, DeviceVoices.pick(voices, null, iob.id, Locale.US))
        assertEquals(frd, DeviceVoices.pick(voices, null, fra.id, Locale.FRANCE))
        assertEquals(iob, DeviceVoices.pick(voices, iob.id, null, Locale.US))
        assertEquals(fra, DeviceVoices.pick(listOf(iob, fra), null, fra.id, Locale.FRANCE))
    }

    @Test
    fun theReadersLanguageAndVariantAreListedFirst() {
        val voices = listOf(
            DeviceVoice("de", "de-DE", 1),
            DeviceVoice("en", "en-US", 1),
            DeviceVoice("fr-ca", "fr-CA", 1),
            DeviceVoice("fr", "fr-FR", 1),
        )

        assertEquals(
            listOf("fr-FR", "fr-CA", "de-DE", "en-US"),
            DeviceVoices.grouped(voices, Locale.FRANCE).map { it.first },
        )
        // A reader of another French variant still sees French first, their own way of speaking it before the rest.
        assertEquals(
            listOf("fr-CA", "fr-FR", "de-DE", "en-US"),
            DeviceVoices.grouped(voices, Locale.CANADA_FRENCH).map { it.first },
        )
    }

    @Test
    fun aRegionIsPartOfTheVoicesIdentity() {
        val voices = listOf(
            DeviceVoice("en-us-x-star04-local", "en-US", 0),
            DeviceVoice("en-gb-x-star02-local", "en-GB", 0),
            DeviceVoice("es-es-x-star05-local", "es-ES", 0),
            DeviceVoice("es-us-x-star11-local", "es-US", 0),
        )

        // Each locale is its own group, the states last, and the reader's own variant opens the list.
        assertEquals(
            listOf("en-GB", "en-US", "es-ES", "es-US"),
            DeviceVoices.grouped(voices, Locale.UK).map { it.first },
        )
        assertEquals(
            listOf("en-US", "en-GB", "es-ES", "es-US"),
            DeviceVoices.grouped(voices, Locale.US).map { it.first },
        )
        // Star-first stays inside each region.
        assertEquals(
            listOf("en-gb-x-star02-local"),
            DeviceVoices.grouped(voices, Locale.UK).first().second.map { it.id },
        )
    }

    @Test
    fun aVoiceWithNoRegionIsGroupedUnderItsLanguageAndNamedWithoutABracket() {
        val voices = DeviceVoices.offline(listOf(engine("en-voice", "en"), engine("en-us-x-star04-local", "en-US")))
        val groups = DeviceVoices.grouped(voices, Locale.US)

        assertEquals(listOf("en-US", "en"), groups.map { it.first })
        assertEquals("English", DeviceVoices.localeName("en", Locale.ENGLISH))
        assertEquals("English (United States)", DeviceVoices.localeName("en-US", Locale.ENGLISH))
        assertEquals("English (United Kingdom)", DeviceVoices.localeName("en-gb", Locale.ENGLISH))
        assertEquals("Spanish (United States)", DeviceVoices.localeName("es-US", Locale.ENGLISH))
        assertEquals("espagnol (Espagne)", DeviceVoices.localeName("es-ES", Locale.FRENCH))
        // A tag the locale system knows nothing of is shown as written, never as an empty bracket.
        assertEquals("qq", DeviceVoices.localeName("qq", Locale.ENGLISH))
    }

    @Test
    fun aStoredVoiceStillResolvesInItsOwnRegion() {
        val voices = DeviceVoices.offline(
            listOf(
                engine("en-us-x-tpc-local", "en-US"),
                engine("en-gb-x-star02-local", "en-GB"),
                engine("es-es-x-star05-local", "es-ES"),
            ),
        )

        assertEquals("en-gb-x-star02-local", DeviceVoices.pick(voices, "en-gb-x-star02-local", null, Locale.US)?.id)
        assertEquals("es-es-x-star05-local", DeviceVoices.pick(voices, "es-es-x-star05-local", null, Locale.US)?.id)
        // With nothing stored the reader's own language still opens the pick.
        assertEquals("en-us-x-tpc-local", DeviceVoices.pick(voices, null, null, Locale.US)?.id)
    }

    @Test
    fun monoSixteenBitAtTheRightRateIsKeptAsItIs() {
        val pcm = shorts(1, -2, 300, -32768)

        assertArrayEquals(pcm, DeviceVoices.toSpeechPcm(pcm, 24_000, AudioFormat.ENCODING_PCM_16BIT, 1))
    }

    @Test
    fun stereoIsAveragedAndAHigherRateHalved() {
        // 48 kHz stereo: four frames become two at 24 kHz.
        val pcm = shorts(1000, 3000, 2000, 2000, 4000, 0, 0, 0)

        val out = DeviceVoices.toSpeechPcm(pcm, 48_000, AudioFormat.ENCODING_PCM_16BIT, 2)!!

        assertArrayEquals(intArrayOf(2000, 2000), shortsOf(out))
    }

    @Test
    fun aLowerRateIsInterpolated() {
        // 12 kHz to 24 kHz: a sample appears halfway between each pair.
        val out = DeviceVoices.toSpeechPcm(shorts(0, 1000), 12_000, AudioFormat.ENCODING_PCM_16BIT, 1)!!

        val samples = shortsOf(out)
        assertEquals(4, samples.size)
        assertEquals(0, samples[0])
        assertEquals(500, samples[1], 1)
        assertEquals(1000, samples[2], 1)
    }

    @Test
    fun eightBitAndFloatAreConverted() {
        val eight = DeviceVoices.toSpeechPcm(byteArrayOf(128.toByte(), 255.toByte()), 24_000, AudioFormat.ENCODING_PCM_8BIT, 1)!!
        assertEquals(0, shortsOf(eight)[0])
        assertEquals(32511, shortsOf(eight)[1], 300)

        val floats = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.5f).putFloat(-2f).array()
        val out = shortsOf(DeviceVoices.toSpeechPcm(floats, 24_000, AudioFormat.ENCODING_PCM_FLOAT, 1)!!)
        assertEquals(16384, out[0], 1)
        assertEquals(-32767, out[1])
    }

    @Test
    fun anUnknownFormatGivesNothing() {
        assertNull(DeviceVoices.toSpeechPcm(ByteArray(4), 24_000, AudioFormat.ENCODING_AC3, 1))
        assertNull(DeviceVoices.toSpeechPcm(ByteArray(4), 0, AudioFormat.ENCODING_PCM_16BIT, 1))
    }

    private fun shorts(vararg values: Int): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { buffer.putShort(it.toShort()) }
        return buffer.array()
    }

    private fun shortsOf(pcm: ByteArray): IntArray {
        val buffer = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(pcm.size / 2) { buffer.getShort(it * 2).toInt() }
    }

    private fun assertEquals(expected: Int, actual: Int, delta: Int) =
        assertEquals(expected.toDouble(), actual.toDouble(), delta.toDouble())
}
