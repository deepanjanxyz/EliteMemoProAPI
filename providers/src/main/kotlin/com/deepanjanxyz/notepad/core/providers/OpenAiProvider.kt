package com.deepanjanxyz.notepad.core.providers

import com.deepanjanxyz.notepad.core.domain.ai.AiProvider
import com.deepanjanxyz.notepad.core.domain.ai.AiProviderException
import com.deepanjanxyz.notepad.core.domain.ai.AiRequest
import com.deepanjanxyz.notepad.core.domain.ai.AiResponse
import com.deepanjanxyz.notepad.core.domain.ai.ChatMessage
import com.deepanjanxyz.notepad.core.domain.ai.MessageRole
import com.deepanjanxyz.notepad.core.domain.ai.ProviderCapability
import com.deepanjanxyz.notepad.core.domain.ai.ProviderConfiguration
import com.deepanjanxyz.notepad.core.domain.ai.ProviderDescriptor
import com.deepanjanxyz.notepad.core.domain.ai.ProviderFailureKind
import com.deepanjanxyz.notepad.core.domain.ai.ToolCall
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class OpenAiProvider(
    private val client: HttpClient
) : AiProvider {
    override val descriptor = ProviderDescriptor(
        id = ID,
        displayName = "OpenAI",
        capabilities = setOf(ProviderCapability.TOOL_CALLS)
    )

    override suspend fun complete(
        configuration: ProviderConfiguration,
        apiKey: String?,
        request: AiRequest
    ): AiResponse {
        require(configuration.providerId == ID) {
            "OpenAI configuration has the wrong provider ID."
        }
        val credential = requireCredential(apiKey, descriptor.displayName)
        val url = endpointUrl(configuration.endpoint, DEFAULT_ENDPOINT, CHAT_COMPLETIONS_PATH)
        val dto = OpenAiRequestDto(
            model = configuration.model,
            messages = request.messages.map { it.toOpenAiDto() },
            tools = request.tools.takeIf { it.isNotEmpty() }?.map { tool ->
                OpenAiToolDto(
                    function = OpenAiFunctionDefinition(
                        name = tool.name,
                        description = tool.description,
                        parameters = tool.inputSchema
                    )
                )
            }
        )

        return providerRequest(descriptor.displayName) {
            val response = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $credential")
                contentType(ContentType.Application.Json)
                setBody(dto)
            }
            if (response.status.value !in 200..299) throw responseFailure(response.status)

            val body = try {
                response.body<OpenAiResponseDto>()
            } catch (exception: SerializationException) {
                throw AiProviderException(
                    ProviderFailureKind.INVALID_RESPONSE,
                    "OpenAI returned an invalid response.",
                    exception
                )
            }
            val choice = body.choices.firstOrNull()
                ?: throw AiProviderException(
                    ProviderFailureKind.INVALID_RESPONSE,
                    "OpenAI returned no response choices."
                )
            AiResponse(
                message = choice.message.toDomain(),
                finishReason = choice.finishReason,
                inputTokens = body.usage?.promptTokens,
                outputTokens = body.usage?.completionTokens
            )
        }
    }

    private fun ChatMessage.toOpenAiDto(): OpenAiMessageDto =
        OpenAiMessageDto(
            role = when (role) {
                MessageRole.SYSTEM -> "system"
                MessageRole.USER -> "user"
                MessageRole.ASSISTANT -> "assistant"
                MessageRole.TOOL -> "tool"
            },
            content = content.takeIf(String::isNotEmpty),
            toolCalls = toolCalls.takeIf { it.isNotEmpty() }?.map { call ->
                OpenAiToolCallDto(
                    id = call.id,
                    function = OpenAiFunctionCall(
                        name = call.name,
                        arguments = Json.encodeToString(JsonObject.serializer(), call.arguments)
                    )
                )
            },
            toolCallId = toolCallId
        )

    private fun OpenAiMessageDto.toDomain(): ChatMessage {
        val calls = toolCalls.orEmpty().map { call ->
            val arguments = try {
                Json.parseToJsonElement(call.function.arguments) as? JsonObject
            } catch (exception: SerializationException) {
                throw AiProviderException(
                    ProviderFailureKind.INVALID_RESPONSE,
                    "OpenAI returned malformed tool arguments.",
                    exception
                )
            } catch (exception: IllegalArgumentException) {
                throw AiProviderException(
                    ProviderFailureKind.INVALID_RESPONSE,
                    "OpenAI returned tool arguments that are not a JSON object.",
                    exception
                )
            } ?: throw AiProviderException(
                ProviderFailureKind.INVALID_RESPONSE,
                "OpenAI returned tool arguments that are not a JSON object."
            )
            ToolCall(call.id, call.function.name, arguments)
        }
        return ChatMessage(
            role = MessageRole.ASSISTANT,
            content = content.orEmpty(),
            toolCalls = calls
        )
    }

    companion object {
        const val ID = "openai"
        const val DEFAULT_ENDPOINT = "https://api.openai.com/v1"
        private const val CHAT_COMPLETIONS_PATH = "/chat/completions"
    }
}

@Serializable
private data class OpenAiRequestDto(
    val model: String,
    val messages: List<OpenAiMessageDto>,
    val tools: List<OpenAiToolDto>? = null
)

@Serializable
private data class OpenAiMessageDto(
    val role: String,
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<OpenAiToolCallDto>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null
)

@Serializable
private data class OpenAiToolDto(
    val type: String = "function",
    val function: OpenAiFunctionDefinition
)

@Serializable
private data class OpenAiFunctionDefinition(
    val name: String,
    val description: String,
    val parameters: JsonObject
)

@Serializable
private data class OpenAiToolCallDto(
    val id: String,
    val type: String = "function",
    val function: OpenAiFunctionCall
)

@Serializable
private data class OpenAiFunctionCall(
    val name: String,
    val arguments: String
)

@Serializable
private data class OpenAiResponseDto(
    val choices: List<OpenAiChoiceDto>,
    val usage: OpenAiUsageDto? = null
)

@Serializable
private data class OpenAiChoiceDto(
    val message: OpenAiMessageDto,
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
private data class OpenAiUsageDto(
    @SerialName("prompt_tokens") val promptTokens: Int? = null,
    @SerialName("completion_tokens") val completionTokens: Int? = null
)
