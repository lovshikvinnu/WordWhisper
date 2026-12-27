package com.wordwhisper.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "cached_definitions")
data class CachedDefinitionEntity(
    @PrimaryKey
    val word: String,
    val phonetic: String?,
    val partOfSpeech: String?,
    val definition: String,
    val example: String?,
    val cachedAt: Long,
)
