package com.wordwhisper.service.audio

/**
 * In-memory PCM -> Float -> VAD chunking (512 samples) -> real pre-roll + trailing silence pad
 * -> STT -> SpokenWordFilter pipeline.
 *
 * Pure Kotlin with zero Android/JNI dependencies for JVM unit testing.
 * Never writes audio to disk.
 */
class AudioPipelineProcessor(
    private val vad: VadEngine,
    private val recognizer: SpeechRecognizerEngine,
    private val wordFilter: SpokenWordFilter,
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val preRollSamples: Int = DEFAULT_PRE_ROLL_SAMPLES,
    private val trailingSilenceSamples: Int = DEFAULT_TRAILING_SILENCE_SAMPLES,
    historyCapacitySamples: Int = DEFAULT_HISTORY_CAPACITY_SAMPLES,
) {
    private val chunkSize: Int = vad.windowSize
    private val chunkBuffer = FloatArray(chunkSize)
    private var bufferedCount: Int = 0

    // Circular in-memory PCM history buffer indexed by absolute stream sample count
    // so we can slice the exact real audio immediately BEFORE VadSpeechSegment.startSample.
    private val historyCapacity = maxOf(historyCapacitySamples, preRollSamples, chunkSize)
    private val historyBuffer = FloatArray(historyCapacity)
    private var totalSamplesFed: Long = 0L

    /**
     * Accepts [length] 16-bit PCM samples from [pcmSamples], feeds exact [chunkSize]-sample
     * float chunks into [vad], decodes any emitted speech segments (with real pre-roll audio
     * prepended and trailing silence appended), and returns accepted words.
     */
    fun processPcm16(pcmSamples: ShortArray, length: Int = pcmSamples.size): List<String> {
        require(length in 0..pcmSamples.size) { "Invalid PCM length: $length" }
        val recognized = mutableListOf<String>()

        var i = 0
        while (i < length) {
            val sample = pcmSamples[i] / PCM16_SCALE
            chunkBuffer[bufferedCount++] = sample
            i++

            if (bufferedCount == chunkSize) {
                recordHistory(chunkBuffer)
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
            recordHistory(chunkBuffer)
            vad.acceptWaveform(chunkBuffer)
            bufferedCount = 0
        }
        vad.flush()
        drainSpeechSegments(recognized)
        return recognized
    }

    fun reset() {
        bufferedCount = 0
        totalSamplesFed = 0L
        historyBuffer.fill(0f)
        vad.reset()
        wordFilter.reset()
    }

    private fun recordHistory(chunk: FloatArray) {
        var idx = (totalSamplesFed % historyCapacity).toInt()
        for (s in chunk) {
            historyBuffer[idx] = s
            idx++
            if (idx == historyCapacity) idx = 0
        }
        totalSamplesFed += chunk.size
    }

    private fun extractPreRoll(startSample: Long): FloatArray {
        if (preRollSamples <= 0 || totalSamplesFed == 0L) return EMPTY_FLOAT_ARRAY

        val oldestRetained = maxOf(0L, totalSamplesFed - historyCapacity)
        val endExclusive = if (startSample >= 0L) {
            startSample.coerceIn(oldestRetained, totalSamplesFed)
        } else {
            // Fallback when a synthetic/legacy VAD implementation does not report startSample.
            totalSamplesFed
        }

        val beginInclusive = maxOf(oldestRetained, endExclusive - preRollSamples)
        val count = (endExclusive - beginInclusive).toInt()
        if (count <= 0) return EMPTY_FLOAT_ARRAY

        val out = FloatArray(count)
        var readIdx = (beginInclusive % historyCapacity).toInt()
        for (j in 0 until count) {
            out[j] = historyBuffer[readIdx]
            readIdx++
            if (readIdx == historyCapacity) readIdx = 0
        }
        return out
    }

    private fun drainSpeechSegments(output: MutableList<String>) {
        while (vad.hasSpeechSegment()) {
            val speechSegment = vad.popSpeechSegment() ?: break
            val samples = speechSegment.samples
            if (samples.isEmpty()) continue

            val preRoll = extractPreRoll(speechSegment.startSample)
            val padded = assembleSegment(
                preRoll = preRoll,
                segment = samples,
                trailingSilenceSamples = trailingSilenceSamples,
            )

            val rawText = recognizer.decode(padded, sampleRate)
            val filtered = wordFilter.filter(rawText)
            if (filtered != null) {
                output.add(filtered)
            }
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 16_000
        const val DEFAULT_WINDOW_SIZE = 512
        /** 10 chunks * 512 samples = 5,120 samples = 320 ms real pre-roll at 16 kHz. */
        const val DEFAULT_PRE_ROLL_CHUNKS = 10
        const val DEFAULT_PRE_ROLL_SAMPLES = DEFAULT_PRE_ROLL_CHUNKS * DEFAULT_WINDOW_SIZE
        /** 250 ms trailing silence pad at 16 kHz. */
        const val DEFAULT_TRAILING_SILENCE_SAMPLES = 4_000
        /** 8 seconds of in-memory rolling PCM history (~512 KB) for exact startSample lookup. */
        const val DEFAULT_HISTORY_CAPACITY_SAMPLES = DEFAULT_SAMPLE_RATE * 8

        private const val PCM16_SCALE = 32768.0f
        private val EMPTY_FLOAT_ARRAY = FloatArray(0)

        fun assembleSegment(
            preRoll: FloatArray,
            segment: FloatArray,
            trailingSilenceSamples: Int,
        ): FloatArray {
            val trailing = maxOf(0, trailingSilenceSamples)
            if (preRoll.isEmpty() && trailing == 0) return segment
            val result = FloatArray(preRoll.size + segment.size + trailing)
            if (preRoll.isNotEmpty()) {
                preRoll.copyInto(destination = result, destinationOffset = 0)
            }
            segment.copyInto(destination = result, destinationOffset = preRoll.size)
            return result
        }
    }
}
