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
 * Follows the `$ref`s of a source document the way a tool does (K1.12), and finds the ones it cannot follow.
 *
 * Only a JSON Pointer from the root of the same document, `#` or `#/…`, is followed. Everything else (a reference to
 * another document or by the document's own `$id`, an anchor `#name`, a `$dynamicRef` or `$recursiveRef`) resolves
 * differently per dialect and resolver, so it is not followed. An `$id` below the root is rejected too.
 *
 * A contract only depends on the parts of a source it reaches: what is under the place a reference points at, and,
 * through each `$ref` that is followed, what is under the place that one points at. [reached] lists what a tool
 * rejects in those parts; parts no reference reaches are not checked, so an AsyncAPI document may well refer to Avro
 * schemas elsewhere. Data in a schema, such as a `default` or an `example`, is no schema: a `$ref` in it is not
 * followed.
 */
internal object SchemaRefs {
    const val REF = $$"$ref"
    private const val ID = $$"$id"
    private val DYNAMIC = setOf($$"$dynamicRef", $$"$recursiveRef")

    /** Keywords whose value is data, not a schema. */
    private val DATA = setOf("default", "example", "examples", "enum", "const")

    /**
     * Keys whose value maps names onto schemas or other objects, such as the responses of an OpenAPI operation.
     *
     * A key in such a map is a name, never a keyword, so a property named `default` is still walked as a schema.
     */
    private val NAMED =
        setOf("properties", "patternProperties", $$"$defs", "definitions", "dependentSchemas", "schemas", "responses")

    /** Something a tool rejects at [pointer] in the source: the [keyword] with its [value] as written. */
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

        /** A `$ref` the tool follows, to a place the document lacks or with a wrong encoding (`RIALTO-S002`). */
        data class Dangling(
            override val pointer: String,
            override val value: String,
        ) : Finding {
            override val keyword: String get() = REF
        }
    }

    /**
     * Returns the pointer within the document that a `$ref` of [value] points at, percent-decoded as [value] is a URI.
     *
     * It is null when the tool does not follow the `$ref`, or when it is encoded wrong and so points at nothing.
     */
    fun target(value: String): String? = if (follows(value)) JsonPointer.ofFragment(value.substring(1)) else null

    /** Checks whether a tool follows a `$ref` of [value]: a pointer from the root of the same document. */
    private fun follows(value: String): Boolean = value == "#" || value.startsWith("#/")

    /** Returns what a tool rejects in the parts of [document] that the place [pointer] reaches, in the order found. */
    fun reached(
        document: LocatedDocument,
        pointer: String,
    ): List<Finding> = Search(document).from(pointer)

    /** One search through [document]: what a tool rejects in it so far, and the places still to visit. */
    private class Search(
        private val document: LocatedDocument,
    ) {
        private val found = mutableListOf<Finding>()
        private val pending = ArrayDeque<String>()

        /** Returns the findings in everything the place [pointer] reaches, each place once, without repeats. */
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
