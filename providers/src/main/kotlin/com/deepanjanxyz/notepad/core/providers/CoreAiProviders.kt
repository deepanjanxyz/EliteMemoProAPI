package com.deepanjanxyz.notepad.core.providers

import com.deepanjanxyz.notepad.core.domain.ai.AiProviderRegistry

fun createAiProviderRegistry(): AiProviderRegistry {
    val client = KtorClientFactory.create()
    return AiProviderRegistry(
        listOf(
            MockAiProvider(),
            OpenAiProvider(client),
            AnthropicProvider(client)
        )
    )
}
