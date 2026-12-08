package com.deepanjanxyz.notepad.core.domain.ai

import kotlinx.serialization.json.JsonObject

enum class MessageRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL
}

data class ToolCall(
    val id: String,
    val name: String,
    val arguments: JsonObject
)

data class ChatMessage(
    val role: MessageRole,
    val content: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null
)

data class ToolDefinition(
    val name: String,
    val description: String,
    val inputSchema: JsonObject
)

data class AiRequest(
    val messages: List<ChatMessage>,
    val tools: List<ToolDefinition> = emptyList(),
    val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS
) {
    init {
        require(messages.isNotEmpty()) { "At least one conversation message is required." }
        require(maxOutputTokens > 0) { "maxOutputTokens must be positive." }
    }

    private companion object {
        const val DEFAULT_MAX_OUTPUT_TOKENS = 1024
    }
}

data class AiResponse(
    val message: ChatMessage,
    val finishReason: String? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null
)

data class ProviderConfiguration(
    val providerId: String,
    val model: String,
    val endpoint: String = ""
) {
    init {
        require(providerId.isNotBlank()) { "A provider ID is required." }
        require(model.isNotBlank()) { "A model name is required." }
    }
}

enum class ProviderCapability {
    TOOL_CALLS,
    STREAMING
}

data class ProviderDescriptor(
    val id: String,
    val displayName: String,
    val capabilities: Set<ProviderCapability>
)

sealed interface AiStreamEvent {
    data class TextDelta(val text: String) : AiStreamEvent
    data class ToolCallReady(val toolCall: ToolCall) : AiStreamEvent
    data class Completed(val response: AiResponse) : AiStreamEvent
}

enum class ProviderFailureKind {
    INVALID_CONFIGURATION,
    AUTHENTICATION,
    RATE_LIMITED,
    NETWORK,
    HTTP,
    INVALID_RESPONSE
}

class AiProviderException(
    val kind: ProviderFailureKind,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
