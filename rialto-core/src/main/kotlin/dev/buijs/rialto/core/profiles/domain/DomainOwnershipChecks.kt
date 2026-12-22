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

package dev.buijs.rialto.core.profiles.domain

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * A property that owns entities.
 *
 * @property owner the type that declares the property
 * @property property the name of the property
 * @property entities the entities that the property owns
 */
internal data class DomainOwned(
    val owner: String,
    val property: String,
    val entities: List<String>,
) {
    val pointer: Pointer
        get() = Pointer.of(ContractKeys.TYPES, owner, ContractKeys.PROPERTIES, property, ContractKeys.RELATION)
}

/**
 * Checks the ownership rules for all [owned] properties of a contract (D3.4, `RIALTO-P048`).
 *
 * Each entity has one owner type, ownership forms no cycle, and no aggregate root is owned.
 */
internal class DomainOwnershipChecks(
    private val context: CheckContext,
    private val owned: List<DomainOwned>,
) {
    /** The entities that each type owns, by the name of the owner. */
    private val edges =
        owned.groupBy({ it.owner }, { it.entities }).mapValues { (_, lists) -> lists.flatten().toSet() }

    fun run() {
        owners()
        cycles()
        roots()
    }

    /**
     * Checks that each entity is owned through properties of one type only.
     *
     * Each entity is reported at most once, at the first property of its second owner type.
     */
    private fun owners() {
        owned
            .flatMap { property -> property.entities.map { it to property } }
            .groupBy({ it.first }, { it.second })
            .forEach { (entity, properties) ->
                val types = properties.map { it.owner }.distinct()
                if (types.size > 1) {
                    context.error(
                        code = Code.OWNERSHIP,
                        message = "'$entity' is owned through properties of more than one type: $types",
                        pointer = properties.first { it.owner == types[1] }.pointer.text,
                        hint = "Own it from one type, and refer to it from the others with relation: reference",
                        requirement = "D3.4",
                    )
                }
            }
    }

    /**
     * Checks that ownership forms no cycle.
     *
     * An entity must not own its owner, directly or through other entities. An entity that owns itself is also a cycle.
     */
    private fun cycles() {
        owned.forEach { property ->
            if (property.entities.any { reaches(it, property.owner) }) {
                context.error(
                    code = Code.OWNERSHIP,
                    message =
                        "'${property.owner}.${property.property}' owns an entity that owns '${property.owner}' " +
                            "again: ownership forms a cycle",
                    pointer = property.pointer.text,
                    requirement = "D3.4",
                )
            }
        }
    }

    /**
     * Checks whether [from] owns [target], directly or through other entities.
     *
     * The result is also true when both are the same type.
     */
    private fun reaches(
        from: String,
        target: String,
    ): Boolean {
        val seen = mutableSetOf<String>()
        val pending = ArrayDeque(listOf(from))
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            if (next == target) {
                return true
            }

            if (seen.add(next)) {
                pending += edges[next].orEmpty()
            }
        }

        return false
    }

    /** Checks that no owned entity is an aggregate root. */
    private fun roots() {
        val types = context.contract.types
        owned.forEach { property ->
            property.entities.filter { (types[it] as TypeDecl.Entity).aggregateRoot }.forEach { root ->
                context.error(
                    code = Code.OWNERSHIP,
                    message = "'${property.owner}.${property.property}' owns '$root', which is an aggregate root",
                    pointer = property.pointer.text,
                    hint = "Refer to an aggregate root with relation: reference",
                    requirement = "D3.4",
                )
            }
        }
    }
}
