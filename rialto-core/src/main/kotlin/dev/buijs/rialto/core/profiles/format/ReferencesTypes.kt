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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.validation.Pointer

/**
 * Returns the references of the `types` section.
 *
 * These are the variants of a union, the source of a projection, and the events that a transition rule emits.
 * [FormatTypeExpressionChecks] checks the named types inside type expressions. [FormatPropertyPathChecks] checks the
 * paths of a projection.
 */
internal fun Contract.typeReferences(): List<Reference> =
    collectReferences {
        types.forEach { (name, type) ->
            val at = Pointer.of(ContractKeys.TYPES, name)
            when (type) {
                is TypeDecl.Union -> {
                    type.variants.forEach { (value, variant) -> type(variant, at / ContractKeys.VARIANTS / value) }
                }
                is TypeDecl.Projection -> {
                    type(type.source, at / ContractKeys.SOURCE)
                }
                is TypeDecl.Entity -> {
                    type.transitions?.rules?.forEach { (rule, declaration) ->
                        each(
                            kind = ReferenceKind.EVENT,
                            names = declaration.emits,
                            at = at / ContractKeys.TRANSITIONS / ContractKeys.RULES / rule / ContractKeys.EMITS,
                        )
                    }
                }
                is TypeDecl.Value, is TypeDecl.Enum -> {
                    // No references of their own.
                }
            }
        }
    }

/**
 * Returns the references of the `shapes` section.
 *
 * These are the source type of each shape and the shape that a property uses. [FormatPropertyPathChecks] checks whether
 * each property exists on the source.
 */
internal fun Contract.shapeReferences(): List<Reference> =
    collectReferences {
        shapes.forEach { (name, shape) ->
            val at = Pointer.of(ContractKeys.SHAPES, name)
            type(shape.source, at / ContractKeys.SOURCE)
            shape.properties.forEach { (property, declaration) ->
                name(
                    kind = ReferenceKind.SHAPE,
                    name = declaration.shape,
                    at = at / ContractKeys.PROPERTIES / property / ContractKeys.SHAPE,
                )
            }
        }
    }
