package com.wordwhisper.service.audio

import android.content.res.AssetManager
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.wordwhisper.BuildConfig
import java.io.IOException

object SherpaModelAssets {
    const val SILERO_VAD_MODEL = "models/silero_vad.onnx"
    const val WHISPER_ENCODER = "models/whisper-tiny.en/tiny.en-encoder.int8.onnx"
    const val WHISPER_DECODER = "models/whisper-tiny.en/tiny.en-decoder.int8.onnx"
    const val WHISPER_TOKENS = "models/whisper-tiny.en/tiny.en-tokens.txt"

    val requiredFiles: List<String> = listOf(
        SILERO_VAD_MODEL,
        WHISPER_ENCODER,
        WHISPER_DECODER,
        WHISPER_TOKENS,
    )

    fun findMissing(assetManager: AssetManager): List<String> =
        requiredFiles.filter { assetPath -> !assetExists(assetManager, assetPath) }

    private fun assetExists(assetManager: AssetManager, path: String): Boolean =
        try {
            assetManager.open(path).use { true }
        } catch (_: IOException) {
            false
        }
}

class SherpaVadEngine(
    private val vad: Vad,
    override val windowSize: Int,
) : VadEngine {

    override fun acceptWaveform(samples: FloatArray) {
        vad.acceptWaveform(samples)
    }

    override fun hasSpeechSegment(): Boolean = !vad.empty()

    override fun popSpeechSegment(): FloatArray? {
        if (vad.empty()) return null
        val samples = vad.front().samples
        vad.pop()
        return samples
    }

    override fun flush() {
        vad.flush()
    }

    override fun reset() {
        vad.reset()
    }

    override fun release() {
        vad.release()
    }
}

class SherpaSpeechRecognizerEngine(
    private val recognizer: OfflineRecognizer,
) : SpeechRecognizerEngine {

    override fun decode(samples: FloatArray, sampleRate: Int): String {
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate)
            recognizer.decode(stream)
            val text = recognizer.getResult(stream).text
            if (BuildConfig.DEBUG) {
                val durationMs = (samples.size * 1000L) / sampleRate
                Log.d(TAG, "raw=\"$text\" durationMs=$durationMs")
            }
            text
        } finally {
            stream.release()
        }
    }

    override fun release() {
        recognizer.release()
    }

    companion object {
        private const val TAG = "SherpaAudioEngines"
    }
}

class SherpaAudioPipelineFactory(
    private val assetManager: AssetManager,
) : AudioPipelineFactory {

    override fun create(): Result<AudioEngines> {
        val missing = SherpaModelAssets.findMissing(assetManager)
        if (missing.isNotEmpty()) {
            Log.w(TAG, "Missing offline models: ${missing.joinToString()}")
            return Result.failure(MissingModelsException(missing))
        }

        var createdVad: Vad? = null
        var createdRecognizer: OfflineRecognizer? = null

        return try {
            Log.d(TAG, "Initializing Silero VAD and Whisper tiny.en (int8)...")
            // Tuned for isolated single words / short vocabulary lookups.
            val vadConfig = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = SherpaModelAssets.SILERO_VAD_MODEL,
                    threshold = 0.5f,
                    minSilenceDuration = 0.5f,
                    minSpeechDuration = 0.2f,
                    windowSize = AudioPipelineProcessor.DEFAULT_WINDOW_SIZE,
                    maxSpeechDuration = 5.0f,
                ),
                sampleRate = AudioPipelineProcessor.DEFAULT_SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
                debug = false,
            )

            createdVad = Vad(assetManager = assetManager, config = vadConfig)

            val recognizerConfig = OfflineRecognizerConfig(
                featConfig = FeatureConfig(
                    sampleRate = AudioPipelineProcessor.DEFAULT_SAMPLE_RATE,
                    featureDim = 80,
                ),
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = SherpaModelAssets.WHISPER_ENCODER,
                        decoder = SherpaModelAssets.WHISPER_DECODER,
                        language = "en",
                        task = "transcribe",
                    ),
                    tokens = SherpaModelAssets.WHISPER_TOKENS,
                    numThreads = 2,
                    provider = "cpu",
                    debug = false,
                ),
                decodingMethod = "greedy_search",
            )

            createdRecognizer = OfflineRecognizer(
                assetManager = assetManager,
                config = recognizerConfig,
            )

            Log.d(TAG, "Offline speech engines initialized successfully.")

            Result.success(
                AudioEngines(
                    vad = SherpaVadEngine(
                        vad = createdVad,
                        windowSize = AudioPipelineProcessor.DEFAULT_WINDOW_SIZE,
                    ),
                    recognizer = SherpaSpeechRecognizerEngine(createdRecognizer),
                )
            )
        } catch (t: Throwable) {
            runCatching { createdVad?.release() }
            runCatching { createdRecognizer?.release() }
            Result.failure(
                IllegalStateException(
                    "Failed to initialize offline speech engine: ${t.message ?: t.javaClass.simpleName}",
                    t,
                )
            )
        }
    }

    companion object {
        private const val TAG = "SherpaAudioEngines"
    }
}
