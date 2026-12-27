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

    @Test
    fun `ignores stop words and common whisper hallucinations`() {
        val filter = SpokenWordFilter()
        val ignored = listOf(
            "a", "An.", "THE", "That!", "this", "it", "is",
            "and", "or", "you", "Thank you.", "thanks", "Bye!", "okay", "OK",
        )
        ignored.forEach { sample ->
            assertNull("Expected '$sample' to be filtered out", filter.filter(sample))
        }
    }

    @Test
    fun `rejected stop words do not reset debounce for previous word`() {
        var now = 1_000L
        val filter = SpokenWordFilter(debounceWindowMs = 5_000L, clock = { now })

        assertEquals("cerebellum", filter.filter("Cerebellum."))
        now += 1_000L
        assertNull(filter.filter("Thank you!"))
        now += 1_000L
        assertNull(filter.filter("cerebellum"))
        now += 3_000L
        assertEquals("cerebellum", filter.filter("cerebellum"))
    }

    @Test
    fun `reports rejection reasons via callback`() {
        var now = 1_000L
        val reasons = mutableListOf<String>()
        val filter = SpokenWordFilter(
            maxWords = 2,
            debounceWindowMs = 5_000L,
            clock = { now },
            onRejected = { _, normalized, reason -> reasons.add("$normalized:$reason") },
        )

        assertNull(filter.filter("   "))
        assertNull(filter.filter("Thank you!"))
        assertNull(filter.filter("one two three"))
        assertEquals("rendezvous", filter.filter("Rendezvous"))
        now += 500L
        assertNull(filter.filter("rendezvous"))

        assertEquals(
            listOf(
                ":empty",
                "thank you:stopWord",
                "one two three:wordCount=3>2",
                "rendezvous:debounced",
            ),
            reasons,
        )
    }

    @Test
    fun `rejects collapsed two-word possessive fragments`() {
        val reasons = mutableListOf<String>()
        val filter = SpokenWordFilter(
            maxWords = 4,
            onRejected = { _, normalized, reason -> reasons.add("$normalized:$reason") },
        )

        assertNull(filter.filter("Rinda's V"))
        assertNull(filter.filter("John's book"))
        assertEquals("don't", filter.filter("Don't"))

        assertEquals(
            listOf(
                "rinda's v:possessiveFragment",
                "john's book:possessiveFragment",
            ),
            reasons,
        )
    }

    @Test
    fun `enforces noisy-room meaning trigger prefix dynamically`() {
        var prefixEnabled = true
        val reasons = mutableListOf<String>()
        val filter = SpokenWordFilter(
            maxWords = 4,
            triggerPrefixProvider = {
                if (prefixEnabled) SpokenWordFilter.DEFAULT_TRIGGER_PREFIX else null
            },
            onRejected = { _, normalized, reason -> reasons.add("$normalized:$reason") },
        )

        assertNull(filter.filter("ephemeral"))
        assertNull(filter.filter("meaning"))
        assertEquals("ephemeral", filter.filter("Meaning ephemeral."))

        // Turning off trigger prefix takes effect immediately on the next utterance.
        prefixEnabled = false
        assertEquals("ubiquitous", filter.filter("ubiquitous"))

        assertEquals(
            listOf(
                "ephemeral:missingTriggerPrefix",
                "meaning:missingTriggerPrefix",
            ),
            reasons,
        )
    }
}
