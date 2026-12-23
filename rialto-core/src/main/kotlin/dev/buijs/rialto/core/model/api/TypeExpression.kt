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

package dev.buijs.rialto.core.model.api

import dev.buijs.rialto.core.model.api.TypeExpression.Companion.DECIMAL
import java.util.Collections

/**
 * A parsed type expression of the contract format, such as `decimal(8,3)` or `list<string?>` (K2.12).
 *
 * In the document, the `type` of a property is a plain string, and the JSON Schema cannot check its content. This class
 * is the only parser for that string.
 *
 * [FormatChecks][dev.buijs.rialto.core.profiles.format.FormatChecks] uses the parser to reject invalid types and to
 * find the named types they refer to. Checks and generators use [Property.typeExpression], so that they do not have to
 * take the string apart themselves.
 */
public sealed class TypeExpression {
    /**
     * A built-in type from [SCALARS].
     *
     * Only `decimal(p,s)` has a [precision] and a [scale]. They are null for every other scalar, including plain
     * `decimal`.
     */
    public data class Scalar(
        val name: String,
        val precision: Int? = null,
        val scale: Int? = null,
    ) : TypeExpression() {
        /** The names of the scalars, as a contract writes them (K2). */
        public companion object {
            public const val BOOLEAN: String = "boolean"
            public const val INT32: String = "int32"
            public const val INT64: String = "int64"
            public const val DECIMAL: String = "decimal"
            public const val FLOAT64: String = "float64"
            public const val STRING: String = "string"
            public const val UUID: String = "uuid"
            public const val DATE: String = "date"
            public const val LOCAL_TIME: String = "localTime"
            public const val LOCAL_DATE_TIME: String = "localDateTime"
            public const val INSTANT: String = "instant"
            public const val OFFSET_DATE_TIME: String = "offsetDateTime"
            public const val ZONED_DATE_TIME: String = "zonedDateTime"
            public const val DURATION: String = "duration"
            public const val PERIOD: String = "period"
            public const val BYTES: String = "bytes"
            public const val JSON: String = "json"
            public const val BINARY: String = "binary"

            /** The scalars that are numbers. */
            public val NUMERIC: Set<String> = Collections.unmodifiableSet(setOf(INT32, INT64, DECIMAL, FLOAT64))

            /** The scalars with an order (D3.7). */
            public val ORDERED: Set<String> =
                Collections.unmodifiableSet(
                    NUMERIC +
                        setOf(DATE, LOCAL_TIME, LOCAL_DATE_TIME, INSTANT, OFFSET_DATE_TIME, ZONED_DATE_TIME, DURATION),
                )
        }
    }

    /**
     * A type declared under `types` of the contract, by its name. The parser does not check whether the type exists.
     */
    public data class Named(
        val name: String,
    ) : TypeExpression()

    /** An ordered collection that can hold duplicates, written `list<T>` or `list<T?>`. */
    public data class ListOf(
        val element: TypeExpression,
        val nullableElements: Boolean,
    ) : TypeExpression()

    /** A collection without equal elements, written `set<T>` or `set<T?>`. */
    public data class SetOf(
        val element: TypeExpression,
        val nullableElements: Boolean,
    ) : TypeExpression()

    /**
     * A map, written `map<K, V>` or `map<K, V?>`.
     *
     * The key is a scalar from [MAP_KEYS] or a named type. The value is any scalar or named type. A named key must be
     * an enum, but the parser does not check that.
     */
    public data class MapOf(
        val key: TypeExpression,
        val value: TypeExpression,
        val nullableValues: Boolean,
    ) : TypeExpression()

    /**
     * The type of one value of this expression.
     *
     * This is the element of a list or set, the value of a map, or the type itself when it is not a collection.
     */
    public val single: TypeExpression
        get() =
            when (this) {
                is ListOf -> element
                is SetOf -> element
                is MapOf -> value
                else -> this
            }

    /** Returns the names of the named types to which this expression refers. */
    internal fun names(): List<String> =
        when (this) {
            is Scalar -> emptyList()
            is Named -> listOf(name)
            is ListOf -> element.names()
            is SetOf -> element.names()
            is MapOf -> key.names() + value.names()
        }

