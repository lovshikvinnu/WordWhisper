package com.wordwhisper.service.audio

/**
 * In-memory PCM -> Float -> VAD chunking (512 samples) -> STT -> SpokenWordFilter pipeline.
 * Pure Kotlin with zero Android/JNI dependencies for JVM unit testing.
 * Never writes audio to disk.
 */
class AudioPipelineProcessor(
    private val vad: VadEngine,
    private val recognizer: SpeechRecognizerEngine,
    private val wordFilter: SpokenWordFilter,
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
) {
    private val chunkSize: Int = vad.windowSize
    private val chunkBuffer = FloatArray(chunkSize)
    private var bufferedCount: Int = 0

    /**
     * Accepts [length] 16-bit PCM samples from [pcmSamples], feeds exact [chunkSize]-sample
     * float chunks into [vad], decodes any emitted speech segments, and returns accepted words.
     */
    fun processPcm16(pcmSamples: ShortArray, length: Int = pcmSamples.size): List<String> {
        require(length in 0..pcmSamples.size) { "Invalid PCM length: $length" }
        val recognized = mutableListOf<String>()

        var i = 0
        while (i < length) {
            chunkBuffer[bufferedCount++] = pcmSamples[i] / PCM16_SCALE
            i++

            if (bufferedCount == chunkSize) {
                vad.acceptWaveform(chunkBuffer)
                bufferedCount = 0
                drainSpeechSegments(recognized)
            }
        }

        return recognized
    }

    /**
     * Flushes any trailing buffered samples and drains remaining VAD speech segments.
     */
    fun flush(): List<String> {
        val recognized = mutableListOf<String>()
        if (bufferedCount > 0) {
            for (i in bufferedCount until chunkSize) {
                chunkBuffer[i] = 0f
            }
            vad.acceptWaveform(chunkBuffer)
            bufferedCount = 0
        }
        vad.flush()
        drainSpeechSegments(recognized)
        return recognized
    }

    fun reset() {
        bufferedCount = 0
        vad.reset()
        wordFilter.reset()
    }

    private fun drainSpeechSegments(output: MutableList<String>) {
        while (vad.hasSpeechSegment()) {
            val segment = vad.popSpeechSegment() ?: break
            if (segment.isEmpty()) continue
            val rawText = recognizer.decode(segment, sampleRate)
            val filtered = wordFilter.filter(rawText)
            if (filtered != null) {
                output.add(filtered)
            }
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 16_000
        const val DEFAULT_WINDOW_SIZE = 512
        private const val PCM16_SCALE = 32768.0f
    }
}
