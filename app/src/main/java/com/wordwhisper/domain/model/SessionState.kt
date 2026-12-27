package com.wordwhisper.domain.model

/**
 * Reading session states shared between [com.wordwhisper.service.ReadingSessionService]
 * and the Compose UI.
 */
enum class SessionState {
    IDLE,
    LISTENING,
    PAUSED,
    STOPPED,
    ERROR,
}
