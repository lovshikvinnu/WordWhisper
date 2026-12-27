package com.wordwhisper.service.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenWordFilterTest {

    @Test
    fun `strips punctuation trims whitespace and lowercases`() {
        var now = 1_000L
        val filter = SpokenWordFilter(clock = { now })

        assertEquals("ephemeral", filter.filter("  Ephemeral!.,?  "))
    }

    @Test
    fun `ignores empty strings and whisper non-speech artifacts`() {
        val filter = SpokenWordFilter()

        assertNull(filter.filter(""))
        assertNull(filter.filter("   ...  "))
        assertNull(filter.filter("[BLANK_AUDIO]"))
        assertNull(filter.filter("(music playing)"))
        assertNull(filter.filter("<|endoftext|>"))
    }

    @Test
    fun `accepts up to two words and rejects longer chatter`() {
        val filter = SpokenWordFilter(maxWords = 2)

        assertEquals("solitude", filter.filter("Solitude."))
        assertEquals("ad hoc", filter.filter("Ad hoc!"))
        assertNull(filter.filter("this is background chatter"))
        assertNull(filter.filter("one two three"))
    }

    @Test
    fun `preserves internal hyphens and apostrophes while trimming edges`() {
        val filter = SpokenWordFilter()

        assertEquals("well-known", filter.filter("-well-known-"))
        assertEquals("don't", filter.filter("'Don't!'"))
    }

    @Test
    fun `debounces identical repeated words within 5 seconds`() {
        var now = 10_000L
        val filter = SpokenWordFilter(debounceWindowMs = 5_000L, clock = { now })

        assertEquals("lucid", filter.filter("Lucid."))

        now += 4_999L
        assertNull(filter.filter("lucid!"))

        now += 1L
        assertEquals("lucid", filter.filter("LUCID"))
    }

    @Test
    fun `different word bypasses debounce immediately`() {
        var now = 10_000L
        val filter = SpokenWordFilter(debounceWindowMs = 5_000L, clock = { now })

        assertEquals("vivid", filter.filter("vivid"))
        now += 200L
        assertEquals("candid", filter.filter("candid"))
        now += 200L
        assertEquals("vivid", filter.filter("vivid"))
    }
}
