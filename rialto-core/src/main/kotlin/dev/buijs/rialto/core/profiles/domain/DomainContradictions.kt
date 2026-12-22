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

import dev.buijs.rialto.core.api.model.Bounded
import dev.buijs.rialto.core.model.ContractKeys
import java.math.BigDecimal

/** The bounds that a property declares, by their key in the contract. */
internal typealias DomainBounds = Map<String, BigDecimal>

internal val Bounded.bounds: DomainBounds
    get() =
        boundsOf(
            ContractKeys.MIN_LENGTH to minLength?.toBigDecimal(),
            ContractKeys.MAX_LENGTH to maxLength?.toBigDecimal(),
            ContractKeys.MIN_ITEMS to minItems?.toBigDecimal(),
            ContractKeys.MAX_ITEMS to maxItems?.toBigDecimal(),
            ContractKeys.MINIMUM to minimum,
            ContractKeys.MAXIMUM to maximum,
            ContractKeys.EXCLUSIVE_MINIMUM to exclusiveMinimum,
            ContractKeys.EXCLUSIVE_MAXIMUM to exclusiveMaximum,
        )

private fun boundsOf(vararg bounds: Pair<String, BigDecimal?>): DomainBounds =
    buildMap { bounds.forEach { (key, bound) -> bound?.let { put(key, it) } } }

/**
 * A lower and an upper bound between which no value fits (D3.1).
 *
 * @property lower the key of the lower bound
 * @property upper the key of the upper bound
 */
internal data class DomainContradiction(
    val lower: String,
    val upper: String,
)

/** Returns every pair of a lower and an upper bound between which no value fits. */
internal fun DomainBounds.contradictions(): List<DomainContradiction> =
    PAIRS.filter { (lower, upper) ->
        val from =
            get(lower)
                ?: return@filter false

        val to =
            get(upper)
                ?: return@filter false

        // An exclusive bound admits no value at the bound itself.
        if (lower == ContractKeys.EXCLUSIVE_MINIMUM || upper == ContractKeys.EXCLUSIVE_MAXIMUM) {
            from >= to
        } else {
            from > to
        }
    }

private val PAIRS =
    listOf(
        DomainContradiction(ContractKeys.MIN_LENGTH, ContractKeys.MAX_LENGTH),
        DomainContradiction(ContractKeys.MIN_ITEMS, ContractKeys.MAX_ITEMS),
        DomainContradiction(ContractKeys.MINIMUM, ContractKeys.MAXIMUM),
        DomainContradiction(ContractKeys.MINIMUM, ContractKeys.EXCLUSIVE_MAXIMUM),
        DomainContradiction(ContractKeys.EXCLUSIVE_MINIMUM, ContractKeys.MAXIMUM),
        DomainContradiction(ContractKeys.EXCLUSIVE_MINIMUM, ContractKeys.EXCLUSIVE_MAXIMUM),
    )
