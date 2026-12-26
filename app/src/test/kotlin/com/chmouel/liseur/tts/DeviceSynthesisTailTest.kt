package com.chmouel.liseur.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSynthesisTailTest {
    @Test
    fun `audio that ends loud is abrupt`() {
        assertTrue(endsAbruptly(pcm(5000 to 1000)))
    }

    @Test
    fun `audio with a finished utterance's silence after it is not`() {
        assertFalse(endsAbruptly(pcm(5000 to 750, 0 to 250)))
    }

    @Test
    fun `a quiet ending is not abrupt however short its silence`() {
        // Every sample is under the loudness the tail check asks for.
        assertFalse(endsAbruptly(pcm(250 to 1000)))
        assertFalse(endsAbruptly(pcm(5000 to 750, 100 to 250)))
    }

    @Test
    fun `empty audio is not abrupt`() {
        assertFalse(endsAbruptly(ByteArray(0)))
    }

    @Test
    fun `a long sentence splits at its semicolon, the mark staying with the first half`() {
        val text = "For, without actually planning it, as he looked at her, Pollo had willed a single " +
            "image to pass through his mind; and that vision was necessarily the opposite of the present."
        val halves = clauseHalves(text)
        assertEquals(
            "For, without actually planning it, as he looked at her, Pollo had willed a single " +
                "image to pass through his mind;",
            halves?.first,
        )
        assertEquals("and that vision was necessarily the opposite of the present.", halves?.second)
    }

    @Test
    fun `a colon before the middle range beats a later comma`() {
        val text = "In his mind he projected the film of a long row of grease-covered men: they were " +
            "barefoot, veiled in smoke, penetrating into the frightful stench of the church."
        val halves = clauseHalves(text)
        assertEquals("In his mind he projected the film of a long row of grease-covered men:", halves?.first)
        assertTrue(halves?.second?.startsWith("they were barefoot") == true)
    }

    @Test
    fun `without a clause mark the sentence splits at the space nearest its middle`() {
        val words = (1..30).joinToString(" ") { "word$it" }
        val halves = checkNotNull(clauseHalves(words))
        assertEquals(30, (halves.first + " " + halves.second).split(" ").size)
        assertTrue(halves.first.length <= words.length / 2)
    }

    @Test
    fun `a short text is never split`() {
        assertNull(clauseHalves("A short sentence that ends too soon."))
    }

    @Test
    fun `a long sentence is split into clause pieces within the limit`() {
        val text = "And so Uncle Esteban became part of the contraband and entered Mexico riding " +
            "the crest of a puff of trade wind, at the very port of arrival, twenty-six years " +
            "previously, of Jean Paul, the French botanist whom Aunt Luisa, only sister of " +
            "Grandfather Francisco, had never married."
        val pieces = clausePieces(text)
        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.length <= 160 })
        assertTrue(pieces.joinToString(" ").contains("the French botanist whom Aunt Luisa"))
    }

    @Test
    fun `a short sentence stays one piece`() {
        assertEquals(listOf("A short sentence that ends too soon."), clausePieces("A short sentence that ends too soon."))
    }

    @Test
    fun `a long text with no clause mark or space stays whole`() {
        val text = "a".repeat(200)
        assertEquals(listOf(text), clausePieces(text))
    }

    /** [blocks] of (sample amplitude, milliseconds) as 16-bit mono PCM. */
    private fun pcm(vararg blocks: Pair<Int, Int>): ByteArray {
        val framesPerMs = SpeechAudio.SAMPLE_RATE / 1000
        val out = ByteArray(blocks.sumOf { it.second } * framesPerMs * 2)
        var at = 0
        for ((amp, ms) in blocks) {
            repeat(ms * framesPerMs) {
                out[at] = (amp and 0xFF).toByte()
                out[at + 1] = (amp shr 8).toByte()
                at += 2
            }
        }
        return out
    }
}
