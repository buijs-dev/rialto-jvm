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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.export.jvmsource.TypeRef

/** What the name of a type stands for where it is written, as far as the export knows it. */
internal sealed interface Met {
    /**
     * A type the contract knows by [name]: an exported class, a variant of a union, an enum, or a type of the base.
     *
     * @property enum whether it is an enum, which may be the key of a map (K2.12)
     */
    data class Known(
        val name: String,
        val enum: Boolean,
    ) : Met

    /**
     * A class of the sources, by its [name], that exports no type.
     *
     * @property shape whether it exports a shape, which is no type
     */
    data class Unexported(
        val name: String,
        val shape: Boolean,
    ) : Met

    /** A class outside the sources and the base, by its [qualified] name as far as the imports tell it. */
    data class Outside(
        val qualified: String,
    ) : Met

    /** A Kotlin type alias of the sources, by its [name] as written; the export does not read what it stands for. */
    data class Alias(
        val name: String,
    ) : Met

    /** A type parameter of the class the name is written in, or of a class around it; it is no type itself. */
    data class TypeParameter(
        val name: String,
    ) : Met
}

/**
 * Maps Kotlin and Java types to contract types: a scalar, a collection, or a type the contract knows.
 *
 * A type is the class its name stands for where it is written, which the `meet` function of the caller tells: a class
 * of the sources goes before a scalar, and a scalar is known by its qualified name. The [Dialect] of a source names its
 * scalars and collections.
 */
internal object JvmTypes {
    private const val JSON = TypeExpression.Scalar.JSON
    private const val NESTED_HINT =
        "A collection holds no collection (K2.12): hold the inner one in a class of its own, such as with @ValueObject"
    private const val KEY_HINT =
        "A map key is never null, and is a string, uuid, int32, int64 or date of the contract, or an enum (K2.12)"

    /**
     * Returns the scalar of the class [met], such as `int32` for `kotlin.Int`, or null when it is no scalar.
     *
     * [decimal] is the precision and scale of a `BigDecimal`, which then becomes `decimal(p,s)`; without it, `decimal`.
     */
    fun scalar(
        met: Met,
        decimal: Pair<String, String>?,
        dialect: Dialect,
    ): String? {
        val qualified = (met as? Met.Outside)?.qualified ?: return null
        return if (qualified == BIG_DECIMAL && decimal != null) {
            "decimal(${decimal.first},${decimal.second})"
        } else {
            dialect.scalars[qualified]
        }
    }

    /**
     * Returns the contract type of [type], or null when it has none.
     *
     * Whether [type] itself is nullable is up to the caller. [decimal] is the precision and scale of a `BigDecimal`;
     * [meet] tells what the name of a type stands for.
     */
    fun contractType(
        type: TypeRef,
        decimal: Pair<String, String>?,
        dialect: Dialect,
        meet: (TypeRef) -> Met,
    ): String? {
        // An inner class of a generic class, `Holder<String>.Item`, which needs an instance of its outer class.
        if (type.outerArguments.isNotEmpty()) {
            return null
        }

        val met = meet(type)
        return when {
            type.arguments.isNotEmpty() -> {
                (met as? Met.Outside)?.let { Collections(dialect, meet).of(it, type.arguments) }
            }
            met is Met.Known -> {
                met.name
            }
            else -> {
                scalar(met, decimal, dialect)
            }
        }
    }

    /**
     * Returns why the collection [type] has no contract type under K2.12, as a hint; null when there is no such reason.
     *
     * The reasons are that it holds a collection, or that a map has a key of a type other than a scalar of
     * [TypeExpression.MAP_KEYS] or an enum.
     */
    fun collectionHint(
        type: TypeRef,
        dialect: Dialect,
        meet: (TypeRef) -> Met,
    ): String? {
        val collection = meet(type) as? Met.Outside ?: return null
        return Collections(dialect, meet).mistake(collection, type.arguments)
    }

    /** Returns what [type] and each of its type arguments, recursively, stand for, [type] first. */
    fun all(
        type: TypeRef,
        meet: (TypeRef) -> Met,
    ): List<Met> = listOf(meet(type)) + type.arguments.flatMap { all(it, meet) }

    /** The collection types of [dialect], with elements of types that are known or scalars. */
    private class Collections(
        private val dialect: Dialect,
        private val meet: (TypeRef) -> Met,
    ) {
        fun of(
            collection: Met.Outside,
            arguments: List<TypeRef>,
        ): String? {
            val single = arguments.singleOrNull()
            return when (collection.qualified) {
                in dialect.lists -> single?.let(::element)?.let { "list<$it>" }
                in dialect.sets -> single?.let(::element)?.let { "set<$it>" }
                in dialect.maps -> map(arguments)
                else -> null
            }
        }

        /** Returns what K2.12 refuses in [collection] with [arguments], as a hint; null when it refuses nothing. */
        fun mistake(
            collection: Met.Outside,
            arguments: List<TypeRef>,
        ): String? {
            if (arguments.any(::isCollection)) {
                return NESTED_HINT
            }

            val map = collection.qualified in dialect.maps && arguments.size == 2
            return KEY_HINT.takeIf { map && key(arguments.first()) == null }
        }

        /**
         * Returns the contract type of a type argument, with `?` when it is nullable.
         *
         * Null for a star projection, or for a collection, as collections do not nest (K2.12). A JSON object is no
         * collection here: it is `json`.
         */
        private fun element(type: TypeRef): String? {
            if (type.name == "*" || isCollection(type)) {
                return null
            }

            val contract = contractType(type, null, dialect, meet) ?: return null
            return contract + if (type.nullable) "?" else ""
        }

        /**
         * Returns the contract type of the key of a map: a scalar of [TypeExpression.MAP_KEYS] or an enum.
         *
         * Null for any other type, and for a nullable key.
         */
        private fun key(type: TypeRef): String? {
            val contract = element(type)?.takeUnless { type.nullable } ?: return null
            val enum = (meet(type) as? Met.Known)?.enum == true
            return contract.takeIf { enum || it in TypeExpression.MAP_KEYS }
        }

        /** Whether [type] is a list, a set or a map of its [dialect], other than a JSON object. */
        private fun isCollection(type: TypeRef): Boolean {
            val qualified = (meet(type) as? Met.Outside)?.qualified ?: return false
            return qualified in dialect.collections && contractType(type, null, dialect, meet) != JSON
        }

        /**
         * Returns the contract type of a map with the type [arguments] of its key and value.
         *
         * A JSON object, `Map<String, Any?>` or `Map<String, @Nullable Object>`, is uninterpreted JSON (K2.10). Null
         * when a key or a value has no contract type.
         */
        private fun map(arguments: List<TypeRef>): String? {
            if (arguments.size != 2) {
                return null
            }

            val (key, value) = arguments
            if (isJsonObject(key, value)) {
                return JSON
            }

            val keyType = key(key)
            val valueType = element(value)
            return if (keyType == null || valueType == null) {
                null
            } else {
                "map<$keyType, $valueType>"
            }
        }

        private fun isJsonObject(
            key: TypeRef,
            value: TypeRef,
        ): Boolean {
            val text = !key.nullable && meet(key) == Met.Outside(dialect.text)
            val anything = value.nullable && meet(value) == Met.Outside(dialect.anything)
            return text && anything
        }
    }
}
