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
package dev.buijs.rialto.core.profiles.mapping

import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.BINARY
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.BOOLEAN
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.BYTES
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.DATE
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.DECIMAL
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.DURATION
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.FLOAT64
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.INSTANT
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.INT32
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.INT64
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.LOCAL_DATE_TIME
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.LOCAL_TIME
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.OFFSET_DATE_TIME
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.PERIOD
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.STRING
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.UUID
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar.Companion.ZONED_DATE_TIME
import dev.buijs.rialto.core.sources.api.Schema

/** The JSON form of the values of one side of a pair (M3.13). */
internal sealed interface MappingJsonForm {
    /** Returns how a finding names this form. */
    fun describe(): String =
        when (this) {
            is Scalar -> name
            is ListOf -> "a list of ${element.describe()}"
            is MapOf -> "a map of ${value.describe()}"
            is OfSchema -> describeSchema(schema)
            is Enumerated -> "an enum"
            is Anything -> "any JSON value"
            is Reference -> "a reference to $entity, sent as ${identity.describe()} or as an object"
            is Composite -> "an object"
        }

    /** Any JSON value, which is the form of the contract scalar `json`. */
    data object Anything : MappingJsonForm

    /**
     * An enum of the contract, or a string schema with `enum`.
     *
     * The value is a string. This form corresponds to another enum, to a string and to any JSON value.
     * [MappingValueChecks] checks which members correspond (M3.5).
     */
    data object Enumerated : MappingJsonForm

    /**
     * A value object, entity, projection or union, which is sent as an object.
     *
     * The properties of the object are checked in its own mapping.
     */
    data object Composite : MappingJsonForm

    /** A reference to the [entity], sent as its [identity] or as the entity itself. */
    data class Reference(
        val entity: String,
        val identity: MappingJsonForm,
    ) : MappingJsonForm

    /**
     * A contract scalar with the given [name].
     *
     * The name of a `decimal(p,s)` is `decimal`.
     */
    data class Scalar(
        val name: String,
    ) : MappingJsonForm

    /** A list or set of contract values. */
    data class ListOf(
        val element: MappingJsonForm,
    ) : MappingJsonForm

    /** A map of contract values. */
    data class MapOf(
        val value: MappingJsonForm,
    ) : MappingJsonForm

    /**
     * A schema of an external document.
     *
     * A schema without a `type` corresponds to every form.
     */
    class OfSchema(
        val schema: Schema,
    ) : MappingJsonForm

