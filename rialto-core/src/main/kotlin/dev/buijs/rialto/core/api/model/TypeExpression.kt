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

package dev.buijs.rialto.core.api.model

import dev.buijs.rialto.core.api.model.TypeExpression.Companion.DECIMAL

/**
 * A parsed type expression of the contract format, such as `decimal(8,3)` or `list<string?>` (K2.12).
 *
 * In the document the `type` of a property is a plain string, which the JSON Schema cannot check. This class is
 * the one parser of that small language: [FormatChecks][dev.buijs.rialto.core.profiles.format.FormatChecks] uses it
 * to reject invalid types and find the named types they refer to, and checks and generators use
 * [Property.typeExpression] to reason about a type instead of taking the string apart themselves.
 */
public sealed class TypeExpression {
    /** A built-in type from [SCALARS]; only `decimal(p,s)` carries a [precision] and [scale], plain `decimal` none. */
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
            public const val TIME: String = "time"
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
            public val NUMERIC: Set<String> = setOf(INT32, INT64, DECIMAL, FLOAT64)

            /** The scalars with an order (D3.7). */
            public val ORDERED: Set<String> =
                NUMERIC + setOf(DATE, TIME, LOCAL_DATE_TIME, INSTANT, OFFSET_DATE_TIME, ZONED_DATE_TIME, DURATION)
        }
    }

    /** A type declared under `types` of the contract, by its name; whether it exists is checked elsewhere. */
    public data class Named(
        val name: String,
    ) : TypeExpression()

    /** `list<T>` or `list<T?>`: ordered, duplicates allowed. */
    public data class ListOf(
        val element: TypeExpression,
        val nullableElements: Boolean,
    ) : TypeExpression()

    /** `set<T>` or `set<T?>`: no two equal elements. */
    public data class SetOf(
        val element: TypeExpression,
        val nullableElements: Boolean,
    ) : TypeExpression()

    /**
     * `map<K, V>`, with a key from [MAP_KEYS] or a named type, and any value type, nullable with `?`.
     *
     * A named key must be an enum; that is checked against the contract elsewhere, not by the parser.
     */
    public data class MapOf(
        val key: TypeExpression,
        val value: TypeExpression,
        val nullableValues: Boolean,
    ) : TypeExpression()

    /** The type of one value: the element of a list or set, the value of a map, or this type itself. */
    public val single: TypeExpression
        get() =
            when (this) {
                is ListOf -> element
                is SetOf -> element
                is MapOf -> value
                else -> this
            }

    /** The named types this expression refers to. */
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
        public val MAP_KEYS: Set<String> = setOf(Scalar.STRING, Scalar.UUID, Scalar.INT32, Scalar.INT64, Scalar.DATE)

        /** The built-in types of the format (K2), which every generator maps onto a type of its language. */
        public val SCALARS: Set<String> =
            setOf(
                Scalar.BOOLEAN,
                Scalar.INT32,
                Scalar.INT64,
                Scalar.DECIMAL,
                Scalar.FLOAT64,
                Scalar.STRING,
                Scalar.UUID,
                Scalar.DATE,
                Scalar.TIME,
                Scalar.LOCAL_DATE_TIME,
                Scalar.INSTANT,
                Scalar.OFFSET_DATE_TIME,
                Scalar.ZONED_DATE_TIME,
                Scalar.DURATION,
                Scalar.PERIOD,
                Scalar.BYTES,
                Scalar.JSON,
                Scalar.BINARY,
            )

        /**
         * Parses [text], or returns null when it is not a valid type expression (K2.12, `RIALTO-K006`).
         *
         * Collections do not nest: the element, key and value of a collection are a scalar or a named type. The text
         * is taken as written: no space around it or inside, except the one space a map may have after its comma.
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
         * The precision must be 1 to [MAX_PRECISION] and the scale 0 to the precision. A number with more digits than
         * an `Int` holds is out of range too, since the JSON Schema allows any string as the type of a property.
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
