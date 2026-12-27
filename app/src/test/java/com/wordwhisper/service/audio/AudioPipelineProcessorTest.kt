package com.wordwhisper.service.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPipelineProcessorTest {

    @Test
    fun `chunks PCM16 into exact 512-sample float frames and decodes emitted segment`() {
        val fakeVad = FakeVadEngine(windowSize = 512, emitAfterChunks = 2)
        val fakeRecognizer = FakeRecognizerEngine(outputs = ArrayDeque(listOf("  Ephemeral! ")))
        val processor = AudioPipelineProcessor(
            vad = fakeVad,
            recognizer = fakeRecognizer,
            wordFilter = SpokenWordFilter(clock = { 1_000L }),
        )

        val pcm = ShortArray(1024) { index ->
            if (index == 0) 16_384 else (-16_384).toShort()
        }
        val words = processor.processPcm16(pcm)

        assertEquals(2, fakeVad.acceptedChunks.size)
        assertEquals(512, fakeVad.acceptedChunks[0].size)
        assertEquals(0.5f, fakeVad.acceptedChunks[0][0], 0.0001f)
        assertEquals(-0.5f, fakeVad.acceptedChunks[0][1], 0.0001f)
        assertEquals(listOf("ephemeral"), words)
        assertEquals(1, fakeRecognizer.decodeCount)
    }

    @Test
    fun `buffers partial frames until full window or flush`() {
        val fakeVad = FakeVadEngine(windowSize = 512, emitAfterChunks = 1)
        val fakeRecognizer = FakeRecognizerEngine(outputs = ArrayDeque(listOf("serendipity")))
        val processor = AudioPipelineProcessor(
            vad = fakeVad,
            recognizer = fakeRecognizer,
            wordFilter = SpokenWordFilter(clock = { 2_000L }),
        )

        val firstHalf = ShortArray(300) { 1000 }
        assertTrue(processor.processPcm16(firstHalf).isEmpty())
        assertEquals(0, fakeVad.acceptedChunks.size)

        val flushed = processor.flush()
        assertEquals(1, fakeVad.acceptedChunks.size)
        assertEquals(512, fakeVad.acceptedChunks[0].size)
        assertEquals(listOf("serendipity"), flushed)
    }

    @Test
    fun `filters out multi-word chatter returned by recognizer`() {
        val fakeVad = FakeVadEngine(windowSize = 512, emitAfterChunks = 1)
        val fakeRecognizer = FakeRecognizerEngine(
            outputs = ArrayDeque(listOf("someone talking in the background right now"))
        )
        val processor = AudioPipelineProcessor(
            vad = fakeVad,
            recognizer = fakeRecognizer,
            wordFilter = SpokenWordFilter(maxWords = 2),
        )

        val words = processor.processPcm16(ShortArray(512))
        assertTrue(words.isEmpty())
        assertEquals(1, fakeRecognizer.decodeCount)
    }

    private class FakeVadEngine(
        override val windowSize: Int,
        private val emitAfterChunks: Int,
    ) : VadEngine {
        val acceptedChunks = mutableListOf<FloatArray>()
        private val pendingSegments = ArrayDeque<FloatArray>()

        override fun acceptWaveform(samples: FloatArray) {
            acceptedChunks.add(samples.copyOf())
            if (acceptedChunks.size % emitAfterChunks == 0) {
                pendingSegments.addLast(FloatArray(windowSize) { 0.1f })
            }
        }

        override fun hasSpeechSegment(): Boolean = pendingSegments.isNotEmpty()

        override fun popSpeechSegment(): FloatArray? = pendingSegments.removeFirstOrNull()

        override fun flush() = Unit

        override fun reset() {
            pendingSegments.clear()
        }

        override fun release() = Unit
    }

    private class FakeRecognizerEngine(
        private val outputs: ArrayDeque<String>,
    ) : SpeechRecognizerEngine {
        var decodeCount = 0

        override fun decode(samples: FloatArray, sampleRate: Int): String {
            decodeCount++
            return outputs.removeFirstOrNull().orEmpty()
        }

        override fun release() = Unit
    }
}
