package com.wordwhisper.service.audio

/**
 * A speech segment emitted by [VadEngine].
 * [startSample] is the 0-based stream sample index where speech began (or `-1L` if unavailable).
 */
class VadSpeechSegment(
    val startSample: Long,
    val samples: FloatArray,
)

/**
 * Abstraction over voice activity detection (Silero VAD) so the audio pipeline
 * can be unit-tested on JVM without native .so libraries.
 */
interface VadEngine {
    val windowSize: Int
    fun acceptWaveform(samples: FloatArray)
    fun hasSpeechSegment(): Boolean
    fun popSpeechSegment(): VadSpeechSegment?
    fun flush()
    fun reset()
    fun release()
}

/**
 * Abstraction over offline speech-to-text (sherpa-onnx OfflineRecognizer) so the
 * audio pipeline can be unit-tested on JVM without native .so libraries.
 */
interface SpeechRecognizerEngine {
    fun decode(samples: FloatArray, sampleRate: Int): String
    fun release()
}

data class AudioEngines(
    val vad: VadEngine,
    val recognizer: SpeechRecognizerEngine,
) {
    fun release() {
        runCatching { vad.release() }
        runCatching { recognizer.release() }
    }
}

class MissingModelsException(
    val missingPaths: List<String>,
) : IllegalStateException(
    "Offline speech models are missing from assets (${missingPaths.joinToString()}). " +
        "Run scripts/download_models.ps1 and rebuild the app."
)

interface AudioPipelineFactory {
    fun create(): Result<AudioEngines>
}
