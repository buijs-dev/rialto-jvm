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
import java.util.IdentityHashMap

/**
 * A schema in an OpenAPI, AsyncAPI or JSON Schema document, as a mapping side (M2.8): its properties and the ones
 * it requires, and for the schema of a property its types, its `enum` and whether it admits null.
 *
 * A value matches every schema that applies to it, and so they are read together, in no order: the schema itself,
 * each schema in its `allOf`, and the schema its `$ref` points at, and so on down. In a [dialect] where the keywords
 * next to a `$ref` do not count (draft-07, OpenAPI 3.0), a schema with a `$ref` is the schema it points at. A property
 * that several of them declare has all those declarations as its schema: `{type: string}` in one and `{enum: [a]}`
 * in another is a string that is `a`, whichever comes first.
 *
 * An `anyOf` or `oneOf` of one schema and `{type: null}` is the form of a nullable reference: that one schema applies
 * to a value that is not null. Any other `anyOf` or `oneOf`, and `not`, `if`, `then` and `else`, add nothing: a
 * value need not match them. Only `$ref`s within the document are followed (K1.12); the format checks rejected any
 * other a mapping reaches.
 *
 * @param schemas the schemas a value matches, each with what it leads to
 */
internal class ExternalSchema(
    private val document: LocatedDocument,
    private val dialect: SchemaDialect,
    schemas: List<JsonNode>,
) {
    /** One schema that applies: [guarded] when only to a value that is not null, behind a nullable reference. */
    private class Applied(
        val node: JsonNode,
        val guarded: Boolean,
    )

    /** Every schema that applies, each once for a value that may be null and once for one that is not. */
    private val applied: List<Applied> =
        buildList {
            val seen = mapOf(false to IdentityHashMap<JsonNode, Unit>(), true to IdentityHashMap())
            schemas.forEach { apply(it, guarded = false, seen = seen) }
        }

    /** The properties by name, each with every declaration of it as its schema. */
    val properties: Map<String, ExternalSchema> by lazy {
        val declared = linkedMapOf<String, MutableList<JsonNode>>()
        nodes.forEach { node ->
            node.path(PROPERTIES).properties().forEach { (name, schema) ->
                declared.getOrPut(name, ::mutableListOf).add(schema)
            }
        }

        declared.mapValues { (_, declarations) -> ExternalSchema(document, dialect, declarations) }
    }

    /** The names of the properties it requires. */
    val required: Set<String> =
        nodes
            .flatMap { it.path(REQUIRED).values() }
            .filter { it.isString }
            .map { it.asString() }
            .toSet()

    /**
     * The JSON types a value that is not null may have: those every `type` among the schemas admits. Null when none
     * declares a `type`.
     */
    val types: Set<String>? =
        nodes
            .filter { it.has(TYPE) }
            .map(::typesIn)
            .reduceOrNull(Set<String>::intersect)
            ?.minus(NULL)

    /** The values every `enum` among the schemas lists, in the order of the first; null when none declares one. */
    val enum: List<JsonNode>? =
        nodes
            .map { it.path(ENUM) }
            .filter { it.isArray }
            .map { it.values().toList() }
            .reduceOrNull { all, next -> all.filter(next::contains) }

    /**
     * Whether it admits null: a schema says so, through `nullable: true` (OpenAPI 3.0), a `type` that lists `null`,
     * or the form of a nullable reference, and no other schema that applies to null has a `type` without it.
     */
    val nullable: Boolean
        get() {
            val open = applied.filterNot { it.guarded }.map { it.node }
            val admitted = open.any { declaresNull(it) || nonNull(it) != null }
            return admitted && open.none { it.has(TYPE) && !declaresNull(it) }
        }

    private val nodes: List<JsonNode>
        get() = applied.map { it.node }

    /** [node] and every schema it leads to, each once per [guarded], so a `$ref` that goes round ends. */
    private fun MutableList<Applied>.apply(
        node: JsonNode,
        guarded: Boolean,
        seen: Map<Boolean, IdentityHashMap<JsonNode, Unit>>,
    ) {
        if (seen.getValue(guarded).put(node, Unit) != null) {
            return
        }

        val target = referenced(node)
        if (target != null) {
            apply(target, guarded, seen)
            if (!dialect.refSiblingsCount) {
                return
            }
        }

        add(Applied(node, guarded))
        node.path(ALL_OF).values().forEach { apply(it, guarded, seen) }
        nonNull(node)?.let { apply(it, guarded = true, seen = seen) }
    }

    /** The schema the `$ref` of [node] points at, or null without one. */
    private fun referenced(node: JsonNode): JsonNode? =
        node
            .get(SchemaRefs.REF)
            ?.asString("")
            ?.let(SchemaRefs::target)
            ?.let(document::at)

    /** The one schema of an `anyOf` or `oneOf` of it and `{type: null}`, or null when [node] is not of that form. */
    private fun nonNull(node: JsonNode): JsonNode? =
        listOf(ANY_OF, ONE_OF).firstNotNullOfOrNull { keyword ->
            val alternatives = node.path(keyword).values().toList()
            alternatives.singleOrNull { it.path(TYPE).asString("") != NULL }?.takeIf { alternatives.size == 2 }
        }

    /** Whether [node] itself says that it admits null. */
    private fun declaresNull(node: JsonNode): Boolean = node.path(NULLABLE).asBoolean(false) || NULL in typesIn(node)

    /** The schema at the dotted [path] of property names, or null when a name is missing. */
    fun at(path: String): ExternalSchema? {
        var schema = this
        path.split('.').forEach { name -> schema = schema.properties[name] ?: return null }
        return schema
    }

    /** The discriminator values of a union schema, the keys of each `discriminator.mapping`; null without one. */
    fun discriminatorValues(): Set<String>? {
        val mappings = nodes.map { it.path(DISCRIMINATOR).path(MAPPING) }.filter { it.isObject }
        return mappings.flatMap { it.propertyNames() }.toSet().takeIf { mappings.isNotEmpty() }
    }

    /** The JSON types the `type` of [schema] itself admits: a string or a list of them. */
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
        private const val ENUM = "enum"
        private const val NULL = "null"
        private const val DISCRIMINATOR = "discriminator"
        private const val MAPPING = "mapping"
        private const val NULLABLE = "nullable"
    }
}
