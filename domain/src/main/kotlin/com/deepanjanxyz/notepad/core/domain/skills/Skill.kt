package com.deepanjanxyz.notepad.core.domain.skills

import com.deepanjanxyz.notepad.core.domain.ai.ToolCall
import com.deepanjanxyz.notepad.core.domain.ai.ToolDefinition
import kotlinx.serialization.json.JsonObject

enum class SkillPermission {
    READ_NOTES,
    CREATE_NOTE,
    EDIT_NOTE,
    SEARCH_NOTES,
    SET_REMINDER,
    READ_MEMORY,
    WRITE_MEMORY
}

data class SkillDefinition(
    val id: String,
    val description: String,
    val inputSchema: JsonObject,
    val outputSchema: JsonObject,
    val requiredPermissions: Set<SkillPermission>,
    val requiresConfirmation: Boolean
) {
    init {
        require(id.matches(Regex("[a-z][a-z0-9_]{0,63}"))) {
            "Skill IDs must be lowercase identifiers."
        }
        require(description.isNotBlank()) { "A skill description is required." }
    }

    fun asToolDefinition(): ToolDefinition =
        ToolDefinition(id, description, inputSchema)
}

data class SkillResult(
    val skillId: String,
    val output: JsonObject? = null,
    val error: String? = null
) {
    init {
        require((output == null) xor (error == null)) {
            "A skill result must contain exactly one of output or error."
        }
    }
}

interface SkillHandler {
    val definition: SkillDefinition

    suspend fun execute(input: JsonObject): JsonObject
}

interface SkillAuthorization {
    suspend fun isAuthorized(
        skill: SkillDefinition,
        permissions: Set<SkillPermission>
    ): Boolean

    suspend fun confirm(skill: SkillDefinition, input: JsonObject): Boolean
}

class SkillRegistry(handlers: List<SkillHandler>) {
    private val byId = handlers.associateBy { it.definition.id }

    init {
        require(byId.size == handlers.size) { "Skill IDs must be unique." }
    }

    fun get(id: String): SkillHandler? = byId[id]

    fun definitions(): List<SkillDefinition> = byId.values.map(SkillHandler::definition)
}

class SkillDispatcher(
    private val registry: SkillRegistry,
    private val authorization: SkillAuthorization
) {
    suspend fun execute(call: ToolCall): SkillResult {
        val handler = registry.get(call.name)
            ?: return SkillResult(call.name, error = "Skill is not available.")
        val definition = handler.definition
        val inputErrors = JsonSchemaValidator.validate(call.arguments, definition.inputSchema)
        if (inputErrors.isNotEmpty()) {
            return SkillResult(call.name, error = inputErrors.joinToString("; "))
        }
        if (!authorization.isAuthorized(definition, definition.requiredPermissions)) {
            return SkillResult(call.name, error = "Required permission was not granted.")
        }
        if (definition.requiresConfirmation && !authorization.confirm(definition, call.arguments)) {
            return SkillResult(call.name, error = "The user declined this operation.")
        }

        val output = handler.execute(call.arguments)
        val outputErrors = JsonSchemaValidator.validate(output, definition.outputSchema)
        if (outputErrors.isNotEmpty()) {
            throw IllegalStateException(
                "Skill ${definition.id} returned an invalid result: ${outputErrors.joinToString("; ")}"
            )
        }
        return SkillResult(call.name, output = output)
    }
}
