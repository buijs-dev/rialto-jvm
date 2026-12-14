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

import dev.buijs.rialto.core.model.Bounded
import dev.buijs.rialto.core.model.Keys
import java.math.BigDecimal

/** The bounds a property declares, by their key. */
internal typealias Bounds = Map<String, BigDecimal>

internal val Bounded.bounds: Bounds
    get() =
        boundsOf(
            Keys.MIN_LENGTH to minLength?.toBigDecimal(),
            Keys.MAX_LENGTH to maxLength?.toBigDecimal(),
            Keys.MIN_ITEMS to minItems?.toBigDecimal(),
            Keys.MAX_ITEMS to maxItems?.toBigDecimal(),
            Keys.MINIMUM to minimum,
            Keys.MAXIMUM to maximum,
            Keys.EXCLUSIVE_MINIMUM to exclusiveMinimum,
            Keys.EXCLUSIVE_MAXIMUM to exclusiveMaximum,
        )

private fun boundsOf(vararg bounds: Pair<String, BigDecimal?>): Bounds =
    buildMap { bounds.forEach { (key, bound) -> bound?.let { put(key, it) } } }

/** A [lower] and an [upper] bound, by their keys, between which no value fits (D3.1). */
internal data class Contradiction(
    val lower: String,
    val upper: String,
)

/** Returns every pair of a lower and an upper bound in these bounds between which no value fits. */
internal fun Bounds.contradictions(): List<Contradiction> =
    PAIRS.filter { (lower, upper) ->
        val from =
            get(lower)
                ?: return@filter false

        val to =
            get(upper)
                ?: return@filter false

        // An exclusive bound admits no value at the bound itself.
        if (lower == Keys.EXCLUSIVE_MINIMUM || upper == Keys.EXCLUSIVE_MAXIMUM) {
            from >= to
        } else {
            from > to
        }
    }

private val PAIRS =
    listOf(
        Contradiction(Keys.MIN_LENGTH, Keys.MAX_LENGTH),
        Contradiction(Keys.MIN_ITEMS, Keys.MAX_ITEMS),
        Contradiction(Keys.MINIMUM, Keys.MAXIMUM),
        Contradiction(Keys.MINIMUM, Keys.EXCLUSIVE_MAXIMUM),
        Contradiction(Keys.EXCLUSIVE_MINIMUM, Keys.MAXIMUM),
        Contradiction(Keys.EXCLUSIVE_MINIMUM, Keys.EXCLUSIVE_MAXIMUM),
    )
