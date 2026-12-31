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

import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Mapping
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.validation.Pointer

/**
 * One entry of `mappings` with its two sides resolved, as the mapping checks read it.
 *
 * @property at the place of the entry in the contract
 */
internal class MappingEntry(
    val mapping: Mapping,
    val source: MappingSide,
    val target: MappingSide,
    val at: Pointer,
    contract: Contract,
) {
    /**
     * The keys that lead into a property of the contract type on the target side, such as `address.city` (M2.10).
     *
     * A key with a dot is no path when the target is a schema, nor when it is the name of an external property that only
     * the source has (M2.12).
     */
    val pathKeys: Set<String> =
        mapping.properties
            .filter { (key, property) -> isTargetPathKey(key, property) }
            .keys

    /** The steps of each key that names a property of the target. */
    val targetSteps: Set<List<String>> =
        mapping.properties.keys
            .filter { target is MappingSide.External || '.' !in it || it in pathKeys }
            .map(target::stepsOf)
            .toSet()

    /** The source properties whose value follows from a variant, so no entry needs to map them (K2.8, M3.10). */
    val sourceConstants: Set<String> = contract.discriminatorsOf(source.reference) + constantsOf(source)

    /** The target properties whose value follows from a variant, so no entry needs to map them (K2.8, M3.10). */
    val targetConstants: Set<String> = contract.discriminatorsOf(target.reference) + constantsOf(target)

    /**
     * Whether this is a union mapping (M3.10), which maps each variant by a mapping of its own.
     *
     * It is one when a side is a union of the contract, or when both sides are union schemas. A single union schema is
     * not enough, because the other side may be a type with only the shared properties of the variants.
     */
    val betweenUnions: Boolean = hasContractUnion() || hasOnlySchemaUnions()

    private fun isTargetPathKey(
        key: String,
        property: MappingProperty,
    ): Boolean {
        if ('.' !in key || target !is MappingSide.Internal) {
            return false
        }

        val belongsToExternalSource = property.storedVersion || (property.custom && key in source.names)
        return !belongsToExternalSource
    }

    private fun hasContractUnion(): Boolean = isContractUnion(source) || isContractUnion(target)

    private fun hasOnlySchemaUnions(): Boolean = isSchemaUnion(source) && isSchemaUnion(target)

    private fun isContractUnion(side: MappingSide): Boolean = side is MappingSide.Internal && side.union != null

    private fun isSchemaUnion(side: MappingSide): Boolean = side is MappingSide.External && side.schema.union

    /**
     * Returns the discriminators of the schema [side] whose value is already known.
     *
     * These are the discriminators of the unions that the schema is a variant of. When the entry declares `variants`,
     * the discriminator of the schema itself is included, because `variants` gives its value.
     *
     * The result is empty for a contract side, which [discriminatorsOf] handles.
     */
    private fun constantsOf(side: MappingSide): Set<String> =
        when (side) {
            is MappingSide.Internal -> {
                emptySet()
            }
            is MappingSide.External -> {
                if (mapping.variants.isEmpty()) {
                    side.variantOf
                } else {
                    side.variantOf + side.discriminators
                }
            }
        }
}
