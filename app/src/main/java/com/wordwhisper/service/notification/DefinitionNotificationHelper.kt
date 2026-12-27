package com.wordwhisper.service.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wordwhisper.MainActivity
import com.wordwhisper.R
import com.wordwhisper.domain.model.WordDefinition

/**
 * Posts silent, lock-screen-readable (`VISIBILITY_PUBLIC`, `IMPORTANCE_LOW`) definition
 * notifications with a quick "Save" action that persists to Room without unlocking.
 * Never wakes the display, plays sound, or vibrates.
 */
class DefinitionNotificationHelper(
    private val context: Context,
) {
    private val appContext = context.applicationContext
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)

    init {
        ensureChannel()
    }

    @SuppressLint("MissingPermission")
    fun showDefinition(
        definition: WordDefinition,
        isSaved: Boolean = false,
    ) {
        if (!canPostNotifications()) return
        ensureChannel()

        val title = buildString {
            append(definition.word)
            if (!definition.partOfSpeech.isNullOrBlank()) {
                append(" (${definition.partOfSpeech})")
            }
        }

        val bigBody = buildString {
            if (!definition.heardAs.isNullOrBlank()) {
                append("Heard: \"${definition.heardAs}\"\n")
            }
            if (!definition.phonetic.isNullOrBlank()) {
                append("${definition.phonetic}\n")
            }
            append(definition.definition)
        }

        val openAppIntent = PendingIntent.getActivity(
            appContext,
            REQ_OPEN_APP,
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(definition.definition)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigBody))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)

        if (isSaved) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.star_big_on,
                    appContext.getString(R.string.action_saved),
                    null,
                ).build()
            )
        } else {
            // Consistent request code + FLAG_UPDATE_CURRENT ensures consecutive word
            // notifications replace extras cleanly so tapping Save always saves the latest word.
            val saveIntent = Intent(appContext, SaveWordActionReceiver::class.java).apply {
                action = SaveWordActionReceiver.ACTION_SAVE_WORD
                putExtra(SaveWordActionReceiver.EXTRA_WORD, definition.word)
                putExtra(SaveWordActionReceiver.EXTRA_DEFINITION, definition.definition)
                putExtra(SaveWordActionReceiver.EXTRA_PHONETIC, definition.phonetic)
                putExtra(SaveWordActionReceiver.EXTRA_PART_OF_SPEECH, definition.partOfSpeech)
                putExtra(SaveWordActionReceiver.EXTRA_HEARD_AS, definition.heardAs)
            }
            val savePendingIntent = PendingIntent.getBroadcast(
                appContext,
                REQ_SAVE_WORD,
                saveIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_input_add,
                    appContext.getString(R.string.action_save),
                    savePendingIntent,
                ).build()
            )
        }

        notificationManager.notify(NOTIFICATION_ID, builder.build())
    }

    fun cancel() {
        notificationManager.cancel(NOTIFICATION_ID)
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.definitions_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = appContext.getString(R.string.definitions_channel_description)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "wordwhisper_definitions"
        const val NOTIFICATION_ID = 2001
        private const val REQ_OPEN_APP = 2000
        private const val REQ_SAVE_WORD = 2002
    }
}
