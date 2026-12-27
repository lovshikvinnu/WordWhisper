package com.wordwhisper

import android.app.Application
import com.wordwhisper.di.AppContainer

class WordWhisperApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
