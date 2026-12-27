package com.wordwhisper.domain.util

import org.junit.Assert.assertTrue
import org.junit.Test

class LemmatizerTest {

    @Test
    fun `lemmatizes common adverbs and literary forms`() {
        assertTrue(Lemmatizer.candidates("ephemerally").contains("ephemeral"))
        assertTrue(Lemmatizer.candidates("happily").contains("happy"))
        assertTrue(Lemmatizer.candidates("pragmatically").contains("pragmatic"))
        assertTrue(Lemmatizer.candidates("terribly").contains("terrible"))
    }

    @Test
    fun `lemmatizes participles and past tenses`() {
        assertTrue(Lemmatizer.candidates("obfuscating").contains("obfuscate"))
        assertTrue(Lemmatizer.candidates("running").contains("run"))
        assertTrue(Lemmatizer.candidates("dying").contains("die"))
        assertTrue(Lemmatizer.candidates("obfuscated").contains("obfuscate"))
        assertTrue(Lemmatizer.candidates("studied").contains("study"))
        assertTrue(Lemmatizer.candidates("stopped").contains("stop"))
    }

    @Test
    fun `lemmatizes plurals without stripping ss us or is`() {
        assertTrue(Lemmatizer.candidates("berries").contains("berry"))
        assertTrue(Lemmatizer.candidates("boxes").contains("box"))
        assertTrue(Lemmatizer.candidates("obfuscates").contains("obfuscate"))
        assertTrue(Lemmatizer.candidates("words").contains("word"))

        assertTrue(!Lemmatizer.candidates("pass").contains("pas"))
        assertTrue(!Lemmatizer.candidates("ubiquitous").contains("ubiquitou"))
        assertTrue(!Lemmatizer.candidates("this").contains("thi"))
    }

    @Test
    fun `lemmatizes comparatives and superlatives`() {
        assertTrue(Lemmatizer.candidates("brighter").contains("bright"))
        assertTrue(Lemmatizer.candidates("brightest").contains("bright"))
        assertTrue(Lemmatizer.candidates("happier").contains("happy"))
        assertTrue(Lemmatizer.candidates("biggest").contains("big"))
    }
}
