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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Mapping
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
    /** The source properties whose value follows from a variant, so no entry needs to map them (K2.8, M3.10). */
    val sourceConstants: Set<String> = contract.discriminatorsOf(source) + constantsOf(source)

    /** The target properties whose value follows from a variant, so no entry needs to map them (K2.8, M3.10). */
    val targetConstants: Set<String> = contract.discriminatorsOf(target) + constantsOf(target)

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
                    side.variantOf +
                        side.discriminators
                }
            }
        }
}
