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
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.format.Pointer
import java.math.BigDecimal

/**
 * A property that contradicts itself (D3.1, `RIALTO-P047`): a lower bound above its upper bound, so no value fits,
 * or a default that its own type, nullability or declarative constraints reject. An authored `invariant` is not
 * checked: the tool cannot run it.
 */
internal class ContradictionChecks(
    private val context: CheckContext,
) {
    private val values = DefaultValues(context.contract)

    /** Checks the property [name] at [at]. */
    fun check(
        name: String,
        property: Property,
        at: Pointer,
    ) {
        bounds(name, property, at)
        val default = property.default ?: return
        val misfit = values.misfit(default.value, property)
        if (misfit != null) {
            context.error(
                code = Code.CONTRADICTORY_PROPERTY,
                message = "The default of '$name' does not fit the property: $misfit",
                pointer = (at / Keys.DEFAULT).text,
                requirement = "D3.1",
            )
        }
    }

    private fun bounds(
        name: String,
        property: Property,
        at: Pointer,
    ) {
        fun contradicts(
            lower: String,
            upper: String,
        ) = context.error(
            code = Code.CONTRADICTORY_PROPERTY,
            message = "'$name' declares $lower above its $upper: no value fits",
            pointer = (at / lower).text,
            requirement = "D3.1",
        )

        if (above(property.minLength, property.maxLength)) {
            contradicts("minLength", "maxLength")
        }

        if (above(property.minItems, property.maxItems)) {
            contradicts("minItems", "maxItems")
        }

        if (above(property.minimum, property.maximum)) {
            contradicts("minimum", "maximum")
        }

        // An exclusive bound admits no value at the bound itself.
        if (atOrAbove(property.minimum, property.exclusiveMaximum)) {
            contradicts("minimum", "exclusiveMaximum")
        }

        if (atOrAbove(property.exclusiveMinimum, property.maximum)) {
            contradicts("exclusiveMinimum", "maximum")
        }

        if (atOrAbove(property.exclusiveMinimum, property.exclusiveMaximum)) {
            contradicts("exclusiveMinimum", "exclusiveMaximum")
        }
    }

    private fun <T : Comparable<T>> above(
        lower: T?,
        upper: T?,
    ) = if (lower == null || upper == null) false else lower > upper

    private fun atOrAbove(
        lower: BigDecimal?,
        upper: BigDecimal?,
    ) = if (lower == null || upper == null) false else lower >= upper
}
