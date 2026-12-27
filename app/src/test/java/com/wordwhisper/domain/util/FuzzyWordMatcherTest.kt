package com.wordwhisper.domain.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class FuzzyWordMatcherTest {

    @Test
    fun `matches exact real-world logcat phonetic cases`() {
        val exactCases = listOf(
            "plegmatic" to "phlegmatic",
            "phigmatic" to "phlegmatic",
            "surrendivity" to "serendipity",
            "gagophony" to "cacophony",
            "ubiquiters" to "ubiquitous",
            "rrend vose" to "rendezvous",
        )

        val failures = mutableListOf<String>()
        for ((heard, expected) in exactCases) {
            val startNs = System.nanoTime()
            val result = matcher.match(heard)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            println("FuzzyMatch '$heard' -> '${result?.word}' (conf=${"%.3f".format(result?.confidence ?: 0.0)}, ${"%.2f".format(elapsedMs)} ms, suggestions=${result?.suggestions})")
            if (result?.word != expected) {
                failures.add("'$heard': expected '$expected' got '${result?.word}' (suggestions=${result?.suggestions})")
            }
        }

        // "quqill" is edit-distance 1 from "quill" and edit-distance 2 from "quell" (both valid English words).
        val quqillResult = matcher.match("quqill")
        println("FuzzyMatch 'quqill' -> '${quqillResult?.word}' (conf=${"%.3f".format(quqillResult?.confidence ?: 0.0)}, suggestions=${quqillResult?.suggestions})")
        assertNotNull("Expected a close match for 'quqill'", quqillResult)
        assertTrue(
            "Expected 'quill' or 'quell' for 'quqill', got '${quqillResult!!.word}'",
            quqillResult.word == "quill" || quqillResult.word == "quell",
        )

        // Diagnostic print for 4-word split fragment "j squp it alien" -> "sesquipedalian".
        val sesqui = matcher.match("j squp it alien")
        println("FuzzyMatch 'j squp it alien' -> '${sesqui?.word}' (conf=${"%.3f".format(sesqui?.confidence ?: 0.0)}, suggestions=${sesqui?.suggestions})")

        assertTrue("Mismatches:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    fun `rejects multi-word conversational chatter`() {
        val chatter = listOf(
            "pass me the water",
            "turn the page now",
            "someone talking in the background right now",
        )
        for (phrase in chatter) {
            val res = matcher.match(phrase)
            println("Chatter '$phrase' -> '${res?.word}' (conf=${"%.3f".format(res?.confidence ?: 0.0)})")
            assertNull("Expected chatter '$phrase' to be rejected, got '${res?.word}'", res)
        }
    }

    @Test
    fun `exact dictionary words return exact match`() {
        val exact = matcher.match("ubiquitous")
        assertNotNull(exact)
        assertEquals("ubiquitous", exact!!.word)
        assertTrue(exact.isExact)
        assertEquals(1.0, exact.confidence, 0.0001)
    }

    companion object {
        private lateinit var matcher: FuzzyWordMatcher

        @BeforeClass
        @JvmStatic
        fun loadWordlist() {
            val candidates = listOf(
                File("src/main/assets/wordlist_en.txt"),
                File("app/src/main/assets/wordlist_en.txt"),
            )
            val file = candidates.firstOrNull { it.exists() }
                ?: error("wordlist_en.txt not found from cwd=${File(".").absolutePath}")
            file.inputStream().use { stream ->
                matcher = FuzzyWordMatcher.fromStream(stream)
            }
            assertTrue("Expected large English wordlist, got ${matcher.size}", matcher.size > 100_000)
        }
    }
}
