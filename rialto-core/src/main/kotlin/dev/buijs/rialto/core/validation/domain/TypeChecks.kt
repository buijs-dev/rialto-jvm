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
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.format.Pointer

/**
 * The rules of the kinds of type: an entity's identity is among its properties (D2.2, `RIALTO-P001`), the variants
 * of a union are of one kind with one identity type (D2.6, `RIALTO-P002`), and each variant has one discriminator
 * value and declares the discriminator, if at all, as a string (K2.8, `RIALTO-P012`).
 */
internal class TypeChecks(
    private val context: CheckContext,
) {
    private val types = context.contract.types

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
            if (property !in entity.properties) {
                context.error(
                    code = Code.MISSING_IDENTITY,
                    message = "Identity '$property' of '$name' is not one of its properties",
                    pointer = Pointer.of(Keys.TYPES, name, Keys.IDENTITY, index).text,
                    requirement = "D2.2",
                )
            }
        }
    }

    private fun union(
        name: String,
        union: TypeDecl.Union,
    ) {
        val at = Pointer.of(Keys.TYPES, name, Keys.VARIANTS)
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

        discriminator(union)
        variantTwice(name, union, at)
    }

    /** The entity variants of a union share one identity type: the types of their identity properties are equal. */
    private fun identityTypes(
        name: String,
        variants: List<TypeDecl.Entity>,
        at: Pointer,
    ) {
        val identities = variants.map { entity -> entity.identity.map { entity.properties[it]?.type } }.toSet()
        if (identities.size > 1) {
            context.error(
                code = Code.UNION_VARIANTS,
                message = "The entity variants of '$name' do not share one identity type: $identities",
                pointer = at.text,
                requirement = "D2.6",
            )
        }
    }

    /** A variant need not declare the discriminator; when it does, it is a `string`. */
    private fun discriminator(union: TypeDecl.Union) {
        union.variants.values.distinct().forEach { variant ->
            val properties =
                when (val type = types[variant]) {
                    is TypeDecl.Entity -> type.properties
                    is TypeDecl.Value -> type.properties
                    else -> emptyMap()
                }

            val declared = properties[union.discriminator]
            if (declared != null && declared.type != STRING) {
                context.error(
                    code = Code.DISCRIMINATOR,
                    message =
                        "'$variant' declares the discriminator '${union.discriminator}' as '${declared.type}', " +
                            "not as a string",
                    pointer = Pointer.of(Keys.TYPES, variant, Keys.PROPERTIES, union.discriminator, Keys.TYPE).text,
                    requirement = "K2.8",
                )
            }
        }
    }

    /** Each variant is a different type, so that it has one discriminator value. */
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

    private companion object {
        const val STRING = "string"
    }
}
