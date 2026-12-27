package com.wordwhisper.domain.util

import com.wordwhisper.domain.model.SavedWord

/**
 * Pure-Kotlin exporters for saved vocabulary lists:
 * - RFC 4180 CSV (Anki-compatible `word,definition`)
 * - Clean Markdown bullet list (Obsidian / Notion / GitHub friendly)
 */
object VocabExporter {

    private val WHITESPACE_NEWLINE_REGEX = Regex("\\s*\\r?\\n\\s*")

    fun toCsv(words: List<SavedWord>, includeHeader: Boolean = true): String {
        val sb = StringBuilder()
        if (includeHeader) {
            sb.append("word,definition\n")
        }
        for (item in words) {
            sb.append(escapeCsvField(item.word))
            sb.append(',')
            sb.append(escapeCsvField(item.definition))
            sb.append('\n')
        }
        return sb.toString()
    }

    fun toMarkdown(words: List<SavedWord>): String {
        val sb = StringBuilder()
        sb.append("# WordWhisper Saved Vocabulary\n\n")
        if (words.isEmpty()) {
            sb.append("_No saved words yet._\n")
            return sb.toString()
        }
        for (item in words) {
            val cleanWord = item.word.replace(WHITESPACE_NEWLINE_REGEX, " ").trim()
            val cleanDef = item.definition.replace(WHITESPACE_NEWLINE_REGEX, " ").trim()
            sb.append("- **")
            sb.append(cleanWord)
            sb.append("** — ")
            sb.append(cleanDef)
            sb.append('\n')
        }
        return sb.toString()
    }

    private fun escapeCsvField(value: String): String {
        val needsQuoting = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuoting) return value
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }
}
