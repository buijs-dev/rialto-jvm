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

import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.api.Requirement
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.capabilities.selectedProperties
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Mapping
import dev.buijs.rialto.core.model.api.MappingDirection
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.ShapeUpdateStrategy
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.Pointer

/** Returns the mapping capabilities that each mapping entry and the properties of its contract sides need. */
internal fun mappingRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.MAPPING) {
        contract.mappings.forEachIndexed { index, mapping ->
            collectMapping(contract, Pointer.of(ContractKeys.MAPPINGS, index), mapping)
        }
    }

private fun RequirementCollector.collectMapping(
    contract: Contract,
    at: Pointer,
    mapping: Mapping,
) {
    if (mapping.direction == MappingDirection.BOTH) {
        add("direction.reverse", at / ContractKeys.DIRECTION)
    }

    if (mapping.variants.isNotEmpty()) {
        add(UNION, at / ContractKeys.VARIANTS)
    }

    collectProperties(at / ContractKeys.PROPERTIES, mapping)
    // The contract sides, each at its own key.
    val sides = listOf(ContractKeys.SOURCE to mapping.source, ContractKeys.TARGET to mapping.target)
    sides.filter { (_, name) -> '#' !in name }.forEach { (key, name) -> collectContractSide(contract, at / key, name) }
}

private fun RequirementCollector.collectProperties(
    at: Pointer,
    mapping: Mapping,
) {
    // A key into a schema is a name, also when it has a dot (M2.12).
    val keysArePaths = '#' !in mapping.target
    for ((name, property) in mapping.properties) {
        collectProperty(at / name, property)
        val hasPath = keysArePaths && '.' in name
        if (hasPath && property.source != null) {
            add("nested.path", at / name)
        }
    }
}

private fun RequirementCollector.collectProperty(
    at: Pointer,
    property: MappingProperty,
) {
    if (property.converter != null) {
        add("converter.external", at / ContractKeys.CONVERTER)
    }

    if (property.custom) {
        add("custom", at / ContractKeys.CUSTOM)
    }

    property.enumKey?.let { add("enum", at / it) }

    collectInputCapabilities(at, property)
}

/** Adds the capabilities for the duplicate policy and the presence flag of a property entry. */
private fun RequirementCollector.collectInputCapabilities(
    at: Pointer,
    property: MappingProperty,
) {
    if (property.onDuplicate != null) {
        add("collection.set", at / ContractKeys.ON_DUPLICATE)
    }

    // A presence flag reads a partial input (M3.11 needs M3.2).
    if (property.presence != null) {
        add("partial", at / ContractKeys.PRESENCE)
        add("presence", at / ContractKeys.PRESENCE)
    }
}

/**
 * Adds the capabilities that the contract side [name] of a mapping needs.
 *
 * They follow from the types of its properties and from the type or shape itself. The caller leaves out a side that
 * names an external schema with a `#`.
 */
private fun RequirementCollector.collectContractSide(
    contract: Contract,
    at: Pointer,
    name: String,
) {
    contract
        .selectedProperties(name)
        .values
        .flatMap { typeCapabilities(contract, it) }
        .forEach { add(it, at) }

    val shape = contract.shapes[name]
    val partial = shape?.partial == true || shape?.strategy == ShapeUpdateStrategy.MERGE_PATCH
    if (partial) {
        add("partial", at)
    }

    if (contract.types[name] is TypeDecl.Union) {
        add(UNION, at)
    }
}

/**
 * Returns the mapping capabilities that the type of [property] needs.
 *
 * A list needs `collection`, and a set or map also needs `collection.set`. Each named type in the type adds these:
 * - an enum adds `enum`
 * - a value object with `wraps` adds `wrapper`
 * - any other type adds `nested`, because it maps through a mapping of its own (M4.1)
 * - a union also adds `union`
 *
 * A type that cannot be parsed adds nothing.
 */
private fun typeCapabilities(
    contract: Contract,
    property: Property,
): Set<String> {
    val expression = TypeExpression.parse(property.type) ?: return emptySet()
    val found = mutableSetOf<String>()
    when (expression) {
        is TypeExpression.ListOf -> found += "collection"
        is TypeExpression.SetOf, is TypeExpression.MapOf -> found += setOf("collection", "collection.set")
        else -> Unit
    }

    expression.names().forEach { name ->
        when (val type = contract.types[name]) {
            is TypeDecl.Enum -> found += "enum"
            is TypeDecl.Value -> found += if (type.wraps != null) "wrapper" else "nested"
            is TypeDecl.Entity, is TypeDecl.Projection -> found += "nested"
            is TypeDecl.Union -> found += setOf("nested", UNION)
            null -> Unit
        }
    }

    return found
}

/** The capability of a union, which is `mapping.union` in full. */
private const val UNION = "union"
