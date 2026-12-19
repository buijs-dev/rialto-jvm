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

package dev.buijs.rialto.core.api.sources

import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.sources.Schema.Companion.ANNOTATIONS
import dev.buijs.rialto.core.sources.SchemaRefs
import dev.buijs.rialto.core.utilities.JsonPointer
import tools.jackson.databind.JsonNode
import java.util.IdentityHashMap

/**
 * A schema in an OpenAPI, AsyncAPI or JSON Schema document, read as a mapping side (M2.8).
 *
 * It gives the properties and the ones it requires, and for the schema of a property its types, its `enum` and
 * whether it admits null. A value matches every schema that applies to it, so they are read together, in no order:
 * the schema itself, each schema in its `allOf`, the schema its `$ref` points at, and so on down. In a [dialect] where
 * the keywords next to a `$ref` do not count (draft-07, OpenAPI 3.0), a schema with a `$ref` is just the schema it
 * points at. A property that several of them declare has all those declarations as its schema: `{type: string}` in
 * one and `{enum: [a]}` in another is a string that is `a`, whichever comes first.
 *
 * An `anyOf` or `oneOf` of exactly one schema and `{type: null}` is the form of a nullable reference: that one schema
 * applies to a value that is not null. So is a schema with `nullable: true` and an `allOf` of exactly one schema, as
 * OpenAPI 3.0 writes a reference that admits null. Any other `anyOf` or `oneOf`, and `not`, `if`, `then` and `else`, add nothing,
 * since a value need not match them. Only `$ref`s within the document are followed (K1.12); the format checks
 * rejected any other that a mapping reaches.
 *
 * Generators read the schemas of a source through it too, so that they see what the checks see: Fabrio reads the wire
 * models of an OpenAPI document with it.
 *
 * @param document the document the schemas are in, which their `$ref`s point into
 * @param dialect how the schemas are read; see [SchemaDialect.of]
 * @param schemas the schemas a value matches; what each of them leads to is followed from here
 */
