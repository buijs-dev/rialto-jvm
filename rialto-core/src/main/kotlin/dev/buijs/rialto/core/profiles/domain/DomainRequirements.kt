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

import dev.buijs.rialto.core.api.capabilities.Requirement
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.Shape
import dev.buijs.rialto.core.api.model.ShapeUpdateStrategy
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.Pointer

/** Finds the domain capabilities that the types and shapes use. */
internal fun domainRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.DOMAIN) {
        contract.types.forEach { (name, type) -> type(Pointer.of(ContractKeys.TYPES, name), type) }
        contract.shapes.forEach { (name, shape) -> shape(Pointer.of(ContractKeys.SHAPES, name), shape) }
    }

private fun RequirementCollector.type(
    at: Pointer,
    type: TypeDecl,
) {
    when (type) {
        is TypeDecl.Entity -> add("entity", at)
        is TypeDecl.Value -> add("value-object", at)
        is TypeDecl.Projection -> add("projection", at)
        is TypeDecl.Union -> add("union", at)
        is TypeDecl.Enum -> Unit
    }

    type.declared.forEach { (property, declaration) -> property(at / ContractKeys.PROPERTIES / property, declaration) }
}

private fun RequirementCollector.property(
    at: Pointer,
    declaration: Property,
) {
    if (declaration.relation != null) {
        add("relationship", at / ContractKeys.RELATION)
    }

    if (declaration.requiredWhen.isNotEmpty() || declaration.absentWhen.isNotEmpty()) {
        add("conditional", at)
    }

    if (declaration.minimumOf != null || declaration.maximumOf != null) {
        add("relative-bound", at)
    }
}

private fun RequirementCollector.shape(
    at: Pointer,
    shape: Shape,
) {
    add("shape", at)
    if (shape.partial || shape.strategy == ShapeUpdateStrategy.MERGE_PATCH) {
        add("shape.partial", at)
    }

    shape.properties.filterValues { it.provider != null }.keys.forEach {
        add("value-provider", at / ContractKeys.PROPERTIES / it / ContractKeys.PROVIDER)
    }
}
