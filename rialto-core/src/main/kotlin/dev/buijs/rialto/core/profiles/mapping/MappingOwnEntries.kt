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

import dev.buijs.rialto.core.api.sources.Schema
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.CheckContext
import tools.jackson.databind.JsonNode

/**
 * The entries of `mappings`, to find the mapping of its own between two values (M4.1).
 *
 * A mapping of its own from `X` toward `Y` is an entry with `X` as `source` and `Y` as `target` that declares
 * `toTarget` or `both`, or one with `Y` as `source` and `X` as `target` that declares `toSource` or `both`.
 */
internal class MappingOwnEntries(
    private val context: CheckContext,
) {
    /** A value that an entry maps: a type or shape of the contract, or a schema in a loaded source. */
    sealed interface End {
        /** The type or shape [name]. */
        data class Contract(
            val name: String,
        ) : End {
            override fun toString(): String = name
        }

        /** The schema [node], at [reference]; two references to one schema are the same end. */
        class OfSchema(
            val node: JsonNode,
            private val reference: String,
        ) : End {
            override fun equals(other: Any?): Boolean = other is OfSchema && other.node === node

            override fun hashCode(): Int = System.identityHashCode(node)

            override fun toString(): String = reference
        }
    }

    /** Each pair of ends that an entry maps, from the first toward the second; read when first asked. */
    private val mapped: Set<Pair<End, End>> by lazy {
        context.contract.mappings.flatMapTo(HashSet()) { mapping ->
            val source = end(mapping.source)
            val target = end(mapping.target)
            buildList {
                if (mapping.direction != ContractValues.TO_SOURCE) {
                    add(source to target)
                }

                if (mapping.direction != ContractValues.TO_TARGET) {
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

    /** Returns the end a side of an entry names; the format checks resolved each reference to a schema. */
    private fun end(reference: String): End =
        if ('#' in reference) {
            End.OfSchema(context.sources.element(reference)!!, reference)
        } else {
            End.Contract(reference)
        }

    companion object {
        /** Returns the end of [schema], which a schema of the source of [side] points at. */
        fun schema(
            side: MappingSide.External,
            schema: Schema.At,
        ): End = End.OfSchema(schema.node, side.reference.substringBefore('#') + schema.reference)
    }
}
