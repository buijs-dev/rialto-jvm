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

package dev.buijs.rialto.core.sources

import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.utilities.JsonPointer
import tools.jackson.databind.JsonNode

/**
 * Follows the `$ref`s of a source document as a tool does, and finds the ones it cannot follow (K1.12).
 *
 * **What is followed.** Only a JSON Pointer from the root of the same document is followed, written as `#` or `#/…`.
 *
 * **What is rejected.** Dialects and resolvers disagree about every other form, so a contract may not depend on one:
 * - a reference to another document, or to the document by its own `$id`
 * - an anchor, such as `#name`
 * - a `$dynamicRef` or `$recursiveRef`
 * - an `$id` below the root
 *
 * **What is checked.** [reached] starts at the place a contract refers to. It checks everything under that place, and
 * everything under the places its `$ref`s lead to. Other parts of the document are not checked, so an AsyncAPI document
 * may refer to Avro schemas elsewhere.
 *
 * **Data.** A `$ref` inside data, such as a `default` or an `example`, is not a reference and is ignored.
 */
internal object SchemaRefs {
    const val REF = $$"$ref"
    private const val ID = $$"$id"
    private val DYNAMIC = setOf($$"$dynamicRef", $$"$recursiveRef")

    /** Keywords whose value is data, not a schema. */
    private val DATA = setOf("default", "example", "examples", "enum", "const")

    /**
     * Keys whose value maps names to schemas or other objects, such as the responses of an OpenAPI operation.
     *
     * A key in such a map is a name, never a keyword. A property named `default` is therefore still read as a schema.
     */
    private val NAMED =
        setOf("properties", "patternProperties", $$"$defs", "definitions", "dependentSchemas", "schemas", "responses")

    /**
     * Something in the source that a tool rejects.
     *
     * @property pointer the place of the object that holds the [keyword]
     * @property keyword the rejected keyword, such as `$ref`
     * @property value the value of the [keyword], as written
     */
    sealed interface Finding {
        val pointer: String
        val keyword: String
        val value: String

        /** A `$ref`, `$dynamicRef`, `$recursiveRef` or nested `$id` the tool does not follow (`RIALTO-S006`). */
        data class Unsupported(
            override val pointer: String,
            override val keyword: String,
            override val value: String,
        ) : Finding

        /** A `$ref` of a form that a tool follows, but that points at nothing or is encoded wrong (`RIALTO-S002`). */
        data class Dangling(
            override val pointer: String,
            override val value: String,
        ) : Finding {
            override val keyword: String get() = REF
        }
    }

    /**
     * Returns the pointer that a `$ref` with this [value] refers to in the document.
     *
     * [value] is a URI, so the pointer is percent-decoded. The result is null when a tool does not follow such a
     * `$ref`, or when the percent-encoding is wrong. The place itself may still be missing from the document.
     */
    fun target(value: String): String? = if (follows(value)) JsonPointer.ofFragment(value.substring(1)) else null

    /**
     * Checks whether a tool follows a `$ref` with this [value]. It only follows a pointer from the root of the
     * document.
     */
    private fun follows(value: String): Boolean = value == "#" || value.startsWith("#/")

    /**
     * Returns what a tool rejects in everything that [pointer] reaches in [document], in the order found.
     *
     * The list is empty when nothing is rejected, and also when [pointer] does not exist in [document].
     */
    fun reached(
        document: LocatedDocument,
        pointer: String,
    ): List<Finding> = Search(document).from(pointer)

    /** One search through [document], with the findings so far and the places still to visit. */
    private class Search(
        private val document: LocatedDocument,
    ) {
        private val found = mutableListOf<Finding>()
        private val pending = ArrayDeque<String>()

        /**
         * Returns the findings, without duplicates, in everything that [pointer] reaches. Each place is visited once.
         */
        fun from(pointer: String): List<Finding> {
            val visited = mutableSetOf<String>()
            pending += pointer
            while (pending.isNotEmpty()) {
                val next = pending.removeFirst()
                if (visited.add(next)) {
                    document.at(next)?.let { walk(it, next, null) }
                }
            }

            return found.distinct()
        }

        private fun walk(
            node: JsonNode,
            pointer: String,
            parent: String?,
        ) {
            if (node.isArray) {
                node.values().forEachIndexed { index, element -> walk(element, "$pointer/$index", null) }
                return
            }

            // Under `properties` and the like a key is a name, so `default` there is a schema, not data.
            val names = parent in NAMED
            node.properties().forEach { (key, value) ->
                if (!names && value.isString) {
                    keyword(key, value.asString(), pointer)
                }

                if (names || key !in DATA) {
                    walk(value, pointer + JsonPointer.of(key), key.takeUnless { names })
                }
            }
        }

        private fun keyword(
            key: String,
            value: String,
            pointer: String,
        ) {
            when {
                key == REF -> {
                    val target = target(value)
                    when {
                        !follows(value) -> found += Finding.Unsupported(pointer, key, value)
                        target == null || document.at(target) == null -> found += Finding.Dangling(pointer, value)
                        else -> pending += target
                    }
                }
                key in DYNAMIC -> {
                    found += Finding.Unsupported(pointer, key, value)
                }
                // The root may name the document; an `$id` below it starts another document inside this one.
                key == ID && pointer.isNotEmpty() -> {
                    found += Finding.Unsupported(pointer, key, value)
                }
            }
        }
    }
}
