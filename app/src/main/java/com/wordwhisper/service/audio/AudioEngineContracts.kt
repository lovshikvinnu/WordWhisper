package com.wordwhisper.service.audio

/**
 * Abstraction over voice activity detection (Silero VAD) so the audio pipeline
 * can be unit-tested on JVM without native .so libraries.
 */
interface VadEngine {
    val windowSize: Int
    fun acceptWaveform(samples: FloatArray)
    fun hasSpeechSegment(): Boolean
    fun popSpeechSegment(): FloatArray?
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
