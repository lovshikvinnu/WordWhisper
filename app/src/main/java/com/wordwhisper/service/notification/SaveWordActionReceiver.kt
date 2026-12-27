package com.wordwhisper.service.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wordwhisper.WordWhisperApp
import com.wordwhisper.domain.model.WordDefinition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles the quick "Save" action button on lock-screen definition notifications
 * without unlocking the phone or opening the app.
 */
class SaveWordActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SAVE_WORD) return

        val word = intent.getStringExtra(EXTRA_WORD)?.takeIf { it.isNotBlank() } ?: return
        val definitionText = intent.getStringExtra(EXTRA_DEFINITION)?.takeIf { it.isNotBlank() } ?: return
        val phonetic = intent.getStringExtra(EXTRA_PHONETIC)
        val partOfSpeech = intent.getStringExtra(EXTRA_PART_OF_SPEECH)
        val heardAs = intent.getStringExtra(EXTRA_HEARD_AS)

        val app = context.applicationContext as? WordWhisperApp ?: return
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.container.saveWordUseCase(word, definitionText)
                val helper = DefinitionNotificationHelper(app)
                helper.showDefinition(
                    definition = WordDefinition(
                        word = word,
                        phonetic = phonetic,
                        partOfSpeech = partOfSpeech,
                        definition = definitionText,
                        example = null,
                        cachedAt = System.currentTimeMillis(),
                        fromCache = true,
                        heardAs = heardAs,
                    ),
                    isSaved = true,
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_SAVE_WORD = "com.wordwhisper.action.SAVE_WORD_FROM_NOTIFICATION"
        const val EXTRA_WORD = "extra_word"
        const val EXTRA_DEFINITION = "extra_definition"
        const val EXTRA_PHONETIC = "extra_phonetic"
        const val EXTRA_PART_OF_SPEECH = "extra_part_of_speech"
        const val EXTRA_HEARD_AS = "extra_heard_as"
    }
}
