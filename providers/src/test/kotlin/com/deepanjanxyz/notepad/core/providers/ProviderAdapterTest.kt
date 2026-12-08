package com.deepanjanxyz.notepad.core.providers

import com.deepanjanxyz.notepad.core.domain.ai.AiProviderException
import com.deepanjanxyz.notepad.core.domain.ai.AiRequest
import com.deepanjanxyz.notepad.core.domain.ai.ChatMessage
import com.deepanjanxyz.notepad.core.domain.ai.MessageRole
import com.deepanjanxyz.notepad.core.domain.ai.ProviderConfiguration
import com.deepanjanxyz.notepad.core.domain.ai.ProviderFailureKind
import com.deepanjanxyz.notepad.core.domain.ai.ToolDefinition
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProviderAdapterTest {
    @Test
    fun openAiAdapterMapsToolCallsAndUsesBearerAuthentication() = runBlocking {
        var authorization: String? = null
        var requestBody = ""
        val client = mockClient { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            requestBody = (request.body as TextContent).text
            respond(
                """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"call-1","type":"function","function":{"name":"create_note","arguments":"{\"title\":\"Trip\"}"}}
                ]},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """.trimIndent(),
                headers = JSON_HEADERS
            )
        }

        try {
            val response = OpenAiProvider(client).complete(
                ProviderConfiguration(OpenAiProvider.ID, "custom-model"),
                "secret",
                request()
            )

            assertEquals("Bearer secret", authorization)
            assertEquals("custom-model", Json.parseToJsonElement(requestBody).jsonObject["model"].toString().trim('"'))
            assertEquals("create_note", response.message.toolCalls.single().name)
            assertEquals(12, response.inputTokens)
        } finally {
            client.close()
        }
    }

    @Test
    fun anthropicAdapterKeepsItsOwnToolAndHeaderFormat() = runBlocking {
        var apiKey: String? = null
        var version: String? = null
        var requestBody = ""
        val client = mockClient { request ->
            apiKey = request.headers["x-api-key"]
            version = request.headers["anthropic-version"]
            requestBody = (request.body as TextContent).text
            respond(
                """
                {"content":[
                  {"type":"text","text":"Checking."},
                  {"type":"tool_use","id":"tool-1","name":"create_note","input":{"title":"Trip"}}
                ],"stop_reason":"tool_use","usage":{"input_tokens":8,"output_tokens":5}}
                """.trimIndent(),
                headers = JSON_HEADERS
            )
        }

        try {
            val response = AnthropicProvider(client).complete(
                ProviderConfiguration(AnthropicProvider.ID, "custom-model"),
                "secret",
                request()
            )
            val serialized = Json.parseToJsonElement(requestBody).jsonObject

            assertEquals("secret", apiKey)
            assertEquals("2023-06-01", version)
            assertEquals("custom-model", serialized["model"].toString().trim('"'))
            assertEquals("tool_use", response.finishReason)
            assertEquals("create_note", response.message.toolCalls.single().name)
            assertEquals("Checking.", response.message.content)
        } finally {
            client.close()
        }
    }

    @Test
    fun adapterRejectsMissingCredentialAndCleartextCustomEndpoint() = runBlocking {
        val client = mockClient { respond("""{"choices":[]}""", headers = JSON_HEADERS) }
        try {
            val provider = OpenAiProvider(client)
            val missingKey = assertThrows(AiProviderException::class.java) {
                runBlocking {
                    provider.complete(
                        ProviderConfiguration(OpenAiProvider.ID, "model"),
                        null,
                        request()
                    )
                }
            }
            assertEquals(ProviderFailureKind.INVALID_CONFIGURATION, missingKey.kind)

            val cleartextEndpoint = assertThrows(AiProviderException::class.java) {
                runBlocking {
                    provider.complete(
                        ProviderConfiguration(OpenAiProvider.ID, "model", "http://localhost:8080/v1"),
                        "secret",
                        request()
                    )
                }
            }
            assertEquals(ProviderFailureKind.INVALID_CONFIGURATION, cleartextEndpoint.kind)
        } finally {
            client.close()
        }
    }

    @Test
    fun httpErrorsAreNormalizedWithoutReturningProviderBody() = runBlocking {
        val client = mockClient {
            respond(
                """{"error":{"message":"private response detail"}}""",
                status = HttpStatusCode.Unauthorized,
                headers = JSON_HEADERS
            )
        }
        try {
            val exception = assertThrows(AiProviderException::class.java) {
                runBlocking {
                    OpenAiProvider(client).complete(
                        ProviderConfiguration(OpenAiProvider.ID, "model"),
                        "secret",
                        request()
                    )
                }
            }
            assertEquals(ProviderFailureKind.AUTHENTICATION, exception.kind)
            assertEquals(false, exception.message.orEmpty().contains("private response detail"))
        } finally {
            client.close()
        }
    }

    private fun request() = AiRequest(
        messages = listOf(ChatMessage(MessageRole.USER, "create a note")),
        tools = listOf(
            ToolDefinition(
                "create_note",
                "Create a note.",
                Json.parseToJsonElement("""{"type":"object","properties":{"title":{"type":"string"}}}""")
                    .jsonObject
            )
        )
    )

    private fun mockClient(
        handler: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(
            io.ktor.client.request.HttpRequestData
        ) -> io.ktor.client.request.HttpResponseData
    ): HttpClient = HttpClient(MockEngine(handler)) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
        expectSuccess = false
    }

    private companion object {
        val JSON_HEADERS = headersOf(
            HttpHeaders.ContentType,
            ContentType.Application.Json.toString()
        )
    }
}
