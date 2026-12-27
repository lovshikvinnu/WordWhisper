package com.wordwhisper

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.wordwhisper.ui.navigation.WordWhisperNavHost
import com.wordwhisper.ui.theme.WordWhisperTheme

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: com.wordwhisper.di.AppContainer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        appContainer = (application as WordWhisperApp).container

        setContent {
            WordWhisperTheme {
                WordWhisperNavHost(container = appContainer)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appContainer.sessionController.setAppInForeground(true)
    }

    override fun onStop() {
        appContainer.sessionController.setAppInForeground(false)
        super.onStop()
    }
}
