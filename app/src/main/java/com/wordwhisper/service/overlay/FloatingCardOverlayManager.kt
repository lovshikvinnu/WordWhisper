package com.wordwhisper.service.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.wordwhisper.BuildConfig
import com.wordwhisper.domain.model.WordDefinition
import com.wordwhisper.ui.theme.WordWhisperTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private data class OverlayCardState(
    val definition: WordDefinition,
    val displaySeq: Long,
)

/**
 * Manages a non-focusable floating Material 3 Vocabulary Card overlay via [WindowManager].
 * Safe on Android 8–16: verifies [Settings.canDrawOverlays], wraps WindowManager operations
 * in guards so permission revocation never crashes, and returns `false` on failure so callers
 * can fall back to the silent definition notification.
 */
class FloatingCardOverlayManager(
    context: Context,
    private val observeIsSaved: (String) -> Flow<Boolean>,
    private val onToggleSave: (WordDefinition, Boolean) -> Unit,
    private val scope: CoroutineScope,
    private val autoDismissDurationMs: Long = AUTO_DISMISS_DURATION_MS,
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val cardState = MutableStateFlow<OverlayCardState?>(null)
    private val isSavedState = MutableStateFlow(false)

    private var savedObserverJob: Job? = null
    private var composeView: ComposeView? = null
    private var viewTreeOwner: OverlayViewTreeOwner? = null
    private var seqCounter = 0L

    /**
     * Shows or updates the floating overlay card. Returns `true` if attached successfully,
     * or `false` if overlay permission is missing or WindowManager rejected the view.
     */
    fun show(definition: WordDefinition): Boolean {
        if (!Settings.canDrawOverlays(appContext)) {
            Log.w(TAG, "SYSTEM_ALERT_WINDOW not granted; skipping floating overlay.")
            return false
        }

        val attached = runOnMainSync {
            showOnMain(definition)
        }
        return attached
    }

    fun dismiss() {
        mainHandler.post { dismissOnMain() }
    }

    private fun showOnMain(definition: WordDefinition): Boolean {
        if (!Settings.canDrawOverlays(appContext)) return false

        seqCounter++
        cardState.value = OverlayCardState(definition = definition, displaySeq = seqCounter)
        observeSavedStatus(definition.word)

        if (composeView != null) {
            return true
        }

        return try {
            val owner = OverlayViewTreeOwner().apply { onCreateAndResume() }
            val view = ComposeView(appContext).apply {
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    val state by cardState.collectAsState()
                    val isSaved by isSavedState.collectAsState()
                    state?.let { current ->
                        WordWhisperTheme {
                            FloatingVocabularyOverlayCard(
                                definition = current.definition,
                                displaySeq = current.displaySeq,
                                isSaved = isSaved,
                                autoDismissDurationMs = autoDismissDurationMs,
                                onToggleSave = {
                                    onToggleSave(current.definition, isSaved)
                                },
                                onDismiss = { dismissOnMain() },
                            )
                        }
                    }
                }
            }

            val topOffsetPx = (36 * appContext.resources.displayMetrics.density).roundToInt()
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topOffsetPx
            }

            windowManager.addView(view, params)
            composeView = view
            viewTreeOwner = owner
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "Floating overlay shown for word=\"${definition.word}\"")
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to attach floating overlay: ${t.message ?: t.javaClass.simpleName}")
            dismissOnMain()
            false
        }
    }

    private fun dismissOnMain() {
        savedObserverJob?.cancel()
        savedObserverJob = null
        cardState.value = null

        val view = composeView
        composeView = null
        if (view != null) {
            runCatching { windowManager.removeView(view) }
        }

        val owner = viewTreeOwner
        viewTreeOwner = null
        owner?.onDestroy()
    }

    private fun observeSavedStatus(word: String) {
        savedObserverJob?.cancel()
        isSavedState.value = false
        savedObserverJob = scope.launch {
            observeIsSaved(word).collect { saved ->
                if (cardState.value?.definition?.word == word) {
                    isSavedState.value = saved
                }
            }
        }
    }

    private fun runOnMainSync(block: () -> Boolean): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return block()
        }
        var result = false
        val latch = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            try {
                result = block()
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await() }
        return result
    }

    companion object {
        private const val TAG = "FloatingCardOverlay"
        const val AUTO_DISMISS_DURATION_MS = 30_000L
    }
}

@SuppressLint("UnusedTransitionTargetStateParameter")
@Composable
private fun FloatingVocabularyOverlayCard(
    definition: WordDefinition,
    displaySeq: Long,
    isSaved: Boolean,
    autoDismissDurationMs: Long,
    onToggleSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 110.dp.toPx() }

    val progress = remember(displaySeq) { Animatable(1f) }
    val alpha = remember(displaySeq) { Animatable(1f) }
    var dragOffsetX by remember(displaySeq) { mutableFloatStateOf(0f) }

    LaunchedEffect(displaySeq) {
        progress.snapTo(1f)
        alpha.snapTo(1f)
        progress.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = autoDismissDurationMs.toInt(),
                easing = LinearEasing,
            ),
        )
        alpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 250),
        )
        onDismiss()
    }

    val dragAlpha = (1f - (abs(dragOffsetX) / (dismissThresholdPx * 2f))).coerceIn(0.25f, 1f)

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .offset { IntOffset(dragOffsetX.roundToInt(), 0) }
            .graphicsLayer { this.alpha = alpha.value * dragAlpha }
            .pointerInput(displaySeq) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (abs(dragOffsetX) >= dismissThresholdPx) {
                            onDismiss()
                        } else {
                            scope.launch { dragOffsetX = 0f }
                        }
                    },
                    onDragCancel = { dragOffsetX = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        dragOffsetX += dragAmount
                    },
                )
            },
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 8.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, top = 14.dp, end = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = definition.word,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!definition.heardAs.isNullOrBlank()) {
                            Text(
                                text = "Heard: \"${definition.heardAs}\"",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val meta = listOfNotNull(
                            definition.phonetic?.takeIf { it.isNotBlank() },
                            definition.partOfSpeech?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Dismiss overlay",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Text(
                    text = definition.definition,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AssistChip(
                        onClick = {},
                        enabled = false,
                        label = {
                            Text(
                                text = "Swipe to dismiss",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )

                    if (isSaved) {
                        FilledTonalButton(onClick = onToggleSave) {
                            Icon(
                                imageVector = Icons.Filled.Bookmark,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Saved")
                        }
                    } else {
                        Button(onClick = onToggleSave) {
                            Icon(
                                imageVector = Icons.Outlined.BookmarkBorder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save")
                        }
                    }
                }
            }

            LinearProgressIndicator(
                progress = { progress.value },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}
