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

import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.CheckContext
import tools.jackson.databind.JsonNode

/**
 * Looks up whether two values have a mapping of their own among the entries of `mappings` (M4.1).
 *
 * A mapping from `X` toward `Y` is one of these entries:
 * - `X` is the `source` and `Y` the `target`, with the direction `toTarget` or `both`.
 * - `Y` is the `source` and `X` the `target`, with the direction `toSource` or `both`.
 */
internal class MappingOwnEntries(
    private val context: CheckContext,
) {
    /** One side of an entry, as a contract type or shape, or as a schema in a loaded source. */
    sealed interface End {
        /** The contract type or shape [name]. */
        data class Contract(
            val name: String,
        ) : End {
            override fun toString(): String = name
        }

        /**
         * The schema [node], which [reference] names in findings.
         *
         * Two ends are equal when they hold the same schema, even when their references differ.
         */
        class OfSchema(
            val node: JsonNode,
            private val reference: String,
        ) : End {
            override fun equals(other: Any?): Boolean = other is OfSchema && other.node === node

            override fun hashCode(): Int = System.identityHashCode(node)

            override fun toString(): String = reference
        }
    }

    /**
     * Each pair of ends that an entry maps, from the first toward the second.
     *
     * The entries are read when the pairs are first needed.
     */
    private val mapped: Set<Pair<End, End>> by lazy {
        context.contract.mappings.flatMapTo(HashSet()) { mapping ->
            val source = end(mapping.source)
            val target = end(mapping.target)
            buildList {
                if (mapping.direction.towardTarget) {
                    add(source to target)
                }

                if (mapping.direction.towardSource) {
                    add(target to source)
                }
            }
        }
    }

    /** Returns whether an entry maps [from] toward [to]. */
    fun maps(
        from: End,
        to: End,
    ): Boolean = (from to to) in mapped

    /** Returns the end that [reference] names. The format checks already made sure that it resolves. */
    private fun end(reference: String): End =
        if ('#' in reference) {
            val node = context.sources.element(reference).orBug("The reference '$reference' points at nothing")
            End.OfSchema(node, reference)
        } else {
            End.Contract(reference)
        }

    companion object {
        /** Returns the end for [schema], which a `$ref` in the document of [side] points at. */
        fun schema(
            side: MappingSide.External,
            schema: Schema.At,
        ): End = End.OfSchema(schema.node, side.reference.substringBefore('#') + schema.reference)
    }
}
