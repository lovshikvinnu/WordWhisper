package com.wordwhisper.domain.model

data class SavedWord(
    val word: String,
    val definition: String,
    val savedAt: Long,
)
