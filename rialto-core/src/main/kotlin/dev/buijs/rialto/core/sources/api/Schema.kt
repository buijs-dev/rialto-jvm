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

package dev.buijs.rialto.core.sources.api

import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.sources.SchemaRefs
import dev.buijs.rialto.core.sources.api.Schema.Companion.ANNOTATIONS
import dev.buijs.rialto.core.utilities.JsonPointer
import tools.jackson.databind.JsonNode
import java.util.IdentityHashMap

/**
 * A schema in an OpenAPI, AsyncAPI or JSON Schema document, read as one side of a mapping (M2.8).
 *
 * It gives the properties of a value and which of them are required. For the value of a property it gives the types,
 * the `enum` and whether null is allowed. Generators such as Fabrio use this class too, so that they see what the
 * checks see.
 *
 * **Schemas that apply.** A value has to match several schemas at once. These are the schema itself, the schemas in its
 * `allOf`, the schema its `$ref` points at, and everything those lead to. They are read together, and their order does
 * not matter.
 *
 * **Properties.** When several of these schemas declare a property, all the declarations apply to it. For example:
 * `{type: string}` in one and `{enum: [a]}` in another give a string that is always `a`.
 *
 * **References.** Only a `$ref` within the document is followed (K1.12). The format checks have rejected any other
 * `$ref` that a mapping reaches. In a [dialect] such as draft-07, a schema with a `$ref` is only the schema it points
 * at, without the keywords next to it.
 *
 * **Nullable references.** A reference that also allows null has one of two forms. The schema it refers to then applies
 * only to a value that is not null.
 * - An `anyOf` or `oneOf` of exactly one schema and `{type: null}`.
 * - An `allOf` of exactly one schema next to `nullable: true`, as in OpenAPI 3.0.
 *
 * **The type null.** In YAML, `type: null` without quotes is the value null and not a text. It is read as the type
 * `null` too, also in a list of types.
 *
 * **Ignored keywords.** Any other `anyOf` or `oneOf` adds nothing, because a value does not have to match each of its
 * schemas. The same goes for `not`, `if`, `then` and `else`.
 *
 * @param document the document that holds the schemas, and in which each `$ref` is looked up
 * @param dialect how the schemas are read, see [SchemaDialect.of]
 * @param schemas the schemas that a value matches. The schemas they lead to are found from here.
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

    /** The schemas this was made of, without the schemas they lead to. */
    private val own: List<JsonNode> = schemas

    /**
     * One schema that applies to a value.
     *
     * @property guarded whether it is behind a nullable reference, so that it applies only to a value that is not null
     */
    private class Applied(
        val node: JsonNode,
        val guarded: Boolean,
    )

    /** Every schema that applies, each at most once guarded and once not guarded. */
    private val applied: List<Applied> =
        buildList {
            val seen = mapOf(false to IdentityHashMap<JsonNode, Unit>(), true to IdentityHashMap())
            schemas.forEach { apply(it, guarded = false, seen = seen) }
        }

    /** The properties by name. The schema of a property combines all its declarations. */
    public val properties: Map<String, Schema> by lazy {
        val declared = linkedMapOf<String, MutableList<JsonNode>>()
        nodes.forEach { node ->
            node.path(PROPERTIES).properties().forEach { (name, schema) ->
                declared.getOrPut(name, ::mutableListOf).add(schema)
            }
        }

        declared.mapValues { (_, declarations) -> Schema(document, dialect, declarations) }
    }

    /** The names of the required properties. */
    public val required: Set<String> =
        nodes
            .flatMap { it.path(REQUIRED).values() }
            .filter { it.isString }
            .map { it.asString() }
            .toSet()

    /**
     * The JSON types of a value that is not null, or null when no schema declares a `type`.
     *
     * When several schemas declare a `type`, only the types that all of them admit remain. A `number` admits every
     * `integer`, so `number` in one and `integer` in another give `integer`.
     */
    public val types: Set<String>? =
        nodes
            .filter { it.has(TYPE) }
            .map(::typesIn)
            .reduceOrNull(::common)
            ?.minus(NULL)

    /** The `format` of each schema that declares one. */
    public val formats: Set<String> by lazy {
        nodes
            .map { it.path(FORMAT) }
            .filter { it.isString }
            .map { it.asString() }
            .toSet()
    }

    /**
     * The schema of the elements of an array, or null when no schema has an `items` that is an object.
     *
     * It combines the `items` of all schemas.
     */
    public val items: Schema? by lazy { nested(ITEMS) }

    /**
     * The schema of the values of a map, or null when no `additionalProperties` is an object.
     *
     * It combines the `additionalProperties` of all schemas. A boolean is ignored.
     */
    public val additionalProperties: Schema? by lazy { nested(ADDITIONAL_PROPERTIES) }

    /**
     * The values that every `enum` among the schemas lists, or null when no schema has an `enum`.
     *
     * The values are in the order of the first `enum`.
     */
    public val enum: List<JsonNode>? =
        nodes
            .map { it.path(ENUM) }
            .filter { it.isArray }
            .map { it.values().toList() }
            .reduceOrNull { all, next -> all.filter(next::contains) }

    /**
     * Whether the value may be null.
     *
     * At least one schema must allow null, and no other schema may exclude it with a `type` without `null`. Schemas
     * that apply only to a value that is not null are left out. A schema allows null in one of these ways:
     * - `nullable: true`, as in OpenAPI 3.0
     * - a `type` that lists `null`
     * - an `anyOf` or `oneOf` that is a nullable reference
     */
    public val nullable: Boolean
        get() = admitsNull(applied.filterNot { it.guarded }.map { it.node })

    /**
     * Every schema that applies, in the order they are reached.
     *
     * A schema comes before the schemas of its `allOf`. The schema that a `$ref` points at comes before the keywords
     * next to the `$ref`.
     *
     * The schema behind a nullable reference is included. A schema that is also reached in another way can appear
     * twice.
     */
    public val nodes: List<JsonNode>
        get() = applied.map { it.node }

    /**
     * Adds [node] and every schema it leads to.
     *
     * [seen] holds the schemas that were added already, separately for each [guarded]. A `$ref` that leads back to
     * itself therefore ends.
     */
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
        // The allOf of a nullable reference applies to a value that is not null only, so nonNull returns it below.
        if (!isNullableAllOf(node)) {
            node.path(ALL_OF).values().forEach { apply(it, guarded, seen) }
        }

        nonNull(node)?.let { apply(it, guarded = true, seen = seen) }
    }

    /** Returns the schema the `$ref` of [node] points at within the document, or null without one. */
    private fun referenced(node: JsonNode): JsonNode? =
        node
            .get(SchemaRefs.REF)
            ?.asString("")
            ?.let(SchemaRefs::target)
            ?.let(document::at)

    /**
     * Returns the schema to which [node] is a nullable reference, or null when [node] has another form (M2.8).
     *
     * There are two forms:
     * - an `anyOf` or `oneOf` of exactly one schema and `{type: null}`
     * - `nullable: true` next to an `allOf`, as OpenAPI 3.0 writes it ([isNullableAllOf])
     */
    private fun nonNull(node: JsonNode): JsonNode? =
        if (isNullableAllOf(node)) {
            node.path(ALL_OF).values().single()
        } else {
            listOf(ANY_OF, ONE_OF).firstNotNullOfOrNull { keyword ->
                val alternatives = node.path(keyword).values().toList()
                alternatives.singleOrNull { typeName(it.path(TYPE)) != NULL }?.takeIf { alternatives.size == 2 }
            }
        }

    /**
     * Returns whether [node] is a nullable reference as OpenAPI 3.0 writes it.
     *
     * That is `nullable: true` next to an `allOf` of exactly one schema. Apart from a `type`, any other keyword may
     * only annotate. A schema with more, such as `properties`, builds on the one in its `allOf`, as a variant does.
     */
    private fun isNullableAllOf(node: JsonNode): Boolean {
        val nullableOfOne = node.path(NULLABLE).asBoolean(false) && node.path(ALL_OF).size() == 1
        return nullableOfOne && node.propertyNames().all { it in NULLABLE_REFERENCE || annotates(it) }
    }

    /**
     * Returns whether one of the [unguarded] schemas allows null and none of them excludes it.
     *
     * The unguarded schemas are those that apply to null too.
     */
    private fun admitsNull(unguarded: List<JsonNode>): Boolean {
        val admitted = unguarded.any { declaresNull(it) || nonNull(it) != null }
        return admitted && unguarded.none { it.has(TYPE) && !declaresNull(it) }
    }

    /** Returns whether [node] itself says it admits null, through `nullable: true` or a `type` that lists `null`. */
    private fun declaresNull(node: JsonNode): Boolean = node.path(NULLABLE).asBoolean(false) || NULL in typesIn(node)

    /** Returns the schemas under [keyword] that are an object as one schema, or null when there are none. */
    private fun nested(keyword: String): Schema? =
        nodes
            .map { it.path(keyword) }
            .filter { it.isObject }
            .takeIf { it.isNotEmpty() }
            ?.let { Schema(document, dialect, it) }

    /** Returns whether [other] was made of the same nodes of the document, so that it is the same schema. */
    internal fun isSame(other: Schema): Boolean =
        own.size == other.own.size &&
            own.asSequence().zip(other.own.asSequence()).all { (node, theirs) -> node === theirs }

    /**
     * Returns whether this is the schema [other], or a reference to it (M3.13d).
     *
     * A reference is a `$ref`, a nullable reference, or an `allOf` with a `$ref` as its only schema. OpenAPI 3.0 uses
     * such an `allOf` to write a `description` next to a reference.
     */
    internal fun refersTo(other: Schema): Boolean {
        val reached = itself + named?.let { Schema(document, dialect, listOf(it.node)).itself }.orEmpty()
        return reached.any { node -> other.itself.any { it === node } }
    }

    /** Whether the types admit no value other than null. */
    internal val holdsOnlyNull: Boolean
        get() = types?.isEmpty() == true

    /**
     * Returns whether every value other than null is an object.
     *
     * A schema without a `type` qualifies when it is composed of objects: each alternative of its `oneOf` or `anyOf`
     * is then an object too.
     */
    internal fun holdsOnlyObjects(): Boolean {
        val seen = IdentityHashMap<JsonNode, Unit>()
        val open = ArrayDeque(listOf(this))
        while (open.isNotEmpty()) {
            val next = open.removeFirst()
            val alternatives = if (next.types == null) next.alternatives() else emptyList()
            if (alternatives.isEmpty() && next.types != setOf(OBJECT)) {
                return false
            }

            open +=
                alternatives
                    .filter { seen.put(it, Unit) == null }
                    .map { Schema(document, dialect, listOf(it)) }
        }

        return true
    }

    /** Returns the schemas in each `oneOf` and `anyOf` that applies, except `{type: null}`. */
    private fun alternatives(): List<JsonNode> =
        nodes
            .flatMap { it.path(ONE_OF).values() + it.path(ANY_OF).values() }
            .filter { typeName(it.path(TYPE)) != NULL }

    /** Returns the keys of every `discriminator.mapping`, or null when there is no such mapping. */
    internal fun discriminatorValues(): Set<String>? {
        val mappings = nodes.map { it.path(DISCRIMINATOR).path(MAPPING) }.filter { it.isObject }
        return mappings.flatMap { it.propertyNames() }.toSet().takeIf { mappings.isNotEmpty() }
    }

    /**
     * Returns the schema of the variant with discriminator [value], or null when there is none (M3.10).
     *
     * The `discriminator.mapping` names the schema, by a `$ref` or by its name. When it has no entry for [value], the
     * variant is the schema named [value] under `components/schemas`.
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
     * The schemas this was made of, and the schemas they refer to.
     *
     * A reference is a `$ref` or a nullable reference ([nonNull]). The schemas in any other `allOf` are not included,
     * because they are only inherited.
     */
    internal val itself: List<JsonNode> by lazy {
        val seen = IdentityHashMap<JsonNode, Unit>()
        own.flatMap { schema ->
            generateSequence(schema) { referenced(it) ?: nonNull(it) }
                .takeWhile { seen.put(it, Unit) == null }
                .toList()
        }
    }

    /** The property names of each `discriminator` that the schema declares [itself]. */
    internal val discriminators: Set<String> by lazy {
        itself
            .map { it.path(DISCRIMINATOR).path(PROPERTY_NAME) }
            .filter { it.isString }
            .map { it.asString() }
            .toSet()
    }

    /**
     * The variants that the schema names [itself] (M3.10).
     *
     * These are the schemas of its `discriminator.mapping`, and those that its `oneOf` and `anyOf` point at with a
     * `$ref`.
     */
    internal val variants: List<JsonNode> by lazy {
        val mapped =
            itself
                .flatMap {
                    it
                        .path(
                            DISCRIMINATOR,
                        ).path(MAPPING)
                        .propertyNames()
                }.mapNotNull { variant(it)?.node }
        val listed = itself.flatMap { it.path(ONE_OF).values() + it.path(ANY_OF).values() }.mapNotNull(::referenced)
        mapped + listed
    }

    /**
     * The schema that every declaration points at with a `$ref`, or null when they do not share one (M3.13).
     *
     * It is null when a declaration is inline, or when two declarations point at different schemas. A declaration that
     * only annotates the others does not count ([annotatesOnly]).
     *
     * The `$ref` may also be in a nullable reference, or be the only schema of an `allOf`. OpenAPI 3.0 uses such an
     * `allOf` to write `nullable` next to a reference.
     */
    public val named: At? by lazy {
        val targets = own.filterNot(::annotatesOnly).map(::pointedAt)
        targets.firstOrNull()?.takeIf { first -> targets.all { it?.node === first.node } }
    }

    /**
     * Returns whether [node] only annotates what the other schemas declare.
     *
     * Such a schema holds nothing but [ANNOTATIONS] and `x-` extensions. For example: a schema in an `allOf` declares
     * an inherited property again, only to add a `description`.
     */
    private fun annotatesOnly(node: JsonNode): Boolean = node.isObject && node.propertyNames().all(::annotates)

    private fun annotates(keyword: String): Boolean = keyword in ANNOTATIONS || keyword.startsWith(EXTENSION)

    private fun pointedAt(node: JsonNode): At? {
        val schema = nonNull(node) ?: node.path(ALL_OF).values().singleOrNull() ?: node
        return referenced(schema)?.let { At(schema.path(SchemaRefs.REF).asString(), it) }
    }

    /**
     * Whether the schema itself is a union.
     *
     * A union has a `discriminator.mapping`, directly or through a reference that [itself] follows. A schema that has
     * the mapping only through its `allOf` is not a union, but a variant of that union.
     */
    internal val union: Boolean
        get() = itself.any { it.path(DISCRIMINATOR).path(MAPPING).isObject }

    /** Returns the types that both [first] and [second] admit, where a `number` admits every `integer`. */
    private fun common(
        first: Set<String>,
        second: Set<String>,
    ): Set<String> {
        fun admits(
            types: Set<String>,
            type: String,
        ) = type in types || (type == INTEGER && NUMBER in types)

        return (first + second).filter { admits(first, it) && admits(second, it) }.toSet()
    }

    /**
     * Returns the JSON types that the `type` of [schema] lists.
     *
     * A `type` is a string or a list of strings. Without a `type`, the result holds only an empty string.
     */
    private fun typesIn(schema: JsonNode): Set<String> {
        val type = schema.path(TYPE)
        return if (type.isArray) type.values().map(::typeName).toSet() else setOf(typeName(type))
    }

    /**
     * Returns the JSON type that [type] names, or an empty string when it names none.
     *
     * The value null is the type `null`, because YAML reads `type: null` without quotes as that value.
     */
    private fun typeName(type: JsonNode): String = if (type.isNull) NULL else type.asString("")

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
        private const val OBJECT = "object"
        private const val INTEGER = "integer"
        private const val NUMBER = "number"
        private const val DISCRIMINATOR = "discriminator"
        private const val MAPPING = "mapping"
        private const val PROPERTY_NAME = "propertyName"
        private const val NULLABLE = "nullable"
        private const val COMPONENTS = "components"
        private const val SCHEMAS = "schemas"
        private const val EXTENSION = "x-"

        /** The keywords of a nullable reference as OpenAPI 3.0 writes it, next to those that only annotate. */
        private val NULLABLE_REFERENCE = setOf(NULLABLE, ALL_OF, TYPE)

        /** The keywords that describe a value without constraining it. */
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
