package com.deepanjanxyz.notepad.core.domain.skills

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

object JsonSchemaValidator {
    fun validate(value: JsonObject, schema: JsonObject): List<String> {
        val errors = mutableListOf<String>()
        validateObject(value, schema, "$", errors)
        return errors
    }

    private fun validateObject(
        value: JsonObject,
        schema: JsonObject,
        path: String,
        errors: MutableList<String>
    ) {
        if ((schema["type"] as? JsonPrimitive)?.contentOrNull != "object") {
            errors += "$path schema must describe an object."
            return
        }

        val properties = schema["properties"]?.jsonObject.orEmpty()
        val required = schema["required"] as? JsonArray ?: JsonArray(emptyList())
        required.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.forEach { name ->
            if (name !in value) errors += "$path.$name is required."
        }

        if (schema["additionalProperties"] == JsonPrimitive(false)) {
            (value.keys - properties.keys).forEach { name ->
                errors += "$path.$name is not allowed."
            }
        }

        value.forEach { (name, childValue) ->
            val childSchema = properties[name] as? JsonObject ?: return@forEach
            validateValue(childValue, childSchema, "$path.$name", errors)
        }
    }

    private fun validateValue(
        value: JsonElement,
        schema: JsonObject,
        path: String,
        errors: MutableList<String>
    ) {
        val expected = (schema["type"] as? JsonPrimitive)?.contentOrNull
        val primitive = value as? JsonPrimitive
        val isValid = when (expected) {
            "string" -> primitive?.isString == true
            "integer" -> primitive?.intOrNull != null
            "number" -> primitive?.doubleOrNull != null
            "boolean" -> primitive?.booleanOrNull != null
            "object" -> value is JsonObject
            "array" -> value is JsonArray
            "null" -> value === JsonNull
            null -> true
            else -> false
        }
        if (!isValid) {
            errors += "$path must be $expected."
            return
        }

        if (expected == "object" && value is JsonObject) {
            validateObject(value, schema, path, errors)
        }
    }
}
