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

package dev.buijs.rialto.core.validation.mapping

import dev.buijs.rialto.core.document.LocatedDocument
import dev.buijs.rialto.core.sources.SchemaDialect
import dev.buijs.rialto.core.sources.SchemaRefs
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import java.util.IdentityHashMap

/**
 * A schema in an OpenAPI, AsyncAPI or JSON Schema document, as a mapping side (M2.8): its properties and the ones
 * it requires.
 *
 * These include those of each schema in its `allOf` and of the schema its `$ref` points at, and so on down. In a
 * [dialect] where the keywords next to a `$ref` do not count (draft-07, OpenAPI 3.0), a schema with a `$ref` is the
 * schema it points at. `anyOf`, `oneOf`, `not`, `if`, `then` and `else` add nothing: a value need not match them.
 * Only `$ref`s within the document are followed (K1.12); the format checks rejected any other a mapping reaches.
 */
internal class ExternalSchema(
    private val document: LocatedDocument,
    private val dialect: SchemaDialect,
    private val schema: JsonNode,
) {
    /** The properties by name, with the schema of each. */
    val properties: Map<String, JsonNode>

    /** The names of the properties it requires. */
    val required: Set<String>

    init {
        val properties = mutableMapOf<String, JsonNode>()
        val required = mutableSetOf<String>()
        collect(schema, properties, required, IdentityHashMap())
        this.properties = properties
        this.required = required
    }

    private fun collect(
        node: JsonNode,
        properties: MutableMap<String, JsonNode>,
        required: MutableSet<String>,
        visited: IdentityHashMap<JsonNode, Unit>,
    ) {
        if (visited.put(node, Unit) != null) {
            return
        }

        val target = referenced(node)
        if (target != null) {
            collect(target, properties, required, visited)
            if (!dialect.refSiblingsCount) {
                return
            }
        }

        node.path(PROPERTIES).properties().forEach { (name, property) -> properties.putIfAbsent(name, property) }
        node
            .path(REQUIRED)
            .values()
            .filter { it.isString }
            .forEach { required += it.asString() }
        node.path(ALL_OF).values().forEach { collect(it, properties, required, visited) }
    }

    /** The schema the `$ref` of [node] points at, or null without one. */
    private fun referenced(node: JsonNode): JsonNode? =
        node
            .get(SchemaRefs.REF)
            ?.asString("")
            ?.let(SchemaRefs::target)
            ?.let(document::at)

    /**
     * The schema [node] stands for: through its `$ref`, and through an `anyOf` or `oneOf` of one schema and
     * `{type: null}`, the form of a nullable reference. Where the keywords next to a `$ref` count (2019-09 on),
     * they apply on top of the schema it points at, so `{$ref: Code, enum: [a]}` is a `Code` with only `a`.
     */
    fun resolve(node: JsonNode): JsonNode = chain(node).last()

    /**
     * Whether [node] admits null: through `nullable: true` (OpenAPI 3.0), a `type` that lists `null`, or an `anyOf`
     * or `oneOf` with `{type: null}`, anywhere on the way to the schema it stands for.
     */
    fun nullable(node: JsonNode): Boolean =
        chain(node).any { step ->
            val declared = step.path(NULLABLE).asBoolean(false) || NULL in typesIn(step)
            declared || nonNull(step) != null
        }

    /** [node] and each schema it stands for in turn, ending at the one that has neither `$ref` nor nullable form. */
    private fun chain(node: JsonNode): List<JsonNode> {
        val steps = mutableListOf(node)
        val seen = IdentityHashMap<JsonNode, Unit>()
        while (true) {
            val current = steps.last()
            val target = referenced(current)
            val next =
                if (target == null) {
                    nonNull(current)
                } else {
                    withSiblings(target, current).takeIf { seen.put(target, Unit) == null }
                }

            steps.add(next ?: return steps)
        }
    }

    /** The one schema of an `anyOf` or `oneOf` of it and `{type: null}`, or null when [node] is not of that form. */
    private fun nonNull(node: JsonNode): JsonNode? =
        listOf(ANY_OF, ONE_OF).firstNotNullOfOrNull { keyword ->
            val alternatives = node.path(keyword).values().toList()
            alternatives.singleOrNull { it.path(TYPE).asString("") != NULL }?.takeIf { alternatives.size == 2 }
        }

    /**
     * [target] with the keywords next to the `$ref` of [node] on top, in a dialect where those count. A boolean
     * schema has no keywords to put them on: it stays as it is.
     */
    private fun withSiblings(
        target: JsonNode,
        node: JsonNode,
    ): JsonNode {
        val siblings = node.properties().filter { it.key != SchemaRefs.REF }
        val plain = !dialect.refSiblingsCount || siblings.isEmpty()
        if (plain || target !is ObjectNode) {
            return target
        }

        return target.deepCopy().apply { siblings.forEach { (key, value) -> set(key, value) } }
    }

    /**
     * The schema at the dotted [path] of property names, each resolved through `$ref`, or null when a name is missing.
     */
    fun at(path: String): JsonNode? {
        var schema: ExternalSchema = this
        var found: JsonNode? = null
        path.split('.').forEach { name ->
            found = schema.properties[name]?.let(schema::resolve) ?: return null
            schema = ExternalSchema(document, dialect, found!!)
        }

        return found
    }

    /** The discriminator values of a union schema, the keys of `discriminator.mapping`; null without them. */
    fun discriminatorValues(): Set<String>? {
        val mapping = resolve(schema).path(DISCRIMINATOR).path(MAPPING)
        return mapping.propertyNames().toSet().takeIf { mapping.isObject }
    }

    /** The JSON types [node] admits, from the `type` of the schema it stands for: a string or a list of them. */
    fun typesOf(node: JsonNode): Set<String> = typesIn(resolve(node))

    /** The JSON types the `type` of [schema] itself admits. */
    private fun typesIn(schema: JsonNode): Set<String> {
        val type = schema.path(TYPE)
        return if (type.isArray) type.values().map { it.asString("") }.toSet() else setOf(type.asString(""))
    }

    companion object {
        private const val PROPERTIES = "properties"
        private const val REQUIRED = "required"
        private const val ALL_OF = "allOf"
        private const val ANY_OF = "anyOf"
        private const val ONE_OF = "oneOf"
        private const val TYPE = "type"
        private const val NULL = "null"
        private const val DISCRIMINATOR = "discriminator"
        private const val MAPPING = "mapping"
        private const val NULLABLE = "nullable"
    }
}
