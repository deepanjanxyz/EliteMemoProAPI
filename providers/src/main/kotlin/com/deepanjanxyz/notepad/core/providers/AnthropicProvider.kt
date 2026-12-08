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
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

class AnthropicProvider(
    private val client: HttpClient
) : AiProvider {
    override val descriptor = ProviderDescriptor(
        id = ID,
        displayName = "Anthropic",
        capabilities = setOf(ProviderCapability.TOOL_CALLS)
    )

    override suspend fun complete(
        configuration: ProviderConfiguration,
        apiKey: String?,
        request: AiRequest
    ): AiResponse {
        require(configuration.providerId == ID) {
            "Anthropic configuration has the wrong provider ID."
        }
        val credential = requireCredential(apiKey, descriptor.displayName)
        val url = endpointUrl(configuration.endpoint, DEFAULT_ENDPOINT, MESSAGES_PATH)
        val messages = request.messages
            .filter { it.role != MessageRole.SYSTEM }
            .map { it.toAnthropicDto() }
        if (messages.isEmpty()) {
            throw AiProviderException(
                ProviderFailureKind.INVALID_CONFIGURATION,
                "Anthropic requests need at least one non-system message."
            )
        }
        val dto = AnthropicRequestDto(
            model = configuration.model,
            maxTokens = request.maxOutputTokens,
            system = request.messages
                .filter { it.role == MessageRole.SYSTEM }
                .joinToString("\n") { it.content }
                .takeIf(String::isNotBlank),
            messages = messages,
            tools = request.tools.takeIf { it.isNotEmpty() }?.map { tool ->
                AnthropicToolDto(
                    name = tool.name,
                    description = tool.description,
                    inputSchema = tool.inputSchema
                )
            }
        )

        return providerRequest(descriptor.displayName) {
            val response = client.post(url) {
                header("x-api-key", credential)
                header("anthropic-version", API_VERSION)
                contentType(ContentType.Application.Json)
                setBody(dto)
            }
            if (response.status.value !in 200..299) throw responseFailure(response.status)

            val body = try {
                response.body<AnthropicResponseDto>()
            } catch (exception: SerializationException) {
                throw AiProviderException(
                    ProviderFailureKind.INVALID_RESPONSE,
                    "Anthropic returned an invalid response.",
                    exception
                )
            }
            val text = body.content.mapNotNull { it.text }.joinToString("")
            val toolCalls = body.content.filter { it.type == "tool_use" }.map { block ->
                val id = block.id
                val name = block.name
                val input = block.input
                if (id == null || name == null || input == null) {
                    throw AiProviderException(
                        ProviderFailureKind.INVALID_RESPONSE,
                        "Anthropic returned an incomplete tool call."
                    )
                }
                ToolCall(id, name, input)
            }
            AiResponse(
                message = ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = text,
                    toolCalls = toolCalls
                ),
                finishReason = body.stopReason,
                inputTokens = body.usage?.inputTokens,
                outputTokens = body.usage?.outputTokens
            )
        }
    }

    private fun ChatMessage.toAnthropicDto(): AnthropicMessageDto = when (role) {
        MessageRole.USER -> AnthropicMessageDto(
            role = "user",
            content = listOf(AnthropicContentBlockDto(type = "text", text = content))
        )
        MessageRole.TOOL -> AnthropicMessageDto(
            role = "user",
            content = listOf(
                AnthropicContentBlockDto(
                    type = "tool_result",
                    toolUseId = toolCallId
                        ?: throw AiProviderException(
                            ProviderFailureKind.INVALID_CONFIGURATION,
                            "Anthropic tool results require a tool call ID."
                        ),
                    text = content
                )
            )
        )
        MessageRole.ASSISTANT -> AnthropicMessageDto(
            role = "assistant",
            content = buildList {
                if (content.isNotEmpty()) add(AnthropicContentBlockDto(type = "text", text = content))
                toolCalls.forEach { call ->
                    add(
                        AnthropicContentBlockDto(
                            type = "tool_use",
                            id = call.id,
                            name = call.name,
                            input = call.arguments
                        )
                    )
                }
            }
        )
        MessageRole.SYSTEM -> throw AiProviderException(
            ProviderFailureKind.INVALID_CONFIGURATION,
            "Anthropic system messages must be provided through the system field."
        )
    }

    companion object {
        const val ID = "anthropic"
        const val DEFAULT_ENDPOINT = "https://api.anthropic.com/v1"
        private const val MESSAGES_PATH = "/messages"
        private const val API_VERSION = "2023-06-01"
    }
}

@Serializable
private data class AnthropicRequestDto(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val system: String? = null,
    val messages: List<AnthropicMessageDto>,
    val tools: List<AnthropicToolDto>? = null
)

@Serializable
private data class AnthropicMessageDto(
    val role: String,
    val content: List<AnthropicContentBlockDto>
)

@Serializable
private data class AnthropicContentBlockDto(
    val type: String,
    val text: String? = null,
    val id: String? = null,
    val name: String? = null,
    val input: JsonObject? = null,
    @SerialName("tool_use_id") val toolUseId: String? = null
)

@Serializable
private data class AnthropicToolDto(
    val name: String,
    val description: String,
    @SerialName("input_schema") val inputSchema: JsonObject
)

@Serializable
private data class AnthropicResponseDto(
    val content: List<AnthropicContentBlockDto>,
    @SerialName("stop_reason") val stopReason: String? = null,
    val usage: AnthropicUsageDto? = null
)

@Serializable
private data class AnthropicUsageDto(
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null
)
