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

/** An owned property: the [owner] type, the [property] itself and the [entities] it owns. */
internal data class DomainOwned(
    val owner: String,
    val property: String,
    val entities: List<String>,
) {
    val pointer: Pointer
        get() = Pointer.of(ContractKeys.TYPES, owner, ContractKeys.PROPERTIES, property, ContractKeys.RELATION)
}

/**
 * Checks the rules of ownership over the [owned] properties of a contract (D3.4, `RIALTO-P048`).
 *
 * Each entity has one owner type, ownership forms no cycle, and no aggregate root is owned.
 */
internal class DomainOwnershipChecks(
    private val context: CheckContext,
    private val owned: List<DomainOwned>,
) {
    /** The entities each owner type owns, by owner type. */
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
     * A violation is reported once per entity, at the first property of the second owner type.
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
     * An owned entity must not own its owner, directly or through others; an entity that owns itself is a cycle too.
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

    /** Whether ownership leads from the type [from] to [target], directly or through others; true when equal. */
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
