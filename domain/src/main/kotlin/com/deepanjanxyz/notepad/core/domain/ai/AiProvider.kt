package com.deepanjanxyz.notepad.core.domain.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

interface AiProvider {
    val descriptor: ProviderDescriptor

    suspend fun complete(
        configuration: ProviderConfiguration,
        apiKey: String?,
        request: AiRequest
    ): AiResponse

    fun stream(
        configuration: ProviderConfiguration,
        apiKey: String?,
        request: AiRequest
    ): Flow<AiStreamEvent> = flow {
        val response = complete(configuration, apiKey, request)
        if (response.message.content.isNotEmpty()) {
            emit(AiStreamEvent.TextDelta(response.message.content))
        }
        response.message.toolCalls.forEach { emit(AiStreamEvent.ToolCallReady(it)) }
        emit(AiStreamEvent.Completed(response))
    }
}

class AiProviderRegistry(providers: List<AiProvider>) {
    private val byId = providers.associateBy { it.descriptor.id }

    init {
        require(byId.size == providers.size) { "Provider IDs must be unique." }
    }

    fun get(providerId: String): AiProvider =
        byId[providerId] ?: throw AiProviderException(
            ProviderFailureKind.INVALID_CONFIGURATION,
            "Unknown AI provider: $providerId"
        )

    fun all(): List<ProviderDescriptor> = byId.values.map(AiProvider::descriptor)
}
