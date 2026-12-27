package com.wordwhisper.ui.session

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wordwhisper.domain.model.SessionState
import com.wordwhisper.service.ReadingSessionService

@Composable
fun ReadingSessionScreen(
    viewModel: ReadingSessionViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val requiredPermissions = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    val startOrResumeService = {
        if (uiState.sessionState == SessionState.PAUSED) {
            ReadingSessionService.resume(context)
        } else {
            ReadingSessionService.start(context)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val audioGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

        if (audioGranted) {
            startOrResumeService()
        } else {
            viewModel.onPermissionDenied()
        }
    }

    val onStartOrResumeClicked = {
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val hasNotifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

        if (hasAudio && hasNotifications) {
            startOrResumeService()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Minimal top bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "WordWhisper",
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif),
                color = MaterialTheme.colorScheme.onSurface,
            )
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Centered calm listening hero control
        ListeningHeroControl(
            sessionState = uiState.sessionState,
            lastSpokenWord = uiState.lastSpokenWord,
            onHeroClick = {
                when (uiState.sessionState) {
                    SessionState.LISTENING -> ReadingSessionService.pause(context)
                    else -> onStartOrResumeClicked()
                }
            },
            onPauseOrResume = {
                if (uiState.sessionState == SessionState.LISTENING) {
                    ReadingSessionService.pause(context)
                } else {
                    onStartOrResumeClicked()
                }
            },
            onStop = { ReadingSessionService.stop(context) },
        )

        AnimatedVisibility(
            visible = uiState.sessionState == SessionState.ERROR && !uiState.sessionErrorMessage.isNullOrBlank(),
            enter = fadeIn(tween(220)) + slideInVertically { -it / 4 },
            exit = fadeOut(tween(180)) + slideOutVertically { -it / 4 },
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = uiState.sessionErrorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = viewModel::onClearSessionError) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Dismiss error",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(26.dp))

        // Minimal pill-shaped manual lookup search bar
        OutlinedTextField(
            value = uiState.query,
            onValueChange = viewModel::onQueryChanged,
            placeholder = {
                Text(
                    text = "Look up a word manually…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingIcon = {
                if (uiState.query.isNotEmpty()) {
                    IconButton(
                        onClick = { viewModel.onQueryChanged("") },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Clear",
                        )
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    keyboardController?.hide()
                    viewModel.onLookupWord()
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Smooth animated vocabulary card / feedback area
        AnimatedContent(
            targetState = when {
                uiState.isLoading -> ResultSlot.LOADING
                uiState.errorMessage != null -> ResultSlot.ERROR
                uiState.infoMessage != null -> ResultSlot.INFO
                uiState.currentDefinition != null -> ResultSlot.DEFINITION
                else -> ResultSlot.IDLE
            },
            transitionSpec = {
                (fadeIn(tween(240)) + slideInVertically(tween(260)) { it / 12 }) togetherWith
                    (fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 16 })
            },
            label = "LookupResultTransition",
            modifier = Modifier.fillMaxWidth(),
        ) { slot ->
            when (slot) {
                ResultSlot.LOADING -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(30.dp),
                            strokeWidth = 2.5.dp,
                        )
                    }
                }

                ResultSlot.ERROR -> {
                    StatusMessageCard(
                        text = uiState.errorMessage.orEmpty(),
                        isError = true,
                        onRetry = viewModel::onLookupWord,
                    )
                }

                ResultSlot.INFO -> {
                    StatusMessageCard(
                        text = uiState.infoMessage.orEmpty(),
                        isError = false,
                        suggestions = uiState.notFoundSuggestions,
                        onSuggestionClick = viewModel::onSuggestionSelected,
                    )
                }

                ResultSlot.DEFINITION -> {
                    uiState.currentDefinition?.let { def ->
                        VocabularyCard(
                            definition = def,
                            isSaved = uiState.isCurrentWordSaved,
                            onToggleSave = viewModel::onToggleSaveCurrentWord,
                            onSuggestionClick = viewModel::onSuggestionSelected,
                        )
                    }
                }

                ResultSlot.IDLE -> {
                    Text(
                        text = "Tap the mic above and say a word while reading,\nor search above to test offline lookups.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 28.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

private enum class ResultSlot {
    LOADING,
    ERROR,
    INFO,
    DEFINITION,
    IDLE,
}

@Composable
private fun ListeningHeroControl(
    sessionState: SessionState,
    lastSpokenWord: String?,
    onHeroClick: () -> Unit,
    onPauseOrResume: () -> Unit,
    onStop: () -> Unit,
) {
    val isListening = sessionState == SessionState.LISTENING
    val isPaused = sessionState == SessionState.PAUSED
    val isActiveOrPaused = isListening || isPaused

    val containerColor by animateColorAsState(
        targetValue = when (sessionState) {
            SessionState.LISTENING -> MaterialTheme.colorScheme.primary
            SessionState.PAUSED -> MaterialTheme.colorScheme.secondaryContainer
            SessionState.ERROR -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.primaryContainer
        },
        animationSpec = tween(280),
        label = "HeroContainerColor",
    )
    val contentColor by animateColorAsState(
        targetValue = when (sessionState) {
            SessionState.LISTENING -> MaterialTheme.colorScheme.onPrimary
            SessionState.PAUSED -> MaterialTheme.colorScheme.onSecondaryContainer
            SessionState.ERROR -> MaterialTheme.colorScheme.onErrorContainer
            else -> MaterialTheme.colorScheme.onPrimaryContainer
        },
        animationSpec = tween(280),
        label = "HeroContentColor",
    )

    val infiniteTransition = rememberInfiniteTransition(label = "PulseTransition")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "PulseScale",
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "PulseAlpha",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(136.dp),
        ) {
            if (isListening) {
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = pulseAlpha)),
                )
            }

            Surface(
                shape = CircleShape,
                color = containerColor,
                shadowElevation = if (isListening) 6.dp else 2.dp,
                modifier = Modifier
                    .size(100.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onHeroClick),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when (sessionState) {
                            SessionState.LISTENING -> Icons.Filled.Mic
                            SessionState.PAUSED -> Icons.Filled.PlayArrow
                            else -> Icons.Filled.Mic
                        },
                        contentDescription = when (sessionState) {
                            SessionState.LISTENING -> "Pause reading session"
                            SessionState.PAUSED -> "Resume reading session"
                            else -> "Start reading session"
                        },
                        tint = contentColor,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
        }

        AnimatedContent(
            targetState = when (sessionState) {
                SessionState.LISTENING -> "Listening on-device"
                SessionState.PAUSED -> "Paused — mic released"
                SessionState.ERROR -> "Attention needed"
                SessionState.STOPPED -> "Session ended"
                SessionState.IDLE -> "Tap to start reading"
            },
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
            label = "HeroStatusText",
        ) { statusText ->
            Text(
                text = statusText,
                style = MaterialTheme.typography.titleMedium,
                color = if (sessionState == SessionState.ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }

        AnimatedVisibility(
            visible = isActiveOrPaused,
            enter = fadeIn(tween(200)) + slideInVertically { -it / 3 },
            exit = fadeOut(tween(160)) + slideOutVertically { -it / 3 },
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onPauseOrResume,
                    shape = RoundedCornerShape(50),
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isListening) "Pause" else "Resume")
                }

                OutlinedButton(
                    onClick = onStop,
                    shape = RoundedCornerShape(50),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Stop")
                }
            }
        }

        AnimatedVisibility(
            visible = !lastSpokenWord.isNullOrBlank(),
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(150)),
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Text(
                    text = "Last heard: ${lastSpokenWord.orEmpty()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusMessageCard(
    text: String,
    isError: Boolean,
    onRetry: (() -> Unit)? = null,
    suggestions: List<String> = emptyList(),
    onSuggestionClick: (String) -> Unit = {},
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = containerColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
            )
            if (suggestions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Did you mean?",
                        style = MaterialTheme.typography.labelMedium,
                        color = contentColor,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        suggestions.forEach { suggestion ->
                            SuggestionChip(
                                onClick = { onSuggestionClick(suggestion) },
                                label = { Text(suggestion) },
                            )
                        }
                    }
                }
            }
            if (isError && onRetry != null) {
                OutlinedButton(
                    onClick = onRetry,
                    shape = RoundedCornerShape(50),
                ) {
                    Text("Retry")
                }
            }
        }
    }
}
