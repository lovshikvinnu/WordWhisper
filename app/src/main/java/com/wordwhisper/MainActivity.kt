package com.wordwhisper

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.wordwhisper.ui.navigation.WordWhisperNavHost
import com.wordwhisper.ui.theme.WordWhisperTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as WordWhisperApp).container

        setContent {
            WordWhisperTheme {
                WordWhisperNavHost(container = container)
            }
        }
    }
}
