package com.wordwhisper.domain.util

import java.io.InputStream
import java.util.Locale
import kotlin.math.abs

data class FuzzyMatchResult(
    val word: String,
    val confidence: Double,
    val isExact: Boolean,
    val originalInput: String,
    val suggestions: List<String> = emptyList(),
)

/**
 * Offline phonetic + Levenshtein fuzzy matcher backed by a frequency-ordered English wordlist
 * (MIT-licensed hermitdave/FrequencyWords `en_50k.txt` intersected with public-domain `enable1.txt`,
 * plus remaining public-domain `enable1.txt` literary words).
 *
 * Uses Soundex + simplified Metaphone phonetic buckets and a prefix/length fallback bucket
 * so lookups stay well under 10 ms on mobile CPUs without any network calls.
 */
class FuzzyWordMatcher(
    words: Iterable<String>,
    private val singleWordThreshold: Double = DEFAULT_SINGLE_WORD_THRESHOLD,
    private val multiWordThreshold: Double = DEFAULT_MULTI_WORD_THRESHOLD,
    private val maxMultiWordCount: Int = DEFAULT_MAX_MULTI_WORD_COUNT,
) {
    // Word -> frequency rank (0 = most common). Lower rank breaks ties toward everyday/common words.
    private val wordRanks = HashMap<String, Int>()
    private val soundexBuckets = HashMap<String, MutableList<String>>()
    private val phoneticBuckets = HashMap<String, MutableList<String>>()
    private val prefixLengthBuckets = HashMap<String, MutableList<String>>()

    init {
        var rank = 0
        for (raw in words) {
            val w = raw.trim().lowercase(Locale.ROOT)
            if (w.length < 2 || !w.all { it in 'a'..'z' }) continue
            if (wordRanks.putIfAbsent(w, rank) != null) continue
            rank++

            soundexBuckets.getOrPut(soundex(w)) { mutableListOf() }.add(w)
            phoneticBuckets.getOrPut(phoneticKey(w)) { mutableListOf() }.add(w)
            val prefix = w.take(2)
            prefixLengthBuckets.getOrPut("$prefix:${w.length}") { mutableListOf() }.add(w)
        }
    }

    val size: Int get() = wordRanks.size

    fun containsExact(word: String): Boolean =
        wordRanks.containsKey(word.trim().lowercase(Locale.ROOT))

    /**
     * Returns the best dictionary match for [rawInput] above the confidence threshold,
     * or `null` if input is empty, exceeds [maxMultiWordCount], or looks like chatter.
     */
    fun match(rawInput: String): FuzzyMatchResult? {
        val cleaned = rawInput.trim().lowercase(Locale.ROOT)
            .replace(WHITESPACE_REGEX, " ")
        if (cleaned.isEmpty()) return null

        val tokens = cleaned.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.size > maxMultiWordCount) return null

        // 1. Exact single-word check.
        if (tokens.size == 1) {
            val exact = tokens[0]
            if (wordRanks.containsKey(exact)) {
                return FuzzyMatchResult(
                    word = exact,
                    confidence = 1.0,
                    isExact = true,
                    originalInput = rawInput,
                )
            }
        }

        // 2. Collapse internal spaces for fragmented STT outputs (e.g. "rrend vose" -> "rrendvose").
        val collapsed = tokens.joinToString("").filter { it in 'a'..'z' }
        if (collapsed.length < 3) return null

        if (tokens.size > 1 && wordRanks.containsKey(collapsed)) {
            return FuzzyMatchResult(
                word = collapsed,
                confidence = 0.99,
                isExact = false,
                originalInput = rawInput,
            )
        }

        // 3. Score candidates from phonetic + prefix/length buckets.
        val scored = rankCandidates(collapsed)
        val best = scored.firstOrNull() ?: return null

        val isMultiWord = tokens.size > 1
        val minScore = if (isMultiWord) multiWordThreshold else singleWordThreshold
        val minEditSim = when {
            tokens.size >= 3 -> 0.50
            tokens.size == 2 -> 0.50
            else -> 0.52
        }

        val passesQuality = best.score >= minScore &&
            (best.levenshteinSim >= minEditSim || best.phoneticSim >= 0.80)
        if (!passesQuality) {
            return null
        }

        val suggestions = scored
            .drop(1)
            .take(2)
            .map { it.word }

        return FuzzyMatchResult(
            word = best.word,
            confidence = best.score,
            isExact = false,
            originalInput = rawInput,
            suggestions = suggestions,
        )
    }

    /**
     * Returns up to [maxSuggestions] closest dictionary words for "Did you mean?" chips,
     * even when confidence is slightly below the auto-correction threshold.
     */
    fun suggest(rawInput: String, maxSuggestions: Int = 2): List<String> {
        val collapsed = rawInput.trim().lowercase(Locale.ROOT).filter { it in 'a'..'z' }
        if (collapsed.length < 3 || maxSuggestions <= 0) return emptyList()
        return rankCandidates(collapsed)
            .filter { it.word != collapsed && it.levenshteinSim >= 0.45 }
            .take(maxSuggestions)
            .map { it.word }
    }

    private fun rankCandidates(query: String): List<ScoredCandidate> {
        val querySoundex = soundex(query)
        val queryPhonetic = phoneticKey(query)
        val queryClassHead = phoneticCharClass(query[0])
        val maxLenDiff = when {
            query.length <= 4 -> 2
            query.length <= 7 -> 3
            else -> 4
        }

        val candidateSet = HashSet<String>(256)

        // Exact Soundex & simplified Metaphone buckets.
        soundexBuckets[querySoundex]?.let { candidateSet.addAll(it) }
        phoneticBuckets[queryPhonetic]?.let { candidateSet.addAll(it) }

        // Prefix + length neighbor buckets (catches double/garbled leading chars like "quqill" -> "quell").
        val prefix = query.take(2)
        for (len in maxOf(2, query.length - 2)..(query.length + 2)) {
            prefixLengthBuckets["$prefix:$len"]?.let { candidateSet.addAll(it) }
        }

        // Also check alternate leading phonetic prefixes for common STT swaps (g<->c, p<->ph, s<->j, f<->ph, rr->r).
        for (altPrefix in alternatePrefixes(query)) {
            for (len in maxOf(2, query.length - 2)..(query.length + 3)) {
                prefixLengthBuckets["$altPrefix:$len"]?.let { candidateSet.addAll(it) }
            }
        }

        // Also seed candidates with the same phonetic head + 2nd consonant class for tough multi-word
        // approximations (e.g. "rrend vose" -> "rendezvous", where silent 'z' alters the full key).
        if (query.length >= 6) {
            val squeezedPrefix = squeezeDuplicates(query).take(2)
            for (len in maxOf(4, query.length - 2)..(query.length + 3)) {
                prefixLengthBuckets["$squeezedPrefix:$len"]?.let { candidateSet.addAll(it) }
            }
        }

        if (candidateSet.isEmpty()) return emptyList()

        val querySqueezed = squeezeDuplicates(query)
        val totalWords = maxOf(1, wordRanks.size).toDouble()
        val scored = ArrayList<ScoredCandidate>(minOf(candidateSet.size, 128))

        for (candidate in candidateSet) {
            if (abs(candidate.length - query.length) > maxLenDiff) continue

            val maxLen = maxOf(query.length, candidate.length)
            val dist = levenshteinDistance(query, candidate)
            val rawLevSim = 1.0 - (dist.toDouble() / maxLen.toDouble())

            val candSqueezed = squeezeDuplicates(candidate)
            val sqMaxLen = maxOf(querySqueezed.length, candSqueezed.length)
            val sqLevSim = 1.0 - (levenshteinDistance(querySqueezed, candSqueezed).toDouble() / sqMaxLen.toDouble())
            val levSim = maxOf(rawLevSim, sqLevSim)
            if (levSim < 0.42) continue

            val candPhonetic = phoneticKey(candidate)
            val phonMaxLen = maxOf(queryPhonetic.length, candPhonetic.length)
            val phoneticSim = if (phonMaxLen > 0) {
                1.0 - (levenshteinDistance(queryPhonetic, candPhonetic).toDouble() / phonMaxLen.toDouble())
            } else {
                0.0
            }

            val phoneticBonus = when {
                candPhonetic == queryPhonetic -> 0.16
                phoneticSim >= 0.80 -> 0.14
                soundex(candidate) == querySoundex -> 0.08
                phoneticCharClass(candidate[0]) == queryClassHead -> 0.03
                else -> 0.0
            }

            // Small frequency bonus favors base/common dictionary words (e.g. "rendezvous")
            // over obscure inflected Scrabble plurals (e.g. "rendezvouses").
            val rank = wordRanks[candidate] ?: wordRanks.size
            val commonBonus = if (rank < COMMON_RANK_CUTOFF) {
                0.08 * (1.0 - rank.toDouble() / COMMON_RANK_CUTOFF.toDouble())
            } else {
                0.01 * (1.0 - rank.toDouble() / totalWords)
            }

            val totalScore = (levSim * 0.82 + phoneticBonus + commonBonus).coerceAtMost(1.0)
            scored.add(
                ScoredCandidate(
                    word = candidate,
                    score = totalScore,
                    levenshteinSim = levSim,
                    phoneticSim = phoneticSim,
                    rank = rank,
                )
            )
        }

        scored.sortWith(
            compareByDescending<ScoredCandidate> { it.score }
                .thenByDescending { it.levenshteinSim }
                .thenBy { it.rank }
        )
        return scored
    }

    private fun alternatePrefixes(query: String): List<String> {
        if (query.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        when (query[0]) {
            'p' -> {
                out.add("ph")
                out.add("f")
            }
            'f' -> out.add("ph")
            'g' -> {
                out.add("ca")
                out.add("co")
                out.add("ka")
                out.add("qu")
            }
            'c' -> {
                out.add("k")
                out.add("s")
                out.add("ga")
            }
            's' -> {
                out.add("se")
                out.add("ps")
                out.add("ci")
                out.add("cy")
            }
            'j' -> {
                out.add("se")
                out.add("ge")
                out.add("gi")
            }
            'r' -> {
                if (query.startsWith("rr") && query.length >= 3) {
                    out.add("r${query[2]}")
                }
            }
        }
        return out
    }

    private data class ScoredCandidate(
        val word: String,
        val score: Double,
        val levenshteinSim: Double,
        val phoneticSim: Double,
        val rank: Int,
    )

    companion object {
        const val DEFAULT_SINGLE_WORD_THRESHOLD = 0.65
        const val DEFAULT_MULTI_WORD_THRESHOLD = 0.66
        const val DEFAULT_MAX_MULTI_WORD_COUNT = 4
        private const val COMMON_RANK_CUTOFF = 35_000
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun fromStream(stream: InputStream): FuzzyWordMatcher {
            val words = stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
            }
            return FuzzyWordMatcher(words)
        }

        /** Standard 4-character American Soundex code. */
        fun soundex(word: String): String {
            if (word.isEmpty()) return ""
            val lower = word.lowercase(Locale.ROOT)
            val first = lower[0]
            val result = StringBuilder(4).append(first.uppercaseChar())
            var lastCode = soundexDigit(first)

            for (i in 1 until lower.length) {
                if (result.length == 4) break
                val c = lower[i]
                val code = soundexDigit(c)
                if (code != '0' && code != lastCode) {
                    result.append(code)
                }
                if (c != 'h' && c != 'w') {
                    lastCode = code
                }
            }
            while (result.length < 4) result.append('0')
            return result.toString()
        }

        private fun soundexDigit(c: Char): Char = when (c) {
            'b', 'f', 'p', 'v' -> '1'
            'c', 'g', 'j', 'k', 'q', 's', 'x', 'z' -> '2'
            'd', 't' -> '3'
            'l' -> '4'
            'm', 'n' -> '5'
            'r' -> '6'
            else -> '0'
        }

        /**
         * Simplified phonetic key (Metaphone-inspired) tuned for Parakeet/Whisper English
         * consonant confusions (ph/f/p, c/g/k/q, s/z/j/x, d/t, silent leading pairs, double letters).
         */
        fun phoneticKey(word: String): String {
            var s = word.lowercase(Locale.ROOT)
            if (s.isEmpty()) return ""

            // Normalize silent leading digraphs.
            s = when {
                s.startsWith("ps") -> s.substring(1)
                s.startsWith("pn") -> s.substring(1)
                s.startsWith("kn") -> s.substring(1)
                s.startsWith("gn") -> s.substring(1)
                s.startsWith("wr") -> s.substring(1)
                s.startsWith("ph") -> "f" + s.substring(2)
                else -> s
            }

            // Common digraph substitutions.
            s = s.replace("ph", "f")
                .replace("qu", "kw")
                .replace("ck", "k")
                .replace("sh", "s")
                .replace("ch", "s")
                .replace("th", "t")
                .replace("wh", "w")
                .replace("dg", "j")

            val out = StringBuilder(s.length)
            var prev = '\u0000'
            for (i in s.indices) {
                val c = s[i]
                if (i > 0 && c in VOWELS_AND_H) continue
                val mapped = phoneticCharClass(c)
                if (mapped != prev && mapped != '0') {
                    out.append(mapped)
                    prev = mapped
                }
            }
            return out.toString()
        }

        private fun phoneticCharClass(c: Char): Char = when (c) {
            'a', 'e', 'i', 'o', 'u', 'y' -> 'a'
            'p', 'f', 'v', 'b' -> 'f'
            'c', 'g', 'k', 'q' -> 'k'
            's', 'z', 'j', 'x' -> 's'
            'd', 't' -> 't'
            'm', 'n' -> 'n'
            'l' -> 'l'
            'r' -> 'r'
            'w' -> 'w'
            else -> '0'
        }

        private val VOWELS_AND_H = setOf('a', 'e', 'i', 'o', 'u', 'y', 'h')

        private fun squeezeDuplicates(s: String): String {
            if (s.length < 2) return s
            val sb = StringBuilder(s.length)
            var prev = '\u0000'
            for (c in s) {
                if (c != prev) {
                    sb.append(c)
                    prev = c
                }
            }
            return sb.toString()
        }

        /** O(min(m,n)) space iterative Levenshtein distance. */
        fun levenshteinDistance(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length

            val s1 = if (a.length >= b.length) a else b
            val s2 = if (a.length >= b.length) b else a
            var prev = IntArray(s2.length + 1) { it }
            var curr = IntArray(s2.length + 1)

            for (i in 1..s1.length) {
                curr[0] = i
                val c1 = s1[i - 1]
                for (j in 1..s2.length) {
                    val cost = if (c1 == s2[j - 1]) 0 else 1
                    curr[j] = minOf(
                        curr[j - 1] + 1,
                        prev[j] + 1,
                        prev[j - 1] + cost,
                    )
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[s2.length]
        }
    }
}
