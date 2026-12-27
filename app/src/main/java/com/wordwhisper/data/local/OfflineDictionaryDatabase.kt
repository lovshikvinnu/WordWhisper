package com.wordwhisper.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class OfflineDictionaryEntry(
    val word: String,
    val partOfSpeech: String?,
    val definition: String,
    val example: String?,
)

interface OfflineDictionary {
    suspend fun lookup(word: String): OfflineDictionaryEntry?
}

/**
 * Read-only bundled SQLite dictionary backed by Open English WordNet 2025+ (CC BY 4.0).
 * Lazily copies `assets/offline_dict.db` into `filesDir` once on a background thread
 * (so the database stays compressed inside the APK) and opens it with [SQLiteDatabase.OPEN_READONLY].
 * Returns `null` gracefully if the asset has not been generated yet.
 */
class SqliteOfflineDictionary(
    context: Context,
) : OfflineDictionary {

    private val appContext = context.applicationContext
    private val dbFile = File(appContext.filesDir, DB_FILENAME)
    private val versionFile = File(appContext.filesDir, VERSION_FILENAME)

    @Volatile
    private var database: SQLiteDatabase? = null

    @Volatile
    private var assetMissing = false

    private val initLock = Any()

    override suspend fun lookup(word: String): OfflineDictionaryEntry? =
        withContext(Dispatchers.IO) {
            val db = ensureOpen() ?: return@withContext null
            try {
                db.rawQuery(
                    "SELECT word, partOfSpeech, definition, example FROM entries WHERE word = ? LIMIT 1",
                    arrayOf(word),
                ).use { cursor ->
                    if (!cursor.moveToFirst()) return@withContext null
                    OfflineDictionaryEntry(
                        word = cursor.getString(0),
                        partOfSpeech = if (cursor.isNull(1)) null else cursor.getString(1),
                        definition = cursor.getString(2),
                        example = if (cursor.isNull(3)) null else cursor.getString(3),
                    )
                }
            } catch (_: Throwable) {
                null
            }
        }

    private fun ensureOpen(): SQLiteDatabase? {
        database?.let { return it }
        if (assetMissing) return null

        synchronized(initLock) {
            database?.let { return it }
            if (assetMissing) return null

            if (!ensureCopied()) {
                assetMissing = true
                return null
            }

            return runCatching {
                SQLiteDatabase.openDatabase(
                    dbFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                ).also { database = it }
            }.getOrNull()
        }
    }

    private fun ensureCopied(): Boolean {
        val currentVersion = runCatching { versionFile.readText().trim() }.getOrNull()
        if (dbFile.exists() && dbFile.length() > 0 && currentVersion == ASSET_VERSION) {
            return true
        }

        val tempFile = File(appContext.filesDir, "$DB_FILENAME.tmp")
        return try {
            appContext.assets.open(ASSET_PATH).use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            if (dbFile.exists()) dbFile.delete()
            if (!tempFile.renameTo(dbFile)) {
                tempFile.copyTo(dbFile, overwrite = true)
                tempFile.delete()
            }
            versionFile.writeText(ASSET_VERSION)
            true
        } catch (_: IOException) {
            tempFile.delete()
            false
        }
    }

    companion object {
        private const val ASSET_PATH = "offline_dict.db"
        private const val DB_FILENAME = "offline_dict.db"
        private const val VERSION_FILENAME = "offline_dict.version"
        private const val ASSET_VERSION = "oewn-v2.1.1"
    }
}
