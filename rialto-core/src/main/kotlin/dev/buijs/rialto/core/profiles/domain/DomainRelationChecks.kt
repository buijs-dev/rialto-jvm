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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyRelation
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the rules of `relation`.
 *
 * **Type.** A relation is only allowed on a property whose type, or element type, is an entity or a union of entities.
 * A `reference` is also allowed on a value object that is the identity type of exactly one entity. It is not allowed on
 * a collection of such value objects (D3.9, `RIALTO-P049`).
 *
 * **Value objects.** A property of a value object cannot be `owned`, because a value object owns nothing (D2.4,
 * `RIALTO-P048`).
 *
 * **Ownership.** The owned relations that pass these rules go to [DomainOwnershipChecks], which checks how they fit
 * together.
 */
internal class DomainRelationChecks(
    private val context: CheckContext,
) {
    private val contract: Contract = context.contract
    private val types = ContractTypes(contract)

    /**
     * A property with a relation.
     *
     * @property owner the type that declares the property
     * @property property the name of the property
     * @property declaration the declaration of the property
     * @property relation the relation that the property declares
     */
    private class Related(
        val owner: String,
        val property: String,
        val declaration: Property,
        val relation: PropertyRelation,
    ) {
        val pointer: Pointer
            get() = Pointer.of(ContractKeys.TYPES, owner, ContractKeys.PROPERTIES, property, ContractKeys.RELATION)
    }

    fun run() {
        val owned = related().mapNotNull { owned(it) }
        DomainOwnershipChecks(context, owned).run()
    }

    /** Returns every property with a relation, in the order of the contract. */
    private fun related(): List<Related> =
        contract.types.flatMap { (name, type) ->
            type.declared.mapNotNull { (property, declaration) ->
                declaration.relation?.let { Related(name, property, declaration, it) }
            }
        }

    /**
     * Returns the entities that [related] owns, and reports a relation that breaks a rule.
     *
     * @return the owned property, or null for a reference or a relation that breaks a rule
     */
    private fun owned(related: Related): DomainOwned? {
        val expression = related.declaration.typeExpression
        val entities = entities(expression.single)
        if (entities == null) {
            val identityReference = related.relation == PropertyRelation.REFERENCE && identityType(expression)
            if (!identityReference) {
                relationType(related)
            }

            return null
        }

        if (related.relation != PropertyRelation.OWNED) {
            return null
        }

        if (contract.types[related.owner] is TypeDecl.Value) {
            valueOwner(related)
            return null
        }

        return DomainOwned(related.owner, related.property, entities)
    }

    /** Reports that the type of [related] does not allow its relation (D3.9). */
    private fun relationType(related: Related) {
        val identity =
            if (related.relation == PropertyRelation.REFERENCE) ", or the identity type of exactly one entity" else ""
        context.error(
            code = Code.RELATION_TYPE,
            message =
                "'${related.owner}.${related.property}' of type '${related.declaration.type}' cannot be " +
                    "${related.relation.label}: a relation is to an entity or a union of entities$identity",
            pointer = related.pointer.text,
            requirement = "D3.9",
        )
    }

    /** Reports that [related] is owned by a value object (D2.4). */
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

    /**
     * Returns the entities that a property of [type] relates to, or null when [type] allows no relation to an entity.
     *
     * That is the entity itself, or every variant of a union of entities.
     *
     * @param type the type of one value, so for a collection the type of its elements
     */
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

    /** Returns the variants of a union of entities, or null when one of them is not an entity. */
    private fun union(union: TypeDecl.Union): List<String>? =
        union.variants.values
            .toList()
            .takeIf { variants -> variants.all { contract.types[it] is TypeDecl.Entity } }

    /**
     * Checks whether [type] is a value object that identifies exactly one entity.
     *
     * It identifies an entity when that entity has a single identity property, and the property has this type.
     */
    private fun identityType(type: TypeExpression): Boolean {
        val name = (type as? TypeExpression.Named)?.name
        val entities =
            contract.types.values.filterIsInstance<TypeDecl.Entity>().count { entity ->
                entity.identity.size == 1 && entity.properties[entity.identity.single()]?.type == name
            }

        return contract.types[name] is TypeDecl.Value && entities == 1
    }
}
