package com.wordwhisper.service.audio

import java.util.Locale

/**
 * Post-processes raw offline STT transcripts for hands-free vocabulary lookup:
 * - ignores bracketed/parenthesized Whisper non-speech artifacts (e.g. "[BLANK_AUDIO]")
 * - strips punctuation and normalizes whitespace
 * - lowercases with [Locale.ROOT]
 * - rejects empty strings and chatter longer than [maxWords]
 * - debounces identical normalized outputs within [debounceWindowMs]
 */
class SpokenWordFilter(
    private val maxWords: Int = DEFAULT_MAX_WORDS,
    private val debounceWindowMs: Long = DEFAULT_DEBOUNCE_WINDOW_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var lastAcceptedWord: String? = null
    private var lastAcceptedAtMs: Long = Long.MIN_VALUE

    fun filter(rawTranscript: String): String? {
        val cleaned = normalize(rawTranscript)
        if (cleaned.isEmpty()) return null

        val wordCount = cleaned.split(' ').count { it.isNotEmpty() }
        if (wordCount == 0 || wordCount > maxWords) return null

        val now = clock()
        if (cleaned == lastAcceptedWord && now - lastAcceptedAtMs < debounceWindowMs) {
            return null
        }

        lastAcceptedWord = cleaned
        lastAcceptedAtMs = now
        return cleaned
    }

    fun reset() {
        lastAcceptedWord = null
        lastAcceptedAtMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_MAX_WORDS = 2
        const val DEFAULT_DEBOUNCE_WINDOW_MS = 5_000L

        private val BRACKET_ARTIFACT_REGEX = Regex("\\[[^\\]]*\\]|\\([^)]*\\)|<[^>]*>")
        private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}\\s'-]")
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun normalize(raw: String): String {
            val withoutArtifacts = raw.replace(BRACKET_ARTIFACT_REGEX, " ")
            val withoutPunctuation = withoutArtifacts.replace(NON_WORD_REGEX, " ")
            val collapsed = withoutPunctuation
                .trim()
                .replace(WHITESPACE_REGEX, " ")
                .lowercase(Locale.ROOT)

            return collapsed
                .split(' ')
                .map { token -> token.trim('\'', '-') }
                .filter { it.isNotEmpty() }
                .joinToString(" ")
        }
    }
}
