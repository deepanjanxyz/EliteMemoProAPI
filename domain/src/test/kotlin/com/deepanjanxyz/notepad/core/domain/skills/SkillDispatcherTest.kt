package com.deepanjanxyz.notepad.core.domain.skills

import com.deepanjanxyz.notepad.core.domain.ai.ToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SkillDispatcherTest {
    private val schema = Json.parseToJsonElement(
        """{"type":"object","properties":{"title":{"type":"string"}},"required":["title"],"additionalProperties":false}"""
    ).jsonObject

    @Test
    fun validInputRunsOnlyAfterAuthorizationAndConfirmation() = runBlocking {
        var executed = false
        val handler = testHandler { executed = true }
        val authorization = TestAuthorization(authorized = true, confirmed = true)
        val dispatcher = SkillDispatcher(SkillRegistry(listOf(handler)), authorization)

        val result = dispatcher.execute(call("""{"title":"Trip"}"""))

        assertNull(result.error)
        assertNotNull(result.output)
        assertEquals(true, executed)
        assertEquals(1, authorization.confirmationCount)
    }

    @Test
    fun invalidInputIsRejectedBeforeOperation() = runBlocking {
        var executed = false
        val dispatcher = SkillDispatcher(
            SkillRegistry(listOf(testHandler { executed = true })),
            TestAuthorization(authorized = true, confirmed = true)
        )

        val result = dispatcher.execute(call("""{"title":4,"unknown":true}"""))

        assertNotNull(result.error)
        assertEquals(false, executed)
    }

    @Test
    fun missingPermissionPreventsExecutionAndConfirmation() = runBlocking {
        val authorization = TestAuthorization(authorized = false, confirmed = true)
        val dispatcher = SkillDispatcher(
            SkillRegistry(listOf(testHandler {})),
            authorization
        )

        val result = dispatcher.execute(call("""{"title":"Trip"}"""))

        assertEquals("Required permission was not granted.", result.error)
        assertEquals(0, authorization.confirmationCount)
    }

    @Test
    fun declinedConfirmationPreventsOperation() = runBlocking {
        var executed = false
        val dispatcher = SkillDispatcher(
            SkillRegistry(listOf(testHandler { executed = true })),
            TestAuthorization(authorized = true, confirmed = false)
        )

        val result = dispatcher.execute(call("""{"title":"Trip"}"""))

        assertEquals("The user declined this operation.", result.error)
        assertEquals(false, executed)
    }

    private fun call(arguments: String) = ToolCall(
        id = "tool-1",
        name = "create_note",
        arguments = Json.parseToJsonElement(arguments).jsonObject
    )

    private fun testHandler(onExecute: () -> Unit) = object : SkillHandler {
        override val definition = SkillDefinition(
            id = "create_note",
            description = "Create a note through an authorized application operation.",
            inputSchema = schema,
            outputSchema = schema,
            requiredPermissions = setOf(SkillPermission.CREATE_NOTE),
            requiresConfirmation = true
        )

        override suspend fun execute(input: JsonObject): JsonObject {
            onExecute()
            return input
        }
    }

    private class TestAuthorization(
        private val authorized: Boolean,
        private val confirmed: Boolean
    ) : SkillAuthorization {
        var confirmationCount = 0
            private set

        override suspend fun isAuthorized(
            skill: SkillDefinition,
            permissions: Set<SkillPermission>
        ): Boolean = authorized && permissions == skill.requiredPermissions

        override suspend fun confirm(skill: SkillDefinition, input: JsonObject): Boolean {
            confirmationCount += 1
            return confirmed
        }
    }
}
