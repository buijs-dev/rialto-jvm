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

package dev.buijs.rialto.export.names

import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.export.BIG_DECIMAL
import dev.buijs.rialto.export.Dialect
import dev.buijs.rialto.export.jvmsource.TypeRef

/** What the name of a type stands for where it is written, as far as the export knows it. */
internal sealed interface JvmTypeMeaning {
    /**
     * A type that the contract knows by [name].
     *
     * It is an exported class, a variant of a union, an enum or a type of the base.
     *
     * @property enum whether the type is an enum, which may be the key of a map (K2.12)
     */
    data class Known(
        val name: String,
        val enum: Boolean,
    ) : JvmTypeMeaning

    /**
     * A class of the sources, with its [name], that exports no type.
     *
     * @property shape whether the class exports a shape, which is not a type
     */
    data class Unexported(
        val name: String,
        val shape: Boolean,
    ) : JvmTypeMeaning

    /**
     * A class outside the sources and the base.
     *
     * [qualified] is its qualified name, as far as the imports tell it.
     */
    data class Outside(
        val qualified: String,
    ) : JvmTypeMeaning

    /**
     * A Kotlin type alias of the sources, with its simple [name].
     *
     * The export does not read the type that the alias stands for.
     */
    data class Alias(
        val name: String,
    ) : JvmTypeMeaning

    /**
     * A type parameter of the class in which the name is written, or of a class around that class.
     *
     * It has no contract type.
     */
    data class TypeParameter(
        val name: String,
    ) : JvmTypeMeaning
}

/**
 * Maps Kotlin and Java types to contract types.
 *
 * A contract type is a scalar, a collection or a type that the contract knows.
 *
 * The caller passes a `meet` function, which tells what the name of a type stands for where it is written. A class of
 * the sources goes before a scalar with the same name.
 *
 * The [Dialect] of a source lists the scalars and collections of its language by their qualified names.
 */
internal object JvmTypes {
    private const val JSON = TypeExpression.Scalar.JSON
    private const val NESTED_HINT =
        "A collection holds no collection (K2.12): hold the inner one in a class of its own, such as with @ValueObject"
    private const val KEY_HINT =
        "A map key is never null, and is a string, uuid, int32, int64 or date of the contract, or an enum (K2.12)"

    /**
     * Returns the scalar for the class [met], such as `int32` for `kotlin.Int`, or null when it is not a scalar.
     *
     * [decimal] is the precision and scale of a `BigDecimal`. With it the scalar is `decimal(p,s)`, and without it
     * `decimal`.
     */
    fun scalar(
        met: JvmTypeMeaning,
        decimal: Pair<String, String>?,
        dialect: Dialect,
    ): String? {
        val qualified = (met as? JvmTypeMeaning.Outside)?.qualified ?: return null
        return if (qualified == BIG_DECIMAL && decimal != null) {
            "decimal(${decimal.first},${decimal.second})"
        } else {
            dialect.scalars[qualified]
        }
    }

    /**
     * Returns the contract type of [type], or null when it has none.
     *
     * The result does not tell whether [type] itself is nullable, so the caller must handle that. [decimal] is the
     * precision and scale of a `BigDecimal`. [meet] tells what the name of a type stands for.
     */
    fun contractType(
        type: TypeRef,
        decimal: Pair<String, String>?,
        dialect: Dialect,
        meet: (TypeRef) -> JvmTypeMeaning,
    ): String? {
        // An inner class of a generic class, `Holder<String>.Item`, which needs an instance of its outer class.
        if (type.outerArguments.isNotEmpty()) {
            return null
        }

        val met = meet(type)
        return when {
            type.arguments.isNotEmpty() -> {
                (met as? JvmTypeMeaning.Outside)?.let { Collections(dialect, meet).of(it, type.arguments) }
            }
            met is JvmTypeMeaning.Known -> {
                met.name
            }
            else -> {
                scalar(met, decimal, dialect)
            }
        }
    }

    /**
     * Returns a hint that tells why the collection [type] has no contract type (K2.12).
     *
     * There are two reasons:
     *
     * - The collection holds another collection.
     * - The collection is a map with a key that is not allowed. A key must be an enum or a scalar of
     *   [TypeExpression.MAP_KEYS], and it cannot be nullable.
     *
     * Null when neither reason applies.
     */
    fun collectionHint(
        type: TypeRef,
        dialect: Dialect,
        meet: (TypeRef) -> JvmTypeMeaning,
    ): String? {
        val collection = meet(type) as? JvmTypeMeaning.Outside ?: return null
        return Collections(dialect, meet).mistake(collection, type.arguments)
    }

    /**
     * Returns what [type] and its type arguments stand for, including the arguments of those arguments.
     *
     * [type] itself comes first.
     */
    fun all(
        type: TypeRef,
        meet: (TypeRef) -> JvmTypeMeaning,
    ): List<JvmTypeMeaning> = listOf(meet(type)) + type.arguments.flatMap { all(it, meet) }

    /** Maps the collection types of [dialect] to contract types. */
    private class Collections(
        private val dialect: Dialect,
        private val meet: (TypeRef) -> JvmTypeMeaning,
    ) {
        fun of(
            collection: JvmTypeMeaning.Outside,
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

        /** Returns a hint for the mistake in [collection] with [arguments], or null when there is none (K2.12). */
        fun mistake(
            collection: JvmTypeMeaning.Outside,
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
         * Null for a star projection and for a type without a contract type. Also null for a collection, because
         * collections do not nest (K2.12). A JSON object does not count as a collection here, so its type is `json`.
         */
        private fun element(type: TypeRef): String? {
            if (type.name == "*" || isCollection(type)) {
                return null
            }

            val contract = contractType(type, null, dialect, meet) ?: return null
            return contract + if (type.nullable) "?" else ""
        }

        /**
         * Returns the contract type of the key of a map, which is an enum or a scalar of [TypeExpression.MAP_KEYS].
         *
         * Null for any other type, and for a nullable key.
         */
        private fun key(type: TypeRef): String? {
            val contract = element(type)?.takeUnless { type.nullable } ?: return null
            val enum = (meet(type) as? JvmTypeMeaning.Known)?.enum == true
            return contract.takeIf { enum || it in TypeExpression.MAP_KEYS }
        }

        /** Checks whether [type] is a list, a set or a map of its [dialect], other than a JSON object. */
        private fun isCollection(type: TypeRef): Boolean {
            val qualified = (meet(type) as? JvmTypeMeaning.Outside)?.qualified ?: return false
            return qualified in dialect.collections && contractType(type, null, dialect, meet) != JSON
        }

        /**
         * Returns the contract type of a map with the type [arguments] of its key and value.
         *
         * A JSON object, `Map<String, Any?>` or `Map<String, @Nullable Object>`, becomes `json`, because its content is
         * not interpreted (K2.10).
         *
         * Null when the key or the value has no contract type.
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
            val text = !key.nullable && meet(key) == JvmTypeMeaning.Outside(dialect.text)
            val anything = value.nullable && meet(value) == JvmTypeMeaning.Outside(dialect.anything)
            return text && anything
        }
    }
}