public class Schema(
    private val document: LocatedDocument,
    private val dialect: SchemaDialect,
    schemas: List<JsonNode>,
) {
    /** A schema of the document, and the [reference] that points at it, such as `#/components/schemas/Address`. */
    public class At(
        public val reference: String,
        public val node: JsonNode,
    )

    /** The schemas it was made of, before what they lead to is followed. */
    private val own: List<JsonNode> = schemas

    /** One schema that applies; [guarded] when it applies only to a non-null value, behind a nullable reference. */
    private class Applied(
        val node: JsonNode,
        val guarded: Boolean,
    )

    /** Every schema that applies, each at most once unguarded and once guarded. */
    private val applied: List<Applied> =
        buildList {
            val seen = mapOf(false to IdentityHashMap<JsonNode, Unit>(), true to IdentityHashMap())
            schemas.forEach { apply(it, guarded = false, seen = seen) }
        }

    /** The properties by name, each with every declaration of it together as its schema. */
    public val properties: Map<String, Schema> by lazy {
        val declared = linkedMapOf<String, MutableList<JsonNode>>()
        nodes.forEach { node ->
            node.path(PROPERTIES).properties().forEach { (name, schema) ->
                declared.getOrPut(name, ::mutableListOf).add(schema)
            }
        }

        declared.mapValues { (_, declarations) -> Schema(document, dialect, declarations) }
    }

    /** The names of the properties it requires. */
    public val required: Set<String> =
        nodes
            .flatMap { it.path(REQUIRED).values() }
            .filter { it.isString }
            .map { it.asString() }
            .toSet()

    /**
     * The JSON types a value that is not null may have, or null when no schema declares a `type`.
     *
     * These are the types that every `type` among the schemas admits, without `null`.
     */
    public val types: Set<String>? =
        nodes
            .filter { it.has(TYPE) }
            .map(::typesIn)
            .reduceOrNull(Set<String>::intersect)
            ?.minus(NULL)

    /** The `format` of each schema that declares one. */
    public val formats: Set<String> by lazy {
        nodes
            .map { it.path(FORMAT) }
            .filter { it.isString }
            .map { it.asString() }
            .toSet()
    }

    /** The schema of the elements of an array: every `items` among the schemas together; null when none declares one. */
    public val items: Schema? by lazy { nested(ITEMS) }

    /** The schema of the values of a map: every `additionalProperties` schema together; null when none declares one. */
    public val additionalProperties: Schema? by lazy { nested(ADDITIONAL_PROPERTIES) }

    /** The values every `enum` among the schemas lists, in the order of the first; null when none declares one. */
    public val enum: List<JsonNode>? =
        nodes
            .map { it.path(ENUM) }
            .filter { it.isArray }
            .map { it.values().toList() }
            .reduceOrNull { all, next -> all.filter(next::contains) }

    /**
     * Whether it admits null.
     *
     * It does when a schema says so, through `nullable: true` (OpenAPI 3.0), a `type` that lists `null` or the form of
     * a nullable reference, and no other schema that applies to null has a `type` without `null`.
     */
    public val nullable: Boolean
        get() {
            val unguarded = applied.filterNot { it.guarded }.map { it.node }
            val admitted = unguarded.any { declaresNull(it) || nonNull(it) != null }
            return admitted && unguarded.none { it.has(TYPE) && !declaresNull(it) }
        }

    /**
     * Every schema that applies, in the order they are reached: a schema before its `allOf`, the schema a `$ref` points
     * at before the keywords next to it. The schema behind a nullable reference is one of them.
     */
    public val nodes: List<JsonNode>
        get() = applied.map { it.node }

    /** Adds [node] and every schema it leads to, each once per [guarded], so a `$ref` that goes round ends. */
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
        // OpenAPI 3.0 writes a reference that admits null as `{nullable: true, allOf: [{$ref}]}`: as behind the form of a
        // nullable reference, the one schema of that allOf applies to a value that is not null only (M2.8).
        val nullableAllOf = guarded || isNullableAllOf(node)
        node.path(ALL_OF).values().forEach { apply(it, nullableAllOf, seen) }
        nonNull(node)?.let { apply(it, guarded = true, seen = seen) }
    }

    /** Returns the schema the `$ref` of [node] points at within the document, or null without one. */
    private fun referenced(node: JsonNode): JsonNode? =
        node
            .get(SchemaRefs.REF)
            ?.asString("")
            ?.let(SchemaRefs::target)
            ?.let(document::at)

    /** Returns the one schema of an `anyOf` or `oneOf` of it and `{type: null}`, or null when [node] is not so. */
    private fun nonNull(node: JsonNode): JsonNode? =
        listOf(ANY_OF, ONE_OF).firstNotNullOfOrNull { keyword ->
            val alternatives = node.path(keyword).values().toList()
            alternatives.singleOrNull { it.path(TYPE).asString("") != NULL }?.takeIf { alternatives.size == 2 }
        }

    /** Returns whether [node] has `nullable: true` and an `allOf` of exactly one schema, the OpenAPI 3.0 nullable reference. */
    private fun isNullableAllOf(node: JsonNode): Boolean =
        node.path(NULLABLE).asBoolean(false) && node.path(ALL_OF).size() == 1

    /** Returns whether [node] itself says it admits null, through `nullable: true` or a `type` that lists `null`. */
    private fun declaresNull(node: JsonNode): Boolean = node.path(NULLABLE).asBoolean(false) || NULL in typesIn(node)

    /** Returns every schema under [keyword] that is an object, together; null when none is. */
    private fun nested(keyword: String): Schema? =
        nodes
            .map { it.path(keyword) }
            .filter { it.isObject }
            .takeIf { it.isNotEmpty() }
            ?.let { Schema(document, dialect, it) }

    /** Returns the schema at the dotted [path] of property names, or null when a name is missing. */
    internal fun at(path: String): Schema? {
        var schema = this
        path.split('.').forEach { name -> schema = schema.properties[name] ?: return null }
        return schema
    }

    /** Returns the discriminator values: the keys of each `discriminator.mapping`, or null when there is none. */
    internal fun discriminatorValues(): Set<String>? {
        val mappings = nodes.map { it.path(DISCRIMINATOR).path(MAPPING) }.filter { it.isObject }
        return mappings.flatMap { it.propertyNames() }.toSet().takeIf { mappings.isNotEmpty() }
    }

    /**
     * Returns the variant of the discriminator [value] (M3.10): the schema its `discriminator.mapping` names, by a
     * `$ref` or by name, or without one the schema named [value] under `components/schemas`; null when there is none.
     */
    internal fun variant(value: String): At? {
        val named =
            nodes
                .map { it.path(DISCRIMINATOR).path(MAPPING).path(value) }
                .firstOrNull { it.isString }
                ?.asString() ?: value
        val reference = if (named.startsWith('#')) named else "#" + JsonPointer.of(COMPONENTS, SCHEMAS, named)
        return SchemaRefs
            .target(reference)
            ?.let(document::at)
            ?.let { At(reference, it) }
    }

    /**
     * The schema that each of its own schemas points at with a `$ref` (M3.13), or null when one of them is inline or
     * they point at different schemas.
     *
     * The `$ref` may also be the one schema of a nullable reference, or the only schema of an `allOf`, as OpenAPI 3.0
     * writes a reference with `nullable` next to it. A schema that only annotates the others ([annotatesOnly]) does not
     * count.
     */
    public val named: At? by lazy {
        val targets = own.filterNot(::annotatesOnly).map(::pointedAt)
        targets.firstOrNull()?.takeIf { first -> targets.all { it?.node === first.node } }
    }

    /**
     * Returns whether [node] only annotates what the other schemas declare, such as a property of an `allOf` that adds
     * a `description` to the one it inherits: it holds nothing but [ANNOTATIONS] and `x-` extensions.
     */
    private fun annotatesOnly(node: JsonNode): Boolean =
        node.isObject && node.propertyNames().all { it in ANNOTATIONS || it.startsWith(EXTENSION) }

    private fun pointedAt(node: JsonNode): At? {
        val schema = nonNull(node) ?: node.path(ALL_OF).values().singleOrNull() ?: node
        return referenced(schema)?.let { At(schema.path(SchemaRefs.REF).asString(), it) }
    }

    /**
     * Whether it is a union itself.
     *
     * It is when it has a `discriminator.mapping`, also behind a `$ref` or a nullable reference. A schema that has one
     * only through its `allOf` is not a union but a variant of that union.
     */
    internal val union: Boolean = schemas.any(::isUnion)

    private fun isUnion(schema: JsonNode): Boolean {
        val seen = IdentityHashMap<JsonNode, Unit>()
        return generateSequence(schema) { referenced(it) ?: nonNull(it) }
            .takeWhile { seen.put(it, Unit) == null }
            .any { it.path(DISCRIMINATOR).path(MAPPING).isObject }
    }

    /** Returns the JSON types the `type` of [schema] itself admits; `type` is a string or a list of them. */
    private fun typesIn(schema: JsonNode): Set<String> {
        val type = schema.path(TYPE)
        return if (type.isArray) type.values().map { it.asString("") }.toSet() else setOf(type.asString(""))
    }

    public companion object {
        private const val PROPERTIES = "properties"
        private const val REQUIRED = "required"
        private const val ALL_OF = "allOf"
        private const val ANY_OF = "anyOf"
        private const val ONE_OF = "oneOf"
        private const val TYPE = "type"
        private const val ENUM = "enum"
        private const val FORMAT = "format"
        private const val ITEMS = "items"
        private const val ADDITIONAL_PROPERTIES = "additionalProperties"
        private const val NULL = "null"
        private const val DISCRIMINATOR = "discriminator"
        private const val MAPPING = "mapping"
        private const val NULLABLE = "nullable"
        private const val COMPONENTS = "components"
        private const val SCHEMAS = "schemas"
        private const val EXTENSION = "x-"

        /** The keywords that describe a value without constraining it, so a schema of only these leads nowhere. */
        private val ANNOTATIONS =
            setOf(
                "title",
                "description",
                "default",
                "example",
                "examples",
                "deprecated",
                "readOnly",
                "writeOnly",
                $$"$comment",
                "externalDocs",
                "xml",
            )
    }
}
