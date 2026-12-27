package com.wordwhisper.service.audio

import com.wordwhisper.domain.util.FuzzyWordMatcher
import java.util.Locale

/**
 * Post-processes raw offline STT transcripts for hands-free vocabulary lookup:
 * - ignores bracketed/parenthesized Whisper non-speech artifacts (e.g. "[BLANK_AUDIO]")
 * - strips punctuation and normalizes whitespace
 * - lowercases with [Locale.ROOT]
 * - optionally enforces a dynamic noisy-room trigger prefix (e.g. "meaning <word>")
 * - ignores stop words / common hallucination fallbacks
 * - rejects collapsed 2-word fragments containing possessive "'s" (e.g. "Rinda's V")
 * - allows 2..[maxWords] words ONLY when [wordMatcher] collapses them to a high-confidence
 *   single dictionary word (e.g. "rrend vose" -> "rendezvous")
 * - debounces identical normalized outputs within [debounceWindowMs]
 *
 * Pure Kotlin (no Android Log import) so JVM unit tests stay fast; pass [onRejected]
 * to log filter rejections in debug builds.
 */
class SpokenWordFilter(
    private val maxWords: Int = DEFAULT_MAX_WORDS,
    private val debounceWindowMs: Long = DEFAULT_DEBOUNCE_WINDOW_MS,
    private val stopWords: Set<String> = DEFAULT_STOP_WORDS,
    private val wordMatcher: FuzzyWordMatcher? = null,
    private val triggerPrefixProvider: (() -> String?)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onRejected: ((raw: String, normalized: String, reason: String) -> Unit)? = null,
) {
    private var lastAcceptedWord: String? = null
    private var lastAcceptedAtMs: Long = Long.MIN_VALUE

    fun filter(rawTranscript: String): String? {
        var cleaned = normalize(rawTranscript)
        if (cleaned.isEmpty()) {
            onRejected?.invoke(rawTranscript, cleaned, "empty")
            return null
        }

        // Optional noisy-room trigger prefix (e.g. "meaning ephemeral" -> "ephemeral").
        val requiredPrefix = triggerPrefixProvider?.invoke()?.trim()?.lowercase(Locale.ROOT)
        if (!requiredPrefix.isNullOrEmpty()) {
            val prefixToken = "$requiredPrefix "
            if (!cleaned.startsWith(prefixToken)) {
                onRejected?.invoke(rawTranscript, cleaned, "missingTriggerPrefix")
                return null
            }
            cleaned = cleaned.removePrefix(prefixToken).trim()
            if (cleaned.isEmpty()) {
                onRejected?.invoke(rawTranscript, cleaned, "emptyAfterPrefix")
                return null
            }
        }

        if (cleaned in stopWords) {
            onRejected?.invoke(rawTranscript, cleaned, "stopWord")
            return null
        }

        val tokens = cleaned.split(' ').filter { it.isNotEmpty() }
        val wordCount = tokens.size
        if (wordCount == 0 || wordCount > maxWords) {
            onRejected?.invoke(rawTranscript, cleaned, "wordCount=$wordCount>$maxWords")
            return null
        }

        // Reject collapsed 2-word fragments containing possessive "'s" (e.g. "Rinda's V" -> "rinds").
        if (wordCount == 2 && tokens.any { it.endsWith("'s") || it.endsWith("’s") }) {
            onRejected?.invoke(rawTranscript, cleaned, "possessiveFragment")
            return null
        }

        val candidateWord = if (wordCount > 1 && wordMatcher != null) {
            val match = wordMatcher.match(cleaned)
            if (match == null) {
                onRejected?.invoke(rawTranscript, cleaned, "wordCount=$wordCount:noFuzzyMatch")
                return null
            }
            match.word
        } else {
            cleaned
        }

        if (candidateWord in stopWords) {
            onRejected?.invoke(rawTranscript, candidateWord, "stopWord")
            return null
        }

        val now = clock()
        if (candidateWord == lastAcceptedWord && now - lastAcceptedAtMs < debounceWindowMs) {
            onRejected?.invoke(rawTranscript, candidateWord, "debounced")
            return null
        }

        lastAcceptedWord = candidateWord
        lastAcceptedAtMs = now
        return candidateWord
    }

    fun reset() {
        lastAcceptedWord = null
        lastAcceptedAtMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_MAX_WORDS = 2
        const val DEFAULT_MAX_WORDS_WITH_MATCHER = 4
        const val DEFAULT_DEBOUNCE_WINDOW_MS = 5_000L
        const val DEFAULT_TRIGGER_PREFIX = "meaning"

        /**
         * Common Whisper fallback/hallucination words and articles that a reader
         * would not want auto-looked-up during a reading session.
         */
        val DEFAULT_STOP_WORDS: Set<String> = setOf(
            "a",
            "an",
            "the",
            "that",
            "this",
            "it",
            "is",
            "and",
            "or",
            "you",
            "thank you",
            "thanks",
            "bye",
            "okay",
            "ok",
        )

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