    companion object {
        /**
         * Returns the form of [schema], which is [Enumerated] for a string schema with `enum`.
         *
         * A schema with `enum` and another type, such as `integer`, has the form of that type.
         */
        fun of(schema: Schema): MappingJsonForm =
            if (schema.enum != null && schema.types == setOf(STRING_TYPE)) Enumerated else OfSchema(schema)

        /** Returns whether the values of [first] and [second] correspond (M3.13). */
        fun correspond(
            first: MappingJsonForm,
            second: MappingJsonForm,
        ): Boolean =
            when {
                first is Reference -> correspond(first.identity, second) || correspond(Composite, second)
                second is Reference -> correspond(second, first)
                first is OfSchema && second is OfSchema -> schemasCorrespond(first.schema, second.schema)
                first is OfSchema -> contractCorrespondsToSchema(second, first.schema)
                second is OfSchema -> contractCorrespondsToSchema(first, second.schema)
                first is Anything || second is Anything -> true
                else -> contractFormsCorrespond(first, second)
            }

        /**
         * Returns whether [first] and [second] correspond when each reference is sent as its identity (M3.13).
         *
         * The values then need no mapping of their own. The result is false when neither form holds a reference, and
         * when an identity is a value object, which does need such a mapping.
         */
        fun byIdentity(
            first: MappingJsonForm,
            second: MappingJsonForm,
        ): Boolean {
            val firstAsIdentity = replaceReferencesWithIdentity(first)
            val secondAsIdentity = replaceReferencesWithIdentity(second)
            val hasReference = firstAsIdentity != first || secondAsIdentity != second
            val neitherIsComposite = !isComposite(firstAsIdentity) && !isComposite(secondAsIdentity)
            return hasReference && neitherIsComposite && correspond(firstAsIdentity, secondAsIdentity)
        }

        /** Returns whether the values of [form], or the content of its collection, are objects of a contract type. */
        private fun isComposite(form: MappingJsonForm): Boolean =
            when (form) {
                is ListOf -> isComposite(form.element)
                is MapOf -> isComposite(form.value)
                else -> form is Composite
            }

        /** Returns [form] with each reference it holds replaced by the form of its identity. */
        private fun replaceReferencesWithIdentity(form: MappingJsonForm): MappingJsonForm =
            when (form) {
                is Reference -> form.identity
                is ListOf -> ListOf(replaceReferencesWithIdentity(form.element))
                is MapOf -> MapOf(replaceReferencesWithIdentity(form.value))
                else -> form
            }

        /**
         * Returns how a finding names [schema].
         *
         * A schema whose types contradict each other admits no value other than null.
         */
        private fun describeSchema(schema: Schema): String {
            val types = schema.types?.sorted() ?: return "a schema without a declared type"
            if (types.isEmpty()) {
                return "a schema that admits no value other than null"
            }

            val formats = schema.formats.sorted()
            val typeLabel = types.joinToString(" or ")
            val article = if (typeLabel.first() in "aeiou") "an" else "a"
            return if (formats.isEmpty()) {
                "$article $typeLabel schema"
            } else {
                "$article $typeLabel schema with format ${formats.joinToString()}"
            }
        }

        /**
         * Returns whether the contract value [form] corresponds to [schema].
         *
         * Scalars are compared by the table of M3.13, and other values by their structure. A schema that admits no
         * value other than null corresponds only when it does admit null, also to `json`.
         */
        private fun contractCorrespondsToSchema(
            form: MappingJsonForm,
            schema: Schema,
        ): Boolean {
            val types = schema.types ?: return true
            // No value but null: there is nothing to convert when it admits null (M3.12 checks that), else no value fits.
            if (types.isEmpty()) {
                return schema.nullable
            }

            return when (form) {
                is ListOf -> ARRAY in types && nestedFormCorrespondsToSchema(form.element, schema.items)
                is MapOf -> OBJECT in types && nestedFormCorrespondsToSchema(form.value, schema.additionalProperties)
                is Scalar -> scalarCorrespondsToSchema(form.name, types, schema.formats)
                is Enumerated -> scalarCorrespondsToSchema(STRING, types, schema.formats)
                is Anything -> true
                else -> OBJECT in types
            }
        }

        /** Returns whether the scalar [name] corresponds to a schema with these [types] and [formats] ([TABLE]). */
        private fun scalarCorrespondsToSchema(
            name: String,
            types: Set<String>,
            formats: Set<String>,
        ): Boolean = types.any { type -> TABLE.getValue(name).any { it.accepts(type, formats) } }

        /**
         * Returns whether [form] corresponds to the [schema] of the elements or values of a collection.
         *
         * The result is true when the collection declares no such schema.
         */
        private fun nestedFormCorrespondsToSchema(
            form: MappingJsonForm,
            schema: Schema?,
        ): Boolean = schema == null || correspond(form, of(schema))

        /**
         * Returns whether two contract values correspond.
         *
         * They do in these cases:
         * - two scalars that are equal, or `int32` and `int64`
         * - an enum and another enum, or an enum and a `string`
         * - two lists or two maps whose elements or values correspond
         * - two objects, whose properties are checked in their own mapping
         */
        private fun contractFormsCorrespond(
            first: MappingJsonForm,
            second: MappingJsonForm,
        ): Boolean =
            when (first) {
                is Enumerated -> second is Enumerated || second == TEXT
                is Scalar if second is Enumerated -> first == TEXT
                is Scalar if second is Scalar -> scalarsCorrespond(first, second)
                is ListOf if second is ListOf -> correspond(first.element, second.element)
                is MapOf if second is MapOf -> correspond(first.value, second.value)
                else -> first is Composite && second is Composite
            }

        /** Returns whether two contract scalars are the same, or are `int32` and `int64`. */
        private fun scalarsCorrespond(
            first: Scalar,
            second: Scalar,
        ): Boolean = first.name == second.name || setOf(first.name, second.name) == WIDTHS

        /**
         * Returns whether two schemas correspond.
         *
         * They do when a type of [first] fits a type of [second]. Types fit when they are equal, or are `integer` and
         * `number`. Equal types can have more conditions:
         * - The formats of two strings must agree.
         * - The items of two arrays must correspond.
         * - The `additionalProperties` of two objects must correspond.
         *
         * A schema that admits no value other than null corresponds only when it does admit null, as in
         * [contractCorrespondsToSchema].
         */
        private fun schemasCorrespond(
            first: Schema,
            second: Schema,
            compared: List<Pair<Schema, Schema>> = emptyList(),
        ): Boolean {
            if (compared.any { (seenFirst, seenSecond) -> seenFirst.isSame(first) && seenSecond.isSame(second) }) {
                return true
            }

            // Before a schema without types, which every other schema corresponds to.
            val nullOnlySchemas = listOf(first, second).filter { it.types?.isEmpty() == true }
            if (nullOnlySchemas.isNotEmpty()) {
                return nullOnlySchemas.all { it.nullable }
            }

            val firstTypes = first.types ?: return true
            val secondTypes = second.types ?: return true
            val nextCompared = compared + (first to second)
            val sharedTypes = firstTypes.intersect(secondTypes)
            return sharedTypes.any { sameSchemaTypeCorresponds(it, first, second, nextCompared) } ||
                schemaTypesOverlapAsNumbers(firstTypes, secondTypes)
        }

        /** Returns whether one side may be an `integer` and the other a `number`, which correspond. */
        private fun schemaTypesOverlapAsNumbers(
            firstTypes: Set<String>,
            secondTypes: Set<String>,
        ): Boolean =
            firstTypes.any { firstType ->
                secondTypes.any { secondType -> setOf(firstType, secondType) == NUMBERS }
            }

        /** Returns whether the values of [type], which both schemas admit, correspond. */
        private fun sameSchemaTypeCorresponds(
            type: String,
            first: Schema,
            second: Schema,
            compared: List<Pair<Schema, Schema>>,
        ): Boolean =
            when (type) {
                STRING_TYPE -> formatsAgree(first.formats, second.formats)
                ARRAY -> nestedSchemasCorrespond(first.items, second.items, compared)
                OBJECT -> nestedSchemasCorrespond(first.additionalProperties, second.additionalProperties, compared)
                else -> true
            }

        /** Returns whether two sets of formats agree, which they do when they are equal or one of them is empty. */
        private fun formatsAgree(
            firstFormats: Set<String>,
            secondFormats: Set<String>,
        ): Boolean =
            when {
                firstFormats.isEmpty() -> true
                secondFormats.isEmpty() -> true
                else -> firstFormats == secondFormats
            }

        /**
         * Returns whether the schemas of the content of two arrays or two maps correspond.
         *
         * The result is true when either of them declares no `items` or `additionalProperties` schema.
         */
        private fun nestedSchemasCorrespond(
            first: Schema?,
            second: Schema?,
            compared: List<Pair<Schema, Schema>>,
        ): Boolean =
            when {
                first == null -> true
                second == null -> true
                of(first) is OfSchema && of(second) is OfSchema -> schemasCorrespond(first, second, compared)
                else -> correspond(of(first), of(second))
            }

        private const val ARRAY = "array"
        private const val OBJECT = "object"
        private const val STRING_TYPE = "string"
        private const val INTEGER = "integer"
        private const val NUMBER = "number"
        private const val FLOAT = "float"
        private val FLOATING = setOf(FLOAT, "double")
        private val TEXT = Scalar(STRING)
        private val WIDTHS = setOf(INT32, INT64)
        private val NUMBERS = setOf(INTEGER, NUMBER)

        /**
         * A schema type that a contract scalar corresponds to.
         *
         * @property formats the formats that the schema may declare, or null when it may declare any
         * @property excluded the formats that the schema may not declare
         */
        private class Accepted(
            val type: String,
            val formats: Set<String>?,
            val excluded: Set<String> = emptySet(),
        ) {
            fun accepts(
                type: String,
                formats: Set<String>,
            ): Boolean =
                when {
                    type != this.type -> false
                    formats.any { it in excluded } -> false
                    else -> this.formats?.containsAll(formats) ?: true
                }
        }

        /** Returns a `string` schema that may declare no format other than [formats]. */
        private fun text(vararg formats: String) = listOf(Accepted(STRING_TYPE, formats.toSet()))

        /** The schemas that each contract scalar corresponds to (M3.13). */
        private val TABLE: Map<String, List<Accepted>> =
            mapOf(
                BOOLEAN to listOf(Accepted("boolean", null)),
                INT32 to listOf(Accepted(INTEGER, null), Accepted(NUMBER, null, setOf(FLOAT))),
                INT64 to
                    listOf(
                        Accepted(INTEGER, null),
                        Accepted(NUMBER, null, FLOATING),
                        Accepted(STRING_TYPE, setOf(INT64)),
                    ),
                DECIMAL to
                    listOf(
                        Accepted(INTEGER, null),
                        Accepted(NUMBER, null, FLOATING),
                        Accepted(STRING_TYPE, setOf(DECIMAL)),
                    ),
                FLOAT64 to listOf(Accepted(INTEGER, null), Accepted(NUMBER, null, setOf(FLOAT))),
                STRING to listOf(Accepted(STRING_TYPE, null)),
                UUID to text("uuid"),
                DATE to text("date"),
                // The formats of the OpenAPI registry without an offset; format: time is RFC 3339 full-time, which has one.
                LOCAL_TIME to text("time-local"),
                LOCAL_DATE_TIME to text("date-time-local"),
                ZONED_DATE_TIME to text(),
                INSTANT to text("date-time"),
                OFFSET_DATE_TIME to text("date-time"),
                DURATION to text("duration"),
                PERIOD to text("duration"),
                BYTES to text("byte"),
                BINARY to text("binary"),
            )
    }
}
