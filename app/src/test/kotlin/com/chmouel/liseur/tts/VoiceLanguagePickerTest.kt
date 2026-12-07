package com.chmouel.liseur.tts

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceLanguagePickerTest {
    private fun row(id: String) = VoiceRowData(id = id, label = id)

    private val groups = listOf(
        "en-GB" to listOf(row("en-gb-x-star02-local")),
        "en-US" to listOf(row("en-us-x-star04-local")),
        "fr-FR" to listOf(row("fr-fr-x-star12-local")),
    )

    @Test
    fun theListOpensOnTheSelectedVoicesLocaleBeforeTheReaders() {
        assertEquals("en-US", openingTag(groups, "en-us-x-star04-local", null, Locale.UK))
        assertEquals("en-GB", openingTag(groups, null, null, Locale.UK))
        assertEquals("fr-FR", openingTag(groups, null, null, Locale.FRANCE))
        // The language the book asked for opens before the reader's own.
        assertEquals("fr-FR", openingTag(groups, null, "fr", Locale.UK))
        // A locale the voices no longer offer, and the reader's without a voice, fall back to the first.
        assertEquals("en-GB", openingTag(groups, "gone", "de", Locale.JAPAN))
        assertNull(openingTag(emptyList(), "en-us-x-star04-local", null, Locale.US))
    }

    @Test
    fun aLocaleNameKeepsItsRegionAndASenselessTagIsShownAsWritten() {
        assertEquals("English (United Kingdom)", localeLabel("en-gb", Locale.ENGLISH))
        assertEquals("Spanish (United States)", localeLabel("es-US", Locale.ENGLISH))
        assertEquals("Anglais (États-Unis)", localeLabel("en-US", Locale.FRENCH))
        assertEquals("English", localeLabel("en", Locale.ENGLISH))
        assertEquals("Qq", localeLabel("qq", Locale.ENGLISH))
    }
}
