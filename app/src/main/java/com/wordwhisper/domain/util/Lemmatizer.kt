package com.wordwhisper.domain.util

import java.util.Locale

/**
 * Lightweight, pure-Kotlin English lemmatization / inflection fallback.
 * Generates ordered candidate base forms for plurals, verb tenses, adverbs,
 * and basic comparatives/superlatives so literary inflections (e.g. "ephemerally",
 * "obfuscating", "running") resolve cleanly against the offline dictionary.
 */
object Lemmatizer {

    private val VOWELS = setOf('a', 'e', 'i', 'o', 'u')

    fun candidates(rawWord: String): List<String> {
        val word = rawWord.trim().lowercase(Locale.ROOT)
        if (word.length < 3 || !word.all { it in 'a'..'z' }) return emptyList()

        val result = LinkedHashSet<String>()

        fun addIfValid(candidate: String) {
            if (candidate.length >= 2 && candidate != word) {
                result.add(candidate)
            }
        }

        // Adverbs (-ically, -ily, -bly, -ly)
        if (word.endsWith("ically") && word.length > 7) {
            addIfValid(word.removeSuffix("ally")) // pragmatically -> pragmatic
        }
        if (word.endsWith("ily") && word.length > 4) {
            addIfValid(word.removeSuffix("ily") + "y") // happily -> happy
        }
        if (word.endsWith("bly") && word.length > 4) {
            addIfValid(word.removeSuffix("y") + "e") // terribly -> terrible
        }
        if (word.endsWith("ly") && word.length > 4) {
            addIfValid(word.removeSuffix("ly")) // ephemerally -> ephemeral
        }

        // Present participle / gerund (-ying -> -ie, -ing, +e, double consonant)
        if (word.endsWith("ying") && word.length > 4) {
            addIfValid(word.removeSuffix("ying") + "ie") // dying -> die
        }
        if (word.endsWith("ing") && word.length > 4) {
            val stem = word.removeSuffix("ing")
            addIfValid(stem) // reading -> read
            addIfValid(stem + "e") // obfuscating -> obfuscate, making -> make
            stripDoubleConsonant(stem)?.let(::addIfValid) // running -> run
        }

        // Past tense / participle (-ied -> -y, -ed, -d, double consonant)
        if (word.endsWith("ied") && word.length > 4) {
            addIfValid(word.removeSuffix("ied") + "y") // studied -> study
        }
        if (word.endsWith("ed") && word.length > 3) {
            val stem = word.removeSuffix("ed")
            addIfValid(stem) // walked -> walk
            addIfValid(word.removeSuffix("d")) // obfuscated -> obfuscate
            stripDoubleConsonant(stem)?.let(::addIfValid) // stopped -> stop
        }

        // Plurals & 3rd-person singular (-ies -> -y, -es, -s)
        if (word.endsWith("ies") && word.length > 4) {
            addIfValid(word.removeSuffix("ies") + "y") // berries -> berry
        }
        if (word.endsWith("es") && word.length > 3) {
            addIfValid(word.removeSuffix("es")) // boxes -> box, watches -> watch
            addIfValid(word.removeSuffix("s")) // obfuscates -> obfuscate
        }
        if (word.endsWith("s") &&
            !word.endsWith("ss") &&
            !word.endsWith("us") &&
            !word.endsWith("is") &&
            word.length > 3
        ) {
            addIfValid(word.removeSuffix("s")) // words -> word
        }

        // Basic comparatives & superlatives (-ier/-iest, -er/-est)
        if (word.endsWith("iest") && word.length > 5) {
            addIfValid(word.removeSuffix("iest") + "y") // happiest -> happy
        }
        if (word.endsWith("est") && word.length > 4) {
            val stem = word.removeSuffix("est")
            addIfValid(stem) // brightest -> bright
            addIfValid(stem + "e") // largest -> large
            stripDoubleConsonant(stem)?.let(::addIfValid) // biggest -> big
        }
        if (word.endsWith("ier") && word.length > 4) {
            addIfValid(word.removeSuffix("ier") + "y") // happier -> happy
        }
        if (word.endsWith("er") && word.length > 3) {
            val stem = word.removeSuffix("er")
            addIfValid(stem) // brighter -> bright
            addIfValid(stem + "e") // larger -> large
            stripDoubleConsonant(stem)?.let(::addIfValid) // bigger -> big
        }

        return result.toList()
    }

    private fun stripDoubleConsonant(stem: String): String? {
        if (stem.length < 3) return null
        val last = stem.last()
        val prev = stem[stem.length - 2]
        return if (last == prev && last !in VOWELS) {
            stem.dropLast(1)
        } else {
            null
        }
    }
}
