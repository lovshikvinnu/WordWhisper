package com.wordwhisper.domain.util

import com.wordwhisper.domain.model.SavedWord
import org.junit.Assert.assertEquals
import org.junit.Test

class VocabExporterTest {

    @Test
    fun `empty list produces clean csv and markdown`() {
        assertEquals("word,definition\n", VocabExporter.toCsv(emptyList(), includeHeader = true))
        assertEquals("", VocabExporter.toCsv(emptyList(), includeHeader = false))
        assertEquals(
            "# WordWhisper Saved Vocabulary\n\n_No saved words yet._\n",
            VocabExporter.toMarkdown(emptyList()),
        )
    }

    @Test
    fun `csv escapes commas quotes and newlines per RFC 4180`() {
        val words = listOf(
            SavedWord("ephemeral", "Lasting for a very short time.", 1_000L),
            SavedWord("quell", "Put an end to, typically by \"force\".", 2_000L),
            SavedWord("sonder", "Line one\nLine two\r\nLine three", 3_000L),
        )

        val expected = buildString {
            append("word,definition\n")
            append("ephemeral,Lasting for a very short time.\n")
            append("quell,\"Put an end to, typically by \"\"force\"\".\"\n")
            append("sonder,\"Line one\nLine two\r\nLine three\"\n")
        }

        assertEquals(expected, VocabExporter.toCsv(words, includeHeader = true))
    }

    @Test
    fun `markdown formats heading and collapses embedded newlines`() {
        val words = listOf(
            SavedWord("ephemeral", "Lasting for a very short time.", 1_000L),
            SavedWord("phlegmatic", "Unemotional;\r\nstolidly calm.", 2_000L),
        )

        val expected = """
            # WordWhisper Saved Vocabulary

            - **ephemeral** — Lasting for a very short time.
            - **phlegmatic** — Unemotional; stolidly calm.
            
        """.trimIndent()

        assertEquals(expected, VocabExporter.toMarkdown(words))
    }
}
