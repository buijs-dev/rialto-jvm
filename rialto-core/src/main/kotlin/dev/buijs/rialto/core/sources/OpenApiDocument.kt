/**
 * Copyright (c) 2021 - 2026 Buijs Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package dev.buijs.rialto.core.sources

import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.sources.api.OpenApiOperation
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.sources.api.SchemaDialect
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.utilities.orBug
import tools.jackson.databind.JsonNode

/**
 * Reads the parameters and the responses of the operations in an OpenAPI document.
 *
 * A `$ref` to a shared parameter or response is followed. The checks of the format have rejected a `$ref` that points
 * at nothing or outside the document. An element that is not written as OpenAPI asks, such as a parameter without a
 * name, is left out.
 */
internal class OpenApiDocument(
    private val document: LocatedDocument,
    private val dialect: SchemaDialect,
) {
    /**
     * A path or query parameter of an operation.
     *
     * @property schema the schema of its value, or of its JSON `content`. It is null when it has neither, such as a
     *   parameter whose content is plain text.
     */
    class Parameter(
        val name: String,
        val inPath: Boolean,
        val schema: Schema?,
    )

    /**
     * Returns the path and query parameters of [operation], including the ones its path item declares.
     *
     * A parameter of the operation replaces the one of the path item with the same name and place.
     */
    fun parametersOf(operation: OpenApiOperation): List<Parameter> {
        val own = parametersAt(JsonPointer.of(PATHS, operation.path, operation.method))
        val shared = parametersAt(JsonPointer.of(PATHS, operation.path))
        return (shared + own)
            .associateBy { it.name to it.inPath }
            .values
            .toList()
    }

    private fun parametersAt(pointer: String): List<Parameter> =
        document
            .at(pointer)
            .orBug("The document has no element at '$pointer'")
            .path(PARAMETERS)
            .values()
            .map(::followed)
            .filter { it.path(NAME).isString && it.path(IN).asString("") in PLACES }
            .map {
                Parameter(
                    name = it.path(NAME).asString(),
                    inPath = it.path(IN).asString() == PATH,
                    schema = schemaOf(it) ?: jsonSchemasOf(it).filterNotNull().firstOrNull(),
                )
            }

    /**
     * Returns, for each success response of [operation], the schemas of its JSON bodies.
     *
     * A response without a JSON body, such as a `204`, has none. The schema is null for a JSON body that declares none.
     */
    fun successResponsesOf(operation: OpenApiOperation): List<List<Schema?>> =
        document
            .at(JsonPointer.of(PATHS, operation.path, operation.method, RESPONSES))
            ?.properties()
            .orEmpty()
            .filter { (status, _) -> status.startsWith(SUCCESS) }
            .map { (_, response) -> jsonSchemasOf(followed(response)) }

    /**
     * Returns the schema of each JSON media type in the `content` of [node], a parameter or a response.
     *
     * The schema is null for a media type that declares none.
     */
    private fun jsonSchemasOf(node: JsonNode): List<Schema?> =
        node
            .path(CONTENT)
            .properties()
            .filter { (mediaType, _) -> isJson(mediaType) }
            .map { (_, content) -> schemaOf(content) }

    /** Returns the `schema` of [node], or null when it has none. */
    private fun schemaOf(node: JsonNode): Schema? =
        node.path(SCHEMA).takeIf { it.isObject }?.let { Schema(document, dialect, listOf(it)) }

    /** Returns [node], or what its `$ref` leads to. A `$ref` that goes round in a circle leads to nothing. */
    private fun followed(node: JsonNode): JsonNode {
        val seen = mutableSetOf<String>()
        var current = node
        while (current.path(SchemaRefs.REF).isString) {
            val reference = current.path(SchemaRefs.REF).asString()
            if (!seen.add(reference)) {
                return document.root.path(NOTHING)
            }

            val target = SchemaRefs.target(reference).orBug("'$reference' points outside the document")
            current = document.at(target).orBug("'$reference' points at nothing")
        }

        return current
    }

    private companion object {
        const val PATHS = "paths"
        const val PARAMETERS = "parameters"
        const val RESPONSES = "responses"
        const val CONTENT = "content"
        const val SCHEMA = "schema"
        const val NAME = "name"
        const val IN = "in"
        const val PATH = "path"

        /** Every status of a successful response, including `2XX`. */
        const val SUCCESS = "2"

        /** A key that no OpenAPI document has. */
        const val NOTHING = ""
        val PLACES = setOf(PATH, "query")

        /** Returns whether [mediaType] is JSON: `application/json`, or a type that ends in `+json`. */
        fun isJson(mediaType: String): Boolean {
            val essence = mediaType.substringBefore(';').trim().lowercase()
            return essence == "application/json" || essence.endsWith("+json")
        }
    }
}
