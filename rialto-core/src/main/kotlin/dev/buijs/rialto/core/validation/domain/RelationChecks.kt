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

package dev.buijs.rialto.core.validation.domain

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Relation
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.format.Pointer

/**
 * The rules of `relation`:
 * - it is on a property whose type, or element type, is an entity or a union of entities, or, for `reference`, a
 *   value that is the identity type of exactly one entity (D3.9, `RIALTO-P049`);
 * - ownership has one owner type per entity, no cycle and no owned aggregate root, and a value object owns nothing
 *   (D2.4, D3.4, `RIALTO-P048`).
 *
 * Ownership is only judged on relations that pass the first rule.
 */
internal class RelationChecks(
    private val context: CheckContext,
) {
    private val contract: Contract = context.contract
    private val types = ContractTypes(contract)

    /** An owned property: the [owner] type, the [property] and the entities it owns. */
    private data class Owned(
        val owner: String,
        val property: String,
        val entities: List<String>,
    ) {
        val pointer: Pointer get() = Pointer.of(Keys.TYPES, owner, Keys.PROPERTIES, property, Keys.RELATION)
    }

    fun run() {
        val owned = mutableListOf<Owned>()
        contract.types.forEach { (name, type) ->
            val properties =
                when (type) {
                    is TypeDecl.Entity -> type.properties
                    is TypeDecl.Value -> type.properties
                    else -> emptyMap()
                }

            properties.forEach { (property, declaration) ->
                val relation = declaration.relation ?: return@forEach
                val entities = entities(declaration.typeExpression.single)
                val at = Pointer.of(Keys.TYPES, name, Keys.PROPERTIES, property, Keys.RELATION)
                val identityReference = relation == Relation.REFERENCE && identityType(declaration.typeExpression)
                if (entities == null && !identityReference) {
                    context.error(
                        code = Code.RELATION_TYPE,
                        message =
                            "'$name.$property' of type '${declaration.type}' cannot be ${relation.label}: " +
                                "a relation is to an entity or a union of entities" +
                                (
                                    if (relation == Relation.REFERENCE) {
                                        ", or the identity type of exactly one entity"
                                    } else {
                                        ""
                                    }
                                ),
                        pointer = at.text,
                        requirement = "D3.9",
                    )
                } else if (relation == Relation.OWNED && type is TypeDecl.Value) {
                    context.error(
                        code = Code.OWNERSHIP,
                        message = "'$name.$property' is owned, but '$name' is a value object, which owns nothing",
                        pointer = at.text,
                        hint = "A property of a value object may be relation: reference",
                        requirement = "D2.4",
                    )
                } else if (relation == Relation.OWNED) {
                    owned += Owned(name, property, entities!!)
                }
            }
        }

        owners(owned)
        cycles(owned)
        roots(owned)
    }

    /** The entities a property of [type] relates to: the entity, or each variant of a union of entities. */
    private fun entities(type: TypeExpression): List<String>? =
        when (val declaration = types.declarationOf(type)) {
            is TypeDecl.Entity -> {
                type.names()
            }
            is TypeDecl.Union -> {
                union(declaration)
            }
            else -> {
                null
            }
        }

    /** The variants of a union of entities, or null when one is not an entity. */
    private fun union(union: TypeDecl.Union): List<String>? =
        union.variants.values
            .toList()
            .takeIf { variants -> variants.all { contract.types[it] is TypeDecl.Entity } }

    /** Whether [type] is a value that is the type of the single identity property of exactly one entity. */
    private fun identityType(type: TypeExpression): Boolean {
        val name = (type as? TypeExpression.Named)?.name
        val entities =
            contract.types.values.filterIsInstance<TypeDecl.Entity>().count { entity ->
                entity.identity.size == 1 && entity.properties[entity.identity.single()]?.type == name
            }

        return contract.types[name] is TypeDecl.Value && entities == 1
    }

    /** An entity is owned through properties of one type only. */
    private fun owners(owned: List<Owned>) {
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

    /** Ownership forms no cycle: an owned entity does not own, directly or through others, its owner. */
    private fun cycles(owned: List<Owned>) {
        val edges = owned.groupBy({ it.owner }, { it.entities }).mapValues { (_, lists) -> lists.flatten().toSet() }

        fun reaches(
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

    /** An owned entity is not the root of an aggregate of its own. */
    private fun roots(owned: List<Owned>) {
        owned.forEach { property ->
            property.entities.filter { (contract.types[it] as TypeDecl.Entity).aggregateRoot }.forEach { root ->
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
