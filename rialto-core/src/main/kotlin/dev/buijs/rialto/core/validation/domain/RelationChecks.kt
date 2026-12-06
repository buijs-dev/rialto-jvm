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
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Relation
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * The rules of `relation`:
 * - it is on a property whose type, or element type, is an entity or a union of entities, or, for `reference`, a
 *   value that is the identity type of exactly one entity (D3.9, `RIALTO-P049`);
 * - a value object owns nothing (D2.4, `RIALTO-P048`), and ownership has one owner type per entity, no cycle and no
 *   owned aggregate root ([OwnershipChecks]).
 *
 * Ownership is only judged on relations that pass the first rule.
 */
internal class RelationChecks(
    private val context: CheckContext,
) {
    private val contract: Contract = context.contract
    private val types = ContractTypes(contract)

    /** A property with a relation: the type [owner] declares [property] as [declaration], with [relation]. */
    private class Related(
        val owner: String,
        val property: String,
        val declaration: Property,
        val relation: Relation,
    ) {
        val pointer: Pointer get() = Pointer.of(Keys.TYPES, owner, Keys.PROPERTIES, property, Keys.RELATION)
    }

    fun run() {
        val owned = related().mapNotNull { owned(it) }
        OwnershipChecks(context, owned).run()
    }

    /** Every property with a relation, in the order of the contract. */
    private fun related(): List<Related> =
        contract.types.flatMap { (name, type) ->
            type.declared.mapNotNull { (property, declaration) ->
                declaration.relation?.let { Related(name, property, declaration, it) }
            }
        }

    /** What [related] owns; null for a reference, and for a relation that breaks a rule: that is reported. */
    private fun owned(related: Related): Owned? {
        val expression = related.declaration.typeExpression
        val entities = entities(expression.single)
        val identityReference = related.relation == Relation.REFERENCE && identityType(expression)
        if (entities == null && !identityReference) {
            relationType(related)
            return null
        }

        if (related.relation != Relation.OWNED) {
            return null
        }

        if (contract.types[related.owner] is TypeDecl.Value) {
            valueOwner(related)
            return null
        }

        return Owned(related.owner, related.property, entities!!)
    }

    /** D3.9: the relation of [related] is to no entity, union of entities or, for a reference, identity type. */
    private fun relationType(related: Related) {
        val identity =
            if (related.relation == Relation.REFERENCE) ", or the identity type of exactly one entity" else ""
        context.error(
            code = Code.RELATION_TYPE,
            message =
                "'${related.owner}.${related.property}' of type '${related.declaration.type}' cannot be " +
                    "${related.relation.label}: a relation is to an entity or a union of entities$identity",
            pointer = related.pointer.text,
            requirement = "D3.9",
        )
    }

    /** D2.4: [related] is owned by a value object. */
    private fun valueOwner(related: Related) {
        context.error(
            code = Code.OWNERSHIP,
            message =
                "'${related.owner}.${related.property}' is owned, but '${related.owner}' is a value object, which " +
                    "owns nothing",
            pointer = related.pointer.text,
            hint = "A property of a value object may be relation: reference",
            requirement = "D2.4",
        )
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
}
