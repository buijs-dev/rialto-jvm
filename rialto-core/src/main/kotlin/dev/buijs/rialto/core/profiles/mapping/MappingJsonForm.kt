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

import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.BINARY
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.BOOLEAN
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.BYTES
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.DATE
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.DECIMAL
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.DURATION
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.FLOAT64
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.INSTANT
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.INT32
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.INT64
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.LOCAL_DATE_TIME
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.OFFSET_DATE_TIME
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.PERIOD
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.STRING
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.TIME
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.UUID
import dev.buijs.rialto.core.api.model.TypeExpression.Scalar.Companion.ZONED_DATE_TIME
import dev.buijs.rialto.core.api.sources.Schema
import dev.buijs.rialto.core.profiles.mapping.MappingJsonForm.Companion.withSchema

/** The JSON form of the values of one side of a pair (M3.13). */
internal sealed interface MappingJsonForm {
    /** Whether the form corresponds to any other: any JSON value, or an enum, which M3.5 checks instead. */
    val matchesAny: Boolean
        get() = false

    /** Any JSON value: `json`, or a schema without a `type`. */
    data object Anything : MappingJsonForm {
        override val matchesAny: Boolean = true
    }

    /** An enum, of the contract or with `enum` in a schema. */
    data object Enumerated : MappingJsonForm {
        override val matchesAny: Boolean = true
    }

    /** A value object, entity, projection or union: an object, whose own mapping checks its properties. */
    data object Composite : MappingJsonForm

    /** A reference to the [entity], sent as its [identity] or as the entity itself. */
    data class Reference(
        val entity: String,
        val identity: MappingJsonForm,
    ) : MappingJsonForm

    /** A contract scalar, by its [name] (`decimal` also for `decimal(p,s)`). */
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

    /** A schema of an external document. */
    class OfSchema(
        val schema: Schema,
    ) : MappingJsonForm

