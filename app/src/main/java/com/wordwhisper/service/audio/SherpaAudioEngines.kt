package com.wordwhisper.service.audio

import android.content.res.AssetManager
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.wordwhisper.BuildConfig
import java.io.IOException

sealed class AsrModelSpec(
    val label: String,
    val files: List<String>,
) {
    data class NemoCtc(
        val modelLabel: String,
        val model: String,
        val tokens: String,
    ) : AsrModelSpec(
        label = modelLabel,
        files = listOf(model, tokens),
    )

    data class Whisper(
        val modelLabel: String,
        val encoder: String,
        val decoder: String,
        val tokens: String,
    ) : AsrModelSpec(
        label = modelLabel,
        files = listOf(encoder, decoder, tokens),
    )
}

object SherpaModelAssets {
    const val SILERO_VAD_MODEL = "models/silero_vad.onnx"

    val PARAKEET_EN = AsrModelSpec.NemoCtc(
        modelLabel = "parakeet-tdt-ctc-110m-en (int8)",
        model = "models/parakeet-tdt-ctc-110m-en/model.int8.onnx",
        tokens = "models/parakeet-tdt-ctc-110m-en/tokens.txt",
    )

    val WHISPER_BASE_EN = AsrModelSpec.Whisper(
        modelLabel = "whisper-base.en (int8)",
        encoder = "models/whisper-base.en/base.en-encoder.int8.onnx",
        decoder = "models/whisper-base.en/base.en-decoder.int8.onnx",
        tokens = "models/whisper-base.en/base.en-tokens.txt",
    )

    val WHISPER_TINY_EN = AsrModelSpec.Whisper(
        modelLabel = "whisper-tiny.en (int8)",
        encoder = "models/whisper-tiny.en/tiny.en-encoder.int8.onnx",
        decoder = "models/whisper-tiny.en/tiny.en-decoder.int8.onnx",
        tokens = "models/whisper-tiny.en/tiny.en-tokens.txt",
    )

    /** Ordered by preference: Parakeet CTC first (low hallucination), then Whisper fallbacks. */
    val preferredModels: List<AsrModelSpec> = listOf(
        PARAKEET_EN,
        WHISPER_BASE_EN,
        WHISPER_TINY_EN,
    )

    fun resolveAvailableModel(assetManager: AssetManager): AsrModelSpec? =
        preferredModels.firstOrNull { spec ->
            spec.files.all { path -> assetExists(assetManager, path) }
        }

    fun findMissing(assetManager: AssetManager): List<String> {
        val missing = mutableListOf<String>()
        if (!assetExists(assetManager, SILERO_VAD_MODEL)) {
            missing.add(SILERO_VAD_MODEL)
        }
        if (resolveAvailableModel(assetManager) == null) {
            missing.addAll(PARAKEET_EN.files)
        }
        return missing
    }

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

    override fun popSpeechSegment(): VadSpeechSegment? {
        if (vad.empty()) return null
        val front = vad.front()
        val segment = VadSpeechSegment(
            startSample = front.start,
            samples = front.samples,
        )
        vad.pop()
        return segment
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
        val selectedModel = SherpaModelAssets.resolveAvailableModel(assetManager)
        if (missing.isNotEmpty() || selectedModel == null) {
            Log.w(TAG, "Missing offline models: ${missing.joinToString()}")
            return Result.failure(MissingModelsException(missing))
        }

        var createdVad: Vad? = null
        var createdRecognizer: OfflineRecognizer? = null

        return try {
            Log.d(TAG, "Initializing Silero VAD and ${selectedModel.label}...")
            // Tuned for isolated single words with soft leading consonants (/s/, /f/, /th/).
            val vadConfig = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = SherpaModelAssets.SILERO_VAD_MODEL,
                    threshold = 0.4f,
                    minSilenceDuration = 0.6f,
                    minSpeechDuration = 0.15f,
                    windowSize = AudioPipelineProcessor.DEFAULT_WINDOW_SIZE,
                    maxSpeechDuration = 5.0f,
                ),
                sampleRate = AudioPipelineProcessor.DEFAULT_SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
                debug = false,
            )

            createdVad = Vad(assetManager = assetManager, config = vadConfig)

            val modelConfig = when (selectedModel) {
                is AsrModelSpec.NemoCtc -> OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(
                        model = selectedModel.model,
                    ),
                    tokens = selectedModel.tokens,
                    numThreads = 2,
                    provider = "cpu",
                    debug = false,
                )
                is AsrModelSpec.Whisper -> OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = selectedModel.encoder,
                        decoder = selectedModel.decoder,
                        language = "en",
                        task = "transcribe",
                    ),
                    tokens = selectedModel.tokens,
                    numThreads = 2,
                    provider = "cpu",
                    debug = false,
                )
            }

            val recognizerConfig = OfflineRecognizerConfig(
                featConfig = FeatureConfig(
                    sampleRate = AudioPipelineProcessor.DEFAULT_SAMPLE_RATE,
                    featureDim = 80,
                ),
                modelConfig = modelConfig,
                decodingMethod = "greedy_search",
            )

            createdRecognizer = OfflineRecognizer(
                assetManager = assetManager,
                config = recognizerConfig,
            )

            Log.d(TAG, "Offline speech engines initialized successfully (${selectedModel.label}).")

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
