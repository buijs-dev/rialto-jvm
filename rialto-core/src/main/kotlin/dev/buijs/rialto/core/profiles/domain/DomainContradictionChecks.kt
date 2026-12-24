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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.ShapeProperty
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Reports a property that contradicts itself (D3.1, `RIALTO-P047`).
 *
 * A property does so when its bounds leave no value of its type, see [DomainBounds.contradictions]. It also does so when
 * its default does not fit its type, nullability or declarative constraints, see [DomainDefaults].
 *
 * An authored `invariant` is not checked, because the tool cannot run it.
 */
internal class DomainContradictionChecks(
    private val context: CheckContext,
) {
    private val values = DomainDefaults(context.contract)
    private val types = ContractTypes(context.contract)

    /** Checks the bounds and the default of the property [name] of a type, located at [at]. */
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
                pointer = (at / ContractKeys.DEFAULT).text,
                requirement = "D3.1",
            )
        }
    }

    /**
     * Checks the bounds of the shape property [name] together with those of its [source] property (D3.5).
     *
     * A bound of the shape replaces the same bound of the source. The other bounds of the source still apply.
     *
     * Only contradictions that involve a bound of the shape are reported. The finding points at the first bound that the
     * shape declares, where a lower bound comes before an upper bound.
     */
    fun check(
        name: String,
        shape: ShapeProperty,
        source: Property,
        at: Pointer,
    ) {
        val own = shape.bounds
        (source.bounds + own).contradictions(rangeOf(source)).forEach { found ->
            val key = found.keys.firstOrNull { it in own }
            if (key != null) {
                contradicts(name, found, at / key)
            }
        }
    }

    private fun bounds(
        name: String,
        property: Property,
        at: Pointer,
    ) = property.bounds.contradictions(rangeOf(property)).forEach { contradicts(name, it, at / it.keys.first()) }

    /** Returns the values that the number type of [property] has, also when a value object wraps that type. */
    private fun rangeOf(property: Property): DomainNumberRange? =
        types.scalarOf(property.typeExpression)?.let(DomainNumberRange::of)

    private fun contradicts(
        name: String,
        found: DomainContradiction,
        at: Pointer,
    ) = context.error(
        code = Code.CONTRADICTORY_PROPERTY,
        message = "'$name' ${found.reason}: no value fits",
        pointer = at.text,
        requirement = "D3.1",
    )
}
