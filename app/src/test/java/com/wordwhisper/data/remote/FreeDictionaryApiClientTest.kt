package com.wordwhisper.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FreeDictionaryApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: FreeDictionaryApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = FreeDictionaryApiClient(
            baseUrl = server.url("/api/v2/entries/en/"),
            maxRetriesOn5xx = 2,
            initialBackoffMs = 1L,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parses valid response with optional fields`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "word": "ephemeral",
                        "phonetic": "/ɪˈfɛm.ə.ɹəl/",
                        "meanings": [
                          {
                            "partOfSpeech": "adjective",
                            "definitions": [
                              {
                                "definition": "Lasting for a very short time.",
                                "example": "Fashions are ephemeral."
                              }
                            ]
                          }
                        ]
                      }
                    ]
                    """.trimIndent()
                )
        )

        val result = client.fetchDefinition("ephemeral")
        assertTrue(result is DictionaryApiResponse.Success)
        val definition = (result as DictionaryApiResponse.Success).definition
        assertEquals("ephemeral", definition.word)
        assertEquals("/ɪˈfɛm.ə.ɹəl/", definition.phonetic)
        assertEquals("adjective", definition.partOfSpeech)
        assertEquals("Lasting for a very short time.", definition.definition)
        assertEquals("Fashions are ephemeral.", definition.example)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `handles nullable missing optional fields`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "word": "solitude",
                        "phonetics": [{ "text": null }],
                        "meanings": [
                          {
                            "definitions": [
                              {
                                "definition": "The state of being alone."
                              }
                            ]
                          }
                        ]
                      }
                    ]
                    """.trimIndent()
                )
        )

        val result = client.fetchDefinition("solitude")
        assertTrue(result is DictionaryApiResponse.Success)
        val definition = (result as DictionaryApiResponse.Success).definition
        assertNull(definition.phonetic)
        assertNull(definition.partOfSpeech)
        assertEquals("The state of being alone.", definition.definition)
        assertNull(definition.example)
    }

    @Test
    fun `returns NotFound on 404 without retrying`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))

        val result = client.fetchDefinition("nonexistentword")
        assertEquals(DictionaryApiResponse.NotFound, result)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `retries on 5xx and succeeds on subsequent attempt`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "word": "lucid",
                        "meanings": [
                          {
                            "partOfSpeech": "adjective",
                            "definitions": [
                              { "definition": "Expressed clearly; easy to understand." }
                            ]
                          }
                        ]
                      }
                    ]
                    """.trimIndent()
                )
        )

        val result = client.fetchDefinition("lucid")
        assertTrue(result is DictionaryApiResponse.Success)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `returns Error after exhausting 5xx retries`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(MockResponse().setResponseCode(503))

        val result = client.fetchDefinition("serendipity")
        assertTrue(result is DictionaryApiResponse.Error)
        assertEquals(503, (result as DictionaryApiResponse.Error).statusCode)
        assertEquals(3, server.requestCount)
    }
}
