package com.wordwhisper.service.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPipelineProcessorTest {

    @Test
    fun `prepends real 320ms pre-roll before startSample and appends 250ms trailing silence`() {
        val fakeVad = FakeVadEngine(
            windowSize = 512,
            emitAfterChunks = 15,
            segmentStartSample = 12 * 512L, // speech began after 12 chunks (6,144 samples)
        )
        val fakeRecognizer = FakeRecognizerEngine(outputs = ArrayDeque(listOf("  Phlegmatic! ")))
        val processor = AudioPipelineProcessor(
            vad = fakeVad,
            recognizer = fakeRecognizer,
            wordFilter = SpokenWordFilter(clock = { 1_000L }),
        )

        // Feed 15 chunks (7,680 samples). Each sample encodes its chunk index + 1 for verification.
        val pcm = ShortArray(15 * 512) { index ->
            val chunkIndex = index / 512
            ((chunkIndex + 1) * 100).toShort()
        }
        val words = processor.processPcm16(pcm)

        assertEquals(listOf("phlegmatic"), words)
        assertEquals(1, fakeRecognizer.decodeCount)

        val received = fakeRecognizer.lastSamples!!
        // Expected layout: 5,120 pre-roll (chunks 2..11) + 512 VAD segment + 4,000 trailing zeros.
        val expectedPreRoll = 5_120
        val expectedSegment = 512
        val expectedTrailing = 4_000
        assertEquals(expectedPreRoll + expectedSegment + expectedTrailing, received.size)

        // First pre-roll sample comes from chunk index 2 (value = 300 / 32768f).
        assertEquals(300f / 32768f, received[0], 0.0001f)
        // Last pre-roll sample comes from chunk index 11 (value = 1200 / 32768f).
        assertEquals(1200f / 32768f, received[expectedPreRoll - 1], 0.0001f)
        // VAD segment sits right after pre-roll (filled with 0.25f by FakeVadEngine).
        assertEquals(0.25f, received[expectedPreRoll], 0.0001f)
        assertEquals(0.25f, received[expectedPreRoll + expectedSegment - 1], 0.0001f)
        // Trailing silence pad is all zeros.
        assertEquals(0f, received[expectedPreRoll + expectedSegment], 0.0f)
        assertEquals(0f, received[received.lastIndex], 0.0f)
    }

    @Test
    fun `clamps pre-roll cleanly when speech starts near stream beginning`() {
        val fakeVad = FakeVadEngine(
            windowSize = 512,
            emitAfterChunks = 2,
            segmentStartSample = 200L, // fewer than 5,120 samples exist before startSample
        )
        val fakeRecognizer = FakeRecognizerEngine(outputs = ArrayDeque(listOf("quell")))
        val processor = AudioPipelineProcessor(
            vad = fakeVad,
            recognizer = fakeRecognizer,
            wordFilter = SpokenWordFilter(clock = { 1_000L }),
            trailingSilenceSamples = 100,
        )

        val words = processor.processPcm16(ShortArray(2 * 512) { 1000 })
        assertEquals(listOf("quell"), words)
        assertEquals(200 + 512 + 100, fakeRecognizer.lastSamples!!.size)
    }

    @Test
    fun `zero pre-roll and zero trailing silence passes segment directly`() {
        val fakeVad = FakeVadEngine(windowSize = 512, emitAfterChunks = 1, segmentStartSample = 0L)
        val fakeRecognizer = FakeRecognizerEngine(outputs = ArrayDeque(listOf("cerebellum")))
        val processor = AudioPipelineProcessor(
            vad = fakeVad,
            recognizer = fakeRecognizer,
            wordFilter = SpokenWordFilter(clock = { 1_000L }),
            preRollSamples = 0,
            trailingSilenceSamples = 0,
        )

        val words = processor.processPcm16(ShortArray(512))
        assertEquals(listOf("cerebellum"), words)
        assertEquals(512, fakeRecognizer.lastSamples!!.size)
    }

    @Test
    fun `buffers partial frames until full window or flush`() {
        val fakeVad = FakeVadEngine(windowSize = 512, emitAfterChunks = 1, segmentStartSample = 0L)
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
        val fakeVad = FakeVadEngine(windowSize = 512, emitAfterChunks = 1, segmentStartSample = 0L)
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
        private val segmentStartSample: Long,
    ) : VadEngine {
        val acceptedChunks = mutableListOf<FloatArray>()
        private val pendingSegments = ArrayDeque<VadSpeechSegment>()

        override fun acceptWaveform(samples: FloatArray) {
            acceptedChunks.add(samples.copyOf())
            if (acceptedChunks.size % emitAfterChunks == 0) {
                pendingSegments.addLast(
                    VadSpeechSegment(
                        startSample = segmentStartSample,
                        samples = FloatArray(windowSize) { 0.25f },
                    )
                )
            }
        }

        override fun hasSpeechSegment(): Boolean = pendingSegments.isNotEmpty()

        override fun popSpeechSegment(): VadSpeechSegment? = pendingSegments.removeFirstOrNull()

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
        var lastSamples: FloatArray? = null

        override fun decode(samples: FloatArray, sampleRate: Int): String {
            decodeCount++
            lastSamples = samples.copyOf()
            return outputs.removeFirstOrNull().orEmpty()
        }

        override fun release() = Unit
    }
}
