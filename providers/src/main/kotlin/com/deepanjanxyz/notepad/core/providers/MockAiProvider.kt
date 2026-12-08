package com.deepanjanxyz.notepad.core.providers

import com.deepanjanxyz.notepad.core.domain.ai.AiProvider
import com.deepanjanxyz.notepad.core.domain.ai.AiProviderException
import com.deepanjanxyz.notepad.core.domain.ai.AiRequest
import com.deepanjanxyz.notepad.core.domain.ai.AiResponse
import com.deepanjanxyz.notepad.core.domain.ai.AiStreamEvent
import com.deepanjanxyz.notepad.core.domain.ai.ChatMessage
import com.deepanjanxyz.notepad.core.domain.ai.MessageRole
import com.deepanjanxyz.notepad.core.domain.ai.ProviderCapability
import com.deepanjanxyz.notepad.core.domain.ai.ProviderConfiguration
import com.deepanjanxyz.notepad.core.domain.ai.ProviderDescriptor
import com.deepanjanxyz.notepad.core.domain.ai.ProviderFailureKind
import com.deepanjanxyz.notepad.core.domain.ai.ToolCall
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class MockAiProvider(
    private val chunkSize: Int = DEFAULT_CHUNK_SIZE
) : AiProvider {
    init {
        require(chunkSize > 0) { "chunkSize must be positive." }
    }

    override val descriptor = ProviderDescriptor(
        id = ID,
        displayName = "Local Mock",
        capabilities = setOf(ProviderCapability.TOOL_CALLS, ProviderCapability.STREAMING)
    )

    override suspend fun complete(
        configuration: ProviderConfiguration,
        apiKey: String?,
        request: AiRequest
    ): AiResponse {
        require(configuration.providerId == ID) { "Mock configuration has the wrong provider ID." }
        val lastMessage = request.messages.last()
        if (lastMessage.content.trim() == ERROR_TRIGGER) {
            throw AiProviderException(ProviderFailureKind.HTTP, "Mock provider error.")
        }

        if (lastMessage.role == MessageRole.TOOL) {
            return AiResponse(
                ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = "Mock received tool result: ${lastMessage.content}"
                ),
                finishReason = "stop"
            )
        }

        val prompt = lastMessage.content.trim()
        if (prompt.startsWith(TOOL_TRIGGER)) {
            return toolResponse(prompt, request)
        }

        return AiResponse(
            ChatMessage(role = MessageRole.ASSISTANT, content = "Mock response: ${lastMessage.content}"),
            finishReason = "stop"
        )
    }

    override fun stream(
        configuration: ProviderConfiguration,
        apiKey: String?,
        request: AiRequest
    ): Flow<AiStreamEvent> = flow {
        val response = complete(configuration, apiKey, request)
        response.message.content.chunked(chunkSize).forEach {
            emit(AiStreamEvent.TextDelta(it))
        }
        response.message.toolCalls.forEach {
            emit(AiStreamEvent.ToolCallReady(it))
        }
        emit(AiStreamEvent.Completed(response))
    }

    private fun toolResponse(prompt: String, request: AiRequest): AiResponse {
        val command = prompt.removePrefix(TOOL_TRIGGER).trim()
        val separator = command.indexOf(' ')
        if (separator <= 0 || separator == command.lastIndex) {
            throw AiProviderException(
                ProviderFailureKind.INVALID_CONFIGURATION,
                "Use 'mock:tool <skill-id> <JSON object>' to request a mock tool call."
            )
        }

        val name = command.substring(0, separator)
        if (request.tools.none { it.name == name }) {
            throw AiProviderException(
                ProviderFailureKind.INVALID_CONFIGURATION,
                "Mock tool '$name' was not included in the request."
            )
        }

        val arguments = try {
            Json.parseToJsonElement(command.substring(separator + 1)) as? JsonObject
        } catch (exception: SerializationException) {
            throw AiProviderException(
                ProviderFailureKind.INVALID_CONFIGURATION,
                "Mock tool arguments must be a JSON object.",
                exception
            )
        } ?: throw AiProviderException(
            ProviderFailureKind.INVALID_CONFIGURATION,
            "Mock tool arguments must be a JSON object."
        )

        return AiResponse(
            message = ChatMessage(
                role = MessageRole.ASSISTANT,
                toolCalls = listOf(ToolCall("mock-call-1", name, arguments))
            ),
            finishReason = "tool_calls"
        )
    }

    companion object {
        const val ID = "mock"
        const val ERROR_TRIGGER = "mock:error"
        const val TOOL_TRIGGER = "mock:tool"
        private const val DEFAULT_CHUNK_SIZE = 8
    }
}
