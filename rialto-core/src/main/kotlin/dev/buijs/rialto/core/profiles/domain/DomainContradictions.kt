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

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Bounded
import dev.buijs.rialto.core.utilities.orBug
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
 * Bounds that leave no value (D3.1).
 *
 * @property keys the keys of the bounds: a lower and an upper bound, or one bound that leaves no value on its own
 * @property reason why no value fits, as the rest of a sentence that starts with the property
 */
internal data class DomainContradiction(
    val keys: List<String>,
    val reason: String,
)

/**
 * Returns each bound, and each pair of a lower and an upper bound, that leaves no value.
 *
 * A bound that leaves no value on its own is not reported again with another bound.
 *
 * @param range the values of the type of the property, or null when a value lies between any two numbers
 */
internal fun DomainBounds.contradictions(range: DomainNumberRange?): List<DomainContradiction> {
    val outside = range?.let(::outside).orEmpty()
    val open = keys - outside.flatMap { it.keys }.toSet()
    return outside + PAIRS.filter { (lower, upper) -> lower in open && upper in open }.mapNotNull { between(it, range) }
}

/** Returns each bound that no value of [range] meets. */
private fun DomainBounds.outside(range: DomainNumberRange): List<DomainContradiction> =
    keys
        .filter { it in NUMBER_BOUNDS && edge(it, range) == null }
        .map { DomainContradiction(listOf(it), "has $it outside the values of ${range.type}") }

/** Returns the contradiction of a lower and an upper bound, or null when a value lies between them. */
private fun DomainBounds.between(
    pair: Pair<String, String>,
    range: DomainNumberRange?,
): DomainContradiction? {
    val (lower, upper) = pair
    val from = getValue(lower)
    val to = getValue(upper)
    // An exclusive bound admits no value at the bound itself.
    val crossed = if (lower in EXCLUSIVE || upper in EXCLUSIVE) from >= to else from > to
    return when {
        crossed -> DomainContradiction(pair.toList(), "has $lower above its $upper")
        range == null || lower !in NUMBER_BOUNDS -> null
        knownEdge(lower, range) <= knownEdge(upper, range) -> null
        else -> DomainContradiction(pair.toList(), "has no ${range.type} between its $lower and $upper")
    }
}

/** Returns the value of [range] that is closest to the bound [key] and meets it, or null when none does. */
private fun DomainBounds.edge(
    key: String,
    range: DomainNumberRange,
): BigDecimal? {
    val exclusive = key in EXCLUSIVE
    return if (key in LOWER) range.first(getValue(key), exclusive) else range.last(getValue(key), exclusive)
}

/** Returns the [edge] of the bound [key], which is not [outside] of [range]. */
private fun DomainBounds.knownEdge(
    key: String,
    range: DomainNumberRange,
): BigDecimal = edge(key, range).orBug("No ${range.type} meets the $key")

private val LOWER = setOf(ContractKeys.MINIMUM, ContractKeys.EXCLUSIVE_MINIMUM)

private val EXCLUSIVE = setOf(ContractKeys.EXCLUSIVE_MINIMUM, ContractKeys.EXCLUSIVE_MAXIMUM)

/** The bounds of a number. The other bounds count characters or elements. */
private val NUMBER_BOUNDS = LOWER + setOf(ContractKeys.MAXIMUM, ContractKeys.EXCLUSIVE_MAXIMUM)

/** Each lower bound with an upper bound of the same kind. */
private val PAIRS =
    listOf(
        ContractKeys.MIN_LENGTH to ContractKeys.MAX_LENGTH,
        ContractKeys.MIN_ITEMS to ContractKeys.MAX_ITEMS,
        ContractKeys.MINIMUM to ContractKeys.MAXIMUM,
        ContractKeys.MINIMUM to ContractKeys.EXCLUSIVE_MAXIMUM,
        ContractKeys.EXCLUSIVE_MINIMUM to ContractKeys.MAXIMUM,
        ContractKeys.EXCLUSIVE_MINIMUM to ContractKeys.EXCLUSIVE_MAXIMUM,
    )
