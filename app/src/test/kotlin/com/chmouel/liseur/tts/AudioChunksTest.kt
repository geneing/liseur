package com.chmouel.liseur.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioChunksTest {
    @Test
    fun `chunks join in the order they were added`() {
        val chunks = AudioChunks()
        assertTrue(chunks.add(byteArrayOf(1, 2)))
        assertTrue(chunks.add(byteArrayOf(3)))
        assertTrue(chunks.add(byteArrayOf(4, 5, 6)))

        assertEquals(6, chunks.byteCount)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), chunks.toByteArray())
    }

    @Test
    fun `no chunks join to nothing`() {
        val chunks = AudioChunks()

        assertEquals(0, chunks.byteCount)
        assertArrayEquals(ByteArray(0), chunks.toByteArray())
    }

    @Test
    fun `a chunk past the limit is refused and not kept`() {
        val chunks = AudioChunks(maxBytes = 4)
        assertTrue(chunks.add(byteArrayOf(1, 2, 3)))
        assertFalse(chunks.add(byteArrayOf(4, 5)))

        assertEquals(3, chunks.byteCount)
        assertArrayEquals(byteArrayOf(1, 2, 3), chunks.toByteArray())
    }
}
