package com.deepanjanxyz.notepad.core.providers

import com.deepanjanxyz.notepad.core.domain.ai.AiProviderException
import com.deepanjanxyz.notepad.core.domain.ai.AiRequest
import com.deepanjanxyz.notepad.core.domain.ai.AiStreamEvent
import com.deepanjanxyz.notepad.core.domain.ai.ChatMessage
import com.deepanjanxyz.notepad.core.domain.ai.MessageRole
import com.deepanjanxyz.notepad.core.domain.ai.ProviderConfiguration
import com.deepanjanxyz.notepad.core.domain.ai.ToolDefinition
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MockAiProviderTest {
    private val provider = MockAiProvider(chunkSize = 4)
    private val config = ProviderConfiguration(MockAiProvider.ID, "local")

    @Test
    fun returnsDeterministicTextWithoutCredentials() = runBlocking {
        val response = provider.complete(
            config,
            apiKey = null,
            request = request("hello")
        )

        assertEquals("Mock response: hello", response.message.content)
    }

    @Test
    fun simulatesToolCallsAndToolResultTurns() = runBlocking {
        val tool = ToolDefinition(
            name = "create_note",
            description = "Create a note.",
            inputSchema = Json.parseToJsonElement("""{"type":"object"}""").jsonObject
        )
        val toolResponse = provider.complete(
            config,
            apiKey = null,
            request = request("""mock:tool create_note {"title":"Trip"}""", listOf(tool))
        )
        val call = toolResponse.message.toolCalls.single()

        assertEquals("create_note", call.name)
        assertEquals("Trip", call.arguments["title"]?.toString()?.trim('"'))

        val followUp = provider.complete(
            config,
            apiKey = null,
            request = AiRequest(
                listOf(
                    ChatMessage(MessageRole.USER, "Create a note."),
                    toolResponse.message,
                    ChatMessage(MessageRole.TOOL, "created note", toolCallId = call.id)
                )
            )
        )
        assertEquals("Mock received tool result: created note", followUp.message.content)
    }

    @Test
    fun usesTheLatestUserTurnInAConversation() = runBlocking {
        val response = provider.complete(
            config,
            apiKey = null,
            request = AiRequest(
                listOf(
                    ChatMessage(MessageRole.USER, "first"),
                    ChatMessage(MessageRole.ASSISTANT, "Mock response: first"),
                    ChatMessage(MessageRole.USER, "second")
                )
            )
        )

        assertEquals("Mock response: second", response.message.content)
    }

    @Test
    fun streamsTextInChunksAndCompletes() = runBlocking {
        val events = provider.stream(config, null, request("hello")).toList()

        assertEquals("Mock response: hello", events.filterIsInstance<AiStreamEvent.TextDelta>()
            .joinToString("") { it.text })
        assertTrue(events.last() is AiStreamEvent.Completed)
    }

    @Test
    fun explicitErrorAndUnavailableToolFailClearly() = runBlocking {
        val error = org.junit.Assert.assertThrows(AiProviderException::class.java) {
            runBlocking { provider.complete(config, null, request(MockAiProvider.ERROR_TRIGGER)) }
        }
        assertEquals("Mock provider error.", error.message)

        val missingTool = org.junit.Assert.assertThrows(AiProviderException::class.java) {
            runBlocking {
                provider.complete(
                    config,
                    null,
                    request("""mock:tool create_note {"title":"Trip"}""")
                )
            }
        }
        assertTrue(missingTool.message.orEmpty().contains("not included"))
    }

    private fun request(
        prompt: String,
        tools: List<ToolDefinition> = emptyList()
    ) = AiRequest(
        messages = listOf(ChatMessage(MessageRole.USER, prompt)),
        tools = tools
    )
}
