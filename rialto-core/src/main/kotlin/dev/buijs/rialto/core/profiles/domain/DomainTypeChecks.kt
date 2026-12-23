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
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the rules for entities and unions.
 *
 * **Identity.** Each identity property must be a property of the entity, and must not lead back to the entity (D2.2,
 * `RIALTO-P001`).
 *
 * **Variants.** The variants of a union must all be entities or all be value objects. Entity variants must share one
 * identity type, and no variant may wrap a scalar (D2.6, `RIALTO-P002`).
 *
 * **Discriminator.** Each variant must have only one discriminator value. A variant that declares the discriminator
 * must declare it as a string (K2.8, `RIALTO-P012`).
 */
internal class DomainTypeChecks(
    private val context: CheckContext,
) {
    private val types = context.contract.types
    private val identities = DomainIdentities(context.contract)

    fun run() {
        types.forEach { (name, type) ->
            when (type) {
                is TypeDecl.Entity -> identity(name, type)
                is TypeDecl.Union -> union(name, type)
                else -> Unit
            }
        }
    }

    private fun identity(
        name: String,
        entity: TypeDecl.Entity,
    ) {
        entity.identity.forEachIndexed { index, property ->
            val problem =
                when {
                    property !in entity.properties -> "is not one of its properties"
                    identities.leadsBack(name, property) -> "leads back to '$name' itself, so it identifies nothing"
                    else -> null
                }

            if (problem != null) {
                context.error(
                    code = Code.MISSING_IDENTITY,
                    message = "Identity '$property' of '$name' $problem",
                    pointer = Pointer.of(ContractKeys.TYPES, name, ContractKeys.IDENTITY, index).text,
                    requirement = "D2.2",
                )
            }
        }
    }

    private fun union(
        name: String,
        union: TypeDecl.Union,
    ) {
        val at = Pointer.of(ContractKeys.TYPES, name, ContractKeys.VARIANTS)
        // An unknown variant was reported as a reference.
        val variants = union.variants.values.mapNotNull { types[it] }
        val entities = variants.filterIsInstance<TypeDecl.Entity>()
        if (entities.size != variants.size && variants.any { it !is TypeDecl.Value }) {
            val kinds = variants.map { it.kind }.toSortedSet()
            context.error(
                code = Code.UNION_VARIANTS,
                message = "The variants of '$name' must all be entities or all value objects, not $kinds",
                pointer = at.text,
                requirement = "D2.6",
            )
        } else {
            identityTypes(name, entities, at)
        }

        wrappers(name, union, at)
        discriminator(union)
        variantTwice(name, union, at)
    }

    /**
     * Checks that no variant wraps a scalar.
     *
     * A variant must be an object, because it holds the discriminator (K2.8).
     */
    private fun wrappers(
        name: String,
        union: TypeDecl.Union,
        at: Pointer,
    ) {
        union.variants
            .filterValues { (types[it] as? TypeDecl.Value)?.wraps != null }
            .forEach { (value, variant) ->
                context.error(
                    code = Code.UNION_VARIANTS,
                    message =
                        "Variant '$variant' of '$name' wraps a scalar, which cannot hold the discriminator " +
                            "'${union.discriminator}': a variant is an object",
                    pointer = (at / value).text,
                    requirement = "D2.6",
                )
            }
    }

    /**
     * Checks that the entity variants of a union share one identity type.
     *
     * That is the case when their identity properties have the same types in the same order. The names may differ.
     */
    private fun identityTypes(
        name: String,
        variants: List<TypeDecl.Entity>,
        at: Pointer,
    ) {
        val identities = variants.map { entity -> entity.identity.map { entity.properties[it]?.type } }
        // Compared as types, because `map<string, int32>` may be written without the space.
        val distinct = identities.map { types -> types.map { it?.let(TypeExpression::parse) } }.toSet()
        if (distinct.size > 1) {
            context.error(
                code = Code.UNION_VARIANTS,
                message = "The entity variants of '$name' do not share one identity type: ${identities.toSet()}",
                pointer = at.text,
                requirement = "D2.6",
            )
        }
    }

    /**
     * Checks that a variant does not declare the discriminator as anything other than a `string`.
     *
     * A variant need not declare the discriminator at all.
     */
    private fun discriminator(union: TypeDecl.Union) {
        union.variants.values.distinct().forEach { variant ->
            // The format checks found each variant declared.
            val declared = types.getValue(variant).declared[union.discriminator]
            if (declared != null && declared.type != TypeExpression.Scalar.STRING) {
                context.error(
                    code = Code.DISCRIMINATOR,
                    message =
                        "'$variant' declares the discriminator '${union.discriminator}' as '${declared.type}', " +
                            "not as a string",
                    pointer =
                        Pointer
                            .of(
                                ContractKeys.TYPES,
                                variant,
                                ContractKeys.PROPERTIES,
                                union.discriminator,
                                ContractKeys.TYPE,
                            ).text,
                    requirement = "K2.8",
                )
            }
        }
    }

    /** Checks that no type is the variant of more than one discriminator value. */
    private fun variantTwice(
        name: String,
        union: TypeDecl.Union,
        at: Pointer,
    ) {
        val seen = mutableSetOf<String>()
        union.variants.forEach { (value, variant) ->
            if (!seen.add(variant)) {
                context.error(
                    code = Code.DISCRIMINATOR,
                    message = "'$variant' is the variant of two values of '$name'; each variant has one value",
                    pointer = (at / value).text,
                    requirement = "K2.8",
                )
            }
        }
    }
}