    companion object {
        /** Returns whether the values of [a] and [b] correspond (M3.13). */
        fun correspond(
            a: MappingJsonForm,
            b: MappingJsonForm,
        ): Boolean =
            when {
                a.matchesAny || b.matchesAny -> true
                a is Reference -> correspond(a.identity, b) || correspond(Composite, b)
                b is Reference -> correspond(b, a)
                a is OfSchema && b is OfSchema -> schemas(a.schema, b.schema)
                a is OfSchema -> withSchema(b, a.schema)
                b is OfSchema -> withSchema(a, b.schema)
                else -> contract(a, b)
            }

        /**
         * Returns whether [a] and [b] correspond by the identity of the references they hold, so that the entities
         * they name need no mapping of their own (M3.13); false when neither holds a reference.
         */
        fun byIdentity(
            a: MappingJsonForm,
            b: MappingJsonForm,
        ): Boolean {
            val left = identityOf(a)
            val right = identityOf(b)
            val referenced = left != a || right != b
            return referenced && correspond(left, right)
        }

        /** Returns [form] with each reference it holds replaced by the form of its identity. */
        private fun identityOf(form: MappingJsonForm): MappingJsonForm =
            when (form) {
                is Reference -> form.identity
                is ListOf -> ListOf(identityOf(form.element))
                is MapOf -> MapOf(identityOf(form.value))
                else -> form
            }

        /** Returns how a diagnostic names [form]. */
        fun describe(form: MappingJsonForm): String =
            when (form) {
                is Scalar -> {
                    form.name
                }
                is ListOf -> {
                    "a list of ${describe(form.element)}"
                }
                is MapOf -> {
                    "a map of ${describe(form.value)}"
                }
                is OfSchema -> {
                    describe(form.schema)
                }
                is Reference -> {
                    "a reference to ${form.entity}, sent as ${describe(form.identity)} or as an object"
                }
                else -> {
                    "an object"
                }
            }

        /**
         * Returns how a diagnostic names [schema], which declares a `type`, as a schema without one corresponds to any
         * value. Types that contradict each other admit no value other than null.
         */
        private fun describe(schema: Schema): String {
            val types = schema.types!!.sorted()
            if (types.isEmpty()) {
                return "a schema that admits no value other than null"
            }

            val formats = schema.formats.sorted()
            val type = types.joinToString(" or ")
            val article = if (type.first() in "aeiou") "an" else "a"
            return if (formats.isEmpty()) {
                "$article $type schema"
            } else {
                "$article $type schema with format ${formats.joinToString()}"
            }
        }

        /** A contract value and a schema: by structure, and a scalar by the table of M3.13. */
        private fun withSchema(
            form: MappingJsonForm,
            schema: Schema,
        ): Boolean {
            val types = schema.types ?: return true
            // No value but null: there is nothing to convert when it admits null (M3.12 checks that), else no value fits.
            if (types.isEmpty()) {
                return schema.nullable
            }

            return when (form) {
                is ListOf -> ARRAY in types && nested(form.element, schema.items)
                is MapOf -> OBJECT in types && nested(form.value, schema.additionalProperties)
                is Scalar -> types.any { type -> TABLE.getValue(form.name).any { it.accepts(type, schema.formats) } }
                else -> OBJECT in types
            }
        }

        /** Whether [form] corresponds to the schema of its elements or values; true when there is none. */
        private fun nested(
            form: MappingJsonForm,
            schema: Schema?,
        ): Boolean = schema == null || correspond(form, OfSchema(schema))

        /** Two contract values: the same scalar or `int32` and `int64`, or collections whose elements correspond. */
        private fun contract(
            a: MappingJsonForm,
            b: MappingJsonForm,
        ): Boolean =
            when (a) {
                is Scalar if b is Scalar -> a.name == b.name || setOf(a.name, b.name) == WIDTHS
                is ListOf if b is ListOf -> correspond(a.element, b.element)
                is MapOf if b is MapOf -> correspond(a.value, b.value)
                else -> a is Composite && b is Composite
            }

        /**
         * Two schemas: a type of each that is equal, or `integer` and `number`; for strings, formats that agree, and for
         * arrays and maps, items and values that correspond. A schema that admits no value but null corresponds when it
         * admits null, as [withSchema] says.
         */
        private fun schemas(
            a: Schema,
            b: Schema,
        ): Boolean {
            val left = a.types ?: return true
            val right = b.types ?: return true
            if (left.isEmpty() || right.isEmpty()) {
                return listOf(a, b).filter { it.types!!.isEmpty() }.all { it.nullable }
            }

            return left.any { type -> right.any { other -> types(type, a, other, b) } }
        }

        private fun types(
            type: String,
            a: Schema,
            other: String,
            b: Schema,
        ): Boolean =
            when {
                type != other -> setOf(type, other) == NUMBERS
                type == STRING_TYPE -> formats(a.formats, b.formats)
                type == ARRAY -> nestedSchemas(a.items, b.items)
                type == OBJECT -> nestedSchemas(a.additionalProperties, b.additionalProperties)
                else -> true
            }

        /** Whether two sets of formats agree: equal, or one of them empty. */
        private fun formats(
            a: Set<String>,
            b: Set<String>,
        ): Boolean =
            when {
                a.isEmpty() -> true
                b.isEmpty() -> true
                else -> a == b
            }

        /**
         * Whether the elements of two arrays, or the values of two maps, correspond; true when either declares no
         * `items` or `additionalProperties` schema.
         */
        private fun nestedSchemas(
            a: Schema?,
            b: Schema?,
        ): Boolean =
            when {
                a == null -> true
                b == null -> true
                else -> schemas(a, b)
            }

        private const val ARRAY = "array"
        private const val OBJECT = "object"
        private const val STRING_TYPE = "string"
        private const val INTEGER = "integer"
        private const val NUMBER = "number"
        private const val FLOAT = "float"
        private val FLOATING = setOf(FLOAT, "double")
        private val WIDTHS = setOf(INT32, INT64)
        private val NUMBERS = setOf(INTEGER, NUMBER)

        /** A schema type that holds a scalar, with the formats it may declare: any when [formats] is null. */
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

        /** A `string` with no format but [formats]. */
        private fun text(vararg formats: String) = listOf(Accepted(STRING_TYPE, formats.toSet()))

        /** The table of M3.13: per contract scalar, the schemas it corresponds to. */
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
                TIME to text("time"),
                LOCAL_DATE_TIME to text(),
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
