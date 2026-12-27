package com.wordwhisper.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wordwhisper.BuildConfig
import com.wordwhisper.MainActivity
import com.wordwhisper.R
import com.wordwhisper.WordWhisperApp
import com.wordwhisper.data.local.DisplayPreferences
import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.model.SessionState
import com.wordwhisper.domain.model.WordDefinition
import com.wordwhisper.domain.repository.SessionHistoryRepository
import com.wordwhisper.domain.usecase.LookupWordUseCase
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import com.wordwhisper.domain.usecase.SaveWordUseCase
import com.wordwhisper.service.audio.AudioEngines
import com.wordwhisper.service.audio.AudioPipelineProcessor
import com.wordwhisper.service.audio.SherpaAudioPipelineFactory
import com.wordwhisper.service.audio.SpokenWordFilter
import com.wordwhisper.service.display.DefinitionDisplayRouter
import com.wordwhisper.service.display.DefinitionDisplayTarget
import com.wordwhisper.service.notification.DefinitionNotificationHelper
import com.wordwhisper.service.overlay.FloatingCardOverlayManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Foreground service owning the offline, in-memory hands-free audio pipeline:
 * AudioRecord (16 kHz mono PCM16) -> Silero VAD (512-sample chunks) -> sherpa-onnx Whisper -> SpokenWordFilter.
 *
 * Privacy & lifecycle guarantees:
 * - Zero audio written to disk or uploaded.
 * - AudioRecord is immediately stopped and released on Pause, Stop, Error, and onDestroy.
 * - On ACTION_RESUME, updates the existing foreground notification via NotificationManager.notify()
 *   instead of re-calling startForeground(..., MICROPHONE) from the background (Android 14/15 safe).
 */
class ReadingSessionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeAudioRecord = AtomicReference<AudioRecord?>(null)
    private val activeSessionId = AtomicLong(0L)

    private lateinit var applicationScope: CoroutineScope
    private lateinit var controller: ReadingSessionController
    private lateinit var displayPreferences: DisplayPreferences
    private lateinit var sessionHistoryRepository: SessionHistoryRepository
    private lateinit var lookupWordUseCase: LookupWordUseCase
    private lateinit var saveWordUseCase: SaveWordUseCase
    private lateinit var removeSavedWordUseCase: RemoveSavedWordUseCase
    private lateinit var observeSavedWordsUseCase: ObserveSavedWordsUseCase
    private lateinit var notificationManager: NotificationManager
    private lateinit var powerManager: PowerManager
    private lateinit var definitionNotificationHelper: DefinitionNotificationHelper
    private lateinit var overlayManager: FloatingCardOverlayManager

    @Volatile
    private var isForegroundActive = false

    @Volatile
    private var audioEngines: AudioEngines? = null

    @Volatile
    private var pipelineProcessor: AudioPipelineProcessor? = null

    private var captureJob: Job? = null
    private var initJob: Job? = null
    private var spokenLookupJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val container = (application as WordWhisperApp).container
        applicationScope = container.applicationScope
        controller = container.sessionController
        displayPreferences = container.displayPreferences
        sessionHistoryRepository = container.sessionHistoryRepository
        lookupWordUseCase = container.lookupWordUseCase
        saveWordUseCase = container.saveWordUseCase
        removeSavedWordUseCase = container.removeSavedWordUseCase
        observeSavedWordsUseCase = container.observeSavedWordsUseCase
        notificationManager = getSystemService(NotificationManager::class.java)
        powerManager = getSystemService(PowerManager::class.java)
        definitionNotificationHelper = DefinitionNotificationHelper(this)
        overlayManager = FloatingCardOverlayManager(
            context = this,
            observeIsSaved = observeSavedWordsUseCase::observeIsSaved,
            onToggleSave = ::toggleSaveFromOverlay,
            scope = serviceScope,
        )
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart()
            ACTION_PAUSE -> handlePause()
            ACTION_RESUME -> handleResume()
            ACTION_STOP -> handleStop()
            else -> handleStop()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        closeActiveSessionRow()
        overlayManager.dismiss()
        spokenLookupJob?.cancel()
        spokenLookupJob = null
        stopCaptureAndReleaseMic()
        initJob?.cancel()
        initJob = null
        releaseEngines()
        serviceScope.cancel()
        isForegroundActive = false
        super.onDestroy()
    }

    private fun handleStart() {
        Log.d(TAG, "State transition -> START")
        if (!hasRecordAudioPermission()) {
            Log.w(TAG, "RECORD_AUDIO permission missing on START")
            controller.onError("Microphone permission is required to start a reading session.")
            stopSelf()
            return
        }

        val notification = buildNotification(isListening = true)
        if (!isForegroundActive) {
            if (!enterForeground(notification)) {
                stopSelf()
                return
            }
        } else {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }

        if (controller.sessionState.value == SessionState.LISTENING && captureJob?.isActive == true) {
            return
        }

        ensureActiveSessionRow()
        startAudioPipeline()
    }

    private fun handlePause() {
        Log.d(TAG, "State transition -> PAUSED (releasing microphone)")
        overlayManager.dismiss()
        initJob?.cancel()
        initJob = null
        stopCaptureAndReleaseMic()
        pipelineProcessor?.reset()
        controller.onStateChanged(SessionState.PAUSED)

        if (isForegroundActive) {
            // Keep service alive in PAUSED state with mic completely released.
            notificationManager.notify(NOTIFICATION_ID, buildNotification(isListening = false))
        }
    }

    private fun handleResume() {
        Log.d(TAG, "State transition -> RESUME")
        if (!hasRecordAudioPermission()) {
            Log.w(TAG, "RECORD_AUDIO permission missing on RESUME")
            controller.onError("Microphone permission is required to resume the reading session.")
            cleanupAndStop()
            return
        }

        if (isForegroundActive) {
            // Android 14/15 safe: update the existing foreground notification instead of
            // re-invoking startForeground(..., MICROPHONE) from a background PendingIntent.
            notificationManager.notify(NOTIFICATION_ID, buildNotification(isListening = true))
        } else {
            if (!enterForeground(buildNotification(isListening = true))) {
                stopSelf()
                return
            }
        }

        if (controller.sessionState.value == SessionState.LISTENING && captureJob?.isActive == true) {
            return
        }

        ensureActiveSessionRow()
        startAudioPipeline()
    }

    private fun handleStop() {
        Log.d(TAG, "State transition -> STOPPED")
        cleanupAndStop(finalState = SessionState.STOPPED, message = null)
    }

    private fun enterForeground(notification: Notification): Boolean =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundActive = true
            true
        } catch (t: Throwable) {
            controller.onError(
                "Unable to start microphone foreground service: ${t.message ?: t.javaClass.simpleName}"
            )
            false
        }

    private fun startAudioPipeline() {
        stopCaptureAndReleaseMic()
        initJob?.cancel()

        controller.onStateChanged(SessionState.LISTENING, message = null)
        Log.d(TAG, "State transition -> LISTENING")

        initJob = serviceScope.launch {
            val processor = ensurePipelineProcessor() ?: return@launch

            if (!isActive) return@launch

            val audioRecord = createAudioRecord()
            if (audioRecord == null) {
                controller.onError("Unable to initialize microphone (16 kHz mono PCM).")
                cleanupAndStop(finalState = SessionState.ERROR, message = controller.statusMessage.value)
                return@launch
            }

            activeAudioRecord.set(audioRecord)
            captureJob = serviceScope.launch {
                runCaptureLoop(audioRecord, processor)
            }
        }
    }

    private fun ensurePipelineProcessor(): AudioPipelineProcessor? {
        pipelineProcessor?.let { return it }

        val factory = SherpaAudioPipelineFactory(assets)
        val result = factory.create()
        val engines = result.getOrElse { error ->
            val msg = error.message ?: "Offline speech models could not be loaded."
            controller.onError(msg)
            cleanupAndStop(finalState = SessionState.ERROR, message = msg)
            return null
        }

        val wordMatcher = (application as WordWhisperApp).container.getFuzzyWordMatcher()
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FuzzyWordMatcher loaded words=${wordMatcher?.size ?: 0}")
        }

        audioEngines = engines
        return AudioPipelineProcessor(
            vad = engines.vad,
            recognizer = engines.recognizer,
            wordFilter = SpokenWordFilter(
                maxWords = SpokenWordFilter.DEFAULT_MAX_WORDS_WITH_MATCHER,
                wordMatcher = wordMatcher,
                triggerPrefixProvider = {
                    if (displayPreferences.settings.value.requireTriggerPrefix) {
                        SpokenWordFilter.DEFAULT_TRIGGER_PREFIX
                    } else {
                        null
                    }
                },
                onRejected = { _, normalized, reason ->
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "rejected=\"$normalized\" ($reason)")
                    }
                },
            ),
            sampleRate = SAMPLE_RATE,
        ).also { created ->
            pipelineProcessor = created
        }
    }

    private fun runCaptureLoop(audioRecord: AudioRecord, processor: AudioPipelineProcessor) {
        val readBuffer = ShortArray(AudioPipelineProcessor.DEFAULT_WINDOW_SIZE * 2)
        try {
            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                val msg = "Microphone failed to enter recording state."
                controller.onError(msg)
                cleanupAndStop(finalState = SessionState.ERROR, message = msg)
                return
            }

            while (serviceScope.isActive && activeAudioRecord.get() === audioRecord) {
                val readCount = audioRecord.read(readBuffer, 0, readBuffer.size)
                when {
                    readCount > 0 -> {
                        val words = processor.processPcm16(readBuffer, readCount)
                        words.forEach { word ->
                            if (BuildConfig.DEBUG) {
                                Log.d(TAG, "accepted=\"$word\"")
                            }
                            controller.onWordRecognized(word)
                            handleSpokenWordLookup(word)
                        }
                    }
                    readCount == AudioRecord.ERROR_INVALID_OPERATION ||
                        readCount == AudioRecord.ERROR_BAD_VALUE -> {
                        val msg = "Audio capture stopped unexpectedly (code $readCount)."
                        controller.onError(msg)
                        cleanupAndStop(finalState = SessionState.ERROR, message = msg)
                        return
                    }
                }
            }
        } catch (_: CancellationException) {
            // Normal stop/pause path.
        } catch (t: Throwable) {
            if (activeAudioRecord.get() === audioRecord) {
                val msg = "Audio pipeline error: ${t.message ?: t.javaClass.simpleName}"
                controller.onError(msg)
                cleanupAndStop(finalState = SessionState.ERROR, message = msg)
            }
        } finally {
            if (activeAudioRecord.compareAndSet(audioRecord, null)) {
                releaseAudioRecordSafely(audioRecord)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord? {
        if (!hasRecordAudioPermission()) return null

        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferSize <= 0) return null

        val bufferSize = maxOf(minBufferSize, AudioPipelineProcessor.DEFAULT_WINDOW_SIZE * 4)
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )

        for (source in sources) {
            var candidate: AudioRecord? = null
            try {
                candidate = AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return candidate
                }
                releaseAudioRecordSafely(candidate)
            } catch (_: Throwable) {
                candidate?.let(::releaseAudioRecordSafely)
            }
        }
        return null
    }

    private fun stopCaptureAndReleaseMic() {
        val job = captureJob
        captureJob = null
        job?.cancel()

        val record = activeAudioRecord.getAndSet(null)
        if (record != null) {
            releaseAudioRecordSafely(record)
        }
    }

    private fun releaseAudioRecordSafely(audioRecord: AudioRecord) {
        runCatching {
            if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                audioRecord.stop()
            }
        }
        runCatching { audioRecord.release() }
    }

    private fun releaseEngines() {
        pipelineProcessor = null
        audioEngines?.release()
        audioEngines = null
    }

    private fun handleSpokenWordLookup(spokenWord: String) {
        spokenLookupJob?.cancel()
        spokenLookupJob = serviceScope.launch {
            val result = lookupWordUseCase(spokenWord, isSpokenWord = true)
            controller.onSpokenLookupResult(result)

            if (result is LookupResult.Success) {
                val sessionId = activeSessionId.get()
                if (sessionId > 0L) {
                    applicationScope.launch {
                        sessionHistoryRepository.recordWord(
                            sessionId = sessionId,
                            word = result.definition.word,
                            definition = result.definition.definition,
                        )
                    }
                }
                routeResolvedDefinition(result.definition)
            }
        }
    }

    private suspend fun routeResolvedDefinition(definition: WordDefinition) {
        val prefs = displayPreferences.settings.value
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = controller.isAppInForeground.value,
            isScreenInteractive = powerManager.isInteractive,
            hasOverlayPermission = Settings.canDrawOverlays(this),
            floatingCardEnabled = prefs.floatingCardEnabled,
            lockScreenNotificationsEnabled = prefs.lockScreenNotificationsEnabled,
        )

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "route word=\"${definition.word}\" -> $target")
        }

        when (target) {
            DefinitionDisplayTarget.IN_APP -> Unit
            DefinitionDisplayTarget.FLOATING_OVERLAY -> {
                val shown = overlayManager.show(definition)
                if (!shown && prefs.lockScreenNotificationsEnabled) {
                    val isSaved = observeSavedWordsUseCase.observeIsSaved(definition.word).first()
                    definitionNotificationHelper.showDefinition(definition, isSaved = isSaved)
                }
            }
            DefinitionDisplayTarget.LOCK_SCREEN_NOTIFICATION -> {
                val isSaved = observeSavedWordsUseCase.observeIsSaved(definition.word).first()
                definitionNotificationHelper.showDefinition(definition, isSaved = isSaved)
            }
            DefinitionDisplayTarget.NONE -> Unit
        }
    }

    private fun toggleSaveFromOverlay(definition: WordDefinition, currentlySaved: Boolean) {
        serviceScope.launch {
            if (currentlySaved) {
                removeSavedWordUseCase(definition.word)
            } else {
                saveWordUseCase(definition.word, definition.definition)
            }
        }
    }

    private fun ensureActiveSessionRow() {
        if (activeSessionId.get() > 0L) return
        applicationScope.launch {
            val existing = activeSessionId.get()
            if (existing > 0L) return@launch
            val createdId = sessionHistoryRepository.startSession()
            if (!activeSessionId.compareAndSet(0L, createdId)) {
                // Another start raced ahead; close the extra empty row cleanly.
                sessionHistoryRepository.deleteSession(createdId)
            }
        }
    }

    private fun closeActiveSessionRow() {
        val sessionId = activeSessionId.getAndSet(0L)
        if (sessionId > 0L) {
            applicationScope.launch {
                sessionHistoryRepository.endSession(sessionId)
            }
        }
    }

    private fun cleanupAndStop(
        finalState: SessionState = SessionState.STOPPED,
        message: String? = null,
    ) {
        closeActiveSessionRow()
        overlayManager.dismiss()
        spokenLookupJob?.cancel()
        spokenLookupJob = null
        initJob?.cancel()
        initJob = null
        stopCaptureAndReleaseMic()
        releaseEngines()

        if (finalState == SessionState.ERROR && message != null) {
            Log.e(TAG, "State transition -> ERROR: $message")
            controller.onError(message)
        } else {
            Log.d(TAG, "Service cleanup complete -> $finalState")
            controller.onStateChanged(finalState, message)
        }

        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundActive = false
        }
        stopSelf()
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(isListening: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleAction = if (isListening) {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_pause,
                getString(R.string.action_pause),
                serviceActionIntent(ACTION_PAUSE, REQ_PAUSE),
            ).build()
        } else {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                getString(R.string.action_resume),
                serviceActionIntent(ACTION_RESUME, REQ_RESUME),
            ).build()
        }

        val stopAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            getString(R.string.action_stop),
            serviceActionIntent(ACTION_STOP, REQ_STOP),
        ).build()

        val contentText = if (isListening) {
            getString(R.string.notification_listening)
        } else {
            getString(R.string.notification_paused)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(
                if (isListening) android.R.drawable.ic_btn_speak_now
                else android.R.drawable.ic_media_pause
            )
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppIntent)
            .addAction(toggleAction)
            .addAction(stopAction)
            .build()
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, ReadingSessionService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private const val TAG = "ReadingSessionService"

        const val ACTION_START = "com.wordwhisper.action.START_SESSION"
        const val ACTION_PAUSE = "com.wordwhisper.action.PAUSE_SESSION"
        const val ACTION_RESUME = "com.wordwhisper.action.RESUME_SESSION"
        const val ACTION_STOP = "com.wordwhisper.action.STOP_SESSION"

        private const val CHANNEL_ID = "wordwhisper_reading_session"
        private const val NOTIFICATION_ID = 1001
        private const val SAMPLE_RATE = AudioPipelineProcessor.DEFAULT_SAMPLE_RATE

        private const val REQ_OPEN_APP = 100
        private const val REQ_PAUSE = 101
        private const val REQ_RESUME = 102
        private const val REQ_STOP = 103

        fun start(context: Context) {
            val intent = Intent(context, ReadingSessionService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            context.startService(
                Intent(context, ReadingSessionService::class.java).setAction(ACTION_PAUSE)
            )
        }

        fun resume(context: Context) {
            context.startService(
                Intent(context, ReadingSessionService::class.java).setAction(ACTION_RESUME)
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, ReadingSessionService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
