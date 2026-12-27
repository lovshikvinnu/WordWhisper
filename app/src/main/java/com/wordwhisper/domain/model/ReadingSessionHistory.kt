package com.wordwhisper.domain.model

data class SessionWordItem(
    val id: Long,
    val sessionId: Long,
    val word: String,
    val definition: String,
    val lookedUpAt: Long,
)

data class ReadingSessionRecord(
    val id: Long,
    val startedAt: Long,
    val endedAt: Long?,
    val wordCount: Int,
    val words: List<SessionWordItem>,
)
