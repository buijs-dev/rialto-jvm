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

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.ShapeProperty
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Reports a property that contradicts itself (D3.1, `RIALTO-P047`).
 *
 * That is a property whose lower and upper bound leave no value that fits, or whose default is rejected by its own
 * type, nullability or declarative constraints (see [DomainDefaultChecks]). An authored `invariant` is not checked, since
 * the tool cannot run it.
 */
internal class DomainContradictionChecks(
    private val context: CheckContext,
) {
    private val values = DomainDefaultChecks(context.contract)

    /** Checks the bounds and the default of the type property [name] at [at]. */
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
     * Checks the bounds the shape property [name] declares at [at], combined with those of its [source] (D3.5).
     *
     * A value must meet both, so a bound of the shape replaces the same bound of the source and the other source
     * bounds still hold. Only contradictions that involve a bound of the shape are reported, at that bound.
     */
    fun check(
        name: String,
        shape: ShapeProperty,
        source: Property,
        at: Pointer,
    ) {
        val own = shape.bounds
        (source.bounds + own)
            .contradictions()
            .filter { it.lower in own || it.upper in own }
            .forEach { (lower, upper) -> contradicts(name, lower, upper, at / (lower.takeIf { it in own } ?: upper)) }
    }

    private fun bounds(
        name: String,
        property: Property,
        at: Pointer,
    ) = property.bounds.contradictions().forEach { (lower, upper) -> contradicts(name, lower, upper, at / lower) }

    private fun contradicts(
        name: String,
        lower: String,
        upper: String,
        at: Pointer,
    ) = context.error(
        code = Code.CONTRADICTORY_PROPERTY,
        message = "'$name' has $lower above its $upper: no value fits",
        pointer = at.text,
        requirement = "D3.1",
    )
}
