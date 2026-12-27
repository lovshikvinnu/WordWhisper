package com.wordwhisper.data.remote

import com.wordwhisper.data.remote.dto.DictionaryEntryDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

data class RemoteDefinition(
    val word: String,
    val phonetic: String?,
    val partOfSpeech: String?,
    val definition: String,
    val example: String?,
)

sealed interface DictionaryApiResponse {
    data class Success(val definition: RemoteDefinition) : DictionaryApiResponse
    data object NotFound : DictionaryApiResponse
    data class Error(val message: String, val statusCode: Int? = null) : DictionaryApiResponse
}

interface DictionaryApiClient {
    suspend fun fetchDefinition(normalizedWord: String): DictionaryApiResponse
}

/**
 * Keyless client for the Free Dictionary API with bounded retry on HTTP 5xx responses.
 */
class FreeDictionaryApiClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL.toHttpUrl(),
    private val maxRetriesOn5xx: Int = 2,
    private val initialBackoffMs: Long = 300L,
    private val json: Json = defaultJson(),
) : DictionaryApiClient {

    override suspend fun fetchDefinition(normalizedWord: String): DictionaryApiResponse =
        withContext(Dispatchers.IO) {
            val url = baseUrl.newBuilder()
                .addPathSegment(normalizedWord)
                .build()

            val request = Request.Builder()
                .url(url)
                .get()
                .build()

            var last5xxCode: Int? = null
            for (attempt in 0..maxRetriesOn5xx) {
                try {
                    val outcome = httpClient.newCall(request).execute().use { response ->
                        when {
                            response.isSuccessful -> {
                                val body = response.body?.string().orEmpty()
                                AttemptOutcome.Final(parseBody(normalizedWord, body))
                            }
                            response.code == 404 -> {
                                AttemptOutcome.Final(DictionaryApiResponse.NotFound)
                            }
                            response.code in 500..599 -> {
                                AttemptOutcome.Retryable5xx(response.code)
                            }
                            else -> {
                                AttemptOutcome.Final(
                                    DictionaryApiResponse.Error(
                                        message = "Dictionary service returned HTTP ${response.code}.",
                                        statusCode = response.code,
                                    )
                                )
                            }
                        }
                    }

                    when (outcome) {
                        is AttemptOutcome.Final -> return@withContext outcome.response
                        is AttemptOutcome.Retryable5xx -> {
                            last5xxCode = outcome.code
                            if (attempt < maxRetriesOn5xx) {
                                delay(initialBackoffMs * (1L shl attempt))
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: IOException) {
                    return@withContext DictionaryApiResponse.Error(
                        message = e.message?.takeIf { it.isNotBlank() }
                            ?: "Unable to reach dictionary service.",
                    )
                }
            }

            DictionaryApiResponse.Error(
                message = last5xxCode?.let {
                    "Dictionary service is temporarily unavailable (HTTP $it)."
                } ?: "Dictionary service is temporarily unavailable.",
                statusCode = last5xxCode,
            )
        }

    private fun parseBody(requestedWord: String, body: String): DictionaryApiResponse {
        if (body.isBlank()) {
            return DictionaryApiResponse.Error("Dictionary service returned an empty response.")
        }

        val entries = try {
            json.decodeFromString<List<DictionaryEntryDto>>(body)
        } catch (e: SerializationException) {
            return DictionaryApiResponse.Error("Unable to parse dictionary response.")
        } catch (e: IllegalArgumentException) {
            return DictionaryApiResponse.Error("Unable to parse dictionary response.")
        }

        for (entry in entries) {
            val phonetic = entry.phonetic?.takeIf { it.isNotBlank() }
                ?: entry.phonetics
                    ?.firstOrNull { !it.text.isNullOrBlank() }
                    ?.text

            val meanings = entry.meanings.orEmpty()
            for (meaning in meanings) {
                val item = meaning.definitions
                    ?.firstOrNull { !it.definition.isNullOrBlank() }
                    ?: continue

                return DictionaryApiResponse.Success(
                    RemoteDefinition(
                        word = entry.word?.trim()?.takeIf { it.isNotBlank() } ?: requestedWord,
                        phonetic = phonetic?.trim(),
                        partOfSpeech = meaning.partOfSpeech?.trim()?.takeIf { it.isNotBlank() },
                        definition = item.definition!!.trim(),
                        example = item.example?.trim()?.takeIf { it.isNotBlank() },
                    )
                )
            }
        }

        return DictionaryApiResponse.NotFound
    }

    private sealed interface AttemptOutcome {
        data class Final(val response: DictionaryApiResponse) : AttemptOutcome
        data class Retryable5xx(val code: Int) : AttemptOutcome
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.dictionaryapi.dev/api/v2/entries/en/"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }
    }
}