    public companion object {
        /** Matches `decimal(p,s)`, both numbers written without leading zeros. */
        private val DECIMAL = Regex("""decimal\((0|[1-9]\d*),(0|[1-9]\d*)\)""")

        /** The largest precision of a `decimal(p,s)` (K2.12). */
        public const val MAX_PRECISION: Int = 38
        private val NAME = Regex("[A-Z][A-Za-z0-9]*")
        private val COLLECTION = Regex("""(list|set|map)<(.+)>""")

        /** The scalars that can be the key of a map. */
        public val MAP_KEYS: Set<String> =
            Collections.unmodifiableSet(
                setOf(Scalar.STRING, Scalar.UUID, Scalar.INT32, Scalar.INT64, Scalar.DATE),
            )

        /** The built-in types of the format, which every generator maps onto a type of its language (K2). */
        public val SCALARS: Set<String> =
            Collections.unmodifiableSet(
                setOf(
                    Scalar.BOOLEAN,
                    Scalar.INT32,
                    Scalar.INT64,
                    Scalar.DECIMAL,
                    Scalar.FLOAT64,
                    Scalar.STRING,
                    Scalar.UUID,
                    Scalar.DATE,
                    Scalar.LOCAL_TIME,
                    Scalar.LOCAL_DATE_TIME,
                    Scalar.INSTANT,
                    Scalar.OFFSET_DATE_TIME,
                    Scalar.ZONED_DATE_TIME,
                    Scalar.DURATION,
                    Scalar.PERIOD,
                    Scalar.BYTES,
                    Scalar.JSON,
                    Scalar.BINARY,
                ),
            )

        /**
         * Parses [text], or returns null when it is not a valid type expression (K2.12, `RIALTO-K006`).
         *
         * Collections do not nest, so the element, key and value of a collection are always a scalar or a named type.
         * Spaces are not allowed, except for one space after the comma of a map.
         */
        public fun parse(text: String): TypeExpression? {
            val collection =
                COLLECTION.matchEntire(text)
                    ?: return parseSingle(text)

            val (kind, arguments) = collection.destructured
            return when (kind) {
                "map" -> parseMap(arguments)
                "list" -> parseList(arguments)
                else -> parseSet(arguments)
            }
        }

        private fun parseList(arguments: String): TypeExpression? {
            val (element, nullable) =
                parseElement(arguments)
                    ?: return null

            return ListOf(element, nullable)
        }

        private fun parseSet(arguments: String): TypeExpression? {
            val (element, nullable) =
                parseElement(arguments)
                    ?: return null

            return SetOf(element, nullable)
        }

        private fun parseMap(arguments: String): TypeExpression? {
            val comma = arguments.indexOf(',')
            if (comma < 0) {
                return null
            }

            val key =
                parseSingle(arguments.substring(0, comma))
                    ?: return null

            if (key is Scalar && key.name !in MAP_KEYS) {
                return null
            }

            val (value, nullable) =
                parseElement(arguments.substring(comma + 1).removePrefix(" "))
                    ?: return null

            return MapOf(key, value, nullable)
        }

        private fun parseElement(text: String): Pair<TypeExpression, Boolean>? {
            val nullable = text.endsWith("?")

            val single =
                parseSingle(text.removeSuffix("?"))
                    ?: return null

            return single to nullable
        }

        private fun parseSingle(text: String): TypeExpression? {
            val decimal = DECIMAL.matchEntire(text)
            return when {
                decimal != null -> parseDecimal(decimal)
                text in SCALARS -> Scalar(text)
                NAME.matches(text) -> Named(text)
                else -> null
            }
        }

        /**
         * Returns `decimal(p,s)` from a [match] of [DECIMAL], or null when it is out of range (K2.12).
         *
         * The precision must be from 1 to [MAX_PRECISION], and the scale from 0 to the precision. A number that is too
         * large for an `Int` is also out of range. Such a number can occur, because the JSON Schema allows any string
         * as a type.
         */
        private fun parseDecimal(match: MatchResult): TypeExpression? {
            val (precisionText, scaleText) = match.destructured
            val precision = precisionText.toIntOrNull() ?: 0
            val scale = scaleText.toIntOrNull() ?: Int.MAX_VALUE
            return if (precision !in 1..MAX_PRECISION || scale > precision) {
                null
            } else {
                Scalar(Scalar.DECIMAL, precision, scale)
            }
        }
    }
}
